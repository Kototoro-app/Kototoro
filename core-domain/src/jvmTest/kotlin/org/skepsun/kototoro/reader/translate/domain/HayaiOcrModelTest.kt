package org.skepsun.kototoro.reader.translate.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

/** Expected values were produced by the reference `inference_onnx.py`, capped at 192 patches. */
class HayaiOcrModelTest {

    @Test
    fun `grid matches the reference`() {
        assertEquals(HayaiOcrModel.Grid(13, 13), HayaiOcrModel.grid(100, 100))
        assertEquals(HayaiOcrModel.Grid(27, 7), HayaiOcrModel.grid(48, 200))
        assertEquals(HayaiOcrModel.Grid(16, 12), HayaiOcrModel.grid(900, 1300))
        assertEquals(HayaiOcrModel.Grid(96, 2), HayaiOcrModel.grid(30, 2000))
        assertEquals(HayaiOcrModel.Grid(5, 38), HayaiOcrModel.grid(300, 40))
        assertEquals(HayaiOcrModel.Grid(7, 27), HayaiOcrModel.grid(1200, 300))
        assertEquals(HayaiOcrModel.Grid(8, 8), HayaiOcrModel.grid(17, 18))
        assertEquals(HayaiOcrModel.Grid(12, 16), HayaiOcrModel.grid(260, 180))
        assertEquals(HayaiOcrModel.Grid(14, 9), HayaiOcrModel.grid(60, 90))
        assertEquals(HayaiOcrModel.Grid(9, 14), HayaiOcrModel.grid(70, 45))
    }

    @Test
    fun `patches and positions match the reference`() {
        val image = IntArray(90 * 37) { index ->
            val x = index % 90
            val y = index / 90
            ((x * 7 + y * 3) % 256 shl 16) or (x * y % 256 shl 8) or (255 - x)
        }
        val table = FloatArray(256 * HayaiOcrModel.PATCH_VALUES) { it % 1000 / 8f }

        val input = HayaiOcrModel.preprocess(image, 90, 37, table)

        assertEquals(HayaiOcrModel.Grid(7, 18), input.grid)
        assertEquals(128, input.paddedPatches)
        assertEquals(36, input.visionTokens)
        val used = input.grid.patches * HayaiOcrModel.PATCH_VALUES
        val bytes = ByteArray(used) { Math.round((input.pixels[it] + 1f) * 127.5f).toByte() }
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        assertEquals("a196a112d1120b3d01de81248242f45f4e4bca78642eab413370cee3292aa44d", digest)
        assertEquals(30.28572f, input.positions[0], 1e-3f)
        assertEquals(58.25485f, input.positions[5 * HayaiOcrModel.PATCH_VALUES + 100], 1e-3f)
        assertEquals(45.58929f, input.positions[used - 1], 1e-3f)
        assertEquals(0f, input.pixels[used])
    }

    @Test
    fun `position table skips the npy header`() {
        val size = 256 * HayaiOcrModel.PATCH_VALUES
        val file = ByteBuffer.allocate(128 + size * 4).order(ByteOrder.LITTLE_ENDIAN)
        file.position(128)
        repeat(size) { file.putFloat(it.toFloat()) }

        val table = HayaiOcrModel.readPositionTable(file.array())

        assertEquals(size, table.size)
        assertEquals(0f, table.first())
        assertEquals((size - 1).toFloat(), table.last())
    }

    @Test
    fun `vocabulary is indexed by id and ignores ids out of range`() {
        val vocabulary = HayaiOcrModel.vocabulary(mapOf("b" to 1, "a" to 0, "far" to 9, "d" to 3))

        assertEquals(listOf("a", "b", "", "d"), vocabulary)
    }

    @Test
    fun `tokens are joined as UTF-8 bytes`() {
        // "네" is EB 84 A4 and may be split between tokens; "Ġ" stands for a space.
        val vocabulary = listOf("[PAD]", "[UNK]", "[BOS]", "[EOS]", "OK", "Ġ", "ë", "Ħ¤", "!")

        assertEquals("OK 네!", HayaiOcrModel.decode(listOf(2, 4, 5, 6, 7, 8, 3), vocabulary))
        assertEquals("", HayaiOcrModel.decode(listOf(99), vocabulary))
    }
}
