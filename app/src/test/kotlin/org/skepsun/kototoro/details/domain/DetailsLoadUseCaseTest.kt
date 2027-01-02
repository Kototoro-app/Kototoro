package org.skepsun.kototoro.details.domain

import android.text.Html
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.model.TestContentSource
import org.skepsun.kototoro.core.nav.ContentIntent
import org.skepsun.kototoro.core.os.NetworkState
import org.skepsun.kototoro.core.parser.ContentDataRepository
import org.skepsun.kototoro.core.parser.ContentRepository
import org.skepsun.kototoro.core.parser.ParserContentRepository
import org.skepsun.kototoro.core.source.MihonModelRules
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.details.data.ContentDetails
import org.skepsun.kototoro.explore.domain.RecoverContentUseCase
import org.skepsun.kototoro.local.data.LocalMangaRepository
import org.skepsun.kototoro.local.domain.model.LocalContent
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentChapter
import org.skepsun.kototoro.parsers.model.ContentPage
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.model.ContentType
import java.io.File

class DetailsLoadUseCaseTest {

	private val dataRepository = mockk<ContentDataRepository>()
	private val localContentRepository = mockk<LocalMangaRepository>()
	private val repositoryFactory = mockk<ContentRepository.Factory>()
	private val recoverUseCase = mockk<RecoverContentUseCase>()
	private val networkState = mockk<NetworkState>()
	private val database = mockk<MangaDatabase>(relaxed = true)
	private val useCase = DetailsLoadUseCase(
		mangaDataRepository = dataRepository,
		localContentRepository = localContentRepository,
		mangaRepositoryFactory = repositoryFactory,
		recoverUseCase = recoverUseCase,
		imageGetter = mockk<Html.ImageGetter>(relaxed = true),
		networkState = networkState,
		mangaDatabase = database,
	)

	@Test
	fun `initial seed keeps reading source before network details arrive`() = runTest {
		val seed = content(id = 1L, title = "Seed")
		val remote = content(id = 1L, title = "Remote")
		val repository = mockk<ContentRepository>()
		coEvery { dataRepository.resolveIntent(any(), withChapters = true) } returns seed
		coEvery { dataRepository.resolveStoredContent(seed) } returns seed
		coEvery { dataRepository.getOverride(seed.id) } returns null
		coEvery { localContentRepository.findSavedContent(seed, withDetails = true) } returns null
		coEvery { dataRepository.findContentById(seed.id, withChapters = true) } returns null
		every { networkState.isOfflineOrRestricted() } returns false
		every { repositoryFactory.create(TestContentSource) } returns repository
		coEvery { repository.getDetails(seed) } returns remote
		coEvery { dataRepository.updateContentSnapshot(remote) } returns remote

		val emissions = useCase(ContentIntent.of(seed), force = false).toList()

		assertEquals(listOf("Seed", "Remote"), emissions.map { it.toContent().title })
		assertEquals(listOf("TEST", "TEST"), emissions.map { it.toContent().source.name })
	}

	@Test
	fun `offline reader without downloads still receives the cached chapters first`() = runTest {
		val seed = content(id = 7L, title = "Seed")
		coEvery { dataRepository.resolveIntent(any(), withChapters = true) } returns seed
		coEvery { dataRepository.resolveStoredContent(seed) } returns seed
		coEvery { dataRepository.getOverride(seed.id) } returns null
		coEvery { localContentRepository.findSavedContent(seed, withDetails = true) } returns null
		coEvery { dataRepository.findContentById(seed.id, withChapters = true) } coAnswers { awaitCancellation() }
		every { networkState.isOfflineOrRestricted() } returns true

		val first = useCase(ContentIntent.of(seed), force = false, preferDownloads = true).first()

		assertEquals(seed.chapters, first.toContent().chapters)
		assertTrue(!first.isLoaded)
	}

	@Test
	fun `offline reader with downloads waits for them before emitting`() = runTest {
		val seed = content(id = 8L, title = "Seed")
		val saved = mockk<LocalContent>(relaxed = true) {
			every { manga } returns seed
		}
		coEvery { dataRepository.resolveIntent(any(), withChapters = true) } returns seed
		coEvery { dataRepository.resolveStoredContent(seed) } returns seed
		coEvery { dataRepository.getOverride(seed.id) } returns null
		coEvery { dataRepository.findContentById(seed.id, withChapters = true) } returns null
		coEvery { localContentRepository.findSavedContent(seed, withDetails = true) } returns saved
		every { networkState.isOfflineOrRestricted() } returns true

		val emissions = useCase(ContentIntent.of(seed), force = false, preferDownloads = true).toList()

		assertSame(saved, emissions.single().local)
		coVerify(exactly = 1) { localContentRepository.findSavedContent(seed, withDetails = true) }
	}

