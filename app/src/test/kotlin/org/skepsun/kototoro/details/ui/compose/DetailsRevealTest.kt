package org.skepsun.kototoro.details.ui.compose

import androidx.compose.animation.EnterExitState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.prefs.InterfaceStyle
import org.skepsun.kototoro.core.prefs.ListToDetailsTransition
import org.skepsun.kototoro.core.ui.compose.CoverFlight
import org.skepsun.kototoro.core.ui.compose.CoverPath
import org.skepsun.kototoro.core.ui.compose.GlassDetailsMotion
import org.skepsun.kototoro.main.ui.navigation3.shouldRevealDetails

class DetailsRevealTest {
    @Test
    fun `only the iOS hero preference uses the staged or motionless route`() {
        for (reduced in listOf(false, true)) {
            val hero = ListToDetailsTransition.HERO_EXPAND
            assertEquals(reduced, GlassDetailsMotion.create(InterfaceStyle.IOS, hero, reduced)?.reduced)
            assertNull(GlassDetailsMotion.create(InterfaceStyle.MATERIAL_3_EXPRESSIVE, hero, reduced))
            assertNull(GlassDetailsMotion.create(InterfaceStyle.IOS, ListToDetailsTransition.LEGACY_SLIDE, reduced))
        }
    }

    @Test
    fun `only the original push and its return own the details reveal`() {
        assertTrue(shouldRevealDetails(covered = false, shown = false, state = EnterExitState.PreEnter))
        assertTrue(shouldRevealDetails(covered = false, shown = true, state = EnterExitState.Visible))
        assertTrue(shouldRevealDetails(covered = false, shown = true, state = EnterExitState.PostExit))
        assertFalse(shouldRevealDetails(covered = true, shown = true, state = EnterExitState.Visible))
        assertFalse(shouldRevealDetails(covered = false, shown = true, state = EnterExitState.PreEnter))
    }

    private val grid = Rect(540f, 1330f, 1050f, 2050f)
    private val poster = Rect(40f, 430f, 340f, 854f)
    private val flight = CoverPath(grid, poster, lift = 24f)

    private fun motion(scale: Float, speed: Int = 100, reduced: Boolean = false) = requireNotNull(
        GlassDetailsMotion.create(InterfaceStyle.IOS, ListToDetailsTransition.HERO_EXPAND, reduced, scale, speed),
    )

    @Test
    fun `system animator scales cancel out for each speed and both directions`() {
        for (speed in 50..200 step 5) {
            val factor = 100f / speed
            for (scale in listOf(0.25f, 0.5f, 1f, 1.5f, 2f, 5f, 10f)) {
                val clock = motion(scale, speed)
                val rounding = scale / 2f + 0.001f
                assertEquals(450f * factor, clock.openDuration * scale, rounding)
                assertEquals(385f * factor, clock.coverDuration * scale, rounding)
                assertEquals(280f * factor, clock.returnDuration * scale, rounding)
                assertTrue(clock.returnDuration < clock.coverDuration)
                assertTrue(clock.coverDuration < clock.openDuration)
            }
        }
    }

    @Test
    fun `speed is bounded and does not reactivate disabled animations`() {
        assertTrue(motion(0f, 200).reduced)
        assertTrue(motion(1f, 50, reduced = true).reduced)
        assertEquals(900, motion(1f, Int.MIN_VALUE).openDuration)
        assertEquals(450, motion(1f).openDuration)
        assertEquals(225, motion(1f, Int.MAX_VALUE).openDuration)
        assertEquals(560, motion(1f, 50).returnDuration)
        assertEquals(140, motion(1f, 200).returnDuration)
    }

    @Test
    fun `cover leads horizontally and lands without overshooting`() {
        assertEquals(grid, flight.at(0f))
        assertEquals(poster, flight.at(GlassDetailsMotion.CoverMillis.toFloat()))
        assertEquals(poster, flight.at(GlassDetailsMotion.OpenMillis.toFloat()))
        val mid = flight.at(150f)
        val x = (grid.left - mid.left) / (grid.left - poster.left)
        val y = (grid.top - mid.top) / (grid.top - poster.top)
        assertTrue(x > y)
        var previous = grid
        for (ms in 1..GlassDetailsMotion.OpenMillis) {
            val current = flight.at(ms.toFloat())
            assertTrue(current.left in poster.left..previous.left)
            assertTrue(current.top in poster.top..previous.top)
            assertTrue(current.width > 0 && current.height > 0)
            previous = current
        }
    }

