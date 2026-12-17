package org.skepsun.kototoro.tracking.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class TrackingProgressReconciliationTest {
    @Test
    fun establishesBaselineWhenBothAgree() {
        assertEquals(TrackingProgressDecision.InSync(0), plan(0, 0, null))
        assertEquals(TrackingProgressDecision.InSync(7), plan(7, 7, 5))
    }

    @Test
    fun neverTreatsUnknownAsZeroOrCreatesRemoteEntry() {
        assertEquals(hold(TrackingProgressHoldReason.UNKNOWN_PROGRESS), plan(9, null, 3))
        assertEquals(hold(TrackingProgressHoldReason.UNKNOWN_PROGRESS), plan(null, 9, 3))
    }

    @Test
    fun firstSyncWithDifferentProgressRequiresReview() {
        assertEquals(hold(TrackingProgressHoldReason.FIRST_SYNC_MISMATCH), plan(2, 9, null))
        assertEquals(hold(TrackingProgressHoldReason.FIRST_SYNC_MISMATCH), plan(0, 9, null))
    }

    @Test
    fun advancesOnlyTheUnchangedSide() {
        assertEquals(
            TrackingProgressDecision.Advance(TrackingProgressDirection.TO_LOCAL, 9, TrackingProgressPair(3, 9)),
            plan(3, 9, 3),
        )
        assertEquals(
            TrackingProgressDecision.Advance(TrackingProgressDirection.TO_TRACKER, 9, TrackingProgressPair(9, 3)),
            plan(9, 3, 3),
        )
    }

    @Test
    fun resultCanBeReevaluatedWithoutEchoAfterApply() {
        assertEquals(TrackingProgressDecision.InSync(9), plan(9, 9, 3))
    }

    @Test
    fun conflictDoesNotSilentlyChooseHigherNumber() {
        assertEquals(hold(TrackingProgressHoldReason.CHANGED_ON_BOTH_SIDES), plan(6, 9, 3))
        assertEquals(hold(TrackingProgressHoldReason.CHANGED_ON_BOTH_SIDES), plan(9, 6, 3))
    }

    @Test
    fun remoteOrLocalResetDoesNotAutomaticallyRewindEitherSide() {
        assertEquals(hold(TrackingProgressHoldReason.PROGRESS_REDUCED), plan(3, 0, 3))
        assertEquals(hold(TrackingProgressHoldReason.PROGRESS_REDUCED), plan(0, 3, 3))
    }

    @Test
    fun verifiesMappingForTheActualWriteDirection() {
        assertEquals(hold(TrackingProgressHoldReason.UNVERIFIED_MAPPING), plan(3, 9, 3, toLocal = false))
        assertEquals(hold(TrackingProgressHoldReason.UNVERIFIED_MAPPING), plan(9, 3, 3, toTracker = false))
    }

    private fun plan(local: Int?, remote: Int?, baseline: Int?, toLocal: Boolean = true, toTracker: Boolean = true) =
        planTrackingProgress(TrackingProgressPair(local, remote), baseline, toLocal, toTracker)

    private fun hold(reason: TrackingProgressHoldReason) = TrackingProgressDecision.Hold(reason)
}