    @Test
    fun `online reader gets indexed downloads with the first details`() = runTest {
        val seed = content(id = 9L, title = "Seed")
        val saved = downloads(seed, seed.chapters.orEmpty().single().copy(url = "file:///9/90.cbz"))
        online(seed, saved)

        val first = useCase(ContentIntent.of(seed), force = false, preferDownloads = true).first()

        assertSame(saved, first.local)
        assertEquals(listOf("file:///9/90.cbz"), first.toContent().chapters?.map { it.url })
    }

    @Test
    fun `online reader without indexed downloads does not wait for a storage scan`() = runTest {
        val seed = content(id = 10L, title = "Seed")
        online(seed, indexed = null)

        val first = useCase(ContentIntent.of(seed), force = false, preferDownloads = true).first()

        assertEquals(seed.chapters, first.toContent().chapters)
    }

    @Test
    fun `online reader does not wait for storage that does not answer`() = runTest {
        val seed = content(id = 14L, title = "Seed")
        val saved = downloads(seed, seed.chapters.orEmpty().single().copy(url = "file:///14/140.cbz"))
        val storage = CompletableDeferred<LocalContent?>()
        online(seed, indexed = null)
        coEvery { localContentRepository.findIndexedContent(seed) } coAnswers { storage.await() }
        coEvery { dataRepository.findContentById(seed.id, withChapters = true) } returns seed

        val emissions = useCase(ContentIntent.of(seed), force = false, preferDownloads = true)
            .onEach { storage.complete(saved) }
            .take(2)
            .toList()

        assertEquals(listOf(null, saved), emissions.map { it.local })
        assertEquals(seed.chapters, emissions.first().toContent().chapters)
        coVerify(exactly = 1) { localContentRepository.findIndexedContent(seed) }
        coVerify(exactly = 0) { localContentRepository.findSavedContent(any(), any()) }
    }

    @Test
    fun `a replaced chapter does not hold back the other downloads`() = runTest {
        // The source gave chapter 2 another ID since it was downloaded. That download takes the place of the listed one.
        val seed = content(id = 11L, title = "Seed").let {
            val chapter = it.chapters.orEmpty().single()
            it.copy(chapters = listOf(chapter, chapter.copy(id = 112L, number = 2f, title = "Two", url = "/chapter/112")))
        }
        val (one, two) = seed.chapters.orEmpty()
        val saved = listOf(one.copy(url = "file:///11/1.cbz"), two.copy(id = 111L, url = "file:///11/2.cbz"))
        online(seed, LocalContent(seed.copy(chapters = saved), File("downloads")))

        val first = useCase(ContentIntent.of(seed), force = false, preferDownloads = true).first()

        assertEquals(
            listOf(one.id to "file:///11/1.cbz", 111L to "file:///11/2.cbz"),
            first.toContent().chapters?.map { it.id to it.url },
        )
        // A reading position in the listed chapter must still be found, or the reader would start over.
        assertEquals(111L, first.chapterInPlaceOf(112L)?.id)
        assertEquals(one.id, first.chapterInPlaceOf(one.id)?.id)
        assertEquals(null, first.chapterInPlaceOf(999L))
    }

    @Test
    fun `one downloaded version of a chapter leaves the other one to the source`() = runTest {
        val seed = content(id = 13L, title = "Seed").let {
            val chapter = it.chapters.orEmpty().single()
            it.copy(chapters = listOf(chapter, chapter.copy(id = 131L, url = "/chapter/other", scanlator = "Other")))
        }
        online(seed, downloads(seed, seed.chapters.orEmpty().last().copy(url = "file:///13/131.cbz")))

        val first = useCase(ContentIntent.of(seed), force = false, preferDownloads = true).first()

        assertEquals(
            listOf(seed.chapters.orEmpty().first().url, "file:///13/131.cbz"),
            first.toContent().chapters?.map { it.url },
        )
    }

