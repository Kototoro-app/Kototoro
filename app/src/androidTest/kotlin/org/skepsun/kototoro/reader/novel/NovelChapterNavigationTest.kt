package org.skepsun.kototoro.reader.novel

import android.app.Activity
import android.app.Instrumentation
import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Rect
import android.net.Uri
import android.os.SystemClock
import android.provider.MediaStore
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.BaseApp
import org.skepsun.kototoro.core.dictionary.StarDictLibrary
import org.skepsun.kototoro.core.model.LocalNovelSource
import org.skepsun.kototoro.core.model.parcelable.ParcelableContent
import org.skepsun.kototoro.core.nav.AppRouter
import org.skepsun.kototoro.core.nav.ReaderIntent
import org.skepsun.kototoro.dictionary.importDictionaryDocuments
import org.skepsun.kototoro.dictionary.DictionaryRulesActivity
import org.skepsun.kototoro.history.data.HistoryRepository
import org.skepsun.kototoro.local.data.input.LocalContentParser
import org.skepsun.kototoro.reader.novel.compose.NovelComposeReaderUiState
import org.skepsun.kototoro.reader.novel.compose.NovelComposeReaderViewModel
import org.skepsun.kototoro.reader.ui.ReaderState

@RunWith(AndroidJUnit4::class)
@HiltAndroidTest
class NovelChapterNavigationTest {
    @get:Rule
    val hiltRule = HiltAndroidRule(this)
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val context = inst.targetContext
    @Inject lateinit var historyRepository: HistoryRepository

    @Before
    fun prepareAppGraph() {
        hiltRule.inject()
        val entry = EntryPointAccessors.fromApplication(context, BaseApp.BaseAppEntryPoint::class.java)
        entry.ireaderExtensionManager()
        entry.cloudstreamRuntimeManager()
        entry.imageLoader()
    }

    @Inject lateinit var offline: StarDictLibrary

