package org.skepsun.kototoro.reader.translate.data

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.tracking.discovery.CharacterName

class BookCharacterNamesTest {
    @Test
    fun `a name is given in the target language or not at all`() {
        val name = CharacterName("和倉優希", chinese = "和仓优希", latin = "Yuuki Wakura", russian = "Юки Вакура")
        assertEquals("和仓优希", name.nameIn("zh"))
        assertEquals("和仓优希", name.nameIn("zh_TW"))
        assertEquals("Юки Вакура", name.nameIn("ru"))
        assertEquals("Yuuki Wakura", name.nameIn("en"))
        assertEquals("Yuuki Wakura", name.nameIn("id"))
        assertNull(name.nameIn("ko"))
    }
}
