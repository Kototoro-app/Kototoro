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
    suspend fun download(candidate: SubtitleCandidate): SubtitleAsset =
        normalizeSubtitleAsset(downloadRaw(candidate), languageHint = candidate.language)

    /** Bounded transient bytes for an in-memory encoding retry; never attach or cache before validation. */
    suspend fun downloadRaw(candidate: SubtitleCandidate): SubtitleAsset {
        val provider = providers.firstOrNull { it.id == candidate.provider }
            ?: throw SubtitleProviderException(SubtitleProviderFailure.AUTHENTICATION)
        return try {
            withTimeoutOrNull(providerTimeoutMs) {
                provider.download(candidate).also { checkSubtitleAssetSize(it.bytes) }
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
fun validateOnlineSubtitleAsset(asset: SubtitleAsset): SubtitleAsset = normalizeSubtitleAsset(asset)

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
