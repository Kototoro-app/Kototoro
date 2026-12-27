package org.skepsun.kototoro.sync.google.domain

import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import org.skepsun.kototoro.core.edition.PureContentPolicy
import org.skepsun.kototoro.extensions.repo.ExternalExtensionType
import org.skepsun.kototoro.sync.google.data.model.SyncExtensionRepo
import org.skepsun.kototoro.sync.google.data.model.SyncSourceState

/**
 * Source switches, extension repositories and removed repositories as extra stores of Pure's own settings file. In the
 * full app they travel in the library file, which Pure shares with it and never changes, see [PureSourceImport].
 */
internal object PureSourceSettings {

    private const val STORE_STATES = "source_states"
    private const val STORE_REPOSITORIES = "source_repositories"
    private const val STORE_REMOVED_REPOSITORIES = "source_repository_removals"
    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    fun encode(
        states: List<SyncSourceState>,
        repositories: List<SyncExtensionRepo>,
        removedRepositories: Map<Pair<ExternalExtensionType, String>, Long> = emptyMap(),
    ): Map<String, Map<String, SettingEntry>> = mapOf(
        // A state without a known edit time is this device's default and says nothing to the others.
        STORE_STATES to states.filter { it.modifiedAt > 0L }.associate {
            val shared = SyncSourceState(it.source, it.isEnabled, it.isPinned, it.sortKey, modifiedAt = it.modifiedAt)
            keyOf(it.source) to entry(SyncSourceState.serializer(), shared, it.modifiedAt)
        },
        STORE_REPOSITORIES to repositories.filter { it.type in PureContentPolicy.EXTENSION_TYPES }.associate {
            keyOf("${it.type}|${it.baseUrl}") to entry(SyncExtensionRepo.serializer(), it, it.updatedAt)
        },
        // Apart from the repositories, because every refresh of one on another device counts as an edit of it.
        STORE_REMOVED_REPOSITORIES to removedRepositories.entries.associate { (repository, removedAt) ->
            val name = "${repository.first}|${repository.second}"
            keyOf(name) to SettingEntry(t = "s", v = name, at = removedAt)
        },
    )

    fun states(stores: Map<String, Map<String, SettingEntry>>): List<SyncSourceState> =
        decode(SyncSourceState.serializer(), stores[STORE_STATES])

    /** Without the removed ones, unless they were added again afterwards. */
    fun repositories(stores: Map<String, Map<String, SettingEntry>>): List<SyncExtensionRepo> {
        val removed = removedRepositories(stores)
        return decode(SyncExtensionRepo.serializer(), stores[STORE_REPOSITORIES]).filter {
            it.type in PureContentPolicy.EXTENSION_TYPES && it.createdAt > (removed[it.type to it.baseUrl] ?: -1L)
        }
    }

    fun removedRepositories(
        stores: Map<String, Map<String, SettingEntry>>,
    ): Map<Pair<ExternalExtensionType, String>, Long> =
        stores[STORE_REMOVED_REPOSITORIES].orEmpty().values.mapNotNull { entry ->
            val type = PureContentPolicy.EXTENSION_TYPES.find { it.name == entry.v.substringBefore('|') }
            type?.let { (it to entry.v.substringAfter('|')) to entry.at }
        }.toMap()

    private fun <T> entry(serializer: KSerializer<T>, value: T, at: Long) =
        SettingEntry(t = "s", v = json.encodeToString(serializer, value), at = at)

    private fun <T> decode(serializer: KSerializer<T>, store: Map<String, SettingEntry>?): List<T> =
        store.orEmpty().values.filterNot { it.isDeleted }
            .mapNotNull { runCatching { json.decodeFromString(serializer, it.v) }.getOrNull() }

    /** Hexadecimal, because [SettingsSyncMerger] drops keys with words such as "token" that a source name may contain. */
    private fun keyOf(name: String) = name.encodeToByteArray().joinToString("") { "%02x".format(it) }
}
