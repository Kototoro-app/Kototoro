package org.skepsun.kototoro.reader.domain

import android.content.Context
import android.graphics.Rect
import android.util.Log
import android.net.Uri
import androidx.annotation.AnyThread
import androidx.annotation.CheckResult
import androidx.collection.LongSparseArray
import androidx.collection.set
import androidx.core.net.toFile
import androidx.core.net.toUri
import coil3.ImageLoader
import coil3.request.ImageRequest
import dagger.hilt.android.ActivityRetainedLifecycle
import dagger.hilt.android.scopes.ActivityRetainedScoped
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineScope
import org.skepsun.kototoro.reader.domain.prepared.PreparedSrRuntime
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.source
import okio.use
import org.skepsun.kototoro.core.util.ContentZipArchive
import org.skepsun.kototoro.local.data.LocalPdfPages
import org.skepsun.kototoro.local.data.isPdfPageUri
import org.skepsun.kototoro.core.LocalizedAppContext
import org.skepsun.kototoro.core.image.BitmapDecoderCompat
import org.skepsun.kototoro.core.network.CommonHeaders
import org.skepsun.kototoro.core.network.ContentHttpClient
import org.skepsun.kototoro.core.network.imageproxy.ImageProxyInterceptor
import org.skepsun.kototoro.core.parser.CachingContentRepository
import org.skepsun.kototoro.core.parser.ContentRepository
import org.skepsun.kototoro.core.parser.logUnavailable
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.util.FileSize
import org.skepsun.kototoro.core.util.MimeTypes
import org.skepsun.kototoro.core.util.ext.URI_SCHEME_ZIP
import org.skepsun.kototoro.core.util.ext.cancelChildrenAndJoin
import org.skepsun.kototoro.core.util.ext.compressToPNG
import org.skepsun.kototoro.core.util.ext.ensureRamAtLeast
import org.skepsun.kototoro.core.util.ext.ensureSuccess
import org.skepsun.kototoro.core.util.ext.getCompletionResultOrNull
import org.skepsun.kototoro.core.util.ext.isFileUri
import org.skepsun.kototoro.core.util.ext.isContentZipUri
import org.skepsun.kototoro.core.util.ext.isNotEmpty
import org.skepsun.kototoro.core.util.ext.isPowerSaveMode
import org.skepsun.kototoro.core.util.ext.isZipUri
import org.skepsun.kototoro.core.util.ext.lifecycleScope
import org.skepsun.kototoro.core.util.ext.mangaSourceExtra
import org.skepsun.kototoro.core.util.ext.printStackTraceDebug
import org.skepsun.kototoro.core.util.ext.ramAvailable
import org.skepsun.kototoro.core.util.ext.toBitmapOrNull
import org.skepsun.kototoro.core.util.ext.toMimeType
import org.skepsun.kototoro.core.util.ext.toMimeTypeOrNull
import org.skepsun.kototoro.core.util.ext.use
import org.skepsun.kototoro.core.util.ext.withProgress
import org.skepsun.kototoro.core.util.progress.ProgressDeferred
import org.skepsun.kototoro.download.ui.worker.DownloadSlowdownDispatcher
import org.skepsun.kototoro.local.data.LocalStorageCache
import org.skepsun.kototoro.local.data.PageCache
import org.skepsun.kototoro.parsers.model.ContentPage
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.util.await
import org.skepsun.kototoro.parsers.util.longHashCode
import org.skepsun.kototoro.parsers.util.requireBody
import org.skepsun.kototoro.parsers.util.runCatchingCancellable
import org.skepsun.kototoro.reader.ui.pager.ReaderPage
import java.io.File
import java.io.IOException
import java.util.LinkedList
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipFile
import javax.inject.Inject
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

