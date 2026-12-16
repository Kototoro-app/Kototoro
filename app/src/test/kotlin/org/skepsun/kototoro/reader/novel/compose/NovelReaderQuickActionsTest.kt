package org.skepsun.kototoro.reader.novel.compose

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class NovelReaderQuickActionsTest {

    @Test
    fun `ambience opens a destination after the translation toggle without reordering existing actions`() {
        val actions = novelQuickActions(translationEnabled = true)
        assertEquals(
            listOf("TTS", "BOOKMARK", "MARKINGS", "AUTO_SCROLL", "TRANSLATE", "AMBIENCE"),
            actions.map { it.id },
        )
        actions.filterNot { it.id == "TRANSLATE" }.forEach { assertNull(it.toggled) }
        assertEquals(true, actions.first { it.id == "TRANSLATE" }.toggled)
        val unavailable = novelQuickActions(translationEnabled = false, ambienceAvailable = false)
        assertEquals(actions.dropLast(1).map { it.id }, unavailable.map { it.id })
        assertEquals(false, unavailable.last().toggled)

        val activeAutoScroll = novelQuickActions(translationEnabled = false, autoScrollActive = true)
        assertEquals(true, activeAutoScroll.first { it.id == "AUTO_SCROLL" }.toggled)
    }
}