    @Test
    fun `details page still shows the stored details before looking for downloads`() = runTest {
        val seed = content(id = 12L, title = "Seed")
        online(seed, downloads(seed, seed.chapters.orEmpty().single().copy(url = "file:///12/120.cbz")))

        assertEquals(null, useCase(ContentIntent.of(seed), force = false).first().local)
        coVerify(exactly = 0) { localContentRepository.findIndexedContent(any()) }
    }

    /** A scan of the storage never ends here, so a test that waits for one times out. */
    private fun online(seed: Content, indexed: LocalContent?) {
        coEvery { dataRepository.resolveIntent(any(), withChapters = true) } returns seed
        coEvery { dataRepository.resolveStoredContent(seed) } returns seed
        coEvery { dataRepository.getOverride(seed.id) } returns null
        coEvery { dataRepository.findContentById(seed.id, withChapters = true) } coAnswers { awaitCancellation() }
        coEvery { localContentRepository.findSavedContent(seed, withDetails = true) } coAnswers { awaitCancellation() }
        coEvery { localContentRepository.findIndexedContent(seed) } returns indexed
        every { networkState.isOfflineOrRestricted() } returns false
    }

    private fun downloads(content: Content, chapter: ContentChapter) =
        LocalContent(content.copy(chapters = listOf(chapter)), File("downloads"))

	@Test
	fun `complete cached snapshot retains its source identity`() {
		val cached = content(id = 3L, title = "Cached", description = "cached description")

		assertTrue(cached.hasCompleteDetailsSnapshot())
		assertEquals(TestContentSource.name, cached.source.name)
	}

	@Test
	fun `refresh stores and emits the network source`() = runTest {
		val seed = content(id = 2L, title = "Seed")
		val remote = content(id = 2L, title = "Remote")
		val repository = mockk<ContentRepository>()
		coEvery { dataRepository.resolveIntent(any(), withChapters = true) } returns seed
		coEvery { dataRepository.resolveStoredContent(seed) } returns seed
		coEvery { dataRepository.getOverride(seed.id) } returns null
		coEvery { localContentRepository.findSavedContent(seed, withDetails = true) } returns null
		every { repositoryFactory.create(TestContentSource) } returns repository
		coEvery { repository.getDetails(seed) } returns remote
		coEvery { dataRepository.updateContentSnapshot(remote) } returns remote

		val emissions = useCase(ContentIntent.of(seed), force = true).toList()

		assertSame(remote.source, emissions.last().toContent().source)
		coVerify(exactly = 1) { dataRepository.updateContentSnapshot(remote) }
	}

	@Test
	fun `missing manga cover falls back to first page of first chapter`() = runTest {
		val seed = content(id = 4L, title = "Seed", source = TestMangaSource)
		val remote = content(id = 4L, title = "Remote", source = TestMangaSource)
		val repository = mockk<ContentRepository>()
		val firstChapter = remote.chapters.orEmpty().first()
		val firstPage = ContentPage(
			id = 1L,
			url = "/page/1",
			preview = null,
			source = TestMangaSource,
		)
		coEvery { dataRepository.resolveIntent(any(), withChapters = true) } returns seed
		coEvery { dataRepository.resolveStoredContent(seed) } returns seed
		coEvery { dataRepository.getOverride(seed.id) } returns null
		coEvery { localContentRepository.findSavedContent(seed, withDetails = true) } returns null
		every { repositoryFactory.create(TestMangaSource) } returns repository
		coEvery { repository.getDetails(seed) } returns remote
		coEvery { repository.getPages(firstChapter) } returns listOf(firstPage)
		coEvery { repository.getPageUrl(firstPage) } returns "https://example.org/page/1.jpg"
		coEvery { dataRepository.updateContentSnapshot(any()) } answers { firstArg() }

		val result = useCase(ContentIntent.of(seed), force = true).toList().last().toContent()

		assertEquals("https://example.org/page/1.jpg", result.coverUrl)
		assertEquals("https://example.org/page/1.jpg", result.largeCoverUrl)
		coVerify(exactly = 1) { repository.getPages(firstChapter) }
	}

