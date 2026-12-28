package org.skepsun.kototoro.extensions.install

import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SystemPackageInstallerTurnTest {

    private val fixture = SystemInstallerFixture()

    @AfterEach
    fun tearDown() = fixture.close()

    @Test
    fun `waiting session takes its turn when the active one has been installed`() = runTest {
        val first = fixture.createSession("first")
        assertNotNull(first.awaitUserAction())
        val firstResult = async { first.awaitCompletion() }
        val second = fixture.createSession("second")
        val turn = launch { fixture.installer.awaitTurn(second) }
        runCurrent()
        assertTrue(turn.isActive)
        assertFalse(first.isClosed())

        fixture.reportInstalled("first")
        firstResult.await()
        turn.join()

        assertEquals(0L, currentTime)
        assertNotNull(second.awaitUserAction())
    }

    @Test
    fun `turn comes shortly after the installer returned without installing`() = runTest {
        val first = fixture.createSession("first")
        first.awaitUserAction()
        val firstResult = async { runCatching { first.awaitCompletion() } }
        val turn = launch { fixture.installer.awaitTurn(fixture.createSession("second")) }
        runCurrent()

        fixture.installer.onInstallerActivityReturned()
        turn.join()

        assertTrue(firstResult.await().isFailure)
        assertEquals(10_000L, currentTime)
    }

    @Test
    fun `turn comes at the latest when a lost installer has timed out`() = runTest {
        val first = fixture.createSession("first")
        first.awaitUserAction()
        val firstResult = async { runCatching { first.awaitCompletion() } }
        val turn = launch { fixture.installer.awaitTurn(fixture.createSession("second")) }
        turn.join()

        assertTrue(firstResult.await().isFailure)
        assertEquals(5 * 60_000L, currentTime)
    }

    @Test
    fun `session nobody waits for any more does not block the installer forever`() = runTest {
        val abandoned = fixture.createSession("abandoned")
        abandoned.awaitUserAction()
        val second = fixture.createSession("second")

        fixture.installer.awaitTurn(second)

        assertEquals(5 * 60_000L + 10_000L, currentTime)
        assertNotNull(second.awaitUserAction())
        assertTrue(abandoned.isClosed())
    }

    @Test
    fun `cancelled turn leaves the active session alone`() = runTest {
        val first = fixture.createSession("first")
        first.awaitUserAction()
        val second = fixture.createSession("second")
        val turn = launch { fixture.installer.awaitTurn(second) }
        advanceTimeBy(1_000)

        turn.cancelAndJoin()
        second.close()

        assertFalse(first.isClosed())
        assertNull(second.awaitUserAction())
        assertNotNull(first.awaitUserAction())
    }

    @Test
    fun `session opened by the user still replaces the active one`() = runTest {
        val first = fixture.createSession("first")
        first.awaitUserAction()
        val second = fixture.createSession("second")
        assertFalse(first.isClosed())

        assertNotNull(second.awaitUserAction())
        assertTrue(first.isClosed())
    }
}
