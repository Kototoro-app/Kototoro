package org.skepsun.kototoro.sourcescore.domain

import org.skepsun.kototoro.community.domain.CommunitySources
import org.skepsun.kototoro.core.extensions.SourceNsfwOverrideSet

/**
 * Which sources take part in scoring. The service applies the same rule (`source_allowed` in its `model.rs`); change
 * both or neither. A name is taken as it is or not at all, never shortened or rewritten.
 *
 * Two exclusions cannot be read from a name and stay with the host: self-hosted sources (`UnmeteredSource`), and
 * parsers pointed at a domain that is not one of their presets.
 */
object SourceScoreEligibility {

    private val EXCLUDED_NAMES = setOf("UNKNOWN", "TEST")
    private val EXCLUDED_PREFIXES = listOf("TRACKING_", "content:")
    private val NUMERIC_ID_PREFIXES = listOf("MIHON_", "ANIYOMI_", "IREADER_", "TSUNDOKU_")
    private const val CLOUDSTREAM_PREFIX = "CLOUDSTREAM_"

    fun isEligible(sourceName: String): Boolean {
        // Blank names, imported documents (JSON_) and local files (LOCAL) are already never published.
        if (!CommunitySources.publishable(sourceName, contentType = "", allowAdult = true)) return false
        if (sourceName in EXCLUDED_NAMES || EXCLUDED_PREFIXES.any(sourceName::startsWith)) return false
        // A known prefix decides alone: `MIHON_abc` is a malformed extension id, not a parser of that name.
        NUMERIC_ID_PREFIXES.firstOrNull(sourceName::startsWith)?.let { prefix ->
            val digits = sourceName.removePrefix(prefix).removePrefix("-")
            return digits.length in 1..19 && digits.all { it in '0'..'9' }
        }
        if (sourceName.startsWith(CLOUDSTREAM_PREFIX)) {
            val id = sourceName.removePrefix(CLOUDSTREAM_PREFIX)
            return id.length in 1..80 && id.all { it.isAsciiAlphanumeric() || it in "._-" }
        }
        return sourceName.length in 2..64 && sourceName.all { it.isAsciiAlphanumeric() || it == '_' }
    }

    /**
     * Adult by content type or because the reader marked it so. Marking an adult type as safe changes how it is shown
     * here, not whether the outside world is told about it.
     */
    fun isAdult(sourceName: String, contentType: String, overrides: SourceNsfwOverrideSet = SourceNsfwOverrideSet()): Boolean =
        CommunitySources.isAdult(contentType) || sourceName in overrides.nsfw

    private fun Char.isAsciiAlphanumeric(): Boolean = this in 'a'..'z' || this in 'A'..'Z' || this in '0'..'9'
}