	@Test
	fun `existing manga cover does not request chapter pages`() = runTest {
		val seed = content(id = 5L, title = "Seed", source = TestMangaSource)
		val remote = content(
			id = 5L,
			title = "Remote",
			coverUrl = "https://example.org/cover.jpg",
			source = TestMangaSource,
		)
		val repository = mockk<ContentRepository>()
		coEvery { dataRepository.resolveIntent(any(), withChapters = true) } returns seed
		coEvery { dataRepository.resolveStoredContent(seed) } returns seed
		coEvery { dataRepository.getOverride(seed.id) } returns null
		coEvery { localContentRepository.findSavedContent(seed, withDetails = true) } returns null
		every { repositoryFactory.create(TestMangaSource) } returns repository
		coEvery { repository.getDetails(seed) } returns remote
		coEvery { dataRepository.updateContentSnapshot(remote) } returns remote

		val result = useCase(ContentIntent.of(seed), force = true).toList().last().toContent()

		assertEquals("https://example.org/cover.jpg", result.coverUrl)
		coVerify(exactly = 0) { repository.getPages(any()) }
	}

	@Test
	fun `complete cached manga resolves and stores first page cover without refreshing details`() = runTest {
		val cached = content(
			id = 6L,
			title = "Cached",
			description = "Cached description",
			source = TestMangaSource,
		)
		val repository = mockk<ContentRepository>()
		val firstChapter = cached.chapters.orEmpty().first()
		val firstPage = ContentPage(
			id = 1L,
			url = "/page/1",
			preview = null,
			source = TestMangaSource,
		)
		coEvery { dataRepository.resolveIntent(any(), withChapters = true) } returns cached
		coEvery { dataRepository.resolveStoredContent(cached) } returns cached
		coEvery { dataRepository.getOverride(cached.id) } returns null
		coEvery { localContentRepository.findSavedContent(cached, withDetails = true) } returns null
		coEvery { dataRepository.findContentById(cached.id, withChapters = true) } returns cached
		every { networkState.isOfflineOrRestricted() } returns false
		every { repositoryFactory.create(TestMangaSource) } returns repository
		coEvery { repository.getPages(firstChapter) } returns listOf(firstPage)
		coEvery { repository.getPageUrl(firstPage) } returns "https://example.org/cached-page.jpg"
		coEvery { dataRepository.updateContentSnapshot(any()) } answers { firstArg() }

		val result = useCase(ContentIntent.of(cached), force = false).toList().last().toContent()

		assertEquals("https://example.org/cached-page.jpg", result.coverUrl)
		coVerify(exactly = 0) { repository.getDetails(any()) }
		coVerify(exactly = 1) { dataRepository.updateContentSnapshot(any()) }
	}

    @Test
    fun `damaged Komiic identity is repaired before the reader receives cached chapters`() = runTest {
        val damaged = content(id = 42L, title = "Saved comic", source = KomiicSource).let {
            it.copy(url = "", publicUrl = "", chapters = it.chapters?.map { chapter -> chapter.copy(branch = "12345") })
        }
        val repaired = damaged.copy(url = "12345", publicUrl = "https://komiic.cc/comic/12345")
        val parserRepository = mockk<ParserContentRepository> {
            every { domain } returns "komiic.cc"
        }
        coEvery { dataRepository.resolveIntent(any(), withChapters = true) } returns damaged
        coEvery { dataRepository.findContentById(damaged.id, withChapters = true) } returns damaged
        coEvery { dataRepository.resolveStoredContent(any()) } answers { firstArg() }
        coEvery { dataRepository.getOverride(damaged.id) } returns null
        every { repositoryFactory.create(KomiicSource) } returns parserRepository
        coEvery { dataRepository.updateContentSnapshotAtAnchor(repaired, damaged.id) } returns repaired
        coEvery { localContentRepository.findSavedContent(any(), withDetails = true) } coAnswers { awaitCancellation() }

        val first = useCase(ContentIntent.of(damaged.id), force = false).first().toContent()

        assertEquals(repaired, first)
        coVerify(exactly = 1) { dataRepository.updateContentSnapshotAtAnchor(repaired, damaged.id) }
        coVerify(exactly = 0) { dataRepository.resolveStoredContent(any()) }
    }

    @Test
    fun `blank remote identity is recovered before details receives the damaged seed`() = runTest {
        val damaged = content(id = 43L, title = "Recoverable", source = TestMangaSource)
            .copy(url = "", publicUrl = "")
        val recovered = damaged.copy(
            url = "/works/43",
            publicUrl = "https://example.org/works/43",
        )
        coEvery { dataRepository.resolveIntent(any(), withChapters = true) } returns damaged
        coEvery { recoverUseCase(damaged) } returns recovered
        coEvery { dataRepository.getOverride(recovered.id) } returns null
        coEvery { localContentRepository.findSavedContent(recovered, withDetails = true) } coAnswers {
            awaitCancellation()
        }

        val first = useCase(ContentIntent.of(damaged.id), force = false).first().toContent()

        assertEquals(recovered, first)
        coVerify(exactly = 1) { recoverUseCase(damaged) }
        coVerify(exactly = 0) { dataRepository.resolveStoredContent(any()) }
    }

