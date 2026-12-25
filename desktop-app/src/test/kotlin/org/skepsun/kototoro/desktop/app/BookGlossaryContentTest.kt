package org.skepsun.kototoro.desktop.app

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.dictionary.GlossarySuggestion
import org.skepsun.kototoro.reader.translate.ui.BookGlossaryActions
import org.skepsun.kototoro.reader.translate.ui.BookGlossaryContent
import org.skepsun.kototoro.reader.translate.ui.BookGlossaryState
import org.skepsun.kototoro.reader.translate.ui.GlossaryTerm

/** The shared glossary page the Android comic reader shows in a sheet. */
@OptIn(ExperimentalTestApi::class)
class BookGlossaryContentTest {
    private val calls = mutableListOf<String>()
    private val actions = object : BookGlossaryActions {
        override fun save(previous: GlossaryTerm?, term: GlossaryTerm) {
            calls += "save ${previous?.original} -> ${term.original}=${term.translation}"
        }
        override fun remove(term: GlossaryTerm) { calls += "remove ${term.original}" }
        override fun undoRemove() { calls += "undo" }
        override fun setAutomatic(value: Boolean) { calls += "auto $value" }
        override fun setPresets(value: Boolean) { calls += "presets $value" }
        override fun loadTrackerNames() { calls += "trackers" }
        override fun searchText() { calls += "text" }
        override fun toggle(suggestion: GlossarySuggestion) { calls += "toggle ${suggestion.original}" }
        override fun addSelected() { calls += "add" }
        override fun dismissSuggestions() { calls += "dismiss" }
        override fun retranslatePage() { calls += "page" }
        override fun retranslateChapter() { calls += "chapter" }
    }

    private fun show(state: BookGlossaryState, test: androidx.compose.ui.test.ComposeUiTest.() -> Unit) =
        runDesktopComposeUiTest(width = 420, height = 860) {
            setContent {
                DesktopTheme { Surface(Modifier.fillMaxSize()) { BookGlossaryContent(state, actions, onDismiss = {}) } }
            }
            test()
        }

    @Test
    fun `an unlinked work cannot ask the trackers but can get terms by hand`() = show(BookGlossaryState()) {
        onNodeWithTag("book-glossary-trackers").assertIsNotEnabled()
        onNodeWithTag("book-glossary-search").assertDoesNotExist()
        onNodeWithTag("book-glossary-add").performClick()
        onNodeWithTag("book-glossary-save").assertIsNotEnabled()
        onNodeWithTag("book-glossary-original").performTextInput("ベル")
        onNodeWithTag("book-glossary-translation").performTextInput("贝儿")
        onNodeWithTag("book-glossary-save").performClick()
        assertEquals(listOf("save null -> ベル=贝儿"), calls)
    }

    @Test
    fun `names without a translation are filled in, the others are chosen`() = show(
        BookGlossaryState(
            suggestions = listOf(GlossarySuggestion("若雲", "若云", true), GlossarySuggestion("アクラ", "", false)),
            selected = setOf("若雲"),
            trackers = listOf("Bangumi"),
        ),
    ) {
        onNodeWithText("若雲").performClick()
        onNodeWithTag("book-glossary-add-selected").performClick()
        onNodeWithText("アクラ").performClick()
        onNodeWithTag("book-glossary-translation").performTextInput("阿库拉")
        onNodeWithTag("book-glossary-save").performClick()
        assertEquals(listOf("toggle 若雲", "add", "save null -> アクラ=阿库拉"), calls)
    }

    @Test
    fun `getting names without asking can be turned off`() = show(BookGlossaryState(isAutomatic = true)) {
        onNodeWithTag("book-glossary-auto").performClick()
        onNodeWithTag("book-glossary-presets").assertDoesNotExist()
        assertEquals(listOf("auto false"), calls)
    }

    @Test
    fun `the built-in terms can be turned on where there are some`() = show(BookGlossaryState(presets = false)) {
        onNodeWithTag("book-glossary-presets").performClick()
        assertEquals(listOf("presets true"), calls)
    }

    @Test
    fun `an existing term is changed in place`() = show(
        BookGlossaryState(terms = listOf(GlossaryTerm("紫黒", "紫黑")), isChanged = true),
    ) {
        onNodeWithText("紫黒").performClick()
        onNodeWithTag("book-glossary-translation").performTextInput("!")
        onNodeWithTag("book-glossary-save").performClick()
        assertEquals("紫黒", calls.single().substringAfter("save ").substringBefore(" ->"))
    }
}
