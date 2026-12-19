package org.skepsun.kototoro.list.ui.compose

import androidx.compose.ui.unit.dp
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SelectionPillMotionTest {
    @Test
    fun closingSelectionKeepsTheSlideVisibleAtFastSystemSpeeds() {
        assertEquals(0, selectionExitDuration(0f))
        assertEquals(300f, selectionExitDuration(.5f) * .5f)
        assertEquals(330, selectionExitDuration(1f))
    }

    @Test
    fun singlePillSweepReversesAtTheCurrentLabelBoundary() {
        assertEquals(0, selectionSweepDuration(0f, 1f))
        assertEquals(280f, selectionSweepDuration(.5f, 1f) * .5f)
        assertEquals(170, selectionSweepDuration(1f, .5f))
        for (i in 0..100) {
            val y = i / 100f
            val down = SelectionSweep(y, down = true)
            val up = SelectionSweep(y, down = false)
            assertEquals(y, down.progress)
            assertEquals(1f - y, up.progress)
            assertEquals(-down.direction, up.direction)
            assertEquals(down.position, up.position)
        }
    }

    @Test
    fun fasterMotionKeepsTheNeckVisibleAtThirtyFramesPerSecond() {
        for (merging in listOf(false, true)) {
            assertEquals(0, selectionPillDuration(0f, merging))
            assertTrue(selectionPillDuration(1f, merging) < 500)
            val duration = selectionPillDuration(.5f, merging) * .5f
            assertTrue(duration < 400f)
            val frames = (0 until (duration * 30 / 1000).toInt()).map {
                val t = it * 1000f / 30 / duration
                selectionPillFrame(if (merging) 1f - t else t, merging)
            }
            assertTrue(frames.count { it.neck in .015f.. .95f } >= 4)
            assertTrue(frames.any { it.retraction > 0f && it.retraction < 1f })
        }
        assertTrue(selectionPillFrame(.22f, merging = false).travel >= .7f)
    }

    @Test
    fun afterRuptureOnlyTheInnerEdgesRecoilAndTheySettleWithoutOscillating() {
        val frames = (0..100).map { selectionPillFrame(it / 100f, merging = false) }
        assertTrue(frames[39].gap > 19.dp && frames[39].neck > 0f)
        val afterTear = frames.dropWhile { it.neck > 0f }
        assertTrue(afterTear.all { it.travel == 1f && it.height == 1f })
        val opening = afterTear.map { it.gap * it.retraction }
        val peak = opening.indexOf(opening.max())
        assertTrue(peak > 0 && opening[peak] > 22.dp)
        assertTrue(opening.take(peak + 1).zipWithNext().all { (a, b) -> a <= b })
        assertTrue(opening.drop(peak).zipWithNext().all { (a, b) -> a >= b })
        assertEquals(SelectionPillGap, opening.last())
    }

    @Test
    fun rippleContinuesAfterTheSplitWithoutExtendingTheBreak() {
        assertEquals(0, selectionRippleDuration(0f))
        for (scale in listOf(.5f, 1f)) {
            val split = selectionPillDuration(scale, merging = false) * scale
            assertEquals(if (scale == .5f) 380f else 470f, split)
            val tear = (0..100).first { selectionPillFrame(it / 100f, merging = false).separated }
            assertEquals(41, tear)
            val ripple = selectionRippleDuration(scale) * scale
            val progressAtRest = split * (1f - tear / 100f) / ripple
            assertTrue(progressAtRest in .7f.. .8f)
            assertTrue(rippleStrength(progressAtRest) > .3f)
        }
        val strength = (0..100).map { rippleStrength(it / 100f) }
        assertEquals(0f, strength.first())
        assertEquals(0f, strength.last())
        val peak = strength.indexOf(strength.max())
        assertTrue(strength[peak] > .95f)
        assertTrue(strength.take(peak + 1).zipWithNext().all { (a, b) -> a <= b })
        assertTrue(strength.drop(peak).zipWithNext().all { (a, b) -> a >= b })
    }

    @Test
    fun theLabelFinishesTravellingAtTheBreak() {
        val frames = (0..100).map { selectionPillFrame(it / 100f, merging = false) }
        val arrival = frames.indexOfFirst { it.travel == 1f }
        assertEquals(arrival + 1, frames.indexOfFirst { it.separated })
        assertTrue(frames[arrival - 4].travel < .97f)
        assertEquals(0f, frames[arrival].neck)
    }

    @Test
    fun lowerBarPartsOnlyOnceTheActionsAreClear() {
        val frames = (0..100).map { selectionBarFrame(it / 100f) }
        assertEquals(0f, frames.first().travel)
        assertEquals(0f, frames.first().reviewAlpha)
        assertTrue(frames.first().overlap >= 30.dp)
        assertEquals(1f, frames.last().travel)
        assertEquals(1f, frames.last().reviewAlpha)
        assertEquals((-6).dp, frames.last().overlap)
        assertTrue(frames.filter { it.overlap <= 0.dp }.all { it.travel == 1f && it.reviewAlpha == 1f })
        assertTrue(frames.zipWithNext().all { (a, b) ->
            b.travel >= a.travel && b.reviewAlpha >= a.reviewAlpha && b.overlap <= a.overlap
        })
    }

    @Test
    fun lowerBarMergesByOverlappingRoundEndsBeforeTheIconsCrossTheJoin() {
        val closing = (100 downTo 0).map { selectionBarFrame(it / 100f) }
        val contact = closing.indexOfFirst { it.overlap >= 0.dp }
        val covered = closing.indexOfFirst { it.overlap >= 30.dp }
        assertTrue(contact > 0 && covered > contact)
        assertTrue(closing[contact].travel == 1f)
        assertTrue(closing[covered].reviewAlpha < .1f)
        assertTrue(closing.subList(contact, covered).zipWithNext().all { (a, b) -> b.overlap > a.overlap })
    }

    @Test
    fun continuousLensStaysWithinTheCurvedContactArea() {
        assertEquals(0.dp, selectionJoinExtent((-6).dp))
        assertEquals(0.dp, selectionJoinExtent(0.dp))
        assertEquals(18.dp, selectionJoinExtent(6.dp))
        assertEquals(30.dp, selectionJoinExtent(30.dp))
        assertTrue(selectionJoinExtent(selectionBarFrame(0f).overlap) > 30.dp)
        val opening = (0..100).map { selectionJoinExtent(selectionBarFrame(it / 100f).overlap) }
        assertTrue(opening.zipWithNext().all { (a, b) -> b <= a })
    }

    @Test
    fun earlyReversalAllowsTimeToRetractTheAlreadyExtendedGlass() {
        val phase = .26f
        val initial = selectionPillFrame(phase, merging = false)
        val remaining = initial.remainingMotion(phase, 0f)
        assertTrue(remaining > .55f)
        val closed = selectionPillFrame(0f, merging = true)
        assertEquals(initial, initial.blendTo(closed, 0f))
        assertTrue(initial.blendTo(closed, .5f).travel in .38f.. .46f)
    }

    @Test
    fun mergeDrainsTheLeftEndIntoTheRightAfterContact() {
        fun merge(t: Float) = selectionPillFrame(1f - t, merging = true)
        val frames = (0..100).map { merge(it / 100f) }
        assertTrue(merge(.06f).gap < SelectionPillGap)
        assertTrue(merge(.20f).neck > 0f)
        assertTrue(frames.zipWithNext().all { (a, b) -> b.gap <= a.gap && b.neck >= a.neck })
        val draining = merge(.49f)
        assertTrue(draining.height > 1f)
        assertTrue(draining.height * (1f - draining.taper) < .75f)
        assertTrue(frames.filter { it.separated }.all { it.taper == 0f })
        assertTrue(merge(.62f).neck == 1f && merge(.62f).taper > 0f)
        assertTrue((0..100).all { selectionPillFrame(it / 100f, merging = false).taper == 0f })
        assertTrue(merge(.72f).height > 1f)
        assertTrue(frames.drop(74).zipWithNext().all { (a, b) -> a.height >= b.height })
        assertEquals(selectionPillFrame(0f, merging = false), merge(1f))
        assertEquals(selectionPillFrame(1f, merging = false), merge(0f))
    }
}
