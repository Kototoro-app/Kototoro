package org.skepsun.kototoro.reader.translate.domain

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.os.SystemClock
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.reader.translate.data.OnnxModelManager

/**
 * Runs the real models, which are downloaded on first use, so it needs `-e ocrModels true`.
 * `-e ocrCrops <dir>` also reads every PNG in that directory with each recognizer and writes
 * `<recognizer>.tsv` (name, milliseconds, text) next to them; `-e ocrRecognizers hayai` limits the recognizers.
 */
@RunWith(AndroidJUnit4::class)
class CharSpotOcrDeviceTest {

    private val arguments = InstrumentationRegistry.getArguments()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val settings by lazy { AppSettings(context) }
    private val modelManager by lazy { OnnxModelManager(context, OkHttpClient(), settings) }

    @Before
    fun requireModels() = assumeTrue(arguments.getString("ocrModels") == "true")

    @Test
    fun readsVerticalBlockInColumnOrder() = runBlocking {
        val bitmap = page(300, 400) { drawColumns(this, 60, 40, listOf("今日はとても", "いい天気です", "ね！？")) }
        val recognizer = CharSpotOcrReaderTextRecognizer(modelManager)
        val region = TextRegion(Rect(40, 20, 260, 380), detectorId = "text_block:test")

        val block = recognizer.recognize(bitmap, listOf(region)).single()

        assertEquals("今日はとてもいい天気ですね!?", block.text.replace('！', '!').replace('？', '?'))
        assertEquals("text_block:test", block.detectorId)
        // A blank area must be dropped instead of failing on empty model outputs.
        assertEquals(0, recognizer.recognize(page(200, 200) {}, listOf(TextRegion(Rect(0, 0, 200, 200)))).size)
    }

    @Test
    fun hayaiReadsMultiLineBlocks() = runBlocking {
        val bitmap = page(700, 700) {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                textSize = GLYPH_SIZE
            }
            listOf("Where did", "you go?").forEachIndexed { row, line -> drawText(line, 60f, 100f + row * 54, paint) }
            listOf("어디에", "갔었어?").forEachIndexed { row, line -> drawText(line, 400f, 500f + row * 54, paint) }
        }
        val regions = listOf(Rect(40, 50, 300, 180), Rect(380, 450, 600, 580)).map { TextRegion(it) }

        val blocks = HayaiOcrReaderTextRecognizer(modelManager).recognize(bitmap, regions)

        assertEquals(listOf("Where did you go?", "어디에 갔었어?"), blocks.map { it.text.replace('\n', ' ') })
    }

    @Test
    fun baberuReadsColumn() = runBlocking {
        val bitmap = page(160, 400) { drawColumns(this, 50, 30, listOf("わかりました")) }

        val block = BaberuOcrReaderTextRecognizer(modelManager)
            .recognize(bitmap, listOf(TextRegion(Rect(30, 20, 120, 360)))).single()

        assertEquals("わかりました", block.text)
    }

    @Test
    fun groupsDetectedLinesPerBubbleBeforeReading() = runBlocking {
        val bitmap = page(1000, 1400) {
            drawColumns(this, 640, 100, listOf("明日の朝は", "早く起きて", "ください"))
            drawColumns(this, 120, 800, listOf("わかりました", "先生"))
        }
        val lines = DefaultDbNetTextDetector(settings, modelManager).detect(bitmap)
        val density = context.resources.displayMetrics.density
        val coordinator = ReaderTextMergeCoordinator(
            shouldMergeFragments = ReaderTextMergeRules { (it * density).toInt().coerceAtLeast(1) }::shouldMerge,
            mergeRects = { rects -> Rect(rects.first()).apply { rects.forEach(::union) } },
            composeMergedText = { _, _ -> "" },
        )

        val blocks = coordinator.mergeRegions(lines)
        val texts = CharSpotOcrReaderTextRecognizer(modelManager).recognize(bitmap, blocks).map { it.text }

        Log.i(TAG, "lines=${lines.size} blocks=${blocks.size} texts=$texts")
        assertEquals(setOf("明日の朝は早く起きてください", "わかりました先生"), texts.toSet())
    }

    @Test
    fun readsProvidedCrops() = runBlocking {
        val directory = arguments.getString("ocrCrops")?.let(::File)
        assumeTrue(directory != null)
        val crops = checkNotNull(directory).listFiles { file -> file.extension == "png" }.orEmpty().sorted()
        check(crops.isNotEmpty()) { "No PNG crops in $directory" }
        val recognizers = mapOf(
            "charspot" to CharSpotOcrReaderTextRecognizer(modelManager),
            "mangaocr" to MangaOcrReaderTextRecognizer(modelManager),
            "hayai" to HayaiOcrReaderTextRecognizer(modelManager),
        ).filterKeys { it in (arguments.getString("ocrRecognizers") ?: "charspot,mangaocr,hayai").split(',') }
        for ((name, recognizer) in recognizers) {
            // Load the session outside the timing.
            recognizer.recognize(page(64, 64) {}, listOf(TextRegion(Rect(0, 0, 64, 64))))
            val rows = crops.map { file ->
                val bitmap = checkNotNull(BitmapFactory.decodeFile(file.path)) { "Cannot decode $file" }
                val region = TextRegion(Rect(0, 0, bitmap.width, bitmap.height))
                val start = SystemClock.elapsedRealtimeNanos()
                val text = recognizer.recognize(bitmap, listOf(region)).joinToString("") { it.text }
                val millis = (SystemClock.elapsedRealtimeNanos() - start) / 1_000_000.0
                bitmap.recycle()
                "${file.nameWithoutExtension}\t$millis\t${text.replace(Regex("\\s"), "")}"
            }
            File(directory, "$name.tsv").writeText(rows.joinToString("\n"))
        }
    }

    private fun page(width: Int, height: Int, draw: Canvas.() -> Unit): Bitmap =
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { bitmap ->
            Canvas(bitmap).apply {
                drawColor(Color.WHITE)
                draw()
            }
        }.copy(Bitmap.Config.HARDWARE, false) // What the app gets when it decodes a page file.

    /** Draws vertical text whose first column is the rightmost one. */
    private fun drawColumns(canvas: Canvas, left: Int, top: Int, columns: List<String>) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = GLYPH_SIZE
            textLocale = java.util.Locale.JAPAN
        }
        columns.forEachIndexed { index, column ->
            val x = left + (columns.size - 1 - index) * GLYPH_SIZE * 1.25f
            column.forEachIndexed { row, char ->
                canvas.drawText(char.toString(), x, top + (row + 1) * GLYPH_SIZE * 1.05f, paint)
            }
        }
    }

    private companion object {
        const val TAG = "CharSpotOcrDeviceTest"
        const val GLYPH_SIZE = 44f
    }
}
