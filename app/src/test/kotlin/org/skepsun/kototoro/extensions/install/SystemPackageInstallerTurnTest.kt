package org.skepsun.kototoro.extensions.install

import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** B is the install that has the system installer first, C one that queues for it, D one the user starts directly. */
class SystemPackageInstallerTurnTest {

    private val fixture = SystemInstallerFixture()
    private val installer = fixture.installer

    @AfterEach
    fun tearDown() = fixture.close()

    @Test
    fun `queued session takes its turn when the active one is installed and its installer has returned`() = runTest {
        val b = fixture.createSession("b")
        val resultOfB = install(b)
        val c = fixture.createSession("c")
        val turn = launch { installer.awaitTurn(c) }
        runCurrent()
        assertTrue(turn.isActive)
        fixture.assertOpen(true, b)

        fixture.reportInstalled("b")
        installer.onInstallerActivityReturned(TASK)
        assertTrue(resultOfB.await().isSuccess)
        turn.join()

        assertEquals(0L, currentTime)
        fixture.assertOpen(false, b)
        assertNotNull(c.awaitUserAction())
        fixture.assertOpen(true, c)
    }

    @Test
    fun `turn comes shortly after the installer returned without installing`() = runTest {
        val b = fixture.createSession("b")
        val resultOfB = install(b)
        val turn = launch { installer.awaitTurn(fixture.createSession("c")) }
        runCurrent()

        installer.onInstallerActivityReturned(TASK)
        turn.join()

        assertTrue(resultOfB.await().isFailure)
        fixture.assertOpen(false, b)
        assertEquals(RETURN_GRACE_MS, currentTime)
    }

    @Test
    fun `late return of an installed package does not end the queued session`() = runTest {
        val resultOfB = install(fixture.createSession("b"))
        val c = fixture.createSession("c")
        val resultOfC = install(c, isQueued = true)
        fixture.reportInstalled("b")
        assertTrue(resultOfB.await().isSuccess)

        advanceTimeBy(5_000)
        installer.onInstallerActivityReturned(TASK)
        advanceTimeBy(60_000)

        fixture.assertOpen(true, c)
        fixture.reportInstalled("c")
        assertTrue(resultOfC.await().isSuccess)
        fixture.assertOpen(false, c)
    }

    @Test
    fun `lost return delays the queued session only for a while`() = runTest {
        install(fixture.createSession("b"))
        val c = fixture.createSession("c")
        val turn = launch { installer.awaitTurn(c) }
        runCurrent()
        fixture.reportInstalled("b")

        turn.join()

        assertEquals(LOST_RETURN_MS, currentTime)
        val resultOfC = install(c)
        advanceTimeBy(60_000)
        fixture.reportInstalled("c")
        assertTrue(resultOfC.await().isSuccess)
    }

    @Test
    fun `return after the wait was given up is not taken for the installer opened since`() = runTest {
        install(fixture.createSession("b"))
        fixture.reportInstalled("b")
        val c = fixture.createSession("c")
        installer.awaitTurn(c)
        val intentOfC = c.awaitUserAction()!!
        val resultOfC = async { runCatching { c.awaitCompletion() } }

        // B returns before the page gets to open C.
        installer.onInstallerActivityReturned(TASK)
        installer.onInstallerOpened(intentOfC, TASK)
        advanceTimeBy(60_000)
        fixture.assertOpen(true, c)

        installer.onInstallerActivityReturned(TASK)
        assertTrue(resultOfC.await().isFailure)
        fixture.assertOpen(false, c)
    }

    @Test
    fun `installers the user stacked return from the top`() = runTest {
        val b = fixture.createSession("b")
        val resultOfB = install(b)
        val d = fixture.createSession("d")
        val resultOfD = install(d)
        assertTrue(resultOfB.await().isFailure)
        fixture.assertOpen(false, b)
        fixture.assertOpen(true, d)

        installer.onInstallerActivityReturned(TASK)
        assertTrue(resultOfD.await().isFailure)
        assertEquals(RETURN_GRACE_MS, currentTime)

        // The installer of B is on the screen again, and its return must not count for C.
        val c = fixture.createSession("c")
        install(c, isQueued = true)
        installer.onInstallerActivityReturned(TASK)
        advanceTimeBy(60_000)
        fixture.assertOpen(true, c)
        c.cancel()
    }

    @Test
    fun `return in one task does not count for the installer in another`() = runTest {
        val resultOfB = install(fixture.createSession("b"))
        fixture.reportInstalled("b")
        assertTrue(resultOfB.await().isSuccess)
        val d = fixture.createSession("d")
        val resultOfD = install(d, taskId = OTHER_TASK)

        installer.onInstallerActivityReturned(TASK)
        advanceTimeBy(60_000)
        fixture.assertOpen(true, d)

        fixture.reportInstalled("d")
        installer.onInstallerActivityReturned(OTHER_TASK)
        assertTrue(resultOfD.await().isSuccess)
        fixture.assertOpen(false, d)
        // Neither installer is waited for any more.
        val before = currentTime
        installer.awaitTurn(fixture.createSession("c"))
        assertEquals(before, currentTime)
    }

