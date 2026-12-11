package org.skepsun.kototoro.download.ui.dialog

import androidx.collection.ArrayMap
import androidx.collection.ArraySet
import androidx.collection.MutableLongLongMap
import androidx.lifecycle.SavedStateHandle
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.model.getPreferredBranch
import org.skepsun.kototoro.core.model.parcelable.ParcelableContent
import org.skepsun.kototoro.core.nav.AppRouter
import org.skepsun.kototoro.core.parser.ContentDataRepository
import org.skepsun.kototoro.core.parser.ContentRepository
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.DownloadFormat
import org.skepsun.kototoro.core.ui.BaseViewModel
import org.skepsun.kototoro.core.util.ext.MutableEventFlow
import org.skepsun.kototoro.core.util.ext.call
import org.skepsun.kototoro.core.util.ext.printStackTraceDebug
import org.skepsun.kototoro.core.util.ext.require
import org.skepsun.kototoro.core.model.getContentType
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.download.ui.worker.DownloadTask
import org.skepsun.kototoro.download.ui.worker.DownloadWorker
import org.skepsun.kototoro.download.ui.worker.ExecutionChapterRef
import org.skepsun.kototoro.download.ui.worker.VideoDownloadSubtitleSelection
import org.skepsun.kototoro.history.data.HistoryRepository
import org.skepsun.kototoro.local.data.LocalMangaRepository
import org.skepsun.kototoro.local.data.LocalStorageManager
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.util.mapToSet
import org.skepsun.kototoro.parsers.util.runCatchingCancellable
import org.skepsun.kototoro.parsers.util.sizeOrZero
import org.skepsun.kototoro.parsers.util.suspendlazy.suspendLazy
import org.skepsun.kototoro.settings.storage.DirectoryModel
import org.skepsun.kototoro.video.domain.BatchVideoQuality
import org.skepsun.kototoro.video.domain.resolveVideoCandidates
import org.skepsun.kototoro.video.player.MeasuredVideoSize
import org.skepsun.kototoro.video.player.VideoQualitySizeProber
import javax.inject.Inject

