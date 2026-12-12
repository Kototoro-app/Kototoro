package org.skepsun.kototoro.extensions.repo

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okio.Buffer
import okio.GzipSource
import okio.buffer
import kotlin.coroutines.cancellation.CancellationException

/** A probe is not an import: no redirects to resources, execution, installs or default ecosystem. */
const val MAX_REPOSITORY_PROBE_BYTES = 8 * 1024 * 1024
private const val MAX_INFLATED_PROBE_BYTES = 16 * 1024 * 1024

/** Bound both the response and its expansion before inspecting an untrusted descriptor. */
fun repositoryProbePayload(bytes: ByteArray): ByteArray? {
    if (bytes.isEmpty() || bytes.size > MAX_REPOSITORY_PROBE_BYTES) return null
    return probe {
        val body = if (bytes.isGzip()) {
            val source = GzipSource(Buffer().write(bytes)).buffer()
            try {
                if (source.request(MAX_INFLATED_PROBE_BYTES + 1L)) return null
                source.readByteArray()
            } finally {
                source.close()
            }
        } else bytes
        // The wire decoders accept gzip themselves. Don't inadvertently expand a second layer.
        body.takeUnless { it.isGzip() }
    }
}

/** Storage kind names are shared with the Android picker and the iOS bridge. Null means ask, not Mihon. */
fun detectRepositoryKind(bytes: ByteArray, protobuf: Boolean): String? {
    val body = repositoryProbePayload(bytes) ?: return null
    return probe {
        if (protobuf) {
            val index = probe { decodeExtensionStoreIndex(body, true) }
            val list = index?.extensionList?.extensions
            if (list != null) {
                detectRepositoryKind(list).withHeader(index.name, index.badgeLabel)
            } else {
                detectRepositoryKind(decodeExtensionStoreList(body, true).extensions)
            }
        } else {
            val json = body.decodeToString().removePrefix("\uFEFF").trimStart()
            if (!json.startsWith('[') && !json.startsWith('{')) return null
            when (val root = Json.parseToJsonElement(json)) {
                is JsonArray -> root.rowsKind()
                is JsonObject -> root.objectKind()
                else -> null
            }
        }
    }
}

private inline fun <T> probe(block: () -> T): T? = try {
    block()
} catch (cancel: CancellationException) {
    throw cancel
} catch (_: Exception) {
    null
}

private fun ByteArray.isGzip() = size >= 2 && this[0] == 0x1f.toByte() && this[1] == 0x8b.toByte()

/** Also used after resolving a descriptor's external extension list through the normal import transport. */
fun detectRepositoryKind(extensions: List<ExtensionStoreIndex.Extension>): String? =
    extensions.consensus { packageKind(it.packageName, it.resources.apkUrl, it.resources.jarUrl) }

private inline fun <T> List<T>.consensus(classify: (T) -> String?): String? {
    var result: String? = null
    for (row in this) {
        val kind = classify(row) ?: return null
        if (result != null && kind != result) return null
        result = kind
    }
    return result
}

private fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()

private fun JsonObject.objectKind(): String? {
    val rows = listOfNotNull(this["packages"], this["extensions"], (this["extensionList"] as? JsonObject)?.get("extensions"))
    val cloudstream = (this["pluginLists"] as? JsonArray)?.any {
        it is JsonPrimitive && it.isString && it.content.isNotBlank()
    } == true
    val tv = hasRows("sites") { it.text("api").isNotEmpty() || it.text("key").isNotEmpty() } ||
        hasRows("lives") { it.text("url").isNotEmpty() || "channels" in it } ||
        hasRows("parses") { it.text("url").isNotEmpty() } || text("lives_url").isNotEmpty() ||
        hasRows("urls") { it.text("url").isNotEmpty() && it.text("name").isNotEmpty() }
    val config = configKind()
    if (rows.size + listOf(cloudstream, tv, config != null).count { it } != 1) return null
    return when {
        cloudstream -> "CLOUDSTREAM"
        tv -> "TVBOX"
        config != null -> config
        else -> (rows.single() as? JsonArray)?.rowsKind().withHeader(text("name"), text("badgeLabel"))
    }
}

private fun JsonObject.hasRows(key: String, matches: (JsonObject) -> Boolean) =
    (this[key] as? JsonArray)?.any { it is JsonObject && matches(it) } == true

private fun JsonObject.configKind(): String? = when {
    text("bookSourceUrl").isNotBlank() || ("ruleSearch" in this && "bookSourceName" in this) -> "LEGADO"
    text("api").isNotBlank() && ("key" in this || "searchable" in this) -> "TVBOX"
    else -> null
}

private fun JsonArray.rowsKind(): String? = consensus { element: JsonElement ->
    val row = element as? JsonObject ?: return@consensus null
    val resources = row["resources"] as? JsonObject
    val url = row.text("url")
    val pkg = row.text("pkg").ifEmpty { row.text("packageName") }
    val apk = row.text("apk").ifEmpty { resources?.text("apkUrl").orEmpty() }.ifEmpty { url }
    val jar = resources?.text("jarUrl").orEmpty()
    val config = row.configKind()
    when {
        config != null -> config.takeIf { pkg.isEmpty() && apk.isEmpty() && jar.isEmpty() }
        url.artifact().endsWith(".js") && row.text("id").isNotBlank() && row.text("site").isNotBlank() -> "LNREADER"
        else -> packageKind(pkg.ifEmpty { row.text("name").takeIf { "url" in row }.orEmpty() }, apk, jar)
    }
}

// A few historic descriptors reuse the manga namespace for novels. Don't let a weak generic
// namespace override their explicit novel badge, and don't infer a kind from arbitrary site names.
private fun String?.withHeader(name: String, badge: String): String? {
    val novel = name.substringBefore(' ').equals("NovelSourcery", true) || badge.equals("novel", true)
    return if (novel && this != "TSUNDOKU") null else this
}

private fun String.artifact() = substringBefore('?').substringBefore('#').substringAfterLast('/').lowercase()

private fun packageKind(packageName: String, apkUrl: String, jarUrl: String): String? {
    val pkg = packageName.lowercase()
    val file = apkUrl.artifact()
    // APK extensions frequently ship an additional JVM JAR. It does not make them parser bundles.
    if (file.endsWith(".cs3")) return "CLOUDSTREAM"
    if (file.endsWith(".jar") || (apkUrl.isEmpty() && jarUrl.artifact().endsWith(".jar"))) return "JAR"
    if (!file.endsWith(".apk")) return null
    val namespace = when {
        ".novelextension." in pkg -> "TSUNDOKU"
        ".animeextension." in pkg -> "ANIYOMI"
        pkg.startsWith("ireader.") || ".ireader." in pkg -> "IREADER"
        else -> null
    }
    val prefix = when {
        file.startsWith("tsundoku-") -> "TSUNDOKU"
        file.startsWith("aniyomi-") -> "ANIYOMI"
        file.startsWith("ireader-") -> "IREADER"
        else -> null
    }
    if (namespace != null && prefix != null && namespace != prefix) return null
    // NovelSourcery also uses tachiyomi- filenames. Its explicit namespace wins.
    return namespace ?: prefix ?: "MIHON".takeIf {
        file.startsWith("mihon-") || ".mihon.extension." in pkg ||
            (".tachiyomi.extension." in pkg && (jarUrl.isEmpty() || file.startsWith("tachiyomi-")))
    }
}