    @Test
    fun `Komiic repair does not guess between different saved comic ids`() = runTest {
        val damaged = content(id = 42L, title = "Saved comic", source = KomiicSource).let {
            val chapter = it.chapters!!.single()
            it.copy(
                url = "",
                publicUrl = "",
                chapters = listOf(chapter.copy(branch = "12345"), chapter.copy(id = 421L, branch = "67890")),
            )
        }
        coEvery { dataRepository.resolveIntent(any(), withChapters = true) } returns damaged
        coEvery { dataRepository.findContentById(damaged.id, withChapters = true) } returns damaged
        coEvery { recoverUseCase(damaged) } returns null
        coEvery { dataRepository.resolveStoredContent(damaged) } returns damaged
        coEvery { dataRepository.getOverride(damaged.id) } returns null

        coEvery { localContentRepository.findSavedContent(any(), withDetails = true) } coAnswers { awaitCancellation() }

        assertEquals(damaged, useCase(ContentIntent.of(damaged.id), force = false).first().toContent())
        coVerify(exactly = 0) { dataRepository.updateContentSnapshotAtAnchor(any(), any()) }
    }

    @Test
    fun `Komiic repair never trusts chapter ids supplied only by the navigation payload`() = runTest {
        val damaged = content(id = 42L, title = "Saved comic", source = KomiicSource).let {
            it.copy(url = "", publicUrl = "", chapters = it.chapters?.map { chapter -> chapter.copy(branch = "12345") })
        }
        coEvery { dataRepository.resolveIntent(any(), withChapters = true) } returns damaged
        coEvery { dataRepository.findContentById(damaged.id, withChapters = true) } returns damaged.copy(chapters = null)
        coEvery { recoverUseCase(damaged) } returns null
        coEvery { dataRepository.resolveStoredContent(damaged) } returns damaged
        coEvery { dataRepository.getOverride(damaged.id) } returns null
        coEvery { localContentRepository.findSavedContent(any(), withDetails = true) } coAnswers { awaitCancellation() }

        assertEquals(damaged, useCase(ContentIntent.of(damaged), force = false).first().toContent())
        coVerify(exactly = 0) { dataRepository.updateContentSnapshotAtAnchor(any(), any()) }
    }

    @Test
    fun `Komiic public url is restored when only the comic id survived`() = runTest {
        val damaged = content(id = 42L, title = "Saved comic", source = KomiicSource).let {
            it.copy(url = "12345", publicUrl = "")
        }
        val repaired = damaged.copy(publicUrl = "https://komiic.cc/comic/12345")
        val parserRepository = mockk<ParserContentRepository> {
            every { domain } returns "komiic.cc"
        }
        coEvery { dataRepository.resolveIntent(any(), withChapters = true) } returns damaged
        coEvery { dataRepository.findContentById(damaged.id, withChapters = true) } returns damaged
        coEvery { dataRepository.resolveStoredContent(any()) } answers { firstArg() }
        coEvery { dataRepository.getOverride(damaged.id) } returns null
        every { repositoryFactory.create(KomiicSource) } returns parserRepository
        coEvery { dataRepository.updateContentSnapshotAtAnchor(repaired, damaged.id) } returns repaired
        coEvery { localContentRepository.findSavedContent(any(), withDetails = true) } coAnswers { awaitCancellation() }

        val first = useCase(ContentIntent.of(damaged.id), force = false).first().toContent()

        assertEquals(repaired, first)
        coVerify(exactly = 1) { dataRepository.updateContentSnapshotAtAnchor(repaired, damaged.id) }
    }

    @Test
    fun `Komiic repair never builds a public url from a value that is not a comic id`() = runTest {
        val damaged = content(id = 42L, title = "Saved comic", source = KomiicSource).let {
            it.copy(url = "/comic/12345", publicUrl = "")
        }
        coEvery { dataRepository.resolveIntent(any(), withChapters = true) } returns damaged
        coEvery { recoverUseCase(damaged) } returns null
        coEvery { dataRepository.resolveStoredContent(damaged) } returns damaged
        coEvery { dataRepository.getOverride(damaged.id) } returns null
        coEvery { localContentRepository.findSavedContent(any(), withDetails = true) } coAnswers { awaitCancellation() }

        assertEquals(damaged, useCase(ContentIntent.of(damaged.id), force = false).first().toContent())
        coVerify(exactly = 0) { dataRepository.updateContentSnapshotAtAnchor(any(), any()) }
    }

