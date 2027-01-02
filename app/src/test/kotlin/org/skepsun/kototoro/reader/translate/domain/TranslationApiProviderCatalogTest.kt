package org.skepsun.kototoro.reader.translate.domain

import okhttp3.Request
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.reader.translate.data.AdvancedOcrModelPackWorker
import org.skepsun.kototoro.reader.translate.data.OnnxOfficialModelCatalog
import org.skepsun.kototoro.settings.support.TranslationApiSettingsSupport

class TranslationApiProviderCatalogTest {

	@Test
	fun `provider ids and models dev ids are unique`() {
		val providers = TranslationApiProviderCatalog.providers

		assertEquals(providers.size, providers.map { it.id }.toSet().size)
		assertEquals(providers.size, providers.map { it.modelsDevId }.toSet().size)
		assertTrue(providers.size >= 30)
	}

	@Test
	fun `preset endpoint is resolved without relying on persisted endpoint`() {
		assertEquals(
			"https://api.groq.com/openai/v1/chat/completions",
			TranslationApiProviderCatalog.resolveChatEndpoint("GROQ", ""),
		)
		assertEquals(
			"https://nano-gpt.com/api/v1/chat/completions",
			TranslationApiProviderCatalog.resolveChatEndpoint("NANOGPT", ""),
		)
		assertEquals(
			"https://example.com/v1/chat/completions",
			TranslationApiProviderCatalog.resolveChatEndpoint("CUSTOM", " https://example.com/v1/chat/completions "),
		)
	}

	@Test
	fun `custom endpoint normalization resolves chat and models urls consistently`() {
		// Bare host defaults to /v1/...
		assertEquals(
			"https://example.com/v1/chat/completions",
			TranslationApiProviderCatalog.resolveChatEndpoint("CUSTOM", "https://example.com"),
		)
		assertEquals(
			"https://example.com/v1/chat/completions",
			TranslationApiProviderCatalog.resolveChatEndpoint("CUSTOM", "https://example.com/"),
		)
		assertEquals(
			"https://example.com/v1/models",
			TranslationApiSettingsSupport.buildModelsUrl("https://example.com", "CUSTOM"),
		)
		assertEquals(
			"https://example.com/v1/models",
			TranslationApiSettingsSupport.buildModelsUrl("https://example.com/", "CUSTOM"),
		)

		// Versioned/prefixed base path appends /chat/completions and /models
		assertEquals(
			"https://example.com/v1/chat/completions",
			TranslationApiProviderCatalog.resolveChatEndpoint("CUSTOM", "https://example.com/v1"),
		)
		assertEquals(
			"https://example.com/v1/models",
			TranslationApiSettingsSupport.buildModelsUrl("https://example.com/v1", "CUSTOM"),
		)
		assertEquals(
			"https://example.com/v2/chat/completions",
			TranslationApiProviderCatalog.resolveChatEndpoint("CUSTOM", "https://example.com/v2/"),
		)
		assertEquals(
			"https://example.com/v2/models",
			TranslationApiSettingsSupport.buildModelsUrl("https://example.com/v2/", "CUSTOM"),
		)

		// Full chat/completions endpoint works for both chat and models (including custom version and query)
		assertEquals(
			"https://example.com/v2/chat/completions",
			TranslationApiProviderCatalog.resolveChatEndpoint("CUSTOM", "https://example.com/v2/chat/completions/"),
		)
		assertEquals(
			"https://example.com/v2/models",
			TranslationApiSettingsSupport.buildModelsUrl("https://example.com/v2/chat/completions/", "CUSTOM"),
		)
		assertEquals(
			"https://example.com/v1/chat/completions?api-version=2024-02-01",
			TranslationApiProviderCatalog.resolveChatEndpoint(
				"CUSTOM",
				"https://example.com/v1/chat/completions?api-version=2024-02-01",
			),
		)
		assertEquals(
			"https://example.com/v1/models?api-version=2024-02-01",
			TranslationApiSettingsSupport.buildModelsUrl(
				"https://example.com/v1/chat/completions?api-version=2024-02-01",
				"CUSTOM",
			),
		)

		// Pasting /models endpoint resolves chat to /chat/completions
		assertEquals(
			"https://example.com/v1/chat/completions",
			TranslationApiProviderCatalog.resolveChatEndpoint("CUSTOM", "https://example.com/v1/models"),
		)
		assertEquals(
			"https://example.com/v1/models",
			TranslationApiSettingsSupport.buildModelsUrl("https://example.com/v1/models", "CUSTOM"),
		)

		// LibreTranslate /translate endpoint is preserved unchanged
		assertEquals(
			"http://127.0.0.1:8080/translate",
			TranslationApiProviderCatalog.resolveChatEndpoint("CUSTOM", "http://127.0.0.1:8080/translate"),
		)
	}

