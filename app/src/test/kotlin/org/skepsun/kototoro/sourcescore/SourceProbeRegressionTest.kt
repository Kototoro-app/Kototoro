package org.skepsun.kototoro.sourcescore

import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.newExtractorLink
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import eu.kanade.tachiyomi.source.online.HttpSource
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.koitharu.kotatsu.parsers.MangaParser
import org.koitharu.kotatsu.parsers.MangaParserAuthProvider
import org.koitharu.kotatsu.parsers.model.MangaListFilterCapabilities
import org.koitharu.kotatsu.parsers.model.MangaPage
import org.koitharu.kotatsu.parsers.model.MangaSource
import org.skepsun.kototoro.core.cache.MemoryContentCache
import org.skepsun.kototoro.core.cache.SafeDeferred
import org.skepsun.kototoro.core.exceptions.InteractiveActionRequiredException
import org.skepsun.kototoro.core.parser.MirrorSwitcher
import org.skepsun.kototoro.core.parser.kotatsu.KotatsuParserRepository
import org.skepsun.kototoro.core.parser.kotatsu.KotatsuParserSource
import org.skepsun.kototoro.core.prefs.SourceSettings
import org.skepsun.kototoro.parsers.ContentParserAuthProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeFalse
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.aniyomi.AniyomiAnimeRepository
import org.skepsun.kototoro.aniyomi.model.AniyomiAnimeSource
import org.skepsun.kototoro.cloudstream.model.CloudstreamSource
import org.skepsun.kototoro.cloudstream.runtime.CloudstreamContentRepository
import org.skepsun.kototoro.cloudstream.runtime.CloudstreamPlaybackEvent
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.core.nav.ContentIntent
import org.skepsun.kototoro.core.os.NetworkState
import org.skepsun.kototoro.core.parser.CachingContentRepository
import org.skepsun.kototoro.core.parser.ContentDataRepository
import org.skepsun.kototoro.core.parser.ContentRepository
import org.skepsun.kototoro.core.parser.ParserContentRepository
import org.skepsun.kototoro.core.parser.legado.RequestPriority
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.TriStateOption
import org.skepsun.kototoro.details.domain.DetailsLoadUseCase
import org.skepsun.kototoro.details.domain.DetailsRequest
import org.skepsun.kototoro.mihon.MihonMangaRepository
import org.skepsun.kototoro.mihon.compat.MihonSourceAddressOverride
import org.skepsun.kototoro.mihon.model.MihonMangaSource
import org.skepsun.kototoro.parsers.ContentParser
import org.skepsun.kototoro.parsers.config.ConfigKey
import org.skepsun.kototoro.parsers.model.ContentPage
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.parsers.model.NovelChapterContent
import org.skepsun.kototoro.reader.novel.NovelContentLoader
import org.skepsun.kototoro.reader.novel.NovelTextContext
import org.skepsun.kototoro.reader.novel.NovelTextProcessor
import org.skepsun.kototoro.reader.novel.ProcessedNovelText
import org.skepsun.kototoro.search.domain.InMemorySharedPreferences
import org.skepsun.kototoro.sourcescore.domain.ProbeOrigin
import org.skepsun.kototoro.sourcescore.domain.SourceOp
import org.skepsun.kototoro.sourcescore.domain.SourceProbeOutcome

/** What must never reach, or must reach exactly once, the `source_probe` table; from the entry points down to its rows. */
class SourceProbeRegressionTest {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var now = System.currentTimeMillis()
    private val table = ProbeTable(scope) { now }

    @AfterEach
    fun tearDown() = scope.cancel()

    private fun counts() = table.rows().map { listOf(it.op, it.ok, it.fail, it.empty, it.challenge) }

    // ---- Details and reader sessions

    private fun openDetails(
        request: DetailsRequest?,
        force: Boolean,
        type: ContentType = ContentType.MANGA,
        settings: AppSettings = probeSettings(),
    ) = runBlocking {
        val source = testSource("SITE", type)
        val seed = testContent(source)
        val repository = ScriptedRepository(source, table.tracker, scope)
        val useCase = DetailsLoadUseCase(
            mangaDataRepository = mockk<ContentDataRepository>(relaxed = true) {
                coEvery { resolveIntent(any(), withChapters = true) } returns seed
                coEvery { resolveStoredContent(seed) } returns seed
                coEvery { getOverride(seed.id) } returns null
                coEvery { findContentById(seed.id, withChapters = true) } returns null
                coEvery { updateContentSnapshot(any()) } answers { firstArg() }
            },
            localContentRepository = mockk { coEvery { findSavedContent(any(), withDetails = true) } returns null },
            mangaRepositoryFactory = mockk<ContentRepository.Factory> { every { create(any()) } returns repository },
            recoverUseCase = mockk(),
            imageGetter = mockk(relaxed = true),
            networkState = mockk { every { isOfflineOrRestricted() } returns false },
            mangaDatabase = mockk(relaxed = true),
            probeGate = SettingsSourceProbeGate(settings),
        )
        val intent = ContentIntent.of(seed)
        if (request == null) useCase(intent, force).toList() else useCase(intent, force, request = request).toList()
        counts()
    }

