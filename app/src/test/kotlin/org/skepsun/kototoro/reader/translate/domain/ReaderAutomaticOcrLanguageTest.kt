package org.skepsun.kototoro.reader.translate.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ReaderAutomaticOcrLanguageTest {

	@Test
	fun `translated language takes precedence over source language`() {
		assertEquals("ko", resolveAutomaticReaderOcrLanguage("ko-KR", "en"))
	}

	@Test
	fun `branch language takes precedence over manga languages`() {
		assertEquals("ko", resolveAutomaticReaderOcrLanguage("en", "ja", "한국어 번역"))
		assertEquals("ja", resolveAutomaticReaderOcrLanguage("en", "ko", "Japanese / 日本語"))
	}

	@Test
	fun `branch language parser ignores ordinary names and ambiguous bilingual branches`() {
		assertNull(resolveReaderBranchLanguage("Kotatsu release group"))
		assertNull(resolveReaderBranchLanguage("한국어 / English"))
		assertEquals("en", resolveReaderBranchLanguage("[EN] Webtoon"))
	}

	@Test
	fun `unknown translated language falls back to source language`() {
		assertEquals("th", resolveAutomaticReaderOcrLanguage("auto", "th-TH"))
	}

	@Test
	fun `missing content languages return null`() {
		assertNull(resolveAutomaticReaderOcrLanguage("und", "unknown"))
		assertNull(resolveAutomaticReaderOcrLanguage(null, "  "))
		assertEquals(
			"ppocrv6_medium_rec_onnx",
			resolveAutomaticPaddleRecognizerModelId(
				resolveAutomaticReaderOcrLanguage(null, null),
			),
		)
	}

	@Test
	fun `specialized languages select their PP OCRv5 recognizers`() {
		assertEquals(
			"korean_ppocrv5_mobile_rec_onnx",
			resolveAutomaticPaddleRecognizerModelId("ko-KR"),
		)
		assertEquals(
			"thai_ppocrv5_mobile_rec_onnx",
			resolveAutomaticPaddleRecognizerModelId("th_TH"),
		)
	}

	@Test
	fun `Japanese selects CharSpot for automatic recognition`() {
		assertEquals("charspot_v2_small_fast", resolveAutomaticReaderRecognizerModelId("ja-JP"))
		assertEquals("charspot_v2_small_fast", resolveAutomaticReaderRecognizerModelId("ja-JP") { false })
	}

	@Test
	fun `Japanese keeps an installed former model until the current CharSpot is installed`() {
		val installed = mutableSetOf("mangaocr_2025_onnx")
		assertEquals("mangaocr_2025_onnx", resolveAutomaticReaderRecognizerModelId("ja", installed::contains))

		installed += "charspot_base_q8_fast"
		assertEquals("charspot_base_q8_fast", resolveAutomaticReaderRecognizerModelId("ja", installed::contains))

		installed += "charspot_v2_small_fast"
		assertEquals("charspot_v2_small_fast", resolveAutomaticReaderRecognizerModelId("ja", installed::contains))
	}

	@Test
	fun `Chinese, English and Korean select Hayai but keep an installed former model until it is installed`() {
		mapOf(
			"en-US" to "latin_ppocrv5_mobile_rec_onnx",
			"ko" to "korean_ppocrv5_mobile_rec_onnx",
			"zh-Hant" to "ppocrv6_medium_rec_onnx",
		).forEach { (language, former) ->
			assertEquals("hayai_ocr_v27_cjk_int4", resolveAutomaticReaderRecognizerModelId(language))
			assertEquals("hayai_ocr_v27_cjk_int4", resolveAutomaticReaderRecognizerModelId(language) { false })
			assertEquals(former, resolveAutomaticReaderRecognizerModelId(language) { it == former })

			val installed = mutableSetOf(former, "hayai_ocr_v27_zh_int4")
			assertEquals("hayai_ocr_v27_zh_int4", resolveAutomaticReaderRecognizerModelId(language, installed::contains))
			installed += "hayai_ocr_v27_cjk_int4"
			assertEquals("hayai_ocr_v27_cjk_int4", resolveAutomaticReaderRecognizerModelId(language, installed::contains))
		}
		assertEquals("ppocrv6_medium_rec_onnx", resolveAutomaticReaderRecognizerModelId("ru"))
		assertEquals("latin_ppocrv5_mobile_rec_onnx", resolveAutomaticReaderRecognizerModelId("fr"))
	}

	@Test
	fun `only pages read as whole blocks are detected with RT-DETR`() {
		assertEquals("comic_text_rtdetr_v4s_int8", resolveAutomaticReaderDetectorModelId("charspot_v2_small_fast"))
		assertEquals("comic_text_rtdetr_v4s_int8", resolveAutomaticReaderDetectorModelId("charspot_base_q8_fast"))
		assertEquals("comic_text_rtdetr_v4s_int8", resolveAutomaticReaderDetectorModelId("hayai_ocr_v27_cjk_int4"))
		assertEquals("comic_text_rtdetr_v4s_int8", resolveAutomaticReaderDetectorModelId("hayai_ocr_v27_zh_int4"))
		listOf("mangaocr_2025_onnx", "ppocrv6_medium_rec_onnx", "korean_ppocrv5_mobile_rec_onnx").forEach { recognizer ->
			assertEquals("manga_default_det_20241225_onnx", resolveAutomaticReaderDetectorModelId(recognizer))
		}
	}

	@Test
	fun `an installed DBNet is used until RT-DETR is installed`() {
		val installed = mutableSetOf("manga_default_det_20241225_onnx")
		fun detector() = resolveAutomaticReaderDetectorModelId("charspot_v2_small_fast", installed::contains)
		assertEquals("manga_default_det_20241225_onnx", detector())

		installed += "comic_text_rtdetr_v4s_int8"
		assertEquals("comic_text_rtdetr_v4s_int8", detector())

		installed.clear()
		assertEquals("comic_text_rtdetr_v4s_int8", detector())
	}

	@Test
	fun `automatic recognition of other languages keeps using Paddle recognizers`() {
		listOf("th_TH", "ru", null).forEach { language ->
			assertEquals(
				resolveAutomaticPaddleRecognizerModelId(language),
				resolveAutomaticReaderRecognizerModelId(language),
			)
		}
	}

	@Test
	fun `latin script languages select the Latin PP OCRv5 recognizer`() {
		listOf("en", "fr-FR", "de", "vi_VN", "hu", "no", "et", "lv", "lt", "sl", "sq").forEach { language ->
			assertEquals(
				"latin_ppocrv5_mobile_rec_onnx",
				resolveAutomaticPaddleRecognizerModelId(language),
			)
		}
	}

	@Test
	fun `non Latin scripts continue using the multilingual recognizer`() {
		listOf("bg", "el", "hi", "ru", "uk").forEach { language ->
			assertEquals(
				"ppocrv6_medium_rec_onnx",
				resolveAutomaticPaddleRecognizerModelId(language),
			)
		}
	}

	@Test
	fun `other and missing languages select multilingual PP OCRv6`() {
		listOf("ja", "zh-CN", "ru", "ar", null).forEach { language ->
			assertEquals(
				"ppocrv6_medium_rec_onnx",
				resolveAutomaticPaddleRecognizerModelId(language),
			)
		}
	}

	@Test
	fun `the default recognizer of every language group is one of its choices`() {
		ReaderOcrLanguageGroup.entries.forEach { group ->
			assertEquals(group, ReaderOcrLanguageGroup.of(group.representativeLanguage))
			assertEquals(
				group.recognizerModelIds.first(),
				resolveAutomaticReaderRecognizerModelId(group.representativeLanguage),
			)
		}
	}

	@Test
	fun `languages are grouped by the script they use`() {
		assertEquals(ReaderOcrLanguageGroup.ENGLISH, ReaderOcrLanguageGroup.of("en-US"))
		assertEquals(ReaderOcrLanguageGroup.LATIN, ReaderOcrLanguageGroup.of("pt_BR"))
		assertEquals(ReaderOcrLanguageGroup.CHINESE, ReaderOcrLanguageGroup.of("zh-Hant"))
		listOf(null, "", "ru", "ar").forEach { assertEquals(ReaderOcrLanguageGroup.OTHER, ReaderOcrLanguageGroup.of(it)) }
	}

	@Test
	fun `only line recognizers need the lines inside RT-DETR blocks`() {
		listOf("charspot_v2_small_fast", "hayai_ocr_v27_cjk_int4", "mangaocr_2025_onnx").forEach {
			assertFalse(needsLinesInsideBlocks(it, "comic_text_rtdetr_v4s_int8"))
		}
		listOf("ppocrv6_medium_rec_onnx", "manga_48px_ctc_onnx").forEach {
			assertTrue(needsLinesInsideBlocks(it, "comic_text_rtdetr_v4s_int8"))
			assertFalse(needsLinesInsideBlocks(it, "manga_default_det_20241225_onnx"))
		}
	}

	@Test
	fun `the source language set by the user decides which OCR models are used`() {
		assertEquals("ja", resolveReaderOcrLanguage("ja", null))
		assertEquals("ja", resolveReaderOcrLanguage("ja-JP", "zh"))
		assertEquals("ko", resolveReaderOcrLanguage("auto", "ko-KR"))
		assertNull(resolveReaderOcrLanguage("auto", null))
	}
}
