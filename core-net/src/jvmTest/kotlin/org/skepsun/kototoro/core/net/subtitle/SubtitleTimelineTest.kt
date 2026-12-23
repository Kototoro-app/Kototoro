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

    @Test fun `UTF16 without BOM asks for an explicit choice and retries the untouched bytes`() {
        val srt = "1\r\n00:00:01,000 --> 00:00:02,000\r\nPlain English\r\n"
        val documents = listOf(
            subtitle("show.srt", srt),
            subtitle("show.srt", srt.replace("Plain English", "中文𠀀")),
            subtitle("show.vtt", "WEBVTT\n\n00:01.000 --> 00:02.000\nPlain English\n"),
            subtitle("show.ass", "[Script Info]\nScriptType: v4.00+\n[Events]\n" +
                "Dialogue: 0,0:00:00.00,0:00:01.00,Default,,0,0,0,,Text\n"),
        )
        for (document in documents) {
            for ((name, charset) in listOf("UTF-16LE" to Charsets.UTF_16LE, "UTF-16BE" to Charsets.UTF_16BE)) {
                val raw = document.copy(bytes = document.bytes.decodeToString().toByteArray(charset))
                val original = raw.bytes.copyOf()
                for (hint in listOf(null, "en", "zh-Hant")) {
                    expectFailure(SubtitleProviderFailure.ENCODING_REQUIRED) {
                        normalizeSubtitleAsset(raw, languageHint = hint)
                    }
                }
                assertArrayEquals(original, raw.bytes)
                assertArrayEquals(document.bytes, normalizeSubtitleAsset(raw, name).bytes)
                val other = if (name == "UTF-16LE") "UTF-16BE" else "UTF-16LE"
                for (wrong in listOf(other, "UTF-8", "GB18030", "Big5")) {
                    expectFailure(SubtitleProviderFailure.UNSUPPORTED) { normalizeSubtitleAsset(raw, wrong) }
                }
            }
        }
    }

    @Test fun `long UTF16 without BOM is not misreported because of its wrong byte order`() {
        val text = "1\n00:00:01,000 --> 00:00:02,000\nPlain English\n\n".repeat(2_000)
        for (charset in listOf(Charsets.UTF_16LE, Charsets.UTF_16BE)) {
            expectFailure(SubtitleProviderFailure.ENCODING_REQUIRED) {
                normalizeSubtitleAsset(SubtitleAsset("long.srt", text.toByteArray(charset)))
            }
        }
    }

    @Test fun `NUL bytes in anything but a valid UTF16 subtitle stay unsupported`() {
        val srt = "1\n00:00:01,000 --> 00:00:02,000\nText"
        val invalid = listOf(
            ByteArray(4096) { (it * 31).toByte() },
            "hello, not a subtitle".toByteArray(Charsets.UTF_16LE),
            srt.toByteArray(Charsets.UTF_16LE) + byteArrayOf(0),
            (srt + "\uD800\n").let { value ->
                value.flatMap { listOf(it.code.toByte(), (it.code shr 8).toByte()) }.toByteArray()
            },
            (srt + "\u0000").toByteArray(Charsets.UTF_16LE),
            (srt + "\u0000").encodeToByteArray(),
            srt.toByteArray(Charsets.UTF_32LE),
        )
        for (bytes in invalid) {
            expectFailure(SubtitleProviderFailure.UNSUPPORTED) { normalizeSubtitleAsset(SubtitleAsset("a.srt", bytes)) }
        }
    }

    @Test fun `SRT dialogue that looks like a time range is neither rejected nor shifted`() {
        val body = "Lunch break\n12:30 --> 13:00\n101\n14:00 --> 13:00\n01:12:30 --> 01:13:00\nleft --> right"
        val raw = subtitle("show.srt", "1\n00:00:01,000 --> 00:00:02,000\nFirst\n\n" +
            "2\n00:00:05,000 --> 00:00:07,000\n$body\n\n3\n00:00:08,000 --> 00:00:09,000\n12:30 --> 13:00\n")
        assertArrayEquals(raw.bytes, normalizeSubtitleAsset(raw).bytes)
        val delayed = shiftSubtitleAsset(raw, 500).bytes.decodeToString()
        assertTrue("2\n00:00:05,500 --> 00:00:07,500\n$body\n\n" in delayed)
        assertTrue(delayed.endsWith("3\n00:00:08,500 --> 00:00:09,500\n12:30 --> 13:00\n"))
        assertEquals("\n1\n00:00:03,000 --> 00:00:05,000\n$body\n\n2\n00:00:06,000 --> 00:00:07,000\n12:30 --> 13:00\n",
            shiftSubtitleAsset(raw, -2_000).bytes.decodeToString())
    }

    @Test fun `SRT cues merged by a missing separator remain malformed`() {
        for (merged in listOf(
            "1\n00:00:01,000 --> 00:00:02,000\nA\n2\n00:00:03,000 --> 00:00:04,000\nB",
            "00:00:01,000 --> 00:00:02,000\nA\n00:00:03,000 --> 00:00:04,000\nB",
            "1\n00:01 --> 00:02\nA\n2\n00:03 --> 00:04\nB",
            "1\n00:00:01,000 --> 00:00:02,000\nA\n2\n00:03 --> 00:04\nB",
            "1\n00:00:01,000 --> 00:00:02,000\n2\n00:03 --> 00:04\nB",
            "1\n00:00:01,000 --> 00:00:02,000\nA\n2\n00:00:03.000 --> 00:00:04.000\nB",
            "1\n00:00:01,000 --> 00:00:02,000",
            "00:00:01,000 --> 00:00:02,000",
            "00:00:02,000 --> 00:00:01,000\nA",
            "title\n00:00:01,000 --> 00:00:02,000\nA",
        )) {
            expectFailure(SubtitleProviderFailure.UNSUPPORTED) { normalizeSubtitleAsset(subtitle("bad.srt", merged)) }
        }
    }

    @Test fun `SRT without indices is numbered for players without touching the input`() {
        val raw = subtitle("plain.srt", "00:00:00,100 --> 00:00:00,900\r\nGone\r\n\r\n" +
            "7\r\n00:00:01,500 --> 00:00:03,000\r\nNumbered\r\n\r\n" +
            "00:04 --> 00:05\r\n42\r\n12:30 --> 13:00\r\n")
        val original = raw.bytes.copyOf()
        val normalized = normalizeSubtitleAsset(raw)
        assertEquals("1\n00:00:00,100 --> 00:00:00,900\nGone\n\n2\n00:00:01,500 --> 00:00:03,000\nNumbered\n\n" +
            "3\n00:00:04,000 --> 00:00:05,000\n42\n12:30 --> 13:00\n", normalized.bytes.decodeToString())
        assertArrayEquals(normalized.bytes, normalizeSubtitleAsset(normalized).bytes)
        assertArrayEquals(normalized.bytes, shiftSubtitleAsset(raw, 0).bytes)
        val expected = "\n1\n00:00:00,500 --> 00:00:02,000\nNumbered\n\n" +
            "2\n00:00:03,000 --> 00:00:04,000\n42\n12:30 --> 13:00\n"
        assertEquals(expected, shiftSubtitleAsset(raw, -1_000).bytes.decodeToString())
        assertEquals(expected, shiftSubtitleAsset(normalized, -1_000).bytes.decodeToString())
        assertArrayEquals(original, raw.bytes)
    }

    @Test fun `generated SRT indices never turn dialogue into a merged cue`() {
        val body = "2\n12:30 --> 13:00\n3\n14:00 --> 15:00\nText"
        val raw = subtitle("plain.srt", "00:00:01,000 --> 00:00:02,000\n$body\n\n00:00:03,000 --> 00:00:04,000\nNext\n")
        val normalized = normalizeSubtitleAsset(raw)
        assertEquals("3\n00:00:01,000 --> 00:00:02,000\n$body\n\n4\n00:00:03,000 --> 00:00:04,000\nNext\n",
            normalized.bytes.decodeToString())
        assertArrayEquals(normalized.bytes, normalizeSubtitleAsset(normalized).bytes)
        for (offset in listOf(500L, -500L)) {
            val shifted = shiftSubtitleAsset(raw, offset)
            assertTrue(body in shifted.bytes.decodeToString())
            assertArrayEquals(shifted.bytes, shiftSubtitleAsset(normalized, offset).bytes)
            assertArrayEquals(normalized.bytes, shiftSubtitleAsset(shifted, -offset).bytes)
        }
        // Dropping earlier cues renumbers the last one down to the value before its own dialogue number.
        for ((dialogue, index) in listOf("2\n12:30 --> 13:00\nLunch" to 2, "2\n12:30 --> 13:00" to 1)) {
            val numbered = subtitle("show.srt", (1..4).joinToString("\n\n") {
                "$it\n00:00:0$it,000 --> 00:00:0$it,900\n" + if (it == 4) dialogue else "Text"
            })
            val advanced = shiftSubtitleAsset(numbered, -3_900)
            assertEquals("$index\n00:00:00,100 --> 00:00:01,000\n$dialogue",
                advanced.bytes.decodeToString().trimStart())
            assertArrayEquals(advanced.bytes, normalizeSubtitleAsset(advanced).bytes)
        }
    }

    @Test fun `SRT dialogue with the next number and an impossible time range is not a merged cue`() {
        for (range in listOf(
            "14:00 --> 13:00", "13:00 --> 13:00", "12:60 --> 13:00", "12:30 --> 60:00", "00:61:00 --> 02:00:00",
            "00:14:00.000 --> 00:13:00.000", "00:03,5 --> 00:03,500",
        )) {
            val raw = subtitle("show.srt", "1\n00:00:01,000 --> 00:00:05,000\n2\n$range\nLunch\n\n" +
                "2\n00:00:06,000 --> 00:00:07,000\nB")
            assertArrayEquals(raw.bytes, normalizeSubtitleAsset(raw).bytes, range)
            val shifted = shiftSubtitleAsset(raw, 500)
            assertEquals("1\n00:00:01,500 --> 00:00:05,500\n2\n$range\nLunch\n\n" +
                "2\n00:00:06,500 --> 00:00:07,500\nB", shifted.bytes.decodeToString())
            assertArrayEquals(raw.bytes, shiftSubtitleAsset(shifted, -500).bytes)
            // Generated numbers need no gap, and an abbreviated enclosing cue behaves the same.
            val plain = raw.copy(bytes = raw.bytes.copyOfRange(2, raw.bytes.size))
            assertArrayEquals(raw.bytes, normalizeSubtitleAsset(plain).bytes, range)
            val short = subtitle("show.srt", raw.bytes.decodeToString()
                .replace("00:00:01,000 --> 00:00:05,000", "00:01 --> 00:05"))
            assertArrayEquals(raw.bytes, normalizeSubtitleAsset(short).bytes, range)
        }
    }

    @Test fun `only a standard complete time range ends SRT dialogue without an index`() {
        fun raw(body: String) = subtitle("show.srt", "1\n00:00:01,000 --> 00:00:05,000\n$body")
        for (range in listOf(
            "00:14:00,5 --> 00:13:00,5", "00:14:00,50 --> 00:13:00,50", "00:12:30,5 --> 00:13:00,5",
            "00:12:30,50 --> 00:13:00,50", "00:12:30,000 --> 00:13:00,000 X1:0 X2:9",
        )) {
            for (body in listOf("Meeting\n$range", "Meeting\n$range\nLunch", "2\n$range")) {
                val source = raw(body)
                assertArrayEquals(source.bytes, normalizeSubtitleAsset(source).bytes, body)
                val shifted = shiftSubtitleAsset(source, 500)
                assertEquals("1\n00:00:01,500 --> 00:00:05,500\n$body", shifted.bytes.decodeToString())
                assertArrayEquals(source.bytes, shiftSubtitleAsset(shifted, -500).bytes)
            }
        }
        for (range in listOf("00:12:30,000 --> 00:13:00,000", "00:14:00,000 --> 00:13:00,000")) {
            for (body in listOf("Meeting\n$range", "Meeting\n$range\nLunch", "2\n$range")) {
                expectFailure(SubtitleProviderFailure.UNSUPPORTED) { normalizeSubtitleAsset(raw(body)) }
            }
        }
    }

    @Test fun `SRT dialogue with text after a time range is not a merged cue`() {
        for (range in listOf("12:30 --> 13:00 X1:会议室", "00:12:30,000 --> 00:13:00,000 X1:0 X2:9")) {
            val raw = subtitle("show.srt", "1\n00:00:01,000 --> 00:00:05,000\n2\n$range\nLunch")
            assertArrayEquals(raw.bytes, normalizeSubtitleAsset(raw).bytes)
            val shifted = shiftSubtitleAsset(raw, 500)
            assertEquals("1\n00:00:01,500 --> 00:00:05,500\n2\n$range\nLunch", shifted.bytes.decodeToString())
            assertArrayEquals(raw.bytes, shiftSubtitleAsset(shifted, -500).bytes)
            val plain = raw.copy(bytes = raw.bytes.copyOfRange(2, raw.bytes.size))
            assertArrayEquals(raw.bytes, normalizeSubtitleAsset(plain).bytes)
        }
    }

    @Test fun `SRT dialogue ending in the next number and a time range is not a merged cue`() {
        val following = "\n\n2\n00:00:06,000 --> 00:00:07,000\nB"
        for (range in listOf("12:30 --> 13:00", "00:12:30.000 --> 00:13:00.000")) {
            for (end in listOf("", "\n", "\n \n", following)) {
                val raw = subtitle("show.srt", "1\n00:00:01,000 --> 00:00:05,000\n2\n$range$end")
                assertArrayEquals(raw.bytes, normalizeSubtitleAsset(raw).bytes)
                val shifted = shiftSubtitleAsset(raw, 500)
                assertEquals("1\n00:00:01,500 --> 00:00:05,500\n2\n$range" +
                    end.replace("06,000 --> 00:00:07,000", "06,500 --> 00:00:07,500"), shifted.bytes.decodeToString())
                assertArrayEquals(raw.bytes, shiftSubtitleAsset(shifted, -500).bytes)
                // Without its index the cue still gets number 1: nothing here needs a gap.
                val plain = raw.copy(bytes = raw.bytes.copyOfRange(2, raw.bytes.size))
                assertArrayEquals(raw.bytes, normalizeSubtitleAsset(plain).bytes)
            }
        }
    }

    @Test fun `SRT dialogue with a dotted time range survives normalization and shifting`() {
        val body = "Meeting\n00:12:30.000 --> 00:13:00.000\nLunch"
        val raw = subtitle("show.srt", "1\n00:00:01,000 --> 00:00:05,000\n$body")
        assertArrayEquals(raw.bytes, normalizeSubtitleAsset(raw).bytes)
        assertEquals("1\n00:00:01,500 --> 00:00:05,500\n$body", shiftSubtitleAsset(raw, 500).bytes.decodeToString())
    }

    @Test fun `oversized UTF16 without BOM is reported as oversized`() {
        val cue = "1\n00:00:01,000 --> 00:00:02,000\n"
        for (charset in listOf(Charsets.UTF_16LE, Charsets.UTF_16BE)) {
            fun raw(text: String) = SubtitleAsset("long.srt", text.toByteArray(charset))
            for (text in listOf(
                cue + "a".repeat(65_537),
                cue.removePrefix("1\n") + "a".repeat(65_537),
                "WEBVTT\n\n00:01.000 --> 00:02.000\n" + "a".repeat(65_537),
                "[Script Info]\nTitle: " + "a".repeat(65_537),
                (cue + "A\n\n").repeat(25_001),
                cue + ("中".repeat(1_000) + "\n").repeat(MAX_ONLINE_SUBTITLE_BYTES / 3_000 + 1),
            )) expectFailure(SubtitleProviderFailure.OVERSIZE) { normalizeSubtitleAsset(raw(text)) }
            expectFailure(SubtitleProviderFailure.ENCODING_REQUIRED) {
                normalizeSubtitleAsset(raw(cue + "a".repeat(65_536)))
            }
            for (text in listOf(
                "a".repeat(70_000), cue + "a".repeat(65_537) + "\u0000", "1\nnot a time\n" + "a".repeat(65_537),
            )) expectFailure(SubtitleProviderFailure.UNSUPPORTED) { normalizeSubtitleAsset(raw(text)) }
        }
        // No line breaks in either byte order, but still not a subtitle.
        val binary = ByteArray(300_000) { if (it % 1_000 == 0) 0 else 0x41 }
        expectFailure(SubtitleProviderFailure.UNSUPPORTED) { normalizeSubtitleAsset(SubtitleAsset("a.srt", binary)) }
    }

    @Test fun `adding SRT indices cannot exceed the line limit`() {
        val cue = "00:00:01,000 --> 00:00:02,000\nA\n\n"
        val filler = "\n".repeat(199_998 - 3 * 10)
        assertEquals(SubtitleProviderFailure.OVERSIZE, assertThrows(SubtitleProviderException::class.java) {
            normalizeSubtitleAsset(subtitle("lines.srt", cue.repeat(10) + filler))
        }.reason)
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