@ActivityRetainedScoped
class PageLoader @Inject constructor(
    @LocalizedAppContext private val context: Context,
    lifecycle: ActivityRetainedLifecycle,
    @ContentHttpClient private val okHttp: OkHttpClient,
    @PageCache private val cache: LocalStorageCache,
    val imageLoader: ImageLoader,
    private val settings: AppSettings,
    private val mangaRepositoryFactory: ContentRepository.Factory,
    private val imageProxyInterceptor: ImageProxyInterceptor,
    private val downloadSlowdownDispatcher: DownloadSlowdownDispatcher,
    private val enhancementController: ReaderPageEnhancementController,
    private val srManager: ReaderSuperResolutionManager,
    private val preparedSrRuntime: PreparedSrRuntime,
) {

    val loaderScope = lifecycle.lifecycleScope + InternalErrorHandler() + Dispatchers.Default

    // URI consumers (including legacy reader/PageSaveHelper) can outlive their individual load jobs.
    // Pin committed generations for the complete retained-reader lifetime, not just until task.await().
    private val preparedSession = lazy { preparedSrRuntime.openReadSession() }

    init {
        loaderScope.coroutineContext[Job]?.invokeOnCompletion {
            if (preparedSession.isInitialized()) {
                CoroutineScope(Dispatchers.IO).launch { preparedSession.value?.close() }
            }
        }
    }


    internal val appContext: Context
        get() = context.applicationContext

    data class PageUriIdentity(
        val sourceUri: Uri,
        val displayUri: Uri,
        val isSuperResolution: Boolean,
        val isDurablyPrepared: Boolean = false,
    )

    private val tasks = LongSparseArray<PageTaskRecord>()
    // Per-page render version incremented on every completed translation render, guarded by [tasks].
    private val renderVersions = LongSparseArray<Long>()
    // Display changes should not resolve a fresh signed URL while the original file is still available.
    private val originalFiles = androidx.collection.LruCache<Long, Uri>(128)
    private val downloadPermits = PriorityPermitPool(settings.readerThreads)
    private val convertLock = Mutex()
    private val prefetchLock = Mutex()

    val widePageDetectedEvent = MutableSharedFlow<Long>(extraBufferCapacity = 10, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    @Volatile
    private var repository: ContentRepository? = null
    private val prefetchQueue = LinkedList<ContentPage>()
    private val prefetchSequence = PrefetchSequence()
    private val counter = AtomicInteger(0)
    private var prefetchQueueLimit = settings.readerPrefetchLimit
    private val edgeDetector = EdgeDetector(context)

    fun setTranslationLanguageContext(
        translatedLanguage: String?,
        sourceLanguage: String?,
        branch: String?,
        bookKey: String? = null,
    ) {
        enhancementController.setTranslationLanguageContext(translatedLanguage, sourceLanguage, branch, bookKey)
    }

    private data class PageTaskRecord(
        val identityTask: ProgressDeferred<PageUriIdentity, Float>,
        val uriTask: Lazy<ProgressDeferred<Uri, Float>>,
        val translationWorkSignature: String,
        val renderVersion: Long,
        val ticket: PriorityPermitPool.Ticket,
        val isPrefetch: Boolean,
        val consumers: AtomicInteger,
    ) {
        val task: ProgressDeferred<Uri, Float>
            get() = uriTask.value

        fun cancel() {
            identityTask.cancel()
            if (uriTask.isInitialized()) {
                uriTask.value.cancel()
            }
        }
    }

    fun isPrefetchApplicable(): Boolean {
        return repository is CachingContentRepository
            && settings.isPagesPreloadEnabled
            && !context.isPowerSaveMode()
            && !isLowRam()
    }

    @AnyThread
    fun prefetch(pages: List<ReaderPage>): Job {
        val seq = prefetchSequence.next()
        return loaderScope.launch {
            prefetchLock.withLock {
                if (!prefetchSequence.isLatest(seq)) {
                    return@withLock
                }
                val keep = pages.mapTo(HashSet<Long>()) { it.toContentPage().taskKey() }
                // loadPageAsync registers consumers under the same lock, so this check-and-cancel is atomic.
                synchronized(tasks) {
                    for (i in tasks.size() - 1 downTo 0) {
                        val r = tasks.valueAt(i)
                        if (r.isPrefetch && r.consumers.get() == 0 && !r.identityTask.isCompleted && tasks.keyAt(i) !in keep) {
                            r.cancel()
                            tasks.removeAt(i)
                        }
                    }
                }
                prefetchQueue.clear()
                for (page in pages.asReversed()) {
                    val contentPage = page.toContentPage()
                    val taskKey = contentPage.taskKey()
                    val signature = currentTaskSignature()
                    if (synchronized(tasks) { tasks[taskKey]?.let { canReuseTask(it, taskKey, signature) } == true }) {
                        continue
                    }
                    prefetchQueue.offerFirst(contentPage)
                    if (prefetchQueue.size > prefetchQueueLimit) {
                        prefetchQueue.pollLast()
                    }
                }
            }
            if (prefetchSequence.isLatest(seq) && counter.get() == 0) {
                onIdle()
            }
        }
    }

    private fun currentTaskSignature(): String = buildString {
        append(enhancementController.currentWorkSignature())
        append("|sr=")
        append(settings.isReaderSuperResolutionEnabled)
        if (settings.isReaderSuperResolutionEnabled) {
            append('|').append(settings.readerSuperResolutionEngine)
            append('|').append(settings.readerSuperResolutionModel)
            append('|').append(settings.readerSuperResolutionAnime4kMode)
            append('|').append(settings.readerSuperResolutionNoiseLevel)
            append('|').append(settings.isReaderSuperResolutionSkipSharpPages)
            append('|').append(settings.readerSuperResolutionOutputQuality)
            append('|').append(preparedSrRuntime.revision)
        }
    }

    private fun canReuseTask(
        record: PageTaskRecord,
        taskKey: Long,
        currentSignature: String,
    ): Boolean = record.translationWorkSignature == currentSignature &&
        record.renderVersion == (renderVersions[taskKey] ?: 0L) &&
        record.identityTask.isValid()

    private fun onPageTranslationRendered(taskKey: Long, expectedRecord: PageTaskRecord?) {
        synchronized(tasks) {
            // Bump render version even when expectedRecord is null or replaced so a concurrent task that
            // captured the original URI while translation was in flight is never reused afterwards.
            renderVersions.put(taskKey, (renderVersions[taskKey] ?: 0L) + 1L)
            removeTaskIfMatches(tasks, taskKey, expectedRecord)
        }
    }

    fun loadPageIdentityAsync(
        page: ContentPage,
        force: Boolean,
        pageUrlOverride: String? = null,
    ): ProgressDeferred<PageUriIdentity, Float> {
        val currentSignature = currentTaskSignature()
        val taskKey = page.taskKey()
        return synchronized(tasks) {
            val existing = tasks[taskKey]
            if (force) {
                existing?.cancel()
            } else {
                val record = existing?.takeIf { canReuseTask(it, taskKey, currentSignature) }
                if (record?.identityTask?.isCancelled == false) {
                    record.consumers.incrementAndGet()
                    downloadPermits.promote(record.ticket, LOAD_PRIORITY_VISIBLE)
                    return@synchronized record.identityTask
                }
            }
            val newRecord = createPageTask(
                page = page,
                skipCache = force,
                isPrefetch = false,
                priority = if (force) LOAD_PRIORITY_RETRY else LOAD_PRIORITY_VISIBLE,
                translationWorkSignature = currentSignature,
                initialConsumers = 1,
                pageUrlOverride = pageUrlOverride,
            )
            tasks[taskKey] = newRecord
            newRecord.identityTask
        }
    }

    fun loadPageAsync(
        page: ContentPage,
        force: Boolean,
        pageUrlOverride: String? = null,
    ): ProgressDeferred<Uri, Float> {
        val currentSignature = currentTaskSignature()
        val taskKey = page.taskKey()
        return synchronized(tasks) {
            val existing = tasks[taskKey]
            if (force) {
                existing?.cancel()
            } else {
                val record = existing?.takeIf { canReuseTask(it, taskKey, currentSignature) }
                if (record?.identityTask?.isCancelled == false) {
                    record.consumers.incrementAndGet()
                    downloadPermits.promote(record.ticket, LOAD_PRIORITY_VISIBLE)
                    return@synchronized record.task
                }
            }
            val newRecord = createPageTask(
                page = page,
                skipCache = force,
                isPrefetch = false,
                priority = if (force) LOAD_PRIORITY_RETRY else LOAD_PRIORITY_VISIBLE,
                translationWorkSignature = currentSignature,
                initialConsumers = 1,
                pageUrlOverride = pageUrlOverride,
            )
            tasks[taskKey] = newRecord
            newRecord.task
        }
    }

    suspend fun loadPageIdentity(page: ContentPage, force: Boolean): PageUriIdentity {
        val task = loadPageIdentityAsync(page, force)
        return try {
            task.await()
        } finally {
            releasePageIdentityTask(page, task)
        }
    }

    suspend fun loadPage(page: ContentPage, force: Boolean): Uri {
        return loadPageIdentity(page, force).displayUri
    }

    fun releasePageIdentityTask(page: ContentPage, task: ProgressDeferred<PageUriIdentity, Float>) {
        synchronized(tasks) {
            val taskKey = page.taskKey()
            val record = tasks[taskKey]?.takeIf { it.identityTask === task } ?: return
            val remainingConsumers = record.consumers.updateAndGet { count -> (count - 1).coerceAtLeast(0) }
            if (remainingConsumers == 0 && !record.isPrefetch && !record.identityTask.isCompleted) {
                record.cancel()
                tasks.remove(taskKey)
            }
        }
    }

    fun releasePageTask(page: ContentPage, task: ProgressDeferred<Uri, Float>) {
        synchronized(tasks) {
            val taskKey = page.taskKey()
            val record = tasks[taskKey]?.takeIf { it.uriTask.isInitialized() && it.uriTask.value === task } ?: return
            val remainingConsumers = record.consumers.updateAndGet { count -> (count - 1).coerceAtLeast(0) }
            if (remainingConsumers == 0 && !record.isPrefetch && !record.identityTask.isCompleted) {
                record.cancel()
                tasks.remove(taskKey)
            }
        }
    }

    /** Process one page at a time, keeping its current image visible until the replacement is ready. */
    suspend fun retranslate(page: ContentPage) = coroutineScope {
        val taskKey = page.taskKey()
        val expectedRecord = synchronized(tasks) { tasks[taskKey] }
        enhancementController.scheduleTranslation(
            page = page,
            scope = this,
            forceRefresh = true,
            source = {
                val original = loadOriginalPage(page, force = false)
                if (original.isZipUri() || original.isContentZipUri()) convertBimap(original) else original
            },
        ) {
            onPageTranslationRendered(taskKey, expectedRecord)
        }?.join()
    }

    /** Loads the cached source image without reader translation or super-resolution stages. */
    suspend fun loadOriginalPage(page: ContentPage, force: Boolean): Uri {
        return loadOriginalPageImpl(
            page = page,
            progress = MutableStateFlow(PROGRESS_UNDEFINED),
            isPrefetch = false,
            skipCache = force,
            pageUrlOverride = null,
            ticket = downloadPermits.ticket(if (force) LOAD_PRIORITY_RETRY else LOAD_PRIORITY_VISIBLE),
        )
    }

    @CheckResult
    suspend fun convertBimap(uri: Uri): Uri = convertLock.withLock {
        if (uri.isPdfPageUri()) {
            val image = LocalPdfPages.renderPage(context.contentResolver, uri)
            image.use {
                cache.setRendered(uri.toString(), image).toUri()
            }
        } else if (uri.isZipUri() || uri.isContentZipUri()) {
            extractZipPage(uri)
        } else {
            val file = uri.toFile()
            val image = decodeFileBitmap(file)
            image.use {
                image.compressToPNG(file)
            }
            uri
        }
    }

    /**
     * Copies an archived page into the cache as it is: re-encoding a page costs time and grows the file without adding
     * anything. SVG is the exception, since the readers of the cached file need a bitmap.
     */
    private suspend fun extractZipPage(uri: Uri): Uri {
        val key = uri.toString()
        val entryName = checkNotNull(uri.fragment) { "ZIP URI has no entry name: $uri" }
        val mimeType = MimeTypes.getMimeTypeFromExtension(entryName)
        val isSvg = mimeType?.subtype == "svg+xml"
        if (uri.isContentZipUri()) {
            val bytes = runInterruptible(Dispatchers.IO) {
                ContentZipArchive.withEntry(context.contentResolver, uri) { it.readBytes() }
            }
            return if (isSvg) {
                cacheSvgPage(key, bytes)
            } else {
                cache.set(key, bytes.inputStream().source(), mimeType).toUri()
            }
        }
        val zipPath = requireNotNull(uri.path ?: uri.schemeSpecificPart)
        val zip = runInterruptible(Dispatchers.IO) { ZipFile(zipPath) }
        return zip.use {
            val entry = checkNotNull(zip.getEntry(entryName)) { "Zip entry not found: $entryName" }
            if (isSvg) {
                cacheSvgPage(key, runInterruptible(Dispatchers.IO) { zip.getInputStream(entry).use { it.readBytes() } })
            } else {
                zip.getInputStream(entry).source().use { cache.set(key, it, mimeType).toUri() }
            }
        }
    }

    private suspend fun cacheSvgPage(key: String, bytes: ByteArray): Uri {
        val image = decodeSvgBitmap(bytes)
        return image.use { cache.set(key, image).toUri() }
    }

    private suspend fun decodeFileBitmap(file: File): android.graphics.Bitmap {
        val mimeType = runInterruptible(Dispatchers.IO) {
            BitmapDecoderCompat.probeMimeType(file)
        }
        if (mimeType?.subtype == "svg+xml") {
            return decodeSvgBitmap(file)
        }
        return runInterruptible(Dispatchers.IO) {
            context.ensureRamAtLeast(file.length() * 2)
            BitmapDecoderCompat.decode(file)
        }
    }

    private suspend fun decodeSvgBitmap(data: Any) = imageLoader.execute(
        ImageRequest.Builder(context)
            .data(data)
            .build(),
    ).toBitmapOrNull() ?: error("Failed to decode svg image")

    suspend fun getTrimmedBounds(uri: Uri): Rect? = runCatchingCancellable {
        edgeDetector.getBounds(uri)
    }.onFailure { error ->
        error.printStackTraceDebug()
    }.getOrNull()

    /** Probe only the known URL. Resolving an opaque source page can itself make a network request. */
    internal suspend fun cachedPageUri(url: String): Uri? = cache[url]?.toUri()

    suspend fun getPageUrl(page: ContentPage): String {
        val uri = page.url.toUri()
        if (
            uri.isZipUri() || uri.isContentZipUri() || uri.isPdfPageUri() || uri.isFileUri() ||
            uri.scheme == "data" || uri.scheme == "content"
        ) {
            return page.url
        }
        return getRepository(page.source).getPageUrl(page)
    }


    suspend fun invalidate(clearCache: Boolean) {
        prefetchSequence.invalidate()
        prefetchLock.withLock { prefetchQueue.clear() }
        synchronized(tasks) {
            tasks.clear()
            renderVersions.clear()
            originalFiles.evictAll()
        }
        enhancementController.cancelAllTranslationTasks()
        // Cancel and join every in-flight load before releasing the engines: releasing under a running
        // processImage would free the native engine mid-tile. release() is now suspend and runs in
        // NonCancellable, so it completes even if this scope is being torn down.
        loaderScope.cancelChildrenAndJoin()
        srManager.release()
        if (clearCache) {
            cache.clear()
        }
    }

    fun invalidateTask(pageId: Long) {
        synchronized(tasks) {
            tasks[pageId]?.cancel()
            tasks.remove(pageId)
        }
    }

    fun invalidateTask(page: ContentPage) {
        val taskKey = page.taskKey()
        synchronized(tasks) {
            tasks[taskKey]?.cancel()
            tasks.remove(taskKey)
        }
    }

    private fun onIdle() = loaderScope.launch {
        prefetchLock.withLock {
            while (prefetchQueue.isNotEmpty()) {
                val page = prefetchQueue.pollFirst() ?: return@launch
                synchronized(tasks) {
                    val taskKey = page.taskKey()
                    val signature = currentTaskSignature()
                    val existing = tasks[taskKey]
                    if (existing != null && canReuseTask(existing, taskKey, signature)) {
                        return@synchronized
                    }
                    tasks[taskKey] = createPageTask(
                        page = page,
                        skipCache = false,
                        isPrefetch = true,
                        priority = LOAD_PRIORITY_PREFETCH,
                        translationWorkSignature = signature,
                    )
                }
            }
        }
    }

    private fun createPageTask(
        page: ContentPage,
        skipCache: Boolean,
        isPrefetch: Boolean,
        priority: Int,
        translationWorkSignature: String,
        initialConsumers: Int = 0,
        pageUrlOverride: String? = null,
    ): PageTaskRecord {
        val progress = MutableStateFlow(PROGRESS_UNDEFINED)
        val ticket = downloadPermits.ticket(priority)
        counter.incrementAndGet()
        val deferred = loaderScope.async {
            loadPageImpl(
                page = page,
                progress = progress,
                isPrefetch = isPrefetch,
                skipCache = skipCache,
                pageUrlOverride = pageUrlOverride,
                ticket = ticket,
            )
        }
        deferred.invokeOnCompletion {
            if (counter.decrementAndGet() == 0) {
                onIdle()
            }
        }
        val identityTask = ProgressDeferred(deferred, progress)
        val uriTask = lazy(LazyThreadSafetyMode.NONE) {
            ProgressDeferred(
                loaderScope.async { deferred.await().displayUri },
                progress,
            )
        }
        return PageTaskRecord(
            identityTask = identityTask,
            uriTask = uriTask,
            translationWorkSignature = translationWorkSignature,
            renderVersion = renderVersions[page.taskKey()] ?: 0L,
            ticket = ticket,
            isPrefetch = isPrefetch,
            consumers = AtomicInteger(initialConsumers),
        )
    }

    @Synchronized
    private fun getRepository(source: ContentSource): ContentRepository {
        val result = repository
        return if (result != null && result.source == source) {
            result
        } else {
            val creation = mangaRepositoryFactory.createWithDiagnostics(source)
            creation.logUnavailable("PageLoader", "repository_unavailable")
            creation.repository.also { repository = it }
        }
    }

    private suspend fun loadPageImpl(
        page: ContentPage,
        progress: MutableStateFlow<Float>,
        isPrefetch: Boolean,
        skipCache: Boolean,
        pageUrlOverride: String?,
        ticket: PriorityPermitPool.Ticket,
    ): PageUriIdentity {
        val sourceUri = ReaderPhaseTrace.section(ReaderPhaseTrace.DOWNLOAD) {
            loadOriginalPageImpl(page, progress, isPrefetch, skipCache, pageUrlOverride, ticket)
        }
        val preparedPage = ReaderPhaseTrace.section(ReaderPhaseTrace.PREPARE) {
            enhancementController.preparePage(
                page = page,
                sourceUri = sourceUri,
                convertZipBitmap = ::convertBimap,
            )
        }

        // Super-resolution runs outside the download permit pool and remains legacy-reader behavior.
        var displayUri = preparedPage.displayUri
        var srEnhanced = false
        var durablyPrepared = false
        if (settings.isReaderSuperResolutionEnabled) {
            val engine = settings.readerSuperResolutionEngine
            val modelId = if (engine == "ANIME4K") {
                settings.readerSuperResolutionAnime4kMode
            } else {
                settings.readerSuperResolutionModel
            }
            val noise = settings.readerSuperResolutionNoiseLevel
            val quality = settings.readerSuperResolutionOutputQuality
            val readyUri = if (sourceUri.isZipUri() || sourceUri.isContentZipUri()) {
                withContext(Dispatchers.IO) {
                    try {
                        if (!preparedSrRuntime.readable) return@withContext null
                        val session = preparedSession.value
                        if (session?.hasCandidate(sourceUri) != true) null else {
                            srManager.preparedRecipe(modelId, noise, quality)?.let { recipe ->
                                session.page(sourceUri, recipe)?.toUri()
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null // Broken/unavailable derived store must not affect the original reader.
                    }
                }
            } else null
            val canInfer = !isLowRam() && !context.isPowerSaveMode()
            suspend fun upscale(uri: Uri): Uri? = ReaderPhaseTrace.section(ReaderPhaseTrace.SUPERRESOLUTION) {
                if (uri == sourceUri && readyUri != null) return@section readyUri
                if (readyUri != null || !canInfer) return@section null

                srManager.processImage(
                    originalUri = uri,
                    modelId = modelId,
                    noiseLevel = noise,
                    cacheLimitMb = settings.readerSuperResolutionCacheLimitMb,
                    skipFromWidth = if (settings.isReaderSuperResolutionSkipSharpPages) {
                        // The short side is the width a page gets in portrait, and the most it gets on any screen.
                        context.resources.displayMetrics.let { minOf(it.widthPixels, it.heightPixels) }
                    } else {
                        0
                    },
                    outputQuality = quality,
                )
            }

            // Upscale the page as it was downloaded, not a copy that translation made: an archive page is decoded
            // under a new name each time and would never hit the SR cache, and upscaling a translated page would
            // distort its text. Translations that cannot be redrawn are still upscaled as they are.
            val isTranslated = displayUri != preparedPage.translationSourceUri
            val srUri = if (readyUri == null && !canInfer) {
                null
            } else if (isTranslated) {
                val redrawn = enhancementController.redrawOnUpscaledPage(page, preparedPage) { upscale(sourceUri) }
                if (redrawn == null) upscale(displayUri) else redrawn.takeIf { it != displayUri }
            } else {
                upscale(sourceUri)
            }
            if (srUri != null) {
                displayUri = srUri
                srEnhanced = srUri != sourceUri
                durablyPrepared = readyUri != null
            }
        }

        val identity = PageUriIdentity(
            sourceUri = sourceUri,
            displayUri = displayUri,
            isSuperResolution = srEnhanced,
            isDurablyPrepared = durablyPrepared,
        )

        if (preparedPage.shouldScheduleTranslation) {
            val taskKey = page.taskKey()
            val expectedRecord = synchronized(tasks) { tasks[taskKey] }
            Log.d("ReaderTranslate", "PageLoader debug: scheduling translation for page=${page.id} (show=${settings.isReaderTranslationShowTranslated})")
            enhancementController.scheduleTranslation(
                page = page,
                source = { preparedPage.translationSourceUri },
                scope = loaderScope,
            ) {
                onPageTranslationRendered(taskKey, expectedRecord)
            }
        }
        return identity
    }

    private suspend fun loadOriginalPageImpl(
        page: ContentPage,
        progress: MutableStateFlow<Float>,
        isPrefetch: Boolean,
        skipCache: Boolean,
        pageUrlOverride: String?,
        ticket: PriorityPermitPool.Ticket,
    ): Uri {
        val key = page.taskKey()
        if (skipCache || pageUrlOverride != null) {
            originalFiles.remove(key)
        } else {
            originalFiles[key]?.takeIf { it.isLoadedTargetAvailable() }?.let { return it }
        }
        if (isPrefetch) {
            downloadSlowdownDispatcher.delay(page.source)
        }
        // Waiting for a permit is time the reader is alive and invisible to the user: traced separately so a
        // slow chapter can be told apart from a slow source. The section ends once the permit is held; the
        // download itself is `Reader.Download`.
        var permitWait = ReaderPhaseTrace.begin(ReaderPhaseTrace.ACQUIRE_PERMIT)
        return try {
            downloadPermits.withPermit(ticket) {
                ReaderPhaseTrace.end(ReaderPhaseTrace.ACQUIRE_PERMIT, permitWait)
                permitWait = ReaderPhaseTrace.NO_SECTION
                val pageUrl = pageUrlOverride ?: getPageUrl(page)
                check(pageUrl.isNotBlank()) { "Cannot obtain full image url for $page" }
                val uri = pageUrl.toUri()
                val directLocalUri = when {
                    uri.isZipUri() -> if (uri.scheme == URI_SCHEME_ZIP) {
                        uri
                    } else {
                        uri.buildUpon().scheme(URI_SCHEME_ZIP).build()
                    }

                    uri.isContentZipUri() || uri.scheme == "content" || uri.isFileUri() -> uri
                    else -> null
                }
                val sourceUri = directLocalUri ?: if (!skipCache) {
                    cache.get(pageUrl)?.toUri()
                } else {
                    null
                } ?: run {
                    when {
                        uri.isPdfPageUri() -> {
                            val bitmap = LocalPdfPages.renderPage(context.contentResolver, uri)
                            bitmap.use {
                                cache.setRendered(pageUrl, bitmap).toUri()
                            }
                        }

                        uri.scheme == "data" -> {
                            val dataUrl = pageUrl
                            val commaIndex = dataUrl.indexOf(',')
                            if (commaIndex == -1) error("Invalid data URL: $dataUrl")

                            val header = dataUrl.substring(0, commaIndex)
                            val data = dataUrl.substring(commaIndex + 1)
                            val isBase64 = header.contains(";base64")
                            val contentType = header.substringAfter("data:").substringBefore(";")

                            val bytes = if (isBase64) {
                                android.util.Base64.decode(data, android.util.Base64.DEFAULT)
                            } else {
                                java.net.URLDecoder.decode(data, "UTF-8").toByteArray()
                            }

                            cache.set(pageUrl, bytes.inputStream().source(), contentType.toMimeTypeOrNull()).toUri()
                        }

                        else -> coroutineScope {
                            val repo = getRepository(page.source)
                            val response = repo.fetchPageResponse(pageUrl, page)
                                ?: run {
                                    val request = repo.createPageRequest(pageUrl, page)
                                    val imageClient = repo.getImageClient() ?: okHttp
                                    imageProxyInterceptor.interceptPageRequest(request, imageClient)
                                }
                            Log.d(
                                "JsPageResponse",
                                "resp code=${response.code} protocol=${response.protocol} redirected=${response.priorResponse != null} reqUrl=${response.request.url} prior=${response.priorResponse?.code} server=${response.header("server")} cf-ray=${response.header("cf-ray")} cf-mitigated=${response.header("cf-mitigated")}"
                            )
                            // Runs on the IO pool so closing the response is not starved by Default threads blocked in the body read.
                            val watcher = launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
                                try {
                                    awaitCancellation()
                                } finally {
                                    runCatching { response.close() }
                                }
                            }
                            try {
                                response.ensureSuccess().use { resp ->
                                    val body = resp.requireBody()
                                    val contentType = body.contentType()
                                    if (
                                        contentType?.type.equals("text", ignoreCase = true) &&
                                        contentType?.subtype.equals("html", ignoreCase = true)
                                    ) {
                                        throw IOException(
                                            "Expected an image but received $contentType from ${resp.request.url}",
                                        )
                                    }
                                    body.withProgress(progress).use {
                                        it.source().timeout().timeout(PAGE_READ_TIMEOUT_SEC, java.util.concurrent.TimeUnit.SECONDS)
                                        cache.set(pageUrl, it.source(), it.contentType()?.toMimeType())
                                    }
                                }.toUri()
                            } finally {
                                watcher.cancel()
                            }
                        }
                    }
                }
                if (sourceUri.isFileUri() && pageUrlOverride == null) originalFiles.put(key, sourceUri)
                sourceUri
            }
        } finally {
            // Cancelled or failed while still waiting.
            ReaderPhaseTrace.end(ReaderPhaseTrace.ACQUIRE_PERMIT, permitWait)
        }
    }

    private fun isLowRam(): Boolean {
        return context.ramAvailable <= FileSize.MEGABYTES.convert(PREFETCH_MIN_RAM_MB, FileSize.BYTES)
    }

    private fun ContentPage.taskKey(): Long {
        return "${source.name}#$id#$url".longHashCode()
    }

    private fun Deferred<PageUriIdentity>.isValid(): Boolean {
        return getCompletionResultOrNull()?.map { identity ->
            isPageIdentityDisplayValid(identity) { it.isLoadedTargetAvailable() }
        }?.getOrDefault(false) != false
    }

    private class InternalErrorHandler : AbstractCoroutineContextElement(CoroutineExceptionHandler),
        CoroutineExceptionHandler {

        override fun handleException(context: CoroutineContext, exception: Throwable) {
            exception.printStackTraceDebug()
        }
    }

    companion object {

        private const val IMAGE_ACCEPT =
            "image/avif,image/jxl,image/webp,image/png;q=0.9,image/jpeg,*/*;q=0.8"
        private const val PROGRESS_UNDEFINED = -1f
        private const val LOAD_PRIORITY_PREFETCH = 0
        private const val LOAD_PRIORITY_VISIBLE = 1
        private const val LOAD_PRIORITY_RETRY = 2
        private const val PREFETCH_LIMIT_DEFAULT = 6
        private const val PREFETCH_MIN_RAM_MB = 80L
        private const val PAGE_READ_TIMEOUT_SEC = 20L

        fun createPageRequest(pageUrl: String, page: ContentPage): Request {
            val builder = Request.Builder()
                .url(pageUrl)
                .get()
                .header(CommonHeaders.ACCEPT, IMAGE_ACCEPT)
                .cacheControl(CommonHeaders.CACHE_CONTROL_NO_STORE)
                // 来源通过 tag 传给下游拦截器（头值不能含非 ASCII 字符）
                .tag(ContentSource::class.java, page.source)
            page.headers?.forEach { (k, v) -> builder.header(k, v) }
            val lowerHeaders = page.headers?.keys?.associateBy { it.lowercase() } ?: emptyMap()
            if (!lowerHeaders.containsKey("referer") &&
                (pageUrl.contains("gold-usergeneratedcontent.net") || pageUrl.contains("hitomi.la"))
            ) {
                builder.header("Referer", "https://hitomi.la/")
            }
            val request = builder.build()
            Log.d(
                "JsPageRequest",
                "build request url=$pageUrl headers=${request.headers} source=${page.source.name}"
            )
            return request
        }

        // Backward-compatible helper; strongly prefer the ContentPage overload to carry headers.
        fun createPageRequest(pageUrl: String, mangaSource: ContentSource, headers: Map<String, String>? = null): Request {
            val builder = Request.Builder()
                .url(pageUrl)
                .get()
                .header(CommonHeaders.ACCEPT, IMAGE_ACCEPT)
                .cacheControl(CommonHeaders.CACHE_CONTROL_NO_STORE)
                // 来源通过 tag 传给下游拦截器注入默认 UA/Referer
                .tag(ContentSource::class.java, mangaSource)
            headers?.forEach { (k, v) -> builder.header(k, v) }
            return builder.build()
        }

    }
}

/**
 * Whether a page that was already loaded can still be shown from this URI.
 *
 * Only cached files can disappear under the reader, when the cache evicts them. An archive entry or a document is the
 * page's own address: loading it again gives the same URI, so there is nothing to check. Looking it up means opening
 * the archive, tens of milliseconds for each page, and callers are on the main thread or hold the loader's locks.
 */
internal fun Uri.isLoadedTargetAvailable(): Boolean = !isFileUri() || toFile().isNotEmpty()

/**
 * Task reuse checks only [PageLoader.PageUriIdentity.displayUri] so evicting the cached original
 * while the super-resolved output is still present never forces a redundant download and SR pass.
 */
internal fun isPageIdentityDisplayValid(
    identity: PageLoader.PageUriIdentity,
    targetAvailable: (Uri) -> Boolean,
): Boolean = !identity.isDurablyPrepared && targetAvailable(identity.displayUri)

/**
 * Removes [taskKey] from [tasks] only if it still holds the [expected] entry captured when translation started.
 * Prevents a stale `onRendered` callback (invoked outside `translationLock`) from deleting a newer task record.
 */
internal fun <T : Any> removeTaskIfMatches(
    tasks: LongSparseArray<T>,
    taskKey: Long,
    expected: T?,
): Boolean = synchronized(tasks) {
    if (expected != null && tasks[taskKey] === expected) {
        tasks.remove(taskKey)
        true
    } else {
        false
    }
}
