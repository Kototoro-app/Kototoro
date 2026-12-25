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
}
