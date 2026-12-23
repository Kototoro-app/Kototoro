package org.skepsun.kototoro.core.net.subtitle

import io.ktor.client.HttpClient
import io.ktor.http.Url
import kotlinx.serialization.json.JsonObject

/** SubDL's documented v2 API, with one user's API key per instance. */
public class SubDlSubtitleProvider(client: HttpClient, private val apiKey: String) : SubtitleProvider {
    override val id: SubtitleProviderId = SubtitleProviderId.SUBDL
    private val transport = ProviderHttp(client)

    override suspend fun search(query: SubtitleSearchQuery): List<SubtitleCandidate> {
        val series = query.kind == SubtitleMediaKind.SERIES
        val imdbId = query.imdbId?.lowercase()?.takeIf { it.matches(Regex("tt[0-9]{1,12}")) }
        val tmdbId = query.tmdbId?.takeIf { it > 0 }
        val arguments = buildMap {
            when {
                imdbId != null -> put("imdb_id", imdbId)
                tmdbId != null -> put("tmdb_id", tmdbId.toString())
                else -> {
                    val title = query.title.trim()
                    if (title.isEmpty()) subtitleFailure(SubtitleProviderFailure.UNSUPPORTED)
                    put("film_name", title)
                }
            }
            put("type", if (series) "tv" else "movie")
            if (series) {
                query.season?.takeIf { it >= 0 }?.let { put("season", it.toString()) }
                query.episode?.takeIf { it >= 0 }?.let { put("episode", it.toString()) }
            }
            query.languages.flatMap(::subDlLanguages).distinct().sorted().takeIf { it.isNotEmpty() }
                ?.let { put("languages", it.joinToString(",")) }
            put("unpack", "1")
        }
        val result = transport.json(
            subtitleQueryUrl("$BASE/subtitles/search", arguments),
            mapOf("Accept" to "application/json", "Authorization" to "Bearer ${requireSubtitleKey(apiKey)}"),
            apiError = ::subDlError,
        )
        val rows = result["subtitles"].array() ?: subtitleFailure(SubtitleProviderFailure.INVALID_RESPONSE)
        // Title metadata is separate from the flat subtitle list; there is no documented
        // per-subtitle link to one of several returned titles. Only use a single unambiguous title.
        val matchedTitle = result["results"].array()?.singleOrNull().obj()
        val actualType = matchedTitle?.string("type")?.lowercase()
        val actualImdb = matchedTitle?.string("imdb_id").subtitleImdbNumber()
        val actualTmdb = matchedTitle?.string("tmdb_id")?.toLongOrNull()?.takeIf { it > 0 }
        if (actualType in setOf("tv", "movie") && actualType != (if (series) "tv" else "movie") ||
            conflictingSubtitleId(imdbId.subtitleImdbNumber(), actualImdb) || conflictingSubtitleId(tmdbId, actualTmdb)
        ) return emptyList()
        return rows.subtitleObjects().flatMap { row ->
            val itemId = row.string("n_id")?.takeIf(::isSubDlId) ?: return@flatMap emptyList()
            val unpacked = row["unpack_files"].array().orEmpty().subtitleObjects()
            // The documented format=file endpoint otherwise returns the FIRST file from an
            // arbitrary pack; do not request it when the file was not explicitly identified.
            if (unpacked.isEmpty()) return@flatMap emptyList()
            val parentLanguage = normalizeSubtitleLanguage(row.string("language") ?: row.string("lang"))
            val parentRelease = row.string("release_name")
            val parentSeason = row.count("season")
            val title = row.string("film_name") ?: query.title
            unpacked.mapNotNull { file ->
                val fileId = file.string("file_n_id")?.takeIf(::isSubDlId) ?: return@mapNotNull null
                val fname = subtitleFileName(file.string("name") ?: file.string("file_name"))
                    ?: return@mapNotNull null
                val extension = supportedSubDlFormat(fname, file.string("format"))
                    ?: return@mapNotNull null
                val url = file.string("url")?.takeIf { it.length <= 4096 } ?: return@mapNotNull null
                if (runCatching { subDlDownloadUrl(url) }.isFailure) return@mapNotNull null
                val fileEpisode = subtitleEpisode(fname)
                val season = file.count("season") ?: fileEpisode.season ?: parentSeason
                val episode = file.count("episode") ?: fileEpisode.episode
                if (series && (conflicts(query.season, season) || conflicts(query.episode, episode))) {
                    return@mapNotNull null
                }
                if (series && query.episode != null && episode == null && unpacked.size > 1) {
                    return@mapNotNull null
                }
                val language = normalizeSubtitleLanguage(file.string("language") ?: file.string("lang"))
                    ?: parentLanguage
                SubtitleCandidate(
                    provider = id,
                    id = "$itemId:$fileId",
                    title = title,
                    language = language,
                    release = file.string("release_name") ?: parentRelease,
                    format = extension,
                    fileName = fname,
                    season = season,
                    episode = episode,
                    hearingImpaired = file.flag("hi") ?: row.flag("hi"),
                    machineTranslated = file.flag("machine_translated") ?: row.flag("machine_translated"),
                    downloadCount = row.count("download_count"),
                    downloadHandle = url,
                )
            }
        }.distinctBy(SubtitleCandidate::id)
    }

