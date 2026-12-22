package org.skepsun.kototoro.reader.ui.compose

import android.net.Uri
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.core.net.toFile
import dagger.hilt.android.scopes.ActivityRetainedScoped
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.image.BitmapDecoderCompat
import org.skepsun.kototoro.core.util.ext.isFileUri
import org.skepsun.kototoro.reader.domain.PageLoader
import org.skepsun.kototoro.reader.domain.ReaderSuperResolutionManager
import org.skepsun.kototoro.reader.ui.pager.ReaderPage
import org.skepsun.kototoro.reader.ui.pager.ReaderPageSplit
import java.util.concurrent.ConcurrentHashMap
import java.lang.ref.WeakReference
import org.skepsun.kototoro.core.util.progress.ProgressDeferred
import javax.inject.Inject

/** Compose-owned image pipeline. It intentionally does not expose the legacy reader page state. */
interface ComposeReaderImagePipeline {

    /**
     * Monotonic revision bumped whenever any page's cached original URI, display URI, or source
     * dimensions become available or are invalidated. Also drives the current-page SR indicator.
     */
    val cacheRevision: StateFlow<Long>
        get() = EMPTY_REVISION

    fun observe(page: ReaderPage, force: Boolean = false): Flow<ComposeReaderImageState>

    fun cachedState(pageKey: Long): ComposeReaderImageState? = null

    fun cachedOriginalUri(pageKey: Long?): Uri? = null

    /**
     * Verifies on an I/O dispatcher that the cached original URI for [pageKey] is still backed by
     * a readable file, updating in-memory availability if a cached file was evicted.
     */
    suspend fun resolveAvailableOriginalUri(pageKey: Long): Uri? = cachedOriginalUri(pageKey)

    fun cachedDisplayUri(pageKey: Long?): Uri? = null

    suspend fun cachedPageFile(url: String): Uri? = null

    fun cachedSourceDimensions(pageKey: Long?): IntSize? = null

    /**
     * Lazily resolves authoritative oriented source dimensions from an already-cached local
     * original file without triggering downloads or blocking first page display.
     */
    suspend fun resolveSourceDimensions(pageKey: Long): IntSize? = cachedSourceDimensions(pageKey)

    fun rememberSourceDimensions(pageKey: Long, width: Int, height: Int) = Unit

    suspend fun getTrimmedBounds(uri: Uri): IntRect? = null

    /** Reports decoded dimensions so shared reader state can create wide-page splits. */
    fun onImageDecoded(page: ReaderPage, width: Int, height: Int) = Unit

    companion object {
        private val EMPTY_REVISION = MutableStateFlow(0L)
    }
}

internal fun ComposeReaderImagePipeline.isSpreadEnhanced(primary: Long, companion: Long?): Boolean =
    cachedState(primary) is ComposeReaderImageState.EnhancedReady &&
        (companion == null || cachedState(companion) is ComposeReaderImageState.EnhancedReady)

sealed interface ComposeReaderImageState {
    data object LoadingOriginal : ComposeReaderImageState

    data class Downloading(
        val progress: Float?,
    ) : ComposeReaderImageState

    data class PreviewReady(
        val previewUrl: String,
    ) : ComposeReaderImageState

    data class OriginalReady(
        val original: Uri,
        val isAnimated: Boolean = false,
    ) : ComposeReaderImageState

    data class Enhancing(
        val original: Uri,
        val progress: Float?,
    ) : ComposeReaderImageState

    data class EnhancedReady(
        val original: Uri,
        val enhanced: Uri,
        val isAnimated: Boolean = false,
    ) : ComposeReaderImageState

    data class Failed(
        val original: Uri?,
        val cause: Throwable,
    ) : ComposeReaderImageState
}

/** A cancellable enhancement stage. Implementations are scoped to the Compose reader lifecycle. */
fun interface ComposeImageEnhancer {

    suspend fun enhance(request: ComposeImageEnhancementRequest): Uri?
}

data class ComposeImageEnhancementRequest(
    val pageKey: Long,
    val original: Uri,
    val engine: String,
    val model: String,
    val noiseLevel: Int,
)