@HiltViewModel
class DownloadDialogViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val scheduler: DownloadWorker.Scheduler,
    private val localStorageManager: LocalStorageManager,
    private val localContentRepository: LocalMangaRepository,
    private val contentDataRepository: ContentDataRepository,
    private val mangaRepositoryFactory: ContentRepository.Factory,
    private val historyRepository: HistoryRepository,
    private val settings: AppSettings,
    private val videoQualitySizeProber: VideoQualitySizeProber,
) : BaseViewModel() {

    private val initialManga = savedStateHandle.get<Array<ParcelableContent>>(AppRouter.KEY_MANGA)
        ?.map { it.manga }
        .orEmpty()
    private val initialMangaIds = savedStateHandle.get<LongArray>(AppRouter.KEY_ID)?.toList().orEmpty()

    var manga: List<Content> = emptyList()
        private set

    private val mangaDetails = suspendLazy {
        coroutineScope {
            manga.map { m ->
                async { m.getDetails() }
            }.awaitAll()
        }
    }
    val onScheduled = MutableEventFlow<Boolean>()
    val defaultFormat = MutableStateFlow<DownloadFormat?>(null)
    val availableDestinations = MutableStateFlow(listOf(defaultDestination()))
    val chaptersSelectOptions = MutableStateFlow(
        ChapterSelectOptions(
            wholeContent = ChaptersSelectMacro.WholeContent(0),
            wholeBranch = null,
            firstChapters = null,
            unreadChapters = null,
        ),
    )
    val isOptionsLoading = MutableStateFlow(true)
    val videoQualities = MutableStateFlow<List<String>?>(null)

    /** Download sizes of the quality options, keyed by option title; filled in as they are measured. */
    val videoQualitySizes = MutableStateFlow<Map<String, MeasuredVideoSize>>(emptyMap())
    val isVideoContent = MutableStateFlow(false)
    val isVideoQualitiesLoading = MutableStateFlow(false)
    internal val videoBatchLibrary = MutableStateFlow<VideoBatchLibrary?>(null)

    private var isInitialized = false

    init {
        launchJob(Dispatchers.Default) {
            if (initialMangaIds.isEmpty()) return@launchJob
            val resolved = initialMangaIds.mapNotNull { id ->
                contentDataRepository.findDisplayContentById(id, withChapters = false)
                    ?: initialManga.firstOrNull { it.id == id }
            }
            if (resolved.isNotEmpty()) {
                initialize(resolved)
            }
        }
    }

    fun initialize(mangaList: List<Content>) {
        if (isInitialized || mangaList.isEmpty()) return
        isInitialized = true
        this.manga = mangaList

        launchJob(Dispatchers.Default) {
            defaultFormat.value = settings.preferredDownloadFormat
        }
        val singleVideo = mangaList.singleOrNull()?.source?.getContentType()
            .let { it == ContentType.VIDEO || it == ContentType.HENTAI_VIDEO }
        launchJob(Dispatchers.Default) {
            try {
                if (singleVideo) {
                    val work = mangaDetails.get().single()
                    val history = historyRepository.getOne(work)
                    videoBatchLibrary.value = VideoBatchLibrary(
                        work = work,
                        episodes = work.chapters.orEmpty(),
                        preferredLine = work.getPreferredBranch(history),
                        resumeEpisodeId = history?.chapterId,
                    )
                } else {
                    loadAvailableOptions()
                }
            } finally {
                isOptionsLoading.value = false
            }
        }
        if (!singleVideo) launchJob(Dispatchers.Default) {
            try {
                val firstManga = mangaDetails.get().firstOrNull()
                if (firstManga?.source?.getContentType() == ContentType.VIDEO) {
                    isVideoContent.value = true
                    isVideoQualitiesLoading.value = true
                    loadAvailableVideoQualities()
                }
            } catch (e: Exception) {
                e.printStackTraceDebug()
            } finally {
                isVideoQualitiesLoading.value = false
            }
        }
        loadAvailableDestinations()
    }

    fun confirm(
        startNow: Boolean,
        chaptersMacro: ChaptersSelectMacro,
        format: DownloadFormat?,
        destination: DirectoryModel?,
        allowMetered: Boolean,
        preferredQuality: String? = null,
        includeNovelImages: Boolean = settings.isDownloadNovelImagesEnabled,
    ) {
        launchLoadingJob(Dispatchers.Default) {
            val tasks = mangaDetails.get().map { m ->
                val chapters = checkNotNull(m.chapters) { "Content \"${m.title}\" cannot be loaded" }
                val selectedChapterIds = chaptersMacro.getChaptersIds(m.id, chapters)
                val selectedChapterRefs = selectedChapterIds
                    ?.mapNotNull { chapterId -> chapters.firstOrNull { it.id == chapterId }?.let(ExecutionChapterRef::fromChapter) }
                m to DownloadTask.createExecutionTask(
                    executionMangaId = m.id,
                    displayMangaId = m.id,
                    isPaused = !startNow,
                    isSilent = false,
                    executionChapterIds = selectedChapterIds?.toLongArray(),
                    executionChapterRefs = selectedChapterRefs,
                    destination = destination?.root?.uri,
                    format = format,
                    includeNovelImages = includeNovelImages,
                    allowMeteredNetwork = allowMetered,
                    preferredQuality = preferredQuality,
                )
            }
            scheduler.schedule(tasks)
            onScheduled.call(startNow)
        }
    }

    internal suspend fun loadVideoBatchProbe(plan: VideoBatchPlan, quality: BatchVideoQuality): VideoBatchProbe =
        withContext(Dispatchers.IO) {
            val repo = mangaRepositoryFactory.create(plan.library.work.source)
            val permits = Semaphore(2)
            val samples = representativeDownloadEpisodes(plan.episodes).map { episode ->
                async {
                    permits.withPermit {
                        withTimeoutOrNull(10_000) {
                            runCatchingCancellable {
                                val candidates = repo.resolveVideoCandidates(episode)
                                videoQualitySizeProber.selectAndMeasure(
                                    candidates, quality, settings.preferredDownloadVideoQuality,
                                )
                            }.getOrNull()
                        }
                    }
                }
            }.awaitAll()
            VideoBatchProbe(
                subtitles = samples.flatMap { sample ->
                    sample?.first?.subtitleTracks.orEmpty().mapNotNull { track ->
                        if (track.uri == null) return@mapNotNull null
                        val key = VideoDownloadSubtitleSelection.key(track.languageTag, track.label)
                            ?: return@mapNotNull null
                        VideoBatchSubtitle(key, track.label.ifBlank { track.languageTag.orEmpty() })
                    }
                }.distinctBy(VideoBatchSubtitle::key).sortedBy(VideoBatchSubtitle::label),
                sizes = samples.mapNotNull { it?.second },
                sampleWithoutMatch = samples.count { it != null && it.first == null },
            )
        }

    internal suspend fun videoDestinationFreeBytes(destination: DirectoryModel?): Long? =
        withContext(Dispatchers.IO) {
            val root = destination?.root ?: localStorageManager.getVideoStorageRoot()
            root?.let { localStorageManager.computeAvailableSize(it) }
        }

    internal fun confirmVideoBatch(
        plan: VideoBatchPlan,
        quality: BatchVideoQuality,
        subtitleSelection: String?,
        startNow: Boolean,
        destination: DirectoryModel?,
        allowMetered: Boolean,
    ) {
        if (plan.episodes.isEmpty()) return
        launchLoadingJob(Dispatchers.Default) {
            val work = plan.library.work
            scheduler.schedule(
                plan.episodes.chunked(400).map { chunk ->
                    work to DownloadTask.createExecutionTask(
                        executionMangaId = work.id,
                        displayMangaId = work.id,
                        isPaused = !startNow,
                        isSilent = false,
                        executionChapterIds = chunk.map { it.id }.toLongArray(),
                        executionChapterRefs = chunk.map(ExecutionChapterRef::fromChapter),
                        destination = destination?.root?.uri,
                        format = null,
                        allowMeteredNetwork = allowMetered,
                        preferredQuality = quality.token,
                        videoSubtitleSelection = subtitleSelection,
                    )
                },
            )
            onScheduled.call(startNow)
        }
    }

    fun setSelectedBranch(branch: String?) {
        val snapshot = chaptersSelectOptions.value
        chaptersSelectOptions.value = snapshot.copy(
            wholeBranch = snapshot.wholeBranch?.copy(branch),
        )
    }

    fun setFirstChaptersCount(count: Int) {
        val snapshot = chaptersSelectOptions.value
        chaptersSelectOptions.value = snapshot.copy(
            firstChapters = snapshot.firstChapters?.copy(count),
        )
    }

    fun setUnreadChaptersCount(count: Int) {
        val snapshot = chaptersSelectOptions.value
        chaptersSelectOptions.value = snapshot.copy(
            unreadChapters = snapshot.unreadChapters?.copy(count),
        )
    }

    fun isDownloadNovelImagesEnabled(): Boolean = settings.isDownloadNovelImagesEnabled

    private fun defaultDestination() = DirectoryModel(
        title = null,
        titleRes = R.string.system_default,
        root = null,
        isRemovable = false,
        isChecked = true,
        isAvailable = true,
    )

    private suspend fun loadAvailableOptions() {
        val details = mangaDetails.get()
        var totalChapters = 0
        val branches = ArrayMap<String?, Int>()
        var maxChapters = 0
        var maxUnreadChapters = 0
        val preferredBranches = ArraySet<String?>(details.size)
        val currentChaptersIds = MutableLongLongMap(details.size)

        details.forEach { m ->
            val history = historyRepository.getOne(m)
            if (history != null) {
                val historyChapter = m.chapters?.firstOrNull { it.id == history.chapterId }
                if (historyChapter != null) {
                    currentChaptersIds[m.id] = historyChapter.id
                }
                val unreadChaptersCount = if (historyChapter != null) {
                    m.chapters?.dropWhile { it.id != historyChapter.id }.sizeOrZero()
                } else {
                    m.chapters.sizeOrZero()
                }
                maxUnreadChapters = maxOf(maxUnreadChapters, unreadChaptersCount)
            } else {
                maxUnreadChapters = maxOf(maxUnreadChapters, m.chapters.sizeOrZero())
            }
            maxChapters = maxOf(maxChapters, m.chapters.sizeOrZero())
            preferredBranches.add(m.getPreferredBranch(history))
            m.chapters?.forEach { c ->
                totalChapters++
                branches.increment(c.branch)
            }
        }
        val defaultBranch = preferredBranches.firstOrNull()
        chaptersSelectOptions.value = ChapterSelectOptions(
            wholeContent = ChaptersSelectMacro.WholeContent(totalChapters),
            wholeBranch = if (branches.size > 1) {
                ChaptersSelectMacro.WholeBranch(
                    branches = branches,
                    selectedBranch = defaultBranch,
                )
            } else {
                null
            },
            firstChapters = if (maxChapters > 0) {
                ChaptersSelectMacro.FirstChapters(
                    chaptersCount = minOf(5, maxChapters),
                    maxAvailableCount = maxChapters,
                    branch = defaultBranch,
                )
            } else {
                null
            },
            unreadChapters = if (currentChaptersIds.isNotEmpty()) {
                ChaptersSelectMacro.UnreadChapters(
                    chaptersCount = minOf(5, maxUnreadChapters),
                    maxAvailableCount = maxUnreadChapters,
                    currentChaptersIds = currentChaptersIds,
                )
            } else {
                null
            },
        )
    }

    private fun loadAvailableDestinations() = launchJob(Dispatchers.Default) {
        val type = manga.firstOrNull()?.source?.getContentType()
        val isVideo = type == ContentType.VIDEO || type == ContentType.HENTAI_VIDEO
        val isNovel = type == ContentType.NOVEL
        val defaultDir = if (isVideo) {
            localStorageManager.getVideoStorageRoot()
        } else {
            manga.mapToSet { localContentRepository.getOutputDir(it, null) }.singleOrNull()
        }

        val dirs = when {
            isVideo -> localStorageManager.getVideoWriteableRoots()
            isNovel -> localStorageManager.getNovelWriteableRoots()
            else -> localStorageManager.getWriteableRoots()
        }
        availableDestinations.value = buildList(dirs.size + 1) {
            if (isVideo || defaultDir == null) {
                add(defaultDestination())
            } else if (defaultDir !in dirs) {
                add(
                    DirectoryModel(
                        title = localStorageManager.getDirectoryDisplayName(defaultDir, isFullPath = false),
                        titleRes = 0,
                        root = defaultDir,
                        isChecked = true,
                        isAvailable = true,
                        isRemovable = false,
                    ),
                )
            }
            dirs.mapTo(this) { dir ->
                DirectoryModel(
                    title = localStorageManager.getDirectoryDisplayName(dir, isFullPath = false),
                    titleRes = 0,
                    root = dir,
                    isChecked = !isVideo && dir == defaultDir,
                    isAvailable = true,
                    isRemovable = false,
                )
            }
        }
    }

    private suspend fun loadAvailableVideoQualities() {
        val firstManga = mangaDetails.get().firstOrNull() ?: return
        val firstChapter = firstManga.chapters?.firstOrNull() ?: return
        val repo = mangaRepositoryFactory.create(firstManga.source)

        runCatchingCancellable {
            val candidates = repo.resolveVideoCandidates(firstChapter)
                .filter { it.title.trim().isNotEmpty() }
                .distinctBy { it.title.trim() }
            if (candidates.isNotEmpty()) {
                videoQualities.value = candidates.map { it.title.trim() }
                // The options are usable right away; sizes show up next to them as they are measured.
                launchJob(Dispatchers.IO) {
                    videoQualitySizeProber.measureEach(candidates) { title, size ->
                        videoQualitySizes.update { it + (title to size) }
                    }
                }
            }
        }.onFailure {
            it.printStackTraceDebug()
        }
    }

    private suspend fun Content.getDetails(): Content = runCatchingCancellable {
        mangaRepositoryFactory.create(source).getDetails(this)
    }.onFailure { e ->
        e.printStackTraceDebug()
    }.getOrDefault(this)

    private fun <T> MutableMap<T, Int>.increment(key: T) {
        put(key, getOrDefault(key, 0) + 1)
    }
}
