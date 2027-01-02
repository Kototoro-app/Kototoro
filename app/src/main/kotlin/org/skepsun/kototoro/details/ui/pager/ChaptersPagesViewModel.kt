package org.skepsun.kototoro.details.ui.pager

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.skepsun.kototoro.video.player.MeasuredVideoSize
import org.skepsun.kototoro.video.player.VideoQualitySizeProber
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.plus
import kotlinx.coroutines.withContext
import okio.FileNotFoundException
import org.skepsun.kototoro.R
import org.skepsun.kototoro.bookmarks.domain.Bookmark
import org.skepsun.kototoro.bookmarks.domain.BookmarksRepository
import org.skepsun.kototoro.core.model.getLocale
import org.skepsun.kototoro.core.model.getPreferredBranch
import org.skepsun.kototoro.core.model.isLocal
import org.skepsun.kototoro.core.model.toChipModel
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.observeAsStateFlow
import org.skepsun.kototoro.core.ui.BaseViewModel
import org.skepsun.kototoro.core.ui.chapters.chapterBranchOptions
import org.skepsun.kototoro.parsers.model.ContentChapter
import org.skepsun.kototoro.core.ui.util.ReversibleAction
import org.skepsun.kototoro.core.util.LocaleStringComparator
import org.skepsun.kototoro.core.util.ext.MutableEventFlow
import org.skepsun.kototoro.core.util.ext.call
import org.skepsun.kototoro.core.util.ext.combine
import org.skepsun.kototoro.core.util.ext.requireValue
import org.skepsun.kototoro.core.util.ext.sortedWithSafe
import org.skepsun.kototoro.details.data.ContentDetails
import org.skepsun.kototoro.details.domain.DetailsInteractor
import org.skepsun.kototoro.details.domain.calculateGroupedChapterProgress
import org.skepsun.kototoro.details.ui.DetailsActivity
import org.skepsun.kototoro.details.ui.DetailsViewModel
import org.skepsun.kototoro.details.ui.mapChapters
import org.skepsun.kototoro.details.ui.model.ChapterListItem
import org.skepsun.kototoro.download.ui.worker.DownloadTask
import org.skepsun.kototoro.download.ui.worker.DownloadTaskKind
import org.skepsun.kototoro.download.ui.worker.DownloadWorker
import org.skepsun.kototoro.download.ui.worker.ExecutionChapterRef
import org.skepsun.kototoro.download.ui.worker.VideoDownloadSubtitleSelection
import org.skepsun.kototoro.reader.translate.data.ChapterTranslationStore
import org.skepsun.kototoro.reader.translate.data.TranslatedChapters
import org.skepsun.kototoro.reader.translate.data.resolveChapterTranslationKey
import org.skepsun.kototoro.reader.translate.data.resolveChapterTranslationLanguagePair
import org.skepsun.kototoro.history.data.HistoryRepository
import org.skepsun.kototoro.list.domain.ListFilterOption
import org.skepsun.kototoro.local.domain.DeleteLocalContentUseCase
import org.skepsun.kototoro.local.domain.model.LocalContent
import org.skepsun.kototoro.core.parser.ContentRepository
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.core.model.getContentType
import org.skepsun.kototoro.parsers.model.ContentType

import org.skepsun.kototoro.parsers.model.ContentState
import org.skepsun.kototoro.reader.ui.ReaderActivity
import org.skepsun.kototoro.reader.ui.ReaderState
import org.skepsun.kototoro.reader.ui.ReaderViewModel
import org.skepsun.kototoro.video.domain.VideoCandidate
import org.skepsun.kototoro.video.data.ExternalVideoDownload
import org.skepsun.kototoro.video.data.toExternalDownload
import org.skepsun.kototoro.video.domain.resolveDownloadVideoCandidate
import org.skepsun.kototoro.video.domain.resolveVideoCandidates
import org.skepsun.kototoro.core.model.isNsfw
import org.skepsun.kototoro.sourcescore.SourceProbeGate
import org.skepsun.kototoro.sourcescore.withUserProbeOrigin
import org.skepsun.kototoro.video.ui.VideoPlayerActivity
import org.skepsun.kototoro.video.ui.VideoChaptersViewModel
import java.time.Instant

