package org.skepsun.kototoro.tracking.domain

/**
 * A progress count in the tracking site's numbering. Zero is known progress; null is unknown
 * (including a missing remote entry or unavailable mapping), never an instruction to clear data.
 */
data class TrackingProgressPair(val local: Int?, val remote: Int?) {
    init {
        require(local == null || local >= 0)
        require(remote == null || remote >= 0)
    }
}

enum class TrackingProgressDirection {
    TO_LOCAL, TO_TRACKER,
}

enum class TrackingProgressHoldReason {
    UNKNOWN_PROGRESS, FIRST_SYNC_MISMATCH, CHANGED_ON_BOTH_SIDES, PROGRESS_REDUCED, UNVERIFIED_MAPPING, CONFIRMATION_REQUIRED,
}

sealed interface TrackingProgressDecision {
    data class InSync(val progress: Int) : TrackingProgressDecision

    /** Revalidate both observations and the binding/account before applying. Never replay a stale write. */
    data class Advance(
        val direction: TrackingProgressDirection,
        val target: Int,
        val expected: TrackingProgressPair,
    ) : TrackingProgressDecision

    data class Hold(val reason: TrackingProgressHoldReason) : TrackingProgressDecision
}

/**
 * Reconcile one explicitly bound work with one authenticated tracker entry.
 *
 * [lastAgreed] must belong to this exact local work, provider, account and remote entry, and be
 * stored only after both sides agree. Imported updates must not be emitted as new reading events
 * or automatically fanned out to other trackers. Platform adapters verify the slot mapping and
 * apply the result without moving a precise local resume cursor or overwriting remote metadata.
 */
fun planTrackingProgress(
    observed: TrackingProgressPair,
    lastAgreed: Int?,
    canApplyToLocal: Boolean,
    canApplyToTracker: Boolean,
): TrackingProgressDecision {
    require(lastAgreed == null || lastAgreed >= 0)
    val local = observed.local
    val remote = observed.remote
    if (local == null || remote == null) {
        return TrackingProgressDecision.Hold(TrackingProgressHoldReason.UNKNOWN_PROGRESS)
    }
    if (local == remote) return TrackingProgressDecision.InSync(local)
    if (lastAgreed == null) {
        return TrackingProgressDecision.Hold(TrackingProgressHoldReason.FIRST_SYNC_MISMATCH)
    }
    if (local < lastAgreed || remote < lastAgreed) {
        return TrackingProgressDecision.Hold(TrackingProgressHoldReason.PROGRESS_REDUCED)
    }
    if (local != lastAgreed && remote != lastAgreed) {
        return TrackingProgressDecision.Hold(TrackingProgressHoldReason.CHANGED_ON_BOTH_SIDES)
    }
    val (direction, target, allowed) = if (local == lastAgreed) {
        Triple(TrackingProgressDirection.TO_LOCAL, remote, canApplyToLocal)
    } else {
        Triple(TrackingProgressDirection.TO_TRACKER, local, canApplyToTracker)
    }
    return if (allowed) {
        TrackingProgressDecision.Advance(direction, target, observed)
    } else {
        TrackingProgressDecision.Hold(TrackingProgressHoldReason.UNVERIFIED_MAPPING)
    }
}