    @Test
    fun `background obscures the origin before the new text is legible`() {
        for (group in RevealGroup.entries) {
            assertEquals(0f, group.opacity(0f))
            assertEquals(1f, group.opacity(GlassDetailsMotion.OpenMillis.toFloat()))
            assertEquals(0f, group.opacity(group.start.toFloat()))
            assertEquals(1f, group.opacity(group.end.toFloat()))
        }
        for (ms in 0..200) {
            val origin = 1f - RevealGroup.Artwork.opacity(ms.toFloat())
            assertTrue(origin * RevealGroup.Title.opacity(ms.toFloat()) < 0.04f)
        }
        assertTrue(RevealGroup.Title.opacity(250f) > RevealGroup.Metadata.opacity(250f))
        assertTrue(RevealGroup.Metadata.opacity(250f) > RevealGroup.Description.opacity(250f))
        assertTrue(RevealGroup.Description.opacity(250f) > RevealGroup.Tags.opacity(250f))
    }

    @Test
    fun `crossing the cover starts each fade at zero even on a long diagonal`() {
        val title = Rect(385f, 415f, 1040f, 815f)
        val card = Rect(30f, 890f, 1050f, 1150f)
        for ((group, area) in listOf(RevealGroup.Title to title, RevealGroup.Metadata to card)) {
            val onset = group.onset(flight, area, rtl = false)
            assertTrue(onset > group.start)
            assertEquals(0f, group.fraction(onset.toFloat(), onset))
            assertEquals(1f, group.fraction(GlassDetailsMotion.OpenMillis.toFloat(), onset))
            assertTrue(group.fraction(onset + 18f, onset) < 0.15f)
            for (ms in onset..GlassDetailsMotion.OpenMillis) {
                assertFalse(flight.at(ms.toFloat()).overlaps(area))
            }
        }
    }

    @Test
    fun `mirrored flight and an adjacent video action group use their own clearance`() {
        fun Rect.mirror() = Rect(1080f - right, top, 1080f - left, bottom)
        val title = Rect(385f, 415f, 1040f, 815f)
        val rtlFlight = CoverPath(grid.mirror(), poster.mirror(), flight.lift)
        // Width and left position ease separately. Test the edge facing the
        // title on each path, including the last millisecond before clearance.
        for (rtl in listOf(false, true)) {
            val path = if (rtl) rtlFlight else flight
            val area = if (rtl) title.mirror() else title
            val onset = RevealGroup.Title.onset(path, area, rtl)
            assertTrue(path.at(onset - 1f).overlaps(area))
            for (ms in GlassDetailsMotion.OpenMillis downTo onset) {
                assertFalse(path.at(ms.toFloat()).overlaps(area))
            }
            assertEquals(0f, RevealGroup.Title.fraction(onset.toFloat(), onset))
        }
        assertEquals(RevealGroup.Metadata.start, RevealGroup.Metadata.onset(flight, title, rtl = false))
    }

    @Test
    fun `a paused seek invalidates clearance on reflow retarget and direction changes`() {
        val clock = mutableFloatStateOf(212f)
        val cache = RevealOnsetCache(RevealGroup.Title)
        val owner = motion(1f).overlay
        val original = CoverFlight(flight)
        owner.flight = original
        val title = Rect(385f, 415f, 1040f, 815f)
        cache.place(title, clock)
        val onset = derivedStateOf { cache.resolve(owner.path, Offset.Zero, rtl = false) }
        val delayed = onset.value
        assertTrue(delayed > RevealGroup.Title.start)
        cache.place(title.translate(500f, 0f), clock)
        assertEquals(RevealGroup.Title.start, onset.value)
        cache.place(title, clock)
        assertEquals(delayed, onset.value)
        original.retarget(grid, poster.translate(200f, 0f))
        assertEquals(RevealGroup.Title.start, onset.value)
        owner.flight = CoverFlight(flight)
        original.retarget(grid, poster.translate(300f, 0f))
        assertEquals(delayed, onset.value)
        assertEquals(RevealGroup.Title.start, cache.resolve(owner.path, Offset.Zero, rtl = true))
        assertEquals(delayed, cache.resolve(owner.path, Offset.Zero, rtl = false))
        assertEquals(RevealGroup.Title.start, cache.resolve(owner.path, Offset(-500f, 0f), rtl = false))
    }

    @Test
    fun `non-monotonic upward arch into toolbar delays toolbar onset until arch clears`() {
        val sourceBelowToolbar = Rect(640f, 310f, 940f, 734f)
        val destJustBelowToolbar = Rect(40f, 262f, 340f, 686f)
        val archedFlight = CoverPath(sourceBelowToolbar, destJustBelowToolbar, lift = 24f)
        val toolbar = Rect(0f, 0f, 1080f, 260f)
        // Clear at nominal Toolbar.start (115 ms), then arcs into toolbar around 160 ms before clearing.
        assertTrue(archedFlight.at(RevealGroup.Toolbar.start.toFloat()).top >= toolbar.bottom)
        assertTrue(archedFlight.at(160f).top < toolbar.bottom)
        val onset = RevealGroup.Toolbar.onset(archedFlight, toolbar, rtl = false)
        assertTrue(onset > 160)
        for (ms in onset..GlassDetailsMotion.CoverMillis) {
            assertTrue(archedFlight.at(ms.toFloat()).top >= toolbar.bottom)
        }
    }

