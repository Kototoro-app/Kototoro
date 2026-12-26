package org.skepsun.kototoro.pure

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.model.LocalMangaSource
import org.skepsun.kototoro.core.prefs.FavoritesTabsPosition
import org.skepsun.kototoro.core.ui.compose.resolvePureTopImmersiveScrimAlpha
import org.skepsun.kototoro.core.ui.edition.UiEditionPolicy
import org.skepsun.kototoro.main.ui.compose.PureRecordsDateBucket
import org.skepsun.kototoro.main.ui.compose.PureRecordsFilter
import org.skepsun.kototoro.main.ui.compose.PureRecordsPolicy
import org.skepsun.kototoro.main.ui.compose.PureRecordsRange
import org.skepsun.kototoro.main.ui.compose.PureRecordsTimelineItem
import org.skepsun.kototoro.main.ui.compose.PureRecordsTimelineKind
import org.skepsun.kototoro.main.ui.compose.PureRecordsTimelineLane
import org.skepsun.kototoro.main.ui.compose.shouldApplyPureBrowseHeroTheme
import org.skepsun.kototoro.main.ui.compose.shouldReserveFavoritesBottomTabsRail
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.stats.domain.StatsDailyActivity
import java.time.LocalDate
import java.time.ZoneOffset

class PureRecordsAndTopBarPolicyTest {

    private fun fakeSource(name: String, type: ContentType): ContentSource = object : ContentSource {
        override val name: String = name
        override val locale: String = "en"
        override val contentType: ContentType = type
    }

    private fun fakeContent(
        id: Long,
        title: String,
        source: ContentSource,
        url: String = "https://example.com/$id",
    ): Content = Content(
        id = id,
        title = title,
        altTitles = emptySet(),
        url = url,
        publicUrl = url,
        rating = -1f,
        contentRating = null,
        coverUrl = null,
        tags = emptySet(),
        state = null,
        authors = emptySet(),
        source = source,
    )

    @Test
    fun `Pure disables Favorites bottom-rail height reservation so Connected ButtonGroup has no blank top gap`() {
        assertFalse(
            shouldReserveFavoritesBottomTabsRail(
                isFavoritesRoute = true,
                useConnectedButtonGroups = UiEditionPolicy.Pure.useConnectedButtonGroups,
                favoritesTabsPosition = FavoritesTabsPosition.BOTTOM_RAIL,
            ),
        )
        assertTrue(
            shouldReserveFavoritesBottomTabsRail(
                isFavoritesRoute = true,
                useConnectedButtonGroups = UiEditionPolicy.Standard.useConnectedButtonGroups,
                favoritesTabsPosition = FavoritesTabsPosition.BOTTOM_RAIL,
            ),
        )
        assertFalse(
            shouldReserveFavoritesBottomTabsRail(
                isFavoritesRoute = true,
                useConnectedButtonGroups = UiEditionPolicy.Standard.useConnectedButtonGroups,
                favoritesTabsPosition = FavoritesTabsPosition.INLINE_RAIL,
            ),
        )
        assertFalse(
            shouldReserveFavoritesBottomTabsRail(
                isFavoritesRoute = false,
                useConnectedButtonGroups = UiEditionPolicy.Standard.useConnectedButtonGroups,
                favoritesTabsPosition = FavoritesTabsPosition.BOTTOM_RAIL,
            ),
        )
    }

    @Test
    fun `Pure top bar transparent immersive policy uses non-opaque gradient and disables backdrop blur`() {
        assertTrue(UiEditionPolicy.Pure.isPureEdition)
        assertTrue(UiEditionPolicy.Pure.disableLiquidGlassBackdrop)

        val atRest = resolvePureTopImmersiveScrimAlpha(0f)
        val scrolled = resolvePureTopImmersiveScrimAlpha(1f)
        assertTrue(atRest > 0f && atRest < 0.6f)
        assertTrue(scrolled > atRest && scrolled < 1f)
    }

