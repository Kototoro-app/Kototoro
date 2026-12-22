package org.skepsun.kototoro.lnreader

import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertNull

/** The shared GCM against JCE (what Android's bridge uses): same plaintext, and a bad tag is refused. */
class LNReaderAesGcmTest {
    private fun ecb(key: ByteArray, blocks: ByteArray): ByteArray =
        Cipher.getInstance("AES/ECB/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES")) }.doFinal(blocks)

    @Test
    fun matchesJceAndChecksTheTag() {
        val random = Random(42)
        for (keySize in listOf(16, 24, 32)) for (ivSize in listOf(12, 16)) for (length in listOf(0, 1, 15, 16, 17, 100)) {
            val key = random.nextBytes(keySize)
            val iv = random.nextBytes(ivSize)
            val plain = random.nextBytes(length)
            val sealed = Cipher.getInstance("AES/GCM/NoPadding")
                .apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv)) }.doFinal(plain)
            assertContentEquals(plain, LNReaderAesGcm.decrypt(key, iv, sealed) { ecb(key, it) }, "k=$keySize iv=$ivSize n=$length")
            val tampered = sealed.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }
            assertNull(LNReaderAesGcm.decrypt(key, iv, tampered) { ecb(key, it) })
            if (length > 0) {
                val flipped = sealed.copyOf().also { it[0] = (it[0].toInt() xor 0x80).toByte() }
                assertNull(LNReaderAesGcm.decrypt(key, iv, flipped) { ecb(key, it) })
            }
        }
    }
}