    override suspend fun download(candidate: SubtitleCandidate): SubtitleAsset {
        requireCandidateProvider(candidate, id)
        val fileName = subtitleFileName(candidate.fileName) ?: subtitleFailure(SubtitleProviderFailure.INVALID_RESPONSE)
        val extension = supportedSubDlFormat(fileName, candidate.format)
            ?: subtitleFailure(SubtitleProviderFailure.UNSUPPORTED)
        val url = subDlDownloadUrl(candidate.downloadHandle ?: subtitleFailure(SubtitleProviderFailure.INVALID_RESPONSE))
        val safeName = if (subtitleExtension(fileName) == null) "$fileName.$extension" else fileName
        return transport.file(url, safeName, ::isSubDlDownloadHost)
    }

    private companion object {
        const val BASE = "https://api.subdl.com/api/v2"
    }
}

private fun subDlError(result: JsonObject): SubtitleProviderFailure? {
    val error = result["error"].obj()?.string("code") ?: result.string("error")
    return when (error) {
        "quota_exceeded", "rate_limit_exceeded", "rate_limited" -> SubtitleProviderFailure.RATE_LIMIT
        "invalid_api_key", "authentication_required", "unauthorized" -> SubtitleProviderFailure.AUTHENTICATION
        null -> if (result.flag("status") == false) SubtitleProviderFailure.INVALID_RESPONSE else null
        else -> SubtitleProviderFailure.INVALID_RESPONSE
    }
}

private val subDlId = Regex("[A-Za-z0-9_-]{1,100}")
private fun supportedSubDlFormat(name: String, declared: String?): String? =
    if ('.' in name) subtitleExtension(name) else subtitleFormat(declared)

private fun isSubDlId(value: String): Boolean = subDlId.matches(value)
private fun isSubDlDownloadHost(url: Url): Boolean = url.host == "dl.subdl.com" || url.host == "api.subdl.com"

private fun subDlDownloadUrl(raw: String): Url {
    val absolute = if (raw.startsWith("/subtitle/")) "https://dl.subdl.com$raw" else raw
    return subtitleUrl(absolute).takeIf { isSubDlDownloadHost(it) && it.encodedPath.startsWith("/subtitle/") }
        ?: subtitleFailure(SubtitleProviderFailure.INVALID_RESPONSE)
}

private fun subDlLanguages(value: String): List<String> = when (val language = normalizeSubtitleLanguage(value)) {
    "zh" -> listOf("zh-hans", "zh-hant")
    "zh+en" -> listOf("zh-hans", "zh-hant", "en")
    null -> emptyList()
    else -> listOf(language.lowercase())
}
