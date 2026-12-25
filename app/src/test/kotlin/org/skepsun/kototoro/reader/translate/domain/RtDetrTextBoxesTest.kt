package org.skepsun.kototoro.reader.translate.domain

import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.ints.shouldBeGreaterThanOrEqual
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.reader.translate.domain.RtDetrTextBoxes.Box
import org.skepsun.kototoro.reader.translate.domain.RtDetrTextBoxes.Slice

class RtDetrTextBoxesTest {

    @Test
    fun `ordinary pages and spreads are read whole`() {
        RtDetrTextBoxes.slices(764, 1200) shouldContainExactly listOf(Slice(0, 1200))
        RtDetrTextBoxes.slices(2400, 1600) shouldContainExactly listOf(Slice(0, 1600))
    }

    @Test
    fun `long strips are covered by overlapping slices`() {
        for (height in listOf(1601, 2100, 6000, 20_000)) {
            val slices = RtDetrTextBoxes.slices(800, height)
            slices.first().top shouldBe 0
            slices.last().bottom shouldBe height
            slices.forEach { it.bottom - it.top shouldBe 1200 }
            slices.zipWithNext { a, b -> (a.bottom - b.top) shouldBeGreaterThanOrEqual 399 }
        }
    }

    @Test
    fun `boxes are already in slice pixels`() {
        val boxes = RtDetrTextBoxes.decode(
            labels = longArrayOf(1, 2, 1, 1),
            boxes = floatArrayOf(
                100f, 200f, 180f, 420f,
                20f, 2f, 60f, 90f,
                0f, 0f, 500f, 500f,
                10f, 300f, 14f, 400f,
            ),
            scores = floatArrayOf(0.9f, 0.8f, 0.39f, 0.9f),
            slice = Slice(800, 2000),
            pageWidth = 800,
            pageHeight = 5000,
        )
        boxes shouldContainExactly listOf(
            Box(100, 1000, 180, 1220, 1, 0.9f),
            // Touches the top of a slice that is not the first one.
            Box(20, 802, 60, 890, 2, 0.8f, isCut = true),
        )
    }

    @Test
    fun `page edges do not count as cuts`() {
        fun decode(slice: Slice) = RtDetrTextBoxes.decode(
            longArrayOf(1), floatArrayOf(10f, 0f, 60f, 1200f), floatArrayOf(0.9f), slice, 764, 1200,
        ).single()
        decode(Slice(0, 1200)).isCut shouldBe false
    }

    @Test
    fun `complete boxes win over halves cut by a slice`() {
        val whole = Box(100, 900, 180, 1150, 1, 0.6f)
        val half = Box(100, 900, 180, 1000, 1, 0.95f, isCut = true)
        RtDetrTextBoxes.merge(listOf(half, whole)) shouldContainExactly listOf(whole)
    }

    @Test
    fun `text inside a bubble and neighbouring blocks are all kept`() {
        val bubble = Box(80, 80, 220, 420, 0, 0.95f)
        val text = Box(100, 100, 200, 400, 1, 0.9f)
        val neighbour = Box(195, 380, 300, 600, 1, 0.8f)
        val repeat = Box(102, 98, 201, 399, 2, 0.5f)
        RtDetrTextBoxes.merge(listOf(bubble, text, neighbour, repeat)) shouldContainExactlyInAnyOrder
            listOf(bubble, text, neighbour)
    }
}
