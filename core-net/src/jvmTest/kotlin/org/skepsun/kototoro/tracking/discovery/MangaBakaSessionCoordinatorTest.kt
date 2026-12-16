package org.skepsun.kototoro.tracking.discovery

import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class MangaBakaSessionCoordinatorTest {
    private val stale = TrackingSession(8, "old-access", "old-refresh", userId = "7")
    private val rotated = stale.copy(accessToken = "new-access", refreshToken = "new-refresh")

    @Test
    fun `durable marker precedes refresh and persist precedes one authorized retry`() = runTest {
        val store = MemoryStore(stale)
        val coordinator = MangaBakaSessionCoordinator(store) { session ->
            store.events += "refresh"
            assertSame(stale, session)
            assertNull(store.load())
            rotated
        }
        var attempts = 0
        val result = coordinator.withSession { session ->
            store.events += "operation"
            if (++attempts == 1) throw MangaBakaAccountHttpException(401)
            assertSame(rotated, session)
            assertSame(rotated, store.load())
            "saved"
        }
        assertEquals("saved", result)
        assertEquals(listOf("operation", "marked", "refresh", "saved", "operation"), store.events)
    }

    @Test
    fun `persist failure never retries with new credentials or restores old refresh token`() = runTest {
        val store = MemoryStore(stale, failFinish = true)
        var refreshes = 0
        var attempts = 0
        val refresh: suspend (TrackingSession) -> TrackingSession = { refreshes++; rotated }
        val operation: suspend (TrackingSession) -> Unit = {
            attempts++
            if (it === stale) throw MangaBakaAccountHttpException(401)
            fail<Unit>("must not replay protected operation")
        }
        assertTrue(runCatching { MangaBakaSessionCoordinator(store, refresh).withSession(operation) }.isFailure)
        assertNull(store.load())
        // A new coordinator simulates restoring the one persisted record after process death.
        assertTrue(runCatching { MangaBakaSessionCoordinator(store, refresh).withSession(operation) }.isFailure)
        assertEquals(1, attempts)
        assertEquals(1, refreshes)
    }

    @Test
    fun `non-auth failures and unable-to-mark failures never refresh or retry`() = runTest {
        val store = MemoryStore(stale, failBegin = true)
        var refreshes = 0
        val coordinator = MangaBakaSessionCoordinator(store) { refreshes++; error("must not refresh") }
        assertTrue(runCatching { coordinator.withSession { throw MangaBakaAccountHttpException(403) } }.isFailure)
        assertTrue(store.events.isEmpty())
        assertTrue(runCatching { coordinator.withSession { throw MangaBakaAccountHttpException(401) } }.isFailure)
        assertSame(stale, store.load())
        assertEquals(0, refreshes)
        assertTrue(store.events.isEmpty())
    }

    private class MemoryStore(private var session: TrackingSession?, private val failBegin: Boolean = false,
        private val failFinish: Boolean = false) : MangaBakaRotationStore {
        val events = mutableListOf<String>()
        private var pending = false
        override suspend fun load() = if (pending) null else session
        override suspend fun beginRotation(expected: TrackingSession) {
            check(!failBegin && !pending && session == expected)
            pending = true
            session = null
            events += "marked"
        }
        override suspend fun finishRotation(replacement: TrackingSession) {
            check(!failFinish && pending && session == null)
            session = replacement
            pending = false
            events += "saved"
        }
    }
}
