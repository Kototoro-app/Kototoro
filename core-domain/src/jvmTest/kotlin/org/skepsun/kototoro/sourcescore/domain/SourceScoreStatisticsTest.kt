package org.skepsun.kototoro.sourcescore.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.sourcescore.data.SourceProbeEntity

class SourceScoreStatisticsTest {

    private val day = 20_000L
    private val hour = 60 * 60 * 1000L
    private val dayMillis = 86_400_000L

    private fun probe(
        at: Long = day,
        source: String = "SAFE",
        medium: String = "manga",
        op: String = "details",
        adult: Boolean = false,
        ok: Int = 10,
        fail: Int = 2,
        empty: Int = 3,
        challenge: Int = 1,
    ) = SourceProbeEntity(at, source, medium, op, adult, ok, fail, empty, challenge, "")

    private fun stats(
        now: Long = day * dayMillis + 12 * hour,
        enabled: Boolean = true,
        adult: Boolean = false,
        since: Long = day - 1,
        state: SourceScoreUploadState = SourceScoreUploadState(),
        rows: List<SourceProbeEntity> = emptyList(),
        currentAdultSource: (String) -> Boolean = { false },
        error: String? = null,
    ) = SourceScoreStatisticsCalculator.calculate(
        nowMillis = now,
        uploadEnabled = enabled,
        allowAdult = adult,
        uploadSinceDay = since,
        uploadState = state,
        rows = rows,
        currentAdultSource = currentAdultSource,
        error = error,
    )

    @Test
    fun `today counts requests not rows and separates local from shareable`() {
        val result = stats(
            rows = listOf(
                // 10 ok (3 of them empty) + 2 fail + 1 challenge = 13 requests in one row.
                probe(source = "SAFE", ok = 10, fail = 2, empty = 3, challenge = 1),
                probe(source = "HENTAI_1", medium = "video", op = "search", adult = true, ok = 5, fail = 0, empty = 0, challenge = 0),
                probe(source = "JSON_LOCAL", ok = 4, fail = 0, empty = 0, challenge = 0),
                probe(source = "SAFE", op = "chapters", ok = 1, fail = 1, empty = 0, challenge = 0),
                probe(at = day - 1, source = "YESTERDAY", ok = 100, fail = 0, empty = 0, challenge = 0),
            ),
        )
        assertEquals(13 + 5 + 4 + 2, result.today.localRequests, "local counts every request on this device")
        assertEquals(13 + 2, result.today.shareableRequests, "filtered sources and adult rows are not shareable")
        assertEquals(13 + 5 + 4 + 2 - (13 + 2), result.today.local.requests - result.today.shareable.requests)
        assertEquals(3, result.today.local.empty, "empty is a subset of ok and is never added to requests")
        assertEquals(day * dayMillis, result.today.startMillis)
        assertEquals((day + 1) * dayMillis, result.today.endMillis)
        assertEquals(SourceScorePendingUploadState.PENDING, result.pending.state)
        assertEquals(100, result.pending.requests, "yesterday is in the settled upload window")

        val withAdult = stats(
            adult = true,
            rows = listOf(
                probe(source = "SAFE", ok = 10, fail = 2, empty = 3, challenge = 1),
                probe(source = "HENTAI_1", medium = "video", op = "search", adult = true, ok = 5, fail = 0, empty = 0, challenge = 0),
                probe(source = "JSON_LOCAL", ok = 4, fail = 0, empty = 0, challenge = 0),
            ),
        )
        assertEquals(22, withAdult.today.localRequests)
        assertEquals(18, withAdult.today.shareableRequests)
    }

    @Test
    fun `unrelated rows and invalid medium op counts are not shareable`() {
        val result = stats(
            rows = listOf(
                probe(source = "SAFE", medium = "audio", ok = 6, fail = 0, empty = 0, challenge = 0),
                probe(source = "SAFE", op = "unknown", ok = 7, fail = 0, empty = 0, challenge = 0),
                probe(source = "SAFE", ok = 0, fail = 0, empty = 5, challenge = 0),
            ),
        )
        assertEquals(13, result.today.localRequests)
        assertEquals(0, result.today.shareableRequests)
        assertEquals(SourceScorePendingUploadState.EMPTY, result.pending.state)
    }

