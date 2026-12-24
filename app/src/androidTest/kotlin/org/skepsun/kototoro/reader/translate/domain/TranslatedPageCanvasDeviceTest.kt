package org.skepsun.kototoro.reader.translate.domain

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class TranslatedPageCanvasDeviceTest {

    private fun page() = Bitmap.createBitmap(764, 1200, Bitmap.Config.ARGB_8888).apply {
        eraseColor(Color.WHITE)
        setHasAlpha(false)
    }

    private fun Bitmap.letter() = pageCanvas(this, 764, 1200).drawText(
        "八雷神也有心脏",
        300f,
        600f,
        Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 14f; color = Color.BLACK },
    )

    @Test
    fun textDrawnAfterEnlargingIsSharper() {
        val late = enlargeForText(page(), 1280).apply { letter() }
        val early = enlargeForText(page().apply { letter() }, 1280)
        assertEquals(1280, late.width)
        assertTrue(late.isMutable)
        // Stays opaque, so the result is still cached as JPEG.
        assertFalse(late.hasAlpha())
        assertTrue("late=${contrast(late)} early=${contrast(early)}", contrast(late) > contrast(early) * 1.2)
    }

    @Test
    fun widePageIsNotCopied() {
        val page = page()
        assertSame(page, enlargeForText(page, 720))
    }

    @Test
    fun upscaledFileBecomesDrawable() {
        val file = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "text-background-test.jpg")
        try {
            file.outputStream().use { page().compress(Bitmap.CompressFormat.JPEG, 92, it) }
            val background = checkNotNull(decodeTextBackground(file, 1280))
            assertEquals(1280, background.width)
            background.letter()
            file.writeText("not an image")
            assertEquals(null, decodeTextBackground(file, 1280))
        } finally {
            file.delete()
        }
    }

    /** Mean squared step between horizontal neighbours around the text. */
    private fun contrast(bitmap: Bitmap): Double {
        var sum = 0.0
        val y0 = bitmap.height * 580 / 1200
        val y1 = bitmap.height * 610 / 1200
        for (y in y0 until y1) {
            for (x in bitmap.width / 3 until bitmap.width * 2 / 3) {
                val step = Color.red(bitmap.getPixel(x, y)) - Color.red(bitmap.getPixel(x + 1, y))
                sum += step * step
            }
        }
        return sum
    }
}
