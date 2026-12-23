package org.skepsun.kototoro.core.net.subtitle

import io.ktor.client.HttpClient

/** OpenSubtitles.com REST v1, not the similarly named Stremio add-on. */
public class OpenSubtitlesProvider(
    client: HttpClient,
    private val apiKey: String,
    private val userAgent: String,
    private val accessToken: String? = null,
) : SubtitleProvider {
    override val id: SubtitleProviderId = SubtitleProviderId.OPENSUBTITLES
    private val transport = ProviderHttp(client)

    override suspend fun search(query: SubtitleSearchQuery): List<SubtitleCandidate> {
        val imdb = query.imdbId.subtitleImdbNumber()
        val tmdb = query.tmdbId?.takeIf { it > 0 }
        val series = query.kind == SubtitleMediaKind.SERIES
        val arguments = buildMap {
            if (series) {
                query.season?.takeIf { it >= 0 }?.let { put("season_number", it.toString()) }
                query.episode?.takeIf { it >= 0 }?.let { put("episode_number", it.toString()) }
            }
            when {
                imdb != null -> put(if (series) "parent_imdb_id" else "imdb_id", imdb.toString())
                tmdb != null -> put(if (series) "parent_tmdb_id" else "tmdb_id", tmdb.toString())
                else -> {
                    val title = query.title.trim().lowercase()
                    if (title.length < 3) subtitleFailure(SubtitleProviderFailure.UNSUPPORTED)
                    put("query", title)
                    query.year?.takeIf { it > 0 }?.let { put("year", it.toString()) }
                }
            }
            put("type", if (series) "episode" else "movie")
            query.languages.flatMap(::openSubtitlesLanguages).distinct().sorted().takeIf { it.isNotEmpty() }
                ?.let { put("languages", it.joinToString(",")) }
            // "include" preserves the ability to show/filter machine subtitles locally.
            put("machine_translated", "include")
        }.toList().sortedBy { it.first }.toMap()
        val result = transport.json(subtitleQueryUrl("$BASE/subtitles", arguments), apiHeaders())
        val rows = result["data"].array() ?: subtitleFailure(SubtitleProviderFailure.INVALID_RESPONSE)
        return rows.subtitleObjects().flatMap { row ->
            val attrs = row["attributes"].obj() ?: return@flatMap emptyList()
            val details = attrs["feature_details"].obj()
            val featureType = details?.string("feature_type")?.lowercase()
            if (featureType != null && featureType != (if (series) "episode" else "movie")) {
                return@flatMap emptyList()
            }
            // Episode IDs identify the episode itself, not the requested series.
            val parent = if (series) "parent_" else ""
            val actualImdb = details?.string("${parent}imdb_id").subtitleImdbNumber()
            val actualTmdb = details?.string("${parent}tmdb_id")?.toLongOrNull()?.takeIf { it > 0 }
            if (conflictingSubtitleId(imdb, actualImdb) || conflictingSubtitleId(tmdb, actualTmdb)) {
                return@flatMap emptyList()
            }
            val season = details?.count("season_number")
            val episode = details?.count("episode_number")
            if (series && (conflicts(query.season, season) || conflicts(query.episode, episode))) {
                return@flatMap emptyList()
            }
            val language = normalizeSubtitleLanguage(attrs.string("language"))
            attrs["files"].array().orEmpty().subtitleObjects().mapNotNull { file ->
                val fileId = file.string("file_id")?.toLongOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null
                val fileName = openSubtitlesSrtName(file.string("file_name"))
                val machine = attrs.flag("machine_translated")
                val ai = attrs.flag("ai_translated")
                SubtitleCandidate(
                    provider = id,
                    id = fileId.toString(),
                    title = details?.string("movie_name") ?: details?.string("title") ?: query.title,
                    language = language,
                    release = attrs.string("release"),
                    format = "srt",
                    fileName = fileName,
                    season = season,
                    episode = episode,
                    hearingImpaired = attrs.flag("hearing_impaired"),
                    machineTranslated = if (machine == true || ai == true) true else machine ?: ai,
                    downloadCount = attrs.count("download_count"),
                )
            }
        }.distinctBy(SubtitleCandidate::id)
    }

    override suspend fun download(candidate: SubtitleCandidate): SubtitleAsset {
        requireCandidateProvider(candidate, id)
        val fileId = candidate.id.toLongOrNull()?.takeIf { it > 0 }
            ?: subtitleFailure(SubtitleProviderFailure.INVALID_RESPONSE)
        val result = transport.json(
            subtitleUrl("$BASE/download"),
            apiHeaders() + ("Content-Type" to "application/json"),
            requestBody = """{"file_id":$fileId,"sub_format":"srt"}""",
            apiError = {
                if (it.string("link") == null && it.count("remaining") == 0) SubtitleProviderFailure.RATE_LIMIT else null
            },
        )
        val url = subtitleUrl(result.string("link") ?: subtitleFailure(SubtitleProviderFailure.INVALID_RESPONSE))
        val fileName = openSubtitlesSrtName(result.string("file_name")) ?: openSubtitlesSrtName(candidate.fileName)
            ?: subtitleFailure(SubtitleProviderFailure.INVALID_RESPONSE)
        return transport.file(url, fileName) {
            it.isUnderSubtitleDomain("opensubtitles.com") || it.isUnderSubtitleDomain("osdb.link")
        }
    }

    private fun apiHeaders(): Map<String, String> = buildMap {
        put("Accept", "application/json")
        put("User-Agent", userAgent)
        put("Api-Key", requireSubtitleKey(apiKey))
        accessToken?.takeIf(String::isNotBlank)?.let { put("Authorization", "Bearer ${requireSubtitleKey(it)}") }
    }

    private companion object {
        const val BASE = "https://api.opensubtitles.com/api/v1"
    }
}

private fun openSubtitlesSrtName(raw: String?): String? = subtitleFileName(raw)?.let { name ->
    val originalExtension = name.substringAfterLast('.', "").lowercase()
    val stem = if (originalExtension in setOf("srt", "vtt", "ass", "ssa", "sub", "sbv")) {
        name.substringBeforeLast('.')
    } else {
        name
    }
    stem.take(251) + ".srt"
}

private fun openSubtitlesLanguages(value: String): List<String> = when (val language = normalizeSubtitleLanguage(value)) {
    "zh" -> listOf("zh-cn", "zh-tw", "ze")
    "zh-Hans" -> listOf("zh-cn")
    "zh-Hant" -> listOf("zh-tw")
    "zh+en" -> listOf("ze")
    "pt-PT" -> listOf("pt-pt")
    null -> emptyList()
    else -> listOf(language.lowercase())
}

internal fun conflicts(expected: Int?, actual: Int?): Boolean =
    expected != null && actual != null && expected != actual
