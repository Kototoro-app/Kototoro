package org.skepsun.kototoro.core.library

import org.skepsun.kototoro.core.db.entity.MangaEntity
import org.skepsun.kototoro.sync.lan.LanProgressEntry
import org.skepsun.kototoro.sync.lan.LanWork

/** Only a locally declared public site can authorize a first import. No URL is fetched. */
internal object LanWorkImport {
    // Wire allowlists are deliberately independent of plugin classes.
    private val types = setOf(
        "MANGA", "MANHWA", "MANHUA", "HENTAI_MANGA", "HENTAI_NOVEL", "HENTAI_VIDEO", "COMICS",
        "VIDEO", "NOVEL", "ONE_SHOT", "DOUJINSHI", "IMAGE_SET", "ARTIST_CG", "GAME_CG", "OTHER",
    )
    private val ratings = setOf("SAFE", "SUGGESTIVE", "ADULT")
    private val hostPattern = Regex("""(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z]{2,63}""")
    private val pathPattern = Regex("""/[a-zA-Z0-9._~/-]{1,1800}""")

    private fun host(address: String): String? {
        if (!address.startsWith("https://")) return null
        val host = address.removePrefix("https://").substringBefore('/').lowercase()
        return host.takeIf { it.length <= 253 && hostPattern.matches(it) && !it.endsWith(".local") }
    }

    private fun path(address: String): String? {
        if (host(address) == null) return null
        val path = "/" + address.removePrefix("https://").substringAfter('/', "")
        return path.takeIf {
            pathPattern.matches(it) && "//" !in it && it.split('/').none { part -> part == "." || part == ".." }
        }
    }

    // A history timestamp alone may be an empty visit; it must not seed a new library item.
    // Page zero is legitimate when a chapter is known. Never infer progress from chapter count.
    fun hasReadingPosition(progress: org.skepsun.kototoro.sync.google.data.model.SyncHistory): Boolean =
        progress.deletedAt == 0L && (progress.chapterId != 0L || progress.page > 0 ||
            progress.scroll > 0f || progress.percent > 0f || progress.furthestChapterId != 0L)

    fun metadata(entity: MangaEntity): LanWork? {
        val path = path(entity.publicUrl) ?: return null
        if (entity.url != path && entity.url != entity.publicUrl) return null
        if (entity.title.length !in 1..256 || entity.title.isBlank() || entity.title.any { it.isISOControl() }) return null
        if ((entity.contentType?.length ?: 0) > 32 || (entity.contentRating?.length ?: 0) > 32) return null
        return LanWork(entity.title, entity.url == path, entity.contentType, entity.isNsfw, entity.contentRating)
    }

    fun candidate(entry: LanProgressEntry, homepage: String?): MangaEntity? {
        val work = entry.work ?: return null
        if (!hasReadingPosition(entry.progress)) return null
        val path = path(entry.publicUrl) ?: return null
        if (homepage == null || host(homepage) != host(entry.publicUrl)) return null
        if (entry.source in setOf("LOCAL", "LOCAL_VIDEO", "LOCAL_NOVEL", "UNKNOWN", "TEST")) return null
        if (work.contentType != null && work.contentType !in types) return null
        if (work.contentRating != null && work.contentRating !in ratings) return null
        return MangaEntity(
            id = 0, title = work.title, altTitles = null, url = if (work.relative) path else entry.publicUrl,
            publicUrl = entry.publicUrl, rating = -1f,
            isNsfw = work.isNsfw || work.contentRating == "ADULT" || work.contentType?.startsWith("HENTAI_") == true,
            contentRating = work.contentRating, coverUrl = "", largeCoverUrl = null,
            state = null, authors = null, source = entry.source, contentType = work.contentType,
        )
    }
}
