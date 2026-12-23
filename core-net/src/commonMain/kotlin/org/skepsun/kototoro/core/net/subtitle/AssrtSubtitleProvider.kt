package org.skepsun.kototoro.core.net.subtitle

import io.ktor.client.HttpClient
import io.ktor.http.Url

/** ASSRT's supported API. Display attribution linking to https://assrt.net alongside this provider. */
public class AssrtSubtitleProvider(client: HttpClient, private val token: String) : SubtitleProvider {
    override val id: SubtitleProviderId = SubtitleProviderId.ASSRT
    private val transport = ProviderHttp(client)

    override suspend fun search(query: SubtitleSearchQuery): List<SubtitleCandidate> {
        val searchText = buildString {
            append(query.title.trim())
            if (query.kind == SubtitleMediaKind.SERIES) {
                val season = query.season?.takeIf { it >= 0 }
                season?.let { append(" S").append(it.toString().padStart(2, '0')) }
                query.episode?.takeIf { it >= 0 }?.let {
                    if (season == null) append(' ')
                    append("E").append(it.toString().padStart(2, '0'))
                }
            } else if (length < 3) {
                query.year?.takeIf { it > 0 }?.let { append(" ").append(it) }
            }
        }
        if (searchText.length < 3 || query.title.isBlank()) subtitleFailure(SubtitleProviderFailure.UNSUPPORTED)
        val rows = request("search", mapOf("q" to searchText, "cnt" to "15", "filelist" to "1"))
        return rows.flatMap { row ->
            val subtitleId = row.string("id")?.toLongOrNull()?.takeIf { it > 0 } ?: return@flatMap emptyList()
            val release = row.string("videoname")
            val parentLanguage = assrtLanguage(row["lang"].obj())
            val format = subtitleFormat(row.string("subtype"))
            val title = row.string("native_name") ?: query.title
            val machineTranslated = row.flag("vote_machine_translate")
                ?: row.count("vote_machine_translate")?.let { it > 0 }
            val allFiles = row["filelist"].array().orEmpty().subtitleObjects()
            if (allFiles.isEmpty()) {
                if (format == null) return@flatMap emptyList()
                val episode = subtitleEpisode(release ?: title)
                if (conflicts(query.season, episode.season) || conflicts(query.episode, episode.episode)) {
                    return@flatMap emptyList()
                }
                return@flatMap listOf(
                    SubtitleCandidate(
                        provider = id,
                        id = subtitleId.toString(),
                        title = title,
                        language = parentLanguage,
                        release = release,
                        format = format,
                        season = episode.season,
                        episode = episode.episode,
                        machineTranslated = machineTranslated,
                        downloadCount = row.count("down_count"),
                    )
                )
            }
            allFiles.mapIndexedNotNull { index, file ->
                val rawName = file.string("f")?.takeIf { it.length <= 1024 } ?: return@mapIndexedNotNull null
                val fileName = subtitleFileName(rawName)
                val extension = subtitleExtension(fileName) ?: return@mapIndexedNotNull null
                val episode = subtitleEpisode(rawName)
                if (conflicts(query.season, episode.season) || conflicts(query.episode, episode.episode)) {
                    return@mapIndexedNotNull null
                }
                SubtitleCandidate(
                    provider = id,
                    id = "$subtitleId:$index",
                    title = title,
                    language = subtitleLanguageFromName(rawName) ?: parentLanguage.takeIf { allFiles.size == 1 },
                    release = release,
                    format = extension,
                    fileName = fileName,
                    season = episode.season,
                    episode = episode.episode,
                    machineTranslated = machineTranslated,
                    downloadCount = row.count("down_count"),
                    downloadHandle = rawName,
                )
            }
        }.distinctBy(SubtitleCandidate::id)
    }

    override suspend fun download(candidate: SubtitleCandidate): SubtitleAsset {
        requireCandidateProvider(candidate, id)
        val itemId = candidate.id.substringBefore(':').toLongOrNull()?.takeIf { it > 0 }
            ?: subtitleFailure(SubtitleProviderFailure.INVALID_RESPONSE)
        val detail = request("detail", mapOf("id" to itemId.toString())).singleOrNull {
            it.string("id")?.toLongOrNull() == itemId
        } ?: subtitleFailure(SubtitleProviderFailure.NOT_FOUND)
        val fileList = detail["filelist"].array().orEmpty().subtitleObjects()
        val supportedFiles = fileList.filter { subtitleExtension(subtitleFileName(it.string("f"))) != null }
        if (fileList.isNotEmpty()) {
            val picked = if (candidate.downloadHandle != null) {
                supportedFiles.singleOrNull { it.string("f") == candidate.downloadHandle }
                    ?: subtitleFailure(SubtitleProviderFailure.NOT_FOUND)
            } else {
                supportedFiles.singleOrNull() ?: subtitleFailure(SubtitleProviderFailure.UNSUPPORTED)
            }
            val fileName = subtitleFileName(picked.string("f")) ?: subtitleFailure(SubtitleProviderFailure.INVALID_RESPONSE)
            val url = picked.string("url") ?: subtitleFailure(SubtitleProviderFailure.INVALID_RESPONSE)
            return transport.file(assrtFileUrl(url), fileName) { it.isUnderSubtitleDomain("assrt.net") }
        }
        if (candidate.downloadHandle != null) subtitleFailure(SubtitleProviderFailure.NOT_FOUND)
        val fileName = subtitleFileName(detail.string("filename")) ?: subtitleFailure(SubtitleProviderFailure.INVALID_RESPONSE)
        if (subtitleExtension(fileName) == null) subtitleFailure(SubtitleProviderFailure.UNSUPPORTED)
        val url = detail.string("url") ?: subtitleFailure(SubtitleProviderFailure.INVALID_RESPONSE)
        return transport.file(assrtFileUrl(url), fileName) { it.isUnderSubtitleDomain("assrt.net") }
    }

