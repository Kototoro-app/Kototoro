package org.skepsun.kototoro.reader.ui.compose

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.IntSize
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SmartZoomTest {
    @Test
    fun `lookup commits only an explicit lift while pressed and uses its final position`() {
        val lens = SmartZoomLens()
        val lifted = mutableListOf<Offset>()
        lens.onLift = { lifted.add(it) }
        val start = Offset(100f, 100f)
        val end = Offset(400f, 300f)
        lens.move(start)
        lens.release() // cancellation, pinch or gesture disposal
        assertTrue(lifted.isEmpty())
        lens.move(start)
        lens.move(end)
        lens.release(end)
        lens.release(end)
        assertEquals(listOf(end), lifted)
        assertFalse(lens.pressed)
    }

    @Test
    fun `lookup uses the balloon under release or just the bounded manual source area`() {
        val first = Rect(10f, 10f, 110f, 110f)
        val second = Rect(240f, 240f, 370f, 330f)
        val targets = smartZoomTargets(listOf(SmartZoomBox(first,true,.95f),SmartZoomBox(second,true,.95f)), 2f)
        val viewport = IntSize(720, 1200)
        assertEquals(second, bubbleLookupRegion(targets, second.center, viewport, 1f))
        val free = bubbleLookupRegion(emptyList(), Offset(710f, 1190f), viewport, 1f)
        assertTrue(free.width < viewport.width / 2 && free.height < viewport.height / 2)
        assertTrue(free.right <= viewport.width && free.bottom <= viewport.height)
    }

    @Test
    fun `lettering wins over its balloon and the balloon margin leads to it`() {
        fun box(left: Int, top: Int, right: Int, bottom: Int, isBalloon: Boolean = false) =
            SmartZoomBox(Rect(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat()), isBalloon, .9f)
        val targets = smartZoomTargets(listOf(
            box(0, 0, 200, 200, true), box(40, 40, 90, 100), box(110, 90, 160, 160),
            box(300, 0, 400, 100, true), box(500, 500, 540, 560),
        ), margin = 8f)
        fun at(x: Float, y: Float) = targets.at(Offset(x, y))?.focus
        assertEquals(Rect(40f, 40f, 90f, 100f), at(34f, 60f))
        assertEquals(Rect(110f, 90f, 160f, 160f), at(130f, 120f))
        assertEquals(Rect(40f, 40f, 160f, 160f), at(10f, 10f))
        assertEquals(Rect(300f, 0f, 400f, 100f), at(350f, 50f))
        assertEquals(Rect(500f, 500f, 540f, 560f), at(520f, 530f))
        assertEquals(null, at(450f, 300f))
    }

    @Test
    fun `the lettering under the finger wins over a smaller neighbour`() {
        val upper = Rect(0f, 0f, 200f, 60f)
        val lower = Rect(50f, 64f, 150f, 84f)
        val targets = smartZoomTargets(listOf(upper, lower).map { SmartZoomBox(it, false, .9f) }, margin = 8f)
        fun at(y: Float) = targets.at(Offset(100f, y))?.focus
        assertEquals(upper, at(58f))
        assertEquals(upper, at(61f))
        assertEquals(lower, at(63f))
        assertEquals(lower, at(66f))
    }

    @Test
    fun `a second look settles what the first one was not sure of`() {
        fun text(rect: Rect, score: Float) = SmartZoomBox(rect, false, score)
        val view = IntSize(1080, 2340)
        val sure = Rect(100f, 100f, 300f, 200f)
        val faint = Rect(500f, 500f, 600f, 700f)
        val targets = smartZoomTargets(listOf(text(sure, .8f), text(faint, .5f)), margin = 20f)
        val target = targets.at(faint.center)
        val area = checkNotNull(smartZoomCloseUp(target, faint.center, view))
        assertEquals(faint.center.x, area.center.x, .1f)
        assertTrue(area.width in 500f..650f)
        assertEquals(null, smartZoomCloseUp(targets.at(sure.center), sure.center, view))
        assertEquals(null, smartZoomCloseUp(target!!.copy(focus = Rect(0f, 0f, 900f, 900f)), faint.center, view))

        fun settled(point: Offset, vararg boxes: SmartZoomBox) =
            targets.settle(targets.at(point), point, boxes.toList(), 20f).at(point)
        assertEquals(null, settled(faint.center))
        assertEquals(null, settled(faint.center, text(sure, .9f)))
        // Seen again and a little longer.
        val longer = Rect(500f, 500f, 600f, 760f)
        assertEquals(longer, settled(faint.center, text(longer, .7f))?.focus)
        assertTrue(settled(faint.center, text(longer, .7f))!!.sure)
        // Lettering that the first look missed is only trusted when it is clear, and lies under the finger.
        val missed = Rect(800f, 1000f, 900f, 1100f)
        assertEquals(missed, settled(missed.center, text(missed, .7f))?.focus)
        assertEquals(null, settled(missed.center, text(missed, .55f)))
        assertEquals(null, settled(Offset(790f, 1050f), text(missed, .7f)))
    }

    @Test
    fun `every screen shape becomes a similar amount of input`() {
        assertEquals(IntSize(416, 896), smartZoomInputSize(IntSize(1080, 2340)))
        for (view in listOf(IntSize(1600, 2560), IntSize(2560, 1440), IntSize(420, 720), IntSize(3840, 1000))) {
            val input = smartZoomInputSize(view)
            assertEquals(0, input.width % 32 + input.height % 32)
            assertTrue(input.width * input.height in 320_000..430_000) { "$view became $input" }
        }
    }

    @Test
    fun `the input averages the picture drawn at twice its size`() {
        val white = 0xFFFFFFFF.toInt()
        val black = 0xFF000000.toInt()
        val pixels = intArrayOf(white, white, black, white, white, white, black, black)
        assertEquals(listOf(1f, .25f), smartZoomInput(pixels, IntSize(2, 1)).map { Math.round(it * 100) / 100f })
    }

    @Test
    fun `cells that agree become one box and a balloon needs a trace of lettering`() {
        val input = IntSize(64, 64)
        val scores = FloatArray(2 * 64)
        val edges = FloatArray(8 * 64)
        fun report(plane: Int, column: Int, row: Int, score: Float, box: Rect) {
            val cell = row * 8 + column
            scores[plane * 64 + cell] = score
            val x = column * 8 + 4f
            val y = row * 8 + 4f
            listOf(x - box.left, y - box.top, box.right - x, box.bottom - y)
                .forEachIndexed { side, value -> edges[(plane * 4 + side) * 64 + cell] = value }
        }
        report(0, 1, 1, .8f, Rect(4f, 4f, 20f, 20f))
        report(0, 2, 1, .8f, Rect(4f, 4f, 22f, 20f))
        report(1, 1, 1, .6f, Rect(0f, 0f, 28f, 28f))
        report(1, 6, 6, .6f, Rect(40f, 40f, 60f, 60f))
        val boxes = SmartZoomGrid(scores, edges).boxes(input, IntSize(128, 64))
        assertEquals(listOf(false, true), boxes.map { it.isBalloon })
        assertEquals(42f, boxes[0].rect.right, .01f)
        assertEquals(56f, boxes[1].rect.right, .01f)
    }

    @Test
    fun `lettering locks the focus while free magnification follows the pointer`() {
        val view = Size(400f, 800f)
        val bubble = Rect(130f, 300f, 220f, 380f)
        val point = Offset(166f, 333f)
        assertEquals(bubble.center, lensFrame(view, point, bubble, 1f).source)
        assertEquals(point, lensFrame(view, point, null, 1f).source)
        assertEquals(point, lensFrame(view, point, Rect(Offset.Zero, view), 1f).source)
    }

    @Test
    fun `window and source stay on screen and clear of the pointer`() {
        for (view in listOf(Size(360f, 840f), Size(1440f, 720f), Size(210f, 128f))) {
            for (x in listOf(0f, view.width / 2, view.width)) for (i in 0..100) {
                val finger = Offset(x, view.height * i / 100)
                val frame = lensFrame(view, finger, null, 2f)
                assertFalse(finger in frame.bounds)
                val sourceSize = frame.bounds.size / frame.zoom
                val origin = frame.source - Offset(sourceSize.width / 2, sourceSize.height / 2)
                for (box in listOf(frame.bounds, Rect(origin, sourceSize))) {
                    assertTrue(box.left >= -.01f && box.top >= -.01f && box.right <= view.width + .01f &&
                        box.bottom <= view.height + .01f) { "$box exceeds $view" }
                }
            }
        }
    }

    private val balloon = Rect(20f, 20f, 140f, 100f)
    private val lettering = Rect(60f, 45f, 100f, 75f)

    /** A white ellipse with a two-pixel edge and some letters; [extra] may paint over it. */
    private fun drawing(extra: (Int, Int) -> Int? = { _, _ -> null }) = IntArray(160 * 120) { i ->
        val x = i % 160
        val y = i / 160
        val dx = (x - 80) / 60f
        val dy = (y - 60) / 40f
        val d = dx * dx + dy * dy
        extra(x, y) ?: when {
            d > 1f -> 0x8899AA
            d > .9f -> 0
            Offset(x.toFloat(), y.toFloat()) in lettering && x % 6 < 3 -> 0
            else -> 0xFFFFFF
        }
    }

    @Test
    fun `the outline follows the balloon and keeps its tail`() {
        val tail = { x: Int, y: Int -> if (x in 74..86 && y in 94..108) 0xFFFFFF else null }
        for (extra in listOf({ _: Int, _: Int -> null }, tail)) {
            val bounds = checkNotNull(traceBalloon(drawing(extra), 160, 120, balloon, lettering)).bounds()
            assertEquals(20f, bounds.left, 4f)
            assertEquals(140f, bounds.right, 4f)
            assertEquals(20f, bounds.top, 4f)
            assertEquals(if (extra === tail) 109f else 100f, bounds.bottom, 5f)
        }
    }

    @Test
    fun `an open balloon has no outline and a joined one is closed at its box`() {
        val open = drawing { x, y -> if (Offset(x.toFloat(), y.toFloat()) in lettering && x % 6 < 3) 0 else 0xFFFFFF }
        assertEquals(null, traceBalloon(open, 160, 120, balloon, lettering))
        val joined = drawing { x, y -> if (x > 130 && y in 52..68) 0xFFFFFF else null }
        val bounds = checkNotNull(traceBalloon(joined, 160, 120, balloon, lettering)).bounds()
        assertTrue(bounds.right < 152f) { "$bounds" }
    }

    @Test
    fun `a magnified balloon stays on screen and clear of the finger`() {
        for (view in listOf(Size(1080f, 2340f), Size(1600f, 2560f), Size(1440f, 720f))) {
            for (i in 0..100) {
                val box = Rect(Offset(view.width * .6f, view.height * i / 100 * .9f), Size(200f, view.height * .1f))
                val finger = box.center
                val frame = checkNotNull(balloonFrame(view, finger, box, 2f))
                assertFalse(finger in frame.bounds)
                assertTrue(frame.bounds.top >= 0f && frame.bounds.bottom <= view.height && frame.bounds.left >= 0f &&
                    frame.bounds.right <= view.width) { "${frame.bounds} exceeds $view" }
            }
        }
        assertEquals(null, balloonFrame(Size(1080f, 2340f), Offset.Zero, Rect(0f, 0f, 1000f, 900f), 2f))
    }
}
