package ireader.fixture.en

import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import ireader.core.source.Dependencies
import ireader.core.source.HttpSource
import ireader.core.source.model.ChapterInfo
import ireader.core.source.model.ChaptersPageInfo
import ireader.core.source.model.Command
import ireader.core.source.model.Filter
import ireader.core.source.model.ImageUrl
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
class FixtureSource(private val dependencies: Dependencies) : HttpSource(dependencies) {
    override val name = "Fixture Novels"
    override val lang = "en"
    override val baseUrl: String = System.getProperty("kototoro.ireader.fixture.base", "http://localhost")

    private val prefs = dependencies.preferences.getInt("opened", 0).also { it.set(it.get() + 1) }

    class Popular : Listing("Popular")
    class Latest : Listing("Latest")
    class Rising : Listing("Rising")

    override fun getListings(): List<Listing> = listOf(Popular(), Latest(), Rising())
    override fun getFilters(): FilterList = listOf(
        Filter.Title(),
        Filter.Note("Pick any"),
        Filter.Select("Status", arrayOf("Any", "Ongoing", "Done")),
        Filter.Sort("Order", arrayOf("Name", "Date")),
        Filter.Group("Genres", listOf(Filter.Genre("Action", allowsExclusion = true), Filter.Check("Short"))),
    )

    private val siteTag = dependencies.preferences.getString("site_tag", "")
    private val adultMode = dependencies.preferences.getBoolean("adult_mode", false)

    override suspend fun getMangaList(sort: Listing?, page: Int): MangasPageInfo =
        page(client.get("$baseUrl/list?sort=${sort?.name}&page=$page&tag=${siteTag.get()}&opened=${prefs.get()}").bodyAsText())

    override suspend fun getMangaList(filters: FilterList, page: Int): MangasPageInfo {
        val query = filters.filterIsInstance<Filter.Title>().first().value
        val status = filters.filterIsInstance<Filter.Select>().first().value
        val order = filters.filterIsInstance<Filter.Sort>().first().value?.let { "${it.index}${if (it.ascending) "a" else "d"}" }
        val genres = filters.filterIsInstance<Filter.Group>().first().filters
        val action = (genres[0] as Filter.Check).value
        val short = (genres[1] as Filter.Check).value
        return page(client.get("$baseUrl/search?q=$query&status=$status&order=$order&action=$action&short=$short&page=$page")
            .bodyAsText())
    }

    override suspend fun getMangaDetails(manga: MangaInfo, commands: List<Command<*>>): MangaInfo {
        if (manga.key.startsWith("rendered")) {
            // IReader's browser engine with its declared defaults (the `fetch$default` path).
            val page = dependencies.httpClients.browser.fetch("$baseUrl/rendered?key=${manga.key}")
            return manga.copy(title = "Rendered", description = page.responseBody)
        }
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
        client.get("$baseUrl/text?key=${chapter.key}").bodyAsText().lines().filter(String::isNotBlank).map { line ->
            if (line.startsWith("img:")) ImageUrl(line.removePrefix("img:")) else Text(line)
        }

    private fun page(body: String) = MangasPageInfo(body.lines().filter(String::isNotBlank).map { line ->
        val (key, title, cover) = line.split('|')
        MangaInfo(key = key, title = title, cover = cover)
    }, hasNextPage = false)
}
