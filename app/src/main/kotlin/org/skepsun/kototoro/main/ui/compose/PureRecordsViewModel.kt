package org.skepsun.kototoro.main.ui.compose

import androidx.compose.runtime.Immutable
import androidx.core.net.toUri
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import org.skepsun.kototoro.bookmarks.domain.Bookmark
import org.skepsun.kototoro.bookmarks.domain.BookmarksRepository
import org.skepsun.kototoro.core.model.isNsfw
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.observeAsFlow
import org.skepsun.kototoro.core.ui.BaseViewModel
import org.skepsun.kototoro.explore.domain.PureBrowseHomePolicy
import org.skepsun.kototoro.history.data.HistoryRepository
import org.skepsun.kototoro.history.domain.model.ContentWithHistory
import org.skepsun.kototoro.local.data.LocalMangaRepository
import org.skepsun.kototoro.local.data.index.LocalContentIndex
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.SortOrder
import org.skepsun.kototoro.stats.data.StatsRepository
import org.skepsun.kototoro.stats.domain.StatsContentKind
import org.skepsun.kototoro.stats.domain.StatsDashboard
import org.skepsun.kototoro.tracker.domain.TrackingRepository
import org.skepsun.kototoro.tracker.domain.model.ContentTracking
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject

@Immutable
internal data class PureRecordsDownloadRecord(
    val content: Content,
    val timestampMs: Long,
    val sizeBytes: Long?,
)

@Immutable
internal data class PureRecordsUiState(
    val isLoading: Boolean = true,
    val selectedRange: PureRecordsRange = PureRecordsRange.WEEK,
    val selectedFilter: PureRecordsFilter = PureRecordsFilter.ALL,
    val selectedDate: LocalDate? = null,
    val totalDurationMs: Long = 0L,
    val totalPagesRead: Int = 0,
    val activeDays: Int = 0,
    val workCount: Int = 0,
    val readingWorkCount: Int = 0,
    val updatedWorkCount: Int = 0,
    val rangeUpdateChapterCount: Int = 0,
    val bookmarkCount: Int = 0,
    val bookmarkWorkCount: Int = 0,
    val downloadWorkCount: Int = 0,
    val downloadTotalBytes: Long = 0L,
    val dailyBars: List<PureRecordsDailyBar> = emptyList(),
    val unreadUpdateCount: Int = 0,
    val groupedTimeline: List<PureRecordsDateGroup> = emptyList(),
    val dualColumnTimeline: List<PureRecordsDualColumnGroup> = emptyList(),
    val totalMangaTimelineCount: Int = 0,
)

