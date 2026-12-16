package org.skepsun.kototoro.tracking.discovery

import io.ktor.client.HttpClient
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.serialization.json.*

/** Read only fixed catalog endpoints. Relationship URLs are never used as API input. */
internal class TrackingEntityPublicProviders(
    private val client: HttpClient,
    private val catalog: (PublicTrackingSite, JsonObject, String) -> TrackingMetadata,
) {
    suspend fun shikimori(kind: TrackingEntityKind, id: Int): TrackingEntityProfile {
        val isCharacter = kind == TrackingEntityKind.CHARACTER
        val node = json("$SHIKI/api/${if (isCharacter) "characters" else "people"}/$id")
        val identity = shikiPerson(node, kind)?.takeIf { it.id == id.toString() } ?: error("Invalid profile identity")
        fun works(root: JsonObject, role: String) =
            root.rows("animes").mapNotNull { shikiWork(it, "VIDEO", role.ifBlank { it.str("role").orEmpty() }) } +
                root.rows("mangas").mapNotNull { shikiWork(it, "MANGA", role.ifBlank { it.str("role").orEmpty() }) }
        val people: List<TrackingPerson>
        val credits: List<TrackingRelated>
        if (isCharacter) {
            people = node.rows("seyu").mapNotNull { shikiPerson(it, TrackingEntityKind.PERSON) }
            credits = works(node, "")
        } else {
            val voiceRoles = node.rows("roles")
            people = voiceRoles.flatMap { role ->
                role.rows("characters").mapNotNull { shikiPerson(it, TrackingEntityKind.CHARACTER) }
            }
            val staff = node.rows("works").mapNotNull { work ->
                val role = work.str("role").orEmpty()
                (work["anime"] as? JsonObject)?.let { shikiWork(it, "VIDEO", role) }
                    ?: (work["manga"] as? JsonObject)?.let { shikiWork(it, "MANGA", role) }
            }
            credits = staff + voiceRoles.flatMap { role ->
                val names = role.rows("characters").mapNotNull { it.str("name") }.joinToString(" / ")
                works(role, names)
            }
        }
        return TrackingEntityProfile(
            identity,
            listOfNotNull(node.str("name"), node.str("japanese"), node.str("altname"))
                .filter { it != identity.name }.distinct().take(8),
            // Some descriptions have explicit spoiler markup; don't turn hidden HTML into visible text.
            cleanTrackingDescription(node.str("description")?.replace(Regex("(?is)\\[spoiler[^]]*].*?(?:\\[/spoiler]|$)"), "…")),
            people.distinctBy { it.id }.take(ENTITY_LIMIT),
            mergeCredits(credits),
        )
    }

    private fun shikiPerson(node: JsonObject, kind: TrackingEntityKind): TrackingPerson? {
        val id = node.validId() ?: return null
        val name = node.str("russian") ?: node.str("name") ?: return null
        val resource = if (kind == TrackingEntityKind.CHARACTER) "characters" else "people"
        val image = node.obj("image").str("original")?.let {
            if (it.startsWith("/") && !it.startsWith("//")) "$SHIKI$it" else it
        }
        return TrackingPerson(id.toString(), name, image, "$SHIKI/$resource/$id", node.str("job_title"))
    }

    private fun shikiWork(row: JsonObject, kind: String, role: String): TrackingRelated? {
        if (row.validId() == null || row.str("name") == null) return null
        val mediaKind = if (kind == "MANGA" && row.str("kind") in listOf("novel", "light_novel")) "NOVEL" else kind
        val item = catalog(PublicTrackingSite.SHIKIMORI, row, mediaKind)
        val corrected = if (item.mediaKind == "NOVEL") item.copy(url = "$SHIKI/ranobe/${item.remoteId}") else item
        return TrackingRelated(corrected, role)
    }

    suspend fun mal(kind: TrackingEntityKind, id: Int): TrackingEntityProfile {
        val isCharacter = kind == TrackingEntityKind.CHARACTER
        val node = jikan("/${if (isCharacter) "characters" else "people"}/$id/full").obj("data")
        val identity = malPerson(node, kind)?.takeIf { it.id == id.toString() } ?: error("Invalid profile identity")
        val aliases = listOfNotNull(node.str("name_kanji")) + node.arr("nicknames").mapNotNull { (it as? JsonPrimitive)?.contentOrNull } +
            node.arr("alternate_names").mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        val people = if (isCharacter) {
            node.rows("voices").mapNotNull { malPerson(it.obj("person"), TrackingEntityKind.PERSON, it.str("language")) }
        } else {
            node.rows("voices").mapNotNull { malPerson(it.obj("character"), TrackingEntityKind.CHARACTER, it.str("role")) }
        }
        val credits = node.rows("anime").mapNotNull { malWork(it.obj("anime"), "VIDEO", it.str("role") ?: it.str("position")) } +
            node.rows("manga").mapNotNull { malWork(it.obj("manga"), "MANGA", it.str("role") ?: it.str("position")) } +
            if (isCharacter) emptyList() else node.rows("voices").mapNotNull {
                malWork(it.obj("anime"), "VIDEO", it.obj("character").str("name"))
            }
        return TrackingEntityProfile(identity, aliases.filter { it.isNotBlank() && it != identity.name }.distinct().take(8),
            cleanTrackingDescription(node.str("about")?.replace(Regex("(?is)\\[spoiler[^]]*].*?(?:\\[/spoiler]|$)"), "…")),
            people.distinctBy { it.id }.take(ENTITY_LIMIT), mergeCredits(credits))
    }

    suspend fun malRails(id: Long, mediaKind: String): TrackingEntityRails {
        val path = if (mediaKind == "VIDEO") "anime" else "manga"
        val characters = optionalEntity {
            jikan("/$path/$id/characters").rows("data").mapNotNull { row ->
                val person = malPerson(row.obj("character"), TrackingEntityKind.CHARACTER, row.str("role"))
                    ?: return@mapNotNull null
                person.copy(voiceActors = row.rows("voice_actors").mapNotNull { actor ->
                    malPerson(actor.obj("person"), TrackingEntityKind.PERSON, actor.str("language"))
                }.distinctBy { it.id }.take(ENTITY_LIMIT))
            }.distinctBy { it.id }.take(ENTITY_LIMIT)
        }.orEmpty()
        val staff = if (mediaKind != "VIDEO") emptyList() else optionalEntity {
            jikan("/$path/$id/staff").rows("data").mapNotNull { row ->
                val role = row.arr("positions").mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                    .joinToString(" / ").takeIf(String::isNotBlank)
                malPerson(row.obj("person"), TrackingEntityKind.PERSON, role)
            }.distinctBy { it.id }.take(ENTITY_LIMIT)
        }.orEmpty()
        return TrackingEntityRails(characters, staff)
    }

    private fun malPerson(node: JsonObject, kind: TrackingEntityKind, role: String? = null): TrackingPerson? {
        val id = node.validId("mal_id") ?: return null
        val name = node.str("name") ?: return null
        val images = node.obj("images")
        val image = images.obj("webp").str("image_url") ?: images.obj("jpg").str("image_url")
        val resource = if (kind == TrackingEntityKind.CHARACTER) "character" else "people"
        return TrackingPerson(id.toString(), name, image, "https://myanimelist.net/$resource/$id", role)
    }

    private fun malWork(row: JsonObject, mediaKind: String, role: String?): TrackingRelated? {
        val id = row.validId("mal_id") ?: return null
        val title = row.str("title") ?: return null
        val picture = row.obj("images").obj("jpg")
        val kind = if (mediaKind == "MANGA" && row.str("type") in listOf("Novel", "Light Novel")) "NOVEL" else mediaKind
        val normalized = buildJsonObject {
            put("id", id)
            put("title", title)
            putJsonObject("main_picture") {
                picture.str("image_url")?.let { put("medium", it) }
                picture.str("large_image_url")?.let { put("large", it) }
            }
            if (kind == "NOVEL") put("media_type", "novel")
        }
        return TrackingRelated(catalog(PublicTrackingSite.MAL, normalized, kind), role.orEmpty())
    }

    // Same read-only Jikan service used for MAL reviews and episodes. Slow this additional queue so
    // card rails and profile taps cannot create a second unbounded burst; no retry on HTTP 429.
    private suspend fun jikan(path: String): JsonObject = jikanGate.withLock {
        val remaining = 400.milliseconds - (lastJikanRequest?.elapsedNow() ?: 400.milliseconds)
        if (remaining.isPositive()) delay(remaining)
        lastJikanRequest = TimeSource.Monotonic.markNow()
        json("https://api.jikan.moe/v4$path")
    }

    suspend fun kitsu(kind: TrackingEntityKind, id: Int): TrackingEntityProfile {
        if (kind == TrackingEntityKind.CHARACTER) return kitsuCharacter(id)
        return coroutineScope {
            val root = "$KITSU/people/$id"
            val details = async { json(root).obj("data") }
            val voices = async { optionalEntity { json("$root/voices?include=mediaCharacter.media,mediaCharacter.character&$PAGE") } }
            val staff = async { optionalEntity { json("$root/staff?include=media&$PAGE") } }
            val node = details.await()
            val identity = kitsuPerson(node, kind)?.takeIf { it.id == id.toString() } ?: error("Invalid profile identity")
            val associations = voices.await()
            val creators = staff.await()
            val people = mutableListOf<TrackingPerson>()
            val credits = mutableListOf<TrackingRelated>()
            if (associations != null) {
                val graph = KitsuRelationships(associations)
                for (entry in associations.rows("data")) {
                    val credit = graph.link(entry, "mediaCharacter") ?: continue
                    val character = graph.link(credit, "character")?.let { kitsuPerson(it, TrackingEntityKind.CHARACTER,
                        credit.obj("attributes").str("role")) }
                    if (character != null) people += character
                    graph.link(credit, "media")?.let { kitsuWork(it, character?.name) }?.let(credits::add)
                }
            }
            if (creators != null) {
                val graph = KitsuRelationships(creators)
                for (credit in creators.rows("data")) {
                    graph.link(credit, "media")?.let { kitsuWork(it, credit.obj("attributes").str("role")) }?.let(credits::add)
                }
            }
            kitsuProfile(node, identity, people, credits, associations == null || creators == null)
        }
    }

    private suspend fun kitsuCharacter(id: Int): TrackingEntityProfile {
        val root = "$KITSU/characters/$id"
        // The direct /media-characters collection can return 500 for a valid character; use the
        // compound resource whose relationship linkage is already supported by the service.
        val expanded = optionalEntity { json("$root?include=mediaCharacters.media,mediaCharacters.voices.person") }
        val node = (expanded ?: json(root)).obj("data")
        val identity = kitsuPerson(node, TrackingEntityKind.CHARACTER)?.takeIf { it.id == id.toString() }
            ?: error("Invalid profile identity")
        val people = mutableListOf<TrackingPerson>()
        val credits = mutableListOf<TrackingRelated>()
        if (expanded != null) {
            val graph = KitsuRelationships(expanded)
            for (entry in graph.links(node, "mediaCharacters").take(ENTITY_LIMIT)) {
                graph.link(entry, "media")?.let { kitsuWork(it, entry.obj("attributes").str("role")) }?.let(credits::add)
                for (voice in graph.links(entry, "voices").take(ENTITY_LIMIT)) {
                    graph.link(voice, "person")?.let { kitsuPerson(it, TrackingEntityKind.PERSON,
                        voice.obj("attributes").str("locale")) }?.let(people::add)
                }
            }
        }
        return kitsuProfile(node, identity, people, credits, expanded == null)
    }

    private fun kitsuProfile(
        node: JsonObject,
        identity: TrackingPerson,
        people: List<TrackingPerson>,
        credits: List<TrackingRelated>,
        incomplete: Boolean,
    ): TrackingEntityProfile {
        val attr = node.obj("attributes")
        val aliases = (attr.obj("names").values.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } +
            attr.arr("otherNames").mapNotNull { (it as? JsonPrimitive)?.contentOrNull })
            .filter { it.isNotBlank() && it != identity.name }.distinct().take(8)
        return TrackingEntityProfile(identity, aliases, cleanTrackingDescription(attr.str("description")),
            people.distinctBy { it.id }.take(ENTITY_LIMIT), mergeCredits(credits), incomplete)
    }

    suspend fun kitsuRails(id: Long, mediaKind: String): TrackingEntityRails = coroutineScope {
        val path = if (mediaKind == "VIDEO") "anime" else "manga"
        val root = "$KITSU/$path/$id"
        val characters = async { optionalEntity {
            val include = if (mediaKind == "VIDEO") "character,voices.person" else "character"
            val payload = json("$root/characters?include=$include&$PAGE")
            val graph = KitsuRelationships(payload)
            payload.rows("data").mapNotNull { entry ->
                val person = graph.link(entry, "character")?.let {
                    kitsuPerson(it, TrackingEntityKind.CHARACTER, entry.obj("attributes").str("role"))
                } ?: return@mapNotNull null
                val voices = graph.links(entry, "voices").mapNotNull { voice ->
                    graph.link(voice, "person")?.let { kitsuPerson(it, TrackingEntityKind.PERSON,
                        voice.obj("attributes").str("locale")) }
                }
                person.copy(voiceActors = voices.distinctBy { it.id }.take(ENTITY_LIMIT))
            }.distinctBy { it.id }.take(ENTITY_LIMIT)
        }.orEmpty() }
        val staff = async { optionalEntity {
            val payload = json("$root/staff?include=person&$PAGE")
            val graph = KitsuRelationships(payload)
            payload.rows("data").mapNotNull { entry ->
                graph.link(entry, "person")?.let { kitsuPerson(it, TrackingEntityKind.PERSON, entry.obj("attributes").str("role")) }
            }.distinctBy { it.id }.take(ENTITY_LIMIT)
        }.orEmpty() }
        TrackingEntityRails(characters.await(), staff.await())
    }

    private fun kitsuPerson(node: JsonObject, kind: TrackingEntityKind, role: String? = null): TrackingPerson? {
        val id = node.validId() ?: return null
        val resource = if (kind == TrackingEntityKind.CHARACTER) "characters" else "people"
        if (node.str("type") != resource) return null
        val attr = node.obj("attributes")
        val name = attr.str("canonicalName") ?: attr.str("name") ?: return null
        val image = attr.obj("image")
        val slug = attr.str("slug")?.takeIf { it.matches(Regex("[a-zA-Z0-9_-]{1,120}")) }.takeIf { kind == TrackingEntityKind.CHARACTER }
        return TrackingPerson(id.toString(), name, image.str("large") ?: image.str("original") ?: image.str("medium"),
            "https://kitsu.io/$resource/${slug ?: id}", role)
    }

    private fun kitsuWork(node: JsonObject, role: String?): TrackingRelated? {
        if (node.validId() == null) return null
        val mediaKind = when (node.str("type")) {
            "anime" -> "VIDEO"
            "manga" -> if (node.obj("attributes").str("subtype") in listOf("novel", "lightNovel")) "NOVEL" else "MANGA"
            else -> return null
        }
        val item = catalog(PublicTrackingSite.KITSU, node, mediaKind).takeIf { it.title.isNotBlank() } ?: return null
        return TrackingRelated(item, role.orEmpty())
    }

    private class KitsuRelationships(payload: JsonObject) {
        private val index = payload.rows("included").associateBy { it.str("type") to it.validId() }

        private fun resolve(ref: JsonObject): JsonObject? {
            val type = ref.str("type") ?: return null
            val id = ref.validId() ?: return null
            return index[type to id]
        }

        fun link(node: JsonObject, relation: String): JsonObject? =
            (node.obj("relationships").obj(relation)["data"] as? JsonObject)?.let(::resolve)

        fun links(node: JsonObject, relation: String): List<JsonObject> =
            node.obj("relationships").obj(relation).rows("data").mapNotNull(::resolve)
    }

    suspend fun mangaUpdatesAuthor(id: Long): TrackingEntityProfile = coroutineScope {
        val identityResult = async { json("$MU/authors/$id") }
        // MangaUpdates uses POST for this read-only, paginated relationship endpoint.
        val worksResult = async { optionalEntity {
            client.post("$MU/authors/$id/series") {
                expectSuccess = true
                jsonBody(buildJsonObject { put("page", 1); put("perpage", ENTITY_LIMIT) })
            }.bodyAsText().let(Json::parseToJsonElement).jsonObject
        } }
        val node = identityResult.await()
        check(node.validLongId("id") == id) { "Invalid profile identity" }
        val name = node.str("name") ?: error("Author unavailable")
        val image = node.obj("image").obj("url")
        val original = node.str("url")?.mangaUpdatesLink("author") ?: "https://www.mangaupdates.com/author/${id.toString(36)}"
        val works = worksResult.await()
        TrackingEntityProfile(
            TrackingPerson(id.toString(), name, image.str("original") ?: image.str("thumb"), original, null),
            (listOfNotNull(node.str("actualname")) + node.rows("associated").mapNotNull { it.str("name") })
                .filter { it != name }.distinct().take(8),
            cleanTrackingDescription(node.str("comments")?.replace(Regex("\\[([^]\\r\\n]+)]\\(https?://[^)\\r\\n]+\\)"), "$1")),
            emptyList(),
            emptyList(),
            incomplete = works == null,
            // No manga/novel type on the author's series rows. Preserve exact original-series links without guessing.
            externalWorks = works?.rows("series_list").orEmpty().mapNotNull {
                val workId = it.validLongId("series_id") ?: return@mapNotNull null
                val title = it.str("title") ?: return@mapNotNull null
                val url = it.str("url")?.mangaUpdatesLink("series")
                    ?: "https://www.mangaupdates.com/series/${workId.toString(36)}"
                TrackingEntityExternalWork(workId, title, null, url)
            }.distinctBy { it.id }.take(ENTITY_LIMIT),
        )
    }

    suspend fun mangaUpdatesRails(id: Long): TrackingEntityRails {
        val staff = optionalEntity {
            json("$MU/series/$id").rows("authors").mapNotNull { row ->
                val authorId = row.validLongId("author_id") ?: return@mapNotNull null
                val name = row.str("name") ?: return@mapNotNull null
                val url = row.str("url")?.mangaUpdatesLink("author")
                    ?: "https://www.mangaupdates.com/author/${authorId.toString(36)}"
                TrackingPerson(authorId.toString(), name, null, url, row.str("type"))
            }.groupBy { it.id }.values.take(ENTITY_LIMIT).map { group ->
                group.first().copy(role = group.mapNotNull { it.role }.distinct().joinToString(" / ").takeIf(String::isNotBlank))
            }
        }.orEmpty()
        return TrackingEntityRails(emptyList(), staff)
    }

    private fun String.mangaUpdatesLink(resource: String): String? =
        takeIf { it.startsWith("https://www.mangaupdates.com/$resource/") }

    private suspend fun json(url: String): JsonObject = client.get(url) { expectSuccess = true }
        .bodyAsText().let(Json::parseToJsonElement).jsonObject

    private companion object {
        const val MU = "https://api.mangaupdates.com/v1"
        const val SHIKI = "https://shikimori.io"
        const val KITSU = "https://kitsu.io/api/edge"
        const val PAGE = "page%5Blimit%5D=20"
        val jikanGate = Mutex()
        var lastJikanRequest: TimeMark? = null
    }
}

internal data class TrackingEntityRails(val characters: List<TrackingPerson>, val staff: List<TrackingPerson>)

private suspend fun <T> optionalEntity(block: suspend () -> T): T? = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    null
}

internal const val ENTITY_LIMIT = 24

private fun JsonObject.validLongId(key: String) = number(key)?.takeIf { it > 0 }
private fun JsonObject.validId(key: String = "id") = integer(key)?.takeIf { it > 0 }
private fun JsonObject.rows(key: String) = arr(key).mapNotNull { it as? JsonObject }
private fun mergeCredits(credits: List<TrackingRelated>): List<TrackingRelated> =
    credits.groupBy { it.item.mediaKind to it.item.remoteId }.values.take(ENTITY_LIMIT).map { group ->
        group.first().copy(relation = group.map { it.relation }.filter(String::isNotBlank).distinct().joinToString(" · "))
    }
