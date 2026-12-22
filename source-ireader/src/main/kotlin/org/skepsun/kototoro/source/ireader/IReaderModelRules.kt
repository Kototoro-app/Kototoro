package org.skepsun.kototoro.source.ireader

import ireader.core.source.model.ChapterInfo
import ireader.core.source.model.MangaInfo
import org.skepsun.kototoro.core.source.SourceChapter
import org.skepsun.kototoro.core.source.SourceContent
import org.skepsun.kototoro.core.source.SourceRef
import org.skepsun.kototoro.core.source.SourceTag
import java.net.URI

/**
 * Android's `IReaderMangaRepository` mapping, unchanged, so a work or chapter saved on Android and on iOS has the same
 * identity: ids are the Java hash of the extension's key, relative keys resolve against the work's address.
 */
object IReaderModelRules {
    /** Android's `mapIReaderLangToLocale` (IReader writes country-like codes). */
    fun locale(lang: String): String = when (lang.lowercase()) {
        "cn", "tw" -> "zh"
        "jp" -> "ja"
        "kr" -> "ko"
        "all" -> ""
        else -> lang
    }

    fun content(info: MangaInfo, source: SourceRef, original: SourceContent? = null): SourceContent {
        val base = original?.url
        val url = resolve(info.key, base)
        return SourceContent(
            id = info.key.hashCode().toLong(),
            title = info.title.takeIf { it.isNotBlank() } ?: original?.title.orEmpty(),
            altTitles = original?.altTitles.orEmpty(),
            url = url,
            publicUrl = url,
            rating = original?.rating ?: RATING_UNKNOWN,
            contentRating = original?.contentRating,
            coverUrl = info.cover.takeIf { it.isNotBlank() } ?: original?.coverUrl,
            tags = info.genres.map(String::trim).filter(String::isNotEmpty).map { SourceTag(it, it, source) }.toSet()
                .takeIf { it.isNotEmpty() } ?: original?.tags.orEmpty(),
            state = when (info.status) {
                MangaInfo.ONGOING -> "ONGOING"
                MangaInfo.COMPLETED, MangaInfo.PUBLISHING_FINISHED -> "FINISHED"
                MangaInfo.ON_HIATUS -> "PAUSED"
                MangaInfo.CANCELLED -> "ABANDONED"
                else -> original?.state
            },
            authors = buildSet {
                if (info.author.isNotBlank()) add(info.author)
                if (info.artist.isNotBlank() && info.artist != info.author) add(info.artist)
            }.takeIf { it.isNotEmpty() } ?: original?.authors.orEmpty(),
            source = source,
            description = info.description.takeIf { it.isNotBlank() } ?: original?.description,
        )
    }

    fun chapter(info: ChapterInfo, index: Int, contentUrl: String?, source: SourceRef) = SourceChapter(
        id = info.key.hashCode().toLong(),
        title = info.name,
        number = if (info.number >= 0f) info.number else (index + 1).toFloat(),
        volume = 0,
        url = resolve(info.key, contentUrl),
        scanlator = info.scanlator.ifBlank { null },
        uploadDate = info.dateUpload,
        branch = null,
        source = source,
    )

    private fun resolve(key: String, base: String?): String =
        if (!key.startsWith("http") && base?.startsWith("http") == true) {
            runCatching { URI(base).resolve(key).toString() }.getOrDefault(key)
        } else key

    /** The parser API's `RATING_UNKNOWN`. */
    const val RATING_UNKNOWN = -1f
}
