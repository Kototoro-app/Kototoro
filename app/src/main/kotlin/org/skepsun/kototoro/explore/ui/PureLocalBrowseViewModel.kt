package org.skepsun.kototoro.explore.ui

import androidx.compose.runtime.Immutable
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import org.skepsun.kototoro.core.model.GlobalTagBlacklist
import org.skepsun.kototoro.core.model.isNsfw
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.observeAsFlow
import org.skepsun.kototoro.core.ui.BaseViewModel
import org.skepsun.kototoro.explore.domain.PureBrowseHomePolicy
import org.skepsun.kototoro.favourites.domain.FavouritesRepository
import org.skepsun.kototoro.history.data.HistoryRepository
import org.skepsun.kototoro.history.domain.model.ContentWithHistory
import org.skepsun.kototoro.list.domain.ListSortOrder
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.tracker.domain.TrackingRepository
import org.skepsun.kototoro.tracker.domain.model.ContentTracking
import javax.inject.Inject

@Immutable
data class PureLocalHeroEntry(
    val content: Content,
    val progress: Float?,
    val newChapters: Int,
    val resumable: Boolean,
    val isLibraryPick: Boolean = false,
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
data class PureLocalBrowseUiState(
    val isInitialized: Boolean = false,
    val hasReadingHistory: Boolean = false,
    val heroEntries: List<PureLocalHeroEntry> = emptyList(),
    val updates: List<PureLocalUpdateItem> = emptyList(),
    val continueReading: List<PureLocalHistoryItem> = emptyList(),
    val libraryPicks: List<Content> = emptyList(),
)

/**
 * Manga-only local recommendation state for Kototoro Pure's `本地推荐` Browse view.
 *
 * Mirrors iOS `LocalHomeView.swift` using strictly local manga history, tracked chapter updates,
 * and favourite manga (with tag-affinity ranking), without re-enabling background suggestions.
 */
@HiltViewModel
class PureLocalBrowseViewModel @Inject constructor(
    historyRepository: HistoryRepository,
    trackingRepository: TrackingRepository,
    favouritesRepository: FavouritesRepository,
    settings: AppSettings,
) : BaseViewModel() {

    private val historyFlow = historyRepository
        .observeRecentWithHistory(
            limit = HISTORY_QUERY_LIMIT,
            tabTypes = PureBrowseHomePolicy.allowedLocalContentTypes,
        )
        .onStart { emit(emptyList()) }
        .distinctUntilChanged()

    private val updatesFlow = trackingRepository
        .observeUpdatedContent(
            limit = UPDATES_QUERY_LIMIT,
            filterOptions = emptySet(),
            contentTypes = PureBrowseHomePolicy.allowedLocalContentTypeNames,
        )
        .onStart { emit(emptyList()) }
        .distinctUntilChanged()

    private val favouritesFlow = favouritesRepository
        .observeAll(
            order = ListSortOrder.UPDATED,
            filterOptions = emptySet(),
            limit = FAVOURITES_QUERY_LIMIT,
        )
        .onStart { emit(emptyList()) }
        .distinctUntilChanged()

    private val nsfwDisabledFlow = settings
        .observeAsFlow(AppSettings.KEY_TRACKER_NO_NSFW) { isNsfwContentDisabled }
        .onStart { emit(settings.isNsfwContentDisabled) }
        .distinctUntilChanged()

    private val tagBlacklistFlow = settings
        .observeAsFlow(AppSettings.KEY_GLOBAL_TAG_BLACKLIST) { globalTagBlacklist }
        .onStart { emit(settings.globalTagBlacklist) }
        .distinctUntilChanged()

    val uiState: StateFlow<PureLocalBrowseUiState> = combine(
        historyFlow,
        updatesFlow,
        favouritesFlow,
        nsfwDisabledFlow,
        tagBlacklistFlow,
    ) { rawHistory, rawUpdates, rawFavourites, isNsfwDisabled, blacklistTags ->
        buildState(
            rawHistory = rawHistory,
            rawUpdates = rawUpdates,
            rawFavourites = rawFavourites,
            isNsfwDisabled = isNsfwDisabled,
            blacklist = GlobalTagBlacklist(blacklistTags),
        )
    }
        .flowOn(Dispatchers.Default)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = PureLocalBrowseUiState(),
        )

    private fun buildState(
        rawHistory: List<ContentWithHistory>,
        rawUpdates: List<ContentTracking>,
        rawFavourites: List<Content>,
        isNsfwDisabled: Boolean,
        blacklist: GlobalTagBlacklist,
    ): PureLocalBrowseUiState {
        fun admits(content: Content): Boolean {
            if (!PureBrowseHomePolicy.isAllowedLocalManga(content)) return false
            if (isNsfwDisabled && content.isNsfw()) return false
            if (content in blacklist) return false
            return true
        }

        val mangaHistory = rawHistory
            .filter { admits(it.manga) }
            .distinctBy { it.manga.id }
        val mangaUpdates = rawUpdates
            .filter { it.newChapters > 0 && admits(it.manga) }
            .distinctBy { it.manga.id }
        val mangaFavourites = rawFavourites
            .filter(::admits)
            .distinctBy { it.id }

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

        val libraryPicks = PureBrowseHomePolicy.rankLocalLibraryPicks(
            favourites = mangaFavourites,
            recentHistory = mangaHistory.map { it.manga },
            limit = LIBRARY_PICKS_LIMIT,
        )

        val heroEntries = buildHeroEntries(
            history = mangaHistory,
            updates = mangaUpdates,
            libraryPicks = libraryPicks,
        )

        return PureLocalBrowseUiState(
            isInitialized = true,
            hasReadingHistory = mangaHistory.isNotEmpty(),
            heroEntries = heroEntries,
            updates = updateItems,
            continueReading = historyItems,
            libraryPicks = libraryPicks,
        )
    }

    private fun buildHeroEntries(
        history: List<ContentWithHistory>,
        updates: List<ContentTracking>,
        libraryPicks: List<Content>,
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
                isLibraryPick = false,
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
                    isLibraryPick = false,
                )
            }
            .filter { it.newChapters > 0 || (it.progress ?: 0f) < FINISHED_PROGRESS }

        val pickCandidates = libraryPicks.map { content ->
            val hist = historyById[content.id]
            val progress = hist?.history?.percent?.takeIf { it >= 0f }?.coerceIn(0f, 1f)
            PureLocalHeroEntry(
                content = content,
                progress = progress,
                newChapters = updatesById[content.id]?.newChapters ?: 0,
                resumable = hist != null,
                isLibraryPick = hist == null,
            )
        }

        return PureBrowseHomePolicy.buildRoundRobinHeroItems(
            lists = listOf(updateCandidates, continueCandidates, pickCandidates),
            limit = PureBrowseHomePolicy.HERO_CAROUSEL_LIMIT,
            keySelector = { it.content.id },
        )
    }

    private companion object {
        const val HISTORY_QUERY_LIMIT = 32
        const val UPDATES_QUERY_LIMIT = 32
        const val FAVOURITES_QUERY_LIMIT = 48
        const val CONTINUE_READING_LIMIT = 15
        const val UPDATES_DISPLAY_LIMIT = 14
        const val LIBRARY_PICKS_LIMIT = 18
        const val FINISHED_PROGRESS = 0.995f
    }
}