    @Test
    fun `Pure records timeline strictly filters out novels and videos and groups manga by Today Yesterday Earlier`() {
        val zone = ZoneOffset.UTC
        val today = LocalDate.of(2026, 12, 25)
        val nowMs = today.atTime(15, 0).toInstant(zone).toEpochMilli()
        val todayMorningMs = today.atTime(9, 30).toInstant(zone).toEpochMilli()
        val yesterdayMs = today.minusDays(1).atTime(20, 0).toInstant(zone).toEpochMilli()
        val threeDaysAgoMs = today.minusDays(3).atTime(12, 0).toInstant(zone).toEpochMilli()
        val fortyDaysAgoMs = today.minusDays(40).atTime(12, 0).toInstant(zone).toEpochMilli()

        val mangaSource = fakeSource("MANGA_TEST", ContentType.MANGA)
        val novelSource = fakeSource("NOVEL_TEST", ContentType.NOVEL)
        val videoSource = fakeSource("VIDEO_TEST", ContentType.VIDEO)

        val mangaA = fakeContent(1L, "Berserk", mangaSource)
        val mangaB = fakeContent(2L, "Vagabond", mangaSource)
        val mangaC = fakeContent(3L, "Vinland Saga", mangaSource)
        val localManga = fakeContent(4L, "Local CBZ", LocalMangaSource, url = "file:///storage/manga/vol1.cbz")
        val novelItem = fakeContent(5L, "Overlord LN", novelSource)
        val videoItem = fakeContent(6L, "Anime Ep 1", videoSource)
        val localEpub = fakeContent(7L, "Local Novel", LocalMangaSource, url = "file:///storage/novel/book.epub")

        val rawItems = listOf(
            PureRecordsTimelineItem("h_today", PureRecordsTimelineKind.HISTORY, mangaA, todayMorningMs, "P12 · 45%"),
            PureRecordsTimelineItem("b_yest", PureRecordsTimelineKind.BOOKMARK, mangaB, yesterdayMs, "Ch 5 · P3"),
            PureRecordsTimelineItem("u_3d", PureRecordsTimelineKind.UPDATE, mangaC, threeDaysAgoMs, "+2", newChapters = 2),
            PureRecordsTimelineItem("d_40d", PureRecordsTimelineKind.DOWNLOAD, localManga, fortyDaysAgoMs, "42.0 MB"),
            PureRecordsTimelineItem("n_today", PureRecordsTimelineKind.HISTORY, novelItem, todayMorningMs, "Ch 1"),
            PureRecordsTimelineItem("v_today", PureRecordsTimelineKind.HISTORY, videoItem, todayMorningMs, "Ep 1"),
            PureRecordsTimelineItem("e_today", PureRecordsTimelineKind.DOWNLOAD, localEpub, todayMorningMs, "1.2 MB"),
        )

        val weekAll = PureRecordsPolicy.filterAndGroupTimeline(
            items = rawItems,
            filter = PureRecordsFilter.ALL,
            range = PureRecordsRange.WEEK,
            nowMs = nowMs,
            zoneId = zone,
        )
        assertEquals(
            listOf(PureRecordsDateBucket.TODAY, PureRecordsDateBucket.YESTERDAY, PureRecordsDateBucket.EARLIER),
            weekAll.map { it.bucket },
        )
        assertEquals(listOf("h_today"), weekAll[0].items.map { it.id })
        assertEquals(listOf("b_yest"), weekAll[1].items.map { it.id })
        assertEquals(listOf("u_3d"), weekAll[2].items.map { it.id })

        val allTimeDownloads = PureRecordsPolicy.filterAndGroupTimeline(
            items = rawItems,
            filter = PureRecordsFilter.DOWNLOADS,
            range = PureRecordsRange.ALL,
            nowMs = nowMs,
            zoneId = zone,
        )
        assertEquals(1, allTimeDownloads.size)
        assertEquals(PureRecordsDateBucket.EARLIER, allTimeDownloads[0].bucket)
        assertEquals(listOf("d_40d"), allTimeDownloads[0].items.map { it.id })
    }

    @Test
    fun `daily activity bar builder produces exact bar counts and normalized fractions`() {
        val today = LocalDate.of(2026, 12, 25)
        val activity = listOf(
            StatsDailyActivity(today.minusDays(2), 30 * 60_000L),
            StatsDailyActivity(today, 60 * 60_000L),
        )

        val weekBars = PureRecordsPolicy.buildDailyActivityBars(activity, PureRecordsRange.WEEK, today)
        assertEquals(7, weekBars.size)
        assertEquals(today.minusDays(6), weekBars.first().date)
        assertEquals(today, weekBars.last().date)
        assertEquals(0.5f, weekBars[4].fraction, 0.0001f)
        assertEquals(1.0f, weekBars[6].fraction, 0.0001f)
        assertEquals(0.0f, weekBars[0].fraction, 0.0001f)

        val emptyBars = PureRecordsPolicy.buildDailyActivityBars(emptyList(), PureRecordsRange.MONTH, today)
        assertEquals(14, emptyBars.size)
        assertTrue(emptyBars.all { it.fraction == 0f && it.durationMs == 0L })
    }

