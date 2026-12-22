package org.skepsun.kototoro.legado.host

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.model.jsonsource.LegadoSourceCatalog

/** The shared import rules desktop and iOS both use (`core-source`'s own JVM tests do not build at present). */
class LegadoSourceCatalogImportTest {
    @Test
    fun `catalog import keeps runnable novel sources in the stored format`() {
        val imported = requireNotNull(LegadoSourceCatalog.read("""[
            {"bookSourceName":"Novel","bookSourceUrl":"https://novel.test","searchUrl":"/s?q={{key}}"},
            {"bookSourceName":"Novel again","bookSourceUrl":"https://novel.test"},
            {"bookSourceName":"Audio","bookSourceUrl":"https://audio.test","bookSourceType":1},
            {"bookSourceName":"Local","bookSourceUrl":"local"}
        ]"""))
        val stored = imported.sources.single()
        assertEquals(3, imported.skipped)
        assertEquals(LegadoSourceCatalog.sourceId("https://novel.test", 0), stored.id)
        assertEquals("/s?q={{key}}", LegadoSourceCatalog.config(stored)?.searchUrl)
        assertEquals(stored.id, LegadoHostSourceRuntime.source(stored)?.id)
        assertEquals(imported.sources, LegadoSourceCatalog.decodeStored(LegadoSourceCatalog.encodeStored(imported.sources)))
        assertEquals(listOf("One"),
            LegadoSourceCatalog.read("""{"bookSourceName":"One","bookSourceUrl":"https://one.test"}""")?.sources?.map { it.name })
        assertEquals(null, LegadoSourceCatalog.read("""{"sites":[{"key":"a","api":"https://a.test/api.php/provide/vod"}]}"""))
        assertEquals(null, LegadoSourceCatalog.read("not json"))
    }
}
