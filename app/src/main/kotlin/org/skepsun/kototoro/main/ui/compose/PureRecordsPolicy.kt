package org.skepsun.kototoro.main.ui.compose

import androidx.annotation.StringRes
import org.skepsun.kototoro.R
import org.skepsun.kototoro.bookmarks.domain.Bookmark
import org.skepsun.kototoro.core.prefs.ListMode
import org.skepsun.kototoro.explore.domain.PureBrowseHomePolicy
import org.skepsun.kototoro.list.ui.ListDisplaySection
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.stats.domain.StatsDailyActivity
import org.skepsun.kototoro.stats.domain.StatsPeriod
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.max

internal enum class PureRecordsFilter(@StringRes val labelRes: Int) {
    ALL(R.string.pure_records_filter_all),
    HISTORY(R.string.pure_records_filter_history),
    BOOKMARKS(R.string.pure_records_filter_bookmarks),
    UPDATES(R.string.pure_records_filter_updates),
    DOWNLOADS(R.string.pure_records_filter_downloads),
}

internal enum class PureRecordsRange(
    @StringRes val labelRes: Int,
    val statsPeriod: StatsPeriod,
    val daySpan: Int,
) {
    WEEK(R.string.pure_records_range_week, StatsPeriod.WEEK, 7),
    MONTH(R.string.pure_records_range_month, StatsPeriod.MONTH, 30),
    ALL(R.string.pure_records_range_all, StatsPeriod.ALL, 14),
}

internal enum class PureRecordsTimelineKind(@StringRes val badgeRes: Int) {
    HISTORY(R.string.pure_records_filter_history),
    BOOKMARK(R.string.pure_records_filter_bookmarks),
    UPDATE(R.string.pure_records_filter_updates),
    DOWNLOAD(R.string.pure_records_filter_downloads),
}

internal enum class PureRecordsDateBucket(@StringRes val labelRes: Int) {
    TODAY(R.string.pure_records_date_today),
    YESTERDAY(R.string.pure_records_date_yesterday),
    EARLIER(R.string.pure_records_date_earlier),
}

internal data class PureRecordsTimelineItem(
    val id: String,
    val kind: PureRecordsTimelineKind,
    val content: Content,
    val timestampMs: Long,
    /** Position, size or chapter detail. Never the source: its title is resolved live by the row. */
    val detail: String,
    /** Whether the row leads with the title of [content]'s source. */
    val showsSource: Boolean = false,
    val progress: Float? = null,
    val newChapters: Int = 0,
    val bookmark: Bookmark? = null,
    val sizeBytes: Long? = null,
)

internal enum class PureRecordsTimelineLane {
    ACTIVITY,
    UPDATES,
}

internal data class PureRecordsDateGroup(
    val bucket: PureRecordsDateBucket,
    val items: List<PureRecordsTimelineItem>,
)

internal data class PureRecordsDualColumnGroup(
    val bucket: PureRecordsDateBucket,
    val allItems: List<PureRecordsTimelineItem>,
    val activityLaneItems: List<PureRecordsTimelineItem>,
    val updatesLaneItems: List<PureRecordsTimelineItem>,
)

internal data class PureRecordsUpdateFoldPlan(
    val visibleUpdates: List<PureRecordsTimelineItem>,
    val foldedUpdates: List<PureRecordsTimelineItem>,
    val isFoldable: Boolean,
)

internal data class PureRecordsDailyBar(
    val date: LocalDate,
    val durationMs: Long,
    val fraction: Float,
)

/**
 * Pure Kotlin domain rules for Kototoro Pure's `记录` (Records) page:
 * - Strictly manga-only filtering across stats, history, bookmarks, updates, and downloads.
 * - Shared time-window filtering (`7天 / 30天 / 全部`) aligned with iOS `LibraryRecordsView.swift`.
 * - Unified chronological timeline grouped into `今天 / 昨天 / 更早`.
 * - iOS-aligned dual-column timeline splitting (`历史、书签与下载` on the left lane, `发现更新`
 *   on the right lane) with smart bulk-update folding.
 * - Normalized daily bar chart data derived solely from real `StatsDailyActivity` records.
 */
internal object PureRecordsPolicy {

    const val DEFAULT_MIN_UPDATE_FOLD_LIMIT = 3
    const val ACCESSIBILITY_SINGLE_COLUMN_FONT_SCALE = 1.5f

    /** The records timeline is the detailed list; it stays until the user picks another layout. */
    val DEFAULT_LIST_MODE = ListMode.DETAILED_LIST