    @Test
    fun `dual-column timeline policy splits reader activity left and updates right matching iOS`() {
        val zone = ZoneOffset.UTC
        val today = LocalDate.of(2026, 12, 25)
        val nowMs = today.atTime(18, 0).toInstant(zone).toEpochMilli()
        val mangaSource = fakeSource("MANGA_TEST", ContentType.MANGA)

        assertEquals(PureRecordsTimelineLane.ACTIVITY, PureRecordsPolicy.laneOf(PureRecordsTimelineKind.HISTORY))
        assertEquals(PureRecordsTimelineLane.ACTIVITY, PureRecordsPolicy.laneOf(PureRecordsTimelineKind.BOOKMARK))
        assertEquals(PureRecordsTimelineLane.ACTIVITY, PureRecordsPolicy.laneOf(PureRecordsTimelineKind.DOWNLOAD))
        assertEquals(PureRecordsTimelineLane.UPDATES, PureRecordsPolicy.laneOf(PureRecordsTimelineKind.UPDATE))

        assertTrue(PureRecordsPolicy.shouldUseDualColumnTimeline(PureRecordsFilter.ALL, fontScale = 1.0f))
        assertFalse(PureRecordsPolicy.shouldUseDualColumnTimeline(PureRecordsFilter.HISTORY, fontScale = 1.0f))
        assertFalse(PureRecordsPolicy.shouldUseDualColumnTimeline(PureRecordsFilter.UPDATES, fontScale = 1.0f))
        assertFalse(PureRecordsPolicy.shouldUseDualColumnTimeline(PureRecordsFilter.ALL, fontScale = 1.6f))

        val items = listOf(
            PureRecordsTimelineItem("h1", PureRecordsTimelineKind.HISTORY, fakeContent(1L, "A", mangaSource), today.atTime(15, 0).toInstant(zone).toEpochMilli(), "P5"),
            PureRecordsTimelineItem("b1", PureRecordsTimelineKind.BOOKMARK, fakeContent(2L, "B", mangaSource), today.atTime(14, 0).toInstant(zone).toEpochMilli(), "Ch 2"),
            PureRecordsTimelineItem("d1", PureRecordsTimelineKind.DOWNLOAD, fakeContent(3L, "C", mangaSource), today.atTime(13, 0).toInstant(zone).toEpochMilli(), "12 MB"),
            PureRecordsTimelineItem("u1", PureRecordsTimelineKind.UPDATE, fakeContent(4L, "D", mangaSource), today.atTime(16, 0).toInstant(zone).toEpochMilli(), "Src", newChapters = 3),
            PureRecordsTimelineItem("u2", PureRecordsTimelineKind.UPDATE, fakeContent(5L, "E", mangaSource), today.atTime(12, 0).toInstant(zone).toEpochMilli(), "Src", newChapters = 1),
        )

        val grouped = PureRecordsPolicy.filterAndGroupTimeline(
            items = items,
            filter = PureRecordsFilter.ALL,
            range = PureRecordsRange.WEEK,
            nowMs = nowMs,
            zoneId = zone,
        )
        val dualGroups = PureRecordsPolicy.toDualColumnGroups(grouped)
        assertEquals(1, dualGroups.size)
        assertEquals(PureRecordsDateBucket.TODAY, dualGroups[0].bucket)
        assertEquals(listOf("h1", "b1", "d1"), dualGroups[0].activityLaneItems.map { it.id })
        assertEquals(listOf("u1", "u2"), dualGroups[0].updatesLaneItems.map { it.id })
    }

