package org.skepsun.kototoro.core.library

import org.skepsun.kototoro.tracking.discovery.CharacterName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class WorkCharacterNamesTest {
    @Test
    fun `a name is given in the target language or not at all`() {
        val name = CharacterName("和倉優希", chinese = "和仓优希", latin = "Yuuki Wakura", russian = "Юки Вакура")
        assertEquals("和仓优希", name.nameIn("zh"))
        assertEquals("和仓优希", name.nameIn("zh_TW"))
        assertEquals("和仓优希", name.nameIn("zh-Hant-TW"))
        assertEquals("Юки Вакура", name.nameIn("ru"))
        assertEquals("Yuuki Wakura", name.nameIn("en"))
        assertEquals("Yuuki Wakura", name.nameIn("id"))
        assertNull(name.nameIn("ko"))
    }
}