	@Test
	fun `custom exact paths stay compatible while versioned bases preserve encoded queries`() {
		listOf(
			"https://example.com/proxy/inference?route=one%2Ftwo",
			"https://example.com/v1beta/models/my-model:generateContent?key=example",
		).forEach { endpoint ->
			assertEquals(endpoint, TranslationApiProviderCatalog.resolveChatEndpoint("CUSTOM", endpoint))
		}
		assertEquals(
			"https://example.com/api/paas/v4/chat/completions?route=one%2Ftwo",
			TranslationApiProviderCatalog.resolveChatEndpoint("CUSTOM", "https://example.com/api/paas/v4?route=one%2Ftwo"),
		)
	}

	@Test
	fun `preset providers use explicit secure chat and model endpoints`() {
		TranslationApiProviderCatalog.providers.forEach { provider ->
			assertTrue(provider.chatEndpoint.startsWith("https://"), provider.id)
			assertTrue(provider.chatEndpoint.endsWith("/chat/completions"), provider.id)
			assertTrue(provider.modelsEndpoint.startsWith("https://"), provider.id)
			assertEquals(
				provider.modelsEndpoint,
				TranslationApiSettingsSupport.buildModelsUrl(provider.chatEndpoint, provider.id),
			)
			assertTrue(provider.apiKeyUrl.startsWith("https://"), provider.id)
			assertTrue(provider.documentationUrl.startsWith("https://"), provider.id)
		}
	}

	@Test
	fun `preset authentication sends only bearer header`() {
		val request = Request.Builder().url("https://example.com").also { builder ->
			TranslationApiProviderCatalog.applyAuthentication(builder, "OPENAI", "secret")
		}.build()

		assertEquals("Bearer secret", request.header("Authorization"))
		assertEquals(null, request.header("X-API-Key"))
	}

	@Test
	fun `custom headers go to the custom endpoint and to no provider of the catalog`() {
		val headers = """ {"Authorization": "Bearer own-endpoint", "X-Team": "manga", "X-Empty": ""} """
		fun request(providerId: String?) = Request.Builder().url("https://example.com").also { builder ->
			TranslationApiProviderCatalog.applyAuthentication(builder, providerId, "secret")
			TranslationApiProviderCatalog.applyCustomHeaders(builder, providerId, headers)
		}.build()

		for (custom in listOf("CUSTOM", "custom", null)) {
			assertEquals("Bearer own-endpoint", request(custom).header("Authorization"))
			assertEquals("manga", request(custom).header("X-Team"))
			assertEquals(null, request(custom).header("X-Empty"))
		}
		for (provider in TranslationApiProviderCatalog.providers + TranslationApiProviderCatalog.onlineProviders) {
			for (id in listOf(provider.id, provider.id.lowercase())) {
				assertEquals("Bearer secret", request(id).header("Authorization"), id)
				assertEquals(null, request(id).header("X-Team"), id)
			}
		}
	}

	@Test
	fun `advanced OCR pack contains every automatic recognizer model`() {
		val requiredIds = AdvancedOcrModelPackWorker.REQUIRED_MODEL_IDS

		assertEquals(7, requiredIds.size)
		assertTrue("manga_default_det_20241225_onnx" in requiredIds)
		assertTrue(BubbleReaderTextDetector.COMIC_TEXT_RT_DETR_MODEL_ID in requiredIds)
		listOf("ko", "th", "en", "ja", "zh", "fr", null).forEach { language ->
			assertTrue(resolveAutomaticReaderRecognizerModelId(language) in requiredIds)
		}
		requiredIds.forEach { modelId ->
			assertNotNull(OnnxOfficialModelCatalog.findById(modelId), modelId)
		}
	}