    private val counted = listOf(listOf("chapters", 1, 0, 0, 0), listOf("details", 1, 0, 0, 0))

    private fun assertCounted(rows: List<List<Any>>) =
        assertEquals(if (EditionProfile.isPure) emptyList<Any>() else counted, rows.sortedBy { it.first() as String })

    @Test
    fun `a work opened once in incognito leaves no trace, on a cache miss or a forced refresh`() {
        assertEquals(emptyList<Any>(), openDetails(DetailsRequest.Reader(sessionIncognito = true), force = false))
        assertEquals(emptyList<Any>(), openDetails(DetailsRequest.Reader(sessionIncognito = true), force = true))
        assertCounted(openDetails(DetailsRequest.Reader(sessionIncognito = false), force = true))
    }

    @Test
    fun `an undecided reader leaves no trace`() {
        assertEquals(emptyList<Any>(), openDetails(DetailsRequest.Reader(sessionIncognito = null), force = true))
        assertEquals(emptyList<Any>(), openDetails(DetailsRequest.Reader(null), force = true, type = ContentType.HENTAI_MANGA))
        // The page of an adult work asks too, and has no answer yet.
        assertEquals(emptyList<Any>(), openDetails(DetailsRequest.Details, force = true, type = ContentType.HENTAI_MANGA))
        val never = probeSettings(nsfw = TriStateOption.ENABLED)
        assertEquals(emptyList<Any>(), openDetails(DetailsRequest.Reader(false), true, ContentType.HENTAI_MANGA, never))
        assertCounted(openDetails(DetailsRequest.Reader(false), force = true, type = ContentType.HENTAI_MANGA))
    }

    @Test
    fun `details nobody claims are background work`() {
        assertEquals(emptyList<Any>(), openDetails(null, force = true))
        assertEquals(emptyList<Any>(), openDetails(DetailsRequest.Details, force = true, settings = probeSettings(incognito = true)))
        assertCounted(openDetails(DetailsRequest.Details, force = true))
    }

    // ---- Where the source lives

    /** Every kind of request the app makes on a repository, as the reader's. */
    private fun visit(repository: CachingContentRepository) = runBlocking {
        val source = repository.source
        withContext(ProbeOrigin.User) {
            // Browsing and searching are the same operation of the same call.
            runCatching {
                table.tracker.measure(repository, SourceOp.SEARCH, ProbeOrigin.User, { _: Any -> SourceProbeOutcome.OK }) {
                    repository.getList(0, null, null)
                }
            }
            runCatching { repository.getDetails(testContent(source)) }
            runCatching { repository.getPages(testChapter(source), null) }
            runCatching { repository.getChapterContent(testChapter(source), null) }
        }
        table.rows().map { it.op }.toSet()
    }

    private fun parserRepository(domain: () -> String): ParserContentRepository {
        val source = testSource("NATIVE")
        val parser = mockk<ContentParser>(relaxed = true) {
            every { this@mockk.source } returns source
            every { availableSortOrders } returns setOf(org.skepsun.kototoro.parsers.model.SortOrder.POPULARITY)
            every { configKeyDomain } returns ConfigKey.Domain("site.test", "mirror.test")
            every { this@mockk.domain } answers { domain() }
            coEvery { getDetails(any()) } answers { firstArg() }
            coEvery { getPages(any()) } returns listOf(ContentPage(1, "https://site.test/1.jpg", null, source))
            coEvery { getChapterContent(any()) } returns NovelChapterContent(html = "text")
        }
        return ParserContentRepository(
            parser, mockk { every { isEnabled } returns false }, emptyContentCache(), table.tracker, scope,
        )
    }

    @Test
    fun `a parser away from its own domains is never measured`() {
        assertEquals(emptySet<String>(), visit(parserRepository { "home.example" }))
        assertEquals(setOf("search", "details", "chapters", "content"), visit(parserRepository { "mirror.test" }))
    }

