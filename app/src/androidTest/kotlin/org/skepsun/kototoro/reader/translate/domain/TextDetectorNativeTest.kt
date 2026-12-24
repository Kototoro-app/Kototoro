package org.skepsun.kototoro.reader.translate.domain

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TextDetectorNativeTest {

    @Test
    fun preparePageScalesNormalizesAndPads() {
        assertTrue(TextDetectorNative.isAvailable)
        val bitmap = Bitmap.createBitmap(200, 100, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(255, 0, 51)) }

        val rgb = TextDetectorNative.preparePage(bitmap, width = 100, height = 50, paddedWidth = 256, paddedHeight = 256)

        val plane = 256 * 256
        val inside = 25 * 256 + 50
        assertEquals(1f, rgb[inside], 0.001f)
        assertEquals(-1f, rgb[plane + inside], 0.001f)
        assertEquals(51 / 127.5f - 1f, rgb[plane * 2 + inside], 0.001f)
        assertEquals(-1f, rgb[200 * 256 + 200], 0.001f)
    }

    @Test
    fun prepareStripsReadsRowsAndColumnsAlike() {
        val tall = Bitmap.createBitmap(10, 60, Bitmap.Config.ARGB_8888)
        val wide = Bitmap.createBitmap(60, 10, Bitmap.Config.RGB_565)
        for (along in 0 until 60) for (across in 0 until 10) {
            val color = if (along in 20 until 40) Color.WHITE else Color.BLACK
            tall.setPixel(across, along, color)
            wide.setPixel(along, across, color)
        }
        val tops = intArrayOf(0, 20)

        val fromTall = TextDetectorNative.prepareStrips(tall, false, tops, patchSize = 20, outputSize = 20)
        val fromWide = TextDetectorNative.prepareStrips(wide, true, tops, patchSize = 20, outputSize = 20)

        for (index in 0 until fromTall.capacity()) assertEquals(fromTall[index], fromWide[index], 0f)
        assertEquals(-1f, fromTall[5 * 20 + 5], 0f)
        assertEquals(1f, fromTall[5 * 20 + 15], 0f)
    }

    @Test
    fun findBoxesReturnsBoxAndMeanProbability() {
        val probabilities = FloatArray(64 * 64)
        val mask = ByteArray(64 * 64)
        for (y in 20..29) for (x in 10..49) {
            probabilities[y * 64 + x] = 0.8f
            mask[y * 64 + x] = 1
        }
        mask[0] = 1

        val box = TextDetectorNative.findBoxes(
            probabilities, mask, width = 64, height = 64, maxContours = 10, minPoints = 4, minSide = 3f,
        ).single()

        assertEquals(29.5, box.centerX, 0.01)
        assertEquals(24.5, box.centerY, 0.01)
        assertEquals(39.0, maxOf(box.width, box.height), 0.01)
        assertEquals(9.0, minOf(box.width, box.height), 0.01)
        assertEquals(0.8f, box.score, 0.001f)
    }
}
