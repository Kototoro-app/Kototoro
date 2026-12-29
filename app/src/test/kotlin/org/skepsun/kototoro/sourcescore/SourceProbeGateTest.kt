package org.skepsun.kototoro.sourcescore

import org.skepsun.kototoro.core.edition.EditionProfile
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.TriStateOption

class SourceProbeGateTest {

    /** Pure has no page to turn scores off or clear them, so nothing is ever measured there. */
    private fun assertAllowed(allowed: Boolean) = assertEquals(!EditionProfile.isPure, allowed)

    private fun settings(globalIncognito: Boolean = false, nsfwMode: TriStateOption = TriStateOption.ASK): AppSettings =
        mockk<AppSettings>(relaxed = true) {
            every { isIncognitoModeEnabled(any()) } returns globalIncognito
            every { incognitoModeForNsfw } returns nsfwMode
        }

    @Test
    fun `global incognito suppresses every request`() {
        val settings = settings(globalIncognito = true)
        assertFalse(SourceProbeGate.canMarkUserRequest(settings, isNsfw = false))
        assertFalse(SourceProbeGate.canMarkUserRequest(settings, isNsfw = true, sessionIncognito = false, readerSession = true))
    }

    @Test
    fun `nsfw ask only records when the reader explicitly answered not incognito`() {
        val settings = settings(nsfwMode = TriStateOption.ASK)
        assertFalse(SourceProbeGate.canMarkUserRequest(settings, isNsfw = true))
        assertFalse(SourceProbeGate.canMarkUserRequest(settings, isNsfw = true, sessionIncognito = null, readerSession = true))
        assertAllowed(SourceProbeGate.canMarkUserRequest(settings, isNsfw = true, sessionIncognito = false, readerSession = true))
        assertAllowed(SourceProbeGate.canMarkUserRequest(settings, isNsfw = false))
    }

    @Test
    fun `nsfw enabled mode suppresses even explicit not incognito`() {
        val settings = settings(nsfwMode = TriStateOption.ENABLED)
        assertFalse(SourceProbeGate.canMarkUserRequest(settings, isNsfw = true, sessionIncognito = false, readerSession = true))
        assertAllowed(SourceProbeGate.canMarkUserRequest(settings, isNsfw = false, sessionIncognito = false, readerSession = true))
    }

    @Test
    fun `nsfw disabled mode permits sfw and adult when the session is not incognito`() {
        val settings = settings(nsfwMode = TriStateOption.DISABLED)
        assertAllowed(SourceProbeGate.canMarkUserRequest(settings, isNsfw = true))
        assertAllowed(SourceProbeGate.canMarkUserRequest(settings, isNsfw = true, sessionIncognito = false, readerSession = true))
        assertFalse(SourceProbeGate.canMarkUserRequest(settings, isNsfw = false, sessionIncognito = true, readerSession = true))
        assertFalse(SourceProbeGate.canMarkUserRequest(settings, isNsfw = false, sessionIncognito = null, readerSession = true))
    }
}
