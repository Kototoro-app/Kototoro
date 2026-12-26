package org.skepsun.kototoro.sync.google.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.extensions.repo.ExternalExtensionType
import org.skepsun.kototoro.sync.google.data.model.SyncExtensionRepo
import org.skepsun.kototoro.sync.google.data.model.SyncSourceState

class PureSourceSettingsTest {

    @Test
    fun `the latest edit of a source switch wins between Pure devices`() {
        // The name contains words the settings merger treats as secrets.
        val older = state("TOKEN_CLEAR_PATH", isEnabled = true, at = 10)
        val newer = state("TOKEN_CLEAR_PATH", isEnabled = false, at = 20)
        for ((local, remote) in listOf(older to newer, newer to older)) {
            val merged = SettingsSyncMerger.mergeStores(
                PureSourceSettings.encode(listOf(local), emptyList()),
                PureSourceSettings.encode(listOf(remote), emptyList()),
            )
            val state = PureSourceSettings.states(merged).single()
            assertEquals("TOKEN_CLEAR_PATH", state.source)
            assertFalse(state.isEnabled)
            assertEquals(20L, state.modifiedAt)
        }
    }

    @Test
    fun `defaults and repositories Pure cannot use are not shared`() {
        val stores = PureSourceSettings.encode(
            listOf(state("MIHON_1", isEnabled = true, at = 0)),
            listOf(ExternalExtensionType.MIHON, ExternalExtensionType.ANIYOMI).map {
                SyncExtensionRepo(type = it, baseUrl = "https://example.org/$it", name = "$it", updatedAt = 1)
            },
        )
        assertEquals(emptyList<String>(), PureSourceSettings.states(stores).map { it.source })
        assertEquals(listOf(ExternalExtensionType.MIHON), PureSourceSettings.repositories(stores).map { it.type })
    }

    private fun state(source: String, isEnabled: Boolean, at: Long) =
        SyncSourceState(source = source, isEnabled = isEnabled, modifiedAt = at)
}
