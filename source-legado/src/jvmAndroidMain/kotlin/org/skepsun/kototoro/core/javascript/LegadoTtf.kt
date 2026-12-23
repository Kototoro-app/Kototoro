package org.skepsun.kototoro.core.javascript

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Legado's `QueryTTF`: the glyph outlines of a TrueType font keyed by code point, so `java.replaceFont` can map an
 * obfuscating web font's characters back to the real ones by matching outlines. Pure JVM code, shared by Android,
 * the desktop app and the iOS embedded JVM. The outline strings are compared across fonts, so their format (simple
 * glyphs `x,y|x,y…`, composite glyphs `[{flags:…,…}]`) must stay exactly Legado's.
 */
class LegadoTtf(buffer: ByteArray) : LegadoQueryTtf {
    val unicodeToGlyph = HashMap<Int, String?>()
    val glyphToUnicode = HashMap<String, Int>()
    val unicodeToGlyphId = HashMap<Int, Int>()

    private class Table(val offset: Int, val length: Int)

    private class Component(
        val flags: Int, val glyphIndex: Int, val argument1: Int, val argument2: Int,
        val xScale: Float, val scale01: Float, val scale10: Float, val yScale: Float,
    )

    private class Glyph(
        val contours: Int,
        val flags: IntArray = IntArray(0),
        val x: IntArray = IntArray(0),
        val y: IntArray = IntArray(0),
        val components: List<Component> = emptyList(),
    )

    private val tables = HashMap<String, Table>()
    private var indexToLocFormat = 0
    private var numGlyphs = 0
    private var maxContours = 0
    private var loca = IntArray(0)
    private var glyphs = arrayOfNulls<Glyph>(0)

    init {
        val header = reader(buffer, 0)
        header.int()
        val numTables = header.u16()
        header.position(12)
        repeat(numTables) {
            val tag = String(ByteArray(4).also { header.get(it) }, Charsets.US_ASCII)
            header.int()
            tables[tag] = Table(header.int(), header.int())
        }
        tables["head"]?.let { indexToLocFormat = reader(buffer, it.offset + 50).short.toInt() }
        readCmap(buffer)
        readLoca(buffer)
        tables["maxp"]?.let {
            val maxp = reader(buffer, it.offset + 4)
            numGlyphs = maxp.u16()
            maxp.u16()
            maxContours = maxp.u16()
        }
        readGlyf(buffer)
        for ((unicode, id) in unicodeToGlyphId) {
            if (id >= glyphs.size) continue
            val outline = getGlyfById(id)
            unicodeToGlyph[unicode] = outline
            if (outline != null) glyphToUnicode[outline] = unicode
        }
    }

    private fun readCmap(buffer: ByteArray) {
        val table = tables["cmap"] ?: return
        val reader = reader(buffer, table.offset)
        reader.u16()
        val count = reader.u16()
        val offsets = (0 until count).map { reader.u16(); reader.u16(); reader.int() }
        val seen = HashSet<Int>()
        for (offset in offsets) {
            if (!seen.add(offset)) continue
            reader.position(table.offset + offset)
            val format = reader.u16()
            val length = reader.u16()
            reader.u16()
            when (format) {
                0 -> {
                    val ids = IntArray(length - 6) { reader.u8() }
                    ids.forEachIndexed { unicode, id -> if (id != 0) unicodeToGlyphId[unicode] = id }
                }
                4 -> {
                    val segments = reader.u16() / 2
                    repeat(3) { reader.u16() }
                    val end = IntArray(segments) { reader.u16() }
                    reader.u16()
                    val start = IntArray(segments) { reader.u16() }
                    val delta = IntArray(segments) { reader.short.toInt() }
                    val rangeOffsets = IntArray(segments) { reader.u16() }
                    val idCount = (length - 16 - segments * 8) / 2
                    val ids = IntArray(idCount) { reader.u16() }
                    for (segment in 0 until segments) {
                        for (unicode in start[segment]..end[segment]) {
                            val id = if (rangeOffsets[segment] == 0) {
                                (unicode + delta[segment]) and 0xFFFF
                            } else {
                                val index = rangeOffsets[segment] / 2 + unicode - start[segment] + segment - segments
                                if (index < idCount) ids[index] + delta[segment] else 0
                            }
                            if (id != 0) unicodeToGlyphId[unicode] = id
                        }
                    }
                }
                6 -> {
                    val first = reader.u16()
                    val entries = reader.u16()
                    for (index in 0 until entries) unicodeToGlyphId[first + index] = reader.u16()
                }
            }
        }
    }

    private fun readLoca(buffer: ByteArray) {
        val table = tables["loca"] ?: return
        val reader = reader(buffer, table.offset)
        loca = if (indexToLocFormat == 0) IntArray(table.length / 2) { reader.u16() * 2 }
        else IntArray(table.length / 4) { reader.int() }
    }

