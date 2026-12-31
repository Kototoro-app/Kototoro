package org.skepsun.kototoro.sourcescore.domain

import org.skepsun.kototoro.sourcescore.data.SourceProbeEntity

/**
 * Request counts of a group of probe rows. One row can stand for many requests; these totals are requests, not rows.
 * [empty] is also part of [ok] and is kept for detail only, never added again to [requests].
 */
data class SourceScoreRequestCounts(
    val ok: Long = 0,
    val fail: Long = 0,
    val challenge: Long = 0,
    val empty: Long = 0,
) {
    /** Finished requests represented by these counts. */
    val requests: Long get() = ok + fail + challenge

    operator fun plus(other: SourceScoreRequestCounts): SourceScoreRequestCounts = SourceScoreRequestCounts(
        ok = ok + other.ok,
        fail = fail + other.fail,
        challenge = challenge + other.challenge,
        empty = empty + other.empty,
    )
}

/** One UTC statistics period, converted to the device's local time zone by the caller for display. */
data class SourceScoreTodayStatistics(
    /** UTC day number (days since the Unix epoch). */
    val utcDay: Long,
    /** UTC millis at which this period starts (inclusive). */
    val startMillis: Long,
    /** UTC millis at which this period ends (exclusive); the next UTC midnight. */
    val endMillis: Long,
    /** Every counted request recorded on this device during this UTC day. */
    val local: SourceScoreRequestCounts = SourceScoreRequestCounts(),
    /**
     * Requests from [local] that pass the upload eligibility filters and are currently authorized for sharing
     * (upload enabled, this UTC day at or after the authorization start day, and not already uploaded or discarded).
     */
    val shareable: SourceScoreRequestCounts = SourceScoreRequestCounts(),
) {
    val localRequests: Long get() = local.requests
    val shareableRequests: Long get() = shareable.requests
}

enum class SourceScorePendingUploadState {
    /** Upload is turned off, so nothing is queued. */
    DISABLED,

    /** Upload is on, but no authorized UTC day has finished yet. */
    UNSETTLED,

    /** At least one authorized UTC day finished, but no eligible request remains to upload. */
    EMPTY,

    /** Eligible settled requests are waiting for upload. */
    PENDING,

    /** Local persistence could not be read reliably. */
    ERROR,
}

data class SourceScorePendingUploadStatistics(
    val state: SourceScorePendingUploadState = SourceScorePendingUploadState.DISABLED,
    /** Eligible requests waiting after filters, the upload window, and uploaded/discarded days are excluded. */
    val requests: Long = 0,
    /** Number of settled UTC days that still contribute at least one pending request. */
    val days: Int = 0,
    /** Number of completed UTC days in the local upload window, regardless of whether they contain data. */
    val settledDays: Int = 0,
    val error: String? = null,
)

/**
 * Local-only statistics shown on the source-score settings pages. Never includes data fetched from the network.
 */
data class SourceScoreUploadStatistics(
    /** Local clock millis at which this snapshot was calculated. */
    val generatedAt: Long,
    val uploadEnabled: Boolean,
    val today: SourceScoreTodayStatistics,
    val pending: SourceScorePendingUploadStatistics,
    /**
     * UTC millis of the earliest possible upload: the UTC midnight ending the first authorized day (`since + 1`).
     * This is not a guaranteed send time; null when upload is off or no start day is recorded.
     */
    val firstUploadAt: Long? = null,
    /** True once [firstUploadAt] is at or before [generatedAt]; callers must not present it as upcoming. */
    val firstUploadAtPassed: Boolean = false,
    /** Local millis of the last accepted upload, preserved for older local states; 0 if none is remembered. */
    val lastUploadAt: Long = 0,
    /** Requests in the last accepted final batch; null means unknown (older state or no accepted upload). */
    val lastUploadRequests: Long? = null,
    /** Non-null when local statistics could not be read; never reported as a genuinely empty/disabled state. */
    val error: String? = null,
)

/**
 * Pure statistics rules shared by Android, desktop and iOS. They mirror the upload service's local filters and local
 * upload window, without fetching `/v1/meta` or performing any other network request.
 */
object SourceScoreStatisticsCalculator {

    /** Local upload window in days, matching `SourceScoreService.UPLOAD_WINDOW_DAYS`. */
    const val UPLOAD_WINDOW_DAYS = 3L

    /** Earliest possible upload instant: UTC midnight after the first authorized UTC day [sinceDay]. */
    fun firstUploadAt(sinceDay: Long): Long? =
        if (sinceDay > 0) SourceScoreDays.startMillis(sinceDay + 1) else null

    /**
     * Completed authorized UTC days in the local upload window. The server's metadata window can narrow this later,
     * so it is only used for local statistics; preview and upload still apply the metadata intersection.
     */
    fun settledUploadWindow(today: Long, sinceDay: Long): LongRange? {
        if (sinceDay <= 0) return null
        val from = maxOf(sinceDay, today - UPLOAD_WINDOW_DAYS)
        val to = today - 1
        return if (from <= to) from..to else null
    }

