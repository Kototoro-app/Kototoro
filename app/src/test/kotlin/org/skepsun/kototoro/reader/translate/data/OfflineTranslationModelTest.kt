package org.skepsun.kototoro.reader.translate.data

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

class OfflineTranslationModelTest {
    @Test
    fun `selectable packages have a tokenizer and support Arabic`() {
        for (model in OfflineTranslationModel.entries) {
            val pkg = requireNotNull(OnnxOfficialModelCatalog.findById(model.id))
            assertEquals(OnnxModelCategory.CLASSIC_TRANSLATION, pkg.category)
            assertTrue(
                pkg.files.any { file ->
                    file.fileName == "tokenizer.json" || listOf(".litertlm", ".gguf").any(file.fileName::endsWith)
                },
            )
            assertTrue(model.downloadMiB > 0)
            assertTrue(model.supports("ar-SA"))
            assertTrue(model.supports("ja"))
            assertEquals(model, OfflineTranslationModel.find(model.id))
        }
    }

    @Test
    fun `the offered packages cover what the retired ones did`() {
        val offered = OfflineTranslationModel.entries.filterNot { it.isRetired }
        val plamo = listOf(OfflineTranslationModel.PLAMO_3_08B, OfflineTranslationModel.PLAMO_3_2B)
        val broad = listOf(OfflineTranslationModel.HY_MT3, OfflineTranslationModel.GEMMA_4)
        assertEquals(broad + plamo, offered)
        assertTrue(plamo.all { it.supports("ja") && it.supports("zh-TW") && !it.supports("pt") })
        "ar bg bn ca cs da de el en es fi fr hi hr id it ja ko nl pl pt ro ru sk sv th tl tr uk vi zh".split(' ')
            .forEach { language -> assertTrue(broad.all { it.supports(language) }, language) }
    }

    @Test
    fun `licences to accept are in the app`() {
        val assets = File("src/main/assets")
        assertEquals(
            listOf(OfflineTranslationModel.PLAMO_3_08B, OfflineTranslationModel.PLAMO_3_2B),
            OfflineTranslationModel.entries.filter { it.licenseAsset != null },
        )
        OfflineTranslationModel.entries.mapNotNull { it.licenseAsset }.forEach { assertTrue(File(assets, it).isFile, it) }
    }

    @Test
    fun `unknown package or unsupported language falls back to default`() {
        assertNull(OfflineTranslationModel.find("unknown"))
        assertNull(OfflineTranslationModel.find(""))
        assertFalse(OfflineTranslationModel.HY_MT.supports("sv"))
        assertTrue(OfflineTranslationModel.NLLB.supports("sv"))
    }
}
