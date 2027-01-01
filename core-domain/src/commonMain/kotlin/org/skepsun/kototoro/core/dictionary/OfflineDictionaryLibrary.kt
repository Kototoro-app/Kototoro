package org.skepsun.kototoro.core.dictionary

import kotlinx.serialization.Serializable

@Serializable
data class OfflineDictionary(val id: String, val name: String, val enabled: Boolean = true)

data class OfflineDefinition(val dictionary: String, val text: String)

/** Null means no dictionaries are enabled. A configured library may have no exact match. */
data class OfflineLookup(val definition: OfflineDefinition?)

interface OfflineDictionaryLibrary {
    suspend fun dictionaries(): List<OfflineDictionary>
    suspend fun setEnabled(id: String, enabled: Boolean)
    suspend fun move(id: String, delta: Int)
    suspend fun remove(id: String)
    suspend fun lookup(word: String): OfflineLookup?
}
