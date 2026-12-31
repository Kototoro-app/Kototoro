package org.skepsun.kototoro.sourcescore.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SourceScoreUploadModelTest {

    @Test
    fun `utc days format and parse strictly`() {
        assertEquals("1970-01-01", SourceScoreDays.format(0))
        assertEquals("2026-12-27", SourceScoreDays.format(SourceScoreDays.parse("2026-12-27")!!))
        assertEquals(SourceScoreDays.parse("2026-12-27"), SourceScoreDays.today(SourceScoreDays.parse("2026-12-27")!! * 86_400_000L + 86_399_999L))
        assertEquals(SourceScoreDays.parse("2026-12-28"), SourceScoreDays.today(SourceScoreDays.parse("2026-12-28")!! * 86_400_000L))
        for (bad in listOf("", "2026-2-3", "2026/12/27", "2026-13-01", "2026-02-30", "2026-04-31", "2026-12-27 ", "abcd-ef-gh")) {
            assertNull(SourceScoreDays.parse(bad), bad)
        }
    }

    @Test
    fun `upload state round-trips and unreadable state starts fresh`() {
        val state = SourceScoreUploadState(
            uploadedDays = setOf(20_000L, 20_001L),
            discardedDays = setOf(19_999L),
            withdrawDays = setOf(20_001L),
            lastUploadAt = 1_800_000_000_000L,
            lastUploadRequests = 42L,
            lastAttemptAt = 1_800_000_100_000L,
            lastSubmittedAt = 1_800_000_200_000L,
            lastSubmittedDay = 20_002L,
            nextAttemptAt = 1_800_003_600_000L,
            failures = 2,
            lastError = "busy",
        )
        val encoded = state.encode()
        assertTrue("\"uploaded_days\"" in encoded)
        assertTrue("\"discarded_days\"" in encoded)
        assertTrue("\"withdraw_days\"" in encoded)
        assertTrue("\"last_attempt_at\"" in encoded)
        assertTrue("\"last_submitted_at\"" in encoded)
        assertTrue("\"last_submitted_day\"" in encoded)
        assertTrue("\"last_upload_requests\":42" in encoded)
        assertEquals(state, SourceScoreUploadState.decode(encoded))
        assertEquals(state, SourceScoreUploadState.decode(encoded.replace("}", ",\"future\":1}")))
        assertEquals(SourceScoreUploadState(), SourceScoreUploadState.decode(null))
        assertEquals(SourceScoreUploadState(), SourceScoreUploadState.decode("not json"))
        assertNull(SourceScoreUploadState.decodeOrNull("not json"))
        assertNull(SourceScoreUploadState.decodeOrNull(null))
        assertTrue(SourceScoreUploadState.decodeOrNull(encoded)!!.lastUploadRequests == 42L)
    }

    @Test
    fun `older upload state without a request count decodes as unknown instead of zero`() {
        val legacy = """{"uploaded_days":[20000],"last_upload_at":1800000000000,"last_submitted_at":1800000000001}"""
        val state = SourceScoreUploadState.decode(legacy)
        assertEquals(1_800_000_000_000L, state.lastUploadAt)
        assertNull(state.lastUploadRequests)
        assertFalse(legacy.contains("last_upload_requests"))
        val encoded = state.encode()
        assertNull(SourceScoreUploadState.decode(encoded).lastUploadRequests)
    }

    @Test
    fun `UTC day boundaries are exposed without changing existing day numbering`() {
        val day = SourceScoreDays.parse("2026-12-31")!!
        assertEquals(day * 86_400_000L, SourceScoreDays.startMillis(day))
        assertEquals((day + 1) * 86_400_000L, SourceScoreDays.nextStartMillis(day * 86_400_000L + 86_399_999L))
        assertEquals((day + 2) * 86_400_000L, SourceScoreDays.nextStartMillis((day + 1) * 86_400_000L))
    }

    @Test
    fun `GLOBAL is normalized to OTHER only for upload bodies`() {
        assertEquals(SourceScoreRegion.OTHER, SourceScoreRegion.GLOBAL.forUpload())
        assertEquals(SourceScoreRegion.APAC, SourceScoreRegion.APAC.forUpload())
        assertEquals(SourceScoreRegion.OTHER, SourceScoreRegion.OTHER.forUpload())
    }
}