    @Test
    fun `Komiic repair leaves other sources alone`() = runTest {
        val damaged = content(id = 42L, title = "Saved comic", source = TestMangaSource).let {
            it.copy(url = "", publicUrl = "")
        }
        coEvery { dataRepository.resolveIntent(any(), withChapters = true) } returns damaged
        coEvery { recoverUseCase(damaged) } returns null
        coEvery { dataRepository.resolveStoredContent(damaged) } returns damaged
        coEvery { dataRepository.getOverride(damaged.id) } returns null
        coEvery { localContentRepository.findSavedContent(any(), withDetails = true) } coAnswers { awaitCancellation() }

        assertEquals(damaged, useCase(ContentIntent.of(damaged.id), force = false).first().toContent())
        coVerify(exactly = 0) { dataRepository.updateContentSnapshotAtAnchor(any(), any()) }
    }

    @Test
    fun `cached Mihon work with legacy 32-bit chapter IDs locally rekeys before first emit and refreshes once`() =
        runTest {
            val seriesUrl = "https://komga.example/api/v1/series/0S5MR89VZZ4XE"
            val bookUrl = "https://komga.example/api/v1/books/0S5MR89VZZ011"
            val collidedBookUrl = "https://komga.example/api/v1/books/0S5MR89VZZ00P"
            val legacyChapter = ContentChapter(
                id = MihonModelRules.legacyChapterId(bookUrl, MihonKomgaSource.name, seriesUrl),
                title = "Chapter 28",
                number = 28f,
                volume = 0,
                url = bookUrl,
                scanlator = null,
                uploadDate = 0L,
                branch = null,
                source = MihonKomgaSource,
            )
            val cached = content(
                id = 55L,
                title = "Quintessential Quintuplets",
                description = "Cached description",
                coverUrl = "https://komga.example/cover.jpg",
                source = MihonKomgaSource,
            ).copy(url = seriesUrl, publicUrl = seriesUrl, chapters = listOf(legacyChapter))
            val migratedChapter = legacyChapter.copy(
                id = MihonModelRules.chapterId(bookUrl, MihonKomgaSource.name, seriesUrl),
            )
            val locallyUpgraded = cached.copy(chapters = listOf(migratedChapter))
            val recoveredChapter = legacyChapter.copy(
                id = MihonModelRules.chapterId(collidedBookUrl, MihonKomgaSource.name, seriesUrl),
                title = "Chapter 17",
                number = 17f,
                url = collidedBookUrl,
            )
            val refreshed = cached.copy(chapters = listOf(recoveredChapter, migratedChapter))
            assertTrue(cached.hasLegacyExtensionChapterIds())
            assertFalse(locallyUpgraded.hasLegacyExtensionChapterIds())

            val repository = mockk<ContentRepository>()
            coEvery { dataRepository.resolveIntent(any(), withChapters = true) } returns cached
            coEvery { dataRepository.resolveStoredContent(cached) } returns cached
            coEvery { dataRepository.rekeyLegacyExtensionWorkIfNeeded(cached.id) } returns true
            every { dataRepository.hasPendingLegacyRecovery(cached.id) } returns true
            coEvery { dataRepository.findContentById(cached.id, withChapters = true) } returns locallyUpgraded
            coEvery { dataRepository.getOverride(cached.id) } returns null
            coEvery { localContentRepository.findSavedContent(locallyUpgraded, withDetails = true) } returns null
            every { networkState.isOfflineOrRestricted() } returns false
            every { repositoryFactory.create(MihonKomgaSource) } returns repository
            coEvery { repository.getDetails(locallyUpgraded) } returns refreshed
            coEvery {
                dataRepository.updateContentSnapshot(refreshed, suppressRecoveredLegacyCollisions = true)
            } returns refreshed

            val emissions = useCase(ContentIntent.of(cached), force = false).toList()

            // First emission already carries upgraded 63-bit IDs so an open reader never sees dead IDs mid-session.
            assertEquals(listOf(migratedChapter.id), emissions.first().toContent().chapters?.map { it.id })
            assertEquals(2, emissions.last().toContent().chapters?.size)
            coVerify(exactly = 1) { dataRepository.rekeyLegacyExtensionWorkIfNeeded(cached.id) }
            coVerify(exactly = 1) { repository.getDetails(locallyUpgraded) }
            coVerify(exactly = 1) {
                dataRepository.updateContentSnapshot(refreshed, suppressRecoveredLegacyCollisions = true)
            }
        }

