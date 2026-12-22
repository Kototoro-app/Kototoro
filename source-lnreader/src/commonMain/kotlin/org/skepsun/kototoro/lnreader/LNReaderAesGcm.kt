package org.skepsun.kototoro.lnreader

/**
 * AES-GCM decryption (NIST SP 800-38D) on top of a platform AES block cipher, for platforms without a public GCM API
 * (CommonCrypto). [data] is ciphertext followed by the 128-bit tag, as JCE's `AES/GCM/NoPadding` takes it; a tag
 * that does not match returns null, as JCE's `AEADBadTagException` makes Android's bridge return null.
 */
object LNReaderAesGcm {
    private const val TAG_BYTES = 16

    /** [encryptBlocks] encrypts whole 16-byte blocks with AES-ECB under the key; null on failure. */
    fun decrypt(key: ByteArray, iv: ByteArray, data: ByteArray, encryptBlocks: (ByteArray) -> ByteArray?): ByteArray? {
        if (key.size !in setOf(16, 24, 32) || iv.isEmpty() || data.size < TAG_BYTES) return null
        val cipher = data.copyOfRange(0, data.size - TAG_BYTES)
        val tag = data.copyOfRange(data.size - TAG_BYTES, data.size)
        val h = encryptBlocks(ByteArray(16))?.takeIf { it.size == 16 } ?: return null
        val j0 = if (iv.size == 12) {
            ByteArray(16).also { iv.copyInto(it); it[15] = 1 }
        } else {
            ghash(h, ByteArray(0), iv)
        }
        val blocks = (cipher.size + 15) / 16
        // E(K, J0) for the tag, then inc32(J0), inc32²(J0), ... for the keystream.
        val counters = ByteArray((blocks + 1) * 16)
        for (block in 0..blocks) {
            val counter = j0.copyOf()
            val base = ((j0[12].toInt() and 0xFF) shl 24) or ((j0[13].toInt() and 0xFF) shl 16) or
                ((j0[14].toInt() and 0xFF) shl 8) or (j0[15].toInt() and 0xFF)
            val value = base + block
            counter[12] = (value ushr 24).toByte()
            counter[13] = (value ushr 16).toByte()
            counter[14] = (value ushr 8).toByte()
            counter[15] = value.toByte()
            counter.copyInto(counters, block * 16)
        }
        val stream = encryptBlocks(counters)?.takeIf { it.size == counters.size } ?: return null
        val expected = ghash(h, ByteArray(0), cipher)
        for (i in 0 until 16) expected[i] = (expected[i].toInt() xor stream[i].toInt()).toByte()
        var difference = 0
        for (i in 0 until 16) difference = difference or (expected[i].toInt() xor tag[i].toInt())
        if (difference != 0) return null
        return ByteArray(cipher.size) { (cipher[it].toInt() xor stream[16 + it].toInt()).toByte() }
    }

    /** GHASH_H(A ‖ pad ‖ C ‖ pad ‖ len(A)64 ‖ len(C)64); with an empty A this also derives J0 from a non-96-bit IV. */
    private fun ghash(h: ByteArray, aad: ByteArray, text: ByteArray): ByteArray {
        val y = ByteArray(16)
        fun absorb(bytes: ByteArray) {
            var offset = 0
            while (offset < bytes.size) {
                for (i in 0 until 16) {
                    val b = if (offset + i < bytes.size) bytes[offset + i] else 0
                    y[i] = (y[i].toInt() xor b.toInt()).toByte()
                }
                multiply(y, h)
                offset += 16
            }
        }
        absorb(aad)
        absorb(text)
        val lengths = ByteArray(16)
        val aBits = aad.size.toLong() * 8
        val cBits = text.size.toLong() * 8
        for (i in 0 until 8) {
            lengths[7 - i] = (aBits ushr (8 * i)).toByte()
            lengths[15 - i] = (cBits ushr (8 * i)).toByte()
        }
        for (i in 0 until 16) y[i] = (y[i].toInt() xor lengths[i].toInt()).toByte()
        multiply(y, h)
        return y
    }

    /** x ← x·y in GF(2¹²⁸) with GCM's bit order (the reference shift-and-add algorithm). */
    private fun multiply(x: ByteArray, y: ByteArray) {
        val z = ByteArray(16)
        val v = y.copyOf()
        for (i in 0 until 128) {
            if ((x[i / 8].toInt() shr (7 - i % 8)) and 1 == 1) {
                for (j in 0 until 16) z[j] = (z[j].toInt() xor v[j].toInt()).toByte()
            }
            val lsb = v[15].toInt() and 1
            for (j in 15 downTo 1) {
                v[j] = (((v[j].toInt() and 0xFF) ushr 1) or ((v[j - 1].toInt() and 1) shl 7)).toByte()
            }
            v[0] = ((v[0].toInt() and 0xFF) ushr 1).toByte()
            if (lsb == 1) v[0] = (v[0].toInt() xor 0xE1).toByte()
        }
        z.copyInto(x)
    }
}