    /**
     * Page whose display options a segment uses. The segments stand in for the History, Updated and Local pages;
     * the mixed and bookmark segments share the one of the Feed page, which Pure does not have.
     */
    fun displaySectionOf(filter: PureRecordsFilter): ListDisplaySection = when (filter) {
        PureRecordsFilter.HISTORY -> ListDisplaySection.HISTORY
        PureRecordsFilter.UPDATES -> ListDisplaySection.UPDATED
        PureRecordsFilter.DOWNLOADS -> ListDisplaySection.LOCAL
        PureRecordsFilter.ALL, PureRecordsFilter.BOOKMARKS -> ListDisplaySection.FEED
    }

    fun isMangaRecord(content: Content): Boolean = PureBrowseHomePolicy.isAllowedLocalManga(content)

    fun subtitleOf(sourceTitle: String?, detail: String): String =
        listOfNotNull(sourceTitle, detail).filter { it.isNotBlank() }.joinToString(" · ")

    fun laneOf(kind: PureRecordsTimelineKind): PureRecordsTimelineLane = when (kind) {
        PureRecordsTimelineKind.HISTORY,
        PureRecordsTimelineKind.BOOKMARK,
        PureRecordsTimelineKind.DOWNLOAD,
        -> PureRecordsTimelineLane.ACTIVITY
        PureRecordsTimelineKind.UPDATE -> PureRecordsTimelineLane.UPDATES
    }

    fun shouldUseDualColumnTimeline(
        filter: PureRecordsFilter,
        fontScale: Float = 1.0f,
    ): Boolean = filter == PureRecordsFilter.ALL && fontScale < ACCESSIBILITY_SINGLE_COLUMN_FONT_SCALE

    fun toDualColumnGroups(
        groups: List<PureRecordsDateGroup>,
    ): List<PureRecordsDualColumnGroup> = groups.map { group ->
        val activity = ArrayList<PureRecordsTimelineItem>(group.items.size)
        val updates = ArrayList<PureRecordsTimelineItem>()
        for (item in group.items) {
            if (laneOf(item.kind) == PureRecordsTimelineLane.UPDATES) {
                updates.add(item)
            } else {
                activity.add(item)
            }
        }
        PureRecordsDualColumnGroup(
            bucket = group.bucket,
            allItems = group.items,
            activityLaneItems = activity,
            updatesLaneItems = updates,
        )
    }

    /**
     * Matches iOS `LibraryRecordsView.swift`'s right-lane folding rule:
     * - Keep at least `max(minUpdateFoldLimit, activityCount)` update rows visible so both lanes
     *   end visually together.
     * - Never fold a single leftover update (`updates.size > foldLimit + 1`).
     */
    fun resolveUpdateFoldPlan(
        activityCount: Int,
        updates: List<PureRecordsTimelineItem>,
        isExpanded: Boolean,
        minUpdateFoldLimit: Int = DEFAULT_MIN_UPDATE_FOLD_LIMIT,
    ): PureRecordsUpdateFoldPlan {
        val foldLimit = max(minUpdateFoldLimit.coerceAtLeast(1), activityCount.coerceAtLeast(0))
        val isFoldable = updates.size > foldLimit + 1
        return if (isFoldable && !isExpanded) {
            PureRecordsUpdateFoldPlan(
                visibleUpdates = updates.take(foldLimit),
                foldedUpdates = updates.drop(foldLimit),
                isFoldable = true,
            )
        } else {
            PureRecordsUpdateFoldPlan(
                visibleUpdates = updates,
                foldedUpdates = emptyList(),
                isFoldable = isFoldable,
            )
        }
    }

    fun filterBySelectedDate(
        items: List<PureRecordsTimelineItem>,
        selectedDate: LocalDate?,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): List<PureRecordsTimelineItem> {
        if (selectedDate == null) return items
        return items.filter { item ->
            item.timestampMs > 0L &&
                Instant.ofEpochMilli(item.timestampMs).atZone(zoneId).toLocalDate() == selectedDate
        }
    }

    fun windowStartMs(
        range: PureRecordsRange,
        nowMs: Long,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): Long {
        if (range == PureRecordsRange.ALL) return 0L
        val today = Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalDate()
        val startDate = today.minusDays((range.daySpan - 1).toLong())
        return startDate.atStartOfDay(zoneId).toInstant().toEpochMilli()
    }

