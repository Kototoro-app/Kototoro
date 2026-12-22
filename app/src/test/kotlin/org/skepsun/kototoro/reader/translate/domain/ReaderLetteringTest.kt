package org.skepsun.kototoro.reader.translate.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test

class ReaderLetteringTest {
    @Test
    fun `default style preserves existing cache identity`() {
        assertEquals("", ReaderLettering.DEFAULT.encode())
        assertEquals(ReaderLettering.DEFAULT, ReaderLettering.decode(""))
        assertEquals(ReaderLettering.DEFAULT, ReaderLettering.decode("broken"))
    }

    @Test
    fun `draft survives round trip with a bounded font size`() {
        val style = ReaderLettering(
            font = ReaderLettering.Font.SERIF,
            ink = ReaderLettering.Ink.BLUE,
            align = ReaderLettering.Align.START,
            bold = true,
            percent = 125,
        )
        assertEquals(style, ReaderLettering.decode(style.encode()))
        assertEquals(25f, style.scale(20f))
        assertEquals(150, ReaderLettering.decode(style.copy(percent = 999).encode()).percent)
        assertEquals(70, ReaderLettering.decode(style.copy(percent = 0).encode()).percent)
    }

    @Test
    fun `start and end follow paragraph direction`() {
        val start = ReaderLettering(align = ReaderLettering.Align.START)
        val end = ReaderLettering(align = ReaderLettering.Align.END)
        assertEquals(40f, start.offset(40f, rtl = true))
        assertEquals(0f, start.offset(40f, rtl = false))
        assertEquals(0f, end.offset(40f, rtl = true))
        assertEquals(40f, end.offset(40f, rtl = false))
        assertEquals(20f, ReaderLettering.DEFAULT.offset(40f, rtl = true))
    }

    @Test
    fun `ink uses different shades over light and dark backgrounds`() {
        ReaderLettering.Ink.entries.forEach {
            assertNotEquals(it.color(compact = true), it.color(compact = false))
        }
        assertEquals(-1, ReaderLettering.Ink.AUTO.color(compact = true))
        assertEquals(0xff000000.toInt(), ReaderLettering.Ink.AUTO.color(compact = false))
    }
}
