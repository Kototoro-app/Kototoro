package org.skepsun.kototoro.explore.ui

import android.content.Context
import androidx.compose.runtime.Immutable
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.skepsun.kototoro.core.model.GlobalTagBlacklist
import org.skepsun.kototoro.core.model.isNsfw
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.observeAsFlow
import org.skepsun.kototoro.core.ui.BaseViewModel
import org.skepsun.kototoro.core.ui.suggestions.suggestionReasonText
import org.skepsun.kototoro.core.ui.text.AndroidUiStrings
import org.skepsun.kototoro.explore.data.ContentSourcesRepository
import org.skepsun.kototoro.explore.domain.PureBrowseHomePolicy
import org.skepsun.kototoro.favourites.domain.FavouritesRepository
import org.skepsun.kototoro.history.data.HistoryRepository
import org.skepsun.kototoro.history.domain.model.ContentWithHistory
import org.skepsun.kototoro.list.domain.ListSortOrder
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.suggestions.domain.SuggestionDirection
import org.skepsun.kototoro.suggestions.domain.SuggestionRepository
import org.skepsun.kototoro.suggestions.ui.SuggestionsWorker
import org.skepsun.kototoro.tracker.domain.TrackingRepository
import org.skepsun.kototoro.tracker.domain.model.ContentTracking
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject

@Immutable
data class PureLocalHeroEntry(
    val content: Content,
    val progress: Float?,
    val newChapters: Int,
    val resumable: Boolean,
    val isRecommendation: Boolean = false,
    val recommendationReason: String? = null,
)

@Immutable
data class PureLocalUpdateItem(
    val content: Content,
    val newChapters: Int,
)

@Immutable
data class PureLocalHistoryItem(
    val content: Content,
    val progress: Float?,
    val newChapters: Int,
)

@Immutable
data class PureLocalRecommendationItem(
    val content: Content,
    val direction: SuggestionDirection?,
    val reasonText: String?,
)

@Immutable
data class PureLocalBrowseUiState(
    val isInitialized: Boolean = false,
    val hasReadingHistory: Boolean = false,
    val hasFavourites: Boolean = false,
    val hasEnabledOnlineMangaSources: Boolean = false,
    val isRefreshingRecommendations: Boolean = false,
    val heroEntries: List<PureLocalHeroEntry> = emptyList(),
    val updates: List<PureLocalUpdateItem> = emptyList(),
    val continueReading: List<PureLocalHistoryItem> = emptyList(),
    val recommendations: List<PureLocalRecommendationItem> = emptyList(),
    val totalRecommendationsCount: Int = 0,
)

/**
 * Manga-only local home state for Kototoro Pure's `本地推荐` Browse view.
 *
 * Mirrors iOS `LocalHomeView.swift` using Kototoro's real on-device recommendation engine
 * ([SuggestionRepository] + [SuggestionsWorker]) alongside local manga history and tracked updates,
 * strictly excluding already-favorited manga and non-manga/non-JAR-Mihon sources.
 */
