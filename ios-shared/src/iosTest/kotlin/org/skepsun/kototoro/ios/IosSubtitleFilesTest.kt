@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package org.skepsun.kototoro.ios

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class IosSubtitleFilesTest {
    private fun fixture(hex: String): ByteArray =
        "1\n00:00:01,000 --> 00:00:02,000\n".encodeToByteArray() +
            hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray() + "\n".encodeToByteArray()

    @Test
    fun decodesGb18030AndPreservesOriginalBytes() {
        val bytes = fixture("d6d0cec495328236")
        val raw = assertNotNull(IosSubtitleFiles.raw("fixture.srt", IosSubtitleFiles.data(bytes)))
        val normalized = IosSubtitleFiles.normalize(raw, "GB18030", "zh-Hans")
        val file = assertNotNull(normalized.file)
        assertTrue(nsDataBytes(file.bytes).decodeToString().contains("中文𠀀"))
        assertContentEquals(bytes, nsDataBytes(file.originalBytes))
        val shifted = assertNotNull(IosSubtitleFiles.shifted(file, 500).file)
        assertTrue(nsDataBytes(shifted.bytes).decodeToString().contains("00:00:01,500 --> 00:00:02,500"))
        assertContentEquals(bytes, nsDataBytes(shifted.originalBytes))
        assertTrue(nsDataBytes(file.bytes).decodeToString().contains("00:00:01,000"))
    }

    @Test
    fun explicitBig5ReadsTraditionalChineseAndRejectsInvalidEncoding() {
        val bytes = fixture("c163c5e9a672b9f5")
        val raw = assertNotNull(IosSubtitleFiles.raw("fixture.srt", IosSubtitleFiles.data(bytes)))
        val file = assertNotNull(IosSubtitleFiles.normalize(raw, "Big5", "zh-Hant").file)
        assertTrue(nsDataBytes(file.bytes).decodeToString().contains("繁體字幕"))
        assertContentEquals(bytes, nsDataBytes(file.originalBytes))
        val failure = IosSubtitleFiles.normalize(raw, "UTF-8", null)
        assertNull(failure.file)
        assertEquals("UNSUPPORTED", failure.failure)
    }
    @Test
    fun offlineCopyKeepsAmbiguousButStructurallyValidSourceBytesForLaterChoice() {
        val bytes = fixture("d6d0cec4")
        val raw = assertNotNull(IosSubtitleFiles.raw("fixture.srt", IosSubtitleFiles.data(bytes)))
        assertEquals("ENCODING_REQUIRED", IosSubtitleFiles.normalize(raw, null, "zh-Hans").failure)
        val cached = assertNotNull(IosSubtitleFiles.offlineCopy(raw, "zh-Hans"))
        assertContentEquals(bytes, nsDataBytes(cached.bytes))
        assertTrue(cached.fileName.endsWith(".srt"))
        val restored = assertNotNull(IosSubtitleFiles.raw(cached.fileName, cached.bytes))
        assertEquals("ENCODING_REQUIRED", IosSubtitleFiles.normalize(restored, null, "zh-Hans").failure)
        val chosen = assertNotNull(IosSubtitleFiles.normalize(restored, "GB18030", "zh-Hans").file)
        assertTrue(nsDataBytes(chosen.bytes).decodeToString().contains("中文"))
    }

    @Test
    fun offlineCopyKeepsUtf16WithoutByteOrderMarkForLaterChoice() {
        val text = "1\n00:00:01,000 --> 00:00:02,000\nPlain English\n"
        for (encoding in listOf("UTF-16LE", "UTF-16BE")) {
            val bytes = text.flatMap { char ->
                val low = char.code.toByte()
                val high = (char.code shr 8).toByte()
                if (encoding == "UTF-16LE") listOf(low, high) else listOf(high, low)
            }.toByteArray()
            val raw = assertNotNull(IosSubtitleFiles.raw("fixture.srt", IosSubtitleFiles.data(bytes)))
            assertEquals("ENCODING_REQUIRED", IosSubtitleFiles.normalize(raw, null, "en").failure)
            val cached = assertNotNull(IosSubtitleFiles.offlineCopy(raw, "en"))
            assertContentEquals(bytes, nsDataBytes(cached.bytes))
            assertEquals("fixture.srt", cached.fileName)
            val restored = assertNotNull(IosSubtitleFiles.raw(cached.fileName, cached.bytes))
            val pending = IosSubtitleFiles.normalize(restored, null, "en")
            assertEquals("ENCODING_REQUIRED", pending.failure)
            val chosen = assertNotNull(IosSubtitleFiles.normalize(assertNotNull(pending.raw), encoding, "en").file)
            assertEquals(text, nsDataBytes(chosen.bytes).decodeToString())
            assertContentEquals(bytes, nsDataBytes(chosen.originalBytes))
        }
    }

    @Test
    fun offlineCopyDoesNotPersistBinaryContentWithNulBytes() {
        val bytes = ByteArray(512) { (it * 31).toByte() }
        val raw = assertNotNull(IosSubtitleFiles.raw("bad.srt", IosSubtitleFiles.data(bytes)))
        assertNull(IosSubtitleFiles.offlineCopy(raw, null))
    }

    @Test
    fun offlineCopyDoesNotPersistInvalidSubtitleContent() {
        val raw = assertNotNull(IosSubtitleFiles.raw("bad.srt", IosSubtitleFiles.data("<html>404</html>".encodeToByteArray())))
        assertNull(IosSubtitleFiles.offlineCopy(raw, "zh-Hans"))
    }

}
