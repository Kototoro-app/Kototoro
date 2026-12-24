package org.skepsun.kototoro.reader.translate.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class MangaOcrNoiseTest {

    @Test
    fun `short lines are kept`() {
        listOf("今", "卒......", "......か......", "傷...", "あっ...", "くっ!", "えー・・・", "ふふふ・・・", "へーー", "ええええー!?")
            .forEach { assertEquals(false, isMangaOcrNoise(it), it) }
    }

    @Test
    fun `symbols and runs of one character are noise`() {
        listOf("", "......", "・・・", "!?", "……!?", "ーーー", "―".repeat(200), "っ!", "ああああああ", "ハハハハハ……")
            .forEach { assertEquals(true, isMangaOcrNoise(it), it) }
    }
}
