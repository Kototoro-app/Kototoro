package org.skepsun.kototoro.sourcescore

import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import org.skepsun.kototoro.core.cache.MemoryContentCache
import org.skepsun.kototoro.core.library.sourcescore.SourceProbeRecorder
import org.skepsun.kototoro.core.parser.CachingContentRepository
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.TriStateOption
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentChapter
import org.skepsun.kototoro.parsers.model.ContentListFilter
import org.skepsun.kototoro.parsers.model.ContentListFilterCapabilities
import org.skepsun.kototoro.parsers.model.ContentListFilterOptions
import org.skepsun.kototoro.parsers.model.ContentPage
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.parsers.model.NovelChapterContent
import org.skepsun.kototoro.parsers.model.SortOrder
import org.skepsun.kototoro.sourcescore.data.SourceProbeDao
import org.skepsun.kototoro.sourcescore.data.SourceProbeEntity
import org.skepsun.kototoro.sourcescore.domain.SourceProbeOutcome

/** The `source_probe` table without a database, written by the real recorder. */
internal class MemoryProbeDao : SourceProbeDao {
    private val rows = LinkedHashMap<List<Any>, SourceProbeEntity>()

    override suspend fun findSince(fromDay: Long) = rows.values.filter { it.day >= fromDay }
    override suspend fun find(day: Long, source: String, medium: String, op: String) = rows[listOf(day, source, medium, op)]
    override suspend fun upsert(row: SourceProbeEntity) {
        rows[listOf(row.day, row.source, row.medium, row.op)] = row
    }

    override suspend fun deleteBefore(day: Long) {
        rows.values.removeAll { it.day < day }
    }

    override suspend fun clear() = rows.clear()
}

/** Tracker, recorder and table wired together as in the app. */
internal class ProbeTable(scope: CoroutineScope, nowMillis: () -> Long = System::currentTimeMillis) {
    var isNetworkVerified = true
    private val dao = MemoryProbeDao()
    val recorder = SourceProbeRecorder(dao, scope, nowMillis = nowMillis)
    val tracker = SourceProbeTracker(recorder, { isNetworkVerified })

    /** Written rows, so what the reader's device would keep. */
    fun rows(): List<SourceProbeEntity> = runBlocking {
        recorder.flush()
        dao.findSince(0)
    }
}

internal fun emptyContentCache(): MemoryContentCache = mockk(relaxed = true) {
    coEvery { getDetails(any(), any()) } returns null
    coEvery { getPages(any(), any()) } returns null
    coEvery { getRelatedContent(any(), any()) } returns null
}

internal fun probeSettings(incognito: Boolean = false, nsfw: TriStateOption = TriStateOption.ASK): AppSettings = mockk(relaxed = true) {
    every { isIncognitoModeEnabled(any()) } returns incognito
    every { incognitoModeForNsfw } returns nsfw
}

internal fun testSource(name: String, type: ContentType = ContentType.MANGA) = object : ContentSource {
    override val name = name
    override val locale = "en"
    override val contentType = type
}

internal fun testChapter(source: ContentSource, id: Long = 10, url: String = "/chapter/$id") = ContentChapter(
    id = id, title = "Chapter", number = 1f, volume = 0, url = url, scanlator = null, uploadDate = 0L, branch = null, source = source,
)

internal fun testContent(source: ContentSource, id: Long = 1) = Content(
    id = id, title = "Work", altTitles = emptySet(), url = "/work/$id", publicUrl = "https://example.test/work/$id", rating = 0f,
    contentRating = null, coverUrl = "https://example.test/cover.jpg", tags = emptySet(), state = null, authors = emptySet(),
    description = null, chapters = listOf(testChapter(source)), source = source,
)

internal open class ScriptedRepository(
    override val source: ContentSource,
    tracker: SourceProbeTracker,
    scope: CoroutineScope,
    private val details: suspend (Content) -> Content = { it },
    private val pages: suspend () -> List<ContentPage> = { emptyList() },
    /** Null when the source has no text of its own. */
    private val text: (suspend () -> NovelChapterContent)? = null,
) : CachingContentRepository(emptyContentCache(), tracker, scope) {
    override val sortOrders: Set<SortOrder> = setOf(SortOrder.POPULARITY)
    override var defaultSortOrder: SortOrder = SortOrder.POPULARITY
    override val filterCapabilities = ContentListFilterCapabilities()
    override suspend fun getList(offset: Int, order: SortOrder?, filter: ContentListFilter?): List<Content> = emptyList()
    override suspend fun getPageUrl(page: ContentPage): String = page.url
    override suspend fun getFilterOptions() = ContentListFilterOptions()
    override suspend fun getDetailsImpl(manga: Content): Content = details(manga)
    override suspend fun getPagesImpl(chapter: ContentChapter, nextChapterUrl: String?): List<ContentPage> = pages()
    override suspend fun getRelatedContentImpl(seed: Content): List<Content> = emptyList()
    override fun isProbeEligible(): Boolean = true

    /** Like the parser repository: a failure is measured and then answered with null, which asks for the pages. */
    override suspend fun getChapterContent(chapter: ContentChapter, nextChapterUrl: String?): NovelChapterContent? {
        val load = text ?: return null
        return runCatching {
            measureContent({ content: NovelChapterContent ->
                if (content.html.isBlank()) SourceProbeOutcome.EMPTY else SourceProbeOutcome.OK
            }) { load() }
        }.getOrNull()
    }
}