    @Test
    fun `cached Mihon work with legacy chapter IDs emits locally upgraded IDs when refresh fails`() = runTest {
        val seriesUrl = "https://komga.example/api/v1/series/0S5MR89VZZ4XE"
        val bookUrl = "https://komga.example/api/v1/books/0S5MR89VZZ011"
        val legacyChapter = ContentChapter(
            id = MihonModelRules.legacyChapterId(bookUrl, MihonKomgaSource.name, seriesUrl),
            title = "Chapter 28",
            number = 28f,
            volume = 0,
            url = bookUrl,
            scanlator = null,
            uploadDate = 0L,
            branch = null,
            source = MihonKomgaSource,
        )
        val cached = content(
            id = 56L,
            title = "Quintessential Quintuplets",
            description = "Cached description",
            coverUrl = "https://komga.example/cover.jpg",
            source = MihonKomgaSource,
        ).copy(url = seriesUrl, publicUrl = seriesUrl, chapters = listOf(legacyChapter))
        val locallyUpgraded = cached.copy(
            chapters = listOf(
                legacyChapter.copy(id = MihonModelRules.chapterId(bookUrl, MihonKomgaSource.name, seriesUrl)),
            ),
        )
        val repository = mockk<ContentRepository>()
        coEvery { dataRepository.resolveIntent(any(), withChapters = true) } returns cached
        coEvery { dataRepository.resolveStoredContent(cached) } returns cached
        coEvery { dataRepository.rekeyLegacyExtensionWorkIfNeeded(cached.id) } returns true
        every { dataRepository.hasPendingLegacyRecovery(cached.id) } returns true
        coEvery { dataRepository.findContentById(cached.id, withChapters = true) } returns locallyUpgraded
        coEvery { dataRepository.getOverride(cached.id) } returns null
        coEvery { localContentRepository.findSavedContent(locallyUpgraded, withDetails = true) } returns null
        every { networkState.isOfflineOrRestricted() } returns false
        every { repositoryFactory.create(MihonKomgaSource) } returns repository
        coEvery { repository.getDetails(locallyUpgraded) } throws java.io.IOException("Server unreachable")

        val emissions = useCase(ContentIntent.of(cached), force = false).toList()

        assertTrue(emissions.last().isLoaded)
        assertEquals(locallyUpgraded.chapters, emissions.first().toContent().chapters)
        assertEquals(locallyUpgraded.chapters, emissions.last().toContent().chapters)
    }

    @Test
    fun `expandEpubChaptersIfNeeded remaps legacy 32-bit extension parent chapter IDs`() = runTest {
        val seriesUrl = "https://komga.example/api/v1/series/0S5MR89VZZ4XE"
        val bookUrl = "https://komga.example/api/v1/books/0S5MR89VZZ011"
        val legacyParentId = MihonModelRules.legacyChapterId(bookUrl, MihonKomgaSource.name, seriesUrl)
        val newParentId = MihonModelRules.chapterId(bookUrl, MihonKomgaSource.name, seriesUrl)
        val upgraded = content(
            id = 57L,
            title = "EPUB Series",
            description = "Cached description",
            coverUrl = "https://komga.example/cover.jpg",
            source = MihonKomgaSource,
        ).copy(
            url = seriesUrl,
            publicUrl = seriesUrl,
            chapters = listOf(
                ContentChapter(
                    id = newParentId,
                    title = "Volume 1",
                    number = 1f,
                    volume = 1,
                    url = bookUrl,
                    scanlator = null,
                    uploadDate = 0L,
                    branch = null,
                    source = MihonKomgaSource,
                ),
            ),
        )
        val legacyMapping = org.skepsun.kototoro.core.db.entity.EpubChapterMappingEntity(
            internalChapterId = legacyParentId + 1_000_001L,
            parentChapterId = legacyParentId,
            epubFilePath = "/data/files/epub/57/chapter_$legacyParentId.epub",
            epubFileName = "Volume 1",
            chapterIndex = 0,
            chapterTitle = "Prologue",
            createdAt = 1L,
        )
        val epubDao = database.getEpubChapterMappingDao()
        coEvery { epubDao.findByContentId(57L) } returns listOf(legacyMapping)
        coEvery { dataRepository.resolveIntent(any(), withChapters = true) } returns upgraded
        coEvery { dataRepository.resolveStoredContent(upgraded) } returns upgraded
        every { dataRepository.hasPendingLegacyRecovery(57L) } returns false
        coEvery { dataRepository.findContentById(57L, withChapters = true) } returns upgraded
        coEvery { dataRepository.getOverride(57L) } returns null
        coEvery { localContentRepository.findSavedContent(upgraded, withDetails = true) } returns null
        every { networkState.isOfflineOrRestricted() } returns true

        val result = useCase(ContentIntent.of(upgraded), force = false).toList().last().toContent()

        assertEquals(listOf("Prologue"), result.chapters?.map { it.title })
        coVerify(exactly = 1) { epubDao.insertAll(listOf(legacyMapping.copy(parentChapterId = newParentId))) }
    }

