package org.skepsun.kototoro.core.parser.kotatsu

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.koitharu.kotatsu.parsers.model.ContentType as KTContentType
import org.koitharu.kotatsu.parsers.model.MangaSource
import org.skepsun.kototoro.core.extensions.PluginMangaSource
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentChapter
import org.skepsun.kototoro.parsers.model.ContentListFilter
import org.skepsun.kototoro.parsers.model.ContentPage
import org.skepsun.kototoro.parsers.model.ContentTag

/**
 * Grouple parsers (SeiManga, ReadManga, MintManga, Usagi) hand a chapter to a new parser while
 * `chapter.source != source`, so a wrapped source in the models overflowed the stack (#1296).
 */
class KotatsuMapperSourceTest {

    private enum class JarSource(val title: String) : MangaSource {
        SEIMANGA("SeiManga");

        override val locale = "ru"
        override val contentType = KTContentType.MANGA
    }

    private val source = KotatsuParserSource(PluginMangaSource(JarSource.SEIMANGA, "k-parsers-r.jar", false))
    private val tag = ContentTag("Action", "action", source)
    private val chapter = ContentChapter(
        id = 1L,
        title = "Chapter",
        number = 1f,
        volume = 1,
        url = "/title/vol1/1",
        scanlator = null,
        uploadDate = 0L,
        branch = null,
        source = source,
    )

    @Test
    fun `chapter carries the source its parser holds`() {
        assertSame(JarSource.SEIMANGA, chapter.toKotatsu(source).source)
    }

    @Test
    fun `other models carry the source their parser holds`() {
        val manga = Content(
            id = 1L,
            title = "Title",
            altTitles = emptySet(),
            url = "/title",
            publicUrl = "https://example.org/title",
            rating = 0f,
            contentRating = null,
            coverUrl = null,
            tags = setOf(tag),
            state = null,
            authors = emptySet(),
            largeCoverUrl = null,
            description = null,
            chapters = listOf(chapter),
            source = source,
        ).toKotatsu(source)
        val page = ContentPage(id = 1L, url = "/1.jpg", preview = null, headers = null, source = source)
        val filter = ContentListFilter(tags = setOf(tag), tagsExclude = setOf(tag)).toKotatsu(source)

        assertSame(JarSource.SEIMANGA, manga.source)
        assertSame(JarSource.SEIMANGA, manga.tags.single().source)
        assertSame(JarSource.SEIMANGA, manga.chapters?.single()?.source)
        assertSame(JarSource.SEIMANGA, page.toKotatsu(source).source)
        assertSame(JarSource.SEIMANGA, filter.tags.single().source)
        assertSame(JarSource.SEIMANGA, filter.tagsExclude.single().source)
    }

    @Test
    fun `source without a plugin wrapper is passed through and keeps its title`() {
        val plain = KotatsuParserSource(JarSource.SEIMANGA)

        assertSame(JarSource.SEIMANGA, chapter.toKotatsu(plain).source)
        assertEquals("SeiManga", plain.title)
        assertEquals("SeiManga", source.title)
    }
}