    @Test
    fun `installer that could not be opened ends its own session and no other`() = runTest {
        install(fixture.createSession("b"))
        fixture.reportInstalled("b")
        val d = fixture.createSession("d")
        val intentOfD = d.awaitUserAction()!!
        val resultOfD = async { runCatching { d.awaitCompletion() } }
        installer.onInstallerLaunchFailed(intentOfD)
        assertTrue(resultOfD.await().isFailure)
        assertEquals(RETURN_GRACE_MS, currentTime)
        fixture.assertOpen(false, d)

        val c = fixture.createSession("c")
        install(c, isQueued = true)
        installer.onInstallerActivityReturned(TASK)
        advanceTimeBy(60_000)
        fixture.assertOpen(true, c)
        c.cancel()
    }

    @Test
    fun `turn comes when an installer that never reports back has timed out`() = runTest {
        val resultOfB = install(fixture.createSession("b"))
        installer.awaitTurn(fixture.createSession("c"))

        assertTrue(resultOfB.await().isFailure)
        assertEquals(SESSION_LIMIT_MS + LOST_RETURN_MS, currentTime)
    }

    @Test
    fun `session nobody waits for any more does not block the installer forever`() = runTest {
        val abandoned = fixture.createSession("b")
        installer.onInstallerOpened(abandoned.awaitUserAction()!!, TASK)
        val c = fixture.createSession("c")

        installer.awaitTurn(c)

        assertEquals(SESSION_LIMIT_MS + RETURN_GRACE_MS, currentTime)
        fixture.assertOpen(false, abandoned)
        assertNotNull(c.awaitUserAction())
    }

    @Test
    fun `time limit starts over for a session that replaced the one waited for`() = runTest {
        val abandoned = fixture.createSession("b")
        abandoned.awaitUserAction()
        val c = fixture.createSession("c")
        val resultOfC = install(c, isQueued = true)
        advanceTimeBy(SESSION_LIMIT_MS + RETURN_GRACE_MS - 1_000)

        val d = fixture.createSession("d")
        val resultOfD = install(d)
        advanceTimeBy(60_000)

        fixture.assertOpen(false, abandoned)
        fixture.assertOpen(true, d)
        fixture.reportInstalled("d")
        installer.onInstallerActivityReturned(TASK)
        assertTrue(resultOfD.await().isSuccess)
        runCurrent()
        fixture.reportInstalled("c")
        assertTrue(resultOfC.await().isSuccess)
    }

    @Test
    fun `cancelled turn leaves the active session alone`() = runTest {
        val b = fixture.createSession("b")
        b.awaitUserAction()
        val c = fixture.createSession("c")
        val turn = launch { installer.awaitTurn(c) }
        advanceTimeBy(1_000)

        turn.cancelAndJoin()
        c.close()

        fixture.assertOpen(true, b)
        fixture.assertOpen(false, c)
        assertNull(c.awaitUserAction())
        assertNotNull(b.awaitUserAction())
    }

    @Test
    fun `version below the expected one does not finish the session`() = runTest {
        val b = fixture.createSession("b", version = 3)
        val resultOfB = install(b)

        fixture.reportInstalled("b", version = 2)
        advanceTimeBy(60_000)
        fixture.assertOpen(true, b)

        fixture.reportInstalled("b", version = 3)
        assertTrue(resultOfB.await().isSuccess)
        fixture.assertOpen(false, b)
    }

    @Test
    fun `package manager may lag behind the broadcast`() = runTest {
        val b = fixture.createSession("b")
        val resultOfB = install(b)
        fixture.setInstalledVersion("b", 1)
        fixture.broadcast("b")
        advanceTimeBy(3_000)
        fixture.assertOpen(true, b)

        fixture.setInstalledVersion("b", 2)

        assertTrue(resultOfB.await().isSuccess)
        assertTrue(currentTime < 4_000, "finished at $currentTime ms")
        fixture.assertOpen(false, b)
    }

    @Test
    fun `queued session stops waiting only once its own version is installed`() = runTest {
        val b = fixture.createSession("b")
        b.awaitUserAction()
        val c = fixture.createSession("c", version = 3)
        val turn = launch { installer.awaitTurn(c) }
        runCurrent()

        fixture.reportInstalled("c", version = 2)
        advanceTimeBy(1_000)
        assertTrue(turn.isActive)
        fixture.assertOpen(true, c)

        fixture.reportInstalled("c", version = 3)
        runCurrent()
        assertTrue(turn.isCompleted)
        assertNull(c.awaitUserAction())
        c.awaitCompletion()
        fixture.assertOpen(false, c)
        fixture.assertOpen(true, b)
    }

    /** What a page does with a session, up to its result. */
    private fun TestScope.install(
        session: SystemPackageInstallSession,
        isQueued: Boolean = false,
        taskId: Int = TASK,
    ): Deferred<Result<Unit>> = async {
        if (isQueued) installer.awaitTurn(session)
        session.awaitUserAction()?.let { installer.onInstallerOpened(it, taskId) }
        runCatching { session.awaitCompletion() }
    }.also { runCurrent() }

    private companion object {
        const val TASK = 1
        const val OTHER_TASK = 2
        const val SESSION_LIMIT_MS = 5 * 60_000L
        const val RETURN_GRACE_MS = 10_000L
        const val LOST_RETURN_MS = 30_000L
    }
}
