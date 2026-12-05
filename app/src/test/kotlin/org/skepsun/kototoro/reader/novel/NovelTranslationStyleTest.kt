package org.skepsun.kototoro.reader.novel

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class NovelTranslationStyleTest {

    @Test
    fun `every style keeps the output rules and standard keeps the old cache entries`() {
        NovelTranslationStyle.entries.forEach { style ->
            val options = novelTranslationPromptOptions(style, "Translate like a pirate.")
            assertTrue(options.systemPrompt.contains("Output only the translation."), style.name)
            assertTrue(options.systemPrompt.contains("Preserve line breaks"), style.name)
        }
        assertEquals("", novelTranslationPromptOptions(NovelTranslationStyle.STANDARD, "").cacheSignature)
        assertEquals(0.0, novelTranslationPromptOptions(NovelTranslationStyle.STANDARD, "").temperature)
    }

    @Test
    fun `styles translate apart and a custom prompt is used as written`() {
        val literary = novelTranslationPromptOptions(NovelTranslationStyle.LITERARY, "")
        val natural = novelTranslationPromptOptions(NovelTranslationStyle.NATURAL, "")
        assertNotEquals(literary.cacheSignature, natural.cacheSignature)
        assertNotEquals("", literary.cacheSignature)
        val custom = novelTranslationPromptOptions(NovelTranslationStyle.CUSTOM, "  Keep honorifics.  ")
        assertTrue(custom.systemPrompt.startsWith("Keep honorifics."))
        assertNotEquals(
            custom.cacheSignature,
            novelTranslationPromptOptions(NovelTranslationStyle.CUSTOM, "Drop honorifics.").cacheSignature,
        )
    }

    @Test
    fun `a blank custom prompt falls back to the standard style`() {
        assertEquals(
            novelTranslationPromptOptions(NovelTranslationStyle.STANDARD, ""),
            novelTranslationPromptOptions(NovelTranslationStyle.CUSTOM, "   "),
        )
    }
}
