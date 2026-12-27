package org.skepsun.kototoro.reader.translate.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.security.MessageDigest

/** Expected image values were produced by the reference `core.py` with Pillow 12.2.0. */
class CharSpotOcrModelTest {

    @Test
    fun `target size matches the reference grid`() {
        assertEquals(CharSpotOcrModel.TargetSize(256, 256, 256, 256), CharSpotOcrModel.targetSize(100, 100))
        assertEquals(CharSpotOcrModel.TargetSize(123, 512, 128, 512), CharSpotOcrModel.targetSize(48, 200))
        assertEquals(CharSpotOcrModel.TargetSize(208, 300, 208, 304), CharSpotOcrModel.targetSize(900, 1300))
        assertEquals(CharSpotOcrModel.TargetSize(31, 2048, 32, 2048), CharSpotOcrModel.targetSize(30, 2000))
    }

    @Test
    fun `bicubic resize matches Pillow when shrinking and enlarging`() {
        val image = IntArray(20) { index ->
            val x = index % 5
            val y = index / 5
            rgb((x * 50 + y * 10) % 256, (x * y * 37) % 256, 255 - x * 40)
        }

        val small = PillowResizer.resize(image, 5, 4, 3, 2, PillowResizer.Filter.BICUBIC)
        assertEquals(
            listOf(24, 7, 241, 106, 47, 175, 188, 71, 109, 42, 35, 241, 124, 158, 175, 206, 136, 109),
            small.map { it.toInt() and 0xFF },
        )
        val large = PillowResizer.resize(image, 5, 4, 8, 6, PillowResizer.Filter.BICUBIC)
        assertEquals(
            listOf(27, 0, 255, 48, 39, 241, 84, 121, 213, 115, 211, 188, 147, 187, 163, 178, 71, 138),
            large.drop(5 * 8 * 3).take(18).map { it.toInt() and 0xFF },
        )
    }

    @Test
    fun `padding uses the border colour and planes match the reference`() {
        val image = IntArray(37 * 90) { index ->
            if (index % 37 in 10 until 25 && index / 37 in 20 until 60) rgb(0, 0, 0) else rgb(200, 100, 50)
        }

        val input = CharSpotOcrModel.preprocess(image, 37, 90)

        assertEquals(160, input.width)
        assertEquals(400, input.height)
        val plane = 160 * 400
        assertEquals(listOf(200f, 100f, 50f), (1..3).map { input.pixels[it * plane - 1] })
        val bytes = ByteArray(input.pixels.size) { input.pixels[it].toInt().toByte() }
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        assertEquals("ccc173f7168cef7e35c983d4f571e2b938ee54a258ee5947658d8ed26a4848ad", digest)
    }

    @Test
    fun `vocabulary pads the dictionary and appends punctuation ligatures`() {
        val vocabulary = CharSpotOcrModel.buildVocabulary(List(6817) { "字" })

        assertEquals(CharSpotOcrModel.REJECT_ID, vocabulary.size)
        assertEquals("", vocabulary[6817])
        assertEquals(
            listOf("!!", "!?", "?!", "??", "!!!", "!!?", "!?!", "!??", "?!!", "?!?", "??!", "???"),
            vocabulary.drop(6818),
        )
    }

    @Test
    fun `decode follows reading order and skips rejected characters`() {
        val vocabulary = CharSpotOcrModel.buildVocabulary(listOf("本", "日"))

        val ids = longArrayOf(0, CharSpotOcrModel.REJECT_ID.toLong(), 6819, 1)
        assertEquals("日本!?", CharSpotOcrModel.decode(ids, longArrayOf(3, 1, 0, 2), vocabulary))
        assertTrue(CharSpotOcrModel.decode(LongArray(0), LongArray(0), vocabulary).isEmpty())
    }

    private fun rgb(red: Int, green: Int, blue: Int): Int = (0xFF shl 24) or (red shl 16) or (green shl 8) or blue
}
