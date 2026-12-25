package org.skepsun.kototoro.core.library

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.dictionary.GlossaryName
import org.skepsun.kototoro.scrobbling.common.data.preferredScrobblingEntity
import org.skepsun.kototoro.tracking.discovery.CharacterName
import org.skepsun.kototoro.tracking.discovery.CharacterNamesApi
import org.skepsun.kototoro.tracking.discovery.CharacterNamesSource

/** A link of a work to a site that lists characters. */
data class CharacterNamesLink(val source: CharacterNamesSource, val isVideo: Boolean) {
    /** Identifies what is read through this link for [targetLang]. */
    fun id(targetLang: String) = "${source.site.id}:${source.id}:$targetLang"
}

/** Names of the characters of a work, read from the tracking sites the work is linked to. */
class WorkCharacterNames(
    private val database: MangaDatabase,
    private val api: CharacterNamesApi,
    private val bangumiApiUrl: () -> String = { CharacterNamesApi.BANGUMI_API },
) {
    suspend fun links(mangaId: Long): List<CharacterNamesLink> = CharacterNamesApi.sites.mapNotNull { site ->
        val scrobbling = database.getScrobblingDao().findByLocalMangaIds(site.id, listOf(mangaId))
            .preferredScrobblingEntity()
        val remoteId = scrobbling?.targetId
            ?: database.getTrackingSiteDao().findLinksByManga(site.id, mangaId).firstOrNull()?.remoteId
            ?: return@mapNotNull null
        CharacterNamesLink(
            CharacterNamesSource(site, remoteId),
            isVideo = scrobbling?.mediaType.equals("anime", ignoreCase = true),
        )
    }

    /** Fails only when none of the sites could be read. */
    suspend fun load(links: List<CharacterNamesLink>, targetLang: String): List<GlossaryName> = coroutineScope {
        val results = links.map { link ->
            async { attempt { api.load(link.source, link.isVideo, bangumiApiUrl()) } }
        }.awaitAll()
        if (results.isNotEmpty() && results.all { it.isFailure }) results.first().getOrThrow()
        results.flatMap { it.getOrDefault(emptyList()) }.map { GlossaryName(it.original, it.nameIn(targetLang)) }
    }
}

/** How the site writes the name in [targetLang], where it says so. */
fun CharacterName.nameIn(targetLang: String): String? =
    when (val language = targetLang.substringBefore('-').substringBefore('_').lowercase()) {
        "zh" -> chinese
        "ru" -> russian
        else -> latin.takeIf { language in latinScriptLanguages }
    }

private val latinScriptLanguages =
    "ca cs da de en es fi fr hr id in it nl pl pt ro sk sv tl fil tr vi".split(' ').toSet()

internal suspend fun <T> attempt(block: suspend () -> T): Result<T> = try {
    Result.success(block())
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    Result.failure(e)
}
