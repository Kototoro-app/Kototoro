package org.skepsun.kototoro.tracking.discovery

import io.ktor.client.HttpClient
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.*

enum class TrackingEntityKind { CHARACTER, PERSON }

data class TrackingEntityExternalWork(val id: Long, val title: String, val role: String?, val url: String)

data class TrackingEntityProfile(
    val identity: TrackingPerson,
    val aliases: List<String>,
    val biography: String?,
    val people: List<TrackingPerson>,
    val works: List<TrackingRelated>,
    val incomplete: Boolean = false,
    val externalWorks: List<TrackingEntityExternalWork> = emptyList(),
)

internal class TrackingEntityProfileApi(
    private val client: HttpClient,
    private val catalog: (PublicTrackingSite, JsonObject, String) -> TrackingMetadata,
    private val bangumiBaseUrl: String,
) {
    private val additional = TrackingEntityPublicProviders(client, catalog)

    suspend fun load(site: PublicTrackingSite, kind: TrackingEntityKind, remoteId: Long): TrackingEntityProfile? {
        require(remoteId > 0)
        if (site == PublicTrackingSite.MANGAUPDATES) {
            return if (kind == TrackingEntityKind.PERSON) additional.mangaUpdatesAuthor(remoteId) else null
        }
        if (remoteId > Int.MAX_VALUE) return null
        val id = remoteId.toInt()
        return when (site) {
            PublicTrackingSite.ANILIST -> anilist(kind, id)
            PublicTrackingSite.BANGUMI -> bangumi(kind, id)
            PublicTrackingSite.SHIKIMORI -> additional.shikimori(kind, id)
            PublicTrackingSite.MAL -> additional.mal(kind, id)
            PublicTrackingSite.KITSU -> additional.kitsu(kind, id)
            else -> null
        }
    }

    suspend fun rails(site: PublicTrackingSite, id: Long, mediaKind: String): TrackingEntityRails = when (site) {
        PublicTrackingSite.MAL -> additional.malRails(id, mediaKind)
        PublicTrackingSite.KITSU -> additional.kitsuRails(id, mediaKind)
        PublicTrackingSite.MANGAUPDATES -> additional.mangaUpdatesRails(id)
        else -> TrackingEntityRails(emptyList(), emptyList())
    }

    private suspend fun anilist(kind: TrackingEntityKind, id: Int): TrackingEntityProfile {
        val root = if (kind == TrackingEntityKind.CHARACTER) "Character" else "Staff"
        val credits = if (kind == TrackingEntityKind.CHARACTER) {
            """media(perPage: $LIMIT) { edges { characterRole node { $MEDIA }
                voiceActors(language: JAPANESE) { $IDENTITY } } }"""
        } else {
            """characters(perPage: $LIMIT) { nodes { $IDENTITY } }
                staffMedia(perPage: $LIMIT) { edges { staffRole node { $MEDIA } } }"""
        }
        val result = client.post("https://graphql.anilist.co") {
            expectSuccess = true
            jsonBody(buildJsonObject {
                put("query", "query { $root(id: $id) { $IDENTITY description(asHtml: false) $credits } }")
            })
        }.bodyAsText().let(Json::parseToJsonElement).jsonObject
        val node = result.entityObject("data")?.entityObject(root) ?: error("Entity unavailable")
        val identity = anilistPerson(node, kind)?.takeIf { it.id == id.toString() } ?: error("Invalid profile identity")
        val name = node.entityObject("name")
        val edges = node.entityObject(if (kind == TrackingEntityKind.CHARACTER) "media" else "staffMedia")
            ?.entityObjects("edges").orEmpty()
        val related = if (kind == TrackingEntityKind.CHARACTER) {
            edges.flatMap { it.entityObjects("voiceActors") }.mapNotNull { anilistPerson(it, TrackingEntityKind.PERSON) }
        } else {
            node.entityObject("characters")?.entityObjects("nodes").orEmpty()
                .mapNotNull { anilistPerson(it, TrackingEntityKind.CHARACTER) }
        }
        val works = edges.mapNotNull { edge ->
            val media = edge.entityObject("node") ?: return@mapNotNull null
            val mediaKind = when (media.entityText("type")) {
                "ANIME" -> "VIDEO"
                "MANGA" -> if (media.entityText("format") == "NOVEL") "NOVEL" else "MANGA"
                else -> return@mapNotNull null
            }
            if (media.entityId() == null || media.entityObject("title") == null) return@mapNotNull null
            TrackingRelated(catalog(PublicTrackingSite.ANILIST, media, mediaKind),
                edge.entityText("characterRole") ?: edge.entityText("staffRole").orEmpty())
        }
        return TrackingEntityProfile(
            identity,
            (listOfNotNull(name?.entityText("native")) + name?.entityStrings("alternative").orEmpty())
                .filter { it != identity.name }.distinct().take(8),
            cleanTrackingDescription(node.entityText("description")?.replace(Regex("(?s)~!.*?(?:!~|$)"), "…")),
            related.distinctBy { it.id }.take(LIMIT),
            works.distinctBy { it.item.mediaKind to it.item.remoteId }.take(LIMIT),
            result.entityObjects("errors").isNotEmpty(),
        )
    }

    private suspend fun bangumi(kind: TrackingEntityKind, id: Int): TrackingEntityProfile = coroutineScope {
        val isCharacter = kind == TrackingEntityKind.CHARACTER
        val url = bangumiBaseUrl.trimEnd('/') + "/v0/" + (if (isCharacter) "characters" else "persons") + "/$id"
        val identityFetch = async { fetch(url).jsonObject }
        val worksFetch = async { optionalList("$url/subjects") }
        val peopleFetch = async { optionalList("$url/" + if (isCharacter) "persons" else "characters") }
        val node = identityFetch.await()
        val identity = bangumiPerson(node, kind)?.takeIf { it.id == id.toString() } ?: error("Invalid profile identity")
        val works = worksFetch.await()
        val people = peopleFetch.await()
        TrackingEntityProfile(
            identity,
            node.entityObjects("infobox").firstOrNull { it.entityText("key") == "别名" }
                ?.let { entry ->
                    listOfNotNull(entry.entityText("value")) + entry.entityObjects("value").mapNotNull { it.entityText("v") }
                }.orEmpty().filter { it != identity.name }.distinct().take(8),
            cleanTrackingDescription(node.entityText("summary")),
            people.orEmpty().mapNotNull { bangumiPerson(it, if (isCharacter) TrackingEntityKind.PERSON else TrackingEntityKind.CHARACTER) }
                .distinctBy { it.id }.take(LIMIT),
            works.orEmpty().mapNotNull { work ->
                val workId = work.entityId() ?: return@mapNotNull null
                val mediaKind = when (work.entityText("type")) {
                    "1" -> "MANGA"
                    "2", "6" -> "VIDEO"
                    else -> return@mapNotNull null
                }
                val title = work.entityText("name") ?: work.entityText("name_cn") ?: return@mapNotNull null
                // The endpoint exposes books, but doesn't distinguish manga from novels. Use the source-work
                // catalog item only for identified screen media; don't manufacture a manga route for every book.
                if (mediaKind == "MANGA") return@mapNotNull null
                val canonical = buildJsonObject {
                    work.forEach { (key, value) -> put(key, value) }
                    put("id", workId)
                    put("name", title)
                    work.entityText("image")?.let { image -> putJsonObject("images") { put("large", image) } }
                }
                TrackingRelated(catalog(PublicTrackingSite.BANGUMI, canonical, mediaKind), work.entityText("staff").orEmpty())
            }.distinctBy { it.item.remoteId }.take(LIMIT),
            works == null || people == null,
            externalWorks = works.orEmpty().mapNotNull { work ->
                // Bangumi doesn't say whether type 1 is manga or novel on this endpoint. Preserve the
                // credit and original-site route without creating a falsely typed catalog destination.
                if (work.entityText("type") in setOf("2", "6")) return@mapNotNull null
                val workId = work.entityId() ?: return@mapNotNull null
                val title = work.entityText("name_cn") ?: work.entityText("name") ?: return@mapNotNull null
                TrackingEntityExternalWork(workId.toLong(), title, work.entityText("staff"), "https://bgm.tv/subject/$workId")
            }.distinctBy { it.id }.take(LIMIT),
        )
    }

    private suspend fun fetch(url: String): JsonElement = client.get(url) { expectSuccess = true }
        .bodyAsText().let(Json::parseToJsonElement)

    private suspend fun optionalList(url: String): List<JsonObject>? = try {
        fetch(url).jsonArray.mapNotNull { it as? JsonObject }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private fun anilistPerson(node: JsonObject, kind: TrackingEntityKind): TrackingPerson? {
        val id = node.entityId() ?: return null
        val name = node.entityObject("name")?.let { it.entityText("full") ?: it.entityText("native") } ?: return null
        val path = if (kind == TrackingEntityKind.CHARACTER) "character" else "staff"
        return TrackingPerson(id.toString(), name, node.entityObject("image")?.entityText("large"),
            "https://anilist.co/$path/$id", null)
    }

    private fun bangumiPerson(node: JsonObject, kind: TrackingEntityKind): TrackingPerson? {
        val id = node.entityId() ?: return null
        val name = node.entityText("name") ?: return null
        val path = if (kind == TrackingEntityKind.CHARACTER) "character" else "person"
        val images = node.entityObject("images")
        return TrackingPerson(id.toString(), name, images?.entityText("large") ?: images?.entityText("medium"),
            "https://bgm.tv/$path/$id", node.entityText("staff"))
    }

    private companion object {
        const val LIMIT = 24
        const val IDENTITY = "id name { full native alternative } image { large }"
        const val MEDIA = "id type format title { romaji english native } coverImage { large } siteUrl seasonYear"
    }
}

private fun JsonObject.entityObject(key: String) = get(key) as? JsonObject
private fun JsonObject.entityText(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty)
private fun JsonObject.entityObjects(key: String) = (get(key) as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
private fun JsonObject.entityStrings(key: String) = (get(key) as? JsonArray).orEmpty().mapNotNull { item ->
    (item as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty)
}
private fun JsonObject.entityId() = entityText("id")?.toIntOrNull()?.takeIf { it > 0 }
