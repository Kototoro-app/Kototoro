package org.skepsun.kototoro.reader.translate.data

import okhttp3.OkHttpClient
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.dictionary.GlossaryName
import org.skepsun.kototoro.core.library.CharacterNamesLink
import org.skepsun.kototoro.core.library.WorkCharacterNames
import org.skepsun.kototoro.core.network.BaseHttpClient
import org.skepsun.kototoro.core.network.createKtorOkHttpClient
import org.skepsun.kototoro.scrobbling.bangumi.data.BangumiRepository
import org.skepsun.kototoro.tracking.discovery.CharacterNamesApi
import javax.inject.Inject

/** Names of the characters of a work, read from the tracking sites the work is linked to. */
class BookCharacterNames @Inject constructor(
    private val db: MangaDatabase,
    private val bangumiRepository: BangumiRepository,
    @BaseHttpClient private val okHttpClient: OkHttpClient,
) {
    private val names by lazy {
        WorkCharacterNames(db, CharacterNamesApi(createKtorOkHttpClient(okHttpClient))) {
            bangumiRepository.publicApiUrl
        }
    }

    suspend fun links(mangaId: Long): List<CharacterNamesLink> = names.links(mangaId)

    /** Fails only when none of the sites could be read. */
    suspend fun load(links: List<CharacterNamesLink>, targetLang: String): List<GlossaryName> =
        names.load(links, targetLang)
}
