package org.skepsun.kototoro.video.ui.companion

/** The owner retains only immutable list references, not projected per-tick copies. */
internal class CompanionMetadataInputs(
    val chapters: Any,
    val fallbackChapters: Any?,
    val catalog: Any,
    val generation: Long,
    val episodeId: Long?,
    val streamIndex: Int,
    val contentTitle: String?,
    val intentTitle: String?,
    val localeConfiguration: Int,
    // Used only to invalidate redaction in the owner; never included in CompanionMetadata.
    val sensitiveLocator: String? = null,
    val sourceLocator: String? = null,
) {
    fun sameAs(other: CompanionMetadataInputs): Boolean =
        chapters === other.chapters &&
            fallbackChapters === other.fallbackChapters &&
            catalog === other.catalog &&
            generation == other.generation &&
            episodeId == other.episodeId &&
            streamIndex == other.streamIndex &&
            contentTitle == other.contentTitle &&
            intentTitle == other.intentTitle &&
            localeConfiguration == other.localeConfiguration &&
            sensitiveLocator == other.sensitiveLocator &&
            sourceLocator == other.sourceLocator
}

internal data class CompanionMetadata(
    val revision: Long,
    val title: String,
    val subtitle: String?,
    val episodes: List<CompanionEpisode>,
    val streams: List<String>,
)

/** A change of directory/generation must revoke earlier commands, even when visible labels match. */
internal class CompanionMetadataCache {
    private var inputs: CompanionMetadataInputs? = null
    private var value: CompanionMetadata? = null
    private var revision = 0L

    fun resolve(current: CompanionMetadataInputs, build: (revision: Long) -> CompanionMetadata): CompanionMetadata {
        if (inputs?.sameAs(current) == true) return checkNotNull(value)
        val next = build(++revision)
        inputs = current
        value = next
        return next
    }

    fun clear() {
        inputs = null
        value = null
    }
}

private val embeddedUriScheme = Regex("(?i)(?:[a-z][a-z0-9+.-]*://|(?:https?|file|content|data|blob|rtsp|rtmp|ftp|magnet):)")
private val absoluteWindowsPath = Regex("(?i)^[a-z]:[\\\\/]")

/** Only use actual display metadata, never a URL-derived title or path as a fallback. */
internal fun safeCompanionMetadataLabel(value: String?, sensitiveLocator: String? = null): String? {
    val label = value?.trim()?.takeIf(String::isNotEmpty) ?: return null
    return label.takeUnless {
        embeddedUriScheme.containsMatchIn(it) ||
            absoluteWindowsPath.containsMatchIn(it) ||
            it.startsWith("/") || it.startsWith("\\\\") ||
            (!sensitiveLocator.isNullOrBlank() && (
                it == sensitiveLocator || ('/' in sensitiveLocator && sensitiveLocator in it)
            ))
    }
}
