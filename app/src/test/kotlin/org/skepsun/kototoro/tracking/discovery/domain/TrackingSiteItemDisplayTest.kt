package org.skepsun.kototoro.tracking.discovery.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService

class TrackingSiteItemDisplayTest {

    @Test
    fun `switching language changes the display label not the canonical title or identity`() {
        val record = item().copy(
            remoteId = 73, secondaryTitle = "English title",
            titleVariants = mapOf("en" to "English title", "native" to "原作"),
        )
        val previous = AndroidTrackerTitles.mode
        try {
            AndroidTrackerTitles.chooseMode(org.skepsun.kototoro.tracking.domain.TrackingTitleLanguage.ENGLISH)
            assertEquals("English title", record.displayTitle())
            assertNull(record.displaySecondaryTitle())
            AndroidTrackerTitles.chooseMode(org.skepsun.kototoro.tracking.domain.TrackingTitleLanguage.NATIVE)
            assertEquals("原作", record.displayTitle())
            assertEquals("English title", record.displaySecondaryTitle())
            AndroidTrackerTitles.chooseMode(org.skepsun.kototoro.tracking.domain.TrackingTitleLanguage.ROMAJI)
            assertEquals("Sample", record.displayTitle())
            assertEquals(73L, record.remoteId)
            assertEquals("Sample", record.title)
        } finally {
            AndroidTrackerTitles.chooseMode(previous)
        }
    }

    private fun item(
        subtitle: String? = null,
        status: String? = null,
        startYear: Int? = null,
        mediaType: String? = null,
        score: Float? = null,
        scoreMax: Float? = null,
        url: String? = null,
    ) = TrackingSiteItem(
        service = ScrobblerService.MAL,
        remoteId = 1L,
        title = "Sample",
        subtitle = subtitle,
        status = status,
        startYear = startYear,
        mediaType = mediaType,
        score = score,
        scoreMax = scoreMax,
        url = url,
    )

    @Test
    fun `displayCardMetaText avoids duplicating years from MAL season or ISO date fallbacks`() {
        assertEquals("2023", item(subtitle = "Fall 2023").displayCardMetaText())
        assertEquals("2020", item(subtitle = "2020-04-28").displayCardMetaText())
        assertEquals("Releasing · 2020", item(status = "Releasing", startYear = 2020).displayCardMetaText())
        assertEquals("Finished · 2019", item(subtitle = "TV Special · Finished · 2019").displayCardMetaText())
        assertNull(item(subtitle = "PV · CM · Release").displayCardMetaText())
    }

    @Test
    fun `displayScoreText hides zero scores and rounds near-integer values cleanly`() {
        assertNull(item(score = 0f, scoreMax = 10f).displayScoreText())
        assertNull(item(score = -1f, scoreMax = 10f).displayScoreText())
        assertEquals("10", item(score = 9.96f, scoreMax = 10f).displayScoreText())
        assertEquals("8.3", item(score = 8.26f, scoreMax = 10f).displayScoreText())
        assertEquals("8", item(score = 80f, scoreMax = 100f).displayScoreText())
    }

    @Test
    fun `resolveCardContentType recognizes Bangumi Chinese video labels alongside standard tokens`() {
        assertEquals(ContentType.VIDEO, item(mediaType = "动画").resolveCardContentType())
        assertEquals(ContentType.VIDEO, item(mediaType = "剧场版").resolveCardContentType())
        assertEquals(ContentType.VIDEO, item(mediaType = "WEB").resolveCardContentType())
        assertEquals(ContentType.NOVEL, item(mediaType = "轻小说").resolveCardContentType())
        assertEquals(ContentType.MANGA, item(mediaType = "漫画").resolveCardContentType())
    }
}
