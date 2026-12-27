package org.skepsun.kototoro.pure

import android.content.Context
import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composition
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.extensions.GlobalExtensionManager
import org.skepsun.kototoro.core.extensions.PluginContentSource
import org.skepsun.kototoro.core.extensions.PluginMangaSource
import org.skepsun.kototoro.core.model.ContentHistory
import org.skepsun.kototoro.core.model.ContentSource
import org.skepsun.kototoro.core.model.LocalMangaSource
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.ui.compose.rememberLiveSourceTitle
import org.skepsun.kototoro.core.ui.compose.resolveSourceTitleForUi
import org.skepsun.kototoro.history.domain.model.ContentWithHistory
import org.skepsun.kototoro.main.ui.compose.PureRecordsPolicy
import org.skepsun.kototoro.main.ui.compose.PureRecordsRange
import org.skepsun.kototoro.main.ui.compose.PureRecordsTimelineKind
import org.skepsun.kototoro.main.ui.compose.PureRecordsViewModel
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.parsers.model.ContentSource as ParserContentSource
import org.skepsun.kototoro.tracker.domain.model.ContentTracking
import java.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class PureRecordsSourceTitleTest {

    private val context = mockk<Context>(relaxed = true) {
        every { getString(R.string.local_storage) } returns "Local storage"
    }

    /** Same shape as a source declared by a parser JAR: an id-like name plus a `getTitle()`. */
    class JarSource(override val name: String, val title: String) : ParserContentSource {
        override val locale: String = "en"
        override val contentType: ContentType = ContentType.MANGA
    }

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        mockkObject(GlobalExtensionManager)
    }

    @AfterEach
    fun tearDown() {
        unmockkObject(GlobalExtensionManager)
        Dispatchers.resetMain()
    }

    @Test
    fun `timeline rows never carry a source key in their own text`() = runTest {
        val source = ContentSource("MIHON_2499283573021220255", ContentType.MANGA)
        val now = Instant.now()
        val viewModel = PureRecordsViewModel(
            statsRepository = mockk { every { observeDashboard(any(), any(), any()) } returns emptyFlow() },
            historyRepository = mockk {
                every { observeRecentWithHistory(any(), any()) } returns flowOf(
                    listOf(
                        ContentWithHistory(
                            manga = content(1L, source),
                            history = ContentHistory(now, now, 1L, page = 4, scroll = 0, percent = 0.5f, chaptersCount = 9),
                            entityId = null,
                            preferredLocalMangaId = null,
                        ),
                    ),
                )
            },
            bookmarksRepository = mockk { every { observeBookmarks() } returns flowOf(emptyMap()) },
            trackingRepository = mockk {
                every { observeUpdatedContent(any(), any(), any()) } returns flowOf(
                    listOf(ContentTracking(2L, null, null, content(2L, source), 7L, now, now, newChapters = 3)),
                )
            },
            localMangaRepository = mockk {
                coEvery { getAll(any(), any()) } returns listOf(content(3L, LocalMangaSource))
            },
            localContentIndex = mockk { every { observeChanges() } returns emptyFlow() },
            settings = mockk<AppSettings> {
                every { isNsfwContentDisabled } returns false
                every { observeChanges() } returns emptyFlow()
            },
        )

        viewModel.selectRange(PureRecordsRange.ALL)
        val items = viewModel.uiState.first { it.totalMangaTimelineCount == 3 }
            .groupedTimeline.flatMap { it.items }.associateBy { it.kind }

        items.values.forEach { item ->
            assertFalse(item.content.source.name in item.detail, "${item.kind}: ${item.detail}")
            assertEquals(true, item.showsSource, item.kind.name)
        }
        assertEquals("P5 · 50%", items.getValue(PureRecordsTimelineKind.HISTORY).detail)
    }

    @Test
    fun `blank source or detail leaves no dangling separator`() {
        assertEquals("MangaDex · P5", PureRecordsPolicy.subtitleOf("MangaDex", "P5"))
        assertEquals("MangaDex", PureRecordsPolicy.subtitleOf("MangaDex", ""))
        assertEquals("P5", PureRecordsPolicy.subtitleOf(null, "P5"))
    }

    @Test
    fun `uninstalled Mihon and local sources have readable fallbacks`() {
        assertEquals("Mihon", resolveSourceTitleForUi(context, ContentSource("MIHON_2499283573021220255")))
        assertEquals("Local storage", resolveSourceTitleForUi(context, LocalMangaSource))
    }

    @Test
    fun `title follows a parser that loads and unloads after the row was mapped`() = runTest {
        val contentSources = MutableStateFlow<List<PluginContentSource>>(emptyList())
        every { GlobalExtensionManager.contentSources } returns contentSources
        every { GlobalExtensionManager.mangaSources } returns MutableStateFlow<List<PluginMangaSource>>(emptyList())
        every { GlobalExtensionManager.findKotatsuParserSourceByName(any()) } returns null
        every { GlobalExtensionManager.findContentSourceByName(any()) } answers {
            contentSources.value.find { it.name == firstArg<String>() }
        }
        val source = ContentSource("LATE_SRC", ContentType.MANGA)

        val lifecycleOwner = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this).apply {
                currentState = Lifecycle.State.RESUMED
            }
        }
        val clock = BroadcastFrameClock()
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val recomposer = Recomposer(dispatcher + clock)
        val runner = launch(dispatcher + clock, CoroutineStart.UNDISPATCHED) {
            recomposer.runRecomposeAndApplyChanges()
        }
        var title = ""
        var compositions = 0
        val composition = Composition(UnitApplier, recomposer)
        composition.setContent {
            CompositionLocalProvider(
                LocalContext provides context,
                LocalLifecycleOwner provides lifecycleOwner,
            ) {
                title = rememberLiveSourceTitle(source)
                compositions++
            }
        }
        fun settle() = repeat(5) {
            testScheduler.runCurrent()
            Snapshot.sendApplyNotifications()
            testScheduler.runCurrent()
            clock.sendFrame(it.toLong())
        }

        settle()
        assertEquals("LATE_SRC", title)

        contentSources.value = listOf(PluginContentSource(JarSource("LATE_SRC", "Late Source"), "p.jar", false))
        settle()
        assertEquals("Late Source", title)

        val settled = compositions
        settle()
        assertEquals(settled, compositions, "must not keep recomposing once resolved")

        contentSources.value = emptyList()
        settle()
        assertEquals("LATE_SRC", title)

        composition.dispose()
        recomposer.cancel()
        runner.join()
    }

    private object UnitApplier : AbstractApplier<Unit>(Unit) {
        override fun insertTopDown(index: Int, instance: Unit) = Unit
        override fun insertBottomUp(index: Int, instance: Unit) = Unit
        override fun remove(index: Int, count: Int) = Unit
        override fun move(from: Int, to: Int, count: Int) = Unit
        override fun onClear() = Unit
    }

    private fun content(id: Long, source: ParserContentSource) = Content(
        id = id,
        title = "Manga $id",
        altTitles = emptySet(),
        url = "https://example.com/$id",
        publicUrl = "https://example.com/$id",
        rating = -1f,
        contentRating = null,
        coverUrl = null,
        tags = emptySet(),
        state = null,
        authors = emptySet(),
        source = source,
    )
}
