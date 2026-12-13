package org.skepsun.kototoro.sync.lan

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LanPairingWindowTest {
    @Test
    fun bothCredentialsShareAttemptBudgetAndDoNotAppearInLogs() = runBlocking {
        val window = LanPairingWindow({ 0 }, { n -> ByteArray(n) { 1 } })
        val invitation = window.show()
        assertEquals("065793", invitation.displayedCode)
        assertEquals("01".repeat(16), invitation.qrSecret)
        assertFalse(invitation.toString().contains(invitation.displayedCode))
        assertNull(window.begin(LanPairingMethod.CODE, "incorrect-id"))
        repeat(LanPairingWindow.MAX_ATTEMPTS) { i ->
            val method = if (i % 2 == 0) LanPairingMethod.CODE else LanPairingMethod.QR
            val attempt = requireNotNull(window.begin(method, invitation.discoveryId))
            assertNull(window.begin(method, invitation.discoveryId))
            assertFalse(attempt.toString().contains(invitation.qrSecret))
            assertFalse(window.finish(attempt, false))
            assertSame(invitation, window.show())
        }
        assertNull(window.begin(LanPairingMethod.CODE, invitation.discoveryId))
        assertNull(window.begin(LanPairingMethod.QR, invitation.discoveryId))
    }

    @Test
    fun expiredCancelledAndCompletedAttemptsCannotConfirmAgain() = runBlocking {
        var now = 0L
        val window = LanPairingWindow({ now }, { n -> ByteArray(n) })
        var invitation = window.show()
        val expired = requireNotNull(window.begin(LanPairingMethod.CODE, invitation.discoveryId))
        now += LanPairingWindow.INVITATION_MILLIS
        assertFalse(window.finish(expired, true))
        assertNull(window.begin(LanPairingMethod.QR, invitation.discoveryId))
        invitation = window.show()
        val cancelled = requireNotNull(window.begin(LanPairingMethod.QR, invitation.discoveryId))
        window.cancel()
        assertFalse(window.finish(cancelled, true))
        invitation = window.show()
        val complete = requireNotNull(window.begin(LanPairingMethod.CODE, invitation.discoveryId))
        assertTrue(window.finish(complete, true))
        assertFalse(window.finish(complete, true))
        assertNull(window.begin(LanPairingMethod.QR, invitation.discoveryId))
    }
}
