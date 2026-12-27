package org.skepsun.kototoro.sync.google.domain

import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import org.skepsun.kototoro.core.edition.PureContentPolicy
import org.skepsun.kototoro.sync.google.data.model.SyncExtensionRepo
import org.skepsun.kototoro.sync.google.data.model.SyncSourceState

/**
 * Source switches and extension repositories as two extra stores of Pure's own settings file. In the full app they
 * travel in the library file, which Pure shares with it and therefore leaves alone.
 */
internal object PureSourceSettings {

    private const val STORE_STATES = "source_states"
    private const val STORE_REPOSITORIES = "source_repositories"
    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    fun encode(
        states: List<SyncSourceState>,
        repositories: List<SyncExtensionRepo>,
    ): Map<String, Map<String, SettingEntry>> = mapOf(
        // A state without a known edit time is this device's default and says nothing to the others.
        STORE_STATES to states.filter { it.modifiedAt > 0L }.associate {
            val shared = SyncSourceState(it.source, it.isEnabled, it.isPinned, it.sortKey, modifiedAt = it.modifiedAt)
            keyOf(it.source) to entry(SyncSourceState.serializer(), shared, it.modifiedAt)
        },
        STORE_REPOSITORIES to repositories.filter { it.type in PureContentPolicy.EXTENSION_TYPES }.associate {
            keyOf("${it.type}|${it.baseUrl}") to entry(SyncExtensionRepo.serializer(), it, it.updatedAt)
        },
    )

    fun states(stores: Map<String, Map<String, SettingEntry>>): List<SyncSourceState> =
        decode(SyncSourceState.serializer(), stores[STORE_STATES])

    fun repositories(stores: Map<String, Map<String, SettingEntry>>): List<SyncExtensionRepo> =
        decode(SyncExtensionRepo.serializer(), stores[STORE_REPOSITORIES])
            .filter { it.type in PureContentPolicy.EXTENSION_TYPES }

    private fun <T> entry(serializer: KSerializer<T>, value: T, at: Long) =
        SettingEntry(t = "s", v = json.encodeToString(serializer, value), at = at)

    private fun <T> decode(serializer: KSerializer<T>, store: Map<String, SettingEntry>?): List<T> =
        store.orEmpty().values.filterNot { it.isDeleted }
            .mapNotNull { runCatching { json.decodeFromString(serializer, it.v) }.getOrNull() }

    /** Hexadecimal, because [SettingsSyncMerger] drops keys with words such as "token" that a source name may contain. */
    private fun keyOf(name: String) = name.encodeToByteArray().joinToString("") { "%02x".format(it) }
}