    @Test
    fun `a parser that is redirected to a foreign mirror half way is not measured`() {
        val source = testSource("NATIVE")
        var domain = "site.test"
        val parser = mockk<ContentParser>(relaxed = true) {
            every { this@mockk.source } returns source
            every { configKeyDomain } returns ConfigKey.Domain("site.test")
            every { this@mockk.domain } answers { domain }
            coEvery { getDetails(any()) } answers {
                domain = "redirected.test"
                firstArg()
            }
        }
        val repository = ParserContentRepository(
            parser, mockk { every { isEnabled } returns false }, emptyContentCache(), table.tracker, scope,
        )
        runBlocking { withContext(ProbeOrigin.User) { repository.getDetails(testContent(source)) } }
        assertEquals(emptyList<Any>(), counts())
    }

    /**
     * A source at site.test with mirror.test as its other address, behind the real [MirrorSwitcher]; site.test
     * redirects to [redirect]. [load] is every request of it and gets the address it goes to.
     */
    private fun mirroredRepository(redirect: String, load: suspend (String) -> Unit): ParserContentRepository {
        val source = testSource("NATIVE")
        val domain = AtomicReference("site.test")
        val config = mockk<SourceSettings>(relaxed = true) {
            every { this@mockk[any<ConfigKey<String>>()] = any<String>() } answers { domain.set(secondArg()) }
        }
        val parser = mockk<ContentParser>(relaxed = true) {
            every { this@mockk.source } returns source
            every { this@mockk.config } returns config
            every { configKeyDomain } returns ConfigKey.Domain("site.test", "mirror.test")
            every { this@mockk.domain } answers { domain.get() }
            coEvery { getDetails(any()) } coAnswers { load(domain.get()); firstArg() }
            coEvery { getPages(any()) } coAnswers {
                load(domain.get())
                listOf(ContentPage(1, "https://site.test/1.jpg", null, source))
            }
            coEvery { getPageUrl(any()) } coAnswers { load(domain.get()); "https://site.test/1.jpg" }
        }
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder()
                .request(chain.request().newBuilder().url("https://$redirect/").build())
                .protocol(Protocol.HTTP_1_1).code(200).message("OK").body("".toResponseBody()).build()
        }.build()
        val switcher = MirrorSwitcher(mockk { every { isMirrorSwitchingEnabled } returns true }, client)
        return ParserContentRepository(parser, switcher, emptyContentCache(), table.tracker, scope)
    }

    /** What a request of [repository] leaves in the table, and the addresses it went to. */
    private fun mirrored(
        redirect: String,
        working: Set<String>,
        request: suspend (ParserContentRepository) -> Unit,
    ): Triple<List<String>, String, Set<String>> {
        val visited = CopyOnWriteArrayList<String>()
        val repository = mirroredRepository(redirect) { address ->
            visited += address
            if (address !in working) error("$address is down")
        }
        runBlocking { withContext(ProbeOrigin.User) { runCatching { request(repository) } } }
        return Triple(visited.toList(), repository.domain, table.rows().map { it.op }.toSet())
    }

    private val openMirroredDetails: suspend (ParserContentRepository) -> Unit = { it.getDetails(testContent(it.source)) }
    private val openMirroredPages: suspend (ParserContentRepository) -> Unit = { it.getPages(testChapter(it.source), null) }

    @Test
    fun `a mirror switch by way of a foreign address counts nothing, though it ends at a public one`() {
        for (request in listOf(openMirroredDetails, openMirroredPages)) {
            val (visited, domain, ops) = mirrored("home.example", working = setOf("mirror.test"), request)
            assertEquals(listOf("site.test", "home.example", "site.test", "mirror.test"), visited)
            assertEquals("mirror.test", domain)
            assertEquals(emptySet<String>(), ops)
        }
    }

    @Test
    fun `a mirror switch by way of a foreign address counts nothing when it is rolled back`() {
        for (request in listOf(openMirroredDetails, openMirroredPages)) {
            val (visited, domain, ops) = mirrored("home.example", working = emptySet(), request)
            assertEquals(listOf("site.test", "home.example", "site.test", "mirror.test"), visited)
            assertEquals("site.test", domain)
            assertEquals(emptySet<String>(), ops)
        }
    }

    @Test
    fun `a mirror switch among the source's own addresses still counts`() {
        val (visited, _, ops) = mirrored("site.test", working = setOf("mirror.test"), openMirroredDetails)
        assertFalse("home.example" in visited)
        assertEquals(setOf("details", "chapters"), ops)
    }

    @Test
    fun `a chapter that went to a foreign address on the way stays uncounted, whatever else it asks for`() {
        val (_, _, ops) = mirrored("home.example", working = setOf("mirror.test")) { repository ->
            ContentProbeOperation.run {
                // Not measured itself, but part of the same chapter.
                repository.getPageUrl(ContentPage(1, "/1", null, repository.source))
                repository.getPages(testChapter(repository.source), null)
            }
        }
        assertEquals(emptySet<String>(), ops)
    }

    @Test
    fun `a request that runs while another one takes the source to a foreign address and back is not counted`() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var isFirst = true
        val repository = mirroredRepository("home.example") {
            if (isFirst) {
                isFirst = false
                started.complete(Unit)
                release.await()
            } else {
                error("down")
            }
        }
        val pages = async(Dispatchers.Default + ProbeOrigin.User) { repository.getPages(testChapter(repository.source), null) }
        started.await()
        withContext(ProbeOrigin.User) { runCatching { repository.getDetails(testContent(repository.source)) } }
        assertEquals("site.test", repository.domain)
        release.complete(Unit)
        assertEquals(1, pages.await().size)
        assertEquals(emptyList<Any>(), counts())
    }

    private fun mihon(isSelfHosted: Boolean): MihonMangaRepository {
        val upstream = mockk<HttpSource>(
            moreInterfaces = if (isSelfHosted) arrayOf(eu.kanade.tachiyomi.source.UnmeteredSource::class) else emptyArray(),
        ) {
            every { id } returns if (isSelfHosted) 7001L else 7002L
            every { name } returns "Site"
            every { lang } returns "en"
            every { baseUrl } returns "https://site.test"
            every { supportsLatest } returns false
        }
        return MihonMangaRepository(MihonMangaSource(upstream, "test.mihon"), emptyContentCache(), table.tracker, scope)
    }

    private fun aniyomi(isSelfHosted: Boolean): AniyomiAnimeRepository {
        val upstream = mockk<AnimeHttpSource>(
            moreInterfaces = if (isSelfHosted) arrayOf(eu.kanade.tachiyomi.animesource.UnmeteredSource::class) else emptyArray(),
        ) {
            every { id } returns if (isSelfHosted) 7003L else 7004L
            every { name } returns "Site"
            every { lang } returns "en"
            every { baseUrl } returns "https://site.test"
            every { supportsLatest } returns false
        }
        return AniyomiAnimeRepository(AniyomiAnimeSource(upstream, "test.aniyomi"), emptyContentCache(), table.tracker, scope)
    }

    @Test
    fun `self-hosted extension sources are never measured`() {
        assertEquals(emptySet<String>(), visit(mihon(isSelfHosted = true)))
        assertEquals(emptySet<String>(), visit(aniyomi(isSelfHosted = true)))
        // The same requests, all of them failing here, do count for a public source.
        assertTrue(visit(mihon(isSelfHosted = false)).containsAll(setOf("search", "details", "content")))
        assertTrue(visit(aniyomi(isSelfHosted = false)).containsAll(setOf("search", "details", "content")))
    }

    @Test
    fun `an extension source at an address the reader typed is never measured`() {
        val repository = mihon(isSelfHosted = false)
        val preferences = InMemorySharedPreferences()
        preferences.edit().putString(MihonSourceAddressOverride.KEY, "home.example").apply()
        MihonSourceAddressOverride.apply(repository.source, preferences)
        try {
            assertFalse(repository.isProbeEligible())
            assertEquals(emptySet<String>(), visit(repository))
        } finally {
            MihonSourceAddressOverride.reset(repository.source)
        }
        assertTrue(repository.isProbeEligible())
    }

    // ---- The reader's network

    @Test
    fun `an outage blames no source, also with the offline check turned off`() = runBlocking {
        var isConnected = true
        val network = mockk<Network>()
        val capabilities = mockk<NetworkCapabilities> { every { hasCapability(any()) } returns true }
        val manager = mockk<ConnectivityManager> {
            every { activeNetwork } answers { if (isConnected) network else null }
            every { getNetworkCapabilities(any()) } answers { if (firstArg<Network?>() != null) capabilities else null }
        }
        val state = NetworkState(manager, mockk { every { isOfflineCheckDisabled } returns true })
        val tracker = SourceProbeTracker(table.recorder, { state.isInternetVerified })
        suspend fun open(name: String) {
            val repository = ScriptedRepository(testSource(name), tracker, scope, details = {
                if (isConnected) it else throw UnknownHostException(name)
            })
            runCatching { withContext(ProbeOrigin.User) { repository.getDetails(testContent(repository.source)) } }
        }
        open("BEFORE")
        isConnected = false
        assertTrue(state.isValidated, "what the reader's setting makes of it")
        assertFalse(state.isInternetVerified)
        repeat(20) {
            now += 5_000
            open("SITE$it")
        }
        now += 60_000
        isConnected = true
        open("AFTER")
        val rows = table.rows()
        assertEquals(setOf("BEFORE", "AFTER"), rows.map { it.source }.toSet())
        assertEquals(0, rows.sumOf { it.fail })
    }

    // ---- Accounts

    /** Counts what it is asked; a real one may go to the site for its answer. */
    private class CountingAuth(private val answer: () -> Boolean) : ContentParserAuthProvider, MangaParserAuthProvider {
        val calls = AtomicInteger()
        override val authUrl = "https://site.test/login"
        override suspend fun isAuthorized(): Boolean {
            calls.incrementAndGet()
            return answer()
        }

        override suspend fun getUsername(): String {
            calls.incrementAndGet()
            return "reader"
        }
    }

    private fun openBehindCheck(auth: CountingAuth?, isKotatsu: Boolean): List<List<Any>> {
        val repository = if (isKotatsu) {
            kotatsuRepository(auth = { auth }) { throw InteractiveActionRequiredException(testSource("KT"), "https://site.test") }
        } else {
            val source = testSource("NATIVE")
            val parser = mockk<ContentParser>(relaxed = true) {
                every { this@mockk.source } returns source
                every { configKeyDomain } returns ConfigKey.Domain("site.test")
                every { domain } returns "site.test"
                every { authorizationProvider } returns auth
                coEvery { getPages(any()) } throws InteractiveActionRequiredException(source, "https://site.test")
            }
            ParserContentRepository(
                parser, mockk { every { isEnabled } returns false }, emptyContentCache(), table.tracker, scope,
            )
        }
        runBlocking {
            withContext(ProbeOrigin.User) { runCatching { repository.getPages(testChapter(repository.source), null) } }
        }
        return counts().also { runBlocking { table.recorder.clear() } }
    }

    @Test
    fun `judging a failure never asks the source about its login, and an unknown login is no challenge`() {
        for (isKotatsu in listOf(false, true)) {
            for (answer in listOf<() -> Boolean>({ true }, { false }, { error("offline") })) {
                val auth = CountingAuth(answer)
                assertEquals(emptyList<Any>(), openBehindCheck(auth, isKotatsu))
                assertEquals(0, auth.calls.get())
            }
            // Without accounts there is nothing else it could have been.
            assertEquals(listOf(listOf("content", 0, 0, 0, 1)), openBehindCheck(null, isKotatsu))
        }
    }

    // ---- Chapters

    @OptIn(org.koitharu.kotatsu.parsers.InternalParsersApi::class)
    private fun kotatsuRepository(
        domain: () -> String = { "site.test" },
        auth: () -> MangaParserAuthProvider? = { null },
        pageUrl: suspend () -> String = { error("not asked") },
        pages: suspend () -> List<String>,
    ): KotatsuParserRepository {
        val source = object : MangaSource {
            override val name = "KT"
            override val locale = "en"
            override val contentType = org.koitharu.kotatsu.parsers.model.ContentType.NOVEL
        }
        val parser = mockk<MangaParser>(relaxed = true) {
            every { this@mockk.source } returns source
            every { availableSortOrders } returns setOf(org.koitharu.kotatsu.parsers.model.SortOrder.POPULARITY)
            every { filterCapabilities } returns MangaListFilterCapabilities()
            every { configKeyDomain } returns org.koitharu.kotatsu.parsers.config.ConfigKey.Domain("site.test")
            every { this@mockk.domain } answers { domain() }
            every { authorizationProvider } answers { auth() }
            coEvery { getPages(any()) } coAnswers {
                pages().mapIndexed { index, url -> MangaPage(index + 1L, url, null, source) }
            }
            coEvery { getPageUrl(any()) } coAnswers { pageUrl() }
        }
        val remembered = ConcurrentHashMap<String, SafeDeferred<List<ContentPage>>>()
        val cache = mockk<MemoryContentCache>(relaxed = true) {
            coEvery { getPages(any(), any()) } coAnswers { remembered[secondArg<String>()]?.awaitOrNull() }
            every { putPages(any(), any(), any()) } answers { remembered[secondArg()] = thirdArg() }
        }
        return KotatsuParserRepository(parser, KotatsuParserSource(source), mockk(relaxed = true), cache, table.tracker, scope)
    }

    /**
     * What NovelReaderActivity does with a chapter it has no text of: one operation, first the pages (to recognise
     * e-books), then the loader, which is not handed the pages of a Kotatsu source.
     */
    private suspend fun openLikeTheReader(repository: KotatsuParserRepository, betweenBoth: () -> Unit = {}): List<String> =
        ContentProbeOperation.run {
            val chapter = testChapter(repository.source, url = "https://site.test/1")
            withUserProbeOrigin(true) { repository.getPages(chapter) }
            betweenBoth()
            loadLikeTheReader(repository)
        }

    private suspend fun loadLikeTheReader(repository: KotatsuParserRepository): List<String> =
        novelContentLoader().loadChapterContentFlow(
            repository = repository,
            chapter = testChapter(repository.source, url = "https://site.test/1"),
            forceRefresh = true,
            probeOrigin = ProbeOrigin.User,
        ).toList()

    private val twoPages = listOf("data:text/html,<p>One</p>", "data:text/html,<p>Two</p>")

    @Test
    fun `a Kotatsu chapter of several pages counts once, by the request that got them`() = runBlocking {
        var requests = 0
        val opened = kotatsuRepository { requests++; twoPages }
        assertTrue(openLikeTheReader(opened).isNotEmpty())
        assertEquals(1, requests, "the loader got them from the cache")
        assertEquals(listOf(listOf("content", 1, 0, 0, 0)), counts())
        // All of it from memory now.
        openLikeTheReader(opened)
        assertEquals(listOf(listOf("content", 1, 0, 0, 0)), counts())
        table.recorder.clear()

        // The same when the loader is the first to ask.
        assertTrue(loadLikeTheReader(kotatsuRepository { twoPages }).isNotEmpty())
        assertEquals(listOf(listOf("content", 1, 0, 0, 0)), counts())
    }

    @Test
    fun `a Kotatsu chapter whose text cannot be resolved failed, though its page list arrived`() = runBlocking {
        val body = java.util.Base64.getEncoder().encodeToString("<p>Text</p>".toByteArray())
        val good = kotatsuRepository(pageUrl = { "data:text/html;base64,$body" }) { listOf("https://site.test/1") }
        assertTrue(openLikeTheReader(good).isNotEmpty())
        assertEquals(listOf(listOf("content", 1, 0, 0, 0)), counts())
        table.recorder.clear()
        runCatching { openLikeTheReader(kotatsuRepository(pageUrl = { error("broken") }) { listOf("https://site.test/1") }) }
        assertEquals(listOf(listOf("content", 0, 1, 0, 0)), counts())
    }

    @Test
    fun `pages already found do not count once the source has moved to a foreign address`() = runBlocking {
        var domain = "site.test"
        val repository = kotatsuRepository(domain = { domain }) { twoPages }
        openLikeTheReader(repository) { domain = "home.example" }
        assertEquals(emptyList<Any>(), counts())
    }

    private fun novelContentLoader() = NovelContentLoader(
        cache = mockk(relaxed = true),
        epubStorageManager = mockk(relaxed = true),
        mangaDatabase = mockk(relaxed = true),
        epubContentCache = mockk(relaxed = true),
        appContext = mockk(relaxed = true),
        textProcessor = object : NovelTextProcessor {
            override suspend fun process(text: String, context: NovelTextContext) = ProcessedNovelText(text, "test")
        },
    )

    private fun openChapter(
        priority: Int = RequestPriority.FOREGROUND,
        origin: ProbeOrigin? = ProbeOrigin.User,
        pages: suspend () -> List<ContentPage> = { emptyList() },
        text: (suspend () -> NovelChapterContent)? = null,
    ) = runBlocking {
        val source = testSource("NOVELS", ContentType.NOVEL)
        val loader = novelContentLoader()
        val repository = ScriptedRepository(source, table.tracker, scope, pages = pages, text = text)
        runCatching {
            loader.loadChapterContentFlow(
                repository = repository,
                chapter = testChapter(source, url = "https://novels.test/1"),
                forceRefresh = true,
                priority = priority,
                probeOrigin = origin,
            ).toList()
        }
        counts().also { table.recorder.clear() }
    }

    private fun htmlPage() = ContentPage(1, "data:text/html,<p>Text</p>", null, testSource("NOVELS", ContentType.NOVEL))

    @Test
    fun `a novel chapter counts once, and only when the reader opened it`() {
        val text: suspend () -> NovelChapterContent = { NovelChapterContent(html = "<p>Text</p>") }
        assertEquals(listOf(listOf("content", 1, 0, 0, 0)), openChapter(text = text))
        assertEquals(emptyList<Any>(), openChapter(priority = RequestPriority.BACKGROUND, text = text))
        assertEquals(emptyList<Any>(), openChapter(origin = null, text = text))
    }

    @Test
    fun `text and the pages it falls back to are one operation`() {
        val broken: suspend () -> NovelChapterContent = { error("no text") }
        assertEquals(listOf(listOf("content", 1, 0, 0, 0)), openChapter(text = broken, pages = { listOf(htmlPage()) }))
        assertEquals(listOf(listOf("content", 0, 1, 0, 0)), openChapter(text = broken, pages = { error("no pages") }))
        assertEquals(listOf(listOf("content", 1, 0, 0, 0)), openChapter(pages = { listOf(htmlPage()) }))
        assertEquals(
            emptyList<Any>(),
            openChapter(priority = RequestPriority.BACKGROUND, text = broken, pages = { listOf(htmlPage()) }),
        )
    }

    // ---- Cloudstream playback

    private class PlaybackApi(private val links: suspend (String, (ExtractorLink) -> Unit) -> Unit) : MainAPI() {
        /** Runs once, the next time the name is read: a load logs it before it looks at the remembered links. */
        val onNextNameRead = AtomicReference<(() -> Unit)?>()
        override var name = "PlaybackProbes"
            get() {
                onNextNameRead.getAndSet(null)?.invoke()
                return field
            }
        override var mainUrl = "https://example.test"
        override suspend fun loadLinks(
            data: String,
            isCasting: Boolean,
            subtitleCallback: (SubtitleFile) -> Unit,
            callback: (ExtractorLink) -> Unit,
        ): Boolean {
            links(data, callback)
            return true
        }
    }

    private suspend fun link(url: String) = newExtractorLink("Server", "Server", url, ExtractorLinkType.M3U8)

    private fun cloudstream(links: suspend (String, (ExtractorLink) -> Unit) -> Unit) = CloudstreamContentRepository(
        CloudstreamSource(PlaybackApi(links), "test.cs3", "test.probes"),
        emptyContentCache(), mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), table.tracker, scope,
    )

    private fun episode(repository: CloudstreamContentRepository, id: Long) =
        testChapter(repository.source, id, "https://example.test/episode/$id")

    private fun play(id: Long, times: Int = 1, links: suspend (String, (ExtractorLink) -> Unit) -> Unit) = runBlocking {
        val repository = cloudstream(links)
        val chapter = episode(repository, id)
        repeat(times) {
            withTimeoutOrNull(2_000) {
                runCatching { repository.getPlaybackEvents(chapter).flowOn(ProbeOrigin.User).collect {} }
            }
        }
        counts().also { table.recorder.clear() }
    }

    @Test
    fun `an episode counts once by its first playable link`() {
        assumeFalse(EditionProfile.isPure)
        val good: suspend (String, (ExtractorLink) -> Unit) -> Unit = { data, callback ->
            callback(link("$data/a.m3u8"))
            callback(link("$data/b.m3u8"))
        }
        assertEquals(listOf(listOf("content", 1, 0, 0, 0)), play(1, links = good))
        assertEquals(listOf(listOf("content", 1, 0, 0, 0)), play(2, times = 3, links = good), "remembered links are no request")
        assertEquals(listOf(listOf("content", 1, 0, 0, 0)), play(3) { data, callback ->
            callback(link("$data/a.m3u8"))
            error("a later server is down")
        })
    }

    @Test
    fun `an episode without links is empty, a broken plugin failed and leaving says nothing`() {
        assumeFalse(EditionProfile.isPure)
        assertEquals(listOf(listOf("content", 1, 0, 1, 0)), play(4) { _, callback -> callback(link("")) })
        assertEquals(listOf(listOf("content", 0, 1, 0, 0)), play(5) { _, _ -> error("broken extractor") })
        assertEquals(emptyList<Any>(), play(6) { _, _ -> awaitCancellation() })
    }

    @Test
    fun `one flow collected again replays its links and counts once`() = runBlocking {
        assumeFalse(EditionProfile.isPure)
        val requests = AtomicInteger()
        val repository = cloudstream { data, callback ->
            requests.incrementAndGet()
            callback(link("$data/a.m3u8"))
        }
        val chapter = episode(repository, 7)
        val events = repository.getPlaybackEvents(chapter).flowOn(ProbeOrigin.User)
        assertEquals(1, events.toList().size)
        assertEquals(listOf(listOf("content", 1, 0, 0, 0)), counts())
        assertEquals(1, events.toList().size)
        withContext(ProbeOrigin.User) { assertEquals(1, repository.getPlaybackLinks(chapter).size) }
        assertEquals(1, requests.get())
        assertEquals(listOf(listOf("content", 1, 0, 0, 0)), counts())
    }

    @Test
    fun `asking to forget the links does so once and only when the flow is collected`() = runBlocking {
        assumeFalse(EditionProfile.isPure)
        val requests = AtomicInteger()
        val repository = cloudstream { data, callback ->
            requests.incrementAndGet()
            callback(link("$data/a.m3u8"))
        }
        val chapter = episode(repository, 8)
        repository.getPlaybackEvents(chapter).flowOn(ProbeOrigin.User).toList()
        val fresh = repository.getPlaybackEvents(chapter, clearCache = true).flowOn(ProbeOrigin.User)
        // Only built so far: what is remembered is still there for others.
        repository.getPlaybackEvents(chapter).flowOn(ProbeOrigin.User).toList()
        assertEquals(1, requests.get())
        fresh.toList()
        assertEquals(2, requests.get())
        assertEquals(1, fresh.toList().size)
        assertEquals(2, requests.get())
        assertEquals(listOf(listOf("content", 2, 0, 0, 0)), counts(), "one for each request")
    }

    @Test
    fun `an episode collected twice at the same time counts once and both get its links`() = runBlocking {
        assumeFalse(EditionProfile.isPure)
        val requests = AtomicInteger()
        val isFirstAsking = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val repository = cloudstream { data, callback ->
            if (requests.incrementAndGet() == 1) {
                isFirstAsking.complete(Unit)
                release.await()
            }
            callback(link("$data/a.m3u8"))
        }
        val events = repository.getPlaybackEvents(episode(repository, 9)).flowOn(ProbeOrigin.User)
        val first = async(Dispatchers.Default) { events.toList() }
        isFirstAsking.await()
        // The second one overtakes the first and remembers the link before it.
        assertEquals(1, events.toList().size)
        assertEquals(emptyList<Any>(), counts())
        release.complete(Unit)
        assertEquals(1, first.await().size)
        assertEquals(2, requests.get())
        assertEquals(listOf(listOf("content", 1, 0, 0, 0)), counts())
        // Neither is in the way of a later one.
        repository.getPlaybackEvents(episode(repository, 9), clearCache = true).flowOn(ProbeOrigin.User).toList()
        assertEquals(listOf(listOf("content", 2, 0, 0, 0)), counts())
    }

    @Test
    fun `a flow that forgets the links does so once, also when another collector overtakes the first`() = runBlocking {
        assumeFalse(EditionProfile.isPure)
        for ((id, isRemembered) in listOf(10L to false, 11L to true)) {
            val requests = AtomicInteger()
            val repository = cloudstream { data, callback ->
                callback(link("$data/${requests.incrementAndGet()}.m3u8"))
            }
            val chapter = episode(repository, id)
            suspend fun Flow<CloudstreamPlaybackEvent>.urls() =
                flowOn(ProbeOrigin.User).toList().map { (it as CloudstreamPlaybackEvent.Link).page.url }

            if (isRemembered) assertEquals(listOf("${chapter.url}/1.m3u8"), repository.getPlaybackEvents(chapter).urls())
            table.recorder.clear()
            requests.set(if (isRemembered) 1 else 0)
            val fresh = repository.getPlaybackEvents(chapter, clearCache = true)
            // The first collector has started but not reached the remembered links; the second one runs to its end there.
            var overtaking: List<String>? = null
            (repository.source.api as PlaybackApi).onNextNameRead.set { overtaking = runBlocking { fresh.urls() } }
            val first = fresh.urls()

            val expected = listOf("${chapter.url}/${if (isRemembered) 2 else 1}.m3u8")
            assertEquals(expected, overtaking, "not what should have been forgotten, remembered=$isRemembered")
            assertEquals(expected, first, "what the other one just found stays, remembered=$isRemembered")
            assertEquals(if (isRemembered) 2 else 1, requests.get())
            assertEquals(listOf(listOf("content", 1, 0, 0, 0)), counts())
        }
    }
}