    fun calculate(
        nowMillis: Long,
        uploadEnabled: Boolean,
        allowAdult: Boolean,
        uploadSinceDay: Long,
        uploadState: SourceScoreUploadState,
        rows: List<SourceProbeEntity>,
        currentAdultSource: (String) -> Boolean = { false },
        error: String? = null,
    ): SourceScoreUploadStatistics {
        val today = SourceScoreDays.today(nowMillis)
        val todayStart = SourceScoreDays.startMillis(today)
        val todayStats = SourceScoreTodayStatistics(
            utcDay = today,
            startMillis = todayStart,
            endMillis = todayStart + SourceScoreDays.MILLIS_PER_DAY,
        )
        val firstUploadAt = if (uploadEnabled) firstUploadAt(uploadSinceDay) else null
        val firstUploadPassed = firstUploadAt != null && nowMillis >= firstUploadAt
        if (error != null) {
            return SourceScoreUploadStatistics(
                generatedAt = nowMillis,
                uploadEnabled = uploadEnabled,
                today = todayStats,
                pending = SourceScorePendingUploadStatistics(
                    state = SourceScorePendingUploadState.ERROR,
                    error = error,
                ),
                firstUploadAt = firstUploadAt,
                firstUploadAtPassed = firstUploadPassed,
                lastUploadAt = uploadState.lastUploadAt,
                lastUploadRequests = uploadState.lastUploadRequests,
                error = error,
            )
        }
        val todayRows = rows.filter { it.day == today }
        val local = countRows(todayRows) { true }
        val todayAuthorized = uploadEnabled &&
            uploadSinceDay > 0 &&
            today >= uploadSinceDay &&
            today !in uploadState.uploadedDays &&
            today !in uploadState.discardedDays
        val shareable = if (todayAuthorized) {
            countRows(todayRows) { row -> isShareableRow(row, allowAdult, currentAdultSource) }
        } else {
            SourceScoreRequestCounts()
        }
        val todayWithCounts = todayStats.copy(local = local, shareable = shareable)

        val pending = when {
            !uploadEnabled -> SourceScorePendingUploadStatistics(SourceScorePendingUploadState.DISABLED)
            uploadSinceDay <= 0 -> SourceScorePendingUploadStatistics(SourceScorePendingUploadState.EMPTY)
            else -> {
                val window = settledUploadWindow(today, uploadSinceDay)
                if (window == null) {
                    SourceScorePendingUploadStatistics(SourceScorePendingUploadState.UNSETTLED)
                } else {
                    val countsByDay = rows.asSequence()
                        .filter { row ->
                            row.day in window &&
                                row.day !in uploadState.uploadedDays &&
                                row.day !in uploadState.discardedDays &&
                                isShareableRow(row, allowAdult, currentAdultSource)
                        }
                        .groupBy { it.day }
                        .mapValues { (_, dayRows) -> countRows(dayRows) { true }.requests }
                        .filterValues { it > 0 }
                    val requests = countsByDay.values.sum()
                    if (requests > 0) {
                        SourceScorePendingUploadStatistics(
                            state = SourceScorePendingUploadState.PENDING,
                            requests = requests,
                            days = countsByDay.size,
                            settledDays = window.count(),
                        )
                    } else {
                        SourceScorePendingUploadStatistics(
                            state = SourceScorePendingUploadState.EMPTY,
                            settledDays = window.count(),
                        )
                    }
                }
            }
        }
        return SourceScoreUploadStatistics(
            generatedAt = nowMillis,
            uploadEnabled = uploadEnabled,
            today = todayWithCounts,
            pending = pending,
            firstUploadAt = firstUploadAt,
            firstUploadAtPassed = firstUploadPassed,
            lastUploadAt = uploadState.lastUploadAt,
            lastUploadRequests = uploadState.lastUploadRequests,
        )
    }

    /** Placeholder or error snapshot using no probe rows; useful before the first asynchronous read finishes. */
    fun empty(
        nowMillis: Long,
        uploadEnabled: Boolean = false,
        sinceDay: Long = 0,
        error: String? = null,
        uploadState: SourceScoreUploadState = SourceScoreUploadState(),
    ): SourceScoreUploadStatistics = calculate(
        nowMillis = nowMillis,
        uploadEnabled = uploadEnabled,
        allowAdult = false,
        uploadSinceDay = sinceDay,
        uploadState = uploadState,
        rows = emptyList(),
        error = error,
    )

    private fun isShareableRow(
        row: SourceProbeEntity,
        allowAdult: Boolean,
        currentAdultSource: (String) -> Boolean,
    ): Boolean {
        if (SourceScoreEligibility.isEligible(row.source).not()) return false
        if (SourceMedium.ofWire(row.medium) == null) return false
        if (SourceOp.ofWire(row.op) == null) return false
        if (rowRequestTotal(row) <= 0) return false
        val adult = row.isAdult || currentAdultSource(row.source)
        return !adult || allowAdult
    }

    private fun countRows(
        rows: List<SourceProbeEntity>,
        include: (SourceProbeEntity) -> Boolean,
    ): SourceScoreRequestCounts {
        var total = SourceScoreRequestCounts()
        for (row in rows) {
            if (!include(row)) continue
            total += SourceScoreRequestCounts(
                ok = row.ok.coerceAtLeast(0).toLong(),
                fail = row.fail.coerceAtLeast(0).toLong(),
                challenge = row.challenge.coerceAtLeast(0).toLong(),
                empty = row.empty.coerceAtLeast(0).toLong(),
            )
        }
        return total
    }

    private fun rowRequestTotal(row: SourceProbeEntity): Long =
        row.ok.coerceAtLeast(0).toLong() +
            row.fail.coerceAtLeast(0).toLong() +
            row.challenge.coerceAtLeast(0).toLong()
}