abstract class ChaptersPagesViewModel(
    @JvmField protected val settings: AppSettings,
    @JvmField protected val interactor: DetailsInteractor,
    private val bookmarksRepository: BookmarksRepository,
    private val historyRepository: HistoryRepository,
    private val downloadScheduler: DownloadWorker.Scheduler,
    private val deleteLocalContentUseCase: DeleteLocalContentUseCase,
    protected val mangaRepositoryFactory: ContentRepository.Factory,
    private val localStorageChanges: SharedFlow<LocalContent?>,
    private val chapterTranslationStore: ChapterTranslationStore,
    private val videoQualitySizeProber: VideoQualitySizeProber,
    /** Given by a page that wants its first frame out before any of the work below begins. */
    pageStart: PageStart? = null,
) : BaseViewModel() {

    /** For what begins while this model is being created. */
    protected val startDispatcher: CoroutineDispatcher =
        pageStart?.behind(Dispatchers.Default) ?: Dispatchers.Default
    protected val startIoDispatcher: CoroutineDispatcher = pageStart?.behind(Dispatchers.IO) ?: Dispatchers.IO

    /**
     * For the states of this model. Under a [PageStart] only a few are worked out at the same time, for as long as the
     * model lives: they all start together when the page opens, and must leave it a free core then.
     */
    protected val stateScope: CoroutineScope = viewModelScope +
        if (pageStart != null) startDispatcher.limitedParallelism(STATE_PARALLELISM) else startDispatcher

    val mangaDetails = MutableStateFlow<ContentDetails?>(null)
    val readingState = MutableStateFlow<ReaderState?>(null)

    /** Furthest chapter in saved history, or 0 when unavailable. */
    val furthestReadChapterId = MutableStateFlow(0L)

    data class VideoSubtitleOption(val key: String, val label: String)

    data class QualityProbeResult(
        val snapshot: Set<Long>,
        val qualities: List<String>,
        val subtitlesByQuality: Map<String?, List<VideoSubtitleOption>> = emptyMap(),
        val defaultQuality: String? = null,
        /** The probed episode, not a promise that the other episodes have the same streams. */
        val episodeTitle: String? = null,
        val selectedEpisodes: List<ContentChapter> = emptyList(),
        val measureBatchSample: (suspend (String?) -> Unit)? = null,
        /** Single episode only: what to hand to another app per quality; a `null` value must stay in the app. */
        val externalByQuality: Map<String?, ExternalVideoDownload?>? = null,
    )
    val onShowVideoQualityDialog = MutableEventFlow<QualityProbeResult>()

    /**
     * Sizes of the quality options of the open quality dialog, keyed by option title; filled in as they are
     * measured. `null` marks a size that turned out to be unknown.
     */
    val videoQualitySizes = MutableStateFlow<Map<String, MeasuredVideoSize?>>(emptyMap())
    private var videoQualitySizeJob: Job? = null

    val onActionDone = MutableEventFlow<ReversibleAction>()
    val onDownloadStarted = MutableEventFlow<Unit>()
    val onShowMessage = MutableEventFlow<Int>()
    val onContentRemoved = MutableEventFlow<Content>()

    private val chaptersQuery = MutableStateFlow("")
    val chapterQuery: StateFlow<String> = chaptersQuery
    val selectedBranch = MutableStateFlow<String?>(null)

    val manga = mangaDetails.map { x -> x?.toContent() }
        .withErrorHandling()
        .stateIn(stateScope, SharingStarted.Eagerly, null)

    val coverUrl = mangaDetails.map { x -> x?.coverUrl }
        .withErrorHandling()
        .stateIn(stateScope, SharingStarted.Eagerly, null)

    val isChaptersReversed = settings.observeAsStateFlow(
        scope = stateScope,
        key = AppSettings.KEY_REVERSE_CHAPTERS,
        valueProducer = { isChaptersReverse },
    )

    val isChaptersInGridView = settings.observeAsStateFlow(
        scope = stateScope,
        key = AppSettings.KEY_GRID_VIEW_CHAPTERS,
        valueProducer = { isChaptersGridView },
    )

    val isHideReadChapters = settings.observeAsStateFlow(
        scope = stateScope,
        key = AppSettings.KEY_HIDE_READ_CHAPTERS,
        valueProducer = { isHideReadChapters },
    )

    val isKeepReadChaptersDimmed = settings.observeAsStateFlow(
        scope = stateScope,
        key = AppSettings.KEY_KEEP_READ_CHAPTERS_DIMMED,
        valueProducer = { keepReadChaptersDimmed },
    )

    val isMergeRepeatedChapters = settings.observeAsStateFlow(
        scope = stateScope,
        key = AppSettings.KEY_MERGE_REPEATED_CHAPTERS,
        valueProducer = { isMergeRepeatedChapters },
    )

    val showMergeRepeatedChapters = mangaDetails.map { it?.chapters?.size ?: 0 > 1 }
        .stateIn(stateScope, SharingStarted.Eagerly, false)

    val isDownloadedOnly = MutableStateFlow(false)

    val newChaptersCount = mangaDetails.flatMapLatest { d ->
        if (d?.isLocal == false) {
            interactor.observeNewChapters(d.id)
        } else {
            flowOf(0)
        }
    }.stateIn(stateScope, SharingStarted.Eagerly, 0)

    val emptyReason: StateFlow<EmptyContentReason?> = combine(
        mangaDetails,
        isLoading,
        onError.onStart { emit(null) },
    ) { details, loading, error ->
        when {
            details == null || loading -> null
            details.chapters.isNotEmpty() -> null
            details.toContent().state == ContentState.RESTRICTED -> EmptyContentReason.RESTRICTED
            error != null -> EmptyContentReason.LOADING_ERROR
            else -> EmptyContentReason.NO_CHAPTERS
        }
    }.stateIn(stateScope, SharingStarted.WhileSubscribed(), null)

    val bookmarks = mangaDetails.flatMapLatest {
        if (it != null) {
            bookmarksRepository.observeBookmarks(it.toContent()).withErrorHandling()
        } else {
            flowOf(emptyList())
        }
    }.stateIn(stateScope, SharingStarted.Lazily, emptyList())

    private val downloadInvalidation = MutableStateFlow(0)

    private val translationRefresh = MutableStateFlow(0)

    /**
     * Re-reads stored translations when the user edits anything that changes the produced pixels, so a
     * finished chapter flips to "made with other settings" without leaving the screen.
     */
    private val translationRecipeRefresh: Flow<String?> = settings.observeChanges()
        .filter { key -> key == null || key.startsWith(TRANSLATION_PREF_PREFIX) }
        // Preference listeners only fire on change, so without an initial value the five-way combine below
        // would never emit and the chapter list would stay at its initial empty state.
        .onStart { emit(null) }

    /**
     * Chapters whose background translation already finished, split by whether it still matches the
     * current translation settings.
     *
     * The rendered pages live in an evictable page cache, so this marker is the only stable signal the
     * chapter list can use for the "translated" badge; the recipe fingerprint lets the same record say
     * "made with older settings, offer a re-translate".
     */
    private val translatedChaptersFlow: Flow<TranslatedChapters> = if (
        org.skepsun.kototoro.core.edition.EditionProfile.isPure
    ) {
        kotlinx.coroutines.flow.flowOf(TranslatedChapters.EMPTY)
    } else {
        combine(
            mangaDetails,
            translationRefresh,
            settings.observeAsStateFlow(
                scope = stateScope,
                key = AppSettings.KEY_READER_TRANSLATION_SOURCE_LANG,
                valueProducer = { readerTranslationSourceLanguage },
            ),
            settings.observeAsStateFlow(
                scope = stateScope,
                key = AppSettings.KEY_READER_TRANSLATION_TARGET_LANG,
                valueProducer = { readerTranslationTargetLanguage },
            ),
            translationRecipeRefresh,
        ) { details, _, sourceLanguage, targetLanguage, _ ->
            val content = details?.toContent() ?: return@combine TranslatedChapters.EMPTY
            val languagePair = resolveChapterTranslationLanguagePair(
                preferredSourceLanguage = sourceLanguage,
                contentLanguage = content.source.getLocale()?.language,
                targetLanguage = targetLanguage,
            )
            val key = settings.resolveChapterTranslationKey(
                sourceLang = languagePair.first,
                targetLang = languagePair.second,
            )
            val states = chapterTranslationStore.chapterStates(mangaId = content.id, key = key)
            if (states.isEmpty()) {
                TranslatedChapters.EMPTY
            } else {
                TranslatedChapters(
                    ready = states.filterValues { it.isPrepared && !it.isStale }.keys.toSet(),
                    stale = states.filterValues { it.isPrepared && it.isStale }.keys.toSet(),
                    partial = buildMap {
                        for ((chapterId, state) in states) {
                            val progress = state.progress ?: continue
                            if (state.isPartial) put(chapterId, progress)
                        }
                    },
                )
            }
        }
            // Belt and braces: the chapter list itself must never be held empty while waiting for a badge input.
            .onStart { emit(TranslatedChapters.EMPTY) }
            .distinctUntilChanged()
    }

    val translatedChapterIds: StateFlow<Set<Long>> = translatedChaptersFlow
        .map { it.ready + it.stale }
        .stateIn(stateScope, SharingStarted.Eagerly, emptySet())

    /**
     * Persists how far a chapter translation got, for the chapter list to show.
     *
     * The interactive reader has no "job" to write this: it translates the pages it shows. Calling this after
     * each page turns the reader's lazy progress into the same ledger the background job fills, so a chapter
     * translated inside the reader is marked translated (or partially translated) exactly like a job's output.
     */
    protected suspend fun recordChapterTranslationProgress(
        mangaId: Long,
        chapterId: Long,
        donePages: Int,
        totalPages: Int,
    ) {
        if (org.skepsun.kototoro.core.edition.EditionProfile.isPure) return
        if (mangaId == 0L || chapterId == 0L || totalPages <= 0 || donePages <= 0) return
        val content = mangaDetails.value?.toContent() ?: return
        val languagePair = resolveChapterTranslationLanguagePair(
            preferredSourceLanguage = settings.readerTranslationSourceLanguage,
            contentLanguage = content.source.getLocale()?.language,
            targetLanguage = settings.readerTranslationTargetLanguage,
        )
        val key = settings.resolveChapterTranslationKey(
            sourceLang = languagePair.first,
            targetLang = languagePair.second,
        )
        chapterTranslationStore.markProgress(
            mangaId = mangaId,
            chapterId = chapterId,
            key = key,
            donePages = donePages,
            totalPages = totalPages,
        )
        if (donePages >= totalPages) {
            chapterTranslationStore.markPrepared(
                mangaId = mangaId,
                chapterId = chapterId,
                key = key,
                pages = totalPages,
            )
        }
    }

    /** Ids whose stored translation came from other settings; the row offers a re-translate for them. */
    val staleTranslationChapterIds: StateFlow<Set<Long>> = translatedChaptersFlow
        .map { it.stale }
        .stateIn(stateScope, SharingStarted.Eagerly, emptySet())

    private val translatedChapterIdsFlow: Flow<Set<Long>> = translatedChaptersFlow.map { it.ready }

    private val chapterSourceDetails = mangaDetails.distinctUntilChanged { old, new ->
        old === new || (
            old != null && new != null &&
                old.id == new.id &&
                old.isLocal == new.isLocal &&
                old.toContent().source.getContentType() == new.toContent().source.getContentType() &&
                old.allChapters == new.allChapters &&
                old.local?.manga?.chapters == new.local?.manga?.chapters
            )
    }

    private val baseChaptersFlow = combine(
        chapterSourceDetails,
        combine(readingState, furthestReadChapterId, isKeepReadChaptersDimmed) { state, furthest, keepDimmed ->
            ReadMarks(current = state?.chapterId ?: 0L, furthest = furthest, keepDimmed = keepDimmed)
        }.distinctUntilChanged(),
        selectedBranch,
        newChaptersCount,
        bookmarks,
        isChaptersInGridView,
        isDownloadedOnly,
        isMergeRepeatedChapters,
    ) { manga, marks, branch, news, bookmarks, grid, downloadedOnly, mergeRepeated ->
        if (manga == null || (manga.allChapters.isEmpty() && manga.local?.manga?.chapters.isNullOrEmpty())) {
            return@combine emptyList()
        }
        val baseChapters = if (mergeRepeated) {
            val allBranches = manga.chapters.keys.toList()
            if (allBranches.size > 1) {
                allBranches.flatMap { b ->
                    manga.mapChapters(
                        currentChapterId = marks.current,
                        furthestChapterId = marks.furthest,
                        newCount = news,
                        branch = b,
                        bookmarks = bookmarks,
                        isGrid = grid,
                        isDownloadedOnly = downloadedOnly,
                        shareProgressAcrossBranches = true,
                        keepReadChaptersDimmed = marks.keepDimmed,
                    )
                }
            } else {
                manga.mapChapters(
                    currentChapterId = marks.current,
                    furthestChapterId = marks.furthest,
                    newCount = news,
                    branch = branch,
                    bookmarks = bookmarks,
                    isGrid = grid,
                    isDownloadedOnly = downloadedOnly,
                    keepReadChaptersDimmed = marks.keepDimmed,
                )
            }
        } else {
            manga.mapChapters(
                currentChapterId = marks.current,
                furthestChapterId = marks.furthest,
                newCount = news,
                branch = branch,
                bookmarks = bookmarks,
                isGrid = grid,
                isDownloadedOnly = downloadedOnly,
                keepReadChaptersDimmed = marks.keepDimmed,
            )
        }
        baseChapters
    }.combine(downloadInvalidation) { chapters, _ ->
        // Reread the index when a download changes, even if the source list is unchanged.
        expandEpubChaptersIfNeeded(chapters)
    }

    val chapters = combine(
        combine(baseChaptersFlow, translatedChaptersFlow) { list, translated ->
            if (translated.isEmpty) {
                list
            } else {
                list.map { item ->
                    val isReady = item.chapter.id in translated.ready
                    val isStale = item.chapter.id in translated.stale
                    val partial = translated.partial[item.chapter.id]
                    if (isReady || isStale || partial != null) {
                        item.copy(
                            isTranslated = isReady,
                            isTranslationStale = isStale,
                            translationProgress = partial,
                        )
                    } else {
                        item
                    }
                }
            }
        },
        isChaptersReversed,
        isHideReadChapters,
        isMergeRepeatedChapters,
        chaptersQuery,
    ) { list, reversed, hideReadChapters, mergeRepeatedChapters, query ->
        val filtered = list.hideReadAndOrder(hideRead = hideReadChapters, reversed = reversed)
        val merged = if (mergeRepeatedChapters) filtered.mergeRepeated() else filtered
        merged.filterSearch(query)
    }.stateIn(stateScope, SharingStarted.Eagerly, emptyList())

    protected fun notifyDownloadChanged() {
        downloadInvalidation.value = downloadInvalidation.value + 1
    }

    /**
     * Expand EPUB chapters by loading mappings from database.
     * This is a hook that can be overridden by subclasses to provide EPUB expansion.
     * Default implementation returns chapters as-is.
     */
    protected open suspend fun expandEpubChaptersIfNeeded(chapters: List<ChapterListItem>): List<ChapterListItem> {
        return chapters
    }

    val quickFilter = combine(
        mangaDetails,
        selectedBranch,
    ) { details, branch ->
        chapterBranchOptions(
            chapters = details?.allChapters.orEmpty(),
            branch = ContentChapter::branch,
            comparator = LocaleStringComparator(),
        ).map {
            val option = ListFilterOption.Branch(titleText = it.name, chaptersCount = it.chaptersCount)
            option.toChipModel(isChecked = it.name == branch)
        }
    }

    init {
        // Posted, so it comes after the frame that is creating this model. Runs as well when the model is cleared first.
        pageStart?.let { start -> viewModelScope.launch(Dispatchers.Main) { }.invokeOnCompletion { start.open() } }
        launchJob(startDispatcher) {
            localStorageChanges
                .collect { onDownloadComplete(it) }
        }
        launchJob(startDispatcher) {
            chapterTranslationStore.changes
                .collect { translationRefresh.update { it + 1 } }
        }
        launchJob(startDispatcher) {
            mangaDetails.collect { details ->
                val content = details?.toContent() ?: return@collect
                android.util.Log.d(
                    "ChaptersPagesViewModel",
                    "mangaDetails.collect: mangaId=${content.id}, chapterCount=${content.chapters?.size ?: 0}, selectedBranch=${selectedBranch.value}, branches=${details.chapters.mapValues { it.value.size }}",
                )
                if (content.chapters.isNullOrEmpty()) {
                    return@collect
                }
                val currentBranch = selectedBranch.value
                android.util.Log.d(
                    "ChaptersPagesViewModel",
                    "mangaDetails.collect: currentBranch=$currentBranch, currentBranchCount=${details.chapters[currentBranch].orEmpty().size}",
                )
                if (currentBranch == null || details.chapters[currentBranch].isNullOrEmpty()) {
                    val preferredBranch = content.getPreferredBranch(null)
                    android.util.Log.d(
                        "ChaptersPagesViewModel",
                        "mangaDetails.collect: switching selectedBranch from $currentBranch to $preferredBranch",
                    )
                    selectedBranch.value = preferredBranch
                }
            }
        }
    }

    fun setChaptersReversed(newValue: Boolean) {
        settings.isChaptersReverse = newValue
    }

    fun setChaptersInGridView(newValue: Boolean) {
        settings.isChaptersGridView = newValue
    }

    fun setHideReadChapters(newValue: Boolean) {
        settings.isHideReadChapters = newValue
    }

    fun setKeepReadChaptersDimmed(newValue: Boolean) {
        settings.keepReadChaptersDimmed = newValue
    }

    fun setMergeRepeatedChapters(newValue: Boolean) {
        settings.isMergeRepeatedChapters = newValue
    }

    fun setSelectedBranch(branch: String?) {
        selectedBranch.value = branch
    }

    fun performChapterSearch(query: String?) {
        chaptersQuery.value = query?.trim().orEmpty()
    }

    fun getContentOrNull(): Content? = mangaDetails.value?.toContent()

    fun requireContent() = mangaDetails.requireValue().toContent()

    fun markChapterAsCurrent(chapterId: Long) {
        launchJob(Dispatchers.Default) {
            val manga = mangaDetails.requireValue()
            val progress = calculateGroupedChapterProgress(
                chapters = manga.allChapters,
                chapterId = chapterId,
                chapterPercent = 0f,
            ) ?: error("Chapter not found")
            historyRepository.addOrUpdate(
                manga = manga.toContent(),
                chapterId = chapterId,
                page = 0,
                scroll = 0,
                percent = progress.percent,
                force = true,
                resetFurthest = true,
            )
        }
    }

    fun download(chapterId: Long, isMeteredNetworkAllowed: Boolean, preferredQuality: String? = null) {
        download(setOf(chapterId), isMeteredNetworkAllowed, preferredQuality)
    }

    fun setBookmarksForChapters(chapterIds: Set<Long>, removeExisting: Boolean) {
        launchJob(Dispatchers.Default) {
            val manga = mangaDetails.value?.toContent() ?: return@launchJob
            // Every branch counts: the video player's episode panel lists them all, not only the selected one.
            val bookmarkableIds = chapterIds.filter { manga.findChapterById(it) != null }
            val bookmarksByChapter = bookmarks.value
                .filter { it.chapterId in chapterIds }
                .groupBy { it.chapterId }
            if (removeExisting) {
                val bookmarkIdsToRemove = bookmarksByChapter.values
                    .flatten()
                    .mapTo(LinkedHashSet()) { it.pageId }
                if (bookmarkIdsToRemove.isNotEmpty()) {
                    bookmarksRepository.removeBookmarks(bookmarkIdsToRemove)
                }
                return@launchJob
            }
            for (chapterId in bookmarkableIds) {
                if (chapterId in bookmarksByChapter) {
                    continue
                }
                val bookmark = Bookmark(
                    manga = manga,
                    pageId = chapterId,
                    chapterId = chapterId,
                    page = 0,
                    scroll = 0,
                    imageUrl = manga.coverUrl.orEmpty(),
                    createdAt = Instant.now(),
                    percent = 0f,
                )
                bookmarksRepository.addBookmark(bookmark)
            }
        }
    }

    fun probeAndDownload(snapshot: Set<Long>) {
        launchJob(Dispatchers.Default) {
            val manga = mangaDetails.value?.toContent() ?: return@launchJob
            val type = manga.source.getContentType()
            if (type != ContentType.VIDEO && type != ContentType.HENTAI_VIDEO) return@launchJob

            val selected = chapters.value.map { it.chapter }.filter { it.id in snapshot }
            val byId = selected.associateBy(ContentChapter::id)
            val chapter = snapshot.firstNotNullOfOrNull(byId::get) ?: return@launchJob
            val resolvedSnapshot = byId.keys.toSet()
            val repo = mangaRepositoryFactory.create(manga.source)

            videoQualitySizeJob?.cancel()
            videoQualitySizes.value = emptyMap()
            // A failure reaches the error snackbar (which can offer to solve a challenge) and an empty result
            // gets its own message: offering a lone "Default" here would only queue a download that fails (#920).
            val candidates = withUserProbeOrigin(
                SourceProbeGate.canMarkUserRequest(settings, manga.isNsfw()),
            ) { repo.resolveVideoCandidates(chapter) }
            if (candidates.isEmpty()) {
                onShowMessage.call(R.string.video_download_no_streams)
                return@launchJob
            }
            val preview = videoDownloadPreview(
                resolvedSnapshot, chapter.title, candidates, settings.preferredDownloadVideoQuality,
                selectedEpisodes = selected,
                contentTitle = manga.title,
            ) { candidate ->
                if (candidate.title.trim() !in videoQualitySizes.value) {
                    withContext(Dispatchers.IO) {
                        videoQualitySizeProber.measureEach(listOf(candidate), manga.source) { title, size ->
                            videoQualitySizes.update { it + (title to size) }
                        }
                    }
                }
            }
            onShowVideoQualityDialog.call(preview)
            if (resolvedSnapshot.size > 1) return@launchJob
            val measuredCandidates = candidates
                .filter { it.title.isNotBlank() || preview.defaultQuality == "" }
                .distinctBy { it.title.trim() }
            if (measuredCandidates.isNotEmpty()) {
                videoQualitySizeJob = viewModelScope.launch(Dispatchers.IO) {
                    videoQualitySizeProber.measureEach(measuredCandidates, manga.source) { title, size ->
                        videoQualitySizes.update { it + (title to size) }
                    }
                }
            }
        }
    }

    /** The quality dialog has closed, so sizes still being measured are no longer needed. */
    fun cancelVideoQualityMeasurement() {
        videoQualitySizeJob?.cancel()
        videoQualitySizeJob = null
    }

    fun download(
        snapshot: Set<Long>,
        isMeteredNetworkAllowed: Boolean,
        preferredQuality: String? = null,
        videoSubtitleSelection: String? = null,
    ) {
        val manga = mangaDetails.value?.toContent() ?: return
        val items = chapters.value.filter { it.chapter.id in snapshot }

            val task = DownloadTask.createExecutionTask(
                executionMangaId = manga.id,
                displayMangaId = manga.id,
                isPaused = false,
                isSilent = false,
                executionChapterIds = items.map { it.chapter.id }.toLongArray(),
                executionChapterRefs = items.map { ExecutionChapterRef.fromChapter(it.chapter) },
                destination = null,
                format = null,
                allowMeteredNetwork = isMeteredNetworkAllowed,
                preferredQuality = preferredQuality,
                videoSubtitleSelection = videoSubtitleSelection,
        )
        launchJob(Dispatchers.Default) {
            downloadScheduler.schedule(setOf(manga to task))
            onDownloadStarted.call(Unit)
        }
    }

    /**
     * Background "translate" action of a chapter row: downloads the chapter first when it is still
     * remote, then translates it as a whole chapter.
     */
    fun translate(
        snapshot: Set<Long>,
        isMeteredNetworkAllowed: Boolean,
        isRetranslation: Boolean = false,
    ) {
        if (org.skepsun.kototoro.core.edition.EditionProfile.isPure || snapshot.isEmpty()) {
            return
        }
        if (settings.readerTranslationApiEndpoint.isBlank() && settings.readerTranslationOnnxModelId.isBlank()) {
            // Without an engine the job would finish without translating anything and still look successful.
            onShowMessage.call(R.string.novel_reader_translation_not_configured)
            return
        }
        val manga = mangaDetails.value?.toContent() ?: return
        val items = chapters.value.filter { it.chapter.id in snapshot }
        if (items.isEmpty()) {
            return
        }
        val task = DownloadTask.createExecutionTask(
            executionMangaId = manga.id,
            displayMangaId = manga.id,
            isPaused = false,
            isSilent = snapshot.size == 1,
            executionChapterIds = items.map { it.chapter.id }.toLongArray(),
            executionChapterRefs = items.map { ExecutionChapterRef.fromChapter(it.chapter) },
            destination = null,
            format = null,
            allowMeteredNetwork = isMeteredNetworkAllowed,
            kind = DownloadTaskKind.TRANSLATE,
            isRetranslation = isRetranslation,
        )
        launchJob(Dispatchers.Default) {
            downloadScheduler.schedule(setOf(manga to task))
            onDownloadStarted.call(Unit)
        }
    }

    /** Chapters of this content whose translation job is running right now. */
    val activeTranslationChapterIds: StateFlow<Set<Long>> = downloadScheduler.observeWorks()
        .map { works ->
            val mangaId = mangaDetails.value?.toContent()?.id ?: return@map emptySet<Long>()
            val running = works.filter { !it.state.isFinished }
            if (running.isEmpty()) return@map emptySet<Long>()
            withContext(Dispatchers.IO) {
                val chapters = mutableSetOf<Long>()
                for (work in running) {
                    val task = downloadScheduler.getTask(work.id) ?: continue
                    if (task.kind != DownloadTaskKind.TRANSLATE) continue
                    if (task.executionMangaId != mangaId && task.displayMangaId != mangaId) continue
                    chapters += task.executionChapterIds?.toList().orEmpty()
                }
                chapters
            }
        }
        .stateIn(stateScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    /** Stops translation jobs for this content without touching downloads. */
    fun cancelTranslation() {
        val manga = mangaDetails.value?.toContent() ?: return
        launchJob(Dispatchers.Default) {
            downloadScheduler.cancelTranslation(manga.id)
            onActionDone.call(ReversibleAction(R.string.translation_cancelled, null))
        }
    }

    fun prepareTranslation(snapshot: Set<Long>, isMeteredNetworkAllowed: Boolean) {
        schedulePreparation(snapshot, DownloadTaskKind.PREPARE_TRANSLATION, isMeteredNetworkAllowed)
    }

    /**
     * Upscales the selected chapters in the background. Chapters that are not downloaded are downloaded first,
     * and pages already upscaled with the current model are found in the cache and skipped.
     */
    fun prepareSuperResolution(snapshot: Set<Long>, isMeteredNetworkAllowed: Boolean) {
        schedulePreparation(snapshot, DownloadTaskKind.PREPARE_SUPER_RESOLUTION, isMeteredNetworkAllowed)
    }

    fun prepareOfflineSuperResolution(snapshot: Set<Long>) {
        if (!org.skepsun.kototoro.core.edition.EditionProfile.isPure) {
            schedulePreparation(snapshot, DownloadTaskKind.PREPARE_PERSISTENT_SUPER_RESOLUTION, isMeteredNetworkAllowed = false)
        }
    }

    private fun schedulePreparation(
        snapshot: Set<Long>,
        kind: DownloadTaskKind,
        isMeteredNetworkAllowed: Boolean,
    ) {
        val manga = mangaDetails.value?.toContent() ?: return
        val items = chapters.value.filter { it.chapter.id in snapshot }
            .filter { kind == DownloadTaskKind.PREPARE_SUPER_RESOLUTION || it.isDownloaded || it.chapter.source.isLocal }
        if (items.isEmpty()) {
            return
        }
            val task = DownloadTask.createExecutionTask(
                executionMangaId = manga.id,
                displayMangaId = manga.id,
                isPaused = false,
                isSilent = snapshot.size == 1,
                executionChapterIds = items.map { it.chapter.id }.toLongArray(),
                executionChapterRefs = items.map { ExecutionChapterRef.fromChapter(it.chapter) },
                destination = null,
                format = null,
                allowMeteredNetwork = isMeteredNetworkAllowed,
                kind = kind,
        )
        launchJob(Dispatchers.Default) {
            downloadScheduler.schedule(setOf(manga to task))
            onDownloadStarted.call(Unit)
        }
    }

    fun deleteLocal() {
        val m = mangaDetails.value?.local?.manga
        if (m == null) {
            errorEvent.call(FileNotFoundException())
            return
        }
        launchLoadingJob(Dispatchers.Default) {
            deleteLocalContentUseCase(m)
            onContentRemoved.call(m)
        }
    }

    private fun List<ChapterListItem>.filterSearch(query: String): List<ChapterListItem> {
        if (query.isEmpty() || this.isEmpty()) {
            return this
        }
        return filter { it.contains(query) }
    }

    protected open suspend fun onDownloadComplete(downloadedContent: LocalContent?) {
        mangaDetails.update { interactor.updateLocal(it, downloadedContent) }
    }

    private companion object {
        /** How many states of a page with a [PageStart] are worked out at the same time. */
        const val STATE_PARALLELISM = 3


        /** Every preference that can change a translation recipe starts with this prefix. */
        const val TRANSLATION_PREF_PREFIX = "reader_translation"

    }

}

/**
 * Applies "hide read chapters" and then the list direction. The receiver must be in reading order:
 * "read before the current chapter" is judged by position, so filtering an already reversed list
 * would keep every earlier chapter.
 */
internal fun List<ChapterListItem>.hideReadAndOrder(
    hideRead: Boolean,
    reversed: Boolean,
): List<ChapterListItem> {
    val currentIndex = if (hideRead) indexOfFirst { it.isCurrent } else -1
    val visible = if (currentIndex <= 0) {
        this
    } else {
        filterIndexed { index, item -> index >= currentIndex || item.isUnread || item.isCurrent }
    }
    return if (reversed) visible.asReversed() else visible
}

internal fun List<ChapterListItem>.mergeRepeated(): List<ChapterListItem> {
    if (this.isEmpty()) return this
    val groups = this.groupBy { item ->
        val ch = item.chapter
        if (ch.number > 0f) {
            val volKey = if (ch.volume > 0) ch.volume else null
            "num_${volKey}_${ch.number}"
        } else {
            val titleKey = ch.title?.lowercase()?.trim()
            if (!titleKey.isNullOrBlank()) {
                "title_$titleKey"
            } else {
                "unique_${ch.id}_${ch.url}"
            }
        }
    }
    return groups.map { (_, groupList) ->
        if (groupList.size == 1) {
            groupList.first()
        } else {
            groupList.firstOrNull { it.isCurrent } ?: groupList.maxWithOrNull(
                compareBy<ChapterListItem> { it.chapter.uploadDate }
                    .thenBy { it.isDownloaded }
                    .thenBy { it.chapter.scanlator?.isNotBlank() == true }
                    .thenBy { it.chapter.title?.length ?: 0 }
            ) ?: groupList.first()
        }
    }
}

private data class ReadMarks(val current: Long, val furthest: Long, val keepDimmed: Boolean)

/** Only the selected sample is resolved here. The worker re-applies these preferences to each episode. */
internal fun videoDownloadPreview(
    snapshot: Set<Long>,
    episodeTitle: String?,
    candidates: List<VideoCandidate>,
    globalPreferences: String,
    selectedEpisodes: List<ContentChapter> = emptyList(),
    contentTitle: String? = null,
    measureSample: suspend (VideoCandidate) -> Unit,
): ChaptersPagesViewModel.QualityProbeResult {
    val qualities = candidates.map { it.title.trim() }.filter(String::isNotBlank).distinct()
    val streams = (listOf<String?>(null) + qualities).associateWith { quality ->
        resolveDownloadVideoCandidate(candidates, quality, globalPreferences)
    }
    return ChaptersPagesViewModel.QualityProbeResult(
        snapshot = snapshot,
        qualities = qualities,
        defaultQuality = streams[null]?.title?.trim(),
        episodeTitle = episodeTitle,
        selectedEpisodes = selectedEpisodes.filter { it.id in snapshot }.distinctBy(ContentChapter::id),
        measureBatchSample = if (snapshot.size > 1) {
            { quality -> streams[quality]?.let { measureSample(it) } }
        } else {
            null
        },
        externalByQuality = if (snapshot.size == 1) {
            val title = listOfNotNull(contentTitle, episodeTitle).filter(String::isNotBlank).joinToString(" - ")
            streams.mapValues { (_, stream) -> stream?.toExternalDownload(title) }
        } else {
            null
        },
        subtitlesByQuality = streams.mapValues { (_, stream) ->
            stream?.subtitleTracks.orEmpty().mapNotNull { track ->
                if (track.uri == null) return@mapNotNull null
                val key = VideoDownloadSubtitleSelection.key(track.languageTag, track.label) ?: return@mapNotNull null
                ChaptersPagesViewModel.VideoSubtitleOption(key, track.label.ifBlank { track.languageTag.orEmpty() })
            }.distinctBy { it.key }
        },
    )
}