    @Test
    @SdkSuppress(minSdkVersion = 29)
    fun importFromSettingsThenLookUpSelectedNovelWord() {
        com.github.tvbox.osc.base.App.init(context)
        val title = "Selection fixture ${java.util.UUID.randomUUID()}"
        val word = "moonflower"
        val definition = "A flower in the synthetic reader fixture."
        val index = "flower".encodeToByteArray() + byteArrayOf(0, 0, 0, 0, 0, 0, 0, 0, definition.length.toByte())
        val ifo = "StarDict's dict ifo file\nversion=2.4.2\nbookname=$title\nwordcount=1\n" +
            "idxfilesize=${index.size}\nsynwordcount=1\nsametypesequence=m\n"
        val alias = word.encodeToByteArray() + ByteArray(5)
        val compressed = java.io.ByteArrayOutputStream().also { bytes ->
            java.util.zip.GZIPOutputStream(bytes).use { it.write(definition.encodeToByteArray()) }
        }.toByteArray()
        val documents = mutableListOf<Uri>()
        val book = File.createTempFile("offline-selection-", ".txt", context.cacheDir)
        val resolver = context.contentResolver
        val stem = book.nameWithoutExtension
        try {
            for ((ext, bytes) in mapOf("ifo" to ifo.encodeToByteArray(), "idx" to index,
                "dict.dz" to compressed, "syn" to alias)) {
                val uri = requireNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, "$stem.$ext")
                        put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
                    }))
                documents.add(uri)
                requireNotNull(resolver.openOutputStream(uri)).use { it.write(bytes) }
            }
            val clip = ClipData.newRawUri("Synthetic dictionary", documents.first()).apply {
                documents.drop(1).forEach { addItem(ClipData.Item(it)) }
            }
            // Exercise the production launcher and result callback with real resolver-backed files.
            val monitor = inst.addMonitor(IntentFilter(Intent.ACTION_OPEN_DOCUMENT).apply {
                addDataType("*/*")
                addCategory(Intent.CATEGORY_OPENABLE)
            }, Instrumentation.ActivityResult(Activity.RESULT_OK, Intent().apply { clipData = clip }), true)
            try {
                ActivityScenario.launch<DictionaryRulesActivity>(Intent(context, DictionaryRulesActivity::class.java)).use {
                    click(awaitLabel(context.getString(R.string.offline_dictionaries)))
                    click(awaitLabel(context.getString(R.string.import_button)))
                    awaitLabel(title)
                    assertEquals(1, monitor.hits)
                }
            } finally {
                inst.removeMonitor(monitor)
            }

            // Use the same target at the beginning of the accessibility node and in the body;
            // device-specific wrapping can otherwise select the fixture heading.
            book.writeText(List(8) { word }.joinToString(" "))
            val local = runBlocking { LocalContentParser(book).getContent(withDetails = true).manga }
            val novel = local.copy(source = LocalNovelSource, chapters = local.chapters?.map { it.copy(source = LocalNovelSource) })
            val intent = Intent(context, NovelReaderActivity::class.java)
                .putExtra(AppRouter.KEY_MANGA, ParcelableContent(novel)).putExtra(AppRouter.KEY_ID, novel.id)
            ActivityScenario.launch<NovelReaderActivity>(intent).use { scenario ->
                awaitLabel(word, exact = false)
                if (snapshot(scenario).controlsVisible) scenario.onActivity { it.toggleUiVisibility() }
                inst.waitForIdleSync()
                val bounds = Rect().also(awaitLabel(word, exact = false)::getBoundsInScreen)
                val x = bounds.left + bounds.width() * 0.12f
                val y = bounds.top + 12 * context.resources.displayMetrics.density
                val down = SystemClock.uptimeMillis()
                touch(down, MotionEvent.ACTION_DOWN, x, y)
                SystemClock.sleep(800)
                touch(down, MotionEvent.ACTION_UP, x, y)
                awaitLabel(context.getString(R.string.copy))
                assertEquals(word, snapshot(scenario).textSelection?.text)
                click(awaitLabel(context.getString(R.string.novel_selection_dictionary)))
                awaitLabel(definition)
                click(awaitLabel(context.getString(R.string.close)))
                awaitLabel(word, exact = false)
            }
        } finally {
            runBlocking { offline.dictionaries().filter { it.name == title }.forEach { offline.remove(it.id) } }
            documents.forEach { resolver.delete(it, null, null) }
            book.delete()
        }
    }

    /** Optional real-pack check; push only the four public files to this QA app's own external files directory. */
    @Test
    @SdkSuppress(minSdkVersion = 29)
    fun importReferenceJMdictThroughAndroidDocuments() {
        org.junit.Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("verifyJMdict") == "true")
        val source = File(requireNotNull(context.getExternalFilesDir(null)), "stardict-verify")
        val privateDir = java.nio.file.Files.createTempDirectory(context.cacheDir.toPath(), "jmdict-check").toFile()
        val library = StarDictLibrary(privateDir)
        val documents = mutableListOf<Uri>()
        val resolver = context.contentResolver
        val stem = java.util.UUID.randomUUID().toString()
        try {
            for (ext in listOf("ifo", "idx", "dict.dz", "syn")) {
                val fixture = File(source, "JMdict-ja-en.$ext")
                require(fixture.isFile)
                val uri = requireNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, "$stem.$ext")
                        put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
                    }))
                documents.add(uri)
                requireNotNull(resolver.openOutputStream(uri)).use { out -> fixture.inputStream().use { it.copyTo(out) } }
            }
            runBlocking {
                importDictionaryDocuments(context, library, documents)
                assertEquals("JMdict-ja-en", library.dictionaries().single().name)
                val text = requireNotNull(library.lookup("〆")?.definition).text
                val digest = java.security.MessageDigest.getInstance("SHA-256").digest(text.encodeToByteArray())
                assertEquals("6db038b08748a367664d99bc187b892de1fc33d0c3d5de5c84d610375e948f0d",
                    digest.joinToString("") { "%02x".format(it) })
            }
        } finally {
            documents.forEach { resolver.delete(it, null, null) }
            privateDir.deleteRecursively()
        }
    }

    @Test
    fun openSelectedChapterThenNavigateForwardFromTheDirectory() {
        com.github.tvbox.osc.base.App.init(context)
        val prefs = context.getSharedPreferences("novel_reader_settings", Context.MODE_PRIVATE)
        val previousMode = prefs.getString("reading_mode", null)
        val book = File(context.cacheDir, "chapter-navigation-fixture").apply { mkdirs() }
        (1..35).forEach { i ->
            File(book, "Chapter %02d.txt".format(i)).writeText(
                "Fixture chapter $i.\n\n" + (1..(if (i == 29) 20 else 4)).joinToString("\n\n") { paragraph ->
                    "Synthetic paragraph $paragraph belongs to chapter $i. The next page must retain the chapter selected from the directory."
                },
            )
        }
        try {
            val local = runBlocking { LocalContentParser(book).getContent(withDetails = true).manga }
            val novel = local.copy(source = LocalNovelSource, chapters = local.chapters?.map { it.copy(source = LocalNovelSource) })
            val catalogue = requireNotNull(novel.chapters)
            assertEquals(35, catalogue.size)
            val initial = catalogue[24]
            val selected = catalogue[29]
            val successor = catalogue[30]
            for (mode in listOf(ReadingMode.SCROLL, ReadingMode.PAGED)) {
                prefs.edit().putString("reading_mode", mode.name).commit()
                val intent = Intent(context, NovelReaderActivity::class.java)
                    .putExtra(AppRouter.KEY_MANGA, ParcelableContent(novel)).putExtra(AppRouter.KEY_ID, novel.id)
                    .putExtra(ReaderIntent.EXTRA_STATE, ReaderState(initial.id, 0, 0))
                ActivityScenario.launch<NovelReaderActivity>(intent).use { scenario ->
                    awaitChapter(scenario, initial.id, 25)
                    // The title chip opens the production chapter directory at the current chapter.
                    showControls(scenario)
                    selectFromDirectory(scenario, requireNotNull(selected.title))
                    awaitChapter(scenario, selected.id, 30)
                    scenario.onActivity { it.switchChapterBy(1) }
                    awaitChapter(scenario, successor.id, 31)
                    scenario.onActivity { it.switchChapterBy(-1) }
                    awaitChapter(scenario, selected.id, 30)
                    if (mode == ReadingMode.SCROLL) {
                        // Initial chapter 30 is short. Dragging downward at the start must request
                        // chapter 29 rather than getting stuck because the list cannot scroll yet.
                        if (snapshot(scenario).controlsVisible) scenario.onActivity { it.toggleUiVisibility() }
                        repeat(4) {
                            if (snapshot(scenario).chapterId != catalogue[28].id) {
                                swipeReaderBackward()
                                SystemClock.sleep(600)
                            }
                        }
                        awaitChapter(scenario, catalogue[28].id, 29)
                    }
                }
            }
        } finally {
            prefs.edit().apply {
                if (previousMode == null) remove("reading_mode") else putString("reading_mode", previousMode)
            }.commit()
            book.deleteRecursively()
        }
    }

    @Test
    fun unavailableExplicitSelectionLeavesChapterDirectoryAndHistoryUnchanged() {
        com.github.tvbox.osc.base.App.init(context)
        val book = File(context.cacheDir, "missing-chapter-navigation-fixture").apply { mkdirs() }
        repeat(3) { index -> File(book, "Chapter 0${index + 1}.txt").writeText("Fixture chapter ${index + 1}.") }
        try {
            val local = runBlocking { LocalContentParser(book).getContent(withDetails = true).manga }
            val novel = local.copy(source = LocalNovelSource, chapters = local.chapters?.map { it.copy(source = LocalNovelSource) })
            val catalogue = requireNotNull(novel.chapters)
            val existing = catalogue[1]
            runBlocking {
                historyRepository.addOrUpdate(novel, existing.id, 0, 0, 0.5f, force = true)
            }
            val intent = Intent(context, NovelReaderActivity::class.java)
                .putExtra(AppRouter.KEY_MANGA, ParcelableContent(novel)).putExtra(AppRouter.KEY_ID, novel.id)
                .putExtra(ReaderIntent.EXTRA_STATE, ReaderState(Long.MIN_VALUE + 30, 0, 0))
            ActivityScenario.launch<NovelReaderActivity>(intent).use { scenario ->
                awaitLabel(context.getString(R.string.chapters))
                val state = snapshot(scenario)
                assertEquals(0L, state.chapterId)
                assertTrue(state.content.isBlank())
                assertTrue(state.chaptersSheetVisible)
                assertNull(state.position)
            }
            assertEquals(existing.id, runBlocking { historyRepository.getOne(novel)?.chapterId })
        } finally {
            book.deleteRecursively()
        }
    }

    private fun showControls(scenario: ActivityScenario<NovelReaderActivity>) {
        if (!snapshot(scenario).controlsVisible) scenario.onActivity { it.toggleUiVisibility() }
    }

    private fun selectFromDirectory(scenario: ActivityScenario<NovelReaderActivity>, selection: String) {
        click(awaitLabel(snapshot(scenario).workTitle, exact = false))
        awaitLabel(context.getString(R.string.chapters))
        var row = lookup(inst.uiAutomation.rootInActiveWindow, selection, exact = false)
        repeat(4) {
            if (row == null) {
                swipeDirectory()
                SystemClock.sleep(400)
                row = lookup(inst.uiAutomation.rootInActiveWindow, selection, exact = false)
            }
        }
        click(requireNotNull(row) { "Chapter row not visible: $selection" })
    }

    private fun swipeReaderBackward() {
        val bounds = Rect().also { inst.uiAutomation.rootInActiveWindow.getBoundsInScreen(it) }
        val x = bounds.exactCenterX()
        val y = bounds.height() * 0.3f
        val down = SystemClock.uptimeMillis()
        touch(down, MotionEvent.ACTION_DOWN, x, y)
        repeat(8) { i ->
            SystemClock.sleep(24)
            touch(down, MotionEvent.ACTION_MOVE, x, y + bounds.height() * 0.35f * (i + 1) / 8)
        }
        touch(down, MotionEvent.ACTION_UP, x, y + bounds.height() * 0.35f)
    }

    private fun snapshot(scenario: ActivityScenario<NovelReaderActivity>): NovelComposeReaderUiState {
        lateinit var state: NovelComposeReaderUiState
        scenario.onActivity { activity ->
            state = ViewModelProvider(activity)[NovelComposeReaderViewModel::class.java].uiState.value
        }
        return state
    }

    private fun awaitChapter(scenario: ActivityScenario<NovelReaderActivity>, chapterId: Long, number: Int) {
        val until = SystemClock.uptimeMillis() + 25000
        var state = snapshot(scenario)
        while (SystemClock.uptimeMillis() < until) {
            if (state.chapterId == chapterId && state.content.contains("Fixture chapter $number.") && !state.loading) {
                // Allow asynchronous boundary loads and viewport events to settle before checking.
                SystemClock.sleep(1500)
                state = snapshot(scenario)
                assertEquals("Late callback changed chapter", chapterId, state.chapterId)
                assertTrue(state.content.contains("Fixture chapter $number."))
                assertEquals(number - 1, state.currentChapterIndex)
                return
            }
            SystemClock.sleep(150)
            state = snapshot(scenario)
        }
        error("Expected chapter $number, was ${state.chapterTitle}: ${state.message?.text}")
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

    private fun swipeDirectory() {
        val bounds = Rect().also { inst.uiAutomation.rootInActiveWindow.getBoundsInScreen(it) }
        val x = bounds.exactCenterX()
        val y = bounds.height() * 0.88f
        val down = SystemClock.uptimeMillis()
        touch(down, MotionEvent.ACTION_DOWN, x, y)
        repeat(8) { i ->
            SystemClock.sleep(24)
            touch(down, MotionEvent.ACTION_MOVE, x, y - bounds.height() * 0.36f * (i + 1) / 8)
        }
        touch(down, MotionEvent.ACTION_UP, x, y - bounds.height() * 0.36f)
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
