package org.skepsun.kototoro.reader.ui

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.annotation.AnyThread
import androidx.annotation.MainThread
import androidx.annotation.WorkerThread
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.plus
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.skepsun.kototoro.R
import org.skepsun.kototoro.bookmarks.domain.Bookmark
import org.skepsun.kototoro.bookmarks.domain.BookmarksRepository
import org.skepsun.kototoro.core.exceptions.EmptyContentException
import org.skepsun.kototoro.core.model.getLocalizedTitle
import org.skepsun.kototoro.core.model.getPreferredBranch
import org.skepsun.kototoro.core.model.getLocale
import org.skepsun.kototoro.core.nav.ContentIntent
import org.skepsun.kototoro.core.nav.ReaderIntent
import org.skepsun.kototoro.core.os.AppShortcutManager
import org.skepsun.kototoro.core.parser.ContentDataRepository
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.ReaderControl
import org.skepsun.kototoro.core.prefs.ReaderInfoBarLayout
import org.skepsun.kototoro.core.prefs.ReaderMode
import org.skepsun.kototoro.core.prefs.ReaderTranslationMode
import org.skepsun.kototoro.core.prefs.TriStateOption
import org.skepsun.kototoro.core.prefs.observeAsFlow
import org.skepsun.kototoro.core.prefs.observeAsStateFlow
import org.skepsun.kototoro.core.source.MihonModelRules
import org.skepsun.kototoro.core.util.ext.MutableEventFlow
import org.skepsun.kototoro.core.util.ext.printStackTraceDebug
import org.skepsun.kototoro.core.util.ext.call
import org.skepsun.kototoro.core.util.ext.firstNotNull
import org.skepsun.kototoro.core.util.ext.requireValue
import org.skepsun.kototoro.details.data.ContentDetails
import org.skepsun.kototoro.details.domain.DetailsInteractor
import org.skepsun.kototoro.details.domain.DetailsLoadUseCase
import org.skepsun.kototoro.details.domain.DetailsRequest
import org.skepsun.kototoro.details.ui.pager.ChaptersPagesViewModel
import org.skepsun.kototoro.space.domain.awaitCompletion
import org.skepsun.kototoro.details.ui.pager.EmptyContentReason
import org.skepsun.kototoro.download.ui.worker.DownloadWorker
import org.skepsun.kototoro.history.data.HistoryRepository
import org.skepsun.kototoro.history.domain.HistoryUpdateUseCase
import org.skepsun.kototoro.list.domain.ReadingProgress.Companion.PROGRESS_NONE
import org.skepsun.kototoro.list.domain.readingProgressOf
import org.skepsun.kototoro.local.data.LocalStorageChanges
import org.skepsun.kototoro.local.domain.DeleteLocalContentUseCase
import org.skepsun.kototoro.local.domain.model.LocalContent
import org.skepsun.kototoro.parsers.model.ContentRating
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentPage
import org.skepsun.kototoro.parsers.util.ifNullOrEmpty
import org.skepsun.kototoro.parsers.util.runCatchingCancellable
import org.skepsun.kototoro.parsers.util.sizeOrZero
import org.skepsun.kototoro.readingrecord.data.ReadingRecordRepository
import org.skepsun.kototoro.reader.domain.AdjacentChapterLoad
import org.skepsun.kototoro.reader.translate.data.BookGlossaryAutoFill
import org.skepsun.kototoro.reader.translate.data.BookNameFinder
import org.skepsun.kototoro.reader.translate.domain.PageTextHistory
import org.skepsun.kototoro.reader.translate.domain.ReaderNameReview
import org.skepsun.kototoro.reader.translate.domain.ReviewFrame
import org.skepsun.kototoro.reader.translate.domain.nameReviewAllowed
import org.skepsun.kototoro.reader.translate.ui.GlossaryBook
import org.skepsun.kototoro.reader.domain.ChaptersLoader
import org.skepsun.kototoro.reader.domain.ReaderModeSession
import org.skepsun.kototoro.parsers.model.ContentChapter
import org.skepsun.kototoro.core.model.getMergeKey
import org.skepsun.kototoro.core.model.mergeRepeated
import org.skepsun.kototoro.core.model.isManga
import org.skepsun.kototoro.core.model.getContentType
import org.skepsun.kototoro.core.model.LocalNovelSource
import org.skepsun.kototoro.core.model.looksLikeLocalNovelContent
import org.skepsun.kototoro.core.model.looksLikeLocalVideoContent
import org.skepsun.kototoro.core.model.looksLikeNovelUrl
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.reader.domain.PageLoader
import org.skepsun.kototoro.reader.domain.ReaderPageEnhancementController
import org.skepsun.kototoro.reader.domain.needsPageReload
import org.skepsun.kototoro.reader.domain.ReaderTranslationDerivedState
import org.skepsun.kototoro.reader.domain.ReaderTranslationStateStore
import org.skepsun.kototoro.reader.domain.TranslationLayerState
import org.skepsun.kototoro.reader.translate.domain.RemoteTranslationConsentRequest
import org.skepsun.kototoro.reader.translate.domain.isRemoteTranslationAllowed
import org.skepsun.kototoro.reader.translate.domain.normalizeReaderTranslationLanguageTag
import org.skepsun.kototoro.reader.translate.domain.resolveReaderTranslationSourceLanguage
import org.skepsun.kototoro.reader.ui.compose.insertChapterBreaks
import org.skepsun.kototoro.reader.ui.config.ReaderSettings
import org.skepsun.kototoro.reader.ui.pager.ReaderPage
import org.skepsun.kototoro.reader.ui.pager.ReaderUiState
import org.skepsun.kototoro.scrobbling.discord.ui.DiscordRpc
import org.skepsun.kototoro.stats.domain.StatsCollector
import java.util.concurrent.atomic.AtomicBoolean
import java.time.Instant
import javax.inject.Inject

private const val BOUNDS_PAGE_OFFSET = 2
private const val WEBTOON_CHAPTER_PRELOAD_OFFSET = 10
private const val PREFETCH_LIMIT = 10
private const val NAME_SEARCH_DELAY_MS = 4000L
private const val LOG_TAG = "ReaderViewModel"
private const val READER_WINDOW_LOG_TAG = "ReaderWindow"

