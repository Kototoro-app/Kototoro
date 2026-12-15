@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package org.skepsun.kototoro.ios

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.skepsun.kototoro.core.library.SourceTracking
import org.skepsun.kototoro.core.library.withTrackingMetadata
import org.skepsun.kototoro.core.source.SourceChapter
import org.skepsun.kototoro.core.source.SourceContent
import org.skepsun.kototoro.core.source.SourceRef
import org.skepsun.kototoro.core.source.SourcePage
import org.skepsun.kototoro.tracking.discovery.TrackingMetadata
import org.skepsun.kototoro.tracking.discovery.TrackingPage
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUUID
import kotlin.test.*

class IosTrackingTest {
    @Test
    fun cancellingFromInitialBatchProgressPreventsSearchAndDoesNotBind() = withDatabase { path ->
        val library = IosLibrary(path)
        try {
            val work = sourceWork()
            library.setFavourite(work, true)
            val token = IosCancellation()
            val reports = mutableListOf<List<Int>>()
            val listener = object : IosFavouriteSearchListener {
                override fun onProgress(completed: Int, total: Int, matched: Int, failed: Int) {
                    reports += listOf(completed, total, matched, failed)
                    token.cancel()
                }
            }
            assertFailsWith<CancellationException> {
                library.tracking.previewFavouriteSite(5, listOf(work, work), null, token, listener)
            }
            assertEquals(listOf(listOf(0, 1, 0, 0)), reports)
            assertTrue(library.tracking.bindings(work).isEmpty())
        } finally { library.close() }
    }

    @Test
    fun recommendationSectionsOnlyExposeSchedulesSupportedByTheSiteAndSpace() = withDatabase { path ->
        val library = IosLibrary(path)
        try {
            for (service in 1..7) {
                assertFalse(library.tracking.recommendationSections(service, "MANGA").any { it.id.startsWith("calendar") })
                assertFalse(library.tracking.recommendationSections(service, "NOVEL").any { it.id.startsWith("calendar") })
                val sections = library.tracking.recommendationSections(service, "VIDEO")
                assertEquals(service in listOf(1, 2, 5, 7), sections.any { it.id == "calendar" })
                assertEquals(service == 7, sections.any { it.id == "calendar_tv" })
            }
        } finally { library.close() }
    }

    @Test
    fun duplicateAnimeAndMangaRemoteIdsCannotOverwriteTheExistingMetadataCache() = withDatabase { path ->
        val library = IosLibrary(path)
        try {
            val manga = sourceWork()
            val anime = IosSourceContent(manga.value.copy(id = 2, url = "/anime", source = SourceRef("VIDEO_SOURCE", "zh", "VIDEO")))
            library.saveDetails(manga)
            library.saveDetails(anime)
            val store = SourceTracking(library.database)
            store.bind(manga.value, metadata(3, 1, "漫画资料").copy(url = "https://myanimelist.net/manga/1").toEntity())
            assertFailsWith<IllegalArgumentException> {
                store.bind(anime.value, metadata(3, 1, "动画资料").copy(url = "https://myanimelist.net/anime/1", mediaKind = "VIDEO").toEntity())
            }
            assertEquals("漫画资料", library.tracking.decorate(manga).title)
            assertTrue(store.bindings(anime.value.id).isEmpty())
        } finally { library.close() }
    }

    @Test
    fun accountAssociationDoesNotReplaceMetadataAndReplacingItsSelectedTargetRestoresTheSource() = withDatabase { path ->
        val library = IosLibrary(path)
        try {
            val work = sourceWork()
            library.saveDetails(work)
            val store = SourceTracking(library.database)
            store.bind(work.value, metadata(5, 901, "账号关联").toEntity(), useMetadata = false)
            assertNull(store.selected(work.value.id))
            assertEquals(work.title, library.tracking.decorate(work).title)
            store.select(work.value, 5, 901)
            store.bind(work.value, metadata(5, 902, "替换账号关联").toEntity(), useMetadata = false)
            assertNull(store.selected(work.value.id), "A replaced link cannot leave an unbound metadata authority")
            store.bind(work.value, metadata(2, 903, "保留其他网站资料").toEntity())
            store.bind(work.value, metadata(5, 904, "只更新账号关联").toEntity(), useMetadata = false)
            assertEquals(903L, store.selected(work.value.id)?.remoteId)
        } finally { library.close() }
    }