    @Test
    fun `right-lane update folding matches iOS balance and minimum-extra-row rules`() {
        val mangaSource = fakeSource("MANGA_TEST", ContentType.MANGA)
        fun makeUpdates(count: Int) = (1..count).map { idx ->
            PureRecordsTimelineItem(
                id = "u$idx",
                kind = PureRecordsTimelineKind.UPDATE,
                content = fakeContent(idx.toLong(), "Manga $idx", mangaSource),
                timestampMs = 1_000_000L - idx * 1_000L,
                subtitle = "Src",
                newChapters = 1,
            )
        }

        // 4 updates with 1 left item -> foldLimit=3, only 1 extra row so NOT foldable (matching iOS)
        val notFoldable = PureRecordsPolicy.resolveUpdateFoldPlan(
            activityCount = 1,
            updates = makeUpdates(4),
            isExpanded = false,
        )
        assertFalse(notFoldable.isFoldable)
        assertEquals(4, notFoldable.visibleUpdates.size)
        assertTrue(notFoldable.foldedUpdates.isEmpty())

        // 6 updates with 1 left item -> foldLimit=3, 3 hidden -> foldable!
        val folded = PureRecordsPolicy.resolveUpdateFoldPlan(
            activityCount = 1,
            updates = makeUpdates(6),
            isExpanded = false,
        )
        assertTrue(folded.isFoldable)
        assertEquals(listOf("u1", "u2", "u3"), folded.visibleUpdates.map { it.id })
        assertEquals(listOf("u4", "u5", "u6"), folded.foldedUpdates.map { it.id })

        // Expanded shows all 6 while staying foldable so user can collapse back
        val expanded = PureRecordsPolicy.resolveUpdateFoldPlan(
            activityCount = 1,
            updates = makeUpdates(6),
            isExpanded = true,
        )
        assertTrue(expanded.isFoldable)
        assertEquals(6, expanded.visibleUpdates.size)
        assertTrue(expanded.foldedUpdates.isEmpty())

        // With 5 left items and 7 updates -> foldLimit=5, 2 hidden -> keeps both lanes balanced!
        val balanced = PureRecordsPolicy.resolveUpdateFoldPlan(
            activityCount = 5,
            updates = makeUpdates(7),
            isExpanded = false,
        )
        assertTrue(balanced.isFoldable)
        assertEquals(5, balanced.visibleUpdates.size)
        assertEquals(2, balanced.foldedUpdates.size)
    }

    @Test
    fun `selected date filter narrows timeline to exact calendar day`() {
        val zone = ZoneOffset.UTC
        val dayA = LocalDate.of(2026, 12, 24)
        val dayB = LocalDate.of(2026, 12, 25)
        val mangaSource = fakeSource("MANGA_TEST", ContentType.MANGA)
        val items = listOf(
            PureRecordsTimelineItem("a", PureRecordsTimelineKind.HISTORY, fakeContent(1L, "A", mangaSource), dayA.atTime(10, 0).toInstant(zone).toEpochMilli(), "P1"),
            PureRecordsTimelineItem("b", PureRecordsTimelineKind.UPDATE, fakeContent(2L, "B", mangaSource), dayB.atTime(11, 0).toInstant(zone).toEpochMilli(), "Src", newChapters = 1),
        )

        assertEquals(listOf("a"), PureRecordsPolicy.filterBySelectedDate(items, dayA, zone).map { it.id })
        assertEquals(listOf("b"), PureRecordsPolicy.filterBySelectedDate(items, dayB, zone).map { it.id })
        assertEquals(2, PureRecordsPolicy.filterBySelectedDate(items, null, zone).size)
    }

    @Test
    fun `Pure Browse hero adaptive chrome theme activates only on Explore with cover color and setting enabled`() {
        assertTrue(
            shouldApplyPureBrowseHeroTheme(
                isPureEdition = true,
                isCoverAdaptiveTintEnabled = true,
                isExploreRoute = true,
                hasCoverColor = true,
            ),
        )
        assertFalse(
            shouldApplyPureBrowseHeroTheme(
                isPureEdition = false,
                isCoverAdaptiveTintEnabled = true,
                isExploreRoute = true,
                hasCoverColor = true,
            ),
        )
        assertFalse(
            shouldApplyPureBrowseHeroTheme(
                isPureEdition = true,
                isCoverAdaptiveTintEnabled = false,
                isExploreRoute = true,
                hasCoverColor = true,
            ),
        )
        assertFalse(
            shouldApplyPureBrowseHeroTheme(
                isPureEdition = true,
                isCoverAdaptiveTintEnabled = true,
                isExploreRoute = false,
                hasCoverColor = true,
            ),
        )
        assertFalse(
            shouldApplyPureBrowseHeroTheme(
                isPureEdition = true,
                isCoverAdaptiveTintEnabled = true,
                isExploreRoute = true,
                hasCoverColor = false,
            ),
        )
    }
}
