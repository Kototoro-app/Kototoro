package org.skepsun.kototoro.core.ui.settings

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class SearchFieldValueSyncTest {

    @Test
    fun `initial query places cursor at end`() {
        val state = SearchFieldValueSyncState("the")
        assertEquals("the", state.value.text)
        assertEquals(TextRange(3), state.value.selection)
    }

    @Test
    fun `programmatic replacement places cursor at end`() {
        val state = SearchFieldValueSyncState("")
        state.syncExternalQuery("frieren")
        assertEquals("frieren", state.value.text)
        assertEquals(TextRange(7), state.value.selection)
    }

    @Test
    fun `delayed echoes do not overwrite newer local typing or cursor`() {
        val emitted = mutableListOf<String>()
        val state = SearchFieldValueSyncState("the")

        state.onValueChange(
            TextFieldValue(text = "the ", selection = TextRange(4), composition = TextRange(0, 3)),
            emitted::add,
        )
        state.onValueChange(
            TextFieldValue(text = "the a", selection = TextRange(5), composition = TextRange(4, 5)),
            emitted::add,
        )

        // Host echoes the earlier intermediate text; newer local input & composing range stay intact.
        state.syncExternalQuery("the ")
        assertEquals("the a", state.value.text)
        assertEquals(TextRange(5), state.value.selection)
        assertEquals(TextRange(4, 5), state.value.composition)
        assertEquals(listOf("the ", "the a"), emitted)

        // Selection-only change does not re-emit query.
        state.onValueChange(
            TextFieldValue(text = "the a", selection = TextRange(2)),
            emitted::add,
        )
        assertEquals(listOf("the ", "the a"), emitted)
    }

    @Test
    fun `clear resets local value immediately and notifies host`() {
        val emitted = mutableListOf<String>()
        val state = SearchFieldValueSyncState("one piece")

        state.clear(emitted::add)
        assertEquals("", state.value.text)
        assertEquals(TextRange.Zero, state.value.selection)
        assertEquals(listOf(""), emitted)

        // Late echo of empty query leaves state clean.
        state.syncExternalQuery("")
        assertEquals("", state.value.text)
    }
}
