package org.skepsun.kototoro.download.ui.worker

import android.annotation.SuppressLint
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.net.toFile
import androidx.core.net.toUri
import androidx.hilt.work.HiltWorker
import androidx.hilt.work.WorkerAssistedFactory
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.await
import dagger.Reusable
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.assisted.AssistedFactory
import dagger.hilt.android.qualifiers.ApplicationContext
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.internal.closeQuietly
import okio.IOException
import okio.buffer
import okio.sink
import okio.source
import okio.use
import org.skepsun.kototoro.aniyomi.AniyomiAnimeRepository
import org.skepsun.kototoro.aniyomi.AniyomiHostedStream
import org.skepsun.kototoro.R
import org.skepsun.kototoro.BuildConfig
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.core.image.BitmapDecoderCompat
import org.skepsun.kototoro.core.model.getContentType
import org.skepsun.kototoro.core.model.ids
import org.skepsun.kototoro.core.model.isLocal
import org.skepsun.kototoro.core.network.ContentHttpClient
import org.skepsun.kototoro.core.network.imageproxy.ImageProxyInterceptor
import org.skepsun.kototoro.core.parser.ContentDataRepository
import org.skepsun.kototoro.core.parser.ContentRepository
import org.skepsun.kototoro.core.parser.requireAvailableRepository
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.DownloadFormat
import org.skepsun.kototoro.reader.translate.domain.isRemoteTranslationAllowed
import org.skepsun.kototoro.core.util.MimeTypes
import org.skepsun.kototoro.core.util.Throttler
import org.skepsun.kototoro.core.util.ext.MimeType
import org.skepsun.kototoro.core.util.ext.awaitFinishedWorkInfosByTag
import org.skepsun.kototoro.core.util.ext.awaitUpdateWork
import org.skepsun.kototoro.core.util.ext.awaitWorkInfosByTag
import org.skepsun.kototoro.core.util.ext.deleteAwait
import org.skepsun.kototoro.core.util.ext.deleteWork
import org.skepsun.kototoro.core.util.ext.deleteWorks
import org.skepsun.kototoro.core.util.ext.ensureSuccess
import org.skepsun.kototoro.core.util.ext.getDisplayMessage
import org.skepsun.kototoro.core.util.ext.getWorkInputData
import org.skepsun.kototoro.core.util.ext.getWorkSpec
import org.skepsun.kototoro.core.util.ext.isContentZipUri
import org.skepsun.kototoro.core.util.ext.isFileUri
import org.skepsun.kototoro.core.util.ext.isZipUri
import org.skepsun.kototoro.local.data.isPdfPageUri
import org.skepsun.kototoro.core.util.ext.openSource
import org.skepsun.kototoro.core.util.ext.printStackTraceDebug
import org.skepsun.kototoro.core.util.ext.toFileOrNull
import org.skepsun.kototoro.core.util.ext.toFileNameSafe
import org.skepsun.kototoro.core.util.ext.toMimeType
import org.skepsun.kototoro.core.util.ext.toMimeTypeOrNull
import org.skepsun.kototoro.core.util.ext.use
import org.skepsun.kototoro.core.util.ext.withTicker
import org.skepsun.kototoro.core.util.ext.writeAllCancellable
import org.skepsun.kototoro.core.util.progress.RealtimeEtaEstimator
import org.skepsun.kototoro.core.model.unwrap
import org.skepsun.kototoro.download.domain.DownloadProgress
import org.skepsun.kototoro.download.domain.DownloadByteProgress
import org.skepsun.kototoro.download.domain.DownloadState
import org.skepsun.kototoro.download.domain.FailedChapterImage
import org.skepsun.kototoro.download.domain.NovelFailedImageStore
import org.skepsun.kototoro.extensions.runtime.tachiyomi.TachiyomiXSourceAdapter
import org.skepsun.kototoro.local.data.LocalMangaRepository
import org.skepsun.kototoro.local.data.LocalStorageCache
import org.skepsun.kototoro.local.data.LocalStorageChanges
import org.skepsun.kototoro.local.data.PageCache
import org.skepsun.kototoro.local.data.TempFileFilter
import org.skepsun.kototoro.local.data.input.LocalContentParser
import org.skepsun.kototoro.local.data.output.LocalContentOutput
import org.skepsun.kototoro.local.data.output.LocalContentDirOutput
import org.skepsun.kototoro.local.domain.ContentLock
import org.skepsun.kototoro.local.domain.model.LocalContent
import org.skepsun.kototoro.video.data.VideoDownloadIndex
import org.skepsun.kototoro.video.data.TorrentResolvedStream
import org.skepsun.kototoro.video.data.TorrentStreamService
import org.skepsun.kototoro.video.domain.resolveDownloadVideoCandidate
import org.skepsun.kototoro.video.domain.resolveVideoCandidates
import org.skepsun.kototoro.video.player.PlaybackMediaKind
import org.skepsun.kototoro.video.player.estimateHlsBytes
import org.skepsun.kototoro.video.player.parseHlsMediaPlaylist
import org.skepsun.kototoro.video.player.selectHighestBandwidthVariant
import org.skepsun.kototoro.parsers.exception.TooManyRequestExceptions
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentChapter
import org.skepsun.kototoro.parsers.model.ContentPage
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.model.NovelChapterContent
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.parsers.model.EbookFormat
import org.skepsun.kototoro.parsers.util.ifNullOrEmpty
import org.skepsun.kototoro.parsers.util.mapToSet
import org.skepsun.kototoro.parsers.util.requireBody
import org.skepsun.kototoro.parsers.util.await
import org.skepsun.kototoro.parsers.util.runCatchingCancellable
import org.skepsun.kototoro.reader.domain.ReaderSuperResolutionManager
import org.skepsun.kototoro.reader.domain.prepared.PreparedSrRuntime
import org.skepsun.kototoro.reader.domain.prepared.PreparedSrIdentity
import org.skepsun.kototoro.reader.domain.PageLoader
import org.skepsun.kototoro.reader.novel.NovelContentLoader
import org.skepsun.kototoro.reader.novel.NovelHtmlImageResolver
import org.skepsun.kototoro.reader.novel.NovelHtmlNormalizer
import org.skepsun.kototoro.reader.novel.NovelParagraphSplitter
import org.skepsun.kototoro.reader.novel.NovelParagraphType
import org.skepsun.kototoro.reader.novel.NovelReaderSettings
import org.skepsun.kototoro.reader.novel.NovelTranslationProcessor
import org.skepsun.kototoro.reader.novel.applyRetryResults
import org.skepsun.kototoro.core.model.getLocale
import org.skepsun.kototoro.reader.translate.data.ChapterTranslationStore
import org.skepsun.kototoro.reader.translate.data.resolveChapterTranslationKey
import org.skepsun.kototoro.reader.translate.data.resolveChapterTranslationLanguagePair
import org.skepsun.kototoro.reader.translate.domain.ReaderPageTranslationProcessor
import org.skepsun.kototoro.core.util.ext.asLegacyEbookFormat
import org.skepsun.kototoro.core.util.ext.isEbookChapter
import org.skepsun.kototoro.core.util.ext.isPageEbookChapter
import org.skepsun.kototoro.core.util.ext.isTextEbookChapter
import org.skepsun.kototoro.core.util.ext.primaryEbookFormat
import org.jsoup.Jsoup
import com.hippo.unifile.UniFile
import java.io.File
import java.net.URLDecoder
import java.util.UUID
import java.util.Base64
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipFile
import javax.inject.Inject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

