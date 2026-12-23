package org.skepsun.kototoro.core.net.subtitle

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.kotlincrypto.hash.sha2.SHA256

data class SubtitleProviderResult(
    val provider: SubtitleProviderId,
    val candidates: List<SubtitleCandidate> = emptyList(),
    val failure: SubtitleProviderFailure? = null,
    val retryAfterSeconds: Long? = null,
)

/** Each configured provider is isolated, while cancellation of a player/search session cancels every child. */
class OnlineSubtitleService(
    providers: List<SubtitleProvider>,
    private val providerTimeoutMs: Long = 15_000L,
) {
    private val providers = providers.distinctBy { it.id }

    fun search(query: SubtitleSearchQuery): Flow<SubtitleProviderResult> = channelFlow {
        val normalized = query.validated()
        providers.forEach { provider ->
            launch { sendOutcome(provider, normalized) }
        }
    }

    suspend fun searchAll(
        query: SubtitleSearchQuery,
        onProgress: (SubtitleProviderResult) -> Unit = {},
    ): List<SubtitleCandidate> {
        val all = mutableListOf<SubtitleCandidate>()
        search(query).collect {
            all += it.candidates
            onProgress(it)
        }
        return all
    }

    private suspend fun ProducerScope<SubtitleProviderResult>.sendOutcome(
        provider: SubtitleProvider,
        query: SubtitleSearchQuery,
    ) {
        val outcome = try {
            val candidates = (withTimeoutOrNull(providerTimeoutMs) { provider.search(query) }
                ?: throw SubtitleProviderException(SubtitleProviderFailure.NETWORK))
                .asSequence()
                .filter { it.provider == provider.id && it.id.isNotBlank() }
                .map { it.copy(language = normalizeSubtitleLanguage(it.language)) }
                .filter { candidate -> query.matches(candidate) }
                .distinctBy { it.id }
                .take(MAX_RESULTS_PER_PROVIDER)
                .toList()
            SubtitleProviderResult(provider.id, candidates)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: SubtitleProviderException) {
            SubtitleProviderResult(provider.id, failure = failed.reason, retryAfterSeconds = failed.retryAfterSeconds)
        } catch (_: Exception) {
            // Never expose raw exception messages, HTTP URLs, or authentication headers in UI.
            SubtitleProviderResult(provider.id, failure = SubtitleProviderFailure.NETWORK)
        }
        send(outcome)
    }

    /** Download into bytes first. Platform players consume a local file, never the provider's URL or credentials. */
    suspend fun download(candidate: SubtitleCandidate): SubtitleAsset {
        val provider = providers.firstOrNull { it.id == candidate.provider }
            ?: throw SubtitleProviderException(SubtitleProviderFailure.AUTHENTICATION)
        return try {
            withTimeoutOrNull(providerTimeoutMs) {
                validateOnlineSubtitleAsset(provider.download(candidate))
            } ?: throw SubtitleProviderException(SubtitleProviderFailure.NETWORK)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: SubtitleProviderException) {
            throw failed
        } catch (_: Exception) {
            throw SubtitleProviderException(SubtitleProviderFailure.NETWORK)
        }
    }

    companion object {
        const val MAX_RESULTS_PER_PROVIDER = 100
    }
}

private fun SubtitleSearchQuery.validated(): SubtitleSearchQuery {
    require(title.isNotBlank() && title.length <= 300)
    require(imdbId == null || imdbId.matches(Regex("tt[0-9]{5,12}")))
    require(tmdbId == null || tmdbId > 0L)
    require(year == null || year in 1870..2200)
    require(kind != SubtitleMediaKind.SERIES || season != null && season >= 0 && episode != null && episode >= 0)
    return copy(
        title = title.trim(),
        season = season.takeIf { kind == SubtitleMediaKind.SERIES },
        episode = episode.takeIf { kind == SubtitleMediaKind.SERIES },
        languages = languages.mapNotNull(::normalizeSubtitleLanguage).distinct().take(12),
    )
}

private fun SubtitleSearchQuery.matches(candidate: SubtitleCandidate): Boolean {
    if (kind == SubtitleMediaKind.SERIES) {
        if (candidate.season != null && candidate.season != season) return false
        if (candidate.episode != null && candidate.episode != episode) return false
    }
    val language = candidate.language ?: return true // unknown, for explicit user review
    return languages.isEmpty() || language in languages ||
        ("zh" in languages && language in listOf("zh-Hans", "zh-Hant", "zh+en")) ||
        (language == "zh" && languages.any { it == "zh-Hans" || it == "zh-Hant" }) ||
        (language == "zh+en" && languages.any { it == "en" || it.startsWith("zh") })
}

