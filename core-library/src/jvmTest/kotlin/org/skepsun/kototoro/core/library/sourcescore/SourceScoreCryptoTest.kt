package org.skepsun.kototoro.core.library.sourcescore

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SourceScoreCryptoTest {

    private fun hmac(key: ByteArray, message: String): String =
        SourceScoreCrypto.hex(SourceScoreCrypto.hmacSha256(key, message.encodeToByteArray()))

    @Test
    fun `hmac-sha256 matches RFC 4231 test vectors`() {
        assertEquals(
            "b0344c61d8db38535ca8afceaf0bf12b881dc200c9833da726e9376c2e32cff7",
            hmac(ByteArray(20) { 0x0b }, "Hi There"),
        )
        assertEquals(
            "5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843",
            hmac("Jefe".encodeToByteArray(), "what do ya want for nothing?"),
        )
        assertEquals(
            "773ea91e36800e46854db8ebd09181a72959098b3ef8c122d9635514ced565fe",
            SourceScoreCrypto.hex(
                SourceScoreCrypto.hmacSha256(ByteArray(20) { 0xaa.toByte() }, ByteArray(50) { 0xdd.toByte() }),
            ),
        )
        assertEquals(
            "82558a389a443c0ea4cc819899f2083a85f0faa3e578f8077a2e3ff46729665b",
            SourceScoreCrypto.hex(
                SourceScoreCrypto.hmacSha256(
                    ByteArray(25) { (it + 1).toByte() },
                    ByteArray(50) { 0xcd.toByte() },
                ),
            ),
        )
        val longKey = ByteArray(131) { 0xaa.toByte() }
        assertEquals(
            "60e431591ee0b67f0d8a26aacbf5b77f8e0bc6213728c5140546040f0ee37f54",
            hmac(longKey, "Test Using Larger Than Block-Size Key - Hash Key First"),
        )
        assertEquals(
            "9b09ffa71b942fcb27635fbcd5b0e944bfdc63644f0713938a7f51535c3a35e2",
            hmac(
                longKey,
                "This is a test using a larger than block-size key and a larger than block-size data. " +
                    "The key needs to be hashed before being used by the HMAC algorithm.",
            ),
        )
    }

    @Test
    fun `daily pseudonym matches the design vector`() {
        val secret = ByteArray(32) { it.toByte() }
        assertEquals("5efd4d807409546f360b6be5223ee5cb", SourceScoreCrypto.rid(secret, "2026-12-27"))
        // Another day and another key both change the pseudonym.
        val next = SourceScoreCrypto.rid(secret, "2026-12-28")
        assertTrue(next.matches(Regex("[0-9a-f]{32}")))
        assertEquals(32, next.length)
        assertTrue(next != "5efd4d807409546f360b6be5223ee5cb")
        assertTrue(
            SourceScoreCrypto.rid(ByteArray(32) { (it + 1).toByte() }, "2026-12-27") !=
                "5efd4d807409546f360b6be5223ee5cb",
        )
    }

    @Test
    fun `proof of work matches the design 18-bit vector`() = runBlocking {
        val body = """{"v":1,"day":"2026-12-27","rid":"5efd4d807409546f360b6be5223ee5cb","region":"APAC","probes":[]}"""
            .encodeToByteArray()
        val nonce = SourceScoreCrypto.pow(
            day = "2026-12-27",
            rid = "5efd4d807409546f360b6be5223ee5cb",
            body = body,
            bits = 18,
        )
        assertEquals("25659", nonce)
        assertTrue(SourceScoreCrypto.verify("2026-12-27", "5efd4d807409546f360b6be5223ee5cb", body, nonce, 18))
        assertFalse(SourceScoreCrypto.verify("2026-12-28", "5efd4d807409546f360b6be5223ee5cb", body, nonce, 18))
        assertFalse(SourceScoreCrypto.verify("2026-12-27", "5efd4d807409546f360b6be5223ee5cb", body, "25658", 18))
    }

    @Test
    fun `difficulty zero needs no work and more than 22 bits is refused`() = runBlocking {
        assertEquals("0", SourceScoreCrypto.pow("2026-12-27", "rid", byteArrayOf(1), 0))
        assertFailsWith<IllegalArgumentException> {
            SourceScoreCrypto.pow("2026-12-27", "rid", byteArrayOf(1), 23)
        }
        assertFailsWith<IllegalArgumentException> {
            SourceScoreCrypto.pow("2026-12-27", "rid", byteArrayOf(1), -1)
        }
    }

    @Test
    fun `proof of work stops when its coroutine is cancelled after computation started`() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val job = async(Dispatchers.Default) {
            SourceScoreCrypto.pow("2026-12-27", "rid", byteArrayOf(1), 22) {
                started.complete(Unit)
            }
        }
        withTimeout(5_000) {
            started.await()
            assertTrue(job.isActive, "the search must have started before it is cancelled")
            job.cancel()
            assertFailsWith<CancellationException> { job.await() }
            assertTrue(job.isCancelled)
            job.join()
        }
    }
}
