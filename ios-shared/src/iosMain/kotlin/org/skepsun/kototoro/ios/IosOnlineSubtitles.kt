@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package org.skepsun.kototoro.ios

import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import org.skepsun.kototoro.core.net.subtitle.AssrtSubtitleProvider
import org.skepsun.kototoro.core.net.subtitle.OnlineSubtitleService
import org.skepsun.kototoro.core.net.subtitle.OpenSubtitlesProvider
import org.skepsun.kototoro.core.net.subtitle.SubDlSubtitleProvider
import org.skepsun.kototoro.core.net.subtitle.SubtitleCandidate
import org.skepsun.kototoro.core.net.subtitle.SubtitleAsset
import org.skepsun.kototoro.core.net.subtitle.SubtitleProviderFailure
import org.skepsun.kototoro.core.net.subtitle.MAX_ONLINE_SUBTITLE_BYTES
import org.skepsun.kototoro.core.net.subtitle.normalizeSubtitleAsset
import org.skepsun.kototoro.core.net.subtitle.shiftSubtitleAsset
import org.skepsun.kototoro.core.net.subtitle.SubtitleMediaKind
import org.skepsun.kototoro.core.net.subtitle.SubtitleProviderException
import org.skepsun.kototoro.core.net.subtitle.SubtitleProviderResult
import org.skepsun.kototoro.core.net.subtitle.SubtitleSearchQuery
import org.skepsun.kototoro.core.net.subtitle.subtitleAssetCacheKey
import platform.Foundation.HTTPShouldHandleCookies
import platform.Foundation.NSData
import platform.Foundation.create

/** Exposes only display metadata to Swift. The signed/ephemeral download handle never reaches the view. */
class IosOnlineSubtitleCandidate internal constructor(internal val value: SubtitleCandidate) {
    val id: String get() = "${value.provider.name}:${value.id}"
    val provider: String get() = value.provider.name
    val title: String get() = value.title
    val language: String? get() = value.language
    // Avoid the Objective-C NSObject.release selector in the generated Swift interface.
    val releaseLabel: String? get() = value.release
    val format: String? get() = value.format
    val fileName: String? get() = value.fileName
    val episode: Int get() = value.episode ?: -1
    val season: Int get() = value.season ?: -1
    val hearingImpaired: String get() = flag(value.hearingImpaired)
    val machineTranslated: String get() = flag(value.machineTranslated)

    private fun flag(value: Boolean?): String = when (value) {
        true -> "yes"
        false -> "no"
        null -> "unknown"
    }
}

class IosOnlineSubtitleProviderResult internal constructor(value: SubtitleProviderResult) {
    val provider: String = value.provider.name
    val candidates: List<IosOnlineSubtitleCandidate> = value.candidates.map(::IosOnlineSubtitleCandidate)
    val failure: String? = value.failure?.name
    val retryAfterSeconds: Long = value.retryAfterSeconds ?: -1L
}

interface IosOnlineSubtitleProgress {
    fun completed(result: IosOnlineSubtitleProviderResult)
}

class IosOnlineSubtitleFile internal constructor(
    val fileName: String, val bytes: NSData, val cacheKey: String, val originalBytes: NSData,
)

/** Bounded in-memory input; only validated files may be attached or exported. */
class IosRawSubtitle internal constructor(val fileName: String, val bytes: NSData)

/** Validated input suitable for the private offline download cache, not an attached/decoded track. */
class IosOfflineSubtitle internal constructor(val fileName: String, val bytes: NSData)

class IosSubtitleFiles {
    companion object {
        /** The encodings an ENCODING_REQUIRED file can be valid in. */
        private val offlineEncodings = listOf("GB18030", "Big5", "UTF-16LE", "UTF-16BE")

        fun raw(fileName: String, bytes: NSData): IosRawSubtitle? =
            if (bytes.length in 1UL..MAX_ONLINE_SUBTITLE_BYTES.toULong()) IosRawSubtitle(fileName, bytes) else null

        fun normalize(raw: IosRawSubtitle, encoding: String?, languageHint: String?): IosOnlineSubtitleDownload {
            return try {
                val asset = normalizeSubtitleAsset(SubtitleAsset(raw.fileName, nsDataBytes(raw.bytes)), encoding, languageHint)
                IosOnlineSubtitleDownload(makeFile(asset, raw.bytes), null, -1L, null)
            } catch (failure: SubtitleProviderException) {
                IosOnlineSubtitleDownload(null, failure.reason.name, failure.retryAfterSeconds ?: -1L,
                    raw.takeIf { failure.reason == SubtitleProviderFailure.ENCODING_REQUIRED })
            }
        }

        /**
         * Preserve the original bytes for offline playback. ENCODING_REQUIRED is emitted only when
         * the shared normalizer has found a strictly decoded, valid subtitle it must not choose
         * itself: two distinct legacy readings, or UTF-16 without a byte order mark.
         * The explicit passes below obtain a canonical extension only; they never choose playback
         * text. On playback this raw file must still go through normalization and the chooser.
         */
        fun offlineCopy(raw: IosRawSubtitle, languageHint: String?): IosOfflineSubtitle? {
            val asset = SubtitleAsset(raw.fileName, nsDataBytes(raw.bytes))
            val name = try {
                normalizeSubtitleAsset(asset, languageHint = languageHint).fileName
            } catch (failure: SubtitleProviderException) {
                if (failure.reason != SubtitleProviderFailure.ENCODING_REQUIRED) return null
                offlineEncodings.firstNotNullOfOrNull { encoding ->
                    try {
                        normalizeSubtitleAsset(asset, encoding, languageHint).fileName
                    } catch (_: SubtitleProviderException) {
                        null
                    }
                } ?: return null
            }
            return IosOfflineSubtitle(name, raw.bytes)
        }

        fun withOriginal(file: IosOnlineSubtitleFile, originalBytes: NSData): IosOnlineSubtitleFile? =
            if (originalBytes.length in 1UL..MAX_ONLINE_SUBTITLE_BYTES.toULong())
                IosOnlineSubtitleFile(file.fileName, file.bytes, file.cacheKey, originalBytes) else null

        fun shifted(file: IosOnlineSubtitleFile, offsetMillis: Long): IosOnlineSubtitleDownload {
            return try {
                val asset = shiftSubtitleAsset(SubtitleAsset(file.fileName, nsDataBytes(file.bytes)), offsetMillis)
                IosOnlineSubtitleDownload(makeFile(asset, file.originalBytes), null, -1L, null)
            } catch (failure: SubtitleProviderException) {
                IosOnlineSubtitleDownload(null, failure.reason.name, failure.retryAfterSeconds ?: -1L, null)
            }
        }

        internal fun data(bytes: ByteArray): NSData = bytes.usePinned {
            NSData.create(bytes = it.addressOf(0), length = bytes.size.toULong())
        }
        private fun makeFile(asset: SubtitleAsset, original: NSData) =
            IosOnlineSubtitleFile(asset.fileName, data(asset.bytes), subtitleAssetCacheKey(asset), original)
    }
}