@HiltWorker
class DownloadWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    @ContentHttpClient private val okHttp: OkHttpClient,
    @PageCache private val cache: LocalStorageCache,
    private val localContentRepository: LocalMangaRepository,
    private val mangaLock: ContentLock,
    private val mangaDataRepository: ContentDataRepository,
    private val mangaRepositoryFactory: ContentRepository.Factory,
    private val settings: AppSettings,
    @LocalStorageChanges private val localStorageChanges: MutableSharedFlow<LocalContent?>,
    private val slowdownDispatcher: DownloadSlowdownDispatcher,
    private val imageProxyInterceptor: ImageProxyInterceptor,
    notificationFactoryFactory: DownloadNotificationFactory.Factory,
    private val mangaDatabase: org.skepsun.kototoro.core.db.MangaDatabase,
    private val epubStorageManager: org.skepsun.kototoro.local.epub.EpubStorageManager,
    private val localStorageManager: org.skepsun.kototoro.local.data.LocalStorageManager,
    private val videoDownloadIndex: VideoDownloadIndex,
    private val torrentStreamService: TorrentStreamService,
    private val translationProcessor: ReaderPageTranslationProcessor,
    private val novelTranslationProcessor: NovelTranslationProcessor,
    private val novelContentLoader: NovelContentLoader,
    private val superResolutionManager: ReaderSuperResolutionManager,
    private val preparedSrRuntime: PreparedSrRuntime,
    private val chapterTranslationStore: ChapterTranslationStore,
    private val queuePreferences: DownloadQueuePreferences,
) : CoroutineWorker(appContext, params) {

    private data class DownloadExecutionContext(
        val executionManga: Content,
        val displayMangaId: Long,
    )

    private data class DownloadResolvedContent(
        val executionManga: Content,
        val executionDetails: Content,
    )

    private val task = DownloadTask(params.inputData)
    private val notificationFactory = notificationFactoryFactory.create(uuid = params.id, isSilent = task.isSilent)
    private val notificationManager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    @Volatile
    private var lastPublishedState: DownloadState? = null
    private val currentState: DownloadState
        get() = checkNotNull(lastPublishedState) {
            "Download state was never published for work $id (an error was thrown before the first publishState)"
        }

    private val etaEstimator = RealtimeEtaEstimator()
    private val notificationThrottler = Throttler(400)

    private suspend fun resolveExecutionContext(executionManga: Content): DownloadExecutionContext {
        val displayMangaId = task.displayMangaId
            ?: mangaDataRepository.findDisplayContentById(executionManga.id, withChapters = false)?.id
            ?: executionManga.id
        return DownloadExecutionContext(
            executionManga = executionManga,
            displayMangaId = displayMangaId,
        )
    }

    private suspend fun resolveExecutionContent(executionManga: Content): DownloadResolvedContent {
        if (executionManga.isLocal) {
            val remoteExecutionManga = localContentRepository.getRemoteContent(executionManga)
                ?: error("Cannot obtain remote manga instance")
            val repo = mangaRepositoryFactory.createWithDiagnostics(remoteExecutionManga.source).requireAvailableRepository(
                tag = "DownloadWorker",
                prefix = "resolveExecutionContent_repository_unavailable",
            ) { "Download source ${remoteExecutionManga.source.name} is not available" }
            val executionDetails = if (
                remoteExecutionManga.chapters.isNullOrEmpty() ||
                remoteExecutionManga.description.isNullOrEmpty()
            ) {
                repo.getDetails(remoteExecutionManga)
            } else {
                remoteExecutionManga
            }
            return DownloadResolvedContent(
                executionManga = remoteExecutionManga,
                executionDetails = executionDetails,
            )
        }
        val executionDetails = if (
            executionManga.chapters.isNullOrEmpty() ||
            executionManga.description.isNullOrEmpty()
        ) {
            val repo = mangaRepositoryFactory.createWithDiagnostics(executionManga.source).requireAvailableRepository(
                tag = "DownloadWorker",
                prefix = "resolveExecutionContent_repository_unavailable",
            ) { "Download source ${executionManga.source.name} is not available" }
            repo.getDetails(executionManga)
        } else {
            executionManga
        }
        return DownloadResolvedContent(
            executionManga = executionManga,
            executionDetails = executionDetails,
        )
    }

    override suspend fun doWork(): Result = withContext(org.skepsun.kototoro.core.parser.legado.RequestPriority(org.skepsun.kototoro.core.parser.legado.RequestPriority.BACKGROUND)) {
        setForeground(getForegroundInfo())
        val executionManga = mangaDataRepository.findContentById(task.executionMangaId, withChapters = true) ?: return@withContext Result.failure()
        val executionContext = resolveExecutionContext(executionManga)
        publishState(
            DownloadState(
                manga = executionContext.executionManga,
                displayMangaId = executionContext.displayMangaId,
                isIndeterminate = true,
                taskKind = task.kind,
            ).also { lastPublishedState = it },
        )
        Log.i(
            "DownloadWorker",
            "doWork start: workId=$id mangaId=${executionContext.executionManga.id} title=${executionContext.executionManga.title} " +
                "displayMangaId=${executionContext.displayMangaId} kind=${task.kind} " +
                "chapters=${executionContext.executionManga.chapters?.size ?: 0} taskChapters=${task.executionChapterIds?.size ?: -1}",
        )

        queuePreferences.registerActive(id, task.isPaused)

        val pausingHandle = PausingHandle()
        if (task.isPaused) {
            Log.i("DownloadWorker", "doWork start paused: workId=$id mangaId=${executionContext.executionManga.id}")
            pausingHandle.pause()
        }

        val pausingReceiver = PausingReceiver(id, pausingHandle)
        ContextCompat.registerReceiver(
            applicationContext,
            pausingReceiver,
            PausingReceiver.createIntentFilter(id),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )

        try {
            withContext(pausingHandle) {
                checkIsPaused()
                when (task.kind) {
                    DownloadTaskKind.DOWNLOAD -> {
                        val resolvedContent = resolveExecutionContent(executionContext.executionManga)
                        val storedExecutionDetails = mangaDataRepository.storeContentAndReturn(
                            resolvedContent.executionDetails,
                            replaceExisting = true,
                        )
                        val storedResolvedContent = resolvedContent.copy(executionDetails = storedExecutionDetails)
                        publishExecutionDetailsState(storedExecutionDetails)
                        Log.i("DownloadWorker", "doWork before downloadContentImpl: workId=$id mangaId=${executionContext.executionManga.id}")
                        val downloadedIds = getDoneChapters(storedExecutionDetails)
                        Log.i(
                            "DownloadWorker",
                            "doWork after getDoneChapters: downloadedIds=${downloadedIds.size} workId=$id mangaId=${executionContext.executionManga.id}",
                        )
                        downloadContentImpl(
                            subject = executionContext.executionManga,
                            resolvedContent = storedResolvedContent,
                            task = task,
                            excludedIds = downloadedIds,
                        )
                        Log.i("DownloadWorker", "doWork after downloadContentImpl: workId=$id mangaId=${executionContext.executionManga.id}")
                    }

                    DownloadTaskKind.TRANSLATE -> {
                        Log.i(
                            "DownloadWorker",
                            "doWork before translateContentImpl: workId=$id mangaId=${executionContext.executionManga.id}",
                        )
                        translateContentImpl(executionContext, task)
                        Log.i(
                            "DownloadWorker",
                            "doWork after translateContentImpl: workId=$id mangaId=${executionContext.executionManga.id}",
                        )
                    }

                    DownloadTaskKind.PREPARE_TRANSLATION,
                    DownloadTaskKind.PREPARE_PERSISTENT_SUPER_RESOLUTION,
                    DownloadTaskKind.PREPARE_SUPER_RESOLUTION -> {
                        Log.i(
                            "DownloadWorker",
                            "doWork before prepareContentImpl: workId=$id mangaId=${executionContext.executionManga.id} kind=${task.kind}",
                        )
                        if (task.kind == DownloadTaskKind.PREPARE_SUPER_RESOLUTION) {
                            // Super resolution can be requested for chapters that are not on disk yet.
                            ensureChapterSourcesDownloaded(executionContext.executionManga, task)
                        }
                        prepareContentImpl(executionContext.executionManga, task)
                        Log.i(
                            "DownloadWorker",
                            "doWork after prepareContentImpl: workId=$id mangaId=${executionContext.executionManga.id} kind=${task.kind}",
                        )
                    }
                }
            }
            queuePreferences.remove(id)
            Result.success(currentState.toWorkData())
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                val notification = notificationFactory.create(currentState.copy(isStopped = true))
                notificationManager.notify(id.hashCode(), notification)
            }
            throw e
        } catch (e: Exception) {
            Log.e(
                "DownloadWorker",
                "doWork failed: workId=$id mangaId=${task.executionMangaId} error=${e.javaClass.simpleName} msg=${e.message}",
                e,
            )
            e.printStackTraceDebug()
            if (DownloadPolicy.shouldRetry(e) && runAttemptCount < DownloadPolicy.MAX_WORK_RETRIES) {
                Log.w("DownloadWorker", "Retrying work due to IOException: ${e.message}", e)
                return@withContext Result.retry()
            }
            Result.failure(
                currentState.copy(
                    error = e,
                    errorMessage = e.getDisplayMessage(applicationContext.resources),
                    eta = -1L,
                    isStuck = false,
                ).toWorkData(),
            )
        } finally {
            queuePreferences.resetAcquired(id)
            ActiveDownloadRegistry.unregister(id)
            try {
                applicationContext.unregisterReceiver(pausingReceiver)
            } catch (_: Exception) {
            }
            notificationManager.cancel(id.hashCode())
        }
    }

    override suspend fun getForegroundInfo() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        ForegroundInfo(
            id.hashCode(),
            notificationFactory.create(lastPublishedState),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
        )
    } else {
        ForegroundInfo(
            id.hashCode(),
            notificationFactory.create(lastPublishedState),
        )
    }

    private suspend fun downloadContentImpl(
        subject: Content,
        resolvedContent: DownloadResolvedContent,
        task: DownloadTask,
        excludedIds: Set<Long>,
    ) {
        val contentType = subject.source.getContentType()
        if (!EditionProfile.isPure && (contentType == ContentType.VIDEO || contentType == ContentType.HENTAI_VIDEO)) {
            downloadVideoImpl(subject, task, excludedIds)
            return
        }
        Log.d("DownloadWorker", "downloadContentImpl start: mangaId=${subject.id} title=${subject.title} excluded=${excludedIds.size}")
        val chaptersToSkip = excludedIds.toMutableSet()
        mangaLock.withLock(subject) {
            var rootCandidates = localContentRepository.getOutputDirCandidates(subject, task.destination)
            val primaryRoot = checkNotNull(rootCandidates.firstOrNull()) {
                applicationContext.getString(R.string.cannot_find_available_storage)
            }
            val destination = File(applicationContext.cacheDir, "downloads").apply { mkdirs() }
            Log.d("DownloadWorker", "downloadContentImpl outputDir=${primaryRoot.displayPath}")
            var output: LocalContentOutput? = null
            try {
                val executionManga = resolvedContent.executionManga
                val executionDetails = resolvedContent.executionDetails
                val repo = mangaRepositoryFactory.createWithDiagnostics(executionManga.source).requireAvailableRepository(
                    tag = "DownloadWorker",
                    prefix = "downloadContentImpl_repository_unavailable",
                ) { "Download source ${executionManga.source.name} is not available" }
                Log.d("DownloadWorker", "downloadContentImpl repo=${repo.source.name}")
                Log.d("DownloadWorker", "downloadContentImpl detailsChapters=${executionDetails.chapters?.size ?: 0}")
                val contentType = executionDetails.source.getContentType()
                val isNovel = !EditionProfile.isPure && (when (contentType) {
                    ContentType.NOVEL, ContentType.HENTAI_NOVEL -> true
                    else -> false
                } || executionDetails.source.name.uppercase() in setOf("BILINOVEL", "LKNOVEL_US", "LIGHTNOVEL_WIKI", "NOVELIA", "WENKU8", "BIQUGE") ||
                    executionDetails.source.name.startsWith("JSON_LEGADO", ignoreCase = true))

                // 检测是否包含电子书章节（仅小说需要，漫画全量扫描会导致长时间阻塞）
                // 优先用解析器填充的规范化格式候选；旧解析器回退 pages.preview 标记
                val hasEbookChapters = if (isNovel) {
                    runCatchingCancellable {
                        val fullChapters = executionDetails.chapters ?: emptyList()
                        val chaptersToCheck = getChapters(executionDetails, task).take(3)
                        chaptersToCheck.any { chapter ->
                            if (chapter.value.ebookFormats.isNotEmpty()) {
                                return@any chapter.value.isEbookChapter()
                            }
                            val currentInFull = fullChapters.indexOfFirst { it.id == chapter.value.id }
                            val nextChapterUrl = if (currentInFull != -1) fullChapters.getOrNull(currentInFull + 1)?.url else null
                            val pages = repo.getPages(chapter.value, nextChapterUrl)
                            chapter.value.isEbookChapter(pages)
                        }
                    }.getOrNull() ?: false
                } else {
                    false
                }

                // 如果包含电子书章节，强制使用MULTIPLE_CBZ格式
                val downloadFormat = if (hasEbookChapters) {
                    println("DownloadWorker: Detected ebook chapters, using MULTIPLE_CBZ format")
                    android.util.Log.i("DownloadWorker", "Detected ebook chapters, automatically using MULTIPLE_CBZ format for proper chapter extraction")
                    DownloadFormat.MULTIPLE_CBZ
                } else {
                    task.format ?: settings.preferredDownloadFormat
                }
                Log.d("DownloadWorker", "downloadContentImpl isNovel=$isNovel hasEbookChapters=$hasEbookChapters format=$downloadFormat")

                if (isNovel && !hasEbookChapters) {
                    // 小说优先写入专用目录，其余候选保留以便专用目录实际不可写时回退
                    val novelPreferred = listOfNotNull(localStorageManager.getDefaultNovelWriteableRoot()) +
                        localStorageManager.getNovelWriteableRoots()
                    rootCandidates = (novelPreferred + rootCandidates).distinct()
                    Log.d("DownloadWorker", "downloadContentImpl novel outputDir=${rootCandidates.firstOrNull()?.displayPath}")
                }

                suspend fun openOutput(): LocalContentOutput {
                    output?.let { return it }
                    val target = createOutputWithFallback(
                        candidates = rootCandidates,
                        manga = executionDetails,
                        format = downloadFormat,
                        cacheDir = applicationContext.cacheDir,
                    )
                    output = target
                    val coverUrl = executionDetails.largeCoverUrl.ifNullOrEmpty { executionDetails.coverUrl }
                    if (!coverUrl.isNullOrEmpty()) {
                        downloadFile(repo, coverUrl, destination, isCover = true).let { file ->
                            target.addCover(file, getMediaType(coverUrl, file))
                            file.deleteAwait()
                        }
                    }
                    return target
                }
                if (isNovel && !hasEbookChapters) {
                    // A repository can return empty HTML. Do not create the target file/directory
                    // (or write its cover) until a readable chapter is available.
                    val isPartial = downloadNovelChapters(executionDetails, task, repo, destination, ::openOutput, chaptersToSkip)
                    val localContent = output?.let { target ->
                        target.mergeWithExisting()
                        target.finish()
                        LocalContentParser(target.rootFile, applicationContext.cacheDir).getContent(withDetails = true).also {
                            localContentRepository.findSavedContent(executionDetails)
                            localStorageChanges.emit(it)
                        }
                    } ?: localContentRepository.findSavedContent(executionDetails)
                    publishState(
                        currentState.copy(
                            localContent = localContent,
                            eta = -1L,
                            isStuck = false,
                            isPartial = isPartial,
                            isCompleted = true,
                        ),
                    )
                    return@withLock
                }
                val standardOutput = openOutput()
                processStandardChapters(executionDetails, task, repo, destination, chaptersToSkip, standardOutput)
                publishState(currentState.copy(isIndeterminate = true, eta = -1L, isStuck = false))
                standardOutput.mergeWithExisting()
                standardOutput.finish()
                val localContent = LocalContentParser(standardOutput.rootFile, applicationContext.cacheDir).getContent(withDetails = true)
                // 刷新缓存
                localContentRepository.findSavedContent(executionDetails)
                localStorageChanges.emit(localContent)
                if (task.kind == DownloadTaskKind.PREPARE_SUPER_RESOLUTION) {
                    // Downloading originals is only the first phase. A localContent/completed flag here
                    // makes notifications terminal before a single page has been upscaled.
                    publishState(currentState.copy(downloadedChapters = 0, isIndeterminate = true, eta = -1L, isStuck = false))
                } else {
                    publishState(currentState.copy(localContent = localContent, eta = -1L, isStuck = false, isCompleted = true))
                }
            } catch (e: Exception) {
                Log.e(
                    "DownloadWorker",
                    "downloadContentImpl failed: mangaId=${subject.id} title=${subject.title} error=${e.javaClass.simpleName} msg=${e.message}",
                    e,
                )
                if (e !is CancellationException) {
                    publishState(
                        currentState.copy(
                            error = e,
                            errorMessage = e.getDisplayMessage(applicationContext.resources),
                        ),
                    )
                }
                throw e
            } finally {
                withContext(NonCancellable) {
                    output?.closeQuietly()
                    output?.cleanup()
                    val tempFiles = destination.listFiles(TempFileFilter())
                    if (tempFiles != null) {
                        for (file in tempFiles) {
                            runCatchingCancellable { file.deleteAwait() }
                        }
                    }
                }
            }
        }
    }

    /**
     * Background "translate chapter" job.
     *
     * Unlike [prepareContentImpl] it does not assume the chapters are already on disk: when the user taps
     * translate on a remote chapter it downloads it first, then translates the chapter as a whole so the
     * bubble texts of all pages go out in a few requests instead of one batch per page.
     */
    private suspend fun translateContentImpl(
        context: DownloadExecutionContext,
        task: DownloadTask,
    ) {
        if (EditionProfile.isPure) throw UnsupportedOperationException("translateContentImpl is not part of this edition")
        val subject = context.executionManga
        val contentType = subject.source.getContentType()
        check(contentType != ContentType.VIDEO && contentType != ContentType.HENTAI_VIDEO) {
            "Video content does not support translation"
        }
        ensureChapterSourcesDownloaded(subject, task)
        val storedContent = checkNotNull(mangaDataRepository.findContentById(task.executionMangaId, withChapters = true)) {
            "Cannot load content ${task.executionMangaId}"
        }
        val selection = selectTranslationChapters(
            storedContent = storedContent,
            requestedChapters = getChapters(storedContent, task),
            preparedChapters = { resolvePreparationChapters(storedContent, task) },
            loadLocalCopy = { runCatchingCancellable { localContentRepository.getDetails(storedContent) }.getOrNull() },
            isEligible = ::isPreparationChapterEligible,
        )
        val workContent = selection.workContent
        val chapters = selection.chapters
        val forceRetranslation = task.isRetranslation
        val languagePair = resolveChapterTranslationLanguagePair(
            preferredSourceLanguage = settings.readerTranslationSourceLanguage,
            contentLanguage = storedContent.source.getLocale()?.language,
            targetLanguage = settings.readerTranslationTargetLanguage,
        )
        Log.i(
            "DownloadWorker",
            "translateContentImpl start: mangaId=${context.displayMangaId} chapters=${chapters.size} " +
                "pair=${languagePair.first}->${languagePair.second}",
        )
        val isNovel = contentType == ContentType.NOVEL || contentType == ContentType.HENTAI_NOVEL
        if (!settings.isRemoteTranslationAllowed(isNovel = isNovel)) {
            Log.w(
                "DownloadWorker",
                "translateContentImpl skipped: remote translation endpoint not consented (mangaId=${context.displayMangaId})",
            )
            publishState(
                currentState.copy(
                    isIndeterminate = false,
                    eta = -1L,
                    isStuck = false,
                    isCompleted = true,
                ),
            )
            return
        }
        val requestedIds = task.executionChapterIds?.toList().orEmpty()
        val referencesById = task.executionChapterRefs.orEmpty().associateBy { it.id }
        val queued = LinkedHashMap<Long, ContentChapter>()
        for (chapter in chapters.map { it.value }) {
            val queueId = requestedIds.firstOrNull { it == chapter.id }
                ?: requestedIds.firstOrNull { key ->
                    key !in queued && referencesById[key]?.let { chapterExecutionIdentityMatches(it, chapter) } == true
                }
                ?: chapter.id
            queued[queueId] = chapter
        }
        val queueIds = (requestedIds + queued.keys).distinct().filter(queued::containsKey)
        mangaLock.withLock(storedContent) {
            if (isNovel && forceRetranslation) novelTranslationProcessor.clearCache()
            val novelRepo = if (isNovel) {
                mangaRepositoryFactory.createWithDiagnostics(workContent.source).requireAvailableRepository(
                    tag = "DownloadWorker",
                    prefix = "translateNovelParagraphs_repository_unavailable",
                ) { "Translation source ${workContent.source.name} is not available" }
            } else {
                null
            }
            var completed = 0
            while (true) {
                checkIsPaused()
                val chapterId = queuePreferences.acquireNext(id, queueIds) ?: break
                val chapter = queued.getValue(chapterId)
                val total = completed + 1 + queuePreferences.pending(id, queueIds).size
                publishState(currentState.copy(currentChapterTitle = chapter.title))
                if (novelRepo != null) {
                    val novelLanguages = settings.readerTranslationSourceLanguage to settings.readerTranslationTargetLanguage
                    translateNovelParagraphs(novelRepo, workContent, chapter, completed, total, novelLanguages)
                    chapterTranslationStore.markPrepared(
                        mangaId = context.displayMangaId,
                        chapterId = chapter.id,
                        key = settings.resolveChapterTranslationKey(
                            sourceLang = languagePair.first,
                            targetLang = languagePair.second,
                        ),
                        pages = 0,
                    )
                } else {
                    translateMangaChapter(context, chapter, completed, total, languagePair, forceRetranslation)
                }
                publishTranslationChapterState(completed, total)
                completed++
            }
        }
        publishState(
            currentState.copy(
                isIndeterminate = false,
                eta = -1L,
                isStuck = false,
                isCompleted = true,
            ),
        )
    }

    /**
     * Downloads the requested chapters that are not on disk yet, so translating or preparing super resolution
     * works as "download if needed, then process".
     */
    private suspend fun ensureChapterSourcesDownloaded(
        subject: Content,
        task: DownloadTask,
    ) {
        val requestedChapterIds = task.executionChapterIds?.toSet().orEmpty()
        if (requestedChapterIds.isEmpty()) return
        val downloadedChapterIds = getDoneChapters(subject)
        val missingChapterIds = requestedChapterIds - downloadedChapterIds
        if (missingChapterIds.isEmpty()) return
        Log.i(
            "DownloadWorker",
            "ensureChapterSourcesDownloaded downloading ${missingChapterIds.size} missing chapter(s) " +
                "mangaId=${subject.id} kind=${task.kind}",
        )
        val resolvedContent = resolveExecutionContent(subject)
        val storedExecutionDetails = mangaDataRepository.storeContentAndReturn(
            resolvedContent.executionDetails,
            replaceExisting = true,
        )
        downloadContentImpl(
            subject = resolvedContent.executionManga,
            resolvedContent = resolvedContent.copy(executionDetails = storedExecutionDetails),
            task = task,
            excludedIds = downloadedChapterIds,
        )
    }

    private suspend fun translateMangaChapter(
        context: DownloadExecutionContext,
        chapter: ContentChapter,
        chapterIndex: Int,
        totalChapters: Int,
        languagePair: Pair<String, String>,
        forceRefresh: Boolean = false,
    ) {
        val pages = loadLocalPages(chapter)
        if (pages.isEmpty()) {
            Log.w("DownloadWorker", "translateContentImpl chapter without pages id=${chapter.id}")
            return
        }
        val pageSources = ArrayList<ReaderPageTranslationProcessor.ChapterPageSource>(pages.size)
        for (page in pages) {
            val sourceUri = resolvePreparationPageUri(page)
            if (sourceUri == null) {
                Log.w("DownloadWorker", "translateContentImpl cannot resolve page uri=${page.url}")
                continue
            }
            pageSources += ReaderPageTranslationProcessor.ChapterPageSource(
                page = page,
                sourceUri = prepareTranslationInputUri(sourceUri),
            )
        }
        if (pageSources.isEmpty()) {
            Log.w("DownloadWorker", "translateContentImpl no usable page for chapter id=${chapter.id}")
            return
        }
        val translationKey = settings.resolveChapterTranslationKey(
            sourceLang = languagePair.first,
            targetLang = languagePair.second,
        )
        chapterTranslationStore.markProgress(
            mangaId = context.displayMangaId,
            chapterId = chapter.id,
            key = translationKey,
            donePages = 0,
            totalPages = pageSources.size,
        )
        val bookKey = "${context.executionManga.source.name}:${context.executionManga.id}"
        val outcome = translationProcessor.translateChapterPages(
            pages = pageSources,
            forceRefresh = forceRefresh,
            bookKey = bookKey,
            onProgress = { phase, index, total ->
                checkIsPaused()
                if (phase == ReaderPageTranslationProcessor.ChapterTranslationPhase.RENDER) {
                    chapterTranslationStore.markProgress(
                        mangaId = context.displayMangaId,
                        chapterId = chapter.id,
                        key = translationKey,
                        donePages = index + 1,
                        totalPages = pageSources.size,
                    )
                }
                publishState(
                    currentState.copy(
                        totalChapters = totalChapters,
                        currentChapter = chapterIndex,
                        totalPages = total,
                        currentPage = index,
                        isIndeterminate = phase == ReaderPageTranslationProcessor.ChapterTranslationPhase.TRANSLATE,
                        eta = -1L,
                        isStuck = false,
                    ),
                )
            },
        )
        Log.i(
            "DownloadWorker",
            "translateContentImpl chapter id=${chapter.id} rendered=${outcome.renderedPageIds.size} " +
                "cached=${outcome.cachedPageIds.size} textless=${outcome.textlessPageIds.size} " +
                "failed=${outcome.failedPageIds.size} skipped=${outcome.skippedPageIds.size} " +
                "texts=${outcome.requestedTextCount} translated=${outcome.translatedTextCount}",
        )
        if (outcome.pagesWithTranslation <= 0) return
        chapterTranslationStore.markPrepared(
            mangaId = context.displayMangaId,
            chapterId = chapter.id,
            key = translationKey,
            pages = outcome.pagesTotal,
        )
    }

    private suspend fun publishTranslationChapterState(chapterIndex: Int, totalChapters: Int) {
        publishState(
            currentState.copy(
                totalChapters = totalChapters,
                currentChapter = chapterIndex,
                totalPages = 0,
                currentPage = 0,
                downloadedChapters = chapterIndex + 1,
                isIndeterminate = false,
                eta = -1L,
                isStuck = false,
            ),
        )
    }

    private suspend fun prepareContentImpl(
        subject: Content,
        task: DownloadTask,
    ) {
        if (EditionProfile.isPure) throw UnsupportedOperationException("prepareContentImpl is not part of this edition")
        require(task.kind != DownloadTaskKind.DOWNLOAD) { "Prepare flow cannot use DOWNLOAD task kind" }
        val contentType = subject.source.getContentType()
        mangaLock.withLock(subject) {
            when (contentType) {
                ContentType.NOVEL, ContentType.HENTAI_NOVEL -> {
                    check(task.kind == DownloadTaskKind.PREPARE_TRANSLATION) {
                        "Novel content only supports translation preparation"
                    }
                    prepareNovelTranslation(subject, task)
                }

                ContentType.VIDEO, ContentType.HENTAI_VIDEO -> {
                    error("Video content does not support preparation tasks")
                }

                else -> {
                    if (task.kind == DownloadTaskKind.PREPARE_PERSISTENT_SUPER_RESOLUTION) {
                        preparePersistentManga(subject, task)
                    } else {
                        prepareMangaContent(subject, task)
                    }
                }
            }
        }
    }

    private suspend fun preparePersistentManga(manga: Content, task: DownloadTask) {
        check(preparedSrRuntime.enabled) { applicationContext.getString(R.string.persistent_sr_quota_required) }
        // Room deliberately omits the chapter list for local catalogue entries. Reopen the
        // actual work (not a name/number match or the task's possibly truncated URL hints).
        val source = if (manga.isLocal && manga.chapters.isNullOrEmpty()) {
            manga.copy(chapters = LocalContentParser(manga.url.toUri()).getPersistentPreparationCatalogue())
        } else manga
        val requested = getChapters(source, task)
        val local = if (requested.all { isLocalChapterUrl(it.value.url) }) requested else {
            val matches = if (source.isLocal) emptyMap() else localContentRepository
                .indexedPersistentPreparationChapters(source.id).groupBy { it.id }
            requested.map { item ->
                if (isLocalChapterUrl(item.value.url)) item else {
                    val archived = matches[item.value.id]?.singleOrNull()?.takeIf { isLocalChapterUrl(it.url) }
                    checkNotNull(archived) { applicationContext.getString(R.string.persistent_sr_download_required) }
                    IndexedValue(item.index, archived)
                }
            }
        }
        // The generic downloader can rematch renamed chapters heuristically. Retained
        // outputs require the exact IDs selected by the user as well as verified ZIP pages.
        val selected = task.executionChapterIds?.toSet().orEmpty()
        check(selected.isNotEmpty() && requested.map { it.value.id }.toSet() == selected &&
            local.zip(requested).all { (archive, original) -> archive.value.id == original.value.id }) {
            applicationContext.getString(R.string.persistent_sr_download_required)
        }
        // Preserve the requested order. The owner is the original
        // source/work/chapter ID, not a re-keyed local chapter or its archive filename.
        val model = getSuperResolutionModelId()
        val noise = settings.readerSuperResolutionNoiseLevel
        val quality = settings.readerSuperResolutionOutputQuality
        for ((index, chapter) in local.withIndex()) {
            val pages = LocalContentParser(chapter.value.url.toUri()).getSeekableArchivePages(chapter.value)
            val owner = PreparedSrIdentity.owner(manga.source.name, manga.id, requested[index].value.id)
            preparedSrRuntime.prepare(owner, pages.map { it.url.toUri() }, model, noise, quality) { page ->
                checkIsPaused()
                publishState(currentState.copy(
                    totalChapters = local.size, currentChapter = index, totalPages = pages.size,
                    currentPage = page, isIndeterminate = false, eta = -1L, isStuck = false,
                ))
            }
            publishState(currentState.copy(downloadedChapters = index + 1))
        }
        publishState(currentState.copy(isCompleted = true, isIndeterminate = false, eta = -1L, isStuck = false))
    }

    private suspend fun prepareMangaContent(
        manga: Content,
        task: DownloadTask,
    ) {
        if (task.kind == DownloadTaskKind.PREPARE_TRANSLATION &&
            (EditionProfile.isPure || !settings.isRemoteTranslationAllowed(isNovel = false))
        ) {
            Log.w("DownloadWorker", "prepareMangaContent skipped: remote translation disabled or not consented")
            publishState(
                currentState.copy(
                    isIndeterminate = false,
                    eta = -1L,
                    isStuck = false,
                    isCompleted = true,
                ),
            )
            return
        }
        val chapters = resolvePreparationChapters(manga, task)
        check(chapters.any { isPreparationChapterEligible(it.value) }) {
            "No downloaded chapter to prepare for ${manga.title}"
        }
        val srOutputs = PreparedSuperResolutionOutputs()
        var unavailableSrChapters = 0
        for ((chapterIndex, chapter) in chapters.withIndex()) {
            checkIsPaused()
            if (!isPreparationChapterEligible(chapter.value)) {
                // Its download failed or was skipped; the other chapters are still worth preparing.
                if (task.kind == DownloadTaskKind.PREPARE_SUPER_RESOLUTION) unavailableSrChapters++
                Log.w("DownloadWorker", "prepareMangaContent skips chapter without local copy id=${chapter.value.id}")
                continue
            }
            val pages = loadLocalPages(chapter.value)
            check(pages.isNotEmpty()) { "No local pages found for chapter ${chapter.value.title ?: chapter.value.id}" }
            for ((pageIndex, page) in pages.withIndex()) {
                checkIsPaused()
                publishState(
                    currentState.copy(
                        totalChapters = chapters.size,
                        currentChapter = chapterIndex,
                        totalPages = pages.size,
                        currentPage = pageIndex,
                        isIndeterminate = false,
                        eta = -1L,
                        isStuck = false,
                    ),
                )
                when (task.kind) {
                    DownloadTaskKind.PREPARE_TRANSLATION -> {
                        val sourceUri = resolvePreparationPageUri(page)
                            ?: error("Cannot resolve page uri for ${page.url}")
                        val translationInputUri = prepareTranslationInputUri(sourceUri)
                        translationProcessor.process(
                            page = page,
                            sourceUri = translationInputUri,
                            forceEnabled = true,
                            bookKey = "${manga.source.name}:${manga.id}",
                        )
                    }

                    DownloadTaskKind.PREPARE_SUPER_RESOLUTION -> {
                        // Archive pages keep their archive URI so the result is keyed like the reader's lookup.
                        val pageUri = page.url.toUri()
                        val sourceUri = pageUri.takeIf { it.isZipUri() || it.isContentZipUri() }
                            ?: resolvePreparationPageUri(page)
                            ?: error("Cannot resolve page uri for ${page.url}")
                        val output = superResolutionManager.processImage(
                            originalUri = sourceUri,
                            modelId = getSuperResolutionModelId(),
                            noiseLevel = settings.readerSuperResolutionNoiseLevel,
                            cacheLimitMb = settings.readerSuperResolutionCacheLimitMb,
                            outputQuality = settings.readerSuperResolutionOutputQuality,
                        )
                        check(srOutputs.record(output?.toFile())) {
                            applicationContext.getString(
                                R.string.sr_preparation_page_unavailable, chapterIndex + 1, pageIndex + 1,
                            )
                        }
                    }

                    DownloadTaskKind.PREPARE_PERSISTENT_SUPER_RESOLUTION -> error("Wrong persistent preparation path")
                    DownloadTaskKind.DOWNLOAD,
                    DownloadTaskKind.TRANSLATE -> Unit
                }
            }
            publishState(
                currentState.copy(
                    downloadedChapters = currentState.downloadedChapters + 1,
                ),
            )
        }
        check(unavailableSrChapters == 0) {
            applicationContext.getString(R.string.sr_preparation_missing_chapters, unavailableSrChapters)
        }
        val missing = srOutputs.missingCount()
        check(missing == 0) { applicationContext.getString(R.string.sr_preparation_outputs_evicted, missing) }
        publishState(
            currentState.copy(
                isIndeterminate = false,
                eta = -1L,
                isStuck = false,
                isCompleted = true,
            ),
        )
    }

    private suspend fun prepareNovelTranslation(
        manga: Content,
        task: DownloadTask,
    ) {
        if (EditionProfile.isPure || !settings.isRemoteTranslationAllowed(isNovel = true)) {
            Log.w("DownloadWorker", "prepareNovelTranslation skipped: remote translation disabled or not consented")
            publishState(currentState.copy(isIndeterminate = false, eta = -1L, isStuck = false, isCompleted = true))
            return
        }
        val chapters = getChapters(manga, task)
        val repo = mangaRepositoryFactory.createWithDiagnostics(manga.source).requireAvailableRepository(
            tag = "DownloadWorker",
            prefix = "prepareNovelTranslation_repository_unavailable",
        ) { "Prepare translation source ${manga.source.name} is not available" }
        val languages = settings.readerTranslationSourceLanguage to settings.readerTranslationTargetLanguage
        for ((chapterIndex, chapter) in chapters.withIndex()) {
            checkIsPaused()
            translateNovelParagraphs(repo, manga, chapter.value, chapterIndex, chapters.size, languages)
        }
        publishState(currentState.copy(isIndeterminate = false, eta = -1L, isStuck = false, isCompleted = true))
    }

    private suspend fun translateNovelParagraphs(
        repository: ContentRepository,
        manga: Content,
        chapter: ContentChapter,
        chapterIndex: Int,
        totalChapters: Int,
        languages: Pair<String, String>,
    ) {
        val content = novelContentLoader.loadChapterContent(repository = repository, chapter = chapter)
        val totalParagraphs = NovelParagraphSplitter.split(content)
            .count { it.type == NovelParagraphType.TEXT && it.originalText.isNotBlank() }
            .coerceAtLeast(1)
        val novelSettings = NovelReaderSettings.load(applicationContext)
        novelTranslationProcessor.translateChapterFlow(
            chapterIndex = chapterIndex,
            content = content,
            sourceLang = languages.first,
            targetLang = languages.second,
            displayMode = novelSettings.translationDisplayMode,
            bookKey = "${manga.source.name}:${manga.id}",
            style = novelSettings.translationStyle,
            customPrompt = novelSettings.translationCustomPrompt,
        ).collect { translation ->
            checkIsPaused()
            val translatedCount = translation.translations.size.coerceAtMost(totalParagraphs)
            publishState(
                currentState.copy(
                    totalChapters = totalChapters,
                    currentChapter = chapterIndex,
                    totalPages = totalParagraphs,
                    currentPage = translatedCount.coerceAtLeast(1) - 1,
                    isIndeterminate = false,
                    eta = -1L,
                    isStuck = false,
                    downloadedChapters = if (translation.isComplete) chapterIndex + 1 else chapterIndex,
                ),
            )
        }
    }

    /**
     * The requested chapters, with those downloaded by this task swapped for their local copies: the stored record
     * still lists the source chapter for them, and only the local copy has pages to read. Local chapters keep the
     * source chapter's id, or are matched by number or title the way the details screen merges them.
     */
    private suspend fun resolvePreparationChapters(
        manga: Content,
        task: DownloadTask,
    ): List<IndexedValue<ContentChapter>> {
        val requested = getChapters(manga, task)
        if (requested.all { isPreparationChapterEligible(it.value) }) {
            return requested
        }
        val stored = mangaDataRepository.findContentById(task.executionMangaId, withChapters = true) ?: manga
        val localChapters = runCatchingCancellable { localContentRepository.getDetails(stored) }
            .getOrNull()?.chapters.orEmpty()
        return requested.map { item ->
            val chapter = item.value
            if (isPreparationChapterEligible(chapter)) {
                return@map item
            }
            val local = matchLocalChapter(chapter, localChapters)
            if (local != null) IndexedValue(item.index, local) else item
        }
    }

    private suspend fun loadLocalPages(chapter: ContentChapter): List<ContentPage> {
        check(isPreparationChapterEligible(chapter)) {
            "Chapter ${chapter.id} is not downloaded or local"
        }
        return LocalContentParser(chapter.url.toUri()).getPages(chapter)
    }

    private fun isPreparationChapterEligible(chapter: ContentChapter): Boolean {
        return chapter.source.isLocal || isLocalChapterUrl(chapter.url)
    }

    private fun isLocalChapterUrl(url: String): Boolean {
        return url.startsWith("file:") ||
            url.startsWith("zip:") ||
            url.startsWith("file+zip:") ||
            url.startsWith("content+zip:") ||
            url.startsWith("file+pdf:") ||
            url.startsWith("content+pdf:") ||
            url.startsWith("content:") ||
            url.startsWith("epub:") ||
            url.startsWith("localepub:")
    }

    private suspend fun resolvePreparationPageUri(page: ContentPage): Uri? {
        val uri = page.url.toUri()
        return when {
            uri.isFileUri() -> uri
            uri.isZipUri() -> cacheZipPage(uri)
            uri.isContentZipUri() -> cacheContentZipPage(uri)
            uri.isPdfPageUri() -> cachePdfPage(uri)
            uri.scheme == "content" || uri.scheme == "android.resource" -> cacheContentUri(page.url, uri)
            uri.scheme == "data" -> cacheDataUri(page.url)
            else -> null
        }
    }

    private suspend fun cacheZipPage(uri: Uri): Uri? {
        cache[uri.toString()]?.let { return it.toUri() }
        return runCatching {
            val zipFile = when (uri.scheme) {
                "file+zip" -> File(uri.host.orEmpty() + uri.path.orEmpty())
                else -> File(uri.schemeSpecificPart)
            }
            ZipFile(zipFile).use { zip ->
                val entry = zip.getEntry(uri.fragment) ?: return@runCatching null
                BitmapDecoderCompat.decode(
                    zip.getInputStream(entry),
                    MimeTypes.getMimeTypeFromExtension(entry.name),
                )
            }.use { image ->
                cache.set(uri.toString(), image).toUri()
            }
        }.onFailure {
            it.printStackTraceDebug()
        }.getOrNull()
    }

    private suspend fun cacheContentZipPage(uri: Uri): Uri? {
        cache[uri.toString()]?.let { return it.toUri() }
        val entryName = uri.fragment?.takeIf(String::isNotEmpty) ?: return null
        return runCatching {
            org.skepsun.kototoro.core.util.ContentZipArchive.withEntry(
                applicationContext.contentResolver,
                uri,
            ) { stream ->
                BitmapDecoderCompat.decode(
                    stream,
                    MimeTypes.getMimeTypeFromExtension(entryName),
                )
            }.use { image ->
                cache.set(uri.toString(), image).toUri()
            }
        }.onFailure {
            it.printStackTraceDebug()
        }.getOrNull()
    }

    private suspend fun cachePdfPage(uri: Uri): Uri? {
        cache[uri.toString()]?.let { return it.toUri() }
        return runCatching {
            val bitmap = org.skepsun.kototoro.local.data.LocalPdfPages.renderPage(
                contentResolver = applicationContext.contentResolver,
                pageUri = uri,
            )
            try {
                cache.set(uri.toString(), bitmap).toUri()
            } finally {
                bitmap.recycle()
            }
        }.onFailure {
            it.printStackTraceDebug()
        }.getOrNull()
    }

    private suspend fun cacheContentUri(cacheKey: String, uri: Uri): Uri? {
        cache[cacheKey]?.let { return it.toUri() }
        return runCatching {
            val type = applicationContext.contentResolver.getType(uri)?.toMimeTypeOrNull()
            applicationContext.contentResolver.openInputStream(uri)?.use { input ->
                cache.set(cacheKey, input.source(), type).toUri()
            }
        }.onFailure {
            it.printStackTraceDebug()
        }.getOrNull()
    }

    private suspend fun cacheDataUri(dataUrl: String): Uri? {
        cache[dataUrl]?.let { return it.toUri() }
        return runCatching {
            val commaIndex = dataUrl.indexOf(',')
            check(commaIndex != -1) { "Invalid data URL" }
            val header = dataUrl.substring(0, commaIndex)
            val data = dataUrl.substring(commaIndex + 1)
            val isBase64 = header.contains(";base64")
            val contentType = header.substringAfter("data:").substringBefore(";").toMimeTypeOrNull()
            val bytes = if (isBase64) {
                Base64.getDecoder().decode(data)
            } else {
                URLDecoder.decode(data, "UTF-8").toByteArray()
            }
            cache.set(dataUrl, bytes.inputStream().source(), contentType).toUri()
        }.onFailure {
            it.printStackTraceDebug()
        }.getOrNull()
    }

    private suspend fun prepareTranslationInputUri(sourceUri: Uri): Uri {
        if (!settings.isReaderSuperResolutionEnabled) {
            return sourceUri
        }
        return superResolutionManager.processImage(
            originalUri = sourceUri,
            modelId = getSuperResolutionModelId(),
            noiseLevel = settings.readerSuperResolutionNoiseLevel,
            cacheLimitMb = settings.readerSuperResolutionCacheLimitMb,
            outputQuality = settings.readerSuperResolutionOutputQuality,
        ) ?: sourceUri
    }

    private fun getSuperResolutionModelId(): String {
        return if (settings.readerSuperResolutionEngine == "ANIME4K") {
            settings.readerSuperResolutionAnime4kMode
        } else {
            settings.readerSuperResolutionModel
        }
    }

    private suspend fun processStandardChapters(
        mangaDetails: Content,
        task: DownloadTask,
        repo: ContentRepository,
        destination: File,
        chaptersToSkip: MutableSet<Long>,
        output: LocalContentOutput,
    ) {
        val chapters = getChapters(mangaDetails, task)
        Log.d("DownloadWorker", "processStandardChapters total=${chapters.size} mangaId=${mangaDetails.id}")
        for ((chapterIndex, chapter) in chapters.withIndex()) {
            checkIsPaused()

            // Do not fetch a page list for a chapter that is already complete. Apart from
            // wasting a request, several sources rate-limit page-list calls more aggressively
            // than image requests, making resume appear unnecessarily slow.
            if (chaptersToSkip.remove(chapter.value.id)) {
                publishState(currentState.copy(downloadedChapters = currentState.downloadedChapters + 1))
                continue
            }

            val fullChapters = mangaDetails.chapters ?: emptyList()
            val currentInFull = fullChapters.indexOfFirst { it.id == chapter.value.id }
            val nextChapterUrl = if (currentInFull != -1) fullChapters.getOrNull(currentInFull + 1)?.url else null
            val pages = runFailsafe {
                repo.getPages(chapter.value, nextChapterUrl)
            } ?: continue
            if (pages.isEmpty()) {
                Log.d("DownloadWorker", "processStandardChapters empty pages: idx=$chapterIndex title=${chapter.value.title}")
            }

            println("DownloadWorker: Chapter ${chapter.index}: ${chapter.value.title}")
            println("DownloadWorker: Pages count: ${pages.size}")
            if (pages.isNotEmpty()) {
                println("DownloadWorker: First page preview: ${pages[0].preview}")
                println("DownloadWorker: First page url: ${pages[0].url}")
            }

            val ebookFormat = chapter.value.primaryEbookFormat()
                ?: pages.singleOrNull()?.asLegacyEbookFormat()
            val isEbookChapter = chapter.value.isEbookChapter(pages)
            if (isEbookChapter) {
                println("DownloadWorker: EBOOK detected ($ebookFormat)! Using NEW ARCHITECTURE")
                android.util.Log.i("DownloadWorker", "Ebook chapter detected ($ebookFormat), using ebook storage architecture")
                chaptersToSkip.remove(chapter.value.id)

                // Publish initial progress for ebook download
                publishState(currentState.copy(
                    totalChapters = chapters.size,
                    currentChapter = chapterIndex,
                    totalPages = 1,
                    currentPage = 0,
                    isIndeterminate = false
                ))

                val savedEbookFile = runFailsafe {
                    downloadEbookToStorage(
                        manga = mangaDetails,
                        chapter = chapter,
                        page = pages[0],
                        ebookUrl = pages[0].url,
                        destination = destination,
                        repo = repo,
                        format = ebookFormat,
                    )
                }
                if (savedEbookFile != null) {
                    publishState(currentState.copy(
                        downloadedChapters = currentState.downloadedChapters + 1,
                        currentChapter = chapterIndex + 1,
                        currentPage = 1
                    ))
                    android.util.Log.i("DownloadWorker", "Ebook downloaded successfully to ebook storage: $ebookFormat")

                    if (chapter.value.isTextEbookChapter(pages)) {
                        expandTextEbookChapters(mangaDetails, chapter, ebookFormat, output)
                    } else if (chapter.value.isPageEbookChapter(pages)) {
                        persistPageEbookToLocalOutput(
                            chapter = chapter,
                            savedFile = savedEbookFile,
                            format = ebookFormat,
                            destination = destination,
                            output = output,
                        )
                    }
                    android.util.Log.i("DownloadWorker", "Ebook format=$ebookFormat textModality=${chapter.value.isTextEbookChapter(pages)} pageModality=${chapter.value.isPageEbookChapter(pages)}")
                }
                continue
            } else {
                println("DownloadWorker: Not ebook, using normal download")
            }

            val tempDir = File(destination, "tmp_${chapter.value.id}")
            if (!tempDir.exists()) {
                tempDir.mkdirs()
            }

            val pageCounter = AtomicInteger(0)
            val successCounter = AtomicInteger(0)
            channelFlow {
                val semaphore = Semaphore(settings.downloadThreads)
                for ((pageIndex, page) in pages.withIndex()) {
                    checkIsPaused()
                    launch {
                        val prefix = String.format("%04d.", pageIndex)
                        val existingFile = tempDir.listFiles { _, name -> name.startsWith(prefix) }?.firstOrNull()
                        val file = semaphore.withPermit {
                            runFailsafe {
                                if (existingFile != null && existingFile.length() > 0) {
                                    existingFile
                                } else {
                                    val url = repo.getPageUrl(page)
                                            val downloadedFile = cache[url]
                                                ?: downloadFile(repo, url, destination, page = page)
                                            val ext = downloadedFile.extension.takeIf { it != "tmp" } ?: "jpg"
                                            val targetFile = File(tempDir, prefix + ext)
                                            val moved = downloadedFile.extension == "tmp" &&
                                                downloadedFile.parentFile == destination &&
                                                downloadedFile.renameTo(targetFile)
                                            if (!moved) {
                                                downloadedFile.copyTo(targetFile, overwrite = true)
                                            }
                                            if (!moved && downloadedFile.extension == "tmp") {
                                                downloadedFile.deleteAwait()
                                            }
                                    targetFile
                                }
                            }
                        }
                        val success = file?.let { downloadedFile ->
                            // Network permits cover URL resolution and response transfer only;
                            // serialized SAF/ZIP writes must not block other page requests.
                            output.addPage(
                                chapter = chapter,
                                file = downloadedFile,
                                pageNumber = pageIndex,
                                type = getMediaType(downloadedFile.name, downloadedFile),
                            )
                            true
                        } ?: false
                        if (success) {
                            successCounter.incrementAndGet()
                            send(pageIndex)
                        }
                    }
                }
            }.map {
                DownloadProgress(
                    totalChapters = chapters.size,
                    currentChapter = chapterIndex,
                    totalPages = pages.size,
                    currentPage = pageCounter.getAndIncrement(),
                )
            }.withTicker(2L, TimeUnit.SECONDS).collect { progress ->
                publishState(
                    currentState.copy(
                        totalChapters = progress.totalChapters,
                        currentChapter = progress.currentChapter,
                        totalPages = progress.totalPages,
                        currentPage = progress.currentPage,
                        isIndeterminate = false,
                        eta = etaEstimator.getEta(),
                        isStuck = etaEstimator.isStuck(),
                    ),
                )
            }
            if (successCounter.get() == 0) {
                throw IOException("No pages downloaded for chapter: ${chapter.value.title ?: chapter.value.id}")
            }
            if (output.flushChapter(chapter.value)) {
                tempDir.deleteRecursively()
                runCatchingCancellable {
                    localStorageChanges.emit(LocalContentParser(output.rootFile, applicationContext.cacheDir).getContent(withDetails = false))
                }.onFailure(Throwable::printStackTraceDebug)
            }
            publishState(currentState.copy(downloadedChapters = currentState.downloadedChapters + 1))
        }
    }

    private suspend fun <R> runFailsafe(
        block: suspend () -> R,
    ): R? {
        checkIsPaused()
        val maxAttempts = settings.downloadRetryCount
        val settingRetryDelay = settings.downloadRetryDelayMs
        var countDown = maxAttempts
        failsafe@ while (true) {
            try {
                return block()
            } catch (e: IOException) {
                val retryDelay = if (e is TooManyRequestExceptions) {
                    DownloadPolicy.retryDelayMs(settingRetryDelay, e.getRetryDelay())
                } else {
                    DownloadPolicy.retryDelayMs(settingRetryDelay, -1L)
                }
                Log.w(
                    "DownloadWorker",
                    "runFailsafe failed: ${e.javaClass.simpleName} msg=${e.message} retryDelay=$retryDelay remaining=$countDown",
                    e,
                )
                if (countDown <= 0 || retryDelay < 0 || retryDelay > MAX_RETRY_DELAY) {
                    val pausingHandle = PausingHandle.current()
                    if (pausingHandle.skipAllErrors()) {
                        return null
                    }
                    publishState(
                        currentState.copy(
                            isPaused = true,
                            error = e,
                            errorMessage = e.getDisplayMessage(applicationContext.resources),
                            eta = -1L,
                            isStuck = false,
                        ),
                    )
                    countDown = maxAttempts
                    pausingHandle.pause()
                    try {
                        pausingHandle.awaitResumed()
                        if (pausingHandle.skipCurrentError()) {
                            return null
                        }
                    } finally {
                        publishState(currentState.copy(isPaused = false, error = null, errorMessage = null))
                    }
                } else {
                    countDown--
                    delay(retryDelay)
                }
            }
        }
    }

    private suspend fun checkIsPaused() {
        val pausingHandle = PausingHandle.current()
        while (true) {
            if (pausingHandle.isPaused) {
                publishState(currentState.copy(isPaused = true, eta = -1L, isStuck = false))
                try {
                    pausingHandle.awaitResumed()
                } finally {
                    publishState(currentState.copy(isPaused = false))
                }
            }
            val limit = DownloadPolicy.activeSeriesLimit(settings.downloadMaxActiveSeries, AppSettings.UNLIMITED_SERIES)
            if (limit == null || ActiveDownloadRegistry.isTurn(id, limit)) {
                break
            }
            delay(1000)
        }
    }

    private suspend fun getMediaType(url: String, file: File): MimeType? = runInterruptible(Dispatchers.IO) {
        BitmapDecoderCompat.probeMimeType(file)?.let {
            return@runInterruptible it
        }
        MimeTypes.getMimeTypeFromUrl(url)
    }

    /**
     * 小说章节下载：复用漫画的输出格式（单本/多本 CBZ），章节内写入 HTML + 插图。
     */
    private suspend fun downloadNovelChapters(
        manga: Content,
        task: DownloadTask,
        repo: ContentRepository,
        destination: File,
        openOutput: suspend () -> LocalContentOutput,
        chaptersToSkip: MutableSet<Long>,
    ): Boolean {
        val chapters = getChapters(manga, task)
        var hasPartialFailures = false
        var hasMissingPayload = false
        var hasAvailableChapter = false
        for ((chapterIndex, chapter) in chapters.withIndex()) {
            checkIsPaused()
            if (chaptersToSkip.remove(chapter.value.id)) {
                hasAvailableChapter = true
                publishState(currentState.copy(downloadedChapters = currentState.downloadedChapters + 1))
                continue
            }

            val fullChapters = manga.chapters ?: emptyList()
            val currentInFull = fullChapters.indexOfFirst { it.id == chapter.value.id }
            val nextChapterUrl = if (currentInFull != -1) fullChapters.getOrNull(currentInFull + 1)?.url else null

            val content = runFailsafe { repo.getChapterContent(chapter.value, nextChapterUrl) }
                ?: runFailsafe { decodeDataPage(repo.getPages(chapter.value, nextChapterUrl).firstOrNull()) }
                ?: run {
                    android.util.Log.d("DownloadWorker", "downloadNovelChapters: skipping chapter without content")
                    hasPartialFailures = true
                    hasMissingPayload = true
                    continue
                }

            // T4A.4：Jsoup Safelist 清洗（恶意标签/属性/javascript: 全部剔除），
            // 再基于 baseUrl 把相对 src 解析为绝对 URL 后提取图片
            val baseUrl = resolveNovelBaseUrl(content, chapter.value)
            val normalizedHtml = NovelHtmlNormalizer.sanitize(content.html, baseUrl)
            val safeHtml = if (task.includeNovelImages) {
                normalizedHtml
            } else {
                removeNovelImages(normalizedHtml)
            }
            val imageUrls = if (task.includeNovelImages) {
                NovelHtmlImageResolver.extractImageUrls(safeHtml, baseUrl)
            } else {
                emptyList()
            }
            if (!hasNovelDownloadPayload(safeHtml, imageUrls)) {
                Log.w("DownloadWorker", "Skipping novel chapter without readable content: id=${chapter.value.id}")
                hasPartialFailures = true
                continue
            }
            val output = openOutput()
            val imageHeaderMap = LinkedHashMap<String, Map<String, String>>()
            if (task.includeNovelImages) {
                content.images.forEach { imageHeaderMap[it.url] = it.headers }
                imageUrls.forEach { url ->
                    if (!url.startsWith("data:", ignoreCase = true) && !url.startsWith("file:", ignoreCase = true)) {
                        imageHeaderMap.putIfAbsent(url, emptyMap())
                    }
                }
            }

            val nameMap = LinkedHashMap<String, ImageDownload>()
            var pageNumber = 1
            imageHeaderMap.entries.forEach { entry ->
                val originalUrl = entry.key
                if (originalUrl.startsWith("data:", ignoreCase = true) || originalUrl.startsWith("file:", ignoreCase = true)) {
                    return@forEach
                }
                val ext = MimeTypes.getNormalizedExtension(originalUrl.substringAfterLast('/').substringBefore('?'))?.ifBlank { "jpg" } ?: "jpg"
                val name = buildPageName(chapter, pageNumber, ext)
                nameMap[originalUrl] = ImageDownload(
                    url = originalUrl,
                    headers = entry.value,
                    name = name,
                    pageNumber = pageNumber,
                    mime = MimeTypes.getMimeTypeFromExtension(ext),
                )
                pageNumber++
            }

            val mapping = nameMap.mapValues { it.value.name }
            val rewrittenHtml = rewriteHtmlWithCustomNames(safeHtml, mapping)

            val totalImages = nameMap.size
            val normalizedTotal = 100

            // 初始章节进度：设为 1% 以显示已开始
            publishState(currentState.copy(
                totalChapters = chapters.size,
                currentChapter = chapterIndex,
                totalPages = normalizedTotal,
                currentPage = 1,
                isIndeterminate = false,
                eta = etaEstimator.getEta(),
                isStuck = etaEstimator.isStuck(),
            ))

            val failedImages = mutableListOf<FailedChapterImage>()
            nameMap.values.forEachIndexed { imageIndex, download ->
                val headers = download.headers.toMutableMap()
                if (headers.none { it.key.equals("referer", ignoreCase = true) }) {
                    headers["Referer"] = deriveReferer(download.url, manga)
                }
                runCatchingCancellable {
                    val file = downloadFile(
                        repo = repo,
                        url = download.url,
                        destination = destination,
                        headers = headers,
                    )
                    val type = download.mime ?: getMediaType(download.url, file)
                    output.addPage(
                        chapter = chapter,
                        file = file,
                        pageNumber = download.pageNumber,
                        type = type,
                    )
                    if (file.extension == "tmp") file.deleteAwait()

                    // 归一化当前进度
                    val imageProgress = ((imageIndex + 1).toFloat() / totalImages * normalizedTotal).toInt().coerceIn(1, normalizedTotal)
                    publishState(currentState.copy(
                        totalChapters = chapters.size,
                        currentChapter = chapterIndex,
                        totalPages = normalizedTotal,
                        currentPage = imageProgress,
                        eta = etaEstimator.getEta(),
                        isStuck = etaEstimator.isStuck(),
                    ))
                }.onFailure { e ->
                    android.util.Log.d("DownloadWorker", "downloadNovelChapters: image failed: ${download.url}")
                    failedImages += FailedChapterImage(
                        chapterId = chapter.value.id,
                        url = download.url,
                        localName = null,
                        error = e.message ?: e.javaClass.simpleName,
                        failedAt = System.currentTimeMillis(),
                    )
                }
            }

            // T4A.5：失败元数据落盘（初始失败状态）；重试后再用最终状态覆盖
            val failedStoreFile = NovelFailedImageStore.sidecarFile(destination, manga.id, chapter.value.id)
            if (failedImages.isNotEmpty()) {
                NovelFailedImageStore.write(failedStoreFile, chapter.value.id, failedImages)
            }

            // T4A.5：单图重试（不做整章重下）
            val retriedFiles = retryFailedImages(repo, manga, chapter, destination, nameMap, failedImages)
            val retriedByUrl = retriedFiles.associateBy { it.first.url }
            val retriedNames = LinkedHashMap<String, String>()
            val finalFailed = mutableListOf<FailedChapterImage>()
            var placeholderIndex = 0
            for (failed in failedImages) {
                val planned = nameMap[failed.url]
                val retriedFile = retriedByUrl[failed.url]
                if (retriedFile == null || planned == null) {
                    // 重试仍失败（或映射缺失，理论不发生）：HTML 中以占位名 failed_<n>.jpg 引用
                    placeholderIndex++
                    val placeholder = "failed_$placeholderIndex.jpg"
                    retriedNames[failed.url] = placeholder
                    retriedFile?.second?.deleteAwait()
                    finalFailed += failed.copy(
                        localName = placeholder,
                        error = (failed.error?.takeIf { it.isNotBlank() }?.plus("; ") ?: "") + "retry failed",
                    )
                    continue
                }
                // 重试成功：以原计划的 pageNumber 写进章节输出（与 HTML 内 src 同名）
                val type = planned.mime ?: getMediaType(failed.url, retriedFile.second)
                output.addPage(
                    chapter = chapter,
                    file = retriedFile.second,
                    pageNumber = planned.pageNumber,
                    type = type,
                )
                if (retriedFile.second.extension == "tmp") retriedFile.second.deleteAwait()
                retriedNames[failed.url] = planned.name
            }

            // T4A.5：根据失败列表 + 重试成功集合生成最终 HTML / 最终 mapping（纯函数）
            val retryResult = applyRetryResults(rewrittenHtml, mapping, retriedNames)

            // 章节 HTML 以 page 0 落盘（放在重试之后，保证占位替换已反映在最终 HTML 中）
            val htmlFile = destination.createTempFile("html").apply {
                writeText(retryResult.html)
            }
            output.addPage(
                chapter = chapter,
                file = htmlFile,
                pageNumber = 0,
                type = "text/html".toMimeTypeOrNull(),
            )

            if (finalFailed.isNotEmpty()) {
                hasPartialFailures = true
                NovelFailedImageStore.write(failedStoreFile, chapter.value.id, finalFailed)
            }

            output.putChapterImages(chapter.value.id, retryResult.mapping)
            if (output.flushChapter(chapter.value)) {
                runCatchingCancellable {
                    localStorageChanges.emit(LocalContentParser(output.rootFile, applicationContext.cacheDir).getContent(withDetails = false))
                }.onFailure(Throwable::printStackTraceDebug)
            }

            hasAvailableChapter = true
            publishState(currentState.copy(
                downloadedChapters = currentState.downloadedChapters + 1,
                currentChapter = chapterIndex + 1,
                currentPage = 0
            ))

            // Apply delay between chapters if configured (to avoid rate limiting)
            val delaySeconds = settings.downloadChapterDelay
            if (delaySeconds > 0 && chapterIndex < chapters.size - 1) {
                // Only delay if not the last chapter
                kotlinx.coroutines.delay(delaySeconds * 1000L)
            }
        }
        if (!hasAvailableChapter) {
            throw noReadableNovelChapterError(hasMissingPayload)
        }
        return hasPartialFailures
    }

    private fun buildPageName(chapter: IndexedValue<ContentChapter>, pageNumber: Int, ext: String): String {
        val branchHash = chapter.value.branch?.hashCode() ?: 0
        return buildString {
            append(PAGE_NAME_PATTERN.format(branchHash, chapter.index + 1, pageNumber))
            if (ext.isNotBlank()) {
                append('.')
                append(ext)
            }
        }
    }

    private fun rewriteHtmlWithCustomNames(html: String, nameMap: Map<String, String>): String {
        if (nameMap.isEmpty()) return html
        return runCatching {
            val doc = Jsoup.parse(html)
            doc.select("img").forEach { img ->
                val src = (img.attr("data-src").ifBlank { img.attr("src") }).trim()
                val local = nameMap[src]
                if (local != null) {
                    img.attr("src", local)
                    img.attr("referrerpolicy", "no-referrer")
                }
            }
            doc.outerHtml()
        }.getOrDefault(html)
    }

    private fun removeNovelImages(html: String): String {
        return runCatching {
            Jsoup.parse(html).apply {
                select("img, picture, source").remove()
            }.outerHtml()
        }.getOrDefault(html)
    }

    /**
     * T4A.4：解析小说章节的图片基准 URL。
     * 优先取 [NovelChapterContent.images] 首图的 origin；否则回退到
     * [TachiyomiXSourceAdapter.baseUrlOrNull]（当 source 是 Tachiyomi 系 HttpSource 时）。
     * 用于把清洗后 HTML 中的相对图片 src 解析为绝对 URL。
     */
    private fun resolveNovelBaseUrl(
        content: NovelChapterContent,
        chapter: ContentChapter,
    ): String? {
        content.images.firstOrNull()?.url?.let { url ->
            val uri = runCatching { java.net.URI(url) }.getOrNull()
            val scheme = uri?.scheme
            val host = uri?.host
            if (!scheme.isNullOrBlank() && !host.isNullOrBlank()) {
                return "$scheme://$host"
            }
        }
        return (chapter.source as? TachiyomiXSourceAdapter)?.baseUrlOrNull
    }

    /**
     * T4A.5：单图重试（不做整章重下）。
     *
     * 仅对失败列表（[failedImages] 中的图 localName 均为 null，即从未下载成功）逐张重新
     * [downloadFile]，返回成功重试的 `(FailedChapterImage, 下载 File)` 对；
     * 仍失败的图不返回，由调用方写入占位名并保持失败元数据。
     */
    private suspend fun retryFailedImages(
        repo: ContentRepository,
        manga: Content,
        chapter: IndexedValue<ContentChapter>,
        destination: File,
        nameMap: Map<String, ImageDownload>,
        failedImages: List<FailedChapterImage>,
    ): List<Pair<FailedChapterImage, File>> {
        val retried = mutableListOf<Pair<FailedChapterImage, File>>()
        for (failed in failedImages) {
            val planned = nameMap[failed.url] ?: continue
            val headers = planned.headers.toMutableMap()
            if (headers.none { it.key.equals("referer", ignoreCase = true) }) {
                headers["Referer"] = deriveReferer(failed.url, manga)
            }
            try {
                val file = downloadFile(
                    repo = repo,
                    url = failed.url,
                    destination = destination,
                    headers = headers,
                )
                retried += failed to file
            } catch (e: Exception) {
                android.util.Log.d("DownloadWorker", "downloadNovelChapters: image retry failed: ${failed.url}")
            }
        }
        return retried
    }

    private data class ImageDownload(
        val url: String,
        val headers: Map<String, String>,
        val name: String,
        val pageNumber: Int,
        val mime: MimeType?,
    )

    private fun decodeDataPage(page: ContentPage?): NovelChapterContent? {
        if (page == null) return null
        val url = page.url
        if (!url.startsWith("data:", ignoreCase = true)) return null
        val data = url.removePrefix("data:")
        val commaIndex = data.indexOf(',')
        if (commaIndex <= 0) return null
        val meta = data.substring(0, commaIndex)
        val contentPart = data.substring(commaIndex + 1)
        val isBase64 = meta.contains(";base64", ignoreCase = true)
        val html = if (isBase64) {
            String(Base64.getDecoder().decode(contentPart), Charsets.UTF_8)
        } else {
            URLDecoder.decode(contentPart, "UTF-8")
        }
        return NovelChapterContent(html = html, images = emptyList())
    }

    private fun deriveReferer(url: String, manga: Content): String {
        return runCatching {
            val uri = java.net.URI(url)
            val scheme = if (uri.scheme.isNullOrBlank()) "https" else uri.scheme
            val host = uri.host ?: return@runCatching manga.publicUrl
            "$scheme://$host/"
        }.getOrElse { manga.publicUrl }
    }

    private suspend fun downloadFile(
        repo: ContentRepository,
        url: String,
        destination: File,
        useProxy: Boolean = true,
        headers: Map<String, String> = emptyMap(),
        page: ContentPage? = null,
        isCover: Boolean = false,
    ): File {
        if (url.startsWith("data:", ignoreCase = true)) {
            val data = url.removePrefix("data:")
            val commaIndex = data.indexOf(',')
            require(commaIndex >= 0) { "Invalid data URL: missing comma separator" }
            val meta = data.substring(0, commaIndex)
            val contentPart = data.substring(commaIndex + 1)
            val isBase64 = meta.contains(";base64", ignoreCase = true)
            val mimeType = meta.substringBefore(';').takeIf { it.isNotBlank() }?.toMimeTypeOrNull()
            val ext = MimeTypes.getExtension(mimeType)
            val bytes = if (isBase64) {
                Base64.getDecoder().decode(contentPart)
            } else {
                URLDecoder.decode(contentPart, "UTF-8").toByteArray(Charsets.UTF_8)
            }
            val file = destination.createTempFile(ext)
            file.sink(append = false).buffer().use { sink ->
                sink.write(bytes)
            }
            return file
        }
        if (url.startsWith("content:", ignoreCase = true) || url.startsWith("file:", ignoreCase = true)) {
            val uri = url.toUri()
            val cr = applicationContext.contentResolver
            val ext = uri.toFileOrNull()?.let {
                MimeTypes.getNormalizedExtension(it.name)
            } ?: cr.getType(uri)?.toMimeTypeOrNull()?.let { MimeTypes.getExtension(it) }
            val file = destination.createTempFile(ext)
            try {
                cr.openSource(uri).use { input ->
                    file.sink(append = false).buffer().use {
                        it.writeAllCancellable(input)
                    }
                }
            } catch (e: Exception) {
                file.delete()
                throw e
            }
            return file
        }
        if (url.startsWith("zip:", ignoreCase = true) || url.startsWith("file+zip:", ignoreCase = true)) {
            val uri = url.toUri()
            val zipFile = when (uri.scheme) {
                "zip" -> File(uri.schemeSpecificPart)
                "file+zip" -> File(uri.host.orEmpty() + uri.path.orEmpty())
                else -> throw IllegalArgumentException("Unsupported scheme: ${uri.scheme}")
            }
            val fragment = uri.fragment ?: ""
            val ext = MimeTypes.getNormalizedExtension(fragment)
            val file = destination.createTempFile(ext)
            try {
                runInterruptible(Dispatchers.IO) {
                    java.util.zip.ZipFile(zipFile).use { zip ->
                        val entry = checkNotNull(zip.getEntry(fragment)) {
                            "Zip entry not found: $fragment in ${zipFile.absolutePath}"
                        }
                        zip.getInputStream(entry).use { input ->
                            file.outputStream().use { output ->
                                input.copyTo(output)
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                file.delete()
                throw e
            }
            return file
        }

        val request = when {
            page != null -> repo.createPageRequest(url, page)
            isCover -> repo.createCoverRequest(url)
            else -> org.skepsun.kototoro.reader.domain.PageLoader.createPageRequest(url, repo.source)
        }

        val requestBuilder = request.newBuilder()
        headers.forEach { (k, v) -> requestBuilder.header(k, v) }
        val finalRequest = requestBuilder.build()

        val requestStartedAt = SystemClock.elapsedRealtime()
        slowdownDispatcher.delay(repo.source)
        val networkStartedAt = SystemClock.elapsedRealtime()
        val imageClient = repo.getImageClient() ?: okHttp
        val response = if (page != null) {
            // Mihon/extension repositories may implement image loading with a custom client,
            // token refresh, or a source-specific interceptor. Reuse that exact path first so
            // downloads have the same semantics as the reader.
            repo.fetchPageResponse(url, page) ?: if (useProxy) {
                imageProxyInterceptor.interceptPageRequest(finalRequest, imageClient)
            } else {
                imageClient.newCall(finalRequest).await()
            }
        } else if (useProxy) {
            imageProxyInterceptor.interceptPageRequest(finalRequest, imageClient)
        } else {
            imageClient.newCall(finalRequest).await()
        }
        return response
            .ensureSuccess()
            .use { response ->
                var file: File? = null
                var bytesWritten = 0L
                try {
                    val body = response.body ?: error("Response body is null")
                    body.use {
                        file = destination.createTempFile(
                            ext = MimeTypes.getExtension(body.contentType()?.toMimeType())
                        )
                        file.sink(append = false).buffer().use { sink ->
                            bytesWritten = sink.writeAllCancellable(body.source())
                        }
                    }
                } catch (e: Exception) {
                    file?.delete()
                    throw e
                }
                checkNotNull(file) { "Temporary file was not created for $url" }
                    .also {
                        val elapsedMs = (SystemClock.elapsedRealtime() - networkStartedAt).coerceAtLeast(1L)
                        Log.d(
                            "DownloadWorker",
                            "image transfer source=${repo.source.name} bytes=$bytesWritten " +
                                "throttleMs=${networkStartedAt - requestStartedAt} networkMs=$elapsedMs " +
                                "rateBytesPerSec=${bytesWritten * 1000L / elapsedMs}",
                        )
                    }
            }
    }

    private fun File.createTempFile(ext: String?): File {
        // Ensure parent directory exists
        if (!exists()) {
            mkdirs()
        }
        return File(
            this,
            buildString {
                append(UUID.randomUUID().toString())
                if (!ext.isNullOrEmpty()) {
                    append('.')
                    append(ext)
                }
                append(".tmp")
            },
        )
    }

    /**
     * 下载EPUB章节
     *
     * EPUB本质上是ZIP格式，保存为.epub文件以符合标准
     *
     * 特殊处理：
     * - 对于LocalContentDirOutput：使用addEpubChapter直接保存EPUB
     * - 对于LocalContentZipOutput：会导致ZIP嵌套（暂不支持）
     *
     * Requirements: 1.1, 1.2, 1.3, 1.4
     * - 1.1: Save with .epub extension
     * - 1.2: Preserve EPUB format without converting to CBZ
     * - 1.3: Store in dedicated EPUB directory
     * - 1.4: Generate unique filename using parent chapter ID
     */
    private suspend fun downloadEpubChapter(
        chapter: IndexedValue<ContentChapter>,
        page: ContentPage?,
        epubUrl: String,
        output: LocalContentOutput,
        destination: File,
        repo: ContentRepository,
    ) {
        println("DownloadWorker.downloadEpubChapter: Starting EPUB download")
        println("DownloadWorker.downloadEpubChapter: URL = $epubUrl")
        println("DownloadWorker.downloadEpubChapter: Destination = ${destination.absolutePath}")

        // 下载EPUB文件到临时位置
        val tempFile = try {
            println("DownloadWorker.downloadEpubChapter: Calling downloadFile...")
            val file = downloadFile(repo, epubUrl, destination, useProxy = true, page = page)
            println("DownloadWorker.downloadEpubChapter: Downloaded to ${file.absolutePath}, size=${file.length()} bytes")
            file
        } catch (e: Exception) {
            println("DownloadWorker.downloadEpubChapter: Download failed - ${e.javaClass.simpleName}: ${e.message}")
            e.printStackTrace()
            throw e
        }

        try {
            // 验证文件是否真的是EPUB/ZIP
            if (!isValidEbookFile(tempFile, EbookFormat.EPUB)) {
                val fileHead = readFileHead(tempFile, 200)
                println("DownloadWorker.downloadEpubChapter: ERROR - Downloaded file is not a valid EPUB!")
                println("DownloadWorker.downloadEpubChapter: File content: $fileHead")
                println("DownloadWorker.downloadEpubChapter: URL: $epubUrl")
                println("DownloadWorker.downloadEpubChapter: Source: ${repo.source.name}")

                tempFile.deleteAwait()

                // Check if it's an HTML login/error page
                val lowerContent = fileHead.lowercase()
                when {
                    lowerContent.contains("login") || lowerContent.contains("sign in") || lowerContent.contains("authentication") -> {
                        throw IOException("Authentication required. Please log in to ${repo.source.name} again in the app settings.")
                    }
                    lowerContent.contains("not found") || lowerContent.contains("404") -> {
                        throw IOException("Book not found or no longer available on ${repo.source.name}.")
                    }
                    lowerContent.contains("access denied") || lowerContent.contains("forbidden") -> {
                        throw IOException("Access denied. You may not have permission to download this book.")
                    }
                    lowerContent.contains("<!doctype") || lowerContent.contains("<html") -> {
                        throw IOException("Downloaded an HTML page instead of EPUB. This usually means authentication failed or the download link is invalid.")
                    }
                    else -> {
                        throw IOException("Downloaded file is not a valid EPUB format. The file may be corrupted or the download link may be incorrect.")
                    }
                }
            }

            println("DownloadWorker.downloadEpubChapter: File validation passed - is valid EPUB/ZIP")

            // Requirement 1.1 & 1.2: Preserve .epub extension (do NOT convert to .cbz)
            // Requirement 1.4: Generate unique filename using parent chapter ID
            val epubFileName = generateEpubFileName(chapter.value.id)
            val epubFile = if (tempFile.name.endsWith(".epub", ignoreCase = true)) {
                // If already has .epub extension, rename to use our naming pattern
                val newFile = File(tempFile.parentFile, epubFileName)
                if (tempFile.renameTo(newFile)) {
                    newFile
                } else {
                    newFile.outputStream().use { output ->
                        tempFile.inputStream().use { input ->
                            input.copyTo(output)
                        }
                    }
                    tempFile.deleteAwait()
                    newFile
                }
            } else {
                // Add .epub extension if missing
                val newFile = File(tempFile.parentFile, epubFileName)
                if (tempFile.renameTo(newFile)) {
                    newFile
                } else {
                    newFile.outputStream().use { output ->
                        tempFile.inputStream().use { input ->
                            input.copyTo(output)
                        }
                    }
                    tempFile.deleteAwait()
                    newFile
                }
            }

            println("DownloadWorker.downloadEpubChapter: Renamed to ${epubFile.absolutePath}")
            println("DownloadWorker.downloadEpubChapter: Extension preserved as: ${epubFile.extension}")

            // 根据output类型选择处理方式
            when (output) {
                is LocalContentDirOutput -> {
                    // MULTIPLE_CBZ格式：保存EPUB并解析章节
                    println("DownloadWorker.downloadEpubChapter: Using MULTIPLE_CBZ format - saving as EPUB file")

                    // Get the DAO for storing chapter mappings (Requirements 5.3)
                    val epubChapterMappingDao = mangaDatabase.getEpubChapterMappingDao()

                    // 保存EPUB文件（保持.epub扩展名）并存储章节映射到数据库
                    output.addEpubChapter(chapter, epubFile, epubChapterMappingDao)
                    println("DownloadWorker.downloadEpubChapter: Successfully saved EPUB with .epub extension and stored chapter mappings")
                }
                else -> {
                    // SINGLE_CBZ格式：不支持EPUB解析，抛出错误提示用户更改下载格式
                    println("DownloadWorker.downloadEpubChapter: ERROR - SINGLE_CBZ format does not support EPUB chapters")
                    epubFile.deleteAwait()
                    throw IOException("EPUB chapters require MULTIPLE_CBZ download format. Please change download format in settings to 'Multiple CBZ files' and try again.")
                }
            }

            // 通知本地存储变化
            runCatchingCancellable {
                localStorageChanges.emit(LocalContentParser(output.rootFile, applicationContext.cacheDir).getContent(withDetails = false))
            }.onFailure(Throwable::printStackTraceDebug)

            println("DownloadWorker.downloadEpubChapter: Completed successfully")

        } catch (e: Exception) {
            println("DownloadWorker.downloadEpubChapter: ERROR - ${e.javaClass.simpleName}: ${e.message}")
            e.printStackTraceDebug()
            // Clean up the file (might be tempFile or epubFile depending on where error occurred)
            tempFile.deleteAwait()
            // Also try to delete epubFile if it was created
            val possibleEpubFile = File(tempFile.parentFile, generateEpubFileName(chapter.value.id))
            if (possibleEpubFile.exists() && possibleEpubFile != tempFile) {
                possibleEpubFile.deleteAwait()
            }
            throw e
        }
    }

    /**
     * Generates a unique EPUB filename using the parent chapter ID.
     * Pattern: chapter_{chapterId}_{timestamp}.epub
     *
     * Requirement 1.4: Generate unique filenames using parent chapter ID
     */
    private fun generateEpubFileName(chapterId: Long): String {
        val timestamp = System.currentTimeMillis()
        return "chapter_${chapterId}_${timestamp}.epub"
    }

    /**
     * Download ebook file to independent ebook storage (NEW ARCHITECTURE)
     *
     * 泛化版本：支持 EPUB/FB2/TXT（文本模态）与 PDF/DJVU（页面模态）。
     *
     * @param manga The manga being downloaded
     * @param chapter The chapter (ebook download link)
     * @param ebookUrl The URL to download ebook from
     * @param destination Temporary download destination
     * @param repo The manga repository
     * @param format 目标格式（决定扩展名与文件校验）
     */
    private suspend fun downloadEbookToStorage(
        manga: Content,
        chapter: IndexedValue<ContentChapter>,
        page: ContentPage?,
        ebookUrl: String,
        destination: File,
        repo: ContentRepository,
        format: EbookFormat?,
    ): File {
        val ext = format?.extension?.takeIf { it.isNotEmpty() } ?: "epub"
        android.util.Log.i("DownloadWorker", "========================================")
        android.util.Log.i("DownloadWorker", "downloadEbookToStorage: Starting NEW ARCHITECTURE ebook download (format=$format, ext=$ext)")
        android.util.Log.i("DownloadWorker", "downloadEbookToStorage: Content ID=${manga.id}")
        android.util.Log.i("DownloadWorker", "downloadEbookToStorage: Content Title=${manga.title}")
        android.util.Log.i("DownloadWorker", "downloadEbookToStorage: Chapter=${chapter.value.title}")
        android.util.Log.i("DownloadWorker", "downloadEbookToStorage: URL=$ebookUrl")
        android.util.Log.i("DownloadWorker", "========================================")

        // 1. Download ebook file to temporary location
        // IMPORTANT: useProxy = true to ensure cookies are sent for authentication
        val tempFile = try {
            android.util.Log.d("DownloadWorker", "downloadEbookToStorage: Downloading file with authentication...")
            downloadFile(repo, ebookUrl, destination, useProxy = true, page = page)
        } catch (e: Exception) {
            android.util.Log.e("DownloadWorker", "downloadEbookToStorage: Download failed", e)
            throw e
        }

        android.util.Log.d("DownloadWorker", "downloadEbookToStorage: Downloaded to ${tempFile.absolutePath}")
        android.util.Log.d("DownloadWorker", "downloadEbookToStorage: File size=${tempFile.length()} bytes")

        try {
            // 2. Validate file type actually matches the requested format
            if (!isValidEbookFile(tempFile, format)) {
                val fileHead = readFileHead(tempFile, 200)
                android.util.Log.e("DownloadWorker", "downloadEbookToStorage: Invalid $ext file!")
                android.util.Log.e("DownloadWorker", "downloadEbookToStorage: File head: $fileHead")
                tempFile.deleteAwait()
                throw IOException("Downloaded file is not a valid $ext ebook (possible authentication error or HTML error page)")
            }

            android.util.Log.d("DownloadWorker", "downloadEbookToStorage: File validated successfully")

            // 3. Save to ebook storage using EpubStorageManager（按格式保留扩展名）
            // 使用chapter ID来区分同一manga的多个ebook文件
            val savedFile = epubStorageManager.saveEbookFile(manga.id, tempFile, chapter.value.id, ext)
            android.util.Log.i("DownloadWorker", "downloadEbookToStorage: Saved to ${savedFile.absolutePath}, size=${savedFile.length()} bytes")

            // 4. Delete temporary file
            tempFile.deleteAwait()

            android.util.Log.i("DownloadWorker", "downloadEbookToStorage: Completed successfully")
            android.util.Log.i("DownloadWorker", "========================================")
            return savedFile
        } catch (e: Exception) {
            android.util.Log.e("DownloadWorker", "downloadEbookToStorage: Error during save", e)
            tempFile.deleteAwait()
            throw e
        }
    }

    private suspend fun persistPageEbookToLocalOutput(
        chapter: IndexedValue<ContentChapter>,
        savedFile: File,
        format: EbookFormat?,
        destination: File,
        output: LocalContentOutput,
    ) {
        val ext = format?.extension?.takeIf(String::isNotEmpty) ?: "pdf"
        runCatching {
            when {
                output is LocalContentDirOutput && (format == EbookFormat.PDF || format == EbookFormat.CBZ) -> {
                    output.addPageEbookChapter(chapter, savedFile, ext)
                    localStorageChanges.emit(
                        LocalContentParser(output.rootFile, destination).getContent(withDetails = false),
                    )
                }

                format == EbookFormat.CBZ -> {
                    val tempExtractDir = File(destination, "tmp_cbz_${chapter.value.id}").apply { mkdirs() }
                    try {
                        val extractedPages = runInterruptible(Dispatchers.IO) {
                            val nameComparator = org.skepsun.kototoro.core.util.AlphanumComparator()
                            ZipFile(savedFile).use { zip ->
                                zip.entries().asSequence()
                                    .filter { !it.isDirectory }
                                    .sortedWith { a, b -> nameComparator.compare(a.name, b.name) }
                                    .mapIndexedNotNull { idx, entry ->
                                        val entryExt = entry.name.substringAfterLast('.', "").lowercase()
                                        if (entryExt.isEmpty()) return@mapIndexedNotNull null
                                        val pageMime = MimeTypes.getMimeTypeFromExtension(entry.name)
                                        if (pageMime?.toString()?.startsWith("image/") != true) {
                                            return@mapIndexedNotNull null
                                        }
                                        val pageFile = File(tempExtractDir, "%05d.%s".format(idx, entryExt))
                                        zip.getInputStream(entry).use { input ->
                                            pageFile.outputStream().use(input::copyTo)
                                        }
                                        Triple(idx, pageFile, pageMime)
                                    }
                                    .toList()
                            }
                        }
                        if (extractedPages.isNotEmpty()) {
                            for ((pageIndex, pageFile, pageMime) in extractedPages) {
                                output.addPage(chapter, pageFile, pageIndex, pageMime)
                            }
                            if (output.flushChapter(chapter.value)) {
                                localStorageChanges.emit(
                                    LocalContentParser(output.rootFile, destination).getContent(withDetails = false),
                                )
                            }
                        }
                    } finally {
                        tempExtractDir.deleteRecursively()
                    }
                }
            }
        }.onFailure { e ->
            android.util.Log.w(
                "DownloadWorker",
                "persistPageEbookToLocalOutput: Failed for chapter ${chapter.value.id}",
                e,
            )
        }
    }

    /**
     * 展开文本模态电子书（EPUB/FB2/TXT）的内部章节：
     * 解析已下载文件 → 按「parentId + index×1_000_000 + 1」生成内部章节 ID →
     * 写入 epub_chapter_mapping 表（下载侧与阅读侧共用同一 ID 算法）。
     *
     * @param manga 内容（其 id 用于定位 ebook 目录）
     * @param chapter 父章节（下载章节）
     * @param format 文本模态格式（EPUB/FB2/TXT/MOBI/AZW3...）
     * @param output 下载输出（用于通知 UI 本地内容变化）
     */
    private suspend fun expandTextEbookChapters(
        manga: Content,
        chapter: IndexedValue<ContentChapter>,
        format: EbookFormat?,
        output: LocalContentOutput,
    ) {
        runCatchingCancellable {
            val ext = format?.extension?.takeIf { it.isNotEmpty() } ?: "epub"
            val epubDir = epubStorageManager.getEpubDir(manga.id)
            val ebookFile = File(epubDir, "chapter_${chapter.value.id}.$ext")

            if (!ebookFile.exists()) {
                android.util.Log.e("DownloadWorker", "Ebook file not found: ${ebookFile.absolutePath}")
                return@runCatchingCancellable
            }

            val ebookContent = parseEbookContent(ebookFile, format)
                ?: run {
                    android.util.Log.e("DownloadWorker", "Failed to parse $ext ebook file")
                    return@runCatchingCancellable
                }

            android.util.Log.d("DownloadWorker", "Parsed ${ebookContent.chapters.size} chapters from $ext ebook")

            val epubChapterMappingDao = mangaDatabase.getEpubChapterMappingDao()
            // 先清掉旧映射（重下一次书时避免残留）
            epubChapterMappingDao.getByParentId(chapter.value.id).forEach { old ->
                epubChapterMappingDao.deleteById(old.internalChapterId)
            }
            for ((index, ebookChapter) in ebookContent.chapters.withIndex()) {
                val internalChapterId = chapter.value.id + (index * 1000000L) + 1

                val mapping = org.skepsun.kototoro.core.db.entity.EpubChapterMappingEntity(
                    internalChapterId = internalChapterId,
                    parentChapterId = chapter.value.id,
                    epubFilePath = ebookFile.absolutePath,
                    epubFileName = chapter.value.title ?: ebookFile.name,
                    chapterIndex = index,
                    chapterTitle = ebookChapter.title ?: "Chapter ${index + 1}",
                )
                epubChapterMappingDao.insert(mapping)
            }

            android.util.Log.i("DownloadWorker", "Ebook chapters parsed and saved to database: ${ebookContent.chapters.size} chapters")
            android.util.Log.i("DownloadWorker", "Ebook file saved at: ${ebookFile.absolutePath}")

            // Notify UI about the new local chapters
            localStorageChanges.emit(LocalContentParser(output.rootFile, applicationContext.cacheDir).getContent(withDetails = false))
        }.onFailure { e ->
            android.util.Log.e("DownloadWorker", "Failed to parse ebook chapters", e)
            e.printStackTrace()
        }
    }

    /**
     * 按格式解析电子书内容（与 [org.skepsun.kototoro.local.epub.EpubContent] 同构）。
     * EPUB 用 epublib，FB2/TXT 用 [org.skepsun.kototoro.local.epub.EbookTextParser]。
     */
    private suspend fun parseEbookContent(
        file: File,
        format: EbookFormat?,
    ): org.skepsun.kototoro.local.epub.EpubContent? {
        return when (format) {
            EbookFormat.FB2 -> org.skepsun.kototoro.local.epub.EbookTextParser().parseFb2(file)
            EbookFormat.TXT -> org.skepsun.kototoro.local.epub.EbookTextParser().parseTxt(file)
            else -> {
                // EPUB 及 MOBI/AZW3 等暂按 EPUB 容器读取（MOBI 无法读时返回 null，保留父章节）
                org.skepsun.kototoro.local.epub.EpubReaderImpl(org.skepsun.kototoro.local.epub.EpubContentCache.getInstance()).readEpub(file)
            }
        }
    }

    private fun UniFile.findOrCreateDirectory(name: String): UniFile =
        findFile(name) ?: checkNotNull(createDirectory(name)) { "Cannot create directory: $name" }

    private fun UniFile.findOrCreateFile(name: String): UniFile =
        findFile(name) ?: checkNotNull(createFile(name)) { "Cannot create file: $name" }

    private fun readVideoIndex(mangaDir: UniFile, manga: Content): org.skepsun.kototoro.local.data.ContentIndex {
        val text = mangaDir.findFile("index.json")?.openInputStream()?.use { input ->
            input.bufferedReader(Charsets.UTF_8).readText()
        }
        val existing = text?.let {
            runCatching { org.skepsun.kototoro.local.data.ContentIndex(it) }.getOrNull()
        }
        return (existing ?: org.skepsun.kototoro.local.data.ContentIndex(null)).apply {
            if (existing == null && !manga.isLocal) {
                setContentInfo(manga)
            }
        }
    }

    private fun writeVideoIndex(mangaDir: UniFile, index: org.skepsun.kototoro.local.data.ContentIndex) {
        val indexFile = mangaDir.findOrCreateFile("index.json")
        indexFile.openOutputStream().use { output ->
            output.write(index.toString().toByteArray(Charsets.UTF_8))
        }
    }

    private suspend fun downloadVideoImpl(
        manga: Content,
        task: DownloadTask,
        excludedIds: Set<Long>,
    ) {
        val chapters = getChapters(manga, task)
        val totalChapters = chapters.size
        var downloaded = 0
        val videoRoot = localStorageManager.getVideoStorageRoot()
        checkNotNull(videoRoot) { applicationContext.getString(R.string.cannot_find_available_storage) }
        val mangaDir = videoRoot.file.findOrCreateDirectory(manga.title.toFileNameSafe())
        android.util.Log.i("DownloadWorker", "downloadVideoImpl: root=${videoRoot.uri} dir=${mangaDir.uri}")
        val repo = mangaRepositoryFactory.createWithDiagnostics(manga.source).requireAvailableRepository(
            tag = "DownloadWorker",
            prefix = "downloadVideoImpl_repository_unavailable",
        ) { "Download source ${manga.source.name} is not available" }

        val index = readVideoIndex(mangaDir, manga)

        for ((iterationIndex, chapter) in chapters.withIndex()) {
            if (chapter.value.id in excludedIds) {
                downloaded += 1
                continue
            }
            publishState(
                currentState.copy(
                    isIndeterminate = true,
                    totalChapters = totalChapters,
                    currentChapter = iterationIndex,
                    totalPages = 0,
                    currentPage = 0,
                    downloadedChapters = downloaded,
                    byteProgress = null,
                    currentChapterTitle = chapter.value.title?.takeIf { totalChapters > 1 },
                ),
            )
            // An episode the source offers no stream for fails the task: skipping it left a "downloaded" task with
            // nothing on disk (issue #707). Not an IOException, which would be retried as a network error.
            val candidate = checkNotNull(resolveVideoTarget(repo, chapter.value, task)) {
                "No downloadable video for episode: ${chapter.value.title ?: chapter.value.id}"
            }
            val hostedStream = if (AniyomiHostedStream.needsServer(
                    candidate.url, (candidate.subtitles + candidate.audios).map { it.url },
                )
            ) {
                val source = (repo as? AniyomiAnimeRepository)?.aniyomiSource as? AnimeHttpSource
                    ?: error("Aniyomi download is missing its source")
                AniyomiHostedStream.open(source)
            } else {
                null
            }
            var torrentStream: TorrentResolvedStream? = null
            try {
                val target = hostedStream?.let { listener ->
                    candidate.copy(
                        url = listener.rewrite(candidate.url),
                        subtitles = candidate.subtitles.map { it.copy(url = listener.rewrite(it.url)) },
                        audios = candidate.audios.map { it.copy(url = listener.rewrite(it.url)) },
                    )
                } ?: candidate
                torrentStream = if (target.isTorrent) {
                    torrentStreamService.openStream(target.url, target.headers.orEmpty())
                } else {
                    null
                }
                val downloadAsHls = torrentStream == null &&
                    shouldDownloadVideoAsHls(target.mediaKind, target.url) {
                        probeResponsePrefix(repo.source, target.url, target.headers)
                    }
                val fileName = buildVideoFileName(chapter, target.extension(torrentStream, downloadAsHls))
                val outputFile = mangaDir.findOrCreateFile(fileName)
                val partialFile = mangaDir.findOrCreateFile("$fileName.part")
                if (outputFile.exists() && outputFile.length() > 0L) {
                    partialFile.delete()
                    mangaDir.findFile("$fileName.part.state")?.delete()
                    videoDownloadIndex.put(manga.id, chapter.value.id, outputFile.uri.toString())
                    downloaded += 1
                    continue
                }
                val progress: suspend (Int, Int, DownloadByteProgress) -> Unit = { cur, total, bytes ->
                    publishState(
                        currentState.copy(
                            isIndeterminate = total <= 0,
                            totalChapters = totalChapters,
                            currentChapter = iterationIndex,
                            totalPages = total,
                            currentPage = cur - 1,
                            downloadedChapters = downloaded,
                            byteProgress = bytes,
                        ),
                    )
                }
                if (torrentStream != null) {
                    downloadDirectVideo(repo.source, torrentStream.streamUrl, null, partialFile, false, progress)
                } else {
                    // A stream served by a listener inside this process gains nothing from more connections, and
                    // takes none from the budget for remote servers.
                    val isRemote = hostedStream == null
                    val download: suspend () -> Unit = {
                        if (downloadAsHls) {
                            downloadHls(repo.source, target.url, target.headers, partialFile, progress)
                        } else {
                            downloadDirectVideo(
                                repo.source, target.url, target.headers, partialFile, allowRanges = isRemote, progress,
                            )
                        }
                    }
                    if (isRemote) VideoDownloadLoad.shared.track(download) else download()
                }
                check(partialFile.length() > 0L) { "Video download produced an empty file" }
                outputFile.delete()
                if (!partialFile.renameTo(fileName)) {
                    partialFile.openInputStream().use { input ->
                        outputFile.openOutputStream(false).use { output -> input.copyTo(output) }
                    }
                    partialFile.delete()
                }
                val publishedFile = mangaDir.findFile(fileName) ?: outputFile

                // Download external tracks (subtitles, audio)
                val baseName = fileName.substringBeforeLast('.')
                target.subtitles.forEach { track ->
                    val rawExt = track.url.substringBefore('?').substringAfterLast('.', "srt").lowercase()
                    val ext = if (rawExt.length <= 5) rawExt else "srt"
                    val langSafe = track.lang.toFileNameSafe().ifEmpty { "Unknown" }
                    val trackFile = mangaDir.findOrCreateFile("${baseName}_sub_${langSafe}.$ext")
                    if (!trackFile.exists() || trackFile.length() == 0L) {
                        try {
                            downloadTrackFile(repo.source, track, target.headers, trackFile)
                        } catch (e: Exception) {
                                android.util.Log.d("DownloadWorker", "Failed to download subtitle track: ${e.javaClass.simpleName}")
                            trackFile.delete()
                        }
                    }
                }
                target.audios.forEach { track ->
                    val rawExt = track.url.substringBefore('?').substringAfterLast('.', "m4a").lowercase()
                    val ext = if (rawExt.length <= 5) rawExt else "m4a"
                    val langSafe = track.lang.toFileNameSafe().ifEmpty { "Unknown" }
                    val trackFile = mangaDir.findOrCreateFile("${baseName}_aud_${langSafe}.$ext")
                    if (!trackFile.exists() || trackFile.length() == 0L) {
                        try {
                            downloadTrackFile(repo.source, track, target.headers, trackFile)
                        } catch (e: Exception) {
                                android.util.Log.d("DownloadWorker", "Failed to download audio track: ${e.javaClass.simpleName}")
                            trackFile.delete()
                        }
                    }
                }

                videoDownloadIndex.put(manga.id, chapter.value.id, publishedFile.uri.toString())
                index.addChapter(chapter, fileName)
                writeVideoIndex(mangaDir, index)
                scanDownloadedFile(publishedFile)
                downloaded += 1
                publishState(currentState.copy(downloadedChapters = downloaded))
            } catch (e: Exception) {
                // Keep the .part file. A later retry can resume a server-supported Range
                // request instead of starting a multi-hundred-megabyte video over.
                throw e
            } finally {
                try {
                    torrentStream?.let { torrentStreamService.release(it.streamUrl) }
                } finally {
                    hostedStream?.close()
                }
            }
        }
        publishState(currentState.copy(isCompleted = true, isIndeterminate = false, eta = -1L, isStuck = false))
    }

    private suspend fun resolveVideoTarget(
        repo: ContentRepository,
        chapter: ContentChapter,
        task: DownloadTask,
    ): VideoDownloadTarget? {
        val candidates = repo.resolveVideoCandidates(chapter)
        if (candidates.isNotEmpty()) {
            val selected = resolveDownloadVideoCandidate(
                candidates, task.preferredQuality, settings.preferredDownloadVideoQuality,
            ) ?: return null
            return VideoDownloadTarget(
                url = selected.url,
                headers = selected.headers,
                subtitles = selected.subtitleTracks
                    .filter { VideoDownloadSubtitleSelection.includes(task.videoSubtitleSelection, it.languageTag, it.label) }
                    .mapNotNull { subtitle ->
                        subtitle.uri?.let { uri ->
                            eu.kanade.tachiyomi.animesource.model.Track(uri.toString(), subtitle.label)
                        }
                    },
                audios = selected.audioTracks,
                isTorrent = selected.isTorrent,
                mediaKind = selected.mediaKind,
            )
        }
        val pages = repo.getPages(chapter, nextChapterUrl = null)
        val page = pages.firstOrNull() ?: return null
        val url = repo.getPageUrl(page)
        return VideoDownloadTarget(
            url = url,
            headers = page.headers,
        )
    }

    private fun buildVideoFileName(chapter: IndexedValue<ContentChapter>, ext: String): String {
        val title = chapter.value.title.ifNullOrEmpty {
            val num = chapter.value.numberString() ?: (chapter.index + 1).toString()
            "Episode $num"
        }
        val safeTitle = title.toFileNameSafe()
        return "$safeTitle.$ext"
    }

    private suspend fun downloadDirectVideo(
        source: ContentSource,
        url: String,
        headers: Map<String, String>?,
        outputFile: UniFile,
        allowRanges: Boolean,
        onProgress: suspend (Int, Int, DownloadByteProgress) -> Unit,
    ) {
        // A complete video can legitimately take longer than five minutes. Keep the normal
        // connect/read timeouts (which still detect an idle connection), but remove the global
        // whole-call deadline for this streaming operation.
        val videoClient = okHttp.newBuilder()
            .callTimeout(0, TimeUnit.MILLISECONDS)
            .build()
        val isConnectionSpare = VideoDownloadLoad.shared.share(RangedDownloadPolicy.WINDOW).concurrency > 1
        downloadVideoStream(
            client = videoClient,
            request = PageLoader.createPageRequest(url, source, headers),
            outputFile = outputFile,
            ranged = if (allowRanges && isConnectionSpare && !slowdownDispatcher.isSlowdownEnabled(source)) {
                RangedDownloadPolicy(
                    limits = { VideoDownloadLoad.shared.share(RangedDownloadPolicy.WINDOW) },
                    retryDelayMs = settings.downloadRetryDelayMs.toLong(),
                    maxRetryDelayMs = MAX_RETRY_DELAY,
                )
            } else {
                null
            },
        ) { bytes ->
            val size = bytes.totalBytes?.takeIf { it > 0 }
            val percent = size?.let {
                (bytes.downloadedBytes.toDouble() * 100 / it).toInt().coerceIn(0, 100)
            } ?: 0
            onProgress(percent, if (size != null) 100 else 0, bytes)
        }
    }

    /**
     * Downloads a subtitle/audio track file, handling both HTTP URLs and local file:// URIs.
     *
     * Some Aniyomi extractors (e.g. RapidCloudExtractor via PlaylistUtils.fixSubtitles())
     * convert subtitle URLs to temporary local file:// URIs. These cannot be downloaded
     * via OkHttp, so we copy from the local file instead.
     */
    private suspend fun downloadTrackFile(
        source: ContentSource,
        track: eu.kanade.tachiyomi.animesource.model.Track,
        headers: Map<String, String>?,
        outputFile: UniFile,
    ) {
        val url = track.url
        if (url.startsWith("file://") || url.startsWith("content://")) {
            val uri = android.net.Uri.parse(url)
            if (url.startsWith("file://")) {
                val sourceFile = uri.path?.let { File(it) }
                if (sourceFile != null && sourceFile.exists() && sourceFile.length() > 0) {
                    sourceFile.inputStream().use { input ->
                        outputFile.openOutputStream().use { output ->
                            input.copyTo(output)
                        }
                    }
                    android.util.Log.d("DownloadWorker", "Copied local track file: ${track.lang} ${sourceFile.length()} bytes")
                    return
                }
            } else {
                val resolver = applicationContext.contentResolver
                resolver.openInputStream(uri)?.use { input ->
                    outputFile.openOutputStream().use { output ->
                        input.copyTo(output)
                    }
                    android.util.Log.d("DownloadWorker", "Copied content:// track: ${track.lang}")
                    return
                }
            }
            android.util.Log.d("DownloadWorker", "Local track file not found or empty: $url")
        }
        // Normal HTTP URL — download via network
        downloadDirectVideo(source, url, headers, outputFile, allowRanges = false) { _, _, _ -> }
    }

    private suspend fun downloadHls(
        source: ContentSource,
        url: String,
        headers: Map<String, String>?,
        outputFile: UniFile,
        onProgress: suspend (Int, Int, DownloadByteProgress) -> Unit,
    ) {
        val masterText = fetchText(source, url, headers)
        val mediaUrl = resolveHlsMediaPlaylist(url, masterText)
        val mediaText = fetchText(source, mediaUrl, headers)
        val lines = mediaText.lineSequence().map { it.trim() }.toList()
        val mediaSequence = parseHlsMediaSequence(lines)
        val segments = parseHlsSegments(mediaUrl, lines, mediaSequence)
        if (BuildConfig.DEBUG) {
            android.util.Log.d(
                "DownloadWorker",
                "HLS parsed: mediaUrl=$mediaUrl segments=${segments.size} keys=${
                    segments.mapNotNull { it.key?.method }.distinct().joinToString()
                }",
            )
        }
        segments.firstOrNull()?.let {
            android.util.Log.d("DownloadWorker", "HLS first segment: url=${it.url} seq=${it.sequence}")
        }
        android.util.Log.i("DownloadWorker", "HLS output file: ${outputFile.uri}")
        val keyCache: MutableMap<String, ByteArray> = ConcurrentHashMap()
        val stateFile = outputFile.getParentFile()?.findOrCreateFile("${outputFile.name}.state")
        val target = UniFileHlsOutputTarget(outputFile = outputFile, stateFile = stateFile)
        val total = segments.size.coerceAtLeast(1)
        var writtenTotal = 0L
        val priorTotalBytes = AtomicLong(0L)
        // After a 429 the download never runs further ahead than the three segments it needs next.
        val isRateLimited = AtomicBoolean(slowdownDispatcher.isSlowdownEnabled(source))
        withContext(Dispatchers.IO) {
            val estimate = launch {
                estimateHlsTotalBytes(source, mediaUrl, mediaText, headers)?.let(priorTotalBytes::set)
            }
            writeHlsSegmentsWithResume(
                target = target,
                mediaUrl = mediaUrl,
                totalSegments = segments.size,
                priorTotalBytes = { priorTotalBytes.get().takeIf { it > 0L } },
                onProgress = { cur, tot, bytes ->
                    writtenTotal = bytes.downloadedBytes
                    onProgress(cur, tot, bytes)
                },
            ) { resumeIndex, onSegment ->
                loadInOrder(
                    indices = resumeIndex until segments.size,
                    limits = {
                        val limits = VideoDownloadLoad.shared.share(DownloadPolicy.HLS_WINDOW)
                        if (isRateLimited.get()) limits.withoutReadAhead() else limits
                    },
                    load = { index ->
                        runFailsafe {
                            try {
                                downloadHlsSegment(
                                    source = source,
                                    mediaUrl = mediaUrl,
                                    segment = segments[index],
                                    headers = headers,
                                    keyCache = keyCache,
                                )
                            } catch (e: TooManyRequestExceptions) {
                                isRateLimited.set(true)
                                throw e
                            }
                        } ?: throw IOException("HLS segment $index failed")
                    },
                ) { index, decrypted ->
                    onSegment(index, decrypted)
                    if (index < 3 || index == total - 1) {
                        android.util.Log.d(
                            "DownloadWorker",
                            "HLS seg[$index/$total] decrypted=${decrypted.size} out=${outputFile.length()}",
                        )
                    }
                    if (index % 25 == 0) {
                        android.util.Log.d(
                            "DownloadWorker",
                            "HLS progress[$index/$total] written=$writtenTotal out=${outputFile.length()}",
                        )
                    }
                }
            }
            estimate.cancel()
        }
        android.util.Log.i(
            "DownloadWorker",
            "HLS complete: written=$writtenTotal out=${outputFile.length()} segments=${segments.size}",
        )
    }

    /**
     * A rough total size for the progress display, sampled from a few segments while the download already runs.
     * It is only a hint, so a slow or failing probe must never delay or break the download.
     */
    private suspend fun estimateHlsTotalBytes(
        source: ContentSource,
        mediaUrl: String,
        mediaText: String,
        headers: Map<String, String>?,
    ): Long? = withTimeoutOrNull(HLS_ESTIMATE_TIMEOUT_MS) {
        // One sample at a time: these requests come on top of the segments being downloaded.
        val sampling = Mutex()
        runCatchingCancellable {
            estimateHlsBytes(parseHlsMediaPlaylist(mediaUrl, mediaText)) { segment ->
                runCatchingCancellable {
                    sampling.withLock {
                        val request = PageLoader.createPageRequest(segment.url, source, headers)
                            .newBuilder()
                            .head()
                            .build()
                        okHttp.newCall(request).await().use { response ->
                            response.takeIf { it.isSuccessful }
                                ?.header("Content-Length")
                                ?.toLongOrNull()
                                ?.takeIf { it > 0 }
                        }
                    }
                }.getOrNull()
            }?.bytes
        }.getOrNull()
    }

    private suspend fun downloadHlsSegment(
        source: ContentSource,
        mediaUrl: String,
        segment: HlsSegment,
        headers: Map<String, String>?,
        keyCache: MutableMap<String, ByteArray>,
    ): ByteArray {
        val request = PageLoader.createPageRequest(segment.url, source, headers)
            .newBuilder()
            .apply { segment.range?.let { header("Range", it) } }
            .build()
        val call = okHttp.newCall(request)
        val data = call.cancelWithCoroutine {
            call.await().ensureSuccess().use { it.body.bytes() }
        }
        return decryptIfNeeded(
            source = source,
            baseUrl = mediaUrl,
            key = segment.key,
            headers = headers,
            keyCache = keyCache,
            sequence = segment.sequence,
            data = data,
        )
    }

    /** Reads the beginning of the response at [url], or null when it cannot be fetched. */
    private suspend fun probeResponsePrefix(
        source: ContentSource,
        url: String,
        headers: Map<String, String>?,
    ): String? = runCatchingCancellable {
        val request = PageLoader.createPageRequest(url, source, headers)
        okHttp.newCall(request).await().use { response ->
            if (!response.isSuccessful) return@use null
            val buffer = okio.Buffer()
            response.body.source().read(buffer, VIDEO_PROBE_BYTE_LIMIT)
            buffer.readUtf8()
        }
    }.getOrNull()

    private suspend fun fetchText(source: ContentSource, url: String, headers: Map<String, String>?): String {
        val request = PageLoader.createPageRequest(url, source, headers)
            .newBuilder()
            .build()
        val response = okHttp.newCall(request).await().ensureSuccess()
        return response.use { resp ->
            resp.body?.string().orEmpty()
        }
    }

    private fun resolveHlsMediaPlaylist(baseUrl: String, masterText: String): String {
        // Shared with the size probe, so the size shown before the download is of the same variant.
        return selectHighestBandwidthVariant(baseUrl, masterText)?.url ?: baseUrl
    }

    private fun parseHlsSegments(baseUrl: String, lines: List<String>, mediaSequence: Int): List<HlsSegment> {
        val result = ArrayList<HlsSegment>()
        var pendingRange: String? = null
        var lastUri: String? = null
        var seq = mediaSequence
        var currentKey: HlsKey? = null
        var previousRangeEnd = 0L
        lines.forEach { line ->
            when {
                line.startsWith("#EXT-X-KEY") -> {
                    currentKey = parseHlsKey(baseUrl, line)
                }
                line.startsWith("#EXT-X-MAP") -> {
                    val uri = parseHlsAttribute(line, "URI") ?: return@forEach
                    val rangeAttr = parseHlsAttribute(line, "BYTERANGE")
                    val resolved = resolveUrl(baseUrl, uri)
                    var rangeHeader: String? = null
                    if (rangeAttr != null) {
                        val (header, _) = rangeAttr.toRangeHeader(0L)
                        rangeHeader = header
                    }
                    result.add(HlsSegment(resolved, rangeHeader, seq, currentKey))
                    lastUri = resolved
                }
                line.startsWith("#EXT-X-BYTERANGE") -> {
                    // 如果连续出现 BYTERANGE，表示复用上一个 URI
                    if (pendingRange != null && lastUri != null) {
                        result.add(HlsSegment(lastUri!!, pendingRange, seq, currentKey))
                        seq += 1
                    }
                    val (header, newEnd) = line.substringAfter(":").trim().toRangeHeader(previousRangeEnd)
                    pendingRange = header
                    previousRangeEnd = newEnd
                }
                line.isNotEmpty() && !line.startsWith("#") -> {
                    val resolved = resolveUrl(baseUrl, line)
                    result.add(HlsSegment(resolved, pendingRange, seq, currentKey))
                    lastUri = resolved
                    pendingRange = null
                    seq += 1
                }
            }
        }
        // 如果最后一个 BYTERANGE 没有 URI，复用上一个 URI
        if (pendingRange != null && lastUri != null) {
            result.add(HlsSegment(lastUri!!, pendingRange, seq, currentKey))
        }
        return result
    }

    private fun parseHlsMediaSequence(lines: List<String>): Int {
        val line = lines.firstOrNull { it.startsWith("#EXT-X-MEDIA-SEQUENCE") } ?: return 0
        return line.substringAfter(":").trim().toIntOrNull() ?: 0
    }

    private fun parseHlsKey(baseUrl: String, line: String): HlsKey? {
        if (!line.startsWith("#EXT-X-KEY")) return null
        val method = parseHlsAttribute(line, "METHOD") ?: return null
        if (method == "NONE") return null
        val uri = parseHlsAttribute(line, "URI") ?: return null
        val ivRaw = parseHlsAttribute(line, "IV")
        val iv = ivRaw?.let { parseHexIv(it) }
        return HlsKey(method = method, uri = resolveUrl(baseUrl, uri), iv = iv)
    }

    private suspend fun fetchHlsKey(
        source: ContentSource,
        baseUrl: String,
        key: HlsKey,
        headers: Map<String, String>?,
    ): ByteArray {
        val keyUrl = resolveUrl(baseUrl, key.uri)
        val request = PageLoader.createPageRequest(keyUrl, source, headers)
            .newBuilder()
            .build()
        val response = okHttp.newCall(request).await().ensureSuccess()
        return response.use { resp ->
            resp.body?.bytes() ?: error("Key response body is null")
        }
    }

    private fun parseHexIv(raw: String): ByteArray {
        val hex = raw.removePrefix("0x").removePrefix("0X")
        val padded = hex.padStart(32, '0')
        val bytes = ByteArray(16)
        for (i in 0 until 16) {
            val idx = i * 2
            bytes[i] = padded.substring(idx, idx + 2).toInt(16).toByte()
        }
        return bytes
    }

    private fun buildHlsIv(sequence: Int): ByteArray {
        val bytes = ByteArray(16)
        val value = sequence.toLong()
        for (i in 0 until 8) {
            bytes[15 - i] = ((value shr (i * 8)) and 0xFF).toByte()
        }
        return bytes
    }

    private fun decryptHlsSegment(data: ByteArray, key: ByteArray, iv: ByteArray): ByteArray {
        val mode = if (data.size % 16 == 0) "AES/CBC/NoPadding" else "AES/CBC/PKCS5Padding"
        val cipher = Cipher.getInstance(mode)
        val keySpec = SecretKeySpec(key, "AES")
        val ivSpec = IvParameterSpec(iv)
        cipher.init(Cipher.DECRYPT_MODE, keySpec, ivSpec)
        return cipher.doFinal(data)
    }

    private suspend fun decryptIfNeeded(
        source: ContentSource,
        baseUrl: String,
        key: HlsKey?,
        headers: Map<String, String>?,
        keyCache: MutableMap<String, ByteArray>,
        sequence: Int,
        data: ByteArray,
    ): ByteArray {
        if (key == null || key.method != "AES-128") return data
        val keyBytes = keyCache.getOrPut(key.uri) { fetchHlsKey(source, baseUrl, key, headers) }
        val iv = key.iv ?: buildHlsIv(sequence)
        return decryptHlsSegment(data, keyBytes, iv)
    }

    private fun parseHlsAttribute(line: String, key: String): String? {
        val token = "$key="
        val index = line.indexOf(token)
        if (index < 0) return null
        val raw = line.substring(index + token.length)
        return raw.trim().trim('"').substringBefore(',').trim('"')
    }

    private fun String.toRangeHeader(previousEnd: Long = 0L): Pair<String, Long> {
        val value = trim().trim('"')
        val size = value.substringBefore("@").toLongOrNull() ?: return "bytes=0-" to previousEnd
        val offsetStr = value.substringAfter("@", "")
        val offset = if (offsetStr.isNotEmpty()) {
            offsetStr.toLongOrNull() ?: previousEnd
        } else {
            previousEnd
        }
        return "bytes=$offset-${offset + size - 1}" to (offset + size)
    }

    private fun resolveUrl(baseUrl: String, relative: String): String {
        val base = baseUrl.toHttpUrlOrNull() ?: return relative
        return base.resolve(relative)?.toString() ?: relative
    }

    private data class HlsSegment(
        val url: String,
        val range: String? = null,
        val sequence: Int = 0,
        val key: HlsKey? = null,
    )

    private data class HlsKey(
        val method: String,
        val uri: String,
        val iv: ByteArray?,
    )

    private data class VideoDownloadTarget(
        val url: String,
        val headers: Map<String, String>?,
        val subtitles: List<eu.kanade.tachiyomi.animesource.model.Track> = emptyList(),
        val audios: List<eu.kanade.tachiyomi.animesource.model.Track> = emptyList(),
        val isTorrent: Boolean = false,
        val mediaKind: PlaybackMediaKind = PlaybackMediaKind.AUTO,
    ) {
        fun extension(torrentStream: TorrentResolvedStream?, isHls: Boolean): String = when {
            torrentStream != null -> guessExt(torrentStream.fileName, fallback = "mkv")
            isHls -> "ts"
            else -> guessExt(url, fallback = "mp4")
        }

        private fun guessExt(u: String, fallback: String): String {
            val ext = u.substringAfterLast('.', "").lowercase()
            return if (ext.isNotBlank() && ext.length <= 5) ext else fallback
        }
    }

    private suspend fun publishState(state: DownloadState) {
        val previousState = currentState
        lastPublishedState = state
        if (previousState.isParticularProgress && state.isParticularProgress) {
            etaEstimator.onProgressChanged(state.progress, state.max)
        } else {
            etaEstimator.reset()
            // Unknown-length videos still publish byte updates; keep those updates throttled.
            if (previousState.byteProgress == null || state.byteProgress == null ||
                previousState.isIndeterminate != state.isIndeterminate || previousState.isPaused != state.isPaused
            ) {
                notificationThrottler.reset()
            }
        }
        // Building a notification reads the database and the cover, so skip it for updates nobody will see.
        if (!state.isFinalState && !notificationThrottler.throttle()) {
            return
        }
        val notification = notificationFactory.create(state)
        if (!state.isFinalState) {
            notificationManager.notify(id.hashCode(), notification)
        } else if (!notificationFactory.isSilent) {
            notificationManager.notify(id.toString(), id.hashCode(), notification)
        }
        setProgress(state.toWorkData())
    }

    private suspend fun publishExecutionDetailsState(executionDetails: Content) {
        val state = currentState
        if (state.manga == executionDetails) {
            return
        }
        publishState(
            state.copy(
                manga = executionDetails,
            ),
        )
    }

    private fun scanDownloadedFile(output: UniFile) {
        val filePath = output.filePath ?: return
        runCatching {
            MediaScannerConnection.scanFile(
                applicationContext,
                arrayOf(filePath),
                null,
                null,
            )
        }.onFailure { e ->
            Log.w("DownloadWorker", "scanDownloadedFile failed: $filePath", e)
        }
    }

    private suspend fun getDoneChapters(manga: Content) = runCatchingCancellable {
        val start = System.currentTimeMillis()
        val contentType = manga.source.getContentType()
        if (contentType == ContentType.VIDEO || contentType == ContentType.HENTAI_VIDEO) {
            val ids = videoDownloadIndex.getDownloadedChapterIds(manga.id)
            Log.i("DownloadWorker", "getDoneChapters(video): mangaId=${manga.id} count=${ids.size}")
            return@runCatchingCancellable ids
        }
        val result = withTimeoutOrNull(3000L) {
            localContentRepository.getDetails(manga).chapters
                ?.filter { it.source.isLocal }
                ?.ids()
        }
        if (result == null) {
            Log.w(
                "DownloadWorker",
                "getDoneChapters timeout: mangaId=${manga.id} title=${manga.title}",
            )
            emptySet()
        } else {
            Log.i(
                "DownloadWorker",
                "getDoneChapters success: mangaId=${manga.id} took=${System.currentTimeMillis() - start}ms count=${result.size}",
            )
            result
        }
    }.onFailure { e ->
        Log.w(
            "DownloadWorker",
            "getDoneChapters failed: mangaId=${manga.id} title=${manga.title} error=${e.javaClass.simpleName} msg=${e.message}",
            e,
        )
    }.getOrNull().orEmpty()

    private fun getChapters(
        manga: Content,
        task: DownloadTask,
    ): List<IndexedValue<ContentChapter>> {
        val chapters = checkNotNull(manga.chapters) { "Chapters list must not be null" }
        val requestedChapterIds = task.executionChapterIds
        val chaptersIdsSet = requestedChapterIds?.toMutableSet()
        val result = ArrayList<IndexedValue<ContentChapter>>((chaptersIdsSet ?: chapters).size)
        val counters = HashMap<String?, Int>()
        for (chapter in chapters) {
            val index = counters[chapter.branch] ?: 0
            counters[chapter.branch] = index + 1
            if (chaptersIdsSet != null && !chaptersIdsSet.remove(chapter.id)) {
                continue
            }
            result.add(IndexedValue(index, chapter))
        }
        if (chaptersIdsSet != null) {
            resolveMissingExecutionChapters(
                chapters = chapters,
                requestedChapterIds = requestedChapterIds ?: LongArray(0),
                requestedChapterRefs = task.executionChapterRefs.orEmpty(),
                missingChapterIds = chaptersIdsSet,
                result = result,
                counters = counters,
            )
            check(chaptersIdsSet.isEmpty()) {
                "${chaptersIdsSet.size} of ${task.executionChapterIds?.size ?: 0} requested chapters not found in manga"
            }
        }
        check(result.isNotEmpty()) { "Chapters list must not be empty" }
        return result.sortedWith(compareBy<IndexedValue<ContentChapter>> { it.index }.thenBy { it.value.number }.thenBy { it.value.id })
    }

    private fun resolveMissingExecutionChapters(
        chapters: List<ContentChapter>,
        requestedChapterIds: LongArray,
        requestedChapterRefs: List<ExecutionChapterRef>,
        missingChapterIds: MutableSet<Long>,
        result: MutableList<IndexedValue<ContentChapter>>,
        counters: MutableMap<String?, Int>,
    ) {
        if (missingChapterIds.isEmpty()) {
            return
        }
        val usedChapterIds = result.mapTo(mutableSetOf()) { it.value.id }
        val requestedChapterRefsById = requestedChapterRefs.associateBy { it.id }
        for (requestedChapterId in requestedChapterIds) {
            if (!missingChapterIds.contains(requestedChapterId)) {
                continue
            }
            val requestedChapter = requestedChapterRefsById[requestedChapterId] ?: continue
            val matchedChapter = chapters.firstOrNull { candidate ->
                candidate.id !in usedChapterIds && chapterExecutionIdentityMatches(requestedChapter, candidate)
            } ?: continue
            val branchIndex = counters.getOrPut(matchedChapter.branch) { 0 }
            counters[matchedChapter.branch] = branchIndex + 1
            result.add(IndexedValue(branchIndex, matchedChapter))
            usedChapterIds += matchedChapter.id
            missingChapterIds.remove(requestedChapterId)
            Log.w(
                "DownloadWorker",
                "getChapters: remapped executionChapterId=$requestedChapterId to chapterId=${matchedChapter.id} " +
                    "title=${matchedChapter.title} branch=${matchedChapter.branch}",
            )
        }
    }

    private fun chapterExecutionIdentityMatches(
        requested: ExecutionChapterRef,
        candidate: ContentChapter,
    ): Boolean {
        if (requested.branch != candidate.branch) {
            return false
        }
        if (requested.url.isNotBlank() && requested.url == candidate.url) {
            return true
        }
        val sameTitle = requested.title?.takeIf { it.isNotBlank() } == candidate.title?.takeIf { it.isNotBlank() }
        if (sameTitle && requested.number > 0f && candidate.number > 0f && requested.number == candidate.number) {
            return true
        }
        if (sameTitle && requested.volume > 0 && candidate.volume > 0 && requested.volume == candidate.volume) {
            return true
        }
        return requested.number > 0f &&
            candidate.number > 0f &&
            requested.number == candidate.number &&
            requested.volume == candidate.volume
    }

    @Reusable
    class Scheduler @Inject constructor(
        @ApplicationContext private val context: Context,
        private val mangaDataRepository: ContentDataRepository,
        private val workManager: WorkManager,
        private val queuePreferences: DownloadQueuePreferences,
    ) {
        private val scheduleMutex = Mutex()

        fun observeWorks(): Flow<List<WorkInfo>> = workManager
            .getWorkInfosByTagFlow(TAG)

        @SuppressLint("RestrictedApi")
        suspend fun getInputData(id: UUID): Data? {
            val spec = workManager.getWorkSpec(id) ?: return null
            return Data.Builder()
                .putAll(spec.input)
                .putLong(DownloadState.DATA_TIMESTAMP, spec.scheduleRequestedAt)
                .build()
        }

        suspend fun getTask(workId: UUID): DownloadTask? {
            return workManager.getWorkInputData(workId)?.let { DownloadTask(it) }
        }

        /** Execution and display content ids of every recorded download job, finished ones included. */
        suspend fun getTrackedContentIds(): Set<Long> {
            val ids = HashSet<Long>()
            for (work in workManager.awaitWorkInfosByTag(TAG)) {
                val task = workManager.getWorkInputData(work.id)?.let { DownloadTask(it) } ?: continue
                ids += task.executionMangaId
                task.displayMangaId?.let { ids += it }
            }
            return ids
        }

        suspend fun cancel(id: UUID) {
            workManager.cancelWorkById(id).await()
            queuePreferences.remove(id)
        }

        /**
         * Cancels every download job of this queue.
         *
         * Chapter translation jobs share the WorkManager tag but are a separate user action, so they are
         * skipped here: stopping downloads must not silently drop a translation the user started (and
         * [cancelTranslation] is the only place that stops those).
         */
        suspend fun cancelAll() {
            for (work in workManager.awaitWorkInfosByTag(TAG)) {
                if (work.state.isFinished) continue
                val task = workManager.getWorkInputData(work.id)?.let { DownloadTask(it) } ?: continue
                if (task.kind == DownloadTaskKind.TRANSLATE) continue
                cancel(work.id)
            }
        }

        fun pause(id: UUID) = context.sendBroadcast(
            PausingReceiver.getPauseIntent(context, id),
        )

        fun resume(id: UUID) = context.sendBroadcast(
            PausingReceiver.getResumeIntent(context, id),
        )

        fun skip(id: UUID) = context.sendBroadcast(
            PausingReceiver.getSkipIntent(context, id),
        )

        fun skipAll(id: UUID) = context.sendBroadcast(
            PausingReceiver.getSkipAllIntent(context, id),
        )

        suspend fun delete(id: UUID) {
            cancel(id)
            workManager.deleteWorks(listOf(id))
        }

        suspend fun delete(ids: Collection<UUID>) {
            val wm = workManager
            ids.forEach { id -> cancel(id) }
            workManager.deleteWorks(ids)
        }

        suspend fun removeCompleted() {
            val finishedWorks = workManager.awaitFinishedWorkInfosByTag(TAG)
            workManager.deleteWorks(finishedWorks.mapToSet { it.id })
            finishedWorks.forEach { queuePreferences.remove(it.id) }
        }

        suspend fun updateConstraints(allowMeteredNetwork: Boolean) {
            val constraints = createConstraints(allowMeteredNetwork)
            val works = workManager.awaitWorkInfosByTag(TAG)
            for (work in works) {
                if (work.state.isFinished) {
                    continue
                }
                if (getTask(work.id)?.kind == DownloadTaskKind.PREPARE_PERSISTENT_SUPER_RESOLUTION) continue
                val request = OneTimeWorkRequestBuilder<DownloadWorker>()
                    .setConstraints(constraints)
                    .addTag(TAG)
                    .keepResultsForAtLeast(30, TimeUnit.DAYS)
                    .setId(work.id)
                    .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                    .build()
                workManager.awaitUpdateWork(request)
            }
        }

        /** Chapter ids of translation jobs still running for [mangaId]. */
        suspend fun activeTranslationChapterIds(mangaId: Long): Set<Long> {
            val result = mutableSetOf<Long>()
            for (work in workManager.awaitWorkInfosByTag(TAG)) {
                if (work.state.isFinished) continue
                val task = workManager.getWorkInputData(work.id)?.let { DownloadTask(it) } ?: continue
                if (task.kind != DownloadTaskKind.TRANSLATE) continue
                if (task.executionMangaId != mangaId && task.displayMangaId != mangaId) continue
                result += task.executionChapterIds?.toList().orEmpty()
            }
            return result
        }

        /** Cancels every translation job of [mangaId]; downloads and other job kinds are untouched. */
        suspend fun cancelTranslation(mangaId: Long) {
            for (work in workManager.awaitWorkInfosByTag(TAG)) {
                if (work.state.isFinished) continue
                val task = workManager.getWorkInputData(work.id)?.let { DownloadTask(it) } ?: continue
                if (task.kind != DownloadTaskKind.TRANSLATE) continue
                if (task.executionMangaId != mangaId && task.displayMangaId != mangaId) continue
                cancel(work.id)
            }
        }

        suspend fun schedule(tasks: Collection<Pair<Content, DownloadTask>>) {
            scheduleMutex.withLock {
                scheduleInternal(tasks)
            }
        }

        private suspend fun scheduleInternal(tasks: Collection<Pair<Content, DownloadTask>>) {
            if (tasks.isEmpty()) {
                return
            }
            val activeTasks = buildList {
                for (work in workManager.awaitWorkInfosByTag(TAG)) {
                    if (work.state.isFinished) {
                        continue
                    }
                    workManager.getWorkInputData(work.id)?.let { add(DownloadTask(it)) }
                }
            }
            val pendingTasks = buildList<Pair<Content, DownloadTask>> {
                for (entry in tasks) {
                    val task = entry.second
                    if (activeTasks.any { activeTask -> activeTask.hasSameRequestAs(task) }) {
                        continue
                    }
                    if (any { existing -> existing.second.hasSameRequestAs(task) }) {
                        continue
                    }
                    add(entry)
                }
            }
            if (pendingTasks.isEmpty()) {
                return
            }
            val requests = pendingTasks.map { (manga, task) ->
                val storedManga = mangaDataRepository.storeContentAndReturn(manga, replaceExisting = true)
                val currentManga = mangaDataRepository.findContentById(storedManga.id, withChapters = true) ?: storedManga
                val displayManga = if (task.displayMangaId != null && task.displayMangaId != task.executionMangaId) {
                    mangaDataRepository.findDisplayContentById(task.displayMangaId, withChapters = false)
                } else {
                    mangaDataRepository.findDisplayContentById(currentManga.id, withChapters = false)
                }
                val storedDisplayManga = displayManga
                    ?.takeIf { it.id != currentManga.id }
                    ?.let { representativeManga ->
                        mangaDataRepository.storeContentAndReturn(representativeManga, replaceExisting = false)
                    }
                val displayMangaId = storedDisplayManga?.id ?: displayManga?.id ?: currentManga.id
                val normalizedTask = DownloadTask.createExecutionTask(
                    executionMangaId = currentManga.id,
                    displayMangaId = displayMangaId,
                    isPaused = task.isPaused,
                    isSilent = task.isSilent,
                    executionChapterIds = task.executionChapterIds,
                    executionChapterRefs = task.executionChapterRefs,
                    destination = task.destination,
                    format = task.format,
                    includeNovelImages = task.includeNovelImages,
                    allowMeteredNetwork = task.allowMeteredNetwork,
                    preferredQuality = task.preferredQuality,
                    videoSubtitleSelection = task.videoSubtitleSelection,
                    kind = task.kind,
                    isRetranslation = task.isRetranslation,
                )
                OneTimeWorkRequestBuilder<DownloadWorker>()
                    .setConstraints(if (task.kind == DownloadTaskKind.PREPARE_PERSISTENT_SUPER_RESOLUTION) Constraints.NONE else createConstraints(task.allowMeteredNetwork))
                    .addTag(TAG)
                    .keepResultsForAtLeast(30, TimeUnit.DAYS)
                    .setBackoffCriteria(BackoffPolicy.LINEAR, 10, TimeUnit.SECONDS)
                    .setInputData(normalizedTask.toData())
                    .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                    .build()
            }
            workManager.enqueue(requests).await()
        }

        private fun createConstraints(allowMeteredNetwork: Boolean) = Constraints.Builder()
            .setRequiredNetworkType(if (allowMeteredNetwork) NetworkType.CONNECTED else NetworkType.UNMETERED)
            .build()
    }

    /**
     * 验证文件是否为有效的电子书文件（按格式校验 header）。
     *
     * - EPUB/FB2/…（ZIP 容器）：PK magic（0x50 0x4B）
     * - PDF：%PDF- header
     * - DJVU：AT&TFORM header
     * - TXT：任意 UTF-8 文本（仅排除 HTML 错误页）
     */
    private fun isValidEbookFile(file: File, format: EbookFormat?): Boolean {
        if (!file.exists() || file.length() < 4) {
            return false
        }
        return try {
            file.inputStream().use { input ->
                val header = ByteArray(8)
                val read = input.read(header)
                if (read < 2) return false
                when (format) {
                    EbookFormat.PDF -> {
                        val sig = String(header, 0, minOf(5, read), Charsets.US_ASCII)
                        sig == "%PDF-"
                    }
                    EbookFormat.DJVU -> {
                        header[0] == 0x41.toByte() && header[1] == 0x54.toByte() && // 'A''T'
                            header[2] == 0x26.toByte() && header[3] == 0x54.toByte() // '&''T'
                    }
                    else -> {
                        // EPUB/FB2/TXT 等：ZIP/PK 或纯文本（排除 HTML）
                        val isZip = header[0] == 0x50.toByte() && header[1] == 0x4B.toByte()
                        if (isZip) return true
                        val text = String(header, 0, read, Charsets.UTF_8)
                        !text.contains("<!DOCTYPE", ignoreCase = true) && !text.startsWith("<html", ignoreCase = true)
                    }
                }
            }
        } catch (e: Exception) {
            false
        }
    }

    /**
     * 读取文件头部用于调试
     */
    private fun readFileHead(file: File, maxBytes: Int): String {
        if (!file.exists()) return "[File does not exist]"

        return try {
            file.inputStream().use { input ->
                val bytes = ByteArray(minOf(maxBytes, file.length().toInt()))
                input.read(bytes)

                // 尝试作为文本读取（如果是HTML错误页）
                val text = String(bytes, Charsets.UTF_8)
                if (text.contains("<!DOCTYPE", ignoreCase = true) ||
                    text.contains("<html", ignoreCase = true)) {
                    "[HTML detected] $text"
                } else {
                    // 显示hex dump
                    bytes.joinToString(" ") { "%02X".format(it) }
                }
            }
        } catch (e: Exception) {
            "[Error reading file: ${e.message}]"
        }
    }

    private companion object {

        const val MAX_RETRY_DELAY = 7_200_000L // 2 hours
        const val TAG = "download"
        private const val PAGE_NAME_PATTERN = "%08d_%04d%04d"
        private const val VIDEO_PROBE_BYTE_LIMIT = 1024L
        private const val HLS_ESTIMATE_TIMEOUT_MS = 8_000L
    }

    @AssistedFactory
    interface Factory : WorkerAssistedFactory<DownloadWorker>
}
