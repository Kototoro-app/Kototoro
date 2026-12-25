package org.skepsun.kototoro.reader.translate.domain

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.reader.translate.data.OnnxOfficialModelCatalog

class OnnxReaderTranslationEngineTest {
    @Test
    fun `NLLB keeps Hugging Face ids and adds only source and end tokens`() {
        val encoded = longArrayOf(4L, 299L, 256000L)
        assertArrayEquals(
            longArrayOf(256047L, 4L, 299L, 256000L, 2L),
            OnnxReaderTranslationEngine.nllbInputIds(256047L, encoded),
        )
        val model = requireNotNull(OnnxOfficialModelCatalog.findById("nllb_rtranslator_2_0_0"))
        assertEquals(listOf("tokenizer.json"), model.files.map { it.fileName }.filterNot { it.endsWith(".onnx") })
        val tokenizer = model.files.first { it.fileName == "tokenizer.json" }
        assertEquals(
            "https://huggingface.co/facebook/nllb-200-distilled-600M/resolve/f8d333a098d19b4fd9a8b18f94170487ad3f821d/tokenizer.json",
            tokenizer.downloadUrl,
        )
        assertEquals("e316b82de11d0f951f370943b3c438311629547285129b0b81dadabd01bca665", tokenizer.sha256)
    }

    @Test
    fun `NLLB maps regional tags to the requested script`() {
        mapOf(
            "ar-SA" to "arb_Arab",
            "bn" to "ben_Beng",
            "hi-IN" to "hin_Deva",
            "id_ID" to "ind_Latn",
            "th" to "tha_Thai",
            "zh-Hant" to "zho_Hant",
            "zh-CN" to "zho_Hans",
        ).forEach { (tag, expected) ->
            assertEquals(expected, OnnxReaderTranslationEngine.nllbLanguageCode(tag))
        }
        assertNull(OnnxReaderTranslationEngine.nllbLanguageCode("unknown"))
    }

    @Test
    fun `Hy-MT gets the recommended prompt with a Chinese language name`() {
        assertEquals(
            "<｜hy_begin▁of▁sentence｜><｜hy_User｜>" +
                "将以下文本翻译为简体中文，注意只需要输出翻译后的结果，不要额外解释：\n\nやあ<｜hy_Assistant｜>",
            OnnxReaderTranslationEngine.hyMtPrompt("zh", "やあ"),
        )
        mapOf(
            "zh-CN" to "简体中文",
            "zh_Hant" to "繁体中文",
            "zh-TW" to "繁体中文",
            "en-US" to "英语",
            "id" to "印尼语",
            "tl" to "菲律宾语",
        ).forEach { (tag, name) ->
            assertTrue("翻译为$name，" in OnnxReaderTranslationEngine.hyMtPrompt(tag, "x"), tag)
        }
    }
}
