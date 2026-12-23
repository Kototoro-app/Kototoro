package org.skepsun.kototoro.settings

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.video.data.ExternalDownloadApp

class ExternalDownloaderOptionsTest {

    private val apps = listOf(ExternalDownloadApp("dm.app", "Manager"))

    private fun options(apps: List<ExternalDownloadApp>?, selected: String?) =
        externalDownloaderOptions(apps, selected, "Ask", "Unavailable").map { it.value to it.label }

    @Test
    fun `the choice can always be cleared or changed`() {
        assertEquals(listOf(null to "Ask", "dm.app" to "Manager"), options(apps, null))
        assertEquals(listOf(null to "Ask", "dm.app" to "Manager"), options(apps, "dm.app"))
        assertEquals(listOf<Pair<String?, String>>(null to "Ask"), options(emptyList(), null))
    }

    @Test
    fun `a removed app stays visible but is not called unavailable while apps are loading`() {
        assertEquals("gone.app" to "gone.app (Unavailable)", options(apps, "gone.app").last())
        assertEquals("gone.app" to "gone.app", options(null, "gone.app").last())
    }
}