@HiltViewModel
class PureLocalBrowseViewModel @Inject constructor(
    historyRepository: HistoryRepository,
    trackingRepository: TrackingRepository,
    favouritesRepository: FavouritesRepository,
    suggestionRepository: SuggestionRepository,
    private val suggestionsScheduler: SuggestionsWorker.Scheduler,
    contentSourcesRepository: ContentSourcesRepository,
    settings: AppSettings,
    @ApplicationContext private val context: Context,
) : BaseViewModel() {

    private val reasonStrings = AndroidUiStrings(context)
    private val hasAutoTriggeredSuggestions = AtomicBoolean(false)
    private val isManualRefreshPending = MutableStateFlow(false)
    private val rotationStep = MutableStateFlow(0)

    private val historyFlow = historyRepository
        .observeRecentWithHistory(
            limit = HISTORY_QUERY_LIMIT,
            tabTypes = PureBrowseHomePolicy.allowedLocalContentTypes,
        )
        .distinctUntilChanged()

    private val updatesFlow = trackingRepository
        .observeUpdatedContent(
            limit = UPDATES_QUERY_LIMIT,
            filterOptions = emptySet(),
            contentTypes = PureBrowseHomePolicy.allowedLocalContentTypeNames,
        )
        .distinctUntilChanged()

    private val favouriteIdsFlow = favouritesRepository
        .observeAll(
            order = ListSortOrder.UPDATED,
            filterOptions = emptySet(),
            limit = Int.MAX_VALUE,
        )
        .map { list -> list.mapTo(HashSet(list.size)) { it.id } }
        .distinctUntilChanged()

    private val suggestionsFlow = suggestionRepository
        .observeAll()
        .distinctUntilChanged()

    private val suggestionReasonsFlow = suggestionRepository
        .observeReasons()
        .onStart { emit(emptyMap()) }
        .distinctUntilChanged()

    private val enabledSourcesFlow = contentSourcesRepository
        .observeEnabledSources()

    private val nsfwDisabledFlow = settings
        .observeAsFlow(AppSettings.KEY_DISABLE_NSFW) { isNsfwContentDisabled }
        .onStart { emit(settings.isNsfwContentDisabled) }
        .distinctUntilChanged()

    private val tagBlacklistFlow = settings
        .observeAsFlow(AppSettings.KEY_GLOBAL_TAG_BLACKLIST) { globalTagBlacklist }
        .onStart { emit(settings.globalTagBlacklist) }
        .distinctUntilChanged()

    private val isWorkerRunningFlow = suggestionsScheduler
        .observeIsRunning()
        .onStart { emit(false) }
        .distinctUntilChanged()

    private data class RecordsSnapshot(
        val history: List<ContentWithHistory>,
        val updates: List<ContentTracking>,
        val favouriteIds: Set<Long>,
    )

    private data class SuggestionsSnapshot(
        val suggestions: List<Content>,
        val reasons: Map<Long, Pair<SuggestionDirection, String?>>,
        val enabledOnlineSourceNames: Set<String>,
        val hasEnabledOnlineSources: Boolean,
    )

    private data class PrefsAndRefreshSnapshot(
        val isNsfwDisabled: Boolean,
        val blacklist: GlobalTagBlacklist,
        val isRefreshing: Boolean,
        val rotationStep: Int,
    )

    private val recordsFlow = combine(
        historyFlow,
        updatesFlow,
        favouriteIdsFlow,
    ) { history, updates, favouriteIds ->
        RecordsSnapshot(
            history = history,
            updates = updates,
            favouriteIds = favouriteIds,
        )
    }

    private val suggestionsDataFlow = combine(
        suggestionsFlow,
        suggestionReasonsFlow,
        enabledSourcesFlow,
        nsfwDisabledFlow,
    ) { suggestions, reasons, enabledSources, isNsfwDisabled ->
        val onlineMangaSources = enabledSources
            .asSequence()
            .map { it.mangaSource }
            .filter { source ->
                PureBrowseHomePolicy.isAllowedPureSuggestionSource(source) &&
                    (!isNsfwDisabled || !source.isNsfw())
            }
            .mapTo(HashSet()) { it.name }
        SuggestionsSnapshot(
            suggestions = suggestions,
            reasons = reasons,
            enabledOnlineSourceNames = onlineMangaSources,
            hasEnabledOnlineSources = onlineMangaSources.isNotEmpty(),
        )
    }

    private val prefsAndRefreshFlow = combine(
        nsfwDisabledFlow,
        tagBlacklistFlow,
        isWorkerRunningFlow,
        isManualRefreshPending,
        rotationStep,
    ) { isNsfwDisabled, blacklistTags, isWorkerRunning, isManualPending, step ->
        PrefsAndRefreshSnapshot(
            isNsfwDisabled = isNsfwDisabled,
            blacklist = GlobalTagBlacklist(blacklistTags),
            isRefreshing = isWorkerRunning || isManualPending,
            rotationStep = step,
        )
    }

    val uiState: StateFlow<PureLocalBrowseUiState> = combine(
        recordsFlow,
        suggestionsDataFlow,
        prefsAndRefreshFlow,
    ) { records, suggestionsData, prefs ->
        buildState(
            records = records,
            suggestionsData = suggestionsData,
            prefs = prefs,
        )
    }
        .onEach { state ->
            if (
                PureBrowseHomePolicy.shouldAutoTriggerSuggestions(
                    isInitialized = state.isInitialized,
                    alreadyAutoTriggered = hasAutoTriggeredSuggestions.get(),
                    suggestionsEmpty = state.totalRecommendationsCount == 0,
                    isWorkerRunning = state.isRefreshingRecommendations,
                    hasEnabledOnlineMangaSources = state.hasEnabledOnlineMangaSources,
                    hasLibrarySignal = state.hasReadingHistory || state.hasFavourites,
                ) && hasAutoTriggeredSuggestions.compareAndSet(false, true)
            ) {
                triggerSuggestionsRefresh(advanceRotation = false)
            }
        }
        .flowOn(Dispatchers.Default)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = PureLocalBrowseUiState(),
        )

    fun refreshRecommendations() {
        triggerSuggestionsRefresh(advanceRotation = true)
    }

    private fun triggerSuggestionsRefresh(advanceRotation: Boolean) {
        if (advanceRotation) {
            rotationStep.value += 1
        }
        viewModelScope.launch(Dispatchers.Default) {
            isManualRefreshPending.value = true
            try {
                suggestionsScheduler.startNow()
            } finally {
                isManualRefreshPending.value = false
            }
        }
    }

    private fun buildState(
        records: RecordsSnapshot,
        suggestionsData: SuggestionsSnapshot,
        prefs: PrefsAndRefreshSnapshot,
    ): PureLocalBrowseUiState {
        fun admitsLocal(content: Content): Boolean {
            if (!PureBrowseHomePolicy.isAllowedLocalManga(content)) return false
            if (prefs.isNsfwDisabled && content.isNsfw()) return false
            if (content in prefs.blacklist) return false
            return true
        }

        val mangaHistory = records.history
            .filter { admitsLocal(it.manga) }
            .distinctBy { it.manga.id }
        val mangaUpdates = records.updates
            .filter { it.newChapters > 0 && admitsLocal(it.manga) }
            .distinctBy { it.manga.id }

        val updatesById = mangaUpdates.associateBy { it.manga.id }
        val historyItems = mangaHistory
            .take(CONTINUE_READING_LIMIT)
            .map { item ->
                val progress = item.history.percent.takeIf { it >= 0f }?.coerceIn(0f, 1f)
                PureLocalHistoryItem(
                    content = item.manga,
                    progress = progress,
                    newChapters = updatesById[item.manga.id]?.newChapters ?: 0,
                )
            }
        val updateItems = mangaUpdates
            .take(UPDATES_DISPLAY_LIMIT)
            .map { tracking ->
                PureLocalUpdateItem(
                    content = tracking.manga,
                    newChapters = tracking.newChapters,
                )
            }

        val enabledSourceFilter = suggestionsData.enabledOnlineSourceNames
            .takeIf { suggestionsData.hasEnabledOnlineSources }
        val filteredSuggestions = PureBrowseHomePolicy.filterPureRecommendations(
            suggestions = suggestionsData.suggestions,
            favouriteIds = records.favouriteIds,
            enabledOnlineSourceNames = enabledSourceFilter,
            isNsfwDisabled = prefs.isNsfwDisabled,
            blacklist = prefs.blacklist,
        )

        val language = context.resources.configuration.locales[0].language
        val allRecommendationItems = filteredSuggestions.map { content ->
            val reasonEntry = suggestionsData.reasons[content.id]
            val direction = reasonEntry?.first
            val reasonText = reasonEntry?.let { (dir, key) ->
                suggestionReasonText(reasonStrings, dir, key, language)
            }
            PureLocalRecommendationItem(
                content = content,
                direction = direction,
                reasonText = reasonText,
            )
        }
        val displayedRecommendations = PureBrowseHomePolicy.rotateSuggestionsWindow(
            items = allRecommendationItems,
            rotationStep = prefs.rotationStep,
            limit = RECOMMENDATIONS_DISPLAY_LIMIT,
        )

        val historyIds = mangaHistory.mapTo(HashSet(mangaHistory.size)) { it.manga.id }
        val heroEntries = buildPureLocalHeroEntries(
            history = mangaHistory,
            updates = mangaUpdates,
            recommendations = displayedRecommendations,
            favouriteIds = records.favouriteIds,
            historyIds = historyIds,
        )

        return PureLocalBrowseUiState(
            isInitialized = true,
            hasReadingHistory = mangaHistory.isNotEmpty(),
            hasFavourites = records.favouriteIds.isNotEmpty(),
            hasEnabledOnlineMangaSources = suggestionsData.hasEnabledOnlineSources,
            isRefreshingRecommendations = prefs.isRefreshing,
            heroEntries = heroEntries,
            updates = updateItems,
            continueReading = historyItems,
            recommendations = displayedRecommendations,
            totalRecommendationsCount = allRecommendationItems.size,
        )
    }

    private companion object {
        const val HISTORY_QUERY_LIMIT = 32
        const val UPDATES_QUERY_LIMIT = 32
        const val CONTINUE_READING_LIMIT = 15
        const val UPDATES_DISPLAY_LIMIT = 14
        const val RECOMMENDATIONS_DISPLAY_LIMIT = 18
    }
}

