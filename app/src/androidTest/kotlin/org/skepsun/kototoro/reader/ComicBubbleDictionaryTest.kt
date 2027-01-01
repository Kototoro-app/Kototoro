package org.skepsun.kototoro.reader

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.BaseApp
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.core.nav.ReaderIntent
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.dictionary.DictionaryDocument
import org.skepsun.kototoro.core.dictionary.StarDictLibrary
import org.skepsun.kototoro.local.data.input.LocalContentParser
import org.skepsun.kototoro.reader.ui.ReaderActivity
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.inject.Inject

@RunWith(AndroidJUnit4::class)
@HiltAndroidTest
class ComicBubbleDictionaryTest {
    @get:Rule val hiltRule = HiltAndroidRule(this)
    @Inject lateinit var settings: AppSettings
    @Inject lateinit var dictionaries: StarDictLibrary
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val context = inst.targetContext

    @Test
    fun holdAndSlideUsesReleasedRegionForRealOfflineOcrAndLookup() {
        Assume.assumeFalse(EditionProfile.isPure)
        hiltRule.inject()
        val entry = EntryPointAccessors.fromApplication(context, BaseApp.BaseAppEntryPoint::class.java)
        entry.ireaderExtensionManager()
        entry.cloudstreamRuntimeManager()
        entry.imageLoader()
        com.github.tvbox.osc.base.App.init(context)
        val book = File.createTempFile("offline-bubble-", ".cbz", context.cacheDir)
        val word = "lily"
        val definition = "A flowering plant with large, trumpet-shaped blooms."
        val title = "Botany glossary"
        val markerId = java.util.UUID.randomUUID()
        val image = Bitmap.createBitmap(800, 1200, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(image)
        val ink = Paint(Paint.ANTI_ALIAS_FLAG)
        canvas.drawColor(Color.WHITE)
        ink.color = Color.rgb(25, 212, 165)
        canvas.drawRect(20f, 300f, 40f, 900f, ink)
        ink.color = Color.BLACK
        ink.textSize = 38f
        ink.textAlign = Paint.Align.CENTER
        canvas.drawText("rose", 240f, 610f, ink)
        canvas.drawText(word, 560f, 610f, ink)
        ZipOutputStream(book.outputStream()).use { out ->
            out.putNextEntry(ZipEntry("001.png")); image.compress(Bitmap.CompressFormat.PNG, 100, out); out.closeEntry()
        }
        image.recycle()
        val idx = word.encodeToByteArray() + byteArrayOf(0,0,0,0,0,0,0,0,definition.length.toByte())
        val ifo = "StarDict's dict ifo file\nversion=2.4.2\nbookname=$title\ndescription=$markerId\nwordcount=1\nidxfilesize=${idx.size}\nsametypesequence=m\n"
        val oldSmart = settings.isReaderSmartZoomEnabled
        val oldLookup = settings.isReaderBubbleDictionaryEnabled
        val oldLang = settings.readerTranslationSourceLanguage
        val oldLookupLang = settings.readerBubbleOcrLanguage
        val oldScene = settings.isExperimentalPagedSceneReaderEnabled
        val oldWebtoon = settings.isExperimentalSceneReaderEnabled
        var fixtureDictionaryId: String? = null
        try {
            runBlocking {
                val previousIds = dictionaries.dictionaries().map { it.id }.toSet()
                dictionaries.import(mapOf("ifo" to ifo.encodeToByteArray(), "idx" to idx,
                    "dict" to definition.encodeToByteArray()).map { (ext, bytes) ->
                    DictionaryDocument("fixture.$ext") { bytes.inputStream() }
                })
                fixtureDictionaryId = dictionaries.dictionaries().single { it.name == title && it.id !in previousIds }.id
            }
            settings.isReaderSmartZoomEnabled = true
            settings.isReaderBubbleDictionaryEnabled = false
            settings.isExperimentalPagedSceneReaderEnabled = false
            settings.isExperimentalSceneReaderEnabled = false
            settings.readerTranslationSourceLanguage = "ja"
            settings.readerBubbleOcrLanguage = "en"
            val manga = runBlocking { LocalContentParser(book).getContent(withDetails = true).manga }
            ActivityScenario.launch<ReaderActivity>(ReaderIntent.Builder(context).manga(manga).incognito().build().intent).use {
                // Locate the synthetic green ruler on the actual decoded page (not the dialog or a fabricated coordinate).
                var marker: Rect? = null
                val deadline = SystemClock.uptimeMillis() + 25000
                while (marker == null && SystemClock.uptimeMillis() < deadline) {
                    val shot = inst.uiAutomation.takeScreenshot()
                    if (shot != null) {
                        try {
                            val box = Rect()
                            for (y in 0 until shot.height step 4) for (x in 0 until shot.width step 4) {
                                val c = shot.getPixel(x, y)
                                if (Color.red(c) in 14..35 && Color.green(c) in 200..222 && Color.blue(c) in 152..176) box.union(x, y, x + 1, y + 1)
                            }
                            if (box.height() > 100 && box.width() in 3..(box.height()/8)) marker = box
                        } finally { shot.recycle() }
                    }
                    SystemClock.sleep(150)
                }
                val ruler = requireNotNull(marker) { "Original page was not rendered" }
                val scale = ruler.height() / 600f
                val y = ruler.exactCenterY()
                val x1 = ruler.exactCenterX() + (240 - 30) * scale
                val x2 = ruler.exactCenterX() + (560 - 30) * scale
                fun holdAndSlide() {
                    val start = SystemClock.uptimeMillis()
                    touch(start,MotionEvent.ACTION_DOWN,x1,y); SystemClock.sleep(850)
                    repeat(8) { n -> touch(start,MotionEvent.ACTION_MOVE,x1+(x2-x1)*(n+1)/8,y);SystemClock.sleep(32) }
                    touch(start,MotionEvent.ACTION_UP,x2,y)
                }
                holdAndSlide()
                SystemClock.sleep(400)
                assertNull(lookup(inst.uiAutomation.rootInActiveWindow, context.getString(R.string.bubble_lookup_action), true))
                settings.isReaderBubbleDictionaryEnabled = true
                SystemClock.sleep(850)
                holdAndSlide()
                awaitLabel(word)
                saveScreenshot("bubble-dictionary-selection.png")
                assertEquals("ja", settings.readerTranslationSourceLanguage)
                click(awaitLabel(context.getString(R.string.bubble_lookup_action)))
                awaitLabel(definition)
                saveScreenshot("bubble-dictionary-result.png")
                click(awaitLabel(context.getString(R.string.close)))
            }
        } finally {
            settings.isReaderSmartZoomEnabled = oldSmart
            settings.isReaderBubbleDictionaryEnabled = oldLookup
            settings.isExperimentalPagedSceneReaderEnabled = oldScene
            settings.isExperimentalSceneReaderEnabled = oldWebtoon
            settings.readerTranslationSourceLanguage = oldLang
            settings.readerBubbleOcrLanguage = oldLookupLang
            fixtureDictionaryId?.let { runBlocking { dictionaries.remove(it) } }
            book.delete()
        }
    }
    private fun saveScreenshot(name: String) {
        val shot = inst.uiAutomation.takeScreenshot() ?: return
        try {
            File(context.cacheDir, name).outputStream().use { out ->
                shot.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
        } finally { shot.recycle() }
    }

    private fun lookup(node: AccessibilityNodeInfo?, label: String, exact: Boolean): AccessibilityNodeInfo? {
        if (node == null) return null
        if (listOfNotNull(node.text, node.contentDescription).any {
                if (exact) it.toString() == label else it.contains(label)
            }) return node
        return (0 until node.childCount).firstNotNullOfOrNull { lookup(node.getChild(it), label, exact) }
    }

    private fun awaitLabel(label: String, exact: Boolean = true): AccessibilityNodeInfo {
        val until = SystemClock.uptimeMillis() + 15000
        while (SystemClock.uptimeMillis() < until) {
            lookup(inst.uiAutomation.rootInActiveWindow, label, exact)?.let { return it }
            SystemClock.sleep(150)
        }
        error("Missing label: $label")
    }

    private fun click(node: AccessibilityNodeInfo) {
        val bounds = Rect().also(node::getBoundsInScreen)
        check(!bounds.isEmpty)
        val down = SystemClock.uptimeMillis()
        touch(down, MotionEvent.ACTION_DOWN, bounds.exactCenterX(), bounds.exactCenterY())
        touch(down, MotionEvent.ACTION_UP, bounds.exactCenterX(), bounds.exactCenterY())
        SystemClock.sleep(350)
    }

    private fun touch(down: Long, action: Int, x: Float, y: Float) {
        val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
            .apply { source = InputDevice.SOURCE_TOUCHSCREEN }
        try {
            assertTrue(inst.uiAutomation.injectInputEvent(event, true))
        } finally {
            event.recycle()
        }
    }
}