    @Test
    fun `origin navigation and floating bar clear before the dock enters`() {
        assertEquals(1f, GlassDetailsMotion.originChromeAlpha(0f))
        assertEquals(0.5f, GlassDetailsMotion.originChromeAlpha(60f))
        assertEquals(0f, GlassDetailsMotion.originChromeAlpha(120f))
        assertEquals(0f, GlassDetailsMotion.originChromeAlpha(RevealGroup.Dock.start.toFloat()))

        assertTrue(GlassDetailsMotion.shouldMountOriginChrome(null, directPushPending = true))
        assertFalse(GlassDetailsMotion.shouldMountOriginChrome(null, directPushPending = false))
        assertTrue(GlassDetailsMotion.shouldMountOriginChrome(0f, directPushPending = false))
        assertTrue(GlassDetailsMotion.shouldMountOriginChrome(119f, directPushPending = false))
        assertFalse(GlassDetailsMotion.shouldMountOriginChrome(120f, directPushPending = false))
        assertFalse(GlassDetailsMotion.shouldMountOriginChrome(450f, directPushPending = true))

        assertTrue(GlassDetailsMotion.shouldBlockTransparentInput(0f))
        assertTrue(GlassDetailsMotion.shouldBlockTransparentInput(0.049f))
        assertFalse(GlassDetailsMotion.shouldBlockTransparentInput(0.05f))
        assertFalse(GlassDetailsMotion.shouldBlockTransparentInput(1f))
    }

    @Test
    fun `return cover path takes off immediately and settles monotonically without overshooting`() {
        assertEquals(poster, flight.atReturn(0f))
        assertEquals(grid, flight.atReturn(1f))
        assertEquals(0f, GlassDetailsMotion.returnCoverFraction(0f))
        assertEquals(1f, GlassDetailsMotion.returnCoverFraction(1f))
        // Frame 1 (~3% of 280 ms) must already move visibly instead of stalling on a dead zone.
        assertTrue(GlassDetailsMotion.returnCoverFraction(0.03f) > 0.045f)
        // Decelerate into the grid slot (velocity drops toward zero near progress = 1).
        val startStep = GlassDetailsMotion.returnCoverFraction(0.05f) - GlassDetailsMotion.returnCoverFraction(0f)
        val endStep = GlassDetailsMotion.returnCoverFraction(1f) - GlassDetailsMotion.returnCoverFraction(0.95f)
        assertTrue(startStep > endStep * 5f)
        var previous = poster
        for (step in 1..100) {
            val current = flight.atReturn(step / 100f)
            assertTrue(current.left in previous.left..grid.left)
            assertTrue(current.top in previous.top..grid.top)
            assertTrue(current.width in previous.width..grid.width)
            assertTrue(current.height in previous.height..grid.height)
            previous = current
        }
    }

    @Test
    fun `return backdrop crossfades gradually across Back while foreground content clears early`() {
        val openMillis = GlassDetailsMotion.OpenMillis.toFloat()
        for (group in RevealGroup.entries) {
            assertEquals(1f, group.returnFraction(openMillis))
            assertEquals(1f, group.returnOpacity(openMillis))
            assertEquals(0f, group.returnFraction(0f))
            assertEquals(0f, group.returnOpacity(0f))
        }
        // Foreground details chrome/text dismisses before 40% of Back so it never fights the list.
        val fortyPercentBack = openMillis * 0.60f
        for (group in listOf(
            RevealGroup.Tags,
            RevealGroup.Frame,
            RevealGroup.Description,
            RevealGroup.Dock,
            RevealGroup.Metadata,
            RevealGroup.Title,
            RevealGroup.Toolbar,
        )) {
            assertEquals(0f, group.returnOpacity(fortyPercentBack), 0.001f, "$group should clear by 40% of Back")
        }
        // Artwork fades monotonically across nearly the whole return without a late brightness cliff.
        val steps = 28
        var prevArtwork = 1f
        var maxStepDrop = 0f
        for (step in 1..steps) {
            val millis = openMillis * (1f - step / steps.toFloat())
            val artwork = RevealGroup.Artwork.returnOpacity(millis)
            assertTrue(artwork <= prevArtwork, "Artwork return opacity must decrease monotonically")
            maxStepDrop = maxOf(maxStepDrop, prevArtwork - artwork)
            prevArtwork = artwork
        }
        assertTrue(maxStepDrop < 0.06f, "Expected gentle per-frame Artwork step (< 0.06), was $maxStepDrop")
        // Halfway through Back, the origin list is already meaningfully revealed (not locked behind an opaque wall).
        val midBackArtwork = RevealGroup.Artwork.returnOpacity(openMillis * 0.5f)
        assertTrue(midBackArtwork in 0.30f..0.55f, "Mid-Back Artwork opacity should be mid-crossfade, was $midBackArtwork")
    }
}
