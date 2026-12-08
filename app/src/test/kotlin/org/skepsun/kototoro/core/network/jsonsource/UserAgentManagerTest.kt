package org.skepsun.kototoro.core.network.jsonsource

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.parsers.network.UserAgents

class UserAgentManagerTest {

    @Test
    fun `getUserAgent returns fixed desktop chrome user agent consistently`() {
        val manager = UserAgentManager()

        val ua1 = manager.getUserAgent()
        val ua2 = manager.getUserAgent()

        assertEquals(UserAgents.CHROME_DESKTOP, ua1)
        assertEquals(ua1, ua2)
        assertTrue(ua1.contains("Mozilla"))
    }

    @Test
    fun `getUserAgent by name returns expected agent`() {
        val manager = UserAgentManager()

        assertEquals(UserAgents.CHROME_DESKTOP, manager.getUserAgent("chrome"))
        assertEquals(UserAgents.CHROME_DESKTOP, manager.getUserAgent("chrome_desktop"))
        assertEquals(UserAgents.CHROME_MOBILE, manager.getUserAgent("chrome_mobile"))
        assertEquals(UserAgents.CHROME_MOBILE, manager.getUserAgent("mobile"))
        assertEquals(UserAgents.FIREFOX_DESKTOP, manager.getUserAgent("firefox"))
        assertEquals(UserAgents.FIREFOX_DESKTOP, manager.getUserAgent("firefox_desktop"))
        assertEquals(UserAgents.FIREFOX_MOBILE, manager.getUserAgent("firefox_mobile"))
    }

    @Test
    fun `getUserAgent with unknown name falls back to default agent`() {
        val manager = UserAgentManager()

        assertEquals(UserAgents.CHROME_DESKTOP, manager.getUserAgent("unknown"))
    }

    @Test
    fun `getUserAgent by name is case insensitive`() {
        val manager = UserAgentManager()

        assertEquals(UserAgents.CHROME_DESKTOP, manager.getUserAgent("CHROME"))
        assertEquals(UserAgents.CHROME_DESKTOP, manager.getUserAgent("Chrome"))
        assertEquals(UserAgents.CHROME_MOBILE, manager.getUserAgent("MoBiLe"))
    }
}
