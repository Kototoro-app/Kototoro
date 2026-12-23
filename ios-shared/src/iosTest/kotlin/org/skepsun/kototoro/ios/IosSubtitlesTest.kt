package org.skepsun.kototoro.ios

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class IosSubtitlesTest {
    @Test
    fun webVttSkipsMetadataBlocksAndMarkup() {
        val subtitles = IosSubtitles.parse(
            "\uFEFFWEBVTT - fixture\r\n\r\nNOTE a comment\r\n00:00:09.000 --> 00:00:10.000\r\nlate\r\n\r\n" +
                "STYLE\n::cue { color: red }\n\nintro\n00:01.500 --> 00:03.000 align:start position:10%\n" +
                "<v Mio><i>Hello</i> &amp; <c.yellow>welcome</c></v>\n{\\an8}second line\n\n" +
                "00:00:02.000 --> 00:00:04.250\nOverlap\n",
        )
        assertEquals(listOf(1_500L, 2_000L, 9_000L), subtitles.cues.map { it.startMs })
        assertNull(subtitles.textAt(1_499))
        assertEquals("Hello & welcome\nsecond line", subtitles.textAt(1_500))
        assertEquals("Hello & welcome\nsecond line\nOverlap", subtitles.textAt(2_500))
        assertEquals("Overlap", subtitles.textAt(3_000))
        assertNull(subtitles.textAt(4_250))
    }

    @Test
    fun subRipWithCommaFractionsAndUnsortedCues() {
        val subtitles = IosSubtitles.parse(
            "2\n00:00:05,000 --> 00:00:06,000\n第二句\n\n1\n00:00:01,000 --> 00:00:02,5\n<b>第一句</b>\n多行\n",
        )
        assertEquals(listOf(1_000L, 5_000L), subtitles.cues.map { it.startMs })
        assertEquals(2_500L, subtitles.cues.first().endMs)
        assertEquals("第一句\n多行", subtitles.textAt(1_200))
        assertEquals("第二句", subtitles.textAt(5_999))
        assertNull(subtitles.textAt(3_000))
    }

    @Test
    fun subRipKeepsDialogueContainingArrows() {
        val subtitles = IosSubtitles.parse(
            "1\n00:00:01,000 --> 00:00:02,000\nLunch\n12:30 --> 13:00\n101\n14:00 --> 15:00\nleft --> right\n\n" +
                "00:00:03,000 --> 00:00:04,000\n<i>12:30 --> 13:00</i>\n",
        )
        assertEquals(listOf(1_000L, 3_000L), subtitles.cues.map { it.startMs })
        assertEquals("Lunch\n12:30 --> 13:00\n101\n14:00 --> 15:00\nleft --> right", subtitles.textAt(1_500))
        assertEquals("12:30 --> 13:00", subtitles.textAt(3_500))
    }

    @Test
    fun cuesWithoutABlankSeparatorStillSplit() {
        for (text in listOf(
            "1\n00:00:01,000 --> 00:00:02,000\nA\n2\n00:00:03,000 --> 00:00:04,000\nB",
            "1\n00:00:01,000 --> 00:00:02,000\nA\n2\n00:03 --> 00:04\nB",
            "1\n00:00:01,000 --> 00:00:02,000\nA\n2\n00:00:03.000 --> 00:00:04.000\nB",
            "1\n00:00:01.000 --> 00:00:02.000\nA\n2\n00:00:03.000 --> 00:00:04.000\nB",
            "00:00:01.000 --> 00:00:02.000\nA\n00:00:03.000 --> 00:00:04.000 X1:0\nB",
            "1\n00:01 --> 00:02\nA\n2\n00:03 --> 00:04\nB",
            "WEBVTT\n\n00:01.000 --> 00:02.000\nA\n00:03.000 --> 00:04.000\nB",
        )) {
            val subtitles = IosSubtitles.parse(text)
            assertEquals(listOf(1_000L, 3_000L), subtitles.cues.map { it.startMs }, text)
            assertEquals("A", subtitles.textAt(1_500), text)
            assertEquals("B", subtitles.textAt(3_500), text)
        }
    }

    @Test
    fun subRipKeepsDialogueWithTheNextNumberAndAnImpossibleTimeRange() {
        for (range in listOf(
            "14:00 --> 13:00", "13:00 --> 13:00", "12:60 --> 13:00", "12:30 --> 60:00", "00:61:00 --> 02:00:00",
            "00:14:00.000 --> 00:13:00.000", "00:03,5 --> 00:03,500",
        )) {
            val subtitles = IosSubtitles.parse("1\n00:00:01,000 --> 00:00:05,000\n2\n$range\nLunch\n\n" +
                "2\n00:00:06,000 --> 00:00:07,000\nB")
            assertEquals(listOf(1_000L, 6_000L), subtitles.cues.map { it.startMs }, range)
            assertEquals("2\n$range\nLunch", subtitles.textAt(1_500))
            assertEquals("B", subtitles.textAt(6_500))
        }
    }

    @Test
    fun subRipKeepsDialogueWithANonStandardCompleteTimeRange() {
        for (range in listOf(
            "00:14:00,5 --> 00:13:00,5", "00:14:00,50 --> 00:13:00,50", "00:12:30,5 --> 00:13:00,5",
            "00:12:30,50 --> 00:13:00,50", "00:12:30,000 --> 00:13:00,000 X1:0 X2:9",
        )) {
            for (body in listOf("Meeting\n$range", "Meeting\n$range\nLunch", "2\n$range")) {
                val subtitles = IosSubtitles.parse("1\n00:00:01,000 --> 00:00:05,000\n$body")
                assertEquals(1, subtitles.cues.size, body)
                assertEquals(body, subtitles.textAt(1_500))
                assertNull(subtitles.textAt(750_500))
            }
        }
    }

    @Test
    fun subRipKeepsDialogueWithTextAfterATimeRange() {
        for ((timing, range) in listOf(
            "00:00:01,000 --> 00:00:05,000" to "12:30 --> 13:00 X1:会议室",
            "00:00:01,000 --> 00:00:05,000" to "00:12:30,000 --> 00:13:00,000 X1:0 X2:9",
            "00:00:01.000 --> 00:00:05.000" to "00:12:30.000 --> 00:13:00.000 X1:会议室",
        )) {
            val subtitles = IosSubtitles.parse("1\n$timing\n2\n$range\nLunch")
            assertEquals(1, subtitles.cues.size, range)
            assertEquals("2\n$range\nLunch", subtitles.textAt(1_500))
            assertNull(subtitles.textAt(750_500))
        }
    }

    @Test
    fun subRipKeepsDialogueEndingInTheNextNumberAndATimeRange() {
        val following = "\n\n2\n00:00:06,000 --> 00:00:07,000\nB"
        for (range in listOf("12:30 --> 13:00", "00:12:30.000 --> 00:13:00.000")) {
            for (end in listOf("", "\n", "\n \n", following)) {
                val subtitles = IosSubtitles.parse("1\n00:00:01,000 --> 00:00:05,000\n2\n$range$end")
                assertEquals(if (end == following) listOf(1_000L, 6_000L) else listOf(1_000L),
                    subtitles.cues.map { it.startMs })
                assertEquals("2\n$range", subtitles.textAt(1_500))
                assertNull(subtitles.textAt(750_000))
                assertEquals(if (end == following) "B" else null, subtitles.textAt(6_500))
            }
        }
    }

    @Test
    fun subRipKeepsDialogueWithADottedTimeRange() {
        val subtitles = IosSubtitles.parse(
            "1\n00:00:01,000 --> 00:00:05,000\nMeeting\n00:12:30.000 --> 00:13:00.000\nLunch",
        )
        assertEquals("Meeting\n00:12:30.000 --> 00:13:00.000\nLunch", subtitles.textAt(1_500))
        assertNull(subtitles.textAt(750_000))
        assertEquals(1, subtitles.cues.size)
    }

    @Test
    fun assUsesTheEventFormatAndKeepsCommasInText() {
        val subtitles = IosSubtitles.parse(
            """
            [Script Info]
            Title: fixture
            Dialogue: not an event
            [V4+ Styles]
            Format: Name, Fontname
            Style: Default,Arial
            [Events]
            Format: Layer, Start, End, Style, Text
            Comment: 0,0:00:00.00,0:00:09.00,Default,hidden
            Dialogue: 0,0:00:01.50,0:00:03.00,Default,{\pos(10,20)\b1}Hi, there\Nnext\hline
            Dialogue: 0,0:01:00.0,0:01:01.00,Default,
            """.trimIndent(),
            "https://anime.invalid/sub.ass?token=1",
        )
        assertEquals(1, subtitles.cues.size)
        assertEquals("Hi, there\nnext line", subtitles.textAt(2_000))
        assertNull(subtitles.textAt(500))
    }

    @Test
    fun playbackOffsetIsAppliedToMediaTimeWithoutChangingCues() {
        val subtitles = IosSubtitles.parse(
            "1\n00:00:00,100 --> 00:00:00,500\nFirst\n\n2\n00:00:01,000 --> 00:00:01,500\nSecond\n",
        )
        assertNull(subtitles.textAtOffset(100L, 100L))
        assertEquals("First", subtitles.textAtOffset(200L, 100L))
        assertEquals("First", subtitles.textAtOffset(0L, -300L))
        assertNull(subtitles.textAtOffset(200L, -300L))
        assertEquals("Second", subtitles.textAtOffset(500L, -500L))
        assertEquals("Second", subtitles.textAtOffset(1_000L, 0L))
        assertEquals(listOf(100L, 1_000L), subtitles.cues.map { it.startMs })
        assertTrue(subtitles.canApplyOffset(-1_499L))
        assertTrue(!subtitles.canApplyOffset(-1_500L))
    }

    @Test
    fun malformedAssFormatDoesNotCrashOverlay() {
        val subtitles = IosSubtitles.parse(
            "[Script Info]\n[Events]\nFormat: Layer, Style, Text\nDialogue: 0,Default,Oops\n", "bad.ass",
        )
        assertTrue(subtitles.isEmpty)
    }

    @Test
    fun unreadableContentHasNoCues() {
        assertTrue(IosSubtitles.parse("<html>404</html>").isEmpty)
        assertTrue(IosSubtitles.parse("1\nnot --> a time\ntext").isEmpty)
    }
    @Test
    fun assTextInNonFinalColumnKeepsDialogueCommas() {
        val subtitles = IosSubtitles.parse(
            """
            [Script Info]
            ScriptType: v4.00+
            [Events]
            Format: Layer, Text, Style, End, Start
            Dialogue: 0,{\pos(10,20)}Hi, there, friend,Default,0:00:03.00,0:00:01.50
            """.trimIndent(), "middle.ass",
        )
        assertEquals(1, subtitles.cues.size)
        assertEquals("Hi, there, friend", subtitles.textAt(2_000))
        assertNull(subtitles.textAt(1_499))
        assertNull(subtitles.textAt(3_000))
    }

}
