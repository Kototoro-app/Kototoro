package org.skepsun.kototoro.extensions.repo

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Cloudstream repositories as extension catalogs, shared by the Windows and iOS hosts. A repository is a `repo.json`
 * naming plugin lists (`{"name", "pluginLists": [...]}`); a plugin list is an array of `.cs3` entries
 * (`[{"internalName", "url", "version", ...}]`). Each plugin becomes one catalog row whose package name is the
 * plugin id ([pluginId]) and whose `apkUrl` is the absolute `.cs3` address.
 */
object CloudstreamRepositoryIndex {
    /** A `repo.json`: its name (null when it has none) and the absolute addresses of its plugin lists. */
    data class Repository(val name: String?, val pluginLists: List<String>)

    /** [text] as a repository whose relative list addresses resolve with [resolve]; null for any other document. */
    fun repository(text: String, resolve: (String) -> String): Repository? {
        val document = parse(text) as? JsonObject ?: return null
        val lists = document["pluginLists"] as? JsonArray ?: return null
        return Repository(
            document.text("name"),
            lists.mapNotNull { (it as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content?.trim() }
                .filter(String::isNotEmpty).map(resolve).distinct(),
        )
    }

    /** True when [text] is a plugin list (an array whose first entry names an `internalName`). */
    fun isPluginList(text: String): Boolean =
        ((parse(text) as? JsonArray)?.firstOrNull() as? JsonObject)?.text("internalName") != null

    /**
     * The usable plugins of a plugin list, with relative `.cs3` and icon addresses resolved by [resolve] (against the
     * list's own address). Plugins their authors took down (`status` 0) are left out. Empty for any other document.
     */
    fun plugins(text: String, resolve: (String) -> String): List<ExtensionStoreIndex.Extension> =
        (parse(text) as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.mapNotNull { plugin ->
            val internalName = plugin.text("internalName") ?: return@mapNotNull null
            val url = plugin.text("url") ?: return@mapNotNull null
            if (plugin.text("status") == "0") return@mapNotNull null
            val version = plugin.text("version")?.toLongOrNull()?.coerceAtLeast(1) ?: 1
            val name = plugin.text("name") ?: internalName
            ExtensionStoreIndex.Extension(
                name = name,
                packageName = pluginId(internalName),
                resources = ExtensionStoreIndex.Resources(
                    apkUrl = resolve(url),
                    iconUrl = plugin.text("iconUrl")?.let(resolve).orEmpty(),
                ),
                extensionLib = "cloudstream",
                versionCode = version,
                versionName = "v$version",
                contentWarning = ExtensionStoreIndex.ContentWarning.UNSPECIFIED,
                sources = listOf(ExtensionStoreIndex.Source(0, name, plugin.text("language").orEmpty())),
            )
        }

    /**
     * A plugin's id from its repository `internalName` (or a `.cs3` file name): the characters host package names
     * allow, without the file extension.
     */
    fun pluginId(name: String): String =
        name.substringBeforeLast('.').replace(Regex("[^A-Za-z0-9._-]"), "-").trim('-', '.', '_')
            .ifEmpty { "cloudstream-plugin" }.take(128)

    /**
     * [path] against [base] like a browser resolves a link: absolute addresses stay, `/x` keeps the base's origin,
     * anything else replaces the base's last path segment.
     */
    fun resolve(base: String, path: String): String {
        val target = path.trim()
        if (target.startsWith("http://", ignoreCase = true) || target.startsWith("https://", ignoreCase = true)) {
            return target
        }
        val scheme = base.substringBefore("://", "")
        val rest = base.substringAfter("://", base)
        val authority = rest.substringBefore('/').substringBefore('?').substringBefore('#')
        if (target.startsWith("//")) return "$scheme:$target"
        if (target.startsWith("/")) return "$scheme://$authority$target"
        val basePath = rest.removePrefix(authority).substringBefore('?').substringBefore('#')
        val directory = basePath.substringBeforeLast('/', "")
        return "$scheme://$authority$directory/$target"
    }

    private fun parse(text: String) = try {
        Json.parseToJsonElement(text.removePrefix("\uFEFF"))
    } catch (_: Exception) {
        null
    }

    private fun JsonObject.text(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty)
}
