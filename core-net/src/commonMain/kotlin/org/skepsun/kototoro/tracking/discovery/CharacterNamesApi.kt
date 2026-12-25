package org.skepsun.kototoro.tracking.discovery

import io.ktor.client.HttpClient
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/**
 * A character of a work.
 *
 * @property original the name in the language of the work; some sites put a space between family and given name.
 */
data class CharacterName(
    val original: String,
    val chinese: String? = null,
    val latin: String? = null,
    val russian: String? = null,
)

/** Which work of [site] the characters are read from. */
data class CharacterNamesSource(val site: PublicTrackingSite, val id: Long)

/** Reads the names of the characters of a work from the tracking sites, without an account. */
class CharacterNamesApi(private val client: HttpClient) {
    private val http = TrackingHttp(client, emptyMap())

    /** @param isVideo whether the entry is an anime; sites number anime and manga separately. */
    suspend fun load(
        source: CharacterNamesSource,
        isVideo: Boolean = false,
        bangumiApiUrl: String = BANGUMI_API,
    ): List<CharacterName> {
        val id = source.id
        return when (source.site) {
            PublicTrackingSite.BANGUMI -> bangumi(id, bangumiApiUrl)
            PublicTrackingSite.ANILIST -> aniList(id)
            // Shikimori numbers works like MyAnimeList, whose own character list has no Japanese names.
            PublicTrackingSite.MAL, PublicTrackingSite.SHIKIMORI -> shikimori(id, isVideo)
            PublicTrackingSite.KITSU -> kitsu(id, isVideo)
            PublicTrackingSite.MANGABAKA -> mangaBaka(id)
            else -> emptyList()
        }.distinctBy { it.original }
    }

    private suspend fun bangumi(id: Long, apiUrl: String): List<CharacterName> {
        val api = apiUrl.trimEnd('/')
        if (api == BANGUMI_API) {
            // Lists the Chinese names with the characters; the documented API below needs a request for each one.
            attempt { bangumiList(id) }?.takeIf { it.isNotEmpty() }?.let { return it }
        }
        val characters = bangumiGet("$api/v0/subjects/$id/characters").jsonArray.mapNotNull { it as? JsonObject }
        val limit = Semaphore(PARALLEL_REQUESTS)
        return coroutineScope {
            characters.take(MAX_DETAILS).mapNotNull { character ->
                val name = character.str("name") ?: return@mapNotNull null
                val characterId = character.number("id")
                async {
                    val details = characterId?.let {
                        limit.withPermit { attempt { bangumiGet("$api/v0/characters/$it").jsonObject } }
                    }
                    CharacterName(
                        original = name,
                        chinese = details?.arr("infobox")?.mapNotNull { it as? JsonObject }
                            ?.firstOrNull { it.str("key") == "简体中文名" }?.str("value"),
                    )
                }
            }.awaitAll()
        }
    }

    private suspend fun bangumiList(id: Long): List<CharacterName> {
        val result = mutableListOf<CharacterName>()
        var offset = 0
        while (offset < MAX_CHARACTERS) {
            val page = bangumiGet("https://next.bgm.tv/p1/subjects/$id/characters", offset).jsonObject
            val rows = page.arr("data")
            rows.mapNotNullTo(result) { row ->
                val character = (row as? JsonObject)?.obj("character") ?: return@mapNotNullTo null
                character.str("name")?.let { CharacterName(it, chinese = character.str("nameCN")) }
            }
            offset += rows.size
            if (rows.isEmpty() || offset >= (page.integer("total") ?: 0)) break
        }
        return result
    }

    private suspend fun bangumiGet(url: String, offset: Int? = null): JsonElement =
        client.get(url) {
            expectSuccess = true
            // Bangumi refuses requests that do not name the application.
            header("User-Agent", "Kototoro/1.0 (https://github.com/Kototoro-app/Kototoro)")
            if (offset != null) {
                parameter("limit", PAGE_SIZE)
                parameter("offset", offset)
            }
        }.bodyAsText().let(Json::parseToJsonElement)