class IosOnlineSubtitleDownload internal constructor(
    val file: IosOnlineSubtitleFile?,
    val failure: String?,
    val retryAfterSeconds: Long,
    val raw: IosRawSubtitle? = null,
)

/** A per-operation, dedicated client. Never pass video/extension request headers or cookies into this service. */
class IosOnlineSubtitles(
    openSubtitlesKey: String,
    openSubtitlesAccessToken: String,
    assrtToken: String,
    subDlKey: String,
    userAgent: String,
) {
    private val client = HttpClient(Darwin) {
        followRedirects = false
        expectSuccess = false
        engine {
            configureSession { HTTPShouldSetCookies = false }
            configureRequest { HTTPShouldHandleCookies = false }
        }
    }
    private val service = OnlineSubtitleService(buildList {
        if (openSubtitlesKey.isNotBlank()) {
            add(OpenSubtitlesProvider(
                client = client,
                apiKey = openSubtitlesKey,
                userAgent = userAgent,
                accessToken = openSubtitlesAccessToken.takeIf(String::isNotBlank),
            ))
        }
        if (assrtToken.isNotBlank()) add(AssrtSubtitleProvider(client = client, token = assrtToken))
        if (subDlKey.isNotBlank()) add(SubDlSubtitleProvider(client = client, apiKey = subDlKey))
    })

    /** Explicit season/episode numbers (negative means absent), not a guessed season 1. */
    @Throws(Exception::class)
    suspend fun search(
        title: String,
        movie: Boolean,
        year: Int,
        imdbId: String,
        tmdbId: Long,
        season: Int,
        episode: Int,
        languages: List<String>,
        progress: IosOnlineSubtitleProgress,
        cancellation: IosCancellation,
    ): List<IosOnlineSubtitleProviderResult> = withCancellation(cancellation) {
        val query = SubtitleSearchQuery(
            title = title,
            kind = if (movie) SubtitleMediaKind.MOVIE else SubtitleMediaKind.SERIES,
            year = year.takeIf { it > 0 },
            imdbId = imdbId.takeIf(String::isNotBlank),
            tmdbId = tmdbId.takeIf { it > 0 },
            season = season.takeIf { it >= 0 },
            episode = episode.takeIf { it >= 0 },
            languages = languages,
        )
        val results = mutableListOf<IosOnlineSubtitleProviderResult>()
        service.search(query).collect { value ->
            val result = IosOnlineSubtitleProviderResult(value)
            results += result
            progress.completed(result)
        }
        results
    }

    @Throws(Exception::class)
    suspend fun download(
        candidate: IosOnlineSubtitleCandidate,
        cancellation: IosCancellation,
    ): IosOnlineSubtitleDownload = withCancellation(cancellation) {
        try {
            val asset = service.downloadRaw(candidate.value)
            if (asset.bytes.isEmpty()) throw SubtitleProviderException(SubtitleProviderFailure.INVALID_RESPONSE)
            val raw = IosRawSubtitle(asset.fileName, IosSubtitleFiles.data(asset.bytes))
            IosSubtitleFiles.normalize(raw, null, candidate.language)
        } catch (failure: SubtitleProviderException) {
            IosOnlineSubtitleDownload(null, failure.reason.name, failure.retryAfterSeconds ?: -1L)
        }
    }

    fun close() = client.close()

    companion object {
        /** Tracking IDs pack the TV bit into the least significant bit; the external API needs the raw ID. */
        fun tmdbIdForBinding(encodedId: String, remoteType: String): String? {
            val packed = encodedId.toLongOrNull()?.takeIf { it > 1 } ?: return null
            val isTv = when (remoteType) {
                "tv" -> true
                "movie" -> false
                else -> return null
            }
            if ((packed and 1L == 1L) != isTv) return null
            return (packed shr 1).toString()
        }
    }

    private suspend fun <T> withCancellation(cancellation: IosCancellation, block: suspend () -> T): T = coroutineScope {
        val work = async { block() }
        val watcher = launch { cancellation.signal.await(); work.cancel() }
        try {
            work.await()
        } finally {
            watcher.cancel()
        }
    }
}
