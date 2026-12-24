package org.skepsun.kototoro.reader.translate.domain

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.reader.translate.data.OnnxModelManager

/** Runs the real model, which is downloaded on first use, so it needs `-e ocrModels true`. */
@RunWith(AndroidJUnit4::class)
class DbNetLongImageDeviceTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val detector by lazy {
        val settings = AppSettings(context)
        DefaultDbNetTextDetector(settings, OnnxModelManager(context, OkHttpClient(), settings))
    }

    @Before
    fun requireModels() = assumeTrue(InstrumentationRegistry.getArguments().getString("ocrModels") == "true")

    @Test
    fun findsLinesAlongATallStrip() = assertFindsLines(
        width = 720,
        height = 9000,
        lines = listOf(100, 1700, 3300, 4900, 6500, 8800).map { 180 to it },
    )

    @Test
    fun findsLinesAlongAWideStrip() = assertFindsLines(
        width = 9000,
        height = 720,
        lines = listOf(100, 1700, 3300, 4900, 6500, 8400).map { it to 300 },
    )

    private fun assertFindsLines(width: Int, height: Int, lines: List<Pair<Int, Int>>) = runBlocking {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 44f
        }
        val expected = lines.map { (x, y) ->
            Rect(x, y, x + paint.measureText(TEXT).toInt(), y + 44)
        }
        val page = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { bitmap ->
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.WHITE)
            expected.forEach { canvas.drawText(TEXT, it.left.toFloat(), it.top + 38f, paint) }
        }.copy(Bitmap.Config.HARDWARE, false)

        val found = detector.detect(page).map { it.rect }.sortedBy { it.left + it.top }

        assertEquals("$found", expected.size, found.size)
        expected.zip(found).forEach { (want, got) ->
            assertTrue("$want is not covered by $got", got.contains(want.centerX(), want.centerY()))
            assertTrue("$want is not covered by $got", got.width() > want.width() * 0.9f)
            assertTrue("$got is much larger than $want", got.height() < want.height() * 2.5f)
        }
    }

    private companion object {
        const val TEXT = "明日の朝は早く起きて"
    }
}
