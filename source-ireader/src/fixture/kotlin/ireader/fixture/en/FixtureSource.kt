package ireader.fixture.en

import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import ireader.core.source.Dependencies
import ireader.core.source.HttpSource
import ireader.core.source.model.ChapterInfo
import ireader.core.source.model.ChaptersPageInfo
import ireader.core.source.model.Command
import ireader.core.source.model.Filter
import ireader.core.source.model.FilterList
import ireader.core.source.model.Listing
import ireader.core.source.model.MangaInfo
import ireader.core.source.model.MangasPageInfo
import ireader.core.source.model.Page
import ireader.core.source.model.Text

/**
 * A minimal IReader catalog against a test server whose address the test publishes as a system property. Responses
 * are lines of `key|title|cover`; chapters are paginated, text pages are one per line.
 */
class FixtureSource(dependencies: Dependencies) : HttpSource(dependencies) {
    override val name = "Fixture Novels"
    override val lang = "en"
    override val baseUrl: String = System.getProperty("kototoro.ireader.fixture.base", "http://localhost")

    private val prefs = dependencies.preferences.getInt("opened", 0).also { it.set(it.get() + 1) }

    class Popular : Listing("Popular")
    class Latest : Listing("Latest")

    override fun getListings(): List<Listing> = listOf(Popular(), Latest())
    override fun getFilters(): FilterList = listOf(Filter.Title())

    override suspend fun getMangaList(sort: Listing?, page: Int): MangasPageInfo =
        page(client.get("$baseUrl/list?sort=${sort?.name}&page=$page&opened=${prefs.get()}").bodyAsText())

    override suspend fun getMangaList(filters: FilterList, page: Int): MangasPageInfo {
        val query = filters.filterIsInstance<Filter.Title>().first().value
        return page(client.get("$baseUrl/search?q=$query&page=$page").bodyAsText())
    }

    override suspend fun getMangaDetails(manga: MangaInfo, commands: List<Command<*>>): MangaInfo {
        val lines = client.get("$baseUrl/details?key=${manga.key}").bodyAsText().lines()
        return manga.copy(title = lines[0], author = lines[1], description = lines[2], genres = listOf("Fantasy", " "),
            status = MangaInfo.COMPLETED)
    }

    override suspend fun getChapterList(manga: MangaInfo, commands: List<Command<*>>): List<ChapterInfo> =
        getChapterListPaged(manga, 1, commands).chapters

    override fun supportsPaginatedChapters() = true

    override suspend fun getChapterListPaged(manga: MangaInfo, page: Int, commands: List<Command<*>>): ChaptersPageInfo {
        val lines = client.get("$baseUrl/chapters?key=${manga.key}&page=$page").bodyAsText().lines().filter(String::isNotBlank)
        val total = lines.first().toInt()
        return ChaptersPageInfo(lines.drop(1).map { line ->
            val (key, title) = line.split('|')
            ChapterInfo(key = key, name = title)
        }, page, total)
    }

    override suspend fun getPageList(chapter: ChapterInfo, commands: List<Command<*>>): List<Page> =
        client.get("$baseUrl/text?key=${chapter.key}").bodyAsText().lines().filter(String::isNotBlank).map(::Text)

    private fun page(body: String) = MangasPageInfo(body.lines().filter(String::isNotBlank).map { line ->
        val (key, title, cover) = line.split('|')
        MangaInfo(key = key, title = title, cover = cover)
    }, hasNextPage = false)
}
