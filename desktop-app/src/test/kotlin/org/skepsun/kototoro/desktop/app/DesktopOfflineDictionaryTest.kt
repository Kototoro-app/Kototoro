package org.skepsun.kototoro.desktop.app

import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Image
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.skepsun.kototoro.core.dictionary.DictionaryDocument
import org.skepsun.kototoro.core.source.SourceChapter
import org.skepsun.kototoro.core.source.SourceRef
import org.skepsun.kototoro.core.ui.settings.OfflineDictionaryManager
import org.skepsun.kototoro.desktop.runtime.NovelBlock
import org.skepsun.kototoro.desktop.runtime.NovelRun

class DesktopOfflineDictionaryTest {
    @TempDir lateinit var directory: Path

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun importThenSelectAWordInTheReader() {
        val controller = DesktopController(runBlocking { DesktopSession.open(directory) })
        val word = "moonflower"
        val definition = "A synthetic definition."
        val idx = "flower".encodeToByteArray() + byteArrayOf(0, 0, 0, 0, 0, 0, 0, 0, definition.length.toByte())
        val info = "StarDict's dict ifo file\nversion=3.0.0\nwordcount=1\nidxfilesize=${idx.size}\n" +
            "bookname=Test dictionary\nsynwordcount=1\nsametypesequence=m\n"
        val compressed = java.io.ByteArrayOutputStream().also { bytes ->
            java.util.zip.GZIPOutputStream(bytes).use { it.write(definition.encodeToByteArray()) }
        }.toByteArray()
        val documents = mapOf("ifo" to info.encodeToByteArray(), "idx" to idx, "dict.dz" to compressed,
            "syn" to word.encodeToByteArray() + ByteArray(5))
            .map { (ext, bytes) -> DictionaryDocument("test.$ext") { bytes.inputStream() } }
        val chapter = SourceChapter(1, "Chapter", 1f, 0, "/1", null, 0L, null, SourceRef("TEST", "en", "NOVEL"))
        val blocks = listOf(NovelBlock.Paragraph(listOf(NovelRun(word, false, false))))
        val state = DesktopAppState(screen = DesktopScreen.NOVEL, chapter = chapter,
            novel = DesktopNovel(chapter, blocks, emptyMap(), startBlock = 0))
        try {
            runDesktopComposeUiTest(width = 720, height = 640) {
                var manage by mutableStateOf(true)
                var omitAlias = true
                setContent {
                    DesktopTheme {
                        if (manage) OfflineDictionaryManager(controller.offlineDictionaries,
                            { controller.offlineDictionaries.import(if (omitAlias) documents.dropLast(1) else documents) },
                            { manage = false })
                        else DesktopNovelReader(controller, state, closing = false)
                    }
                }
                onNodeWithTag("offline-import").performClick()
                val missingSyn = AndroidStrings["offline_dictionary_missing_synonyms"]
                waitUntil(timeoutMillis = 5000) { onAllNodesWithText(missingSyn).fetchSemanticsNodes().isNotEmpty() }
                runOnIdle { omitAlias = false }
                onNodeWithTag("offline-import").performClick()
                waitUntil(timeoutMillis = 5000) { onAllNodesWithText("Test dictionary").fetchSemanticsNodes().isNotEmpty() }
                onNodeWithText(AndroidStrings["close"]).performClick()
                onNodeWithText(word).performMouseInput { doubleClick(Offset(12f, center.y)) }
                onNodeWithText(word).performMouseInput { rightClick(Offset(12f, center.y)) }
                onNodeWithText(AndroidStrings["novel_selection_dictionary"]).performClick()
                waitUntil(timeoutMillis = 5000) { onAllNodesWithTag("offline-definition").fetchSemanticsNodes().isNotEmpty() }
                onNodeWithTag("offline-definition").assertTextEquals(definition)
                val output = Files.createDirectories(Path.of("build/reports/desktop-smoke")).resolve("novel-offline-lookup.png")
                val dialog = onNode(isRoot() and hasAnyDescendant(hasTestTag("offline-definition")))
                Image.makeFromBitmap(dialog.captureToImage().asSkiaBitmap()).use { image ->
                    image.encodeToData()?.use { Files.write(output, it.bytes) }
                }
            }
        } finally {
            runBlocking { controller.shutdown() }
        }
    }
}