    @Test
    fun `offline first open of legacy Mihon work skips local rekey so next online open still auto-recovers`() =
        runTest {
            val seriesUrl = "https://komga.example/api/v1/series/0S5MR89VZZ4XE"
            val bookUrl = "https://komga.example/api/v1/books/0S5MR89VZZ011"
            val legacyChapter = ContentChapter(
                id = MihonModelRules.legacyChapterId(bookUrl, MihonKomgaSource.name, seriesUrl),
                title = "Chapter 28",
                number = 28f,
                volume = 0,
                url = bookUrl,
                scanlator = null,
                uploadDate = 0L,
                branch = null,
                source = MihonKomgaSource,
            )
            val cached = content(
                id = 58L,
                title = "Offline QQ",
                description = "Cached description",
                coverUrl = "https://komga.example/cover.jpg",
                source = MihonKomgaSource,
            ).copy(url = seriesUrl, publicUrl = seriesUrl, chapters = listOf(legacyChapter))

            coEvery { dataRepository.resolveIntent(any(), withChapters = true) } returns cached
            coEvery { dataRepository.resolveStoredContent(cached) } returns cached
            every { dataRepository.hasPendingLegacyRecovery(cached.id) } returns false
            coEvery { dataRepository.findContentById(cached.id, withChapters = true) } returns cached
            coEvery { dataRepository.getOverride(cached.id) } returns null
            coEvery { localContentRepository.findSavedContent(cached, withDetails = true) } returns null
            every { networkState.isOfflineOrRestricted() } returns true

            val emissions = useCase(ContentIntent.of(cached), force = false).toList()

            assertEquals(listOf(legacyChapter.id), emissions.first().toContent().chapters?.map { it.id })
            coVerify(exactly = 0) { dataRepository.rekeyLegacyExtensionWorkIfNeeded(any()) }
            coVerify(exactly = 0) { repositoryFactory.create(any()) }
        }

    private data object MihonKomgaSource : ContentSource {
        override val name = "MIHON_6903152116398407246"
        override val locale = "all"
        override val contentType = ContentType.MANGA
    }

    private data object KomiicSource : ContentSource {
        override val name = "KOMIIC"
        override val locale = "zh"
        override val contentType = ContentType.MANGA
    }

	private fun content(
		id: Long,
		title: String,
		description: String? = null,
		coverUrl: String? = null,
		source: ContentSource = TestContentSource,
	): Content {
		return Content(
			id = id,
			title = title,
			altTitles = emptySet(),
			url = "/$id",
			publicUrl = "https://example.org/$id",
			rating = 0f,
			contentRating = null,
			coverUrl = coverUrl,
			largeCoverUrl = null,
			tags = emptySet(),
			state = null,
			authors = emptySet(),
			description = description,
			chapters = listOf(
				ContentChapter(
					id = id * 10,
					title = "Chapter 1",
					number = 1f,
					volume = 0,
					url = "/chapter/$id",
					scanlator = null,
					uploadDate = 0L,
					branch = null,
					source = source,
				),
			),
			source = source,
		)
	}

	private data object TestMangaSource : ContentSource {
		override val name = "TEST_MANGA"
		override val locale = "en"
		override val contentType = ContentType.MANGA
	}
}