	@Test
	fun `catalog exposes manga 48px CTC recognizer from verified Hugging Face files`() {
		val model = requireNotNull(OnnxOfficialModelCatalog.findById(MANGA_48PX_CTC_RECOGNIZER_MODEL_ID))

		assertEquals("OCR_RECOGNIZER", model.category.name)
		assertEquals(
			listOf("ocr-48px-ctc.onnx", "alphabet-all-v5.txt"),
			model.files.map { it.fileName },
		)
		assertEquals(
			"da8d4b2c3ea236ad0c741677da29b77360230aee3380675bc95d4c15dc452497",
			model.files.first().sha256,
		)
		assertTrue(model.files.all { it.downloadUrl.startsWith("https://huggingface.co/Skepsun/") })
	}

	@Test
	fun `catalog exposes the pinned RT-DETR text detector`() {
		val model = requireNotNull(OnnxOfficialModelCatalog.findById(BubbleReaderTextDetector.COMIC_TEXT_RT_DETR_MODEL_ID))

		assertEquals("BUBBLE_DETECTION", model.category.name)
		assertTrue(model.files.single().downloadUrl.contains("/16e8a622f91fabc6b5b65c96d32d1183f8843546/"))
		assertEquals(64, model.files.single().sha256?.length)
	}

	@Test
	fun `catalog exposes pinned Baberu INT4 recognizer files`() {
		val model = requireNotNull(OnnxOfficialModelCatalog.findById(BaberuOcrReaderTextRecognizer.MODEL_ID))

		assertEquals("OCR_RECOGNIZER", model.category.name)
		assertEquals(
			listOf(
				"onnx/vision_int4.onnx",
				"onnx/decoder_prefill_int8.onnx",
				"onnx/decoder_step_int8.onnx",
				"tokenizer/vocab.json",
			),
			model.files.map { it.fileName },
		)
		assertTrue(model.files.all { it.downloadUrl.contains("/d9cc13153e9a1cd8fdfa3b7b1cc329da2020aeae/") })
		assertTrue(model.files.all { it.sha256?.length == 64 })
	}

	@Test
	fun `catalog exposes pinned CharSpot recognizer files`() {
		val model = requireNotNull(OnnxOfficialModelCatalog.findById(CharSpotOcrReaderTextRecognizer.MODEL_ID))

		assertEquals("OCR_RECOGNIZER", model.category.name)
		assertEquals(
			mapOf(
				"model_fast.onnx" to "8b1c47c01ae7bdf3504f358a3e170b69bb1a7e2d93e7374391d7d71b8ac112c0",
				"vocab.json" to "9f72fc7852b1432bcb61b3b94b2e4cd8abef52b01e9051550a6a3070e2b314d5",
			),
			model.files.associate { it.fileName to it.sha256 },
		)
		assertTrue(model.files.all { it.downloadUrl.contains("/d45f381579fffa6cebe4b96c695bfe1aebe070ed/") })
	}

	@Test
	fun `catalog exposes pinned Hayai recognizer files`() {
		val model = requireNotNull(OnnxOfficialModelCatalog.findById(HayaiOcrReaderTextRecognizer.MODEL_ID))

		assertEquals("OCR_RECOGNIZER", model.category.name)
		assertEquals(
			mapOf(
				"hayai_prefill_int4.onnx" to "86e863a99a70ca8360a1e20864d361bfb7ba0c1e6c758c8f16b9c2fdc45e2d81",
				"hayai_decode_int4.onnx" to "682bc8ff4783ee23f74f3c4406c03b62dcd073dd8fbe2c1a26cbf9b1e1b0e91d",
				"pos_embedding.npy" to "870ccee504752934e0d41b2204ed358156e0c27ce18f10fe89fec4d865b48262",
				"tokenizer.json" to "f8a0a909c628a684fe463094614e236a8b1d3609e7770f77e7beafaf1056bf13",
			),
			model.files.associate { it.fileName to it.sha256 },
		)
		assertTrue(model.files.all { it.downloadUrl.contains("/5d593a85446556e7d4ccde7bc53263083ffa3a12/") })
	}
}
