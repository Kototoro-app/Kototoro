package org.skepsun.kototoro.core.source

import eu.kanade.tachiyomi.source.model.SManga
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test

class MihonReadingModeCompatibilityTest {
    @Test
    fun `extension reading modes resolve by name and survive a model copy`() {
        val manga = SManga.create().apply { url = "/series/fixture"; title = "Fixture" }
        val type = SManga.ReadingMode::class.java
        val setter = SManga::class.java.getMethod("setReadingMode", type)
        val getter = SManga::class.java.getMethod("getReadingMode")
        val names = listOf("RIGHT_TO_LEFT", "LEFT_TO_RIGHT", "LONG_STRIP", "RightToLeft", "LeftToRight", "LongStrip")
        for ((ordinal, name) in names.withIndex()) {
            val mode = java.lang.Enum.valueOf(type, name)
            assertEquals(ordinal, mode.ordinal)
            assertSame(mode, type.getField(name).get(null))
            setter.invoke(manga, mode)
            assertSame(mode, getter.invoke(manga))
            assertSame(mode, manga.copy().readingMode)
        }
        setter.invoke(manga, null as Any?)
        assertNull(manga.copy().readingMode)
    }
}
