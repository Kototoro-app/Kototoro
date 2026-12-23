package org.skepsun.kototoro.video.player

import androidx.media3.common.MimeTypes
import java.io.ByteArrayInputStream
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class LocalSubtitleInspectorTest {
    @Test
    fun `webvtt accepts utf8 with optional bom and title header`() {
        val plain = "WEBVTT\n\n00:00:00.000 --> 00:00:01.000\nHello".toByteArray()
        val withBom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) +
            "WEBVTT - English\n\n00:00:00.000 --> 00:00:01.000\nHello".toByteArray()
        val withCrlf = "WEBVTT\r\n\r\n00:00:00.000 --> 00:00:01.000\r\nHello".toByteArray()

        listOf(plain, withBom, withCrlf).forEach { bytes ->
            assertEquals(
                LocalSubtitleInspector.Inspection.Valid(MimeTypes.TEXT_VTT),
                LocalSubtitleInspector.inspect(bytes),
            )
        }
    }

    @Test
    fun `webvtt rejects leading whitespace blank lines and invalid headers`() {
        val samples = listOf(
            "\n\nWEBVTT\n\n00:00:00.000 --> 00:00:01.000\nText",
            "  \t WEBVTT\n\n00:00:00.000 --> 00:00:01.000\nText",
            "webvtt\n\n00:00:00.000 --> 00:00:01.000\nText",
            "WEBVTTX\n\n00:00:00.000 --> 00:00:01.000\nText",
        )
        samples.forEach { text ->
            assertEquals(
                LocalSubtitleInspector.Inspection.Unsupported,
                LocalSubtitleInspector.inspect(text.toByteArray()),
            )
        }
    }

    @Test
    fun `srt requires a standalone numeric cue index`() {
        val withoutIndex = "00:00:01,500 --> 00:00:03,000\nNo index".toByteArray()
        val indentedIndex = "  1\n00:00:01,500 --> 00:00:03,000\nIndented".toByteArray()
        val doubleIndex = "1\n2\n00:00:01,500 --> 00:00:03,000\nDouble".toByteArray()
        val leadingBlankLines = "\r\n\r\n1\r\n00:00:01,500 --> 00:00:03,200\r\nLine".toByteArray()

        listOf(withoutIndex, indentedIndex, doubleIndex).forEach { bytes ->
            assertEquals(LocalSubtitleInspector.Inspection.Unsupported, LocalSubtitleInspector.inspect(bytes))
        }
        assertEquals(
            LocalSubtitleInspector.Inspection.Valid(MimeTypes.APPLICATION_SUBRIP),
            LocalSubtitleInspector.inspect(leadingBlankLines),
        )
    }

    @Test
    fun `srt accepts comma milliseconds optional hours and no milliseconds`() {
        val samples = listOf(
            "1\n00:00:01,500 --> 00:00:03,000\nBaseline",
            "1\n0:00:01,500 --> 0:00:03,000\nShort hour",
            "1\n000:00:01,500 --> 000:00:03,000\nThree digit hour",
            "1\n01:30,500 --> 02:45,000\nNo hour",
            "1\n00:00:01 --> 00:00:02\nNo milliseconds",
            "1\n00:00:01,000 --> 00:00:02,000\nFirst comma\n\n2\n00:00:03.000 --> 00:00:04.000\nSecond dot",
            "1\n00:00:01.000 --> 00:00:02.000\nFirst dot\n\n2\n00:00:03,000 --> 00:00:04,000\nSecond comma",
        )
        samples.forEach { text ->
            assertEquals(
                LocalSubtitleInspector.Inspection.Valid(MimeTypes.APPLICATION_SUBRIP),
                LocalSubtitleInspector.inspect(text.toByteArray()),
                text,
            )
        }
    }

    @Test
    fun `srt rejects dot milliseconds and short millisecond fields`() {
        val samples = listOf(
            "1\n00:00:01.500 --> 00:00:03.000\nDot ms",
            "1\n0:00:01.500 --> 0:00:03.000\nShort hour dot",
            "1\n00:00:01,5 --> 00:00:03,00\nShort ms",
            "\n\n1\n00:00:01.500 --> 00:00:03.000\nDot after blank line",
        )
        samples.forEach { text ->
            assertEquals(
                LocalSubtitleInspector.Inspection.Unsupported,
                LocalSubtitleInspector.inspect(text.toByteArray()),
                text,
            )
        }
    }

    @Test
    fun `utf16 vtt is rejected with or without bom`() {
        val text = "WEBVTT\n\n00:00:00.000 --> 00:00:01.000\nHello"
        val samples = listOf(
            utf16(text, StandardCharsets.UTF_16LE, bom = true),
            utf16(text, StandardCharsets.UTF_16BE, bom = true),
            text.toByteArray(StandardCharsets.UTF_16LE),
            text.toByteArray(StandardCharsets.UTF_16BE),
        )

        samples.forEach { bytes ->
            assertEquals(LocalSubtitleInspector.Inspection.Unsupported, LocalSubtitleInspector.inspect(bytes))
        }
    }

    @Test
    fun `utf16 srt is accepted only with bom`() {
        val text = "1\n00:00:01,500 --> 00:00:03,000\nHello SRT\n"
        val leBom = utf16(text, StandardCharsets.UTF_16LE, bom = true)
        val beBom = utf16(text, StandardCharsets.UTF_16BE, bom = true)
        val leNoBom = text.toByteArray(StandardCharsets.UTF_16LE)
        val beNoBom = text.toByteArray(StandardCharsets.UTF_16BE)

        listOf(leBom, beBom).forEach { bytes ->
            assertEquals(
                LocalSubtitleInspector.Inspection.Valid(MimeTypes.APPLICATION_SUBRIP),
                LocalSubtitleInspector.inspect(bytes),
            )
        }
        listOf(leNoBom, beNoBom).forEach { bytes ->
            assertEquals(LocalSubtitleInspector.Inspection.Unsupported, LocalSubtitleInspector.inspect(bytes))
        }
    }

    @Test
    fun `srt timing arrow must stay on one line`() {
        val brokenAcrossLines = "1\n\n00:00:01,000\n-->\n00:00:03,200\nText".toByteArray()
        val spacedOnOneLine = "1\n00:00:01,000\t-->\t 00:00:03,200\nText".toByteArray()

        assertEquals(
            LocalSubtitleInspector.Inspection.Unsupported,
            LocalSubtitleInspector.inspect(brokenAcrossLines),
        )
        assertEquals(
            LocalSubtitleInspector.Inspection.Valid(MimeTypes.APPLICATION_SUBRIP),
            LocalSubtitleInspector.inspect(spacedOnOneLine),
        )
    }

    @Test
    fun `empty whitespace and unsupported formats are rejected`() {
        assertEquals(LocalSubtitleInspector.Inspection.Empty, LocalSubtitleInspector.inspect(ByteArray(0)))
        assertEquals(LocalSubtitleInspector.Inspection.Empty, LocalSubtitleInspector.inspect(" \r\n\t ".toByteArray()))
        assertEquals(
            LocalSubtitleInspector.Inspection.Empty,
            LocalSubtitleInspector.inspect(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())),
        )
        assertEquals(
            LocalSubtitleInspector.Inspection.Unsupported,
            LocalSubtitleInspector.inspect("[Script Info]\nTitle: test\n[Events]".toByteArray()),
        )
        assertEquals(
            LocalSubtitleInspector.Inspection.Unsupported,
            LocalSubtitleInspector.inspect("just some plain text".toByteArray()),
        )
        assertEquals(
            LocalSubtitleInspector.Inspection.Unsupported,
            LocalSubtitleInspector.inspect("1\n00:00:00.000 --> 00:00:01.000".toByteArray()),
        )
    }

    @Test
    fun `display label strips supported extension and falls back on empty names`() {
        assertEquals("Episode 1.en", LocalSubtitleInspector.displayLabel("Episode 1.en.SRT", "Local subtitle"))
        assertEquals("movie", LocalSubtitleInspector.displayLabel("/storage/Download/movie.vtt", "Local subtitle"))
        assertEquals("sub", LocalSubtitleInspector.displayLabel("C:\\subs\\sub.VTT", "Local subtitle"))
        assertEquals("notes", LocalSubtitleInspector.displayLabel("notes.ass", "Local subtitle"))
        assertEquals("Local subtitle", LocalSubtitleInspector.displayLabel("   ", "Local subtitle"))
        assertEquals("Local subtitle", LocalSubtitleInspector.displayLabel("dir/", "Local subtitle"))
        assertEquals("Local subtitle", LocalSubtitleInspector.displayLabel(".srt", "Local subtitle"))
        assertEquals("Local subtitle", LocalSubtitleInspector.displayLabel(null, "Local subtitle"))
    }

    @Test
    fun `supported extension matching is case insensitive`() {
        assertEquals(true, LocalSubtitleInspector.hasSupportedExtension("sub.srt"))
        assertEquals(true, LocalSubtitleInspector.hasSupportedExtension("sub.VTT"))
        assertEquals(true, LocalSubtitleInspector.hasSupportedExtension("sub.ass"))
        assertEquals(true, LocalSubtitleInspector.hasSupportedExtension("sub.SSA"))
        assertEquals(false, LocalSubtitleInspector.hasSupportedExtension(null))
    }

    @Test
    fun `read prefix stops at limit and handles short reads`() {
        val input = object : java.io.InputStream() {
            private val chunks = ArrayDeque(listOf(byteArrayOf(1, 2), byteArrayOf(3), byteArrayOf(4, 5, 6)))
            override fun read(): Int = throw UnsupportedOperationException()
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                val chunk = chunks.removeFirstOrNull() ?: return -1
                val count = minOf(len, chunk.size)
                System.arraycopy(chunk, 0, b, off, count)
                if (count < chunk.size) chunks.addFirst(chunk.copyOfRange(count, chunk.size))
                return count
            }
        }

        assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5), LocalSubtitleInspector.readPrefix(input, limit = 5))
        assertEquals(
            5,
            LocalSubtitleInspector.readPrefix(ByteArrayInputStream(byteArrayOf(1, 2, 3, 4, 5)), limit = 10).size,
        )
    }

    private fun utf16(text: String, charset: Charset, bom: Boolean): ByteArray {
        val body = text.toByteArray(charset)
        if (!bom) return body
        val prefix = if (charset == StandardCharsets.UTF_16LE) {
            byteArrayOf(0xFF.toByte(), 0xFE.toByte())
        } else {
            byteArrayOf(0xFE.toByte(), 0xFF.toByte())
        }
        return prefix + body
    }
}