    private suspend fun request(path: String, arguments: Map<String, String>) =
        transport.json(
            subtitleQueryUrl("$BASE/$path", arguments),
            mapOf("Accept" to "application/json", "Authorization" to "Bearer ${requireSubtitleKey(token)}"),
            apiError = { result ->
                when (result.count("status")) {
                    0 -> null
                    1, 20001 -> SubtitleProviderFailure.AUTHENTICATION
                    101 -> SubtitleProviderFailure.UNSUPPORTED
                    20900 -> SubtitleProviderFailure.NOT_FOUND
                    30900 -> SubtitleProviderFailure.RATE_LIMIT
                    in 30000..39999 -> SubtitleProviderFailure.NETWORK
                    else -> SubtitleProviderFailure.INVALID_RESPONSE
                }
            },
        )["sub"].obj()?.get("subs").array()?.subtitleObjects()
            ?: subtitleFailure(SubtitleProviderFailure.INVALID_RESPONSE)

    // The API sometimes emits legacy HTTP links. Never downgrade a request; an HTTPS link on the
    // official file origin is the only acceptable transport.
    private fun assrtFileUrl(raw: String): Url {
        val https = if (raw.startsWith("http://file0.assrt.net/", ignoreCase = true)) {
            "https://" + raw.substringAfter("://")
        } else raw
        return subtitleUrl(https).takeIf { it.isUnderSubtitleDomain("assrt.net") }
            ?: subtitleFailure(SubtitleProviderFailure.INVALID_RESPONSE)
    }

    private companion object {
        const val BASE = "https://api.assrt.net/v1/sub"
    }
}

private fun assrtLanguage(lang: kotlinx.serialization.json.JsonObject?): String? {
    val flags = lang?.get("langlist").obj()
    val description = lang?.string("desc").orEmpty()
    val simplified = flags?.flag("langchs") == true || '简' in description || '簡' in description
    val traditional = flags?.flag("langcht") == true || '繁' in description
    val english = flags?.flag("langeng") == true || '英' in description
    val bilingual = flags?.flag("langdou") == true || "双语" in description || "雙語" in description
    return when {
        (simplified || traditional) && english && bilingual -> "zh+en"
        simplified && traditional -> "zh"
        simplified -> "zh-Hans"
        traditional -> "zh-Hant"
        english -> "en"
        flags?.flag("langjpn") == true || '日' in description -> "ja"
        flags?.flag("langkor") == true || '韩' in description || '韓' in description -> "ko"
        else -> normalizeSubtitleLanguage(description)
    }
}

private val zhHansName = Regex("""(?i)(?:[.\[(_ -])(?:chs|zh[-_.]?(?:cn|hans))(?:[.\])_ -]|$)|简[体中]|簡體""")
private val zhHantName = Regex("""(?i)(?:[.\[(_ -])(?:cht|zh[-_.]?(?:tw|hant))(?:[.\])_ -]|$)|繁[体體中]""")
private val englishName = Regex("""(?i)(?:[.\[(_ -])(?:eng?|english)(?:[.\])_ -]|$)""")

private fun subtitleLanguageFromName(name: String): String? = when {
    englishName.containsMatchIn(name) && (zhHansName.containsMatchIn(name) || zhHantName.containsMatchIn(name)) -> "zh+en"
    "中英双语" in name || "中英雙語" in name -> "zh+en"
    zhHansName.containsMatchIn(name) -> "zh-Hans"
    zhHantName.containsMatchIn(name) -> "zh-Hant"
    englishName.containsMatchIn(name) -> "en"
    else -> null
}

internal data class SubtitleEpisode(val season: Int? = null, val episode: Int? = null)

private val seasonEpisode = Regex("""(?i)(?<![a-z0-9])s(\d{1,2})[. _-]*e(\d{1,4})(?!\d)""")
private val onlyEpisode = Regex("""(?i)(?:\bep?[. _-]*(\d{1,4})(?!\d)|第\s*(\d{1,4})\s*[集話话])""")

internal fun subtitleEpisode(name: String): SubtitleEpisode {
    val explicit = seasonEpisode.find(name)
    if (explicit != null) return SubtitleEpisode(explicit.groupValues[1].toInt(), explicit.groupValues[2].toInt())
    val episode = onlyEpisode.find(name)
    return SubtitleEpisode(episode = episode?.groupValues?.drop(1)?.firstNotNullOfOrNull(String::toIntOrNull))
}
