package org.skepsun.kototoro.lnreader

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertNull

/** NIST GCM test case 2 (AES-128, zero key and IV) through CommonCrypto's block cipher. */
class CommonCryptoGcmTest {
    private fun hex(text: String) = ByteArray(text.length / 2) { text.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    @Test
    fun decryptsTheNistVectorAndRefusesABadTag() {
        val key = ByteArray(16)
        val iv = ByteArray(12)
        val sealed = hex("0388dace60b6a392f328c2b971b2fe78" + "ab6e47d42cec13bdf53a67b21257bddf")
        assertContentEquals(ByteArray(16), CommonCryptoLNReaderCrypto.aesGcmDecrypt(key, iv, sealed))
        sealed[20] = (sealed[20].toInt() xor 4).toByte()
        assertNull(CommonCryptoLNReaderCrypto.aesGcmDecrypt(key, iv, sealed))
    }
}