/** Only validated, plain text subtitle formats enter the platform's controlled cache. */
fun validateOnlineSubtitleAsset(asset: SubtitleAsset): SubtitleAsset {
    if (asset.bytes.isEmpty()) throw SubtitleProviderException(SubtitleProviderFailure.INVALID_RESPONSE)
    if (asset.bytes.size > MAX_ONLINE_SUBTITLE_BYTES) throw SubtitleProviderException(SubtitleProviderFailure.OVERSIZE)
    val bytes = asset.bytes
    // BOM-labelled UTF-16 arrives often in Subtitle languages; convert to UTF-8. Other legacy encodings
    // must be decoded explicitly in a later stage, never treated as successful replacement characters.
    val text = try {
        if (bytes.size >= 2 && (
                bytes[0] == 0xff.toByte() && bytes[1] == 0xfe.toByte() ||
                    bytes[0] == 0xfe.toByte() && bytes[1] == 0xff.toByte()
                )
        ) {
            if (bytes.size % 2 != 0) throw IllegalArgumentException()
            val littleEndian = bytes[0] == 0xff.toByte()
            buildString((bytes.size - 2) / 2) {
                for (i in 2 until bytes.size step 2) {
                    val first = bytes[i].toInt() and 255
                    val second = bytes[i + 1].toInt() and 255
                    append((if (littleEndian) first or (second shl 8) else (first shl 8) or second).toChar())
                }
            }
        } else {
            bytes.decodeToString(throwOnInvalidSequence = true).removePrefix("\uFEFF")
        }
    } catch (_: Exception) {
        throw SubtitleProviderException(SubtitleProviderFailure.UNSUPPORTED)
    }
    if ('\u0000' in text) throw SubtitleProviderException(SubtitleProviderFailure.UNSUPPORTED)
    val normalized = try {
        text.encodeToByteArray(throwOnInvalidSequence = true)
    } catch (_: Exception) {
        throw SubtitleProviderException(SubtitleProviderFailure.UNSUPPORTED)
    }
    if (normalized.size > MAX_ONLINE_SUBTITLE_BYTES) throw SubtitleProviderException(SubtitleProviderFailure.OVERSIZE)
    val isVtt = text.lineSequence().firstOrNull()?.let {
        it == "WEBVTT" || it.startsWith("WEBVTT ") || it.startsWith("WEBVTT\\t")
    } == true
    val extension = when {
        isVtt && hasTimedCue(text, true) -> "vtt"
        !isVtt && hasTimedCue(text, false) -> "srt"
        else -> throw SubtitleProviderException(SubtitleProviderFailure.UNSUPPORTED)
    }
    val label = asset.fileName.substringAfterLast('/').substringAfterLast('\\')
        .substringBeforeLast('.')
        .map { ch -> if (ch.isLetterOrDigit() || ch in " ._()-") ch else '_' }
        .joinToString("").trim().trim('.').take(100).trim().ifBlank { "Subtitle" }
    return SubtitleAsset("$label.$extension", normalized)
}

/** Content-addressed, filesystem-safe cache key; never includes provider IDs, signed URLs, or credentials. */
fun subtitleAssetCacheKey(asset: SubtitleAsset): String {
    val hex = "0123456789abcdef"
    return buildString(64) {
        for (value in SHA256().digest(asset.bytes)) {
            val byte = value.toInt() and 255
            append(hex[byte shr 4])
            append(hex[byte and 15])
        }
    }
}

const val MAX_ONLINE_SUBTITLE_BYTES = 8 * 1024 * 1024
private val srtTimeline = Regex("""^([0-9]{1,6}:[0-9]{2}:[0-9]{2},[0-9]{3})[ \t]+-->[ \t]+([0-9]{1,6}:[0-9]{2}:[0-9]{2},[0-9]{3})[ \t]*$""")
private val vttTimeline = Regex("""^((?:[0-9]{1,6}:)?[0-9]{2}:[0-9]{2}\.[0-9]{3})[ \t]+-->[ \t]+((?:[0-9]{1,6}:)?[0-9]{2}:[0-9]{2}\.[0-9]{3})(?:[ \t]+[^\r\n]+)?$""")

/** Require at least one real, nonempty cue. This is format validation, not a complete subtitle parser. */
private fun hasTimedCue(text: String, vtt: Boolean): Boolean {
    val timeline = if (vtt) vttTimeline else srtTimeline
    var preceding = ""
    var timed = false
    var inVttMetadataBlock = false
    for (line in text.lineSequence()) {
        val current = line.trim()
        if (current.isEmpty()) {
            timed = false
            inVttMetadataBlock = false
        } else if (vtt && (current == "NOTE" || current.startsWith("NOTE ") || current == "STYLE" || current == "REGION")) {
            inVttMetadataBlock = true
            timed = false
        } else if (!inVttMetadataBlock) {
            val match = timeline.matchEntire(current)
            if (match != null) {
                val start = cueTimestampMillis(match.groupValues[1])
                val end = cueTimestampMillis(match.groupValues[2])
                timed = (vtt || preceding.matches(Regex("[0-9]+"))) && start != null && end != null && end > start
            } else if (timed && "-->" !in current) {
                return true
            } else {
                timed = false
            }
        }
        preceding = current
    }
    return false
}

private fun cueTimestampMillis(value: String): Long? {
    val fields = value.replace(',', '.').split(':')
    if (fields.size !in 2..3) return null
    val hours = if (fields.size == 3) fields[0].toLongOrNull() ?: return null else 0L
    val minutes = fields[fields.size - 2].toLongOrNull() ?: return null
    val secondsAndMs = fields.last().split('.')
    if (secondsAndMs.size != 2) return null
    val seconds = secondsAndMs[0].toLongOrNull() ?: return null
    val ms = secondsAndMs[1].toLongOrNull() ?: return null
    if (minutes !in 0..59 || seconds !in 0..59 || ms !in 0..999) return null
    return ((hours * 60 + minutes) * 60 + seconds) * 1000 + ms
}
