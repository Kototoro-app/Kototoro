package org.skepsun.kototoro.reader.translate.data

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.settings.READER_TRANSLATION_VISIBLE_DETECTOR_MODEL_IDS
import org.skepsun.kototoro.settings.READER_TRANSLATION_VISIBLE_RECOGNIZER_MODEL_IDS

class OnnxModelSourceTest {
    private val offered = (
        READER_TRANSLATION_VISIBLE_DETECTOR_MODEL_IDS +
            READER_TRANSLATION_VISIBLE_RECOGNIZER_MODEL_IDS +
            OfflineTranslationModel.entries.filterNot { it.isRetired }.map { it.id } +
            OnnxOfficialModelCatalog.models
                .filter { it.category == OnnxModelCategory.IMAGE_SUPER_RESOLUTION }.map { it.id } +
            AdvancedOcrModelPackWorker.REQUIRED_MODEL_IDS
        ).toSet().map { checkNotNull(OnnxOfficialModelCatalog.findById(it)) { it } }

    @Test
    fun `every offered model can be downloaded and checked from its sources`() {
        offered.forEach { model ->
            // MangaOCR states no licence, so it cannot be copied to ModelScope. CharSpot v2 is not copied yet.
            val sources = if (model.id in setOf("mangaocr_2025_onnx", "charspot_v2_small_fast")) listOf(OnnxModelSource.HUGGING_FACE)
                else OnnxModelSource.entries
            assertEquals(sources, model.sources, model.id)
            assertTrue(model.downloads.isNotEmpty(), model.id)
            model.downloads.forEach { file ->
                val name = "${model.id}/${file.fileName}"
                assertEquals(64, file.sha256?.length, name)
                val hosts = mapOf(
                    OnnxModelSource.HUGGING_FACE to "https://huggingface.co/",
                    OnnxModelSource.MODELSCOPE to "https://www.modelscope.cn/",
                )
                sources.forEach { source ->
                    assertTrue(model.downloadUrls(file, source).first().startsWith(hosts.getValue(source)), name)
                }
                assertEquals(1, OnnxModelSource.entries.map { model.downloadUrls(file, it).toSet() }.toSet().size, name)
                assertTrue(file.downloadUrl in model.downloadUrls(file, OnnxModelSource.MODELSCOPE), name)
            }
        }
    }

    @Test
    fun `a model without copies is only downloaded from its publisher`() {
        val file = OnnxModelFile("model.onnx", "https://example.com/model.onnx")
        val model = OnnxOfficialModel(id = "x", title = "", version = "", files = listOf(file), description = "")
        assertTrue(model.sources.isEmpty())
        OnnxModelSource.entries.forEach {
            assertEquals(listOf("https://example.com/model.onnx"), model.downloadUrls(file, it))
        }
    }
}
