package org.skepsun.kototoro.reader.translate.domain

import org.junit.jupiter.api.Assertions.assertEquals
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
		assertEquals("charspot_base_q8_fast", resolveAutomaticReaderRecognizerModelId("ja-JP"))
		assertEquals("charspot_base_q8_fast", resolveAutomaticReaderRecognizerModelId("ja-JP") { false })
	}

	@Test
	fun `Japanese keeps an installed MangaOCR until CharSpot is installed`() {
		val installed = mutableSetOf("mangaocr_2025_onnx")
		assertEquals("mangaocr_2025_onnx", resolveAutomaticReaderRecognizerModelId("ja", installed::contains))

		installed += "charspot_base_q8_fast"
		assertEquals("charspot_base_q8_fast", resolveAutomaticReaderRecognizerModelId("ja", installed::contains))
	}

	@Test
	fun `only pages read as whole blocks are detected with RT-DETR`() {
		assertEquals("comic_text_rtdetr_v4s_int8", resolveAutomaticReaderDetectorModelId("charspot_base_q8_fast"))
		assertEquals("comic_text_rtdetr_v4s_int8", resolveAutomaticReaderDetectorModelId("hayai_ocr_v27_zh_int4"))
		listOf("mangaocr_2025_onnx", "ppocrv6_medium_rec_onnx", "korean_ppocrv5_mobile_rec_onnx").forEach { recognizer ->
			assertEquals("manga_default_det_20241225_onnx", resolveAutomaticReaderDetectorModelId(recognizer))
		}
	}

	@Test
	fun `an installed DBNet is used until RT-DETR is installed`() {
		val installed = mutableSetOf("manga_default_det_20241225_onnx")
		fun detector() = resolveAutomaticReaderDetectorModelId("charspot_base_q8_fast", installed::contains)
		assertEquals("manga_default_det_20241225_onnx", detector())

		installed += "comic_text_rtdetr_v4s_int8"
		assertEquals("comic_text_rtdetr_v4s_int8", detector())

		installed.clear()
		assertEquals("comic_text_rtdetr_v4s_int8", detector())
	}

	@Test
	fun `non-Japanese automatic recognition keeps using Paddle recognizers`() {
		listOf("ko-KR", "th_TH", "en", "zh-CN", null).forEach { language ->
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
}
