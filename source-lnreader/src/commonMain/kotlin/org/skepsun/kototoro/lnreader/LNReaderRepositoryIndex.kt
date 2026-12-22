package org.skepsun.kototoro.lnreader

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** One plugin of a repository index (`plugins.min.json`). */
data class LNReaderPluginInfo(
    val id: String,
    val name: String,
    val site: String,
    val lang: String,
    val version: String,
    val url: String,
    val iconUrl: String,
) {
    /** The metadata a catalog install stores in front of the bundle, as Android's repository install does. */
    val metadata: LNReaderPluginMetadata
        get() = LNReaderPluginMetadata(id = id, name = name, site = site, version = version, lang = lang, icon = iconUrl)

    /** The source ID the installed plugin will have. */
    val sourceId: String get() = LNReaderIds.sourceId(site, id)
}

object LNReaderRepositoryIndex {
    /** Official LNReader plugin repository (preset/recommended), the one Android offers. */
    const val OFFICIAL_REPO_URL =
        "https://raw.githubusercontent.com/LNReader/lnreader-plugins/plugins/v3.0.0/.dist/plugins.min.json"

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** Plugins with an ID and a bundle URL; anything else in the index is skipped. */
    fun parse(text: String): List<LNReaderPluginInfo> {
        val array = json.parseToJsonElement(text) as? JsonArray ?: throw IllegalArgumentException("Not a plugin index")
        return array.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            fun field(name: String) = (obj[name] as? JsonPrimitive)?.takeIf { it.isString || it.content != "null" }
                ?.content.orEmpty()
            LNReaderPluginInfo(
                id = field("id"),
                name = field("name"),
                site = field("site"),
                lang = field("lang"),
                version = field("version"),
                url = field("url"),
                iconUrl = field("iconUrl"),
            )
        }.filter { it.id.isNotBlank() && it.url.isNotBlank() }
    }

    /** Android's `normalizeLnReaderIconUrl`: absolute URLs, or the official repository's static icon paths. */
    fun normalizeIconUrl(icon: String?): String? {
        val value = icon?.trim()?.takeIf { it.isNotBlank() } ?: return null
        if (value.startsWith("http://") || value.startsWith("https://")) return value
        return value
            .removePrefix("/")
            .takeIf { it.startsWith("src/") || it.startsWith("multisrc/") }
            ?.let { "https://raw.githubusercontent.com/lnreader/lnreader-plugins/plugins/v3.0.0/public/static/$it" }
    }

    /**
     * Version order for update checks ("1.0.10" > "1.0.9"); non-numeric parts compare as text.
     * Positive when [a] is newer than [b].
     */
    fun compareVersions(a: String, b: String): Int {
        val left = a.trim().split('.', '-')
        val right = b.trim().split('.', '-')
        for (i in 0 until maxOf(left.size, right.size)) {
            val l = left.getOrNull(i).orEmpty()
            val r = right.getOrNull(i).orEmpty()
            val ln = l.toIntOrNull()
            val rn = r.toIntOrNull()
            val diff = when {
                ln != null && rn != null -> ln.compareTo(rn)
                l.isEmpty() -> if (r.isEmpty() || rn == 0) 0 else -1
                r.isEmpty() -> if (ln == 0) 0 else 1
                else -> l.compareTo(r)
            }
            if (diff != 0) return diff
        }
        return 0
    }
}