    @Test
    fun stoppingTrackingPreservesMetadataSourceAndReadingPosition() = withDatabase { path ->
        val library = IosLibrary(path)
        try {
            val work = sourceWork()
            library.saveDetails(work)
            library.recordPosition(work, work.chapters.single(), 2, 10, 50f)
            SourceTracking(library.database).bind(work.value, metadata(5, 905, "保留网站资料").toEntity())
            val dao = library.database.getScrobblingDao()
            dao.upsert(org.skepsun.kototoro.scrobbling.common.data.ScrobblingEntity(5, 905, work.value.id,
                905, "3", 1, null, 0f))
            assertTrue(library.tracking.accounts.isTracked(work, library.tracking.bindings(work).single()))
            library.tracking.accounts.stopTracking(work, 5)
            assertNull(dao.findByLocalManga(5, work.value.id))
            assertEquals("保留网站资料", library.tracking.decorate(work).title)
            assertEquals(2, library.position(work)?.index)
            assertEquals(1, library.tracking.accounts.localProgress(work))
        } finally { library.close() }
    }

    @Test
    fun searchResultBindingFetchesFullDetailsAndNetworkFailurePreservesPreviousBinding() = withDatabase { path ->
        val library = IosLibrary(path)
        try {
            val work = sourceWork()
            val full = metadata(5, 901, "完整网站资料")
            var requests = 0
            val tracking = IosTracking(library) { site, id, kind ->
                assertEquals(5, site.id)
                assertEquals("MANGA", kind)
                requests++
                if (id != full.remoteId) throw IllegalStateException("network unavailable")
                full
            }
            val searchResult = IosTrackingItem(full.copy(description = null, coverUrl = null))
            tracking.bind(work, searchResult)
            assertEquals(full.description, tracking.decorate(work).summary)
            assertEquals(full.coverUrl, tracking.decorate(work).coverUrl)
            assertEquals(1, requests)
            val error = assertFailsWith<IllegalStateException> {
                tracking.bind(work, IosTrackingItem(full.copy(remoteId = 902, title = "失败的检索结果")))
            }
            assertEquals("暂时无法读取作品资料，请检查网络或切换网站", error.message)
            assertEquals("901", tracking.selected(work)?.remoteId)
            val preview = tracking.details(searchResult, "MANGA")
            val before = requests
            tracking.bind(work, preview)
            assertEquals(before, requests, "Applying a preview reuses the already loaded detail")
        } finally { library.close() }
    }

    @Test
    fun boundContentFindsTheLocalWorkOfABoundTrackingItemOnly() = withDatabase { path ->
        val library = IosLibrary(path)
        try {
            val work = sourceWork()
            val tracking = library.tracking
            val item = IosTrackingItem(metadata(5, 401, "反查资料"), detailed = true)
            assertNull(tracking.boundContent(item), "Nothing is bound yet")
            tracking.bind(work, item)
            val bound = assertNotNull(tracking.boundContent(item))
            assertEquals(work.id, bound.id)
            assertEquals(work.sourceName, bound.sourceName)
            assertEquals(work.url, bound.url)
            assertEquals("反查资料", bound.title, "The bound work keeps its tracking display metadata")
            assertNull(tracking.boundContent(IosTrackingItem(metadata(5, 402, "其他条目"))))
            assertNull(tracking.boundContent(IosTrackingItem(metadata(2, 401, "其他网站"))))
            assertNull(tracking.boundContent(IosTrackingItem(metadata(5, 401, "动画").copy(mediaKind = "VIDEO"))),
                "A same-ID entry of another media kind is not this work")
            tracking.unbind(work, 5)
            assertNull(tracking.boundContent(item), "Unbinding forgets the reverse lookup")
        } finally { library.close() }
    }