    private suspend fun aniList(id: Long): List<CharacterName> {
        val result = mutableListOf<CharacterName>()
        for (page in 1..MAX_CHARACTERS / ANILIST_PAGE_SIZE) {
            val characters = http.anilist(
                "query { Media(id: $id) { characters(page: $page, perPage: $ANILIST_PAGE_SIZE, sort: [ROLE, RELEVANCE]) " +
                    "{ pageInfo { hasNextPage } nodes { name { full native } } } } }",
            ).obj("Media").obj("characters")
            characters.arr("nodes").mapNotNullTo(result) { node ->
                val name = (node as? JsonObject)?.obj("name") ?: return@mapNotNullTo null
                name.str("native")?.let { CharacterName(it, latin = name.str("full")) }
            }
            if (characters.obj("pageInfo").str("hasNextPage") != "true") break
        }
        return result
    }

    private suspend fun shikimori(id: Long, isVideo: Boolean): List<CharacterName> {
        val works = if (isVideo) "animes" else "mangas"
        val query = "{ $works(ids: \"$id\") { characterRoles { character { name russian japanese } } } }"
        val answer = http.post("https://shikimori.io/api/graphql", buildQuery(query)).jsonObject
        val work = answer.obj("data").arr(works).firstOrNull() as? JsonObject ?: return emptyList()
        return work.arr("characterRoles").mapNotNull { role ->
            val character = (role as? JsonObject)?.obj("character") ?: return@mapNotNull null
            character.str("japanese")?.let {
                CharacterName(it, latin = character.str("name"), russian = character.str("russian"))
            }
        }
    }

    /** Kitsu lists characters of few manga, but knows the numbers of the work on other sites. */
    private suspend fun kitsu(id: Long, isVideo: Boolean): List<CharacterName> {
        val kind = if (isVideo) "anime" else "manga"
        val ids = http.get("https://kitsu.io/api/edge/$kind/$id/mappings").jsonObject.arr("data")
            .mapNotNull { (it as? JsonObject)?.obj("attributes") }
            .associate { it.str("externalSite") to it.number("externalId") }
        return fromLinkedSite(ids["myanimelist/$kind"], ids["anilist/$kind"], isVideo)
    }

    private suspend fun mangaBaka(id: Long): List<CharacterName> {
        val answer = http.get("https://api.mangabaka.org/v2/series/$id").jsonObject
        val sources = (answer["data"] as? JsonObject ?: answer).obj("source")
        return fromLinkedSite(sources.obj("my_anime_list").number("id"), sources.obj("anilist").number("id"), false)
    }

    private suspend fun fromLinkedSite(malId: Long?, aniListId: Long?, isVideo: Boolean): List<CharacterName> {
        val names = malId?.let { attempt { shikimori(it, isVideo) } }
        if (!names.isNullOrEmpty()) return names
        return aniListId?.let { aniList(it) }.orEmpty()
    }

    private fun buildQuery(query: String) =
        JsonObject(mapOf("query" to JsonPrimitive(query)))

    private suspend fun <T> attempt(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    companion object {
        const val BANGUMI_API = "https://api.bgm.tv"
        private const val PAGE_SIZE = 100
        private const val ANILIST_PAGE_SIZE = 25
        private const val MAX_CHARACTERS = 200
        private const val MAX_DETAILS = 60
        private const val PARALLEL_REQUESTS = 4

        /** The sites character names can be read from, the ones with Chinese names first. */
        val sites = listOf(
            PublicTrackingSite.BANGUMI,
            PublicTrackingSite.SHIKIMORI,
            PublicTrackingSite.MAL,
            PublicTrackingSite.ANILIST,
            PublicTrackingSite.MANGABAKA,
            PublicTrackingSite.KITSU,
        )
    }
}