    @Test
    fun `unauthorized devices and days never report shareable requests`() {
        val row = probe(ok = 5, fail = 1, empty = 0, challenge = 0)
        val disabled = stats(enabled = false, since = 0, rows = listOf(row))
        assertEquals(6, disabled.today.localRequests, "local recording stays local while upload is off")
        assertEquals(0, disabled.today.shareableRequests)
        assertEquals(SourceScorePendingUploadState.DISABLED, disabled.pending.state)
        assertNull(disabled.firstUploadAt)
        assertFalse(disabled.firstUploadAtPassed)

        // Enabled today: the first authorized UTC day is tomorrow, so today's requests are never shareable.
        val enabledToday = stats(enabled = true, since = day + 1, rows = listOf(row))
        assertEquals(6, enabledToday.today.localRequests)
        assertEquals(0, enabledToday.today.shareableRequests)
        assertEquals(SourceScorePendingUploadState.UNSETTLED, enabledToday.pending.state)
        assertEquals((day + 2) * dayMillis, enabledToday.firstUploadAt)
        assertFalse(enabledToday.firstUploadAtPassed)

        // A day already uploaded or discarded is not shareable again.
        val uploaded = stats(state = SourceScoreUploadState(uploadedDays = setOf(day)), rows = listOf(row))
        assertEquals(0, uploaded.today.shareableRequests)
        val discarded = stats(state = SourceScoreUploadState(discardedDays = setOf(day)), rows = listOf(row))
        assertEquals(0, discarded.today.shareableRequests)
    }

    @Test
    fun `crossing two UTC midnights settles the first authorized day`() {
        // Enable at 23:59: since is the next UTC day, so its end is the second midnight after enabling.
        val since = day + 1
        val oldRow = probe(at = day, source = "BEFORE_AUTH", ok = 50, fail = 0, empty = 0, challenge = 0)
        val firstDayRow = probe(at = day + 1, source = "FIRST_DAY", ok = 4, fail = 2, empty = 1, challenge = 1)
        val secondDayRow = probe(at = day + 2, source = "SECOND_DAY", ok = 9, fail = 0, empty = 0, challenge = 0)

        val enabledAt2359 = stats(
            now = day * dayMillis + 23 * hour + 59 * 60_000L,
            since = since,
            rows = listOf(oldRow),
        )
        assertEquals((day + 2) * dayMillis, enabledAt2359.firstUploadAt)
        assertFalse(enabledAt2359.firstUploadAtPassed)
        assertEquals(SourceScorePendingUploadState.UNSETTLED, enabledAt2359.pending.state)
        assertEquals(0, enabledAt2359.today.shareableRequests)

        // First midnight: the authorized day starts accumulating; it has not settled yet.
        val afterFirstMidnight = stats(
            now = (day + 1) * dayMillis,
            since = since,
            rows = listOf(oldRow, firstDayRow),
        )
        assertEquals((day + 2) * dayMillis, afterFirstMidnight.firstUploadAt)
        assertFalse(afterFirstMidnight.firstUploadAtPassed)
        assertEquals(SourceScorePendingUploadState.UNSETTLED, afterFirstMidnight.pending.state)
        assertEquals(7, afterFirstMidnight.today.localRequests)
        assertEquals(7, afterFirstMidnight.today.shareableRequests, "the first authorized day will be shareable once settled")

        // Second midnight: the first authorized day is settled, and the earliest upload instant has arrived.
        val afterSecondMidnight = stats(
            now = (day + 2) * dayMillis,
            since = since,
            rows = listOf(oldRow, firstDayRow, secondDayRow),
        )
        assertEquals((day + 2) * dayMillis, afterSecondMidnight.firstUploadAt)
        assertTrue(afterSecondMidnight.firstUploadAtPassed)
        assertEquals(SourceScorePendingUploadState.PENDING, afterSecondMidnight.pending.state)
        assertEquals(7, afterSecondMidnight.pending.requests)
        assertEquals(1, afterSecondMidnight.pending.days)
        assertEquals(1, afterSecondMidnight.pending.settledDays)
        assertEquals(9, afterSecondMidnight.today.localRequests)
        assertEquals(9, afterSecondMidnight.today.shareableRequests)
    }

