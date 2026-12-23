package org.skepsun.kototoro.core.net.subtitle

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SubtitleTimelineTest {
    @Test fun `normalize real GB18030 extended Unicode bytes without guessing`() {
        val gb18030 = "d6d0cec495328236".hexBytes()
        val raw = legacySrt(gb18030)
        assertTrue(normalizeSubtitleAsset(raw).bytes.decodeToString().endsWith("中文𠀀\n"))
        expectFailure(SubtitleProviderFailure.UNSUPPORTED) { normalizeSubtitleAsset(raw, "Big5") }
    }

    @Test fun `normalize real Big5 bytes with explicit choice and preserve detected filename`() {
        val raw = legacySrt("c163c5e9a672b9f5".hexBytes())
        val normalized = normalizeSubtitleAsset(raw, "Big5", "zh-Hant")
        assertEquals("my subtitle.srt", normalized.fileName)
        assertTrue(normalized.bytes.decodeToString().endsWith("繁體字幕\n"))
    }

    @Test fun `ambiguity asks rather than guessing from a provider language hint`() {
        val raw = legacySrt("d6d0cec4".hexBytes())
        expectFailure(SubtitleProviderFailure.ENCODING_REQUIRED) { normalizeSubtitleAsset(raw, languageHint = "zh-Hans") }
        assertTrue(normalizeSubtitleAsset(raw, "GB18030").bytes.decodeToString().endsWith("中文\n"))
        assertFalse(normalizeSubtitleAsset(raw, "Big5").bytes.decodeToString().endsWith("中文\n"))
        expectFailure(SubtitleProviderFailure.UNSUPPORTED) { normalizeSubtitleAsset(raw, "UTF-8") }
    }

    @Test fun `strict UTF8 and UTF16 keep supplementary characters and reject broken code units`() {
        val reference = "1\r\n00:00:01,000 --> 00:00:02,000\r\n中文𠀀\r\n"
        val asset = subtitle("show.vtt", reference)
        assertArrayEquals(asset.bytes, normalizeSubtitleAsset(asset.copy(bytes = "efbbbf".hexBytes() + asset.bytes)).bytes)
        for ((bom, charset) in listOf("fffe" to Charsets.UTF_16LE, "feff" to Charsets.UTF_16BE)) {
            val raw = asset.copy(bytes = bom.hexBytes() + reference.toByteArray(charset))
            assertArrayEquals(asset.bytes, normalizeSubtitleAsset(raw).bytes)
            expectFailure(SubtitleProviderFailure.UNSUPPORTED) {
                normalizeSubtitleAsset(raw.copy(bytes = raw.bytes + byteArrayOf(0)))
            }
            expectFailure(SubtitleProviderFailure.UNSUPPORTED) { normalizeSubtitleAsset(raw, "UTF-8") }
        }
        expectFailure(SubtitleProviderFailure.UNSUPPORTED) { normalizeSubtitleAsset(legacySrt("813081".hexBytes())) }
        expectFailure(SubtitleProviderFailure.UNSUPPORTED) { normalizeSubtitleAsset(legacySrt("817f".hexBytes()), "Big5") }
    }

    @Test fun `SRT shifts with subsecond precision and truncates or discards crossed cues`() {
        val raw = subtitle("show.srt", """
            1
            00:00:00,010 --> 00:00:00,100
            Gone

            2
            00:00:00,150 --> 00:00:01,123
            First line
            第二行

            3
            00:00:03,100 --> 00:00:04,001
            Later
        """.trimIndent() + "\n\n")
        assertArrayEquals(raw.bytes, shiftSubtitleAsset(raw, 0).bytes)
        val delayed = shiftSubtitleAsset(raw, 1456).bytes.decodeToString()
        assertTrue(delayed.contains("00:00:01,606 --> 00:00:02,579"))
        val advanced = shiftSubtitleAsset(raw, -200).bytes.decodeToString()
        assertFalse("Gone" in advanced)
        assertTrue("1\n00:00:00,000 --> 00:00:00,923\nFirst line\n第二行" in advanced)
        assertTrue("2\n00:00:02,900 --> 00:00:03,801\nLater" in advanced)
        assertTrue(advanced.endsWith("\n\n"))
        expectFailure(SubtitleProviderFailure.NOT_FOUND) { shiftSubtitleAsset(raw, -5000) }
        expectFailure(SubtitleProviderFailure.UNSUPPORTED) { shiftSubtitleAsset(raw, Long.MIN_VALUE) }
    }

    @Test fun `SubRip normalizes Media3 compatible optional hours or milliseconds`() {
        val raw = subtitle("legacy.srt", """
            1
            00:01 --> 00:03
            No hours or milliseconds

            2
            00:05,200 --> 00:07,500
            No hours

            3
            0:00:08-->0:00:10,010
            Mixed fields
        """.trimIndent() + "\n\n")
        val normalized = normalizeSubtitleAsset(raw).bytes.decodeToString()
        assertTrue("00:00:01,000 --> 00:00:03,000" in normalized)
        assertTrue("00:00:05,200 --> 00:00:07,500" in normalized)
        assertTrue("00:00:08,000 --> 00:00:10,010" in normalized)
        assertTrue(normalized.endsWith("\n\n"))
        assertEquals(normalized, shiftSubtitleAsset(raw, 0).bytes.decodeToString())
        assertTrue("00:00:04,900 --> 00:00:07,200" in shiftSubtitleAsset(raw, -300).bytes.decodeToString())
        for (invalid in listOf("00:55 --> 00:66", "00:01.200 --> 00:03.500", "00:01,20 --> 00:03,1", "00:04 --> 00:02")) {
            expectFailure(SubtitleProviderFailure.UNSUPPORTED) {
                normalizeSubtitleAsset(subtitle("wrong.srt", "1\n$invalid\nText"))
            }
        }
    }

    @Test fun `WebVTT keeps header, metadata, cue settings, labels and inline timestamp semantics`() {
        val raw = subtitle("show.vtt", """
            WEBVTT test
            X-TIMESTAMP-MAP=LOCAL:00:00:00.000,MPEGTS:90000

            STYLE
            ::cue { color: lime }

            REGION
            id:top

            NOTE find me
            00:08.000 --> 00:09.000

            cue-01
            00:00.100 --> 00:03.000 line:5% align:start region:top
            Read <00:00.200>early <00:02.100>late
            line two
        """.trimIndent() + "\n\n")
        val text = shiftSubtitleAsset(raw, -1000).bytes.decodeToString()
        for (metadata in listOf("WEBVTT test", "X-TIMESTAMP-MAP=LOCAL:00:00:00.000,MPEGTS:90000",
            "::cue { color: lime }", "REGION\nid:top", "NOTE find me\n00:08.000 --> 00:09.000",
            "cue-01\n00:00:00.000 --> 00:00:02.000 line:5% align:start region:top",
            "Read early <00:00:01.100>late\nline two")) assertTrue(metadata in text, metadata)
        assertTrue(text.endsWith("\n\n"))
    }

    @Test fun `ASS keeps styles and commas in arbitrary event field order with no timing drift`() {
        val raw = subtitle("a.srt", """
            [Script Info]
            ScriptType: v4.00+

            [V4+ Styles]
            Format: Name, Fontname
            Style: Default,Example

            [Events]
            Format: Layer, End, Text, Style, Start
            Comment: 0,0:00:01.00,editor comment,Default,0:00:00.01
            Dialogue: 0,0:00:01.00,{\i1}First, second{\i0}\NNext,Default,0:00:00.01
        """.trimIndent())
        val normalized = normalizeSubtitleAsset(raw)
        assertEquals("a.ass", normalized.fileName)
        val delayed = shiftSubtitleAsset(normalized, 95)
        val advanced = shiftSubtitleAsset(normalized, -95)
        assertTrue("Style: Default,Example" in delayed.bytes.decodeToString())
        assertTrue("""Dialogue: 0,0:00:01.10,{\i1}First, second{\i0}\NNext,Default,0:00:00.11""" in delayed.bytes.decodeToString())
        assertTrue("Comment: 0,0:00:00.90,editor comment,Default,0:00:00.00" in advanced.bytes.decodeToString())
        assertTrue("Dialogue: 0,0:00:00.90," in advanced.bytes.decodeToString())
    }

    @Test fun `SSA marked events keep their format and style section`() {
        val raw = subtitle("a.ass", """
            [Script Info]
            ScriptType: v4.00
            [V4 Styles]
            Style: Default,Arial
            [Events]
            Format: Marked, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
            Dialogue: Marked=0,0:00:01.25,0:00:01.75,Default,,0,0,0,,Hi, there
        """.trimIndent())
        val shifted = shiftSubtitleAsset(normalizeSubtitleAsset(raw), 200)
        assertEquals("a.ssa", shifted.fileName)
        assertTrue("Dialogue: Marked=0,0:00:01.45,0:00:01.95,Default,,0,0,0,,Hi, there" in shifted.bytes.decodeToString())
    }

    @Test fun `reject malformed later cues, embedded attachments and binary payloads`() {
        val raw = subtitle("show.srt", "1\n00:00:01,000 --> 00:00:02,000\nText\n\n2\nBad timing\nText")
        expectFailure(SubtitleProviderFailure.UNSUPPORTED) { normalizeSubtitleAsset(raw) }
        expectFailure(SubtitleProviderFailure.UNSUPPORTED) { normalizeSubtitleAsset(legacySrt(byteArrayOf(0, 1, 2))) }
        val ass = "[Script Info]\nScriptType: v4.00+\n[Events]\nDialogue: 0,0:00:00.00,0:00:01.00,Default,,0,0,0,,Text\n"
        for (extra in listOf("[Fonts]\nfontname: embedded.ttf", "[Graphics]\nfilename: image.png",
            "Sound: 0,0:00:00.00,0:00:01.00,Default,,0,0,0,,external.wav")) {
            expectFailure(SubtitleProviderFailure.UNSUPPORTED) { normalizeSubtitleAsset(subtitle("unsafe.ass", ass + extra)) }
        }
    }

    @Test fun `bound bytes, cue count, and shifted timestamps`() {
        expectFailure(SubtitleProviderFailure.OVERSIZE) {
            normalizeSubtitleAsset(SubtitleAsset("large.srt", ByteArray(MAX_ONLINE_SUBTITLE_BYTES + 1)))
        }
        val repeated = "1\n00:00:01,000 --> 00:00:02,000\nA\n\n".repeat(25_001)
        expectFailure(SubtitleProviderFailure.OVERSIZE) { normalizeSubtitleAsset(subtitle("large.srt", repeated)) }
        val latest = subtitle("latest.srt", "1\n999999:59:59,000 --> 999999:59:59,999\nLast\n")
        expectFailure(SubtitleProviderFailure.UNSUPPORTED) { shiftSubtitleAsset(latest, 1) }
    }

    private fun legacySrt(payload: ByteArray) = SubtitleAsset(
        "../my subtitle.bin",
        "1\n00:00:01,000 --> 00:00:02,000\n".encodeToByteArray() + payload + byteArrayOf(10),
    )

    private fun subtitle(name: String, text: String) = SubtitleAsset(name, text.encodeToByteArray())

    private fun expectFailure(expected: SubtitleProviderFailure, block: () -> Unit) {
        assertEquals(expected, assertThrows(SubtitleProviderException::class.java, block).reason)
    }

    private fun String.hexBytes(): ByteArray = chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}
