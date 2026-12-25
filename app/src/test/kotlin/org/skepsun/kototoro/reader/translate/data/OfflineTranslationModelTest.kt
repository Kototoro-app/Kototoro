package org.skepsun.kototoro.reader.translate.data

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class OfflineTranslationModelTest {
    @Test
    fun `selectable packages have a tokenizer and support Arabic`() {
        for (model in OfflineTranslationModel.entries) {
            val pkg = requireNotNull(OnnxOfficialModelCatalog.findById(model.id))
            assertEquals(OnnxModelCategory.CLASSIC_TRANSLATION, pkg.category)
            assertTrue(pkg.files.any { it.fileName == "tokenizer.json" || it.fileName.endsWith(".litertlm") })
            assertTrue(model.downloadMiB > 0)
            assertTrue(model.supports("ar-SA"))
            assertTrue(model.supports("ja"))
            assertEquals(model, OfflineTranslationModel.find(model.id))
        }
    }

    @Test
    fun `the offered packages cover what the retired ones did`() {
        val offered = OfflineTranslationModel.entries.filterNot { it.isRetired }
        assertEquals(listOf(OfflineTranslationModel.HY_MT3, OfflineTranslationModel.GEMMA_4), offered)
        "ar bg bn ca cs da de el en es fi fr hi hr id it ja ko nl pl pt ro ru sk sv th tl tr uk vi zh".split(' ')
            .forEach { language -> assertTrue(offered.all { it.supports(language) }, language) }
    }

    @Test
    fun `unknown package or unsupported language falls back to default`() {
        assertNull(OfflineTranslationModel.find("unknown"))
        assertNull(OfflineTranslationModel.find(""))
        assertFalse(OfflineTranslationModel.HY_MT.supports("sv"))
        assertTrue(OfflineTranslationModel.NLLB.supports("sv"))
    }
}