    fun matchesFilter(
        kind: PureRecordsTimelineKind,
        filter: PureRecordsFilter,
    ): Boolean = when (filter) {
        PureRecordsFilter.ALL -> true
        PureRecordsFilter.HISTORY -> kind == PureRecordsTimelineKind.HISTORY
        PureRecordsFilter.BOOKMARKS -> kind == PureRecordsTimelineKind.BOOKMARK
        PureRecordsFilter.UPDATES -> kind == PureRecordsTimelineKind.UPDATE
        PureRecordsFilter.DOWNLOADS -> kind == PureRecordsTimelineKind.DOWNLOAD
    }

    fun dateBucketOf(
        timestampMs: Long,
        today: LocalDate,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): PureRecordsDateBucket {
        if (timestampMs <= 0L) return PureRecordsDateBucket.EARLIER
        val itemDate = Instant.ofEpochMilli(timestampMs).atZone(zoneId).toLocalDate()
        return when {
            !itemDate.isBefore(today) -> PureRecordsDateBucket.TODAY
            itemDate == today.minusDays(1) -> PureRecordsDateBucket.YESTERDAY
            else -> PureRecordsDateBucket.EARLIER
        }
    }

    fun filterAndGroupTimeline(
        items: List<PureRecordsTimelineItem>,
        filter: PureRecordsFilter,
        range: PureRecordsRange,
        nowMs: Long,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): List<PureRecordsDateGroup> {
        val windowStart = windowStartMs(range, nowMs, zoneId)
        val today = Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalDate()

        val filtered = items.asSequence()
            .filter { isMangaRecord(it.content) }
            .filter { matchesFilter(it.kind, filter) }
            .filter { item ->
                if (range == PureRecordsRange.ALL) {
                    true
                } else {
                    item.timestampMs >= windowStart
                }
            }
            .sortedWith(
                compareByDescending<PureRecordsTimelineItem> { it.timestampMs }
                    .thenBy { it.kind.ordinal }
                    .thenBy { it.id },
            )
            .toList()

        if (filtered.isEmpty()) return emptyList()

        val grouped = LinkedHashMap<PureRecordsDateBucket, MutableList<PureRecordsTimelineItem>>()
        for (item in filtered) {
            val bucket = dateBucketOf(item.timestampMs, today, zoneId)
            grouped.getOrPut(bucket) { mutableListOf() }.add(item)
        }

        return PureRecordsDateBucket.entries.mapNotNull { bucket ->
            val bucketItems = grouped[bucket].orEmpty()
            if (bucketItems.isEmpty()) null else PureRecordsDateGroup(bucket, bucketItems)
        }
    }

    fun buildDailyActivityBars(
        dailyActivity: List<StatsDailyActivity>,
        range: PureRecordsRange,
        today: LocalDate = LocalDate.now(),
    ): List<PureRecordsDailyBar> {
        val byDate = dailyActivity.associateBy { it.date }
        val barCount = when (range) {
            PureRecordsRange.WEEK -> 7
            PureRecordsRange.MONTH -> 14
            PureRecordsRange.ALL -> 14
        }
        val dates = when (range) {
            PureRecordsRange.WEEK -> (barCount - 1 downTo 0).map { today.minusDays(it.toLong()) }
            PureRecordsRange.MONTH -> {
                // Aggregate 30-day window into 15 two-day or last 14 days? Keep exact last 14 daily
                // bars for crisp visual readability on phones while metrics reflect the full 30-day window.
                (barCount - 1 downTo 0).map { today.minusDays(it.toLong()) }
            }
            PureRecordsRange.ALL -> {
                val activeDates = dailyActivity.map { it.date }.sorted()
                val endDate = maxOf(activeDates.lastOrNull() ?: today, today)
                (barCount - 1 downTo 0).map { endDate.minusDays(it.toLong()) }
            }
        }
        val durations = dates.map { date -> (byDate[date]?.duration ?: 0L).coerceAtLeast(0L) }
        val peak = durations.maxOrNull() ?: 0L
        return dates.mapIndexed { index, date ->
            val duration = durations[index]
            val fraction = if (peak > 0L) (duration.toFloat() / peak.toFloat()).coerceIn(0f, 1f) else 0f
            PureRecordsDailyBar(
                date = date,
                durationMs = duration,
                fraction = fraction,
            )
        }
    }

    fun formatByteSize(bytes: Long): String {
        val safe = max(0L, bytes)
        return when {
            safe >= 1024L * 1024L * 1024L -> String.format("%.1f GB", safe / (1024.0 * 1024.0 * 1024.0))
            safe >= 1024L * 1024L -> String.format("%.1f MB", safe / (1024.0 * 1024.0))
            safe >= 1024L -> String.format("%d KB", safe / 1024L)
            else -> "$safe B"
        }
    }
}