@ActivityRetainedScoped
class DefaultComposeReaderImagePipeline @Inject constructor(
    private val pageLoader: PageLoader,
    private val settings: AppSettings,
    private val enhancer: ComposeSuperResolutionEnhancer,
) : ComposeReaderImagePipeline {

    val imageLoader get() = pageLoader.imageLoader
    private val metadataCache = ReaderImageMetadataCache()
    private data class PageImage(
        val source: Uri,
        val sourceAvailable: Boolean,
        val display: Uri?,
        val state: ComposeReaderImageState?,
        val generation: Long,
    )

    private data class ActiveRequest(
        val task: WeakReference<ProgressDeferred<PageLoader.PageUriIdentity, Float>>,
        val generation: Long,
    )

    private val images = ConcurrentHashMap<Long, PageImage>()
    private val sourceDimensionsCache = ConcurrentHashMap<Long, IntSize>()
    // Serialize loader acquisition with publication. Two consumers of the same loader task
    // share its identity and generation. A late result from a genuinely replaced task cannot
    // publish, and a superseded observer follows the replacement instead of reading pre-load cache.
    private val requests = HashMap<Long, ActiveRequest>()
    private var nextRequestGeneration = 0L
    private val _cacheRevision = MutableStateFlow(0L)
    override val cacheRevision: StateFlow<Long> = _cacheRevision.asStateFlow()

    override suspend fun cachedPageFile(url: String): Uri? = pageLoader.cachedPageUri(url)

    fun cachedDisplay(pageKey: Long?): Uri? = cachedDisplayUri(pageKey)
    override fun cachedDisplayUri(pageKey: Long?): Uri? = pageKey?.let { images[it]?.display }
    override fun cachedState(pageKey: Long): ComposeReaderImageState? = images[pageKey]?.state
    override fun cachedOriginalUri(pageKey: Long?): Uri? = pageKey?.let { key ->
        images[key]?.takeIf { it.sourceAvailable }?.source
    }

    override suspend fun resolveAvailableOriginalUri(pageKey: Long): Uri? {
        val snapshot = images[pageKey] ?: return null
        val available = if (snapshot.source.isFileUri()) {
            withContext(Dispatchers.IO) {
                resolveAvailableOriginalUri(snapshot.source) != null
            }
        } else {
            true
        }
        if (snapshot.sourceAvailable != available) {
            var changed = false
            images.computeIfPresent(pageKey) { _, current ->
                if (current.source == snapshot.source && current.sourceAvailable != available) {
                    changed = true
                    current.copy(sourceAvailable = available)
                } else {
                    current
                }
            }
            if (changed) {
                _cacheRevision.update { it + 1 }
            }
        }
        return snapshot.source.takeIf { available }
    }

    fun invalidateDisplayState(pageKey: Long) {
        synchronized(requests) {
            requests.remove(pageKey)
            clearDisplay(pageKey)
        }
    }

    private fun clearDisplay(pageKey: Long) {
        images.computeIfPresent(pageKey) { _, image -> image.copy(display = null, state = null) }
        _cacheRevision.update { it + 1 }
    }

    override fun cachedSourceDimensions(pageKey: Long?): IntSize? = pageKey?.let(sourceDimensionsCache::get)
    override suspend fun resolveSourceDimensions(pageKey: Long): IntSize? {
        sourceDimensionsCache[pageKey]?.let { return it }
        val original = resolveAvailableOriginalUri(pageKey) ?: return null
        val bounds = withContext(Dispatchers.IO) {
            probeOrientedImageBounds(pageLoader.appContext, original)
        } ?: return null
        return synchronized(requests) {
            val current = images[pageKey]
            if (current == null || current.source != original || !current.sourceAvailable) {
                return@synchronized null
            }
            rememberSourceDimensions(pageKey, bounds.width, bounds.height)
            sourceDimensionsCache[pageKey]
        }
    }

    override fun rememberSourceDimensions(pageKey: Long, width: Int, height: Int) {
        if (width > 0 && height > 0 && sourceDimensionsCache.putIfAbsent(pageKey, IntSize(width, height)) == null) {
            _cacheRevision.update { it + 1 }
        }
    }
    override suspend fun getTrimmedBounds(uri: Uri): IntRect? = pageLoader.getTrimmedBounds(uri)?.let {
        IntRect(it.left, it.top, it.right, it.bottom)
    }

    override fun observe(page: ReaderPage, force: Boolean): Flow<ComposeReaderImageState> = channelFlow {
        val pageKey = page.readerKey
        val cachedState = cachedState(pageKey).takeUnless { force }
        if (cachedState != null) {
            send(cachedState)
        } else {
            send(ComposeReaderImageState.LoadingOriginal)
            resolveReaderPreviewUrl(page.preview, page.source.name)
                ?.let { send(ComposeReaderImageState.PreviewReady(it)) }
        }
        val contentPage = page.toContentPage()
        var forceLoad = force
        while (true) {
            val isForceAttempt = forceLoad
            val (task, myGeneration) = synchronized(requests) {
                val acquired = pageLoader.loadPageIdentityAsync(contentPage, isForceAttempt)
                val current = requests[pageKey]
                if (current?.task?.get() === acquired) {
                    acquired to current.generation
                } else {
                    val generation = ++nextRequestGeneration
                    if (isForceAttempt && cachedState(pageKey) is ComposeReaderImageState.EnhancedReady) {
                        clearDisplay(pageKey)
                    }
                    requests[pageKey] = ActiveRequest(WeakReference(acquired), generation)
                    acquired to generation
                }
            }
            forceLoad = false
            val progressJob = launch {
                if (cachedState == null) {
                    task.progressAsFlow().collect { progress ->
                        send(ComposeReaderImageState.Downloading(progress.takeIf { it in 0f..1f }))
                    }
                }
            }
            val terminal = try {
                val identity = task.await()
                val display = identity.displayUri
                val sourceAvailable = if (identity.sourceUri.isFileUri()) {
                    withContext(Dispatchers.IO) {
                        resolveAvailableOriginalUri(identity.sourceUri) != null
                    }
                } else {
                    true
                }
                val isAnimated = display.isFileUri() && metadataCache.isAnimated(
                    display.toString(),
                    refresh = isForceAttempt,
                ) {
                    withContext(Dispatchers.IO) { BitmapDecoderCompat.isAnimated(display.toFile()) }
                }
                val ready = resolveLoadedPageImageState(identity.sourceUri, display, identity.isSuperResolution, isAnimated)
                synchronized(requests) {
                    if (requests[pageKey]?.task?.get() === task) {
                        val image = PageImage(
                            source = identity.sourceUri,
                            sourceAvailable = sourceAvailable,
                            display = display,
                            state = ready,
                            generation = myGeneration,
                        )
                        val previous = images.put(pageKey, image)
                        if (previous != null && previous.source != image.source) sourceDimensionsCache.remove(pageKey)
                        if (previous != image) _cacheRevision.update { it + 1 }
                        ready
                    } else {
                        // Only emit cached state published by a strictly newer request;
                        // otherwise loop to join the in-flight replacement.
                        images[pageKey]?.takeIf { it.generation > myGeneration }?.state
                    }
                }
            } catch (error: Exception) {
                currentCoroutineContext().ensureActive()
                synchronized(requests) {
                    if (requests[pageKey]?.task?.get() === task) {
                        if (error is CancellationException) {
                            if (!pageLoader.loaderScope.isActive) {
                                throw error
                            }
                            requests.remove(pageKey)
                            null
                        } else {
                            if (cachedState(pageKey) is ComposeReaderImageState.EnhancedReady) clearDisplay(pageKey)
                            ComposeReaderImageState.Failed(cachedOriginalUri(pageKey), error)
                        }
                    } else {
                        images[pageKey]?.takeIf { it.generation > myGeneration }?.state
                    }
                }
            } finally {
                progressJob.cancel()
                pageLoader.releasePageIdentityTask(contentPage, task)
            }
            // Another viewer replaced this task: if that newer replacement already published a
            // state, emit it and finish; otherwise loop to join the in-flight replacement as a
            // real consumer so it survives cancellation of the other view (for example during a
            // Fold configuration change).
            if (terminal != null) {
                send(terminal)
                break
            }
        }
    }.catch { error ->
        if (error is CancellationException) throw error
        emit(ComposeReaderImageState.Failed(original = cachedOriginalUri(page.readerKey), cause = error))
    }

    override fun onImageDecoded(page: ReaderPage, width: Int, height: Int) {
        if (page.split == ReaderPageSplit.NONE && isWideReaderPage(width, height)) {
            pageLoader.widePageDetectedEvent.tryEmit(page.id)
        }
    }
}