/**
 * Manga-only unified Records ViewModel for Kototoro Pure (`记录` tab).
 *
 * Reuses real local repositories ([StatsRepository], [HistoryRepository], [BookmarksRepository],
 * [TrackingRepository], and [LocalMangaRepository]) without fabricating placeholder data.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
internal class PureRecordsViewModel @Inject constructor(
    private val statsRepository: StatsRepository,
    historyRepository: HistoryRepository,
    bookmarksRepository: BookmarksRepository,
    trackingRepository: TrackingRepository,
    private val localMangaRepository: LocalMangaRepository,
    localContentIndex: LocalContentIndex,
    settings: AppSettings,
) : BaseViewModel() {

    private val _selectedRange = MutableStateFlow(PureRecordsRange.WEEK)
    val selectedRange: StateFlow<PureRecordsRange> = _selectedRange.asStateFlow()

    private val _selectedFilter = MutableStateFlow(PureRecordsFilter.ALL)
    val selectedFilter: StateFlow<PureRecordsFilter> = _selectedFilter.asStateFlow()

    private val _selectedDate = MutableStateFlow<LocalDate?>(null)
    val selectedDate: StateFlow<LocalDate?> = _selectedDate.asStateFlow()

    private val statsFlow = _selectedRange
        .flatMapLatest { range ->
            statsRepository.observeDashboard(
                period = range.statsPeriod,
                categories = emptySet(),
                kind = StatsContentKind.MANGA,
            )
        }
        .catch { emit(StatsDashboard()) }
        .onStart { emit(StatsDashboard()) }
        .distinctUntilChanged()

    private val historyFlow = historyRepository
        .observeRecentWithHistory(
            limit = HISTORY_LIMIT,
            tabTypes = PureBrowseHomePolicy.allowedLocalContentTypes,
        )
        .catch { emit(emptyList()) }
        .onStart { emit(emptyList()) }
        .distinctUntilChanged()

    private val bookmarksFlow = bookmarksRepository
        .observeBookmarks()
        .catch { emit(emptyMap()) }
        .onStart { emit(emptyMap()) }
        .distinctUntilChanged()

    private val updatesFlow = trackingRepository
        .observeUpdatedContent(
            limit = UPDATES_LIMIT,
            filterOptions = emptySet(),
            contentTypes = PureBrowseHomePolicy.allowedLocalContentTypeNames,
        )
        .catch { emit(emptyList()) }
        .onStart { emit(emptyList()) }
        .distinctUntilChanged()

    private val downloadsFlow = localContentIndex
        .observeChanges()
        .onStart { emit(Unit) }
        .mapLatest { loadLocalMangaDownloads() }
        .flowOn(Dispatchers.IO)
        .catch { emit(emptyList()) }
        .onStart { emit(emptyList()) }
        .distinctUntilChanged()

    private val nsfwDisabledFlow = settings
        .observeAsFlow(AppSettings.KEY_DISABLE_NSFW) { isNsfwContentDisabled }
        .onStart { emit(settings.isNsfwContentDisabled) }
        .distinctUntilChanged()

    private data class RecordsInputs(
        val stats: StatsDashboard,
        val history: List<ContentWithHistory>,
        val bookmarks: Map<Content, List<Bookmark>>,
        val updates: List<ContentTracking>,
        val downloads: List<PureRecordsDownloadRecord>,
        val isNsfwDisabled: Boolean,
        val range: PureRecordsRange,
        val filter: PureRecordsFilter,
        val selectedDate: LocalDate?,
    )

    private val sourcesCombinedFlow = combine(
        historyFlow,
        bookmarksFlow,
        updatesFlow,
        downloadsFlow,
        nsfwDisabledFlow,
    ) { history, bookmarks, updates, downloads, isNsfwDisabled ->
        SourceBundle(history, bookmarks, updates, downloads, isNsfwDisabled)
    }

    private data class SourceBundle(
        val history: List<ContentWithHistory>,
        val bookmarks: Map<Content, List<Bookmark>>,
        val updates: List<ContentTracking>,
        val downloads: List<PureRecordsDownloadRecord>,
        val isNsfwDisabled: Boolean,
    )

    val uiState: StateFlow<PureRecordsUiState> = combine(
        statsFlow,
        sourcesCombinedFlow,
        _selectedRange,
        _selectedFilter,
        _selectedDate,
    ) { stats, bundle, range, filter, selectedDate ->
        buildUiState(
            RecordsInputs(
                stats = stats,
                history = bundle.history,
                bookmarks = bundle.bookmarks,
                updates = bundle.updates,
                downloads = bundle.downloads,
                isNsfwDisabled = bundle.isNsfwDisabled,
                range = range,
                filter = filter,
                selectedDate = selectedDate,
            ),
        )
    }
        .flowOn(Dispatchers.Default)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = PureRecordsUiState(),
        )

    fun selectRange(range: PureRecordsRange) {
        _selectedRange.value = range
        _selectedDate.value = null
    }

    fun selectFilter(filter: PureRecordsFilter) {
        _selectedFilter.value = filter
        _selectedDate.value = null
    }

    fun toggleSelectedDate(date: LocalDate) {
        _selectedDate.value = if (_selectedDate.value == date) null else date
    }

    fun clearSelectedDate() {
        _selectedDate.value = null
    }

    private suspend fun loadLocalMangaDownloads(): List<PureRecordsDownloadRecord> {
        val contents = runCatching {
            localMangaRepository.getAll(order = SortOrder.NEWEST, filter = null)
        }.getOrDefault(emptyList())
        return contents
            .asSequence()
            .filter(PureRecordsPolicy::isMangaRecord)
            .take(DOWNLOADS_LIMIT)
            .map { content ->
                val (timestampMs, sizeBytes) = resolveLocalFileMetadata(content)
                PureRecordsDownloadRecord(
                    content = content,
                    timestampMs = timestampMs,
                    sizeBytes = sizeBytes,
                )
            }
            .toList()
    }

    private fun resolveLocalFileMetadata(content: Content): Pair<Long, Long?> = runCatching {
        val uri = content.url.toUri()
        if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
            val file = File(uri.path!!)
            if (file.exists()) {
                val modified = file.lastModified().coerceAtLeast(0L)
                val size = if (file.isFile) {
                    file.length().takeIf { it > 0L }
                } else {
                    file.listFiles()?.sumOf { child ->
                        if (child.isFile) child.length().coerceAtLeast(0L) else 0L
                    }?.takeIf { it > 0L }
                }
                return@runCatching modified to size
            }
        }
        0L to null
    }.getOrDefault(0L to null)

    private fun buildUiState(inputs: RecordsInputs): PureRecordsUiState {
        val nowMs = System.currentTimeMillis()
        val zoneId = ZoneId.systemDefault()
        val today = LocalDate.now(zoneId)

        fun admits(content: Content): Boolean {
            if (!PureRecordsPolicy.isMangaRecord(content)) return false
            if (inputs.isNsfwDisabled && content.isNsfw()) return false
            return true
        }

        val mangaUpdates = inputs.updates.filter { it.newChapters > 0 && admits(it.manga) }
        val unreadUpdateCount = mangaUpdates.sumOf { it.newChapters.coerceAtLeast(0) }

        val allItems = buildList {
            for (entry in inputs.history) {
                if (!admits(entry.manga)) continue
                val progress = entry.history.percent.takeIf { it.isFinite() && it >= 0f }?.coerceIn(0f, 1f)
                val timestamp = entry.history.updatedAt.toEpochMilli().coerceAtLeast(0L)
                val subtitle = buildString {
                    append(entry.manga.source.name)
                    if (entry.history.page >= 0) {
                        append(" · P")
                        append(entry.history.page + 1)
                    }
                    if (progress != null) {
                        append(" · ")
                        append((progress * 100f).toInt())
                        append('%')
                    }
                }
                add(
                    PureRecordsTimelineItem(
                        id = "history_${entry.manga.id}_$timestamp",
                        kind = PureRecordsTimelineKind.HISTORY,
                        content = entry.manga,
                        timestampMs = timestamp,
                        subtitle = subtitle,
                        progress = progress,
                    ),
                )
            }

            for ((content, bookmarks) in inputs.bookmarks) {
                if (!admits(content)) continue
                for (bookmark in bookmarks) {
                    val progress = bookmark.percent.takeIf { it.isFinite() && it >= 0f }?.coerceIn(0f, 1f)
                    val timestamp = bookmark.createdAt.toEpochMilli().coerceAtLeast(0L)
                    val chapterPart = bookmark.chapterTitle?.takeIf { it.isNotBlank() }
                    val pagePart = "P${bookmark.page + 1}"
                    val percentPart = progress?.let { "${(it * 100f).toInt()}%" }
                    val subtitle = listOfNotNull(chapterPart, pagePart, percentPart).joinToString(" · ")
                    add(
                        PureRecordsTimelineItem(
                            id = "bookmark_${content.id}_${bookmark.pageId}",
                            kind = PureRecordsTimelineKind.BOOKMARK,
                            content = content,
                            timestampMs = timestamp,
                            subtitle = subtitle,
                            progress = progress,
                            bookmark = bookmark,
                        ),
                    )
                }
            }

            for (tracking in mangaUpdates) {
                val timestamp = (tracking.lastChapterDate ?: tracking.lastCheck)?.toEpochMilli() ?: 0L
                add(
                    PureRecordsTimelineItem(
                        id = "update_${tracking.manga.id}_$timestamp",
                        kind = PureRecordsTimelineKind.UPDATE,
                        content = tracking.manga,
                        timestampMs = timestamp,
                        subtitle = tracking.manga.source.name,
                        newChapters = tracking.newChapters,
                    ),
                )
            }

            for (download in inputs.downloads) {
                if (!admits(download.content)) continue
                val sizeLabel = download.sizeBytes?.let(PureRecordsPolicy::formatByteSize)
                add(
                    PureRecordsTimelineItem(
                        id = "download_${download.content.id}",
                        kind = PureRecordsTimelineKind.DOWNLOAD,
                        content = download.content,
                        timestampMs = download.timestampMs,
                        subtitle = sizeLabel ?: download.content.source.name,
                        sizeBytes = download.sizeBytes,
                    ),
                )
            }
        }

        val windowStart = PureRecordsPolicy.windowStartMs(inputs.range, nowMs, zoneId)
        val rangeScopedItems = if (inputs.range == PureRecordsRange.ALL) {
            allItems
        } else {
            allItems.filter { it.timestampMs >= windowStart }
        }
        val readingWorkCount = rangeScopedItems
            .asSequence()
            .filter { it.kind == PureRecordsTimelineKind.HISTORY }
            .map { it.content.id }
            .distinct()
            .count()
        val rangeUpdates = rangeScopedItems.filter { it.kind == PureRecordsTimelineKind.UPDATE }
        val updatedWorkCount = rangeUpdates.map { it.content.id }.distinct().count()
        val rangeUpdateChapterCount = rangeUpdates.sumOf { it.newChapters.coerceAtLeast(0) }
        val rangeBookmarks = rangeScopedItems.filter { it.kind == PureRecordsTimelineKind.BOOKMARK }
        val bookmarkCount = rangeBookmarks.size
        val bookmarkWorkCount = rangeBookmarks.map { it.content.id }.distinct().count()
        val rangeDownloads = rangeScopedItems.filter { it.kind == PureRecordsTimelineKind.DOWNLOAD }
        val downloadWorkCount = rangeDownloads.map { it.content.id }.distinct().count()
        val downloadTotalBytes = rangeDownloads.sumOf { (it.sizeBytes ?: 0L).coerceAtLeast(0L) }

        val dateFilteredItems = PureRecordsPolicy.filterBySelectedDate(
            items = allItems,
            selectedDate = inputs.selectedDate,
            zoneId = zoneId,
        )
        val grouped = PureRecordsPolicy.filterAndGroupTimeline(
            items = dateFilteredItems,
            filter = inputs.filter,
            range = inputs.range,
            nowMs = nowMs,
            zoneId = zoneId,
        )
        val dualColumnGroups = PureRecordsPolicy.toDualColumnGroups(grouped)

        val mangaStatsRecords = inputs.stats.records.filter { record ->
            val manga = record.manga
            manga == null || admits(manga)
        }
        val totalPagesRead = mangaStatsRecords.sumOf { it.units.coerceAtLeast(0) }
        val dailyBars = PureRecordsPolicy.buildDailyActivityBars(
            dailyActivity = inputs.stats.dailyActivity,
            range = inputs.range,
            today = today,
        )

        return PureRecordsUiState(
            isLoading = false,
            selectedRange = inputs.range,
            selectedFilter = inputs.filter,
            selectedDate = inputs.selectedDate,
            totalDurationMs = inputs.stats.totalDuration.coerceAtLeast(0L),
            totalPagesRead = totalPagesRead,
            activeDays = inputs.stats.activeDays.coerceAtLeast(0),
            workCount = mangaStatsRecords.size,
            readingWorkCount = maxOf(readingWorkCount, mangaStatsRecords.size),
            updatedWorkCount = updatedWorkCount,
            rangeUpdateChapterCount = rangeUpdateChapterCount,
            bookmarkCount = bookmarkCount,
            bookmarkWorkCount = bookmarkWorkCount,
            downloadWorkCount = downloadWorkCount,
            downloadTotalBytes = downloadTotalBytes,
            dailyBars = dailyBars,
            unreadUpdateCount = unreadUpdateCount,
            groupedTimeline = grouped,
            dualColumnTimeline = dualColumnGroups,
            totalMangaTimelineCount = allItems.size,
        )
    }

    private companion object {
        const val HISTORY_LIMIT = 80
        const val UPDATES_LIMIT = 60
        const val DOWNLOADS_LIMIT = 80
    }
}