@HiltViewModel
class ReaderViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val savedStateHandle: SavedStateHandle,
    private val dataRepository: ContentDataRepository,
    private val historyRepository: HistoryRepository,
    private val bookmarksRepository: BookmarksRepository,
    settings: AppSettings,
    private val pageLoader: PageLoader,
    private val enhancementController: ReaderPageEnhancementController,
    private val chaptersLoader: ChaptersLoader,
    private val appShortcutManager: AppShortcutManager,
    private val detailsLoadUseCase: DetailsLoadUseCase,
    private val historyUpdateUseCase: HistoryUpdateUseCase,
    private val readingRecordRepository: ReadingRecordRepository,
    private val readerModeSession: ReaderModeSession,
    private val statsCollector: StatsCollector,
    private val discordRpc: DiscordRpc,
    @LocalStorageChanges localStorageChanges: SharedFlow<LocalContent?>,
    interactor: DetailsInteractor,
    deleteLocalContentUseCase: DeleteLocalContentUseCase,
    downloadScheduler: DownloadWorker.Scheduler,
    mangaRepositoryFactory: org.skepsun.kototoro.core.parser.ContentRepository.Factory,
    readerSettingsProducerFactory: ReaderSettings.Producer.Factory,
    chapterTranslationStore: org.skepsun.kototoro.reader.translate.data.ChapterTranslationStore,
    videoQualitySizeProber: org.skepsun.kototoro.video.player.VideoQualitySizeProber,
    private val glossaryAutoFill: BookGlossaryAutoFill,
    private val nameFinder: BookNameFinder,
    private val pageTextHistory: PageTextHistory,
) : ChaptersPagesViewModel(
    settings = settings,
    interactor = interactor,
    bookmarksRepository = bookmarksRepository,
    historyRepository = historyRepository,
    downloadScheduler = downloadScheduler,
    deleteLocalContentUseCase = deleteLocalContentUseCase,
    mangaRepositoryFactory = mangaRepositoryFactory,
    localStorageChanges = localStorageChanges,
    chapterTranslationStore = chapterTranslationStore,
    videoQualitySizeProber = videoQualitySizeProber,
) {
    data class TranslationPageTaskSnapshot(
        val pageId: Long,
        val pageIndex: Int,
        val state: TranslationLayerState,
        val updatedAtMs: Long?,
        val log: String,
        val failCode: String?,
    )

    data class ChapterTranslationProgress(
        val chapterId: Long,
        val readyCount: Int,
        val runningCount: Int,
        val failedCount: Int,
        val totalCount: Int,
    ) {
        val processedCount: Int
            get() = readyCount + failedCount

        val hasStarted: Boolean
            get() = readyCount > 0 || runningCount > 0 || failedCount > 0

        val isFinished: Boolean
            get() = hasStarted && runningCount == 0 && processedCount >= totalCount
    }

    private val intent = ContentIntent(savedStateHandle)

    private var loadingJob: Job? = null

    /** Opens the title. Stays active while the pages are shown already and the source has not sent its details. */
    @Volatile
    private var openingJob: Job? = null

    /** Held while the loaded chapters and the pages made of them change together. */
    private val windowMutex = Mutex()
    private var pageSaveJob: Job? = null
    private var bookmarkJob: Job? = null
    internal var stateChangeJob: Job? = null
        private set
    private var readerModeDetectionJob: Job? = null
    @Volatile
    private var readerWindowGeneration = 0L
    private data class ReaderAdjacentLoadRequest(
        val chapterId: Long,
        val isNext: Boolean,
        val generation: Long,
    )

    private val readerAdjacentLoadLock = Any()
    private val pendingReaderAdjacentLoads = mutableSetOf<ReaderAdjacentLoadRequest>()
    private val completedReaderAdjacentLoads = mutableSetOf<ReaderAdjacentLoadRequest>()

    val readerMode: StateFlow<ReaderMode?> = readerModeSession.mode

    /** Whether [readerMode] follows automatic detection rather than a choice made for this title. */
    val isReaderModeAutomatic: StateFlow<Boolean> = readerModeSession.isAutomatic
    val isChapterOrderReversed = MutableStateFlow(false)

    @Volatile
    private var visibleSpreadPages: List<ReaderPage> = emptyList()
    val onPageSaved = MutableEventFlow<Collection<Uri>>()
    val onLoadingError = MutableEventFlow<Throwable>()
    val onShowToast = MutableEventFlow<Int>()

    /** How many character names were added to the glossary. */
    val onGlossaryFilled = MutableEventFlow<Int>()
    val onNamesFound = MutableEventFlow<Int>()
    val onAskNsfwIncognito = MutableEventFlow<Unit>()
    val onRedirectToReader = MutableEventFlow<Content>()
    val uiState = MutableStateFlow<ReaderUiState?>(null)
    val targetPagePosition = MutableStateFlow<Int?>(null)
    val translationLayerState = MutableStateFlow(TranslationLayerState.IDLE)
    val chapterTranslationProgress = MutableStateFlow<ChapterTranslationProgress?>(null)
    val translationTaskPanelVersion = MutableStateFlow(0L)
    val onRemoteTranslationConsentRequired: Flow<RemoteTranslationConsentRequest> =
        enhancementController.observeRemoteTranslationConsentRequired()
    private val translationStateStore = ReaderTranslationStateStore(
        chapterPages = { chapterId -> chaptersLoader.getPages(chapterId).orEmpty().map { it.id } },
    )
    private val translationPublishLock = Any()
    private var sessionStartAt: Long = 0L
    private var sessionStartState: ReaderState? = null
    private var sessionStartPercent: Float = PROGRESS_NONE

    val isIncognitoMode = MutableStateFlow(savedStateHandle.get<Boolean>(ReaderIntent.EXTRA_INCOGNITO))

    val isMenuVisible = MutableStateFlow(false)

    val content = MutableStateFlow(ReaderContent(emptyList(), null))

    // 避免切换章节/模式后首次 onCurrentPageChanged 触发边界加载，将其忽略一次
    private val skipBoundaryLoadOnce = AtomicBoolean(false)
    private val suppressTransientCrossChapterUpdates = AtomicBoolean(false)
    @Volatile
    private var transientRestoreAnchorState: ReaderState? = null

    val pageAnimation = settings.observeAsStateFlow(
        scope = viewModelScope + Dispatchers.Default,
        key = AppSettings.KEY_READER_ANIMATION,
        valueProducer = { readerAnimation },
    )

    val readerControls = settings.observeAsStateFlow(
        scope = viewModelScope + Dispatchers.Default,
        key = AppSettings.KEY_READER_CONTROLS,
        valueProducer = { readerControls },
    )

    val isInfoBarEnabled = settings.observeAsStateFlow(
        scope = viewModelScope + Dispatchers.Default,
        key = AppSettings.KEY_READER_BAR,
        valueProducer = { isReaderBarEnabled },
    )

    val isInfoBarTransparent = settings.observeAsStateFlow(
        scope = viewModelScope + Dispatchers.Default,
        key = AppSettings.KEY_READER_BAR_TRANSPARENT,
        valueProducer = { isReaderBarTransparent },
    )

    val infoBarLayout = settings.observeAsStateFlow(
        scope = viewModelScope + Dispatchers.Default,
        key = AppSettings.KEY_READER_BAR_LAYOUT,
        valueProducer = { readerInfoBarLayout },
    )

    val isInfoBarCutoutAvoidanceEnabled = settings.observeAsStateFlow(
        scope = viewModelScope + Dispatchers.Default,
        key = AppSettings.KEY_READER_BAR_CUTOUT_AVOIDANCE,
        valueProducer = { isReaderInfoBarCutoutAvoidanceEnabled },
    )

    val isKeepScreenOnEnabled = settings.observeAsStateFlow(
        scope = viewModelScope + Dispatchers.Default,
        key = AppSettings.KEY_READER_SCREEN_ON,
        valueProducer = { isReaderKeepScreenOn },
    )

    val isWebtoonZooEnabled = settings.observeAsStateFlow(
        scope = viewModelScope + Dispatchers.Default,
        key = AppSettings.KEY_WEBTOON_ZOOM,
        valueProducer = { isWebtoonZoomEnabled },
    )

    val isWebtoonGapsEnabled = settings.observeAsStateFlow(
        scope = viewModelScope + Dispatchers.Default,
        key = AppSettings.KEY_WEBTOON_GAPS,
        valueProducer = { isWebtoonGapsEnabled },
    )

    val isChapterBreakEnabled = settings.observeAsStateFlow(
        scope = viewModelScope + Dispatchers.Default,
        key = AppSettings.KEY_READER_CHAPTER_BREAK,
        valueProducer = { isReaderChapterBreakEnabled },
    )

    val isWebtoonPullGestureEnabled = settings.observeAsStateFlow(
        scope = viewModelScope + Dispatchers.Default,
        key = AppSettings.KEY_WEBTOON_PULL_GESTURE,
        valueProducer = { isWebtoonPullGestureEnabled },
    )

    val webtoonVolumeKeyScrollDistanceFraction = settings.observeAsStateFlow(
        scope = viewModelScope + Dispatchers.Default,
        key = AppSettings.KEY_WEBTOON_VOLUME_KEY_SCROLL_DISTANCE,
        valueProducer = { webtoonVolumeKeyScrollDistancePercent / 100f },
    )

    val isWebtoonMinZoomLocked = settings.observeAsStateFlow(
        scope = viewModelScope + Dispatchers.Default,
        key = AppSettings.KEY_WEBTOON_LOCK_MIN_ZOOM,
        valueProducer = { isWebtoonMinZoomLocked },
    )

    val defaultWebtoonZoomOut = isWebtoonZooEnabled.flatMapLatest {
        if (it) {
            observeWebtoonZoomOut()
        } else {
            flowOf(0f)
        }
    }.flowOn(Dispatchers.Default)

    val isZoomControlsEnabled = getObserveIsZoomControlEnabled().flatMapLatest { zoom ->
        if (zoom) {
            combine(readerMode, isWebtoonZooEnabled) { mode, ze -> ze || mode?.isPaged == true }
        } else {
            flowOf(false)
        }
    }.stateIn(viewModelScope + Dispatchers.Default, SharingStarted.Lazily, false)

    val readerSettingsProducer = readerSettingsProducerFactory.create(
        manga.mapNotNull { it?.id },
    )

    val isContentNsfw = manga.map { it?.contentRating == ContentRating.ADULT }

    val isBookmarkAdded = readingState.flatMapLatest { state ->
        val manga = mangaDetails.value?.toContent()
        if (state == null || manga == null) {
            flowOf(false)
        } else {
            bookmarksRepository.observeBookmark(manga, state.chapterId, state.page)
                .map {
                    it != null && it.chapterId == state.chapterId && it.page == state.page
                }
        }
    }.stateIn(viewModelScope + Dispatchers.Default, SharingStarted.Eagerly, false)

    init {
        chaptersLoader.setReaderSession { isIncognitoMode.value }
        initIncognitoMode()
        observeTranslationLayerState()
        observeTranslationDebugLogs()
        listenToDoublePageEvents()
        observeMergeRepeatedChapters()
        observeWebtoonBoundaryMode()
        loadImpl()
        fillGlossary()
        launchJob(Dispatchers.Default) {
            val mangaId = manga.filterNotNull().first().id
            if (!isIncognitoMode.firstNotNull()) {
                appShortcutManager.notifyContentOpened(mangaId)
            }
        }
    }


    private val widePageIds = mutableSetOf<Long>()

    /** Ids of pages detected as wide, whether or not "split wide pages" is enabled. */
    val widePageIdsFlow = MutableStateFlow<Set<Long>>(emptySet())

    private fun listenToDoublePageEvents() {
        launchJob(Dispatchers.Default) {
            pageLoader.widePageDetectedEvent.collect { pageId ->
                if (widePageIds.add(pageId)) {
                    widePageIdsFlow.value = widePageIds.toSet()
                    if (settings.isReaderSplitPagesEnabled) {
                        rebuildPages()
                    }
                }
            }
        }
    }

    private fun rebuildPages() {
        val currentContent = content.value
        val newPages = getSplitPagesSnapshot()
        if (newPages != currentContent.pages) {
            content.value = currentContent.copy(pages = newPages)
        }
    }

    private fun getSplitPagesSnapshot(
        currentChapterId: Long? = readingState.value?.chapterId,
    ): List<org.skepsun.kototoro.reader.ui.pager.ReaderPage> =
        withChapterBreaks(buildSplitPages(currentChapterId))

    /**
     * With chapter break cards on, paged readers get an extra page wherever a chapter edge falls in the window:
     * between two chapters, before the first page of a chapter that has a predecessor, and after the last page of a
     * chapter, loaded neighbour or not. Chapters still flow into each other; the page only makes the edge visible.
     */
    private fun withChapterBreaks(
        pages: List<org.skepsun.kototoro.reader.ui.pager.ReaderPage>,
    ): List<org.skepsun.kototoro.reader.ui.pager.ReaderPage> {
        if (
            pages.isEmpty() ||
            readerMode.value?.isPaged != true ||
            !isChapterBreakEnabled.value
        ) {
            return pages
        }
        val readingChapters = getReadingChapters()
        return insertChapterBreaks(
            pages = pages,
            previousChapterIdOf = { chapterId ->
                val index = readingChapters.indexOfFirst { it.id == chapterId }
                if (index > 0) readingChapters[index - 1].id else null
            },
            pageCountOf = { chapterId -> chaptersLoader.getPagesCount(chapterId) },
        )
    }

    private fun buildSplitPages(
        currentChapterId: Long?,
    ): List<org.skepsun.kototoro.reader.ui.pager.ReaderPage> {
        val originalPages = if (readerMode.value?.isPaged == true && currentChapterId != null) {
            chaptersLoader.snapshotReaderWindow(currentChapterId, BOUNDS_PAGE_OFFSET)
        } else {
            chaptersLoader.snapshot()
        }
        if (!settings.isReaderSplitPagesEnabled) return originalPages.map { it.withReloadNonce() }
        val newPages = mutableListOf<org.skepsun.kototoro.reader.ui.pager.ReaderPage>()
        val mode = readerMode.value
        val isRtl = mode == org.skepsun.kototoro.core.prefs.ReaderMode.REVERSED

        for (page in originalPages) {
            if (widePageIds.contains(page.id)) {
                if (isRtl) {
                    newPages.add(page.copy(split = org.skepsun.kototoro.reader.ui.pager.ReaderPageSplit.RIGHT).withReloadNonce())
                    newPages.add(page.copy(split = org.skepsun.kototoro.reader.ui.pager.ReaderPageSplit.LEFT).withReloadNonce())
                } else {
                    newPages.add(page.copy(split = org.skepsun.kototoro.reader.ui.pager.ReaderPageSplit.LEFT).withReloadNonce())
                    newPages.add(page.copy(split = org.skepsun.kototoro.reader.ui.pager.ReaderPageSplit.RIGHT).withReloadNonce())
                }
            } else {
                newPages.add(page.withReloadNonce())
            }
        }
        return newPages
    }

    private fun org.skepsun.kototoro.reader.ui.pager.ReaderPage.withReloadNonce() = copy(
        reloadNonce = translationStateStore.reloadNonce(id),
    )

    private fun markPageForReload(pageId: Long) {
        translationStateStore.markPageForReload(pageId)
    }

    fun reload() {
        loadingJob?.cancel()
        openingJob?.cancel()
        loadImpl()
    }

    fun refreshTranslationDisplay() {
        launchJob(Dispatchers.Default) {
            content.value.pages
                .filterNot { it.isChapterBreak }
                .distinctBy { it.id }
                .forEach { page ->
                    pageLoader.invalidateTask(page.toContentPage())
                    markPageForReload(page.id)
                }
            rebuildPages()
        }
    }

    private val retranslationScheduler = ReaderRetranslationScheduler(
        launch = { start, block -> launchJob(Dispatchers.IO, start) { block() } },
        canContinue = { settings.isReaderTranslationEnabled && settings.isRemoteTranslationAllowed(isNovel = false) },
        retranslatePage = { page -> pageLoader.retranslate(page) },
    )

    /** The glossary of the work that is open. */
    internal fun glossaryBook(): GlossaryBook? = if (org.skepsun.kototoro.core.edition.EditionProfile.isPure) {
        null
    } else {
        getContentOrNull()?.glossaryBook()
    }

    internal suspend fun openNameReview(frame: ReviewFrame, stillVisible: () -> Boolean): ReaderNameReview? {
        if (!nameReviewAllowed(isIncognitoMode.value)) return null
        val book = glossaryBook() ?: return null
        val page = content.value.pages.firstOrNull { it.readerKey == frame.pageKey && !it.isChapterBreak }
            ?: return null
        return enhancementController.openNameReview(page.toContentPage(), book.key, frame) {
            val state = readingState.value
            nameReviewAllowed(isIncognitoMode.value) && stillVisible() && glossaryBook() == book &&
                state?.chapterId == page.chapterId && state.page == page.index && page in content.value.pages
        }
    }

    /** How many names found in the text wait to be confirmed. */
    fun waitingNamesCount(): Int = if (org.skepsun.kototoro.core.edition.EditionProfile.isPure) {
        0
    } else {
        glossaryBook()?.let { nameFinder.waitingNames(it.key).size } ?: 0
    }

    /** Reads the character names of a linked comic while it is translated, unless nothing of it is to be recorded. */
    private fun fillGlossary() {
        if (org.skepsun.kototoro.core.edition.EditionProfile.isPure) return
        launchJob(Dispatchers.Default) {
            val isWanted = settings.observeAsFlow(
                setOf(
                    AppSettings.KEY_READER_TRANSLATION_ENABLED,
                    AppSettings.KEY_BOOK_GLOSSARY_AUTO_FILL,
                    AppSettings.KEY_READER_TRANSLATION_TARGET_LANG,
                ),
            ) { readerTranslationTargetLanguage.takeIf { isReaderTranslationEnabled && isBookGlossaryAutoFillEnabled } }
            val openBook = content.map { if (it.pages.isEmpty()) null else glossaryBook() }
            combine(isWanted, openBook, isIncognitoMode) { targetLang, book, isIncognito ->
                if (targetLang == null || book == null || isIncognito != false) null else book to targetLang
            }.distinctUntilChanged().collectLatest { wanted ->
                val (book, targetLang) = wanted ?: return@collectLatest
                runCatchingCancellable { glossaryAutoFill.fill(book.key, book.mangaId, targetLang) }
                    .onFailure { it.printStackTraceDebug() }
                    .onSuccess { if (it > 0) onGlossaryFilled.call(it) }
                if (glossaryAutoFill.isWithoutNames(book.mangaId, targetLang)) findNames(book, targetLang)
            }
        }
    }

    /** Looks for names in the chapters that are translated, whenever no page is waiting for the model. */
    @OptIn(FlowPreview::class)
    private suspend fun findNames(book: GlossaryBook, targetLang: String) {
        pageTextHistory.updates.debounce(NAME_SEARCH_DELAY_MS).collect {
            val chapterId = readingState.value?.chapterId ?: return@collect
            val pageIds = getCurrentChapterPages().orEmpty().map { it.id }
            runCatchingCancellable { nameFinder.check(book.key, chapterId, pageIds, targetLang) }
                .onFailure { it.printStackTraceDebug() }
                .onSuccess { if (it > 0) onNamesFound.call(it) }
        }
    }

    private fun Content.glossaryBook() = GlossaryBook(key = "${source.name}:$id", mangaId = id)

    fun retranslateCurrent() {
        if (org.skepsun.kototoro.core.edition.EditionProfile.isPure) return
        val page = getCurrentPage() ?: return
        retranslationScheduler.schedulePage(page) {
            onShowToast.call(R.string.reader_translation_retranslate_started)
        }
    }

    fun retranslateFailedInCurrentChapter() {
        if (org.skepsun.kototoro.core.edition.EditionProfile.isPure) return
        val states = translationStateStore.state.value.statesByPageId
        val failed = getCurrentChapterPages().orEmpty().filter {
            states[it.id] == TranslationLayerState.FAILED
        }
        if (failed.isEmpty()) {
            onShowToast.call(R.string.reader_translation_retry_failed_none)
            return
        }
        retranslationScheduler.scheduleBatch(failed) {
            onShowToast.call(R.string.reader_translation_retry_failed_started)
        }
    }

    fun retranslateCurrentChapter() {
        if (org.skepsun.kototoro.core.edition.EditionProfile.isPure) return
        retranslationScheduler.scheduleBatch(getCurrentChapterPages().orEmpty()) {
            onShowToast.call(R.string.reader_translation_retranslate_chapter_started)
        }
    }

    fun cancelTranslationTasks() {
        retranslationScheduler.cancelAll()
        enhancementController.cancelAllTranslationTasks()
    }

    fun retryTranslationForPage(pageId: Long) {
        val page = getCurrentChapterPages().orEmpty().firstOrNull { it.id == pageId } ?: return
        retranslationScheduler.schedulePage(page) {
            onShowToast.call(R.string.reader_translation_retranslate_started)
        }
    }

    internal suspend fun editableBubbleTexts(pageId: Long): List<String> = enhancementController.editableBubbleTexts(pageId)

    internal fun retranslateBubble(pageId: Long, index: Int, expectedText: String, originalText: String) {
        launchJob(Dispatchers.Default) {
            if (!enhancementController.retranslateBubble(pageId, index, expectedText, originalText)) {
                onShowToast.call(R.string.reader_translation_bubble_failed)
                return@launchJob
            }
            pageLoader.invalidateTask(pageId)
            markPageForReload(pageId)
            rebuildPages()
        }
    }

    fun getCurrentChapterTranslationTaskSnapshots(): List<TranslationPageTaskSnapshot> {
        val derived = translationStateStore.state.value
        val pages = getCurrentChapterPages().orEmpty()
        return pages.mapIndexed { index, page ->
            val log = enhancementController.getTranslationDebugLog(page.id)
            TranslationPageTaskSnapshot(
                pageId = page.id,
                pageIndex = index,
                state = derived.statesByPageId[page.id] ?: TranslationLayerState.IDLE,
                updatedAtMs = derived.updatedAtByPageId[page.id],
                log = log,
                failCode = Regex("""fail_code=([A-Z_]+)""")
                    .findAll(log)
                    .lastOrNull()
                    ?.groupValues
                    ?.getOrNull(1),
            )
        }
    }

    fun isTranslationBypassedForCurrentContent(): Boolean {
        val sourceLang = resolveCurrentTranslationSourceLanguage()
        if (sourceLang.isBlank()) return false
        val targetLang = settings.readerTranslationTargetLanguage
            .normalizeReaderTranslationLanguageTag()
            .orEmpty()
        return sourceLang == targetLang
    }

    fun getTranslationBypassHint(context: Context): String? {
        if (!isTranslationBypassedForCurrentContent()) return null
        val targetLang = settings.readerTranslationTargetLanguage
        return context.getString(R.string.reader_translation_bypass_hint, targetLang)
    }

    fun shouldShowTranslationToggle(): Boolean {
        return !org.skepsun.kototoro.core.edition.EditionProfile.isPure && !isTranslationBypassedForCurrentContent()
    }

    fun hasTranslationEngineConfigured(): Boolean {
        if (org.skepsun.kototoro.core.edition.EditionProfile.isPure) return false
        return when (settings.readerTranslationMode) {
            ReaderTranslationMode.API_ONLY -> settings.readerTranslationApiEndpoint.isNotBlank()
            ReaderTranslationMode.LOCAL_ONLY,
            ReaderTranslationMode.LOCAL_FIRST -> true
        }
    }

    private fun resolveCurrentTranslationSourceLanguage(): String {
        return resolveReaderTranslationSourceLanguage(
            preferredLanguage = settings.readerTranslationSourceLanguage,
            contentLanguage = getContentOrNull()?.source?.getLocale()?.language,
        )
    }

    fun onPause() {
        finishReadingSession()
        getContentOrNull()?.let {
            statsCollector.onPause(it.id)
        }
    }

    fun onStop() {
        discordRpc.clearRpc()
    }

    fun onIdle() {
        discordRpc.setIdle()
    }

    fun switchMode(newMode: ReaderMode) {
        readerModeDetectionJob?.cancel()
        launchJob {
            val manga = checkNotNull(getContentOrNull())
            readerModeSession.select(manga, newMode)
            content.update {
                it.copy(pages = getSplitPagesSnapshot(), state = getCurrentState())
            }
        }
    }

    /**
     * Detects the mode from the current chapter again, ignoring the stored one. The reader keeps working meanwhile
     * and stays untouched when detection fails, finds the mode already shown or is overtaken by [switchMode].
     */
    fun detectModeAgain() {
        val manga = getContentOrNull() ?: return
        val state = getCurrentState() ?: return
        readerModeDetectionJob?.cancel()
        readerModeDetectionJob = launchJob {
            when (readerModeSession.redetect(manga, state.chapterId, chaptersLoader.getPages(state.chapterId))) {
                ReaderModeSession.Redetection.CHANGED -> {
                    content.update {
                        // A chapter that is still loading builds its pages for the new mode by itself.
                        if (it.pages.isEmpty()) it else it.copy(getSplitPagesSnapshot(), getCurrentState())
                    }
                }

                ReaderModeSession.Redetection.FAILED -> onShowToast.call(R.string.pure_reader_mode_auto_failed)
                ReaderModeSession.Redetection.UNCHANGED,
                ReaderModeSession.Redetection.SUPERSEDED,
                -> Unit
            }
        }
    }

    fun saveCurrentState(state: ReaderState? = null) {
        if (state != null) {
            Log.d(
                LOG_TAG,
                "saveCurrentState: incoming=$state, previous=${readingState.value}",
            )
            readingState.value = state
            savedStateHandle[ReaderIntent.EXTRA_STATE] = state
        }
        if (isIncognitoMode.value != false) {
            return
        }
        val readerState = state ?: readingState.value ?: return
        ensureReadingSession(readerState)
        historyUpdateUseCase.invokeAsync(
            manga = getContentOrNull() ?: return,
            readerState = readerState,
            percent = computePercent(readerState.chapterId, readerState.page),
            finishedChapterIds = finishedChapterIds(readerState.chapterId, readerState.page),
        )
    }

    suspend fun flushForSpaceSwitch(state: ReaderState?) {
        if (state != null) {
            readingState.value = state
            savedStateHandle[ReaderIntent.EXTRA_STATE] = state
        }
        if (isIncognitoMode.value != false) return
        val readerState = state ?: readingState.value ?: return
        val content = getContentOrNull() ?: return
        ensureReadingSession(readerState)
        historyUpdateUseCase(
            manga = content,
            readerState = readerState,
            percent = computePercent(readerState.chapterId, readerState.page),
            finishedChapterIds = finishedChapterIds(readerState.chapterId, readerState.page),
        )
        finishReadingSession(allowShort = true, continueFromEnd = false)?.awaitCompletion()
    }

    fun getCurrentState() = readingState.value

    fun getCurrentChapterPages(): List<ContentPage>? {
        val chapterId = readingState.value?.chapterId ?: return null
        return chaptersLoader.getPages(chapterId)
    }

    fun skipBoundaryLoadNext() {
        skipBoundaryLoadOnce.set(true)
        suppressTransientCrossChapterUpdates.set(true)
    }

    fun beginTransientStateSuppression(anchorState: ReaderState?) {
        transientRestoreAnchorState = anchorState
        suppressTransientCrossChapterUpdates.set(anchorState != null)
        Log.d(
            LOG_TAG,
            "beginTransientStateSuppression: anchorState=$anchorState",
        )
    }

    fun clearTransientCrossChapterSuppression() {
        suppressTransientCrossChapterUpdates.set(false)
        transientRestoreAnchorState = null
        Log.d(LOG_TAG, "clearTransientCrossChapterSuppression")
    }

    /**
     * The distinct pages of the spread on screen, in reading order (lower first). Two halves of one split
     * wide page count once. Only the double-page readers report a spread; other readers leave one page.
     */
    fun getVisibleSpreadPages(): List<ReaderPage> = visibleSpreadPages

    /** Saves [page], or the page chosen by a long press / the current page when it is null. */
    fun saveCurrentPage(
        pageSaveHelper: PageSaveHelper,
        page: ReaderPage? = null,
    ) {
        val prevJob = pageSaveJob
        pageSaveJob = launchLoadingJob(Dispatchers.Default) {
            prevJob?.cancelAndJoin()
            val task = createPageSaveTask(page)
            val dest = pageSaveHelper.save(setOf(task))
            lastCopiedPageTask = task to dest.single()
            onPageSaved.call(dest)
        }
    }

    /** The page the last plain save copied as is, so the save message can offer to crop it instead. */
    @Volatile
    var lastCopiedPageTask: Pair<PageSaveHelper.Task, Uri>? = null
        private set

    /** Crops the page of a save that just copied it as is, and replaces that copy with the result. */
    fun cropAndSavePage(pageSaveHelper: PageSaveHelper, task: PageSaveHelper.Task, replacing: Uri) {
        val prevJob = pageSaveJob
        pageSaveJob = launchLoadingJob(Dispatchers.Default) {
            prevJob?.cancelAndJoin()
            val dest = pageSaveHelper.cropAndSave(task, replacing)
            lastCopiedPageTask = null
            onPageSaved.call(setOf(dest))
        }
    }

    /** Like [saveCurrentPage], but through the crop editor: the result is re-encoded as a still image. */
    fun cropAndSaveCurrentPage(
        pageSaveHelper: PageSaveHelper,
        page: ReaderPage? = null,
        asSeparateCopy: Boolean = false,
    ) {
        val prevJob = pageSaveJob
        pageSaveJob = launchLoadingJob(Dispatchers.Default) {
            prevJob?.cancelAndJoin()
            val dest = pageSaveHelper.cropAndSave(createPageSaveTask(page), asSeparateCopy = asSeparateCopy)
            lastCopiedPageTask = null
            onPageSaved.call(setOf(dest))
        }
    }

    fun cropAndAnnotateCurrentPage(
        pageSaveHelper: PageSaveHelper,
        page: ReaderPage? = null,
    ) {
        val prevJob = pageSaveJob
        pageSaveJob = launchLoadingJob(Dispatchers.Default) {
            prevJob?.cancelAndJoin()
            pageSaveHelper.cropAndAnnotate(createPageSaveTask(page))
        }
    }

    private fun createPageSaveTask(explicitPage: ReaderPage?): PageSaveHelper.Task {
        val pages = content.value.pages
        val page = explicitPage ?: run {
            val state = checkNotNull(getCurrentState())
            val targetPage = targetPagePosition.value ?: state.page
            pages.find { it.chapterId == state.chapterId && it.index == targetPage }
                ?: pages.find { it.chapterId == state.chapterId && it.index == state.page }
                ?: throw IllegalStateException("Cannot find current page")
        }
        return PageSaveHelper.Task(
            manga = manga.requireValue(),
            chapterId = page.chapterId,
            pageNumber = page.index + 1,
            page = page.toContentPage(),
            previousPage = pages.find { it.chapterId == page.chapterId && it.index == page.index - 1 }
                ?.toContentPage(),
            nextPage = pages.find { it.chapterId == page.chapterId && it.index == page.index + 1 }
                ?.toContentPage(),
            stitchDirection = StitchDirection.forReaderMode(
                mode = readerMode.value,
                isContinuousHorizontalReversed = settings.isContinuousHorizontalReversed,
            ),
        )
    }

    fun getCurrentPage(): ContentPage? {
        val state = readingState.value ?: return null
        return content.value.pages.find {
            it.chapterId == state.chapterId && it.index == state.page
        }?.toContentPage()
    }

    fun switchChapter(id: Long, page: Int) {
        val prevJob = loadingJob
        loadingJob = launchLoadingJob(Dispatchers.Default) {
            prevJob?.cancelAndJoin()
            Log.d(
                LOG_TAG,
                "switchChapter: targetChapterId=$id, targetPage=$page, previousState=${readingState.value}",
            )
            windowMutex.withLock {
                content.value = ReaderContent(emptyList(), null)
                readerWindowGeneration++
                chaptersLoader.loadSingleChapter(id)
                val newState = ReaderState(id, page, 0)
                content.value = ReaderContent(getSplitPagesSnapshot(id), newState)
                Log.d(
                    LOG_TAG,
                    "switchChapter: loaded targetChapterId=$id, pages=${content.value.pages.size}, newState=$newState",
                )
                saveCurrentState(newState)
            }
        }
    }

    fun setChapterOrderReversed(reversed: Boolean) {
        launchJob {
            val manga = checkNotNull(getContentOrNull())
            dataRepository.saveChaptersReversed(manga, reversed)
            chaptersLoader.isChaptersReversed = reversed
            isChapterOrderReversed.value = reversed
            // Adjacent chapters already in the window were loaded in the old order; rebuild it around the page.
            switchChapterBy(0)
        }
    }

    fun switchChapterBy(delta: Int, openLastPage: Boolean = false) {
        val prevJob = loadingJob
        loadingJob = launchLoadingJob(Dispatchers.Default) {
            prevJob?.cancelAndJoin()
            val prevState = readingState.requireValue()
            val newChapterId = if (delta != 0) {
                val readingChapters = getReadingChapters()
                var index = readingChapters.indexOfFirst { x -> x.id == prevState.chapterId }
                if (index < 0 && isMergeRepeatedChapters.value) {
                    val currentChapter = chaptersLoader.peekChapter(prevState.chapterId)
                    if (currentChapter != null) {
                        val currentKey = currentChapter.getMergeKey()
                        index = readingChapters.indexOfFirst { it.getMergeKey() == currentKey }
                    }
                }
                if (index < 0) {
                    return@launchLoadingJob
                }
                index += delta
                (readingChapters.getOrNull(index) ?: return@launchLoadingJob).id
            } else {
                prevState.chapterId
            }
            Log.d(
                LOG_TAG,
                "switchChapterBy: delta=$delta, prevState=$prevState, newChapterId=$newChapterId",
            )
            windowMutex.withLock {
                content.value = ReaderContent(emptyList(), null)
                readerWindowGeneration++
                chaptersLoader.loadSingleChapter(newChapterId)
                val pages = getSplitPagesSnapshot(newChapterId)
                val newState = ReaderState(
                    chapterId = newChapterId,
                    page = when {
                        delta == 0 -> prevState.page
                        openLastPage -> pages.lastOrNull { it.chapterId == newChapterId }?.index ?: 0
                        else -> 0
                    },
                    scroll = if (delta == 0) prevState.scroll else 0,
                )
                skipBoundaryLoadOnce.set(true)
                content.value = ReaderContent(pages, newState)
                Log.d(
                    LOG_TAG,
                    "switchChapterBy: applied newState=$newState, pages=${content.value.pages.size}",
                )
                saveCurrentState(newState)
            }
        }
    }

    @MainThread
    fun onCurrentPageChanged(lowerPos: Int, upperPos: Int, activePageKey: Long? = null) {
        val pages = content.value.pages
        visibleSpreadPages = if (lowerPos in pages.indices && upperPos in lowerPos..pages.lastIndex) {
            pages.subList(lowerPos, upperPos + 1).filterNot { it.isChapterBreak }.distinctBy { it.id }
        } else {
            emptyList()
        }
        onCurrentPageChanged(pages, lowerPos, upperPos, selectedPageKey = activePageKey)
    }

    @MainThread
    fun onWebtoonPageChanged(lowerPageKey: Long, upperPageKey: Long, activePageKey: Long) {
        val pages = content.value.pages
        val lowerPos = pages.indexOfFirst { it.readerKey == lowerPageKey }
        val upperPos = pages.indexOfFirst { it.readerKey == upperPageKey }
        val activePage = pages.firstOrNull { it.readerKey == activePageKey }
        if (lowerPos < 0 || upperPos < lowerPos || activePage == null) {
            Log.d(
                READER_WINDOW_LOG_TAG,
                "drop stale viewport lowerKey=$lowerPageKey upperKey=$upperPageKey activeKey=$activePageKey " +
                    "windowSize=${pages.size} generation=$readerWindowGeneration",
            )
            return
        }
        val continuousWebtoon = readerMode.value?.isContinuous == true && !isWebtoonPullGestureEnabled.value
        if (continuousWebtoon && suppressTransientCrossChapterUpdates.get()) {
            Log.d(
                READER_WINDOW_LOG_TAG,
                "clear legacy suppression for stable viewport anchor=$transientRestoreAnchorState " +
                    "active=${activePage.chapterId}:${activePage.index}",
            )
            clearTransientCrossChapterSuppression()
        }
        onCurrentPageChanged(pages, lowerPos, upperPos, selectedPageKey = activePageKey)
    }

    private fun onCurrentPageChanged(
        pages: List<org.skepsun.kototoro.reader.ui.pager.ReaderPage>,
        lowerPos: Int,
        upperPos: Int,
        selectedPageKey: Long?,
    ) {
        val prevJob = stateChangeJob
        targetPagePosition.value = null
        stateChangeJob = launchJob(Dispatchers.Default) {
            prevJob?.cancelAndJoin()
            val continuousWebtoon = readerMode.value?.isContinuous == true && !isWebtoonPullGestureEnabled.value
            // Details may have removed the selected chapter while the viewport callback was waiting.
            // Commit selection and promotion together, without joining any network job under this lock.
            windowMutex.withLock {
                ensureActive()
                if (!continuousWebtoon && pages !== content.value.pages) {
                    Log.d(
                        READER_WINDOW_LOG_TAG,
                        "drop stale paged callback captured=${pages.windowSummary()} " +
                            "current=${content.value.pages.windowSummary()} generation=$readerWindowGeneration",
                    )
                    return@launchJob
                }
                val selectedPos = if (selectedPageKey != null) {
                    resolveWebtoonVisiblePageSelection(
                        pages = pages,
                        lowerPos = lowerPos,
                        upperPos = upperPos,
                        currentChapterId = readingState.value?.chapterId,
                        activePageKey = selectedPageKey,
                        boundsPageOffset = BOUNDS_PAGE_OFFSET,
                    )
                } else {
                    resolveVisiblePageSelection(
                        pages = pages,
                        lowerPos = lowerPos,
                        upperPos = upperPos,
                        currentChapterId = readingState.value?.chapterId,
                        boundsPageOffset = BOUNDS_PAGE_OFFSET,
                    )
                }
                val selectedPage = pages.getOrNull(selectedPos)?.takeUnless { it.isChapterBreak }
                if (pages !== content.value.pages && content.value.pages.indexOfSamePage(selectedPage) < 0) {
                    return@launchJob
                }
                if (selectedPageKey == null) {
                    Log.d(
                        LOG_TAG,
                        "onCurrentPageChanged: lower=$lowerPos, upper=$upperPos, selected=$selectedPos, " +
                            "selectedPage=${selectedPage?.chapterId}:${selectedPage?.index}, " +
                            "currentState=${readingState.value}, pages=${pages.size}, " +
                            "skipBoundary=${skipBoundaryLoadOnce.get()}, anchorState=$transientRestoreAnchorState, " +
                            "suppressTransientCrossChapter=${suppressTransientCrossChapterUpdates.get()}",
                    )
                }
                val currentState = readingState.value
                val anchorState = transientRestoreAnchorState ?: currentState
                if (
                    suppressTransientCrossChapterUpdates.get() &&
                    anchorState != null &&
                    selectedPage != null &&
                    pages.any { it.chapterId == anchorState.chapterId && it.index == anchorState.page } &&
                    (
                        selectedPage.chapterId != anchorState.chapterId ||
                            kotlin.math.abs(selectedPage.index - anchorState.page) > 1
                        )
                ) {
                    Log.d(
                        LOG_TAG,
                        "onCurrentPageChanged: ignore transient restore update " +
                            "selected=${selectedPage.chapterId}:${selectedPage.index}, " +
                            "anchor=${anchorState.chapterId}:${anchorState.page}",
                    )
                    return@launchJob
                }
                val promotedChapter = selectedPage?.chapterId?.takeIf { activeChapterId ->
                    currentState != null &&
                        activeChapterId != currentState.chapterId &&
                        (continuousWebtoon || readerMode.value?.isPaged == true)
                }
                selectedPage?.let { page ->
                    readingState.update { cs ->
                        cs?.copy(chapterId = page.chapterId, page = page.index)
                    }
                    updateTranslationStateForCurrentPage()
                    if (
                        suppressTransientCrossChapterUpdates.get() &&
                        anchorState != null &&
                        page.chapterId == anchorState.chapterId &&
                        kotlin.math.abs(page.index - anchorState.page) <= 1
                    ) {
                        clearTransientCrossChapterSuppression()
                    }
                }
                notifyStateChanged()
                if (promotedChapter != null) {
                    readerWindowGeneration++
                    val promotedPages = getSplitPagesSnapshot()
                    content.value = ReaderContent(promotedPages, null)
                    val promotedForward = pages.indexOfFirst { it.chapterId == promotedChapter } >
                        pages.indexOfFirst { it.chapterId == currentState?.chapterId }
                    Log.d(
                        READER_WINDOW_LOG_TAG,
                        "promote chapter=$promotedChapter forward=$promotedForward " +
                            "generation=$readerWindowGeneration window=${promotedPages.windowSummary()}",
                    )
                    return@launchJob
                }
            }
            val isAwaitingDetails = openingJob?.isActive == true
            if (isAwaitingDetails && pages.isNotEmpty()) {
                if (!continuousWebtoon && skipBoundaryLoadOnce.getAndSet(false)) {
                    return@launchJob
                }
                loadDownloadedNeighbours(neighboursInReach(pages, lowerPos, upperPos, continuousWebtoon))
            }
            loadingJob?.join()
            val shownPages = content.value.pages
            var shownLowerPos = lowerPos
            var shownUpperPos = upperPos
            if (pages !== shownPages) {
                if (!isAwaitingDetails) return@launchJob
                // The pages were published again in the meantime. No new call follows while the same ones are on screen.
                shownLowerPos = shownPages.indexOfSamePage(pages.getOrNull(lowerPos))
                shownUpperPos = shownPages.indexOfSamePage(pages.getOrNull(upperPos))
                if (shownLowerPos < 0 || shownUpperPos < shownLowerPos) return@launchJob
            }
            if (shownPages.isEmpty() || loadingJob?.isActive == true) {
                return@launchJob
            }
            if (skipBoundaryLoadOnce.getAndSet(false) && !continuousWebtoon) {
                return@launchJob
            }
            ensureActive()
            val neighbours = neighboursInReach(shownPages, shownLowerPos, shownUpperPos, continuousWebtoon)
            neighbours.forEach { (chapterId, isNext) -> loadReaderAdjacentChapter(chapterId, isNext) }
            if (pageLoader.isPrefetchApplicable()) {
                pageLoader.prefetch(
                    shownPages.trySublist(shownUpperPos + 1, shownUpperPos + PREFETCH_LIMIT)
                        .filterNot { it.isChapterBreak },
                )
            }
        }
    }

    private fun List<ReaderPage>.indexOfSamePage(page: ReaderPage?): Int =
        if (page == null) -1 else indexOfFirst { it.readerKey == page.readerKey }

    /** The chapter being read with each side (`true` is next) on which the pages on screen are close to its end. */
    private fun neighboursInReach(
        pages: List<ReaderPage>,
        lowerPos: Int,
        upperPos: Int,
        continuousWebtoon: Boolean,
    ): List<Pair<Long, Boolean>> {
        val isAutoLoadAllowed = readerMode.value?.isPaged == true || !isWebtoonPullGestureEnabled.value
        val chapterId = readingState.value?.chapterId
        if (!isAutoLoadAllowed || chapterId == null) return emptyList()
        val chapterStart = pages.indexOfFirst { it.chapterId == chapterId }
        val chapterEnd = pages.indexOfLast { it.chapterId == chapterId }
        if (chapterStart < 0) return emptyList()
        val offset = if (continuousWebtoon) WEBTOON_CHAPTER_PRELOAD_OFFSET else BOUNDS_PAGE_OFFSET
        return buildList {
            if (upperPos >= chapterEnd - offset) add(chapterId to true)
            if (lowerPos <= chapterStart + offset) add(chapterId to false)
        }
    }

    /**
     * Adds downloaded chapters next to the one being read while the source has not sent its details yet, which can
     * take a minute. Anything else waits for the details.
     */
    private suspend fun loadDownloadedNeighbours(neighbours: List<Pair<Long, Boolean>>) {
        for ((chapterId, isNext) in neighbours) {
            windowMutex.withLock {
                if (openingJob?.isActive != true || readingState.value?.chapterId != chapterId) return
                val details = mangaDetails.value ?: return
                val isLoaded = runCatchingCancellable {
                    chaptersLoader.loadDownloadedNeighbour(details, chapterId, isNext)
                }.onFailure { it.printStackTraceDebug() }.getOrDefault(false)
                if (isLoaded) publishWindow()
            }
        }
    }

    /** Shows the chapters that are loaded now. Returns false if they are on screen already. */
    private fun publishWindow(): Boolean {
        val updatedPages = getSplitPagesSnapshot()
        if (updatedPages == content.value.pages) return false
        content.value = ReaderContent(updatedPages, null)
        return true
    }

    fun toggleBookmark() {
        if (bookmarkJob?.isActive == true) {
            return
        }
        bookmarkJob = launchJob(Dispatchers.Default) {
            loadingJob?.join()
            val state = checkNotNull(getCurrentState())
            if (isBookmarkAdded.value) {
                val manga = requireContent()
                bookmarksRepository.removeBookmark(manga.id, state.chapterId, state.page)
                val chapter = manga.findChapterById(state.chapterId)
                val fallbackIds = chapter?.let {
                    MihonModelRules.legacyChapterIds(it.url, it.source.name, manga.url)
                }.orEmpty()
                org.skepsun.kototoro.bookmarks.domain.BookmarkSnapshotFiles.delete(
                    context,
                    manga.id,
                    state.chapterId,
                    state.page,
                    fallbackIds,
                )
                onShowToast.call(R.string.bookmark_removed)
            } else {
                val page = checkNotNull(getCurrentPage()) { "Page not found" }
                val manga = requireContent()
                val resolvedUrl = runCatchingCancellable { pageLoader.getPageUrl(page) }.getOrNull()
                val pageUri = runCatchingCancellable { pageLoader.loadPage(page, force = false) }.getOrNull()

                // Save persistent local thumbnail snapshot
                val bookmarkDir = File(context.filesDir, "bookmarks").apply { mkdirs() }
                val snapshotFile = File(bookmarkDir, "manga_${manga.id}_chapter_${state.chapterId}_page_${state.page}.jpg")
                if (pageUri != null) {
                    runCatchingCancellable {
                        if (pageUri.scheme == "file") {
                            val srcFile = File(pageUri.path ?: "")
                            if (srcFile.exists()) {
                                srcFile.copyTo(snapshotFile, overwrite = true)
                            }
                        } else {
                            context.contentResolver.openInputStream(pageUri)?.use { input ->
                                snapshotFile.outputStream().use { output ->
                                    input.copyTo(output)
                                }
                            }
                        }
                    }
                }

                val finalImageUrl = resolvedUrl ?: (page.preview.ifNullOrEmpty { page.url })
                val bookmark = Bookmark(
                    manga = manga,
                    pageId = page.id,
                    chapterId = state.chapterId,
                    page = state.page,
                    scroll = state.scroll,
                    imageUrl = finalImageUrl,
                    createdAt = Instant.now(),
                    percent = computePercent(state.chapterId, state.page),
                )
                bookmarksRepository.addBookmark(bookmark)
                onShowToast.call(R.string.bookmark_added)
            }
        }
    }

    fun downloadCurrentChapter() {
        val chapterId = readingState.value?.chapterId ?: return
        download(chapterId, isMeteredNetworkAllowed = true)
    }

    fun setTargetPageBySide(rawX: Float, width: Int, isDoublePage: Boolean) {
        val mode = readerMode.value ?: return
        if (isDoublePage && width > 0) {
            val state = readingState.value ?: return
            val isRtl = mode == ReaderMode.REVERSED
            val isRightSide = rawX > width / 2f

            // In LTR: left is the spread's first page, right its second; RTL mirrors that.
            val isSecondPage = if (isRtl) !isRightSide else isRightSide
            val spread = visibleSpreadPages
            targetPagePosition.value = if (spread.size == 2) {
                spread[if (isSecondPage) 1 else 0].index
            } else {
                // A single page (cover, wide or split page) fills the spread: either side means that page.
                spread.singleOrNull()?.index ?: state.page
            }
        } else {
            targetPagePosition.value = null
        }
    }

    fun setIncognitoMode(value: Boolean, dontAskAgain: Boolean) {
        isIncognitoMode.value = value
        if (dontAskAgain) {
            settings.incognitoModeForNsfw = if (value) TriStateOption.ENABLED else TriStateOption.DISABLED
        }
    }

    private fun loadImpl() {
        val job = launchLoadingJob(Dispatchers.Default + EventExceptionHandler(onLoadingError)) {
            var exception: Exception? = null
            var loadedDetails: ContentDetails? = null
            var unreadableDownloadId: Long? = null
            var shownManga: Content? = null
            try {
                val showDetails = FlowCollector<ContentDetails> { details ->
                        loadedDetails = details
                        val manga = details.toContent()
                        val bookKey = manga.glossaryBook().key
                        val translatedLanguage = savedStateHandle[ReaderIntent.EXTRA_TRANSLATED_LANGUAGE]
                            ?: manga.source.locale
                        val sourceLanguage: String? = savedStateHandle[ReaderIntent.EXTRA_SOURCE_LANGUAGE]
                        pageLoader.setTranslationLanguageContext(
                            translatedLanguage = translatedLanguage,
                            sourceLanguage = sourceLanguage,
                            branch = selectedBranch.value ?: savedStateHandle[ReaderIntent.EXTRA_BRANCH],
                            bookKey = bookKey,
                        )
                        if (mangaDetails.value == null) {
                            mangaDetails.value = details
                        }
                        chaptersLoader.init(details)
                        val reversed = dataRepository.isChaptersReversed(manga.id)
                        chaptersLoader.isChaptersReversed = reversed
                        isChapterOrderReversed.value = reversed
                        val contentType = when {
                            manga.looksLikeLocalVideoContent() -> ContentType.VIDEO
                            manga.looksLikeLocalNovelContent() -> ContentType.NOVEL
                            else -> manga.source.getContentType()
                        }
                        if (contentType == ContentType.NOVEL || contentType == ContentType.HENTAI_NOVEL ||
                            contentType == ContentType.VIDEO || contentType == ContentType.HENTAI_VIDEO
                        ) {
                            onRedirectToReader.call(manga)
                            return@FlowCollector
                        }
                        // obtain state
                        if (readingState.value == null) {
                            val newState = getStateFromIntent(manga, details)
                            if (newState == null) {
                                return@FlowCollector // manga not loaded yet if cannot get state
                            }
                            readingState.value = newState
                            readerModeSession.open(manga)
                            val branch = chaptersLoader.peekChapter(newState.chapterId)?.branch
                            selectedBranch.value = branch
                            pageLoader.setTranslationLanguageContext(
                                translatedLanguage = translatedLanguage,
                                sourceLanguage = sourceLanguage,
                                branch = branch,
                                bookKey = bookKey,
                            )
                            try {
                                chaptersLoader.loadSingleChapter(newState.chapterId)
                            } catch (e: Exception) {
                                unreadableDownloadId = newState.chapterId.takeIf {
                                    !details.isLocal && chaptersLoader.isChapterLocal(it)
                                }
                                readingState.value = null // try next time
                                exception = e.mergeWith(exception)
                                return@FlowCollector
                            }
                            val initialPages = chaptersLoader.getPages(newState.chapterId)
                            if (initialPages.isNotEmpty() && initialPages.all { it.url.looksLikeNovelUrl() }) {
                                onRedirectToReader.call(manga.copy(source = LocalNovelSource))
                                return@FlowCollector
                            }
                            // These may be downloaded pages, so detection must not ask the source for its own.
                            readerModeSession.open(manga, initialPages)
                        } else {
                            var state = readingState.value!!
                            if (chaptersLoader.peekChapter(state.chapterId) == null) {
                                val previousChapter = mangaDetails.value?.allChapters?.firstOrNull {
                                    it.id == state.chapterId
                                }
                                val remapped = previousChapter?.url?.takeIf { it.isNotBlank() }?.let { oldUrl ->
                                    details.allChapters.firstOrNull {
                                        it.url == oldUrl &&
                                            it.source.name == previousChapter.source.name &&
                                            it.branch == previousChapter.branch
                                    } ?: details.allChapters.firstOrNull {
                                        it.url == oldUrl && it.source.name == previousChapter.source.name
                                    }
                                } ?: findChapterOrLegacy(manga, state.chapterId)
                                if (remapped != null && remapped.id != state.chapterId) {
                                    state = state.copy(chapterId = remapped.id)
                                    readingState.value = state
                                    try {
                                        chaptersLoader.loadSingleChapter(state.chapterId)
                                    } catch (e: Exception) {
                                        exception = e.mergeWith(exception)
                                    }
                                }
                            }
                            if (
                                state.chapterId != unreadableDownloadId &&
                                chaptersLoader.isChapterLocal(state.chapterId)
                            ) {
                                val loadedPages = chaptersLoader.getPages(state.chapterId)
                                val hasRemotePages = loadedPages.any {
                                    val uri = android.net.Uri.parse(it.url)
                                    val scheme = uri.scheme
                                    scheme != "file" && scheme != "zip" && scheme != "file+zip" &&
                                        scheme != "content+zip" && scheme != "file+pdf" && scheme != "content+pdf" &&
                                        scheme != "content" && scheme != "epub" && scheme != "localepub"
                                }
                                if (hasRemotePages) {
                                    android.util.Log.d("ReaderViewModel", "Reloading chapter ${state.chapterId} pages from local storage")
                                    try {
                                        chaptersLoader.loadSingleChapter(state.chapterId)
                                    } catch (e: Exception) {
                                        exception = e.mergeWith(exception)
                                    }
                                }
                            }
                            if (chaptersLoader.dropDetachedChapters(details, state.chapterId)) {
                                synchronized(readerAdjacentLoadLock) { completedReaderAdjacentLoads.clear() }
                            }
                        }
                        mangaDetails.value = details
                        notifyStateChanged()
                        val state = readingState.value
                        val updatedPages = getSplitPagesSnapshot()
                        val currentPage = updatedPages.find {
                            it.chapterId == state?.chapterId && it.index == state.page
                        }
                        // Details that arrive while a page is being read must not hold back the next chapter.
                        if (content.value.pages.indexOfSamePage(currentPage) < 0) {
                            skipBoundaryLoadOnce.set(true)
                        }
                        content.value = ReaderContent(updatedPages, state)
                        shownManga = manga
                }
                val collector = FlowCollector<ContentDetails> { details ->
                    shownManga = null
                    windowMutex.withLock { showDetails.emit(details) }
                    // The pages are on screen by now and do not have to wait for this.
                    shownManga?.let { saveOpenedState(it) }
                }
                // A damaged download must not keep the chapter from being read online, nor make it wait for details.
                detailsLoadUseCase(
                    intent = intent,
                    force = false,
                    preferDownloads = true,
                    request = DetailsRequest.Reader(isIncognitoMode.value),
                ).transformWhile { details ->
                    emit(details)
                    unreadableDownloadId == null
                }.collect(collector)
                if (readingState.value == null && unreadableDownloadId != null) {
                    detailsLoadUseCase(
                        intent = intent,
                        force = false,
                        request = DetailsRequest.Reader(isIncognitoMode.value),
                    ).collect(collector)
                }
                // A chapter opened from the subscriptions feed may be newer than the cached snapshot: refresh once.
                val requestedChapterId = savedStateHandle.get<ReaderState>(ReaderIntent.EXTRA_STATE)?.chapterId
                if (readingState.value == null && exception == null && requestedChapterId != null &&
                    loadedDetails?.toContent()?.findChapterById(requestedChapterId) == null
                ) {
                    detailsLoadUseCase(
                        intent = intent,
                        force = true,
                        request = DetailsRequest.Reader(isIncognitoMode.value),
                    ).collect(collector)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                exception = e.mergeWith(exception)
            }
            if (readingState.value == null) {
                val loadedContent = loadedDetails // for smart cast
                if (loadedContent != null) {
                    mangaDetails.value = loadedContent
                }
                val loadingError = when {
                    exception != null -> exception
                    loadedContent == null || !loadedContent.isLoaded -> null
                    loadedContent.isRestricted -> EmptyContentException(
                        EmptyContentReason.RESTRICTED,
                        loadedContent.toContent(),
                        null,
                    )

                    loadedContent.allChapters.isEmpty() -> EmptyContentException(
                        EmptyContentReason.NO_CHAPTERS,
                        loadedContent.toContent(),
                        null,
                    )

                    else -> null
                } ?: IllegalStateException("Unable to load manga. This should never happen. Please report")
                onLoadingError.call(loadingError)
            } else exception?.let { e ->
                // manga has been loaded but error occurred
                errorEvent.call(e)
            }
        }
        openingJob = job
        loadingJob = job
    }

    private suspend fun saveOpenedState(manga: Content) {
        if (isIncognitoMode.value != false) return
        val state = readingState.value ?: return
        if (chaptersLoader.peekChapter(state.chapterId) == null) return
        historyUpdateUseCase(
            manga = manga,
            readerState = state,
            percent = computePercent(state.chapterId, state.page),
            finishedChapterIds = finishedChapterIds(state.chapterId, state.page),
        )
    }

    @AnyThread
    private fun loadReaderAdjacentChapter(currentId: Long, isNext: Boolean) {
        val generation = readerWindowGeneration
        val request = ReaderAdjacentLoadRequest(currentId, isNext, generation)
        synchronized(readerAdjacentLoadLock) {
            if (request in completedReaderAdjacentLoads || !pendingReaderAdjacentLoads.add(request)) {
                return
            }
        }
        val prevJob = loadingJob
        var deferred = false
        val job = launchLoadingJob(Dispatchers.Default) {
            prevJob?.join()
            if (generation != readerWindowGeneration || readingState.value?.chapterId != currentId) {
                Log.d(
                    READER_WINDOW_LOG_TAG,
                    "skip adjacent load chapter=$currentId next=$isNext generation=$generation " +
                        "currentGeneration=$readerWindowGeneration state=${readingState.value}",
                )
                return@launchLoadingJob
            }
            Log.d(READER_WINDOW_LOG_TAG, "load adjacent chapter=$currentId next=$isNext generation=$generation")
            val loaded = chaptersLoader.loadReaderAdjacentChapter(mangaDetails.requireValue(), currentId, isNext)
            if (loaded == AdjacentChapterLoad.DEFERRED) {
                deferred = true
                return@launchLoadingJob
            }
            if (generation != readerWindowGeneration || readingState.value?.chapterId != currentId) {
                Log.d(
                    READER_WINDOW_LOG_TAG,
                    "drop adjacent result chapter=$currentId next=$isNext loaded=$loaded generation=$generation " +
                        "currentGeneration=$readerWindowGeneration state=${readingState.value}",
                )
                return@launchLoadingJob
            }
            val published = windowMutex.withLock {
                if (generation != readerWindowGeneration || readingState.value?.chapterId != currentId) {
                    return@launchLoadingJob
                }
                publishWindow()
            }
            if (published) {
                Log.d(
                    READER_WINDOW_LOG_TAG,
                    "publish adjacent chapter=$currentId next=$isNext loaded=$loaded generation=$generation " +
                        "window=${content.value.pages.windowSummary()}",
                )
            } else {
                Log.d(
                    READER_WINDOW_LOG_TAG,
                    "keep adjacent window chapter=$currentId next=$isNext generation=$generation unchanged",
                )
            }
        }
        job.invokeOnCompletion { cause ->
            synchronized(readerAdjacentLoadLock) {
                pendingReaderAdjacentLoads.remove(request)
                if (cause == null && !deferred) {
                    completedReaderAdjacentLoads.add(request)
                }
            }
        }
        loadingJob = job
    }

    private fun List<org.skepsun.kototoro.reader.ui.pager.ReaderPage>.windowSummary(): String {
        return groupBy { it.chapterId }.entries.joinToString(prefix = "[", postfix = "]") { (chapterId, pages) ->
            "$chapterId:${pages.first().index}-${pages.last().index}(${pages.size})"
        }
    }

    private fun <T> List<T>.trySublist(fromIndex: Int, toIndex: Int): List<T> {
        val fromIndexBounded = fromIndex.coerceAtMost(lastIndex)
        val toIndexBounded = toIndex.coerceIn(fromIndexBounded, lastIndex)
        return if (fromIndexBounded == toIndexBounded) {
            emptyList()
        } else {
            subList(fromIndexBounded, toIndexBounded)
        }
    }

    private fun observeTranslationLayerState() {
        launchJob(Dispatchers.Default) {
            enhancementController.observeTranslationStateSnapshot().collect { snapshot ->
                val (chapterId, currentPageId) = readTranslationContextSnapshot()
                val (derived, reloadedPageIds) = translationStateStore.applySnapshot(
                    snapshot = snapshot,
                    chapterId = chapterId,
                    currentPageId = currentPageId,
                )
                publishTranslationDerivedState(derived)
                translationTaskPanelVersion.update { it + 1 }
                if (reloadedPageIds.isNotEmpty()) {
                    rebuildPages()
                }
                persistChapterTranslationProgress(derived.chapterProgress)
            }
        }
    }

    private fun observeTranslationDebugLogs() {
        launchJob(Dispatchers.Default) {
            enhancementController.observeTranslationDebugLogUpdates().collect {
                translationTaskPanelVersion.update { it + 1 }
            }
        }
    }

    private fun readTranslationContextSnapshot(): Pair<Long?, Long?> {
        val state = readingState.value ?: return null to null
        val pageId = content.value.pages.find {
            it.chapterId == state.chapterId && it.index == state.page
        }?.id
        return state.chapterId to pageId
    }

    private fun syncTranslationContext() {
        val derived = translationStateStore.syncContext(::readTranslationContextSnapshot)
        publishTranslationDerivedState(derived)
    }

    private fun updateTranslationStateForCurrentPage() = syncTranslationContext()

    private fun updateCurrentChapterTranslationProgress() = syncTranslationContext()

    private fun publishTranslationDerivedState(derived: ReaderTranslationDerivedState) {
        synchronized(translationPublishLock) {
            // Re-read the store's latest state so a slower thread never writes an older snapshot over a newer one.
            val latest = translationStateStore.state.value
            if (derived.snapshotVersion < latest.snapshotVersion || derived.contextVersion < latest.contextVersion) {
                return
            }
            translationLayerState.value = latest.currentPageState
            chapterTranslationProgress.value = latest.chapterProgress
        }
    }

    /**
     * Mirrors the reader's own page progress into [ChapterTranslationStore] so the chapter list shows a
     * "translated" badge (or a partial ring) for chapters translated interactively, not only by a job.
     */
    private suspend fun persistChapterTranslationProgress(
        progress: ChapterTranslationProgress? = chapterTranslationProgress.value,
    ) {
        val activeProgress = progress ?: return
        val content = mangaDetails.value?.toContent() ?: return
        recordChapterTranslationProgress(
            mangaId = content.id,
            chapterId = activeProgress.chapterId,
            donePages = activeProgress.readyCount,
            totalPages = activeProgress.totalCount,
        )
    }

    @WorkerThread
    private fun notifyStateChanged() {
        val state = getCurrentState() ?: return
        val chapter = chaptersLoader.peekChapter(state.chapterId) ?: return
        val m = mangaDetails.value ?: return
        val readingChapters = getReadingChapters()
        var chapterIndex = readingChapters.indexOfFirst { it.id == chapter.id }
        if (chapterIndex < 0 && isMergeRepeatedChapters.value) {
            val currentKey = chapter.getMergeKey()
            chapterIndex = readingChapters.indexOfFirst { it.getMergeKey() == currentKey }
        }
        val newState = ReaderUiState(
            mangaName = m.toContent().title,
            chapter = chapter,
            chapterIndex = chapterIndex,
            chaptersTotal = readingChapters.size,
            totalPages = chaptersLoader.getPagesCount(chapter.id),
            currentPage = state.page,
            percent = computePercent(state.chapterId, state.page),
            incognito = isIncognitoMode.value == true,
        )
        uiState.value = newState
        if (isIncognitoMode.value == false) {
            statsCollector.onStateChanged(m.id, state)
            // The reader list is flipped when the chapter order is reversed; Discord should show the natural number.
            val rpcState = if (isChapterOrderReversed.value && chapterIndex >= 0) {
                newState.copy(chapterIndex = newState.chaptersTotal - 1 - chapterIndex)
            } else {
                newState
            }
            discordRpc.updateRpc(m.toContent(), rpcState)
        }
        updateCurrentChapterTranslationProgress()
    }

    /**
     * The chapters finished by reaching [pageIndex]: empty before the chapter's last page, otherwise the chapter and,
     * with repeated chapters merged, its repeats, which the reader shows as one. Update tracking needs this directly:
     * [computePercent] is relative to the reader's own list (merged repeats, reversed order), not the stored one.
     */
    private fun finishedChapterIds(chapterId: Long, pageIndex: Int): Set<Long> {
        val pagesCount = chaptersLoader.getPagesCount(chapterId)
        if (pagesCount <= 0 || pageIndex + 1 < pagesCount) return emptySet()
        val details = mangaDetails.value ?: return setOf(chapterId)
        if (!isMergeRepeatedChapters.value || !details.toContent().source.getContentType().isManga()) {
            return setOf(chapterId)
        }
        val all = details.allChapters
        val key = all.firstOrNull { it.id == chapterId }?.getMergeKey() ?: return setOf(chapterId)
        return all.filter { it.getMergeKey() == key }.mapTo(hashSetOf(chapterId)) { it.id }
    }

    private fun computePercent(chapterId: Long, pageIndex: Int): Float {
        val readingChapters = getReadingChapters()
        val chaptersCount = readingChapters.size
        var chapterIndex = readingChapters.indexOfFirst { x -> x.id == chapterId }
        if (chapterIndex < 0 && isMergeRepeatedChapters.value) {
            val currentChapter = chaptersLoader.peekChapter(chapterId)
            if (currentChapter != null) {
                val currentKey = currentChapter.getMergeKey()
                chapterIndex = readingChapters.indexOfFirst { it.getMergeKey() == currentKey }
            }
        }
        val pagesCount = chaptersLoader.getPagesCount(chapterId)
        // Last page of the last chapter is a full read, never 99.x% (issue #750).
        return readingProgressOf(
            chapterIndex = chapterIndex,
            chaptersCount = chaptersCount,
            pageIndex = pageIndex,
            pagesCount = pagesCount,
        )
    }

    fun recordExplicitJump(toState: ReaderState, source: String, fromState: ReaderState? = readingState.value) {
        if (fromState == null) return
        finishReadingSession(allowShort = true, continueFromEnd = false, endAtState = fromState)
        recordJumpPointIfNeeded(fromState, toState, source, force = true)
    }

    private fun ensureReadingSession(state: ReaderState) {
        if (sessionStartState != null) return
        sessionStartAt = System.currentTimeMillis()
        sessionStartState = state
        sessionStartPercent = computePercent(state.chapterId, state.page)
    }

    private fun finishReadingSession(
        allowShort: Boolean = false,
        continueFromEnd: Boolean = true,
        endAtState: ReaderState? = readingState.value,
    ): kotlinx.coroutines.Job? {
        if (isIncognitoMode.value != false) return null
        val manga = getContentOrNull() ?: return null
        val startState = sessionStartState ?: endAtState ?: return null
        val endState = endAtState ?: startState
        val startAt = sessionStartAt.takeIf { it > 0L } ?: System.currentTimeMillis()
        val endAt = System.currentTimeMillis()
        val startPercent = sessionStartPercent
        val endPercent = computePercent(endState.chapterId, endState.page)
        if (continueFromEnd) {
            sessionStartAt = endAt
            sessionStartState = endState
            sessionStartPercent = endPercent
        } else {
            sessionStartAt = 0L
            sessionStartState = null
            sessionStartPercent = PROGRESS_NONE
        }
        return launchJob(Dispatchers.Default) {
            readingRecordRepository.recordSession(
                manga = manga,
                startAt = startAt,
                endAt = endAt,
                startState = startState,
                startPercent = startPercent,
                endState = endState,
                endPercent = endPercent,
                allowShort = allowShort,
            )
        }
    }

    private fun recordJumpPointIfNeeded(
        fromState: ReaderState?,
        toState: ReaderState,
        source: String,
        force: Boolean = false,
    ) {
        if (isIncognitoMode.value != false) return
        val manga = getContentOrNull() ?: return
        val from = fromState ?: return
        if (from == toState || (!force && !isExplicitJump(from, toState))) return
        launchJob(Dispatchers.Default) {
            readingRecordRepository.recordJumpPoint(
                manga = manga,
                fromState = from,
                fromPercent = computePercent(from.chapterId, from.page),
                toState = toState,
                toPercent = computePercent(toState.chapterId, toState.page),
                source = source,
            )
        }
    }

    private fun isExplicitJump(fromState: ReaderState, toState: ReaderState): Boolean {
        if (fromState.chapterId == toState.chapterId) {
            return kotlin.math.abs(fromState.page - toState.page) > 1
        }
        val chapters = mangaDetails.value?.allChapters.orEmpty()
        val fromIndex = chapters.indexOfFirst { it.id == fromState.chapterId }
        val toIndex = chapters.indexOfFirst { it.id == toState.chapterId }
        if (fromIndex < 0 || toIndex < 0) return true
        return kotlin.math.abs(fromIndex - toIndex) > 1
    }

    private fun observeWebtoonZoomOut() = settings.observeAsFlow(
        key = AppSettings.KEY_WEBTOON_ZOOM_OUT,
        valueProducer = { defaultWebtoonZoomOut },
    )

    private fun getObserveIsZoomControlEnabled() = settings.observeAsFlow(
        key = AppSettings.KEY_READER_ZOOM_BUTTONS,
        valueProducer = { isReaderZoomButtonsEnabled },
    )

    private fun initIncognitoMode() {
        if (isIncognitoMode.value != null) {
            return
        }
        launchJob(Dispatchers.Default) {
            try {
                interactor.observeIncognitoMode(manga)
                    .collect {
                        when (it) {
                            TriStateOption.ENABLED -> isIncognitoMode.value = true
                            TriStateOption.ASK -> {
                                onAskNsfwIncognito.call(Unit)
                                return@collect
                            }

                            TriStateOption.DISABLED -> isIncognitoMode.value = false
                        }
                    }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(LOG_TAG, "initIncognitoMode failed", e)
                if (isIncognitoMode.value == null) {
                    isIncognitoMode.value = false
                }
            }
        }
    }

    private suspend fun getStateFromIntent(manga: Content, details: ContentDetails): ReaderState? {
        // check if we have at least some chapters loaded
        if (manga.chapters.isNullOrEmpty()) {
            return null
        }
        // specific state is requested
        val requestedState: ReaderState? = savedStateHandle[ReaderIntent.EXTRA_STATE]
        if (requestedState != null) {
            val matched = findShownChapter(manga, details, requestedState.chapterId)
            return matched?.let {
                if (it.id == requestedState.chapterId) requestedState else requestedState.copy(chapterId = it.id)
            }
        }

        val requestedBranch: String? = savedStateHandle[ReaderIntent.EXTRA_BRANCH]
        // continue reading
        val listedChapterIds = details.listedContent.chapters.orEmpty().mapTo(HashSet()) { it.id }
        val history = historyRepository.getOne(manga, listedChapterIds)
        if (history != null) {
            val chapter = findShownChapter(manga, details, history.chapterId)
            val resolvedState = chapter?.let {
                val base = ReaderState(history)
                if (it.id == base.chapterId) base else base.copy(chapterId = it.id)
            }
            // specified branch is requested
            return if (ReaderIntent.EXTRA_BRANCH in savedStateHandle) {
                if (chapter != null && chapter.branch == requestedBranch && resolvedState != null) {
                    resolvedState
                } else {
                    ReaderState(manga, requestedBranch)
                }
            } else {
                if (resolvedState != null) {
                    resolvedState
                } else {
                    ReaderState(manga, manga.getPreferredBranch(null))
                }
            }
        }

        // start from beginning
        val preferredBranch = requestedBranch ?: manga.getPreferredBranch(null)
        return ReaderState(manga, preferredBranch)
    }

    /** Finds [chapterId] in the list, or else the download that stands there in its place. */
    private fun findShownChapter(manga: Content, details: ContentDetails, chapterId: Long): ContentChapter? =
        findChapterOrLegacy(manga, chapterId)
            ?: findChapterOrLegacy(details.listedContent, chapterId)?.let { details.chapterInPlaceOf(it.id) }

    private fun findChapterOrLegacy(manga: Content, chapterId: Long): ContentChapter? {
        manga.findChapterById(chapterId)?.let { return it }
        if (!MihonModelRules.isLegacyChapterIdShape(chapterId)) return null
        return manga.chapters?.firstOrNull { chapter ->
            MihonModelRules.isLegacyChapterId(chapterId, chapter.url, chapter.source.name, manga.url)
        }
    }

    private fun Exception.mergeWith(other: Exception?): Exception = if (other == null) {
        this
    } else {
        other.addSuppressed(this)
        other
    }

    private fun observeMergeRepeatedChapters() {
        launchJob(Dispatchers.Default) {
            // Only changes: opening the title applies the current value itself. This job can start after the pages are
            // shown, and would then publish them again and drop the chapters that were loaded next to them.
            isMergeRepeatedChapters
                .drop(1)
                .collect { useMerge ->
                    val currentState = readingState.value ?: return@collect
                    Log.d(LOG_TAG, "isMergeRepeatedChapters changed to $useMerge")

                    // Keep only the current chapter's pages in memory, clearing any preloaded next/prev chapters
                    chaptersLoader.keepOnlyChapter(currentState.chapterId)

                    // Re-calculate UI state and content snapshot
                    content.value = ReaderContent(getSplitPagesSnapshot(), currentState)
                    notifyStateChanged()
                }
        }
    }

    private fun observeWebtoonBoundaryMode() {
        launchJob(Dispatchers.Default) {
            // Only changes, as in [observeMergeRepeatedChapters].
            isWebtoonPullGestureEnabled.drop(1).collect { isPullEnabled ->
                val currentState = readingState.value ?: return@collect
                if (readerMode.value?.isContinuous != true) return@collect
                readerWindowGeneration++
                if (isPullEnabled) {
                    chaptersLoader.keepOnlyChapter(currentState.chapterId)
                }
                content.value = ReaderContent(getSplitPagesSnapshot(), currentState)
            }
        }
        launchJob(Dispatchers.Default) {
            // The paged readers carry the break pages in their list, so toggling the option rebuilds it.
            isChapterBreakEnabled.drop(1).collect { rebuildPages() }
        }
    }

    private fun getReadingChapters(): List<ContentChapter> {
        val details = mangaDetails.value ?: return emptyList()
        val contentType = details.toContent().source.getContentType()
        val useMerge = isMergeRepeatedChapters.value && contentType.isManga()
        val chapters = if (useMerge) {
            val allBranches = details.chapters.keys.toList()
            val rawChapters = allBranches.flatMap { details.chapters[it].orEmpty() }
            rawChapters.mergeRepeated()
        } else {
            val branch = selectedBranch.value
            if (branch != null) {
                details.chapters[branch].orEmpty()
            } else {
                details.allChapters
            }
        }
        return if (isChapterOrderReversed.value) chapters.asReversed() else chapters
    }

    /**
     * Title of the chapter [offset] positions away from [chapterId] in reading order (0 is the chapter itself),
     * or null when there is no such chapter. Used by the chapter break cards.
     */
    fun chapterTitleAt(chapterId: Long, offset: Int, resources: android.content.res.Resources): String? {
        val readingChapters = getReadingChapters()
        val index = readingChapters.indexOfFirst { it.id == chapterId }
        if (index < 0) return null
        val target = readingChapters.getOrNull(index + offset) ?: return null
        return target.getLocalizedTitle(resources, index + offset).takeIf { it.isNotBlank() }
    }
}
