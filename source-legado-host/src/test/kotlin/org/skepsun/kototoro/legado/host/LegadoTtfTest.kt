package org.skepsun.kototoro.legado.host

import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.skepsun.kototoro.core.javascript.LegadoTtf
import org.skepsun.kototoro.core.text.ChineseScript
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Path

/**
 * The pure-JVM replacements for Android's `QueryTTF.java` and `ChineseConverter`/`Trans`, run by the desktop app and
 * the iOS embedded JVM through [LegadoHostScriptPlatform].
 */
class LegadoTtfTest {
    @TempDir lateinit var directory: Path

    @Test
    fun `reads simple and composite glyph outlines and maps code points both ways`() {
        val ttf = LegadoTtf(sampleFont())
        assertEquals(mapOf('A'.code to 1, 'B'.code to 2), ttf.unicodeToGlyphId)
        assertEquals(1, ttf.getGlyfIdByUnicode('A'.code))
        assertEquals("10,20", ttf.getGlyfByUnicode('A'.code))
        assertEquals('A'.code, ttf.getUnicodeByGlyf("10,20"))
        val composite = "[{flags:3,glyphIndex:1,arg1:5,arg2:6,xScale:0.0,scale01:0.0,scale10:0.0,yScale:0.0}]"
        assertEquals(composite, ttf.getGlyfByUnicode('B'.code))
        assertEquals('B'.code, ttf.getUnicodeByGlyf(composite))
        assertEquals(0, ttf.getGlyfIdByUnicode(0x4E00))
        assertNull(ttf.getGlyfByUnicode(0x4E00))
        assertEquals(0, ttf.getUnicodeByGlyf("missing"))
        assertTrue(ttf.isBlankUnicode(0x20))
        assertTrue(ttf.isBlankUnicode(0x2003))
        assertFalse(ttf.isBlankUnicode('A'.code))
    }

    @Test
    fun `host platform answers font and Chinese conversion lookups`() {
        val platform = LegadoHostScriptPlatform(
            client = OkHttpClient(),
            root = directory,
            stores = MemoryPreferences.stores(),
            platformName = "iOS",
        )
        val ttf = platform.queryTtf(sampleFont())
        assertEquals(1, ttf.getGlyfIdByUnicode('A'.code))
        assertEquals("10,20", ttf.getGlyfByUnicode('A'.code))
        assertEquals("汉字转换", platform.t2s("漢字轉換"))
        assertEquals("漢字轉換", platform.s2t("汉字转换"))
        assertEquals(ChineseScript.toSimplified("萬與醜專業"), platform.t2s("萬與醜專業"))
        assertEquals("abc😀", platform.t2s("abc😀"))
    }

    /**
     * A minimal big-endian TrueType font with `cmap` format 4 (one segment per code point), a simple glyph and a
     * composite glyph that references it.
     */
    private fun sampleFont(): ByteArray {
        val head = ByteArray(54).also {
            ByteBuffer.wrap(it).order(ByteOrder.BIG_ENDIAN).putShort(50, 0) // indexToLocFormat = short offsets
        }
        val maxp = ByteBuffer.allocate(10).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(0x00010000)
            putShort(3) // numGlyphs: .notdef, A, B
            putShort(0) // maxPoints
            putShort(1) // maxContours
        }.array()
        val cmap = ByteBuffer.allocate(12 + 262).order(ByteOrder.BIG_ENDIAN).apply {
            putShort(0) // version
            putShort(1) // numTables
            putShort(1) // platformID
            putShort(0) // encodingID
            putInt(12) // offset
            putShort(4) // format 4
            putShort(262) // length
            putShort(0) // language
            putShort(4) // segCountX2 (two segments: A..A, B..B? see below)
            putShort(0)
            putShort(0)
            putShort(0)
            putShort('A'.code.toShort())
            putShort('B'.code.toShort())
            putShort(0) // reservedPad
            putShort('A'.code.toShort())
            putShort('B'.code.toShort())
            putShort((-('A'.code - 1)).toShort())
            putShort((-('B'.code - 2)).toShort())
            putShort(0)
            putShort(0)
        }.array()
        val glyph1 = ByteBuffer.allocate(18).order(ByteOrder.BIG_ENDIAN).apply {
            putShort(1) // numberOfContours
            putShort(0); putShort(0); putShort(0); putShort(0) // bbox
            putShort(0) // endPtsOfContours[0]
            putShort(0) // instructionLength
            put(0x37.toByte()) // on-curve, x short positive, y short positive
            put(10)
            put(20)
            put(0) // pad to even offset
        }.array()
        val glyph2 = ByteBuffer.allocate(18).order(ByteOrder.BIG_ENDIAN).apply {
            putShort((-1).toShort()) // composite
            putShort(0); putShort(0); putShort(0); putShort(0)
            putShort(0x0003) // args are words and xy values
            putShort(1) // component glyph index
            putShort(5)
            putShort(6)
        }.array()
        val glyf = glyph1 + glyph2
        val loca = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).apply {
            putShort(0)
            putShort(0)
            putShort((glyph1.size / 2).toShort())
            putShort(((glyph1.size + glyph2.size) / 2).toShort())
        }.array()
        val tables = linkedMapOf("head" to head, "maxp" to maxp, "cmap" to cmap, "loca" to loca, "glyf" to glyf)
        val headerSize = 12 + tables.size * 16
        var offset = (headerSize + 3) and 3.inv()
        val offsets = HashMap<String, Int>()
        for ((tag, bytes) in tables) {
            offsets[tag] = offset
            offset = (offset + bytes.size + 3) and 3.inv()
        }
        val font = ByteBuffer.allocate(offset).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(0x00010000)
            putShort(tables.size.toShort())
            putShort(0); putShort(0); putShort(0)
            for ((tag, bytes) in tables) {
                put(tag.toByteArray(Charsets.US_ASCII))
                putInt(0) // checkSum
                putInt(offsets.getValue(tag))
                putInt(bytes.size)
            }
            for ((tag, bytes) in tables) {
                position(offsets.getValue(tag))
                put(bytes)
            }
        }.array()
        return font
    }
}
