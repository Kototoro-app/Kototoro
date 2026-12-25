package org.skepsun.kototoro.reader.translate.data

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import okhttp3.OkHttpClient
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.dictionary.GlossaryName
import org.skepsun.kototoro.core.network.BaseHttpClient
import org.skepsun.kototoro.core.network.createKtorOkHttpClient
import org.skepsun.kototoro.parsers.util.runCatchingCancellable
import org.skepsun.kototoro.scrobbling.bangumi.data.BangumiRepository
import org.skepsun.kototoro.scrobbling.common.data.findByMangaCandidates
import org.skepsun.kototoro.scrobbling.common.data.preferredScrobblingEntity
import org.skepsun.kototoro.tracking.discovery.CharacterName
import org.skepsun.kototoro.tracking.discovery.CharacterNamesApi
import org.skepsun.kototoro.tracking.discovery.CharacterNamesSource
import java.util.Locale
import javax.inject.Inject

/** Names of the characters of a work, read from the tracking sites the work is linked to. */
class BookCharacterNames @Inject constructor(
    private val db: MangaDatabase,
    private val bangumiRepository: BangumiRepository,
    @BaseHttpClient private val okHttpClient: OkHttpClient,
) {
    private val api by lazy { CharacterNamesApi(createKtorOkHttpClient(okHttpClient)) }

    /** A link of the work to a site that lists characters. */
    data class Link(val source: CharacterNamesSource, val isVideo: Boolean)

    suspend fun links(mangaId: Long): List<Link> = CharacterNamesApi.sites.mapNotNull { site ->
        val scrobbling = db.getScrobblingDao().findByMangaCandidates(site.id, listOf(mangaId)).preferredScrobblingEntity()
        val remoteId = scrobbling?.targetId
            ?: db.getTrackingSiteDao().findLinksByManga(site.id, mangaId).firstOrNull()?.remoteId
            ?: return@mapNotNull null
        Link(CharacterNamesSource(site, remoteId), scrobbling?.mediaType.equals("anime", ignoreCase = true))
    }

    /** Fails only when none of the sites could be read. */
    suspend fun load(links: List<Link>, targetLang: String): List<GlossaryName> = coroutineScope {
        val results = links.map { link ->
            async {
                runCatchingCancellable { api.load(link.source, link.isVideo, bangumiRepository.publicApiUrl) }
            }
        }.awaitAll()
        if (results.isNotEmpty() && results.all { it.isFailure }) results.first().getOrThrow()
        results.flatMap { it.getOrDefault(emptyList()) }.map { GlossaryName(it.original, it.nameIn(targetLang)) }
    }
}

internal fun CharacterName.nameIn(targetLang: String): String? =
    when (val language = Locale.forLanguageTag(targetLang.replace('_', '-')).language) {
        "zh" -> chinese
        "ru" -> russian
        else -> latin.takeIf { language in latinScriptLanguages }
    }

private val latinScriptLanguages =
    "ca cs da de en es fi fr hr id in it nl pl pt ro sk sv tl fil tr vi".split(' ').toSet()
