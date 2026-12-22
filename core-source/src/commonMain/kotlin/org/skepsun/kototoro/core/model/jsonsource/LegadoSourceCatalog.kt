package org.skepsun.kototoro.core.model.jsonsource

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/** Shared Legado catalog decoding and source identities for Android, desktop and iOS. */
object LegadoSourceCatalog {

    private val lenient = Json { ignoreUnknownKeys = true; isLenient = true }

    fun decode(content: String, json: Json): List<LegadoBookSource> = json.decodeFromString(content)

    fun sourceId(url: String, bookSourceType: Int): String {
        val prefix = if (bookSourceType == 2) "JSON_LEGADO_M_" else "JSON_LEGADO_"
        return prefix + url.hashCode().toUInt().toString(16).uppercase()
    }

    /**
     * The runnable sources (`bookSourceType` 0 with a web address; `bookSourceType` 2 image sources too when
     * [includeManga] is set) of a shared catalog: an array, or a single book source as a bare object. Null means the
     * document is not a Legado catalog, so a caller may try its other JSON importers. Each entry's `config` is the
     * source re-encoded in the storage format Android's `json_sources` table uses.
     */
    fun read(content: String, includeManga: Boolean = false): LegadoCatalogImport? {
        val array = when (val root = runCatching { lenient.parseToJsonElement(content) }.getOrNull()) {
            is JsonArray -> root
            is JsonObject -> JsonArray(listOf(root))
            else -> return null
        }
        if (array.none { it is JsonObject && ("bookSourceUrl" in it || "bookSourceName" in it) }) return null
        val sources = array.mapNotNull { item ->
            val config = runCatching { lenient.decodeFromJsonElement(LegadoBookSource.serializer(), item) }.getOrNull()
                ?: return@mapNotNull null
            if (config.bookSourceType !in supportedTypes(includeManga) || config.bookSourceName.isBlank() ||
                !(config.bookSourceUrl.startsWith("http://") || config.bookSourceUrl.startsWith("https://"))
            ) {
                return@mapNotNull null
            }
            LegadoStoredSource(
                id = sourceId(config.bookSourceUrl, config.bookSourceType),
                name = config.bookSourceName,
                config = lenient.encodeToString(LegadoBookSource.serializer(), config),
            )
        }.distinctBy { it.id }
        return LegadoCatalogImport(sources, array.size - sources.size)
    }

    /** A stored novel or image source's rules; null for other source kinds or a document that no longer decodes. */
    fun config(stored: LegadoStoredSource): LegadoBookSource? =
        runCatching { lenient.decodeFromString(LegadoBookSource.serializer(), stored.config) }.getOrNull()
            ?.takeIf { it.bookSourceType in RUNNABLE_TYPES }

    /** Whether a stored source runs on the shared host: text (`0`) or image (`2`), matching Android. */
    fun isRunnable(stored: LegadoStoredSource): Boolean = config(stored) != null

    private fun supportedTypes(includeManga: Boolean): Set<Int> =
        if (includeManga) RUNNABLE_TYPES else setOf(0)

    private val RUNNABLE_TYPES = setOf(0, 2)

    /** The list one process hands another (iOS writes it for its embedded JVM). */
    fun encodeStored(sources: List<LegadoStoredSource>): String =
        lenient.encodeToString(ListSerializer(LegadoStoredSource.serializer()), sources)

    fun decodeStored(content: String): List<LegadoStoredSource> =
        lenient.decodeFromString(ListSerializer(LegadoStoredSource.serializer()), content)
}

/** One Legado book source as `json_sources` keeps it: its identity, display name and rule document. */
@Serializable
data class LegadoStoredSource(val id: String, val name: String, val config: String)

/** What a catalog import yields; [skipped] counts entries that are not runnable novel sources. */
data class LegadoCatalogImport(val sources: List<LegadoStoredSource>, val skipped: Int)
