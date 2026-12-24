package org.skepsun.kototoro.reader.translate.domain

import io.kotest.matchers.shouldBe
import org.json.JSONObject
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.reader.translate.domain.GeminiModels.limitGeminiThinking

class GeminiModelsTest {
    private val openAi = "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions"

    @Test
    fun `the Gemini preset does not default to a retired model`() {
        val model = requireNotNull(TranslationApiProviderCatalog.find("GEMINI")).defaultModel
        model shouldBe "gemini-3.6-flash"
        GeminiModels.replacementFor(model) shouldBe null
    }

    @Test
    fun `thinking is limited only for Gemini 3 on the official endpoint`() {
        fun effort(endpoint: String, model: String) =
            JSONObject().apply { limitGeminiThinking(endpoint, model) }.optString("reasoning_effort")
        effort(openAi, "gemini-3.6-flash") shouldBe "low"
        effort(openAi, "gemini-2.5-flash-lite") shouldBe ""
        effort("https://proxy.example/v1/chat/completions", "gemini-3.6-flash") shouldBe ""
    }
}