    @Test
    fun `pending applies filters window uploaded discarded and attempted state`() {
        val now = day * dayMillis + 12 * hour
        val state = SourceScoreUploadState(
            uploadedDays = setOf(day - 2),
            discardedDays = setOf(day - 1),
            attemptedDays = setOf(day - 1),
        )
        val rows = listOf(
            probe(at = day - 4, source = "TOO_OLD", ok = 100, fail = 0, empty = 0, challenge = 0),
            probe(at = day - 3, source = "OLDEST", ok = 2, fail = 1, empty = 2, challenge = 1), // 4
            probe(at = day - 3, source = "ADULT", adult = true, ok = 7, fail = 0, empty = 0, challenge = 0),
            probe(at = day - 2, source = "GAMMA", ok = 3, fail = 0, empty = 0, challenge = 0), // uploaded day excluded
            probe(at = day - 1, source = "DELTA", ok = 8, fail = 0, empty = 0, challenge = 0), // discarded day excluded
            probe(at = day - 1, source = "EPSILON", ok = 0, fail = 0, empty = 0, challenge = 0), // zero requests
            probe(at = day, source = "TODAY", ok = 11, fail = 0, empty = 0, challenge = 0),
        )
        val result = stats(now = now, since = day - 5, state = state, rows = rows)
        assertEquals(SourceScorePendingUploadState.PENDING, result.pending.state)
        assertEquals(4, result.pending.requests)
        assertEquals(1, result.pending.days)
        assertEquals(3, result.pending.settledDays)
        assertEquals(11, result.today.localRequests, "today is kept out of settled pending data")
        assertEquals(11, result.today.shareableRequests, "today's row is authorized and not part of settled pending data")

        val withAdult = stats(now = now, since = day - 5, adult = true, state = state, rows = rows)
        assertEquals(4 + 7, withAdult.pending.requests)
        assertEquals(1, withAdult.pending.days, "both adult-allowed rows are on the same UTC day")

        // An attempted day without an uploaded/discarded mark remains pending until its retry succeeds.
        val retried = stats(
            now = now,
            since = day - 5,
            state = SourceScoreUploadState(
                uploadedDays = setOf(day - 2),
                attemptedDays = setOf(day - 1),
            ),
            rows = listOf(
                probe(at = day - 1, source = "RETRY", ok = 5, fail = 1, empty = 0, challenge = 0),
                probe(at = day - 2, source = "UPLOADED_DAY", ok = 10, fail = 0, empty = 0, challenge = 0),
            ),
        )
        assertEquals(6, retried.pending.requests)
        assertEquals(1, retried.pending.days)
    }

    @Test
    fun `settled pending distinguishes genuinely empty from disabled unsettled and error`() {
        val now = day * dayMillis + 12 * hour
        val adultOnly = listOf(probe(at = day - 1, source = "ADULT", adult = true, ok = 5, fail = 0, empty = 0, challenge = 0))
        val empty = stats(now = now, since = day - 2, rows = adultOnly)
        assertEquals(SourceScorePendingUploadState.EMPTY, empty.pending.state)
        assertEquals(0, empty.pending.requests)
        assertEquals(2, empty.pending.settledDays)

        val allDone = stats(
            now = now,
            since = day - 2,
            state = SourceScoreUploadState(uploadedDays = setOf(day - 1), discardedDays = setOf(day - 2)),
            rows = listOf(probe(at = day - 1, source = "DONE", ok = 5, fail = 0, empty = 0, challenge = 0)),
        )
        assertEquals(SourceScorePendingUploadState.EMPTY, allDone.pending.state)
        assertEquals(0, allDone.pending.requests)

        val legacyNoSince = stats(now = now, since = 0, rows = adultOnly)
        assertEquals(SourceScorePendingUploadState.EMPTY, legacyNoSince.pending.state)
        assertNull(legacyNoSince.firstUploadAt)

        val failed = stats(now = now, since = day - 2, rows = adultOnly, error = "probe_storage")
        assertEquals(SourceScorePendingUploadState.ERROR, failed.pending.state)
        assertEquals("probe_storage", failed.error)
        assertEquals("probe_storage", failed.pending.error)
        assertEquals(0, failed.today.localRequests, "an error must not look like a genuine zero count")
    }

    @Test
    fun `old state preserves last success time and never invents an old request count`() {
        val legacy = SourceScoreUploadState.decode(
            """{"uploaded_days":[19999],"last_upload_at":1800000000000}""",
        )
        val old = stats(now = day * dayMillis + hour, since = day - 2, state = legacy, rows = emptyList())
        assertEquals(1_800_000_000_000L, old.lastUploadAt)
        assertNull(old.lastUploadRequests)

        val known = stats(
            now = day * dayMillis + hour,
            since = day - 2,
            state = SourceScoreUploadState(lastUploadAt = 1_800_000_000_000L, lastUploadRequests = 42L),
        )
        assertEquals(1_800_000_000_000L, known.lastUploadAt)
        assertEquals(42L, known.lastUploadRequests)

        val never = stats(now = day * dayMillis + hour, since = day - 2)
        assertEquals(0L, never.lastUploadAt)
        assertNull(never.lastUploadRequests)
    }

    @Test
    fun `first upload time and local window follow authorization day arithmetic`() {
        assertEquals((day + 1) * dayMillis, SourceScoreStatisticsCalculator.firstUploadAt(day))
        assertNull(SourceScoreStatisticsCalculator.firstUploadAt(0))
        assertEquals(day..day, SourceScoreStatisticsCalculator.settledUploadWindow(day + 1, day))
        assertNull(SourceScoreStatisticsCalculator.settledUploadWindow(day, day))
        assertEquals((day - 3)..(day - 1), SourceScoreStatisticsCalculator.settledUploadWindow(day, day - 10))
        // The earliest upload instant is the end of the first authorized UTC day, not its start.
        val boundary = SourceScoreStatisticsCalculator.firstUploadAt(day)!!
        assertFalse(stats(now = boundary - 1, since = day).firstUploadAtPassed)
        assertTrue(stats(now = boundary, since = day).firstUploadAtPassed)
    }
}