/**
 * Maps a resolved [PageLoader] source/display pair into the Compose image state without allowing
 * super-resolution output to masquerade as the pre-enhancement original.
 */
internal fun resolveLoadedPageImageState(
    sourceUri: Uri,
    displayUri: Uri,
    isSuperResolution: Boolean,
    isAnimated: Boolean,
): ComposeReaderImageState = if (isSuperResolution && displayUri != sourceUri) {
    ComposeReaderImageState.EnhancedReady(
        original = sourceUri,
        enhanced = displayUri,
        isAnimated = isAnimated,
    )
} else {
    ComposeReaderImageState.OriginalReady(
        original = displayUri,
        isAnimated = isAnimated,
    )
}

internal class ReaderImageMetadataCache(
    private val maxEntries: Int = 512,
) {

    private val animated = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()

    suspend fun isAnimated(key: String, refresh: Boolean = false, probe: suspend () -> Boolean): Boolean {
        val candidate = CompletableDeferred<Boolean>()
        val existing = if (refresh) {
            animated.put(key, candidate)
            null
        } else {
            animated.putIfAbsent(key, candidate)
        }
        if (existing != null) {
            try {
                return existing.await()
            } catch (error: CancellationException) {
                currentCoroutineContext().ensureActive()
                animated.remove(key, existing)
                return isAnimated(key, refresh = false, probe)
            }
        }
        return try {
            probe().also { result ->
                candidate.complete(result)
                trimCompletedEntries()
            }
        } catch (error: Throwable) {
            candidate.completeExceptionally(error)
            animated.remove(key, candidate)
            throw error
        }
    }

    private fun trimCompletedEntries() {
        if (animated.size <= maxEntries) return
        animated.entries.asSequence()
            .filter { it.value.isCompleted }
            .take(animated.size - maxEntries)
            .forEach { animated.remove(it.key, it.value) }
    }
}