    @Test
    fun bindingTwoSitesKeepsDisplayChoiceAndLinkNeedsAnAccount() = withDatabase { path ->
        val library = IosLibrary(path)
        try {
            val work = sourceWork()
            val bangumi = IosTrackingItem(metadata(5, 301, "Bangumi 资料"), detailed = true)
            val anilist = IosTrackingItem(metadata(1, 302, "AniList 资料"), detailed = true)
            val tracking = library.tracking
            tracking.bind(work, bangumi, true)
            tracking.bind(work, anilist, false)
            assertEquals(2, tracking.bindings(work).size)
            assertEquals("301", tracking.selected(work)?.remoteId?.toString(), "Binding without metadata keeps the display choice")
            assertFalse(tracking.accounts.link(work, anilist), "Nothing to attach without a connected account")
            assertFalse(tracking.accounts.isTracked(work, anilist))
            tracking.select(work, anilist)
            assertEquals("AniList 资料", tracking.decorate(work).title)
            tracking.select(work, null)
            assertEquals(work.title, tracking.decorate(work).title)
            assertEquals(2, tracking.bindings(work).size)
        } finally { library.close() }
    }

    @Test
    fun bindingReopensWithoutChangingSourceRequestsChaptersOrProgress() = withDatabase { path ->
        val original = sourceWork()
        val target = metadata(5, 101, "网站作品 D")
        IosLibrary(path).let { library ->
            try {
                library.setFavourite(original, true)
                library.recordPosition(original, original.chapters.single(), 3, 10, 2000f)
                val page = IosSourcePage(SourcePage(99, "https://source.invalid/page", "保留书签", original.value.source))
                library.toggleBookmark(original, original.chapters.single(), page, 3, 10, 2000f)
                val store = SourceTracking(library.database)
                store.bind(original.value, target.toEntity())
                val shown = library.tracking.decorate(original)
                assertEquals("网站作品 D", shown.title)
                assertEquals(target.description, shown.summary)
                assertEquals(target.coverUrl, shown.coverUrl)
                assertEquals("Bangumi", shown.metadataSiteTitle)
                assertTrue(shown.usesTrackingCover)
                assertEquals(0.85f, shown.rating)
                assertEquals(listOf("作者 D"), shown.authors)
                assertEquals(original.value, shown.value, "Source execution must receive the original model")
                assertEquals(original.chapters.single().id, shown.chapters.single().id)
                library.saveDetails(shown)
                assertEquals("源作品 B", library.storedDetails(shown)?.title)
            } finally { library.close() }
        }
        val reopened = IosLibrary(path)
        try {
            val shown = reopened.favourites().single().content
            assertEquals("网站作品 D", shown.title)
            assertEquals("网站作品 D", reopened.history().single().content.title)
            assertEquals(original.id, shown.id)
            assertEquals(original.url, shown.url)
            assertEquals(original.sourceName, shown.sourceName)
            assertEquals(3, reopened.position(original)?.index)
            assertEquals(2000f, reopened.position(original)?.scroll)
            assertEquals(1, reopened.bookmarks(original).size)
            assertEquals(1, reopened.tracking.bindings(original).size)
            reopened.tracking.select(original, null)
            val restored = reopened.tracking.decorate(original)
            assertEquals(original.title, restored.title)
            assertEquals(original.coverUrl, restored.coverUrl)
            assertEquals(original.summary, restored.summary)
            assertFalse(restored.usesTrackingCover)
            assertEquals(1, reopened.tracking.bindings(original).size, "Restoring display retains the association")
            assertEquals(3, reopened.position(original)?.index)
        } finally { reopened.close() }
    }

    @Test
    fun replacingOneSiteAndRemovingInactiveLinksKeepsOtherSitesAndReaderPreferences() = withDatabase { path ->
        val library = IosLibrary(path)
        try {
            val work = sourceWork()
            library.saveDetails(work)
            var editedAt = 100L
            val store = SourceTracking(library.database) { editedAt }
            val first = metadata(5, 201, "Bangumi 旧条目").toEntity().copy(updatedAt = 100, cachedAt = 100)
            store.bind(work.value, first)
            val prefs = library.database.getPreferencesDao().find(work.value.id)!!
            library.database.getPreferencesDao().upsert(prefs.copy(mode = 7, cfBrightness = 0.3f, titleOverride = "手动标题"))
            editedAt = 200L
            store.bind(work.value, first.copy(updatedAt = 200))
            assertEquals(100L, library.database.getTrackingSiteDao().findLinksByManga(5, work.value.id).single().createdAt)
            store.bind(work.value, metadata(5, 202, "Bangumi 新条目").toEntity())
            store.bind(work.value, metadata(2, 303, "AniList 条目").toEntity())
            assertEquals(setOf(202L, 303L), store.bindings(work.value.id).map { it.remoteId }.toSet())
            assertEquals(303L, store.selected(work.value.id)?.remoteId)
            store.unbind(work.value, 5)
            assertEquals(303L, store.selected(work.value.id)?.remoteId)
            store.unbind(work.value, 2)
            assertNull(store.selected(work.value.id))
            assertTrue(store.bindings(work.value.id).isEmpty())
            val retained = library.database.getPreferencesDao().find(work.value.id)!!
            assertEquals(7, retained.mode)
            assertEquals(0.3f, retained.cfBrightness)
            assertEquals("手动标题", retained.titleOverride)
        } finally { library.close() }
    }

