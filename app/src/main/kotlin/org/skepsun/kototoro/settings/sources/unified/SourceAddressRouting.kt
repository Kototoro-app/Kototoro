package org.skepsun.kototoro.settings.sources.unified

import kotlinx.coroutines.CancellationException
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.skepsun.kototoro.core.extensions.SourceInputIntent
import org.skepsun.kototoro.core.extensions.detectSourceInput
import org.skepsun.kototoro.extensions.repo.decodeExtensionStoreIndex
import org.skepsun.kototoro.extensions.repo.detectRepositoryKind
import org.skepsun.kototoro.extensions.repo.repositoryProbePayload

internal fun resolveSourceKindForBody(body: String): UnifiedSourceKind? =
    detectRepositoryKind(body.encodeToByteArray(), false).asSourceKind()

private fun String?.asSourceKind() = UnifiedSourceKind.entries.firstOrNull { it.name == this }

internal fun String.repositoryHttpUrl(): HttpUrl? = trim().toHttpUrlOrNull()?.takeIf {
    it.username.isEmpty() && it.password.isEmpty()
}

/** Protobuf is a transport, not an ecosystem. Only a known CMS endpoint is decisive before fetching. */
internal fun resolveSourceKindWithoutBody(address: String): UnifiedSourceKind? {
    val path = address.repositoryHttpUrl()?.encodedPath?.lowercase() ?: return null
    return UnifiedSourceKind.TVBOX.takeIf {
        path.startsWith("/index.php/api/vod") || path.startsWith("/api/vod") ||
            path.startsWith("/provide/vod") || path.contains(".php/provide/vod")
    }
}

internal data class ResolvedSourceAddress(val kind: UnifiedSourceKind, val url: String, val preview: String? = null)

/**
 * Read only an index, never any extension. [fetch] returns null for a missing candidate (404/410)
 * and propagates transport errors. Only generated directory paths may skip a soft HTML 404.
 */
internal suspend fun resolveRepositoryAddress(
    address: String,
    explicit: UnifiedSourceKind? = null,
    fetch: suspend (String) -> ByteArray?,
): ResolvedSourceAddress? {
    val url = address.repositoryHttpUrl() ?: return null
    if (detectSourceInput(address) == SourceInputIntent.EXTENSION_FILE) return null
    explicit?.let { return ResolvedSourceAddress(it, address) }
    resolveSourceKindWithoutBody(address)?.let { return ResolvedSourceAddress(it, address) }
    if (url.host == "github.com" && "raw" !in url.pathSegments) return null
    val tail = url.pathSegments.last()
    val rawDirectory = url.host == "raw.githubusercontent.com" && url.pathSegments.size >= 3 &&
        (url.pathSegments.size == 3 || ('.' !in tail && tail != "repo"))
    val candidates = if (url.query == null && (rawDirectory || tail.isEmpty())) {
        // Prefer v2: some novel repositories leave an empty or obsolete JSON index behind.
        listOf("index.pb", "index.min.json", "repo.json").map { url.newBuilder().addPathSegment(it).build() }
    } else listOf(url)
    for (candidate in candidates) {
        val bytes = fetch(candidate.toString()) ?: continue
        if (candidates.size > 1 && bytes.decodeToString(0, minOf(bytes.size, 128))
                .removePrefix("\uFEFF").trimStart().startsWith('<')
        ) continue
        return inspectIndex(candidate, bytes, fetch)
    }
    return null
}

private suspend fun inspectIndex(
    url: HttpUrl,
    bytes: ByteArray,
    fetch: suspend (String) -> ByteArray?,
): ResolvedSourceAddress? {
    val protobuf = url.encodedPath.endsWith(".pb", true)
    val kind = detectRepositoryKind(bytes, protobuf).asSourceKind()
    if (kind != null) {
        val preview = when (kind) {
            UnifiedSourceKind.LEGADO, UnifiedSourceKind.TVBOX -> repositoryProbePayload(bytes)?.decodeToString()
            else -> null
        }
        return ResolvedSourceAddress(kind, url.toString(), preview)
    }
    // One conventional, same-directory descriptor hop only. Do not follow arbitrary resource URLs.
    if (!protobuf && url.pathSegments.last() != "repo.json") return null
    val payload = repositoryProbePayload(bytes) ?: return null
    val index = try {
        decodeExtensionStoreIndex(payload, protobuf)
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        return null
    }
    if (index.extensionList != null) return null
    val name = index.extensionListUrl?.removePrefix("./") ?: return null
    if (name !in setOf("index.pb", "index.min.json", "extensions.pb", "extensions.json")) return null
    val target = url.resolve(name)?.takeUnless { it == url } ?: return null
    val list = fetch(target.toString()) ?: return null
    val resolved = detectRepositoryKind(list, name.endsWith(".pb")).asSourceKind() ?: return null
    return ResolvedSourceAddress(resolved, if (protobuf) url.toString() else target.toString())
}