internal fun isWideReaderPage(width: Int, height: Int): Boolean =
    width > 0 && height > 0 && width > height * WIDE_PAGE_RATIO

/**
 * Shared decoded-size dispatcher used by OriginalReady, Enhancing, and EnhancedReady renderers so
 * wide-page detection remains active when super-resolution is enabled.
 */
internal fun dispatchResolvedPageImageSize(
    imagePipeline: ComposeReaderImagePipeline,
    page: ReaderPage,
    width: Int,
    height: Int,
    onImageSizeResolved: (Int, Int) -> Unit,
) {
    imagePipeline.onImageDecoded(page, width, height)
    onImageSizeResolved(width, height)
}

/**
 * Returns [uri] only when it can still be read (for file URIs, the backing file still exists and
 * is non-empty), allowing comparison previews to fall back gracefully if the original was evicted
 * while the super-resolved display file remains cached.
 */
internal fun resolveAvailableOriginalUri(
    uri: Uri?,
    fileExists: (java.io.File) -> Boolean = { it.exists() && it.length() > 0L },
): Uri? = uri?.takeIf { candidate ->
    !candidate.isFileUri() || runCatching { fileExists(candidate.toFile()) }.getOrDefault(false)
}

private const val WIDE_PAGE_RATIO = 1.15f

internal fun resolveReaderPreviewUrl(previewUrl: String?, sourceName: String): String? {
    return previewUrl?.takeUnless { it.isBlank() || sourceName.startsWith("JSON_") }
}

/**
 * Compose-scoped super-resolution stage. The current engine is shared with downloads
 * while native model ownership is migrated; callers only observe the Compose contract.
 */
class ComposeSuperResolutionEnhancer @Inject constructor(
    private val manager: ReaderSuperResolutionManager,
    private val settings: AppSettings,
) : ComposeImageEnhancer {

    override suspend fun enhance(request: ComposeImageEnhancementRequest): Uri? {
        return manager.processImage(
            originalUri = request.original,
            modelId = request.model,
            noiseLevel = request.noiseLevel,
            cacheLimitMb = settings.readerSuperResolutionCacheLimitMb,
            outputQuality = settings.readerSuperResolutionOutputQuality,
        )
    }
}
