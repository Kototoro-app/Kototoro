package org.skepsun.kototoro.reader.translate.domain

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReadablePixelsTest {

    private val software = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }

    @Test
    fun hardwareBitmapsAreCopied() {
        val hardware = software.copy(Bitmap.Config.HARDWARE, false)

        val pixel = hardware.useReadablePixels { it.getPixel(3, 3) }

        assertEquals(Color.RED, pixel)
        assertFalse(hardware.isRecycled)
    }

    @Test
    fun otherBitmapsAreUsedAsTheyAre() {
        software.useReadablePixels { assertSame(software, it) }

        assertFalse(software.isRecycled)
    }
}
