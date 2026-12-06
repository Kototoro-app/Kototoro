package org.skepsun.kototoro.core.util

import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class FlowRetryTest {

    @Test
    fun aReadThatFailsOnceIsRetriedAndDelivers() = runTest {
        var attempts = 0
        val result = flow {
            attempts++
            if (attempts == 1) throw IllegalStateException("Couldn't read row 8451, col 0 from CursorWindow")
            emit("rows")
        }.retryTransientReadFailures().toList()

        assertEquals(listOf("rows"), result)
        assertEquals(2, attempts)
    }

    @Test
    fun aFailureThatPersistsPropagatesAfterTheLastRetry() = runTest {
        var attempts = 0
        val failing = flow<String> {
            attempts++
            throw IllegalStateException("still broken")
        }.retryTransientReadFailures(maxAttempts = 2)

        assertThrows(IllegalStateException::class.java) { kotlinx.coroutines.runBlocking { failing.toList() } }
        assertEquals(3, attempts)
    }

    @Test
    fun otherFailuresAreNotRetried() = runTest {
        var attempts = 0
        val failing = flow<String> {
            attempts++
            throw IllegalArgumentException("bad input")
        }.retryTransientReadFailures()

        assertThrows(IllegalArgumentException::class.java) { kotlinx.coroutines.runBlocking { failing.toList() } }
        assertEquals(1, attempts)
    }
}