    @Test
    fun invalidOrUnboundSelectionsDoNotChangeExistingAuthority() = withDatabase { path ->
        val library = IosLibrary(path)
        try {
            val work = sourceWork()
            library.saveDetails(work)
            val store = SourceTracking(library.database)
            store.bind(work.value, metadata(5, 401, "已有资料").toEntity())
            assertFailsWith<IllegalArgumentException> { store.select(work.value, 5, 999) }
            assertFailsWith<IllegalArgumentException> { store.bind(work.value, metadata(5, -1, "错误条目").toEntity()) }
            assertFailsWith<IllegalArgumentException> {
                store.bind(work.value.copy(url = "/collision"), metadata(2, 402, "错误身份").toEntity())
            }
            assertNull(library.database.getTrackingSiteDao().findItem(2, 402))
            assertEquals(401L, store.selected(work.value.id)?.remoteId)
            assertEquals(401L, store.bindings(work.value.id).single().remoteId)
        } finally { library.close() }
    }

    @Test
    fun sparseMetadataFallsBackToSourceAndNeverChangesOpaqueFields() {
        val work = sourceWork().value
        val sparse = TrackingMetadata(5, 501, "稀疏条目", url = "https://bgm.tv/subject/501", mediaKind = "MANGA")
        val shown = work.withTrackingMetadata(sparse.toEntity())
        assertEquals(work.coverUrl, shown.coverUrl)
        assertEquals(work.description, shown.description)
        assertEquals(work.authors, shown.authors)
        assertEquals(work.rating, shown.rating)
        assertEquals(work.sourceData, shown.sourceData)
        assertEquals(work.chapters, shown.chapters)
        assertEquals(work.source, shown.source)
    }

    @Test
    fun trackingItemsJsonCodecRoundTripsEveryFieldAndEmptyLists() {
        val full = IosTrackingItem(
            value = TrackingMetadata(
                service = 5,
                remoteId = 3901L,
                title = "新刊单行本 1",
                alternateTitles = listOf("Vol. 1", "別名一"),
                coverUrl = "https://lain.bgm.tv/pic/cover/l/3901.jpg",
                description = "含全部字段的条目简介",
                score = 8.7f,
                scoreMax = 10f,
                tags = listOf("奇幻", "冒险"),
                authors = listOf("作者甲", "作者乙"),
                year = 2026,
                totalChapters = 12,
                url = "https://bgm.tv/subject/3901",
                mediaKind = "NOVEL",
                remoteType = "anime",
                releaseDate = "2026-12-05",
                seriesId = 9001L,
            ),
            detailed = true,
        )
        val sparse = IosTrackingItem(
            value = TrackingMetadata(
                service = 7,
                remoteId = 777L,
                title = "稀疏条目",
                url = "https://simkl.com/tv/777",
                mediaKind = "VIDEO",
                remoteType = "tv",
            ),
        )

        val encoded = IosTrackingDiscovery.encodeItems(listOf(full, sparse))
        val decoded = IosTrackingDiscovery.decodeItems(encoded)
        assertNotNull(decoded)
        assertEquals(2, decoded.size)
        assertEquals(full.value, decoded[0].value)
        assertTrue(decoded[0].detailed)
        assertEquals("2026-12-05", decoded[0].releaseDate)
        assertEquals("9001", decoded[0].seriesId)
        assertEquals("NOVEL", decoded[0].mediaKind)
        assertEquals("anime", decoded[0].remoteType)
        assertEquals(listOf("奇幻", "冒险"), decoded[0].tags)
        assertEquals(listOf("作者甲", "作者乙"), decoded[0].authors)
        assertEquals("https://bgm.tv/subject/3901", decoded[0].url)

        assertEquals(sparse.value, decoded[1].value)
        assertFalse(decoded[1].detailed)
        assertNull(decoded[1].releaseDate)
        assertNull(decoded[1].seriesId)
        assertEquals("tv", decoded[1].remoteType)

        val emptyDecoded = IosTrackingDiscovery.decodeItems(IosTrackingDiscovery.encodeItems(emptyList()))
        assertNotNull(emptyDecoded)
        assertTrue(emptyDecoded.isEmpty())
    }