private const val PURE_LOCAL_FINISHED_PROGRESS = 0.995f

internal fun buildPureLocalHeroEntries(
    history: List<ContentWithHistory>,
    updates: List<ContentTracking>,
    recommendations: List<PureLocalRecommendationItem>,
    favouriteIds: Set<Long>,
    historyIds: Set<Long>,
    limit: Int = PureBrowseHomePolicy.HERO_CAROUSEL_LIMIT,
): List<PureLocalHeroEntry> {
    val updatesById = updates.associateBy { it.manga.id }
    val historyById = history.associateBy { it.manga.id }

    val updateCandidates = updates.map { tracking ->
        val hist = historyById[tracking.manga.id]
        val progress = hist?.history?.percent?.takeIf { it >= 0f }?.coerceIn(0f, 1f)
        PureLocalHeroEntry(
            content = tracking.manga,
            progress = progress,
            newChapters = tracking.newChapters,
            resumable = hist != null,
            isRecommendation = false,
        )
    }

    val continueCandidates = history
        .map { item ->
            val progress = item.history.percent.takeIf { it >= 0f }?.coerceIn(0f, 1f)
            val newCh = updatesById[item.manga.id]?.newChapters ?: 0
            PureLocalHeroEntry(
                content = item.manga,
                progress = progress,
                newChapters = newCh,
                resumable = true,
                isRecommendation = false,
            )
        }
        .filter { it.newChapters > 0 || (it.progress ?: 0f) < PURE_LOCAL_FINISHED_PROGRESS }

    val recommendationCandidates = recommendations
        .asSequence()
        .filter { item ->
            item.content.id !in favouriteIds && item.content.id !in historyIds
        }
        .map { item ->
            PureLocalHeroEntry(
                content = item.content,
                progress = null,
                newChapters = 0,
                resumable = false,
                isRecommendation = true,
                recommendationReason = item.reasonText,
            )
        }
        .toList()

    return PureBrowseHomePolicy.buildRoundRobinHeroItems(
        lists = listOf(updateCandidates, continueCandidates, recommendationCandidates),
        limit = limit,
        keySelector = { it.content.id },
    )
}
