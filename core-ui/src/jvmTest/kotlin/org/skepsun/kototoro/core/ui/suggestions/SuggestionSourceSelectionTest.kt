package org.skepsun.kototoro.core.ui.suggestions

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class SuggestionSourceSelectionTest {

    @Test
    fun `bulk changes affect only matching sources and keep unavailable selections`() {
        val draft = setOf("visible-checked", "hidden", "uninstalled")
        val visible = setOf("visible-checked", "visible-unchecked")

        assertEquals(draft + "visible-unchecked", draft.withVisibleSources(visible, checked = true))
        assertEquals(setOf("hidden", "uninstalled"), draft.withVisibleSources(visible, checked = false))
        assertEquals(draft, draft.withVisibleSources(emptySet(), checked = true))
        assertEquals(draft, draft.withVisibleSources(emptySet(), checked = false))
    }
}