    private fun readGlyf(buffer: ByteArray) {
        val table = tables["glyf"] ?: return
        glyphs = arrayOfNulls(numGlyphs)
        val reader = reader(buffer, 0)
        for (index in 0 until numGlyphs) {
            if (loca[index] == loca[index + 1]) continue
            reader.position(table.offset + loca[index])
            val contours = reader.short.toInt()
            if (contours > maxContours) continue
            repeat(4) { reader.short }
            if (contours == 0) continue
            glyphs[index] = if (contours > 0) simpleGlyph(reader, contours) else compositeGlyph(reader, contours)
        }
    }

    private fun simpleGlyph(reader: ByteBuffer, contours: Int): Glyph {
        val endPoints = IntArray(contours) { reader.u16() }
        val instructions = reader.u16()
        reader.position(reader.position() + instructions)
        val count = endPoints.last() + 1
        val flags = IntArray(count)
        var n = 0
        while (n < count) {
            val flag = reader.u8()
            flags[n] = flag
            if (flag and 0x08 == 0x08) {
                var repeats = reader.u8()
                while (repeats > 0) { flags[++n] = flag; repeats-- }
            }
            n++
        }
        val x = IntArray(count) { i ->
            when (flags[i] and 0x12) {
                0x02 -> -reader.u8()
                0x12 -> reader.u8()
                0x00 -> reader.short.toInt()
                else -> 0
            }
        }
        val y = IntArray(count) { i ->
            when (flags[i] and 0x24) {
                0x04 -> -reader.u8()
                0x24 -> reader.u8()
                0x00 -> reader.short.toInt()
                else -> 0
            }
        }
        return Glyph(contours, flags, x, y)
    }

    private fun compositeGlyph(reader: ByteBuffer, contours: Int): Glyph {
        val components = ArrayList<Component>()
        while (true) {
            val flags = reader.u16()
            val glyphIndex = reader.u16()
            val (argument1, argument2) = when (flags and 0b11) {
                0b00 -> reader.u8() to reader.u8()
                0b10 -> reader.get().toInt() to reader.get().toInt()
                0b01 -> reader.u16() to reader.u16()
                else -> reader.short.toInt() to reader.short.toInt()
            }
            var xScale = 0f
            var scale01 = 0f
            var scale10 = 0f
            var yScale = 0f
            when (flags and 0b11001000) {
                0b00001000 -> { xScale = reader.scale(); yScale = xScale }
                0b01000000 -> { xScale = reader.scale(); yScale = reader.scale() }
                0b10000000 -> { xScale = reader.scale(); scale01 = reader.scale(); scale10 = reader.scale(); yScale = reader.scale() }
            }
            components += Component(flags, glyphIndex, argument1, argument2, xScale, scale01, scale10, yScale)
            if (flags and 0x20 == 0) break
        }
        return Glyph(contours, components = components)
    }

    fun getGlyfById(glyfId: Int): String? {
        val glyph = glyphs[glyfId] ?: return null
        return if (glyph.contours >= 0) {
            glyph.flags.indices.joinToString("|") { "${glyph.x[it]},${glyph.y[it]}" }
        } else {
            glyph.components.joinToString(",", "[", "]") {
                "{flags:${it.flags},glyphIndex:${it.glyphIndex},arg1:${it.argument1},arg2:${it.argument2}," +
                    "xScale:${it.xScale},scale01:${it.scale01},scale10:${it.scale10},yScale:${it.yScale}}"
            }
        }
    }

    override fun getGlyfIdByUnicode(unicode: Int): Int = unicodeToGlyphId[unicode] ?: 0

    override fun getGlyfByUnicode(unicode: Int): String? = unicodeToGlyph[unicode]

    override fun getUnicodeByGlyf(glyph: String?): Int = glyphToUnicode[glyph] ?: 0

    override fun isBlankUnicode(unicode: Int): Boolean = when (unicode) {
        0x0009, 0x0020, 0x00A0, 0x2002, 0x2003, 0x2007, 0x200A, 0x200B, 0x200C, 0x200D, 0x202F, 0x205F -> true
        else -> false
    }

    private companion object {
        fun reader(buffer: ByteArray, position: Int): ByteBuffer =
            ByteBuffer.wrap(buffer).order(ByteOrder.BIG_ENDIAN).also { it.position(position) }

        fun ByteBuffer.u16(): Int = short.toInt() and 0xFFFF
        fun ByteBuffer.int(): Int = getInt()
        fun ByteBuffer.u8(): Int = get().toInt() and 0xFF
        fun ByteBuffer.scale(): Float = u16().toFloat() / 16384.0f
    }
}
