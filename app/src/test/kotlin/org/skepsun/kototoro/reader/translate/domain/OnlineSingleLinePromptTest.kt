package org.skepsun.kototoro.reader.translate.domain

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.dictionary.DictPair

class OnlineSingleLinePromptTest {

    @Test
    fun `the text is kept apart from the instructions`() {
        fun prompt(vararg terms: DictPair) = buildOnlineSingleLinePrompt(
            text = "Stop it, Bob.",
            description = "manga OCR text",
            sourceLang = "en",
            targetLang = "zh",
            hints = listOf("Keep short screams natural."),
            glossary = terms.toList(),
        )

        assertTrue(prompt().startsWith("Translate manga OCR text from English to Simplified Chinese.\n"), prompt())
        assertTrue(prompt().endsWith("with the final translation.\n\nText:\nStop it, Bob."), prompt())
        val withTerm = prompt(DictPair("Bob", "鲍勃"))
        assertTrue(withTerm.endsWith("- Bob => 鲍勃\n\nText:\nStop it, Bob."), withTerm)
    }
}
