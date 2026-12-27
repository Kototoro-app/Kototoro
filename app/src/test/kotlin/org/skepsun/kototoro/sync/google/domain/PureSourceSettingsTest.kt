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

    @Test
    fun `a removed repository stays removed until it is added again`() {
        val key = ExternalExtensionType.MIHON to "https://example.org"
        fun repo(createdAt: Long, updatedAt: Long) = SyncExtensionRepo(
            type = key.first, baseUrl = key.second, name = "r", createdAt = createdAt, updatedAt = updatedAt,
        )
        fun merge(vararg devices: Map<String, Map<String, SettingEntry>>) =
            devices.reduce { a, b -> SettingsSyncMerger.mergeStores(a, b) }

        val removal = PureSourceSettings.encode(emptyList(), emptyList(), mapOf(key to 50L))
        // The other device refreshed its copy after the removal, which is no reason to keep it.
        val refreshed = PureSourceSettings.encode(emptyList(), listOf(repo(createdAt = 10, updatedAt = 90)))
        for (stores in listOf(merge(removal, refreshed), merge(refreshed, removal))) {
            assertEquals(emptyList<SyncExtensionRepo>(), PureSourceSettings.repositories(stores))
            assertEquals(mapOf(key to 50L), PureSourceSettings.removedRepositories(stores))
        }
        val again = PureSourceSettings.encode(emptyList(), listOf(repo(createdAt = 100, updatedAt = 100)))
        assertEquals(1, PureSourceSettings.repositories(merge(removal, refreshed, again)).size)
    }

    private fun state(source: String, isEnabled: Boolean, at: Long) =
        SyncSourceState(source = source, isEnabled = isEnabled, modifiedAt = at)
}
