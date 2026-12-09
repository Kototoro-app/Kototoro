package org.skepsun.kototoro.extensions.repo

import eu.kanade.tachiyomi.network.HttpException
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class ShouldTryNextCandidateTest {

    @Test
    fun `forbidden tries next candidate`() {
        assertTrue(shouldTryNextCandidate(HttpException(403)))
    }

    @Test
    fun `server error tries next candidate`() {
        assertTrue(shouldTryNextCandidate(HttpException(503)))
    }

    @Test
    fun `not found does not try next candidate`() {
        assertFalse(shouldTryNextCandidate(HttpException(404)))
    }

    @Test
    fun `unknown host io failure tries next candidate`() {
        assertTrue(shouldTryNextCandidate(IOException("x", UnknownHostException())))
    }

    @Test
    fun `socket timeout does not try next candidate`() {
        assertFalse(shouldTryNextCandidate(IOException("x", SocketTimeoutException())))
    }

    @Test
    fun `non io failure does not try next candidate`() {
        assertFalse(shouldTryNextCandidate(IllegalStateException()))
    }
}
