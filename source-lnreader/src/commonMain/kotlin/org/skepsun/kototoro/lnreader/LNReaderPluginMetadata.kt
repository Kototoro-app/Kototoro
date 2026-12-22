package org.skepsun.kototoro.lnreader

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * Metadata of a LNReader JS plugin, read without running it. Same rules and storage header as Android's
 * `LNReaderPluginMetadata`, so a plugin installed on either platform is read the same way on the other.
 */
@Serializable
data class LNReaderPluginMetadata(
    val id: String,
    val name: String,
    val site: String = "",
    val version: String = "1.0.0",
    val lang: String = "en",
    val icon: String = "",
) {
    fun sanitized(): LNReaderPluginMetadata = copy(name = sanitizeDisplayName(name, site, id))

    /** The stored source ID (`JSON_LNREADER_<hash>`), as Android derives it. */
    val sourceId: String get() = LNReaderIds.sourceId(site, id)

    /** Keeps catalog metadata alongside the executable bundle without changing the database schema. */
    @OptIn(ExperimentalEncodingApi::class)
    fun withMetadataHeader(jsCode: String): String {
        val code = if (jsCode.startsWith(METADATA_HEADER)) jsCode.substringAfter('\n', "") else jsCode
        val metadata = Json.encodeToString(serializer(), sanitized()).encodeToByteArray()
        return METADATA_HEADER + Base64.encode(metadata) + "\n" + code
    }

    /** Fields missing here are taken from [fallback] (catalog entries win over what the code declares). */
    fun mergeMissing(fallback: LNReaderPluginMetadata): LNReaderPluginMetadata = LNReaderPluginMetadata(
        id = id.ifBlank { fallback.id },
        name = name.ifBlank { fallback.name },
        site = site.ifBlank { fallback.site },
        version = version.ifBlank { fallback.version },
        lang = lang.ifBlank { fallback.lang },
        icon = icon.ifBlank { fallback.icon },
    )

    companion object {
        private const val METADATA_HEADER = "// kototoro-lnreader-metadata:"

        private fun patterns(key: String, vararg extra: String): List<Regex> = buildList {
            add("""(?s)$key\s*[:=]\s*['"`]([^'"`]+)['"`]""".toRegex())
            extra.forEach { add("""(?s)$it\s*[:=]\s*['"`]([^'"`]+)['"`]""".toRegex()) }
            add("""(?s)['"]$key['"]\s*[:=]\s*['"`]([^'"`]+)['"`]""".toRegex())
            add("""(?s)get\s+$key\s*\(\)\s*\{\s*return\s+['"`]([^'"`]+)['"`]""".toRegex())
        }

        private val ID = patterns("id")
        private val NAME = patterns("name")
        private val VERSION = patterns("version")
        private val SITE = listOf(
            """(?s)site\s*[:=]\s*['"`]([^'"`]+)['"`]""".toRegex(),
            """(?s)baseUrl\s*[:=]\s*['"`]([^'"`]+)['"`]""".toRegex(),
            """(?s)['"]site['"]\s*[:=]\s*['"`]([^'"`]+)['"`]""".toRegex(),
            """(?s)get\s+site\s*\(\)\s*\{\s*return\s+['"`]([^'"`]+)['"`]""".toRegex(),
        )
        private val LANG = patterns("lang")
        private val ICON = patterns("icon") + """(?s)iconUrl\s*[:=]\s*['"`]([^'"`]+)['"`]""".toRegex()

        /** Metadata from the bundle's own source text, or null when [jsCode] is an error page or empty. */
        @OptIn(ExperimentalEncodingApi::class)
        fun extractFromCode(jsCode: String, fallbackId: String): LNReaderPluginMetadata? {
            if (jsCode.contains("404") && jsCode.contains("Not Found") && jsCode.length < 1000) return null
            if (jsCode.trim().startsWith("<!DOCTYPE") || jsCode.trim().startsWith("<html")) return null
            if (jsCode.isBlank()) return null

            if (jsCode.startsWith(METADATA_HEADER)) {
                val metadata = runCatching {
                    val bytes = Base64.decode(jsCode.lineSequence().first().removePrefix(METADATA_HEADER))
                    Json.decodeFromString(serializer(), bytes.decodeToString()).sanitized()
                }.getOrNull()
                if (metadata != null) return metadata
            }

            val id = ID.firstNotNullOfOrNull { it.find(jsCode)?.groupValues?.get(1) } ?: fallbackId
            val name = NAME.firstNotNullOfOrNull { it.find(jsCode)?.groupValues?.get(1)?.takeIf { n -> n.length > 2 } }
                ?: id.split(".").lastOrNull()?.replaceFirstChar { it.uppercase() } ?: "Unknown"
            val version = VERSION.firstNotNullOfOrNull {
                it.find(jsCode)?.groupValues?.get(1)?.takeIf { v -> v.matches(Regex("""[\d.]+""")) }
            } ?: "1.0.0"
            val site = SITE.firstNotNullOfOrNull {
                it.find(jsCode)?.groupValues?.get(1)?.takeIf { s -> s.startsWith("http") }
            } ?: ""
            val lang = LANG.firstNotNullOfOrNull { it.find(jsCode)?.groupValues?.get(1) } ?: "en"
            val icon = ICON.firstNotNullOfOrNull { it.find(jsCode)?.groupValues?.get(1) } ?: ""
            return LNReaderPluginMetadata(id, name, site, version, lang, icon).sanitized()
        }

        private fun sanitizeDisplayName(candidate: String, site: String, fallbackId: String): String {
            val trimmed = candidate.trim()
            if (trimmed.isBlank() || trimmed.matches(Regex("""^\([A-Za-z]{2,6}\)$"""))) {
                return fallbackDisplayName(site, fallbackId)
            }
            return trimmed
        }

        private fun fallbackDisplayName(site: String, fallbackId: String): String {
            val hostLabel = hostOf(site)
                ?.removePrefix("www.")
                ?.split('.')
                ?.filter { it.isNotBlank() }
                ?.let { parts ->
                    when {
                        parts.size >= 2 -> parts[parts.size - 2]
                        parts.isNotEmpty() -> parts.first()
                        else -> null
                    }
                }
            val base = hostLabel?.takeIf { it.isNotBlank() } ?: fallbackId
            return base
                .replace(Regex("""[._-]+"""), " ")
                .trim()
                .split(' ')
                .filter { it.isNotBlank() }
                .joinToString(" ") { part -> part.replaceFirstChar { ch -> if (ch.isLowerCase()) ch.titlecase() else ch.toString() } }
                .ifBlank { fallbackId }
        }

        /** `java.net.URI(site).host` for the absolute URLs plugins declare; null for anything else. */
        internal fun hostOf(url: String): String? {
            val scheme = url.substringBefore("://", "")
            if (scheme.isEmpty() || !scheme.all { it.isLetterOrDigit() || it == '+' || it == '-' || it == '.' }) return null
            val authority = url.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#')
            val host = authority.substringAfterLast('@').let { hostPort ->
                if (hostPort.startsWith("[")) hostPort.substringBefore(']') + "]" else hostPort.substringBefore(':')
            }
            return host.takeIf { it.isNotEmpty() }
        }
    }
}