    @Test
    fun trackingPageJsonCodecRoundTripsItemsAndHasMore() {
        val item = TrackingMetadata(
            service = 2,
            remoteId = 12345L,
            title = "趋势漫画",
            alternateTitles = listOf("Trending Manga"),
            coverUrl = "https://s4.anilist.co/cover.jpg",
            description = "趋势简介",
            score = 84f,
            scoreMax = 100f,
            tags = listOf("Action", "Drama"),
            authors = listOf("Author A"),
            year = 2025,
            totalChapters = 48,
            url = "https://anilist.co/manga/12345",
            mediaKind = "MANGA",
            remoteType = null,
            releaseDate = "2026-11-30",
            seriesId = 54321L,
        )
        val page = IosTrackingPage(TrackingPage(listOf(item), hasMore = true))

        val decodedFromPage = IosTrackingDiscovery.decodePage(IosTrackingDiscovery.encodePage(page))
        assertNotNull(decodedFromPage)
        assertTrue(decodedFromPage.hasMore)
        assertEquals(1, decodedFromPage.items.size)
        assertEquals(item, decodedFromPage.items.single().value)

        val decodedFromArgs = IosTrackingDiscovery.decodePage(
            IosTrackingDiscovery.encodePage(page.items, hasMore = false),
        )
        assertNotNull(decodedFromArgs)
        assertFalse(decodedFromArgs.hasMore)
        assertEquals(item, decodedFromArgs.items.single().value)
    }

    @Test
    fun trackingJsonCodecSafelyRejectsMalformedOrUnsupportedPayloads() {
        val malformed = listOf(
            "",
            "   ",
            "not json",
            "{",
            "[]",
            "null",
            """{"version":999,"items":[]}""",
            """{"version":999,"items":[],"hasMore":true}""",
            """{"version":1,"items":[{"service":5}]}""",
            """{"version":1,"items":"wrong-type"}""",
        )
        for (payload in malformed) {
            assertNull(IosTrackingDiscovery.decodeItems(payload), "Expected null for items payload: $payload")
            assertNull(IosTrackingDiscovery.decodePage(payload), "Expected null for page payload: $payload")
        }

        // Unknown future fields should be ignored safely.
        val forwardCompat = """{"version":1,"extraField":true,"hasMore":true,"items":[{"service":5,"remoteId":1,"title":"A","mediaKind":"VIDEO","url":"https://bgm.tv/subject/1","futureKey":42}]}"""
        val decoded = IosTrackingDiscovery.decodePage(forwardCompat)
        assertNotNull(decoded)
        assertTrue(decoded.hasMore)
        assertEquals("A", decoded.items.single().title)
    }

    private fun sourceWork(): IosSourceContent {
        val source = SourceRef("SOURCE_A", "zh", "MANGA")
        val chapter = SourceChapter(11, "原章节", 1f, 0, "/chapter", null, 0, null, source,
            sourceData = "opaque chapter")
        return IosSourceContent(SourceContent(1, "源作品 B", setOf("别名 B"), "/work-b", "https://source.invalid/b",
            0.5f, null, "https://source.invalid/cover.png", emptySet(), "ONGOING", setOf("原作者"), source,
            description = "原简介", chapters = listOf(chapter), sourceData = "opaque source"))
    }

    private fun metadata(service: Int, id: Long, title: String) = TrackingMetadata(service, id, title,
        listOf("别名 D"), "https://tracking.invalid/$id.png", "追踪网站简介", 8.5f, 10f,
        listOf("冒险"), listOf("作者 D"), url = "https://tracking.invalid/$id", mediaKind = "MANGA")

    private fun withDatabase(block: suspend (String) -> Unit) = runBlocking {
        val directory = NSTemporaryDirectory() + NSUUID().UUIDString
        val files = NSFileManager.defaultManager
        check(files.createDirectoryAtPath(directory, true, null, null))
        try { block("$directory/library.db") } finally { files.removeItemAtPath(directory, null) }
    }
}
