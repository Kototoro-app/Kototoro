package org.skepsun.kototoro.sourcescore

import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.skepsun.kototoro.core.library.sourcescore.SourceScoreService
import org.skepsun.kototoro.core.model.ContentSourceInfo
import org.skepsun.kototoro.core.model.getLocale
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.util.runCatchingCancellable
import org.skepsun.kototoro.sourcescore.domain.SourceRank
import org.skepsun.kototoro.sourcescore.domain.SourceQuality
import org.skepsun.kototoro.core.model.unwrap
import org.skepsun.kototoro.mihon.compat.MihonSourceAddressOverride
import org.skepsun.kototoro.mihon.model.MihonMangaSource
import org.skepsun.kototoro.aniyomi.model.AniyomiAnimeSource
import org.skepsun.kototoro.tsundoku.model.TsundokuNovelSource
import org.skepsun.kototoro.cloudstream.model.CloudstreamSource
import org.skepsun.kototoro.cloudstream.runtime.CloudstreamRequestScope
import org.skepsun.kototoro.sourcescore.domain.SourceScoreBoard
import org.skepsun.kototoro.sourcescore.domain.SourceScoring

/**
 * Keeps the score board for one visit of a page. The board is read only on entering/refreshing a page or when a new
 * snapshot arrives; probe updates alone never move the list. Sorting itself is the shared [SourceScoring] pure code.
 */
@Singleton
class SourceScoreRanker @Inject constructor(
    private val service: SourceScoreService,
) {
    private val lock = Mutex()
    private val publishLock = Any()

    /** Counts [dropCommunity] calls; a board begun before one may still hold what was dropped. */
    private var generation = 0

    @Volatile
    private var cached: SourceScoreBoard? = null

    private val _revision = MutableStateFlow(0L)
    val revision: StateFlow<Long> = _revision.asStateFlow()

    /** Background refreshes started by [boardIfReady] never block a page's first frame. */
    private val backgroundScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val backgroundRefreshing = AtomicBoolean(false)

    suspend fun board(): SourceScoreBoard = cached ?: lock.withLock { cached ?: load() }

    /**
     * The cached board without ever touching the database. Cold starts get null and keep the reader's own stable
     * order while a refresh runs in the background; the next visit sees the board.
     */
    fun boardIfReady(): SourceScoreBoard? {
        val board = cached
        if (board == null) {
            if (backgroundRefreshing.compareAndSet(false, true)) {
                backgroundScope.launch {
                    try {
                        refresh()
                    } catch (_: Exception) {
                        // A later page visit or the worker tries again.
                    } finally {
                        backgroundRefreshing.set(false)
                    }
                }
            }
        }
        return board
    }

    /** Recomputes the board for a page visit, manual refresh or a newly downloaded snapshot. */
    suspend fun refresh(): SourceScoreBoard = lock.withLock { load() }

    /**
     * Forgets the public scores at once, for when the reader turned them off or changed what they stand for. Does not
     * wait for the database, and a board that is being read right now cannot bring them back.
     */
    fun dropCommunity() {
        synchronized(publishLock) {
            generation++
            cached = cached?.localOnly()
        }
        _revision.update { it + 1 }
    }

    /** The recommended order of [items], which come in the reader's own order. */
    fun recommended(
        items: List<ContentSourceInfo>,
        board: SourceScoreBoard? = cached,
    ): List<ContentSourceInfo> {
        if (board == null) return items
        return SourceScoring.recommend(items, isPinned = { it.isPinned }) { rankOf(it.mangaSource, board) }
    }

    fun recommendedSources(
        items: List<ContentSource>,
        pinnedNames: Set<String>,
        board: SourceScoreBoard? = cached,
    ): List<ContentSource> {
        if (board == null) return items
        return SourceScoring.recommend(items, isPinned = { it.name in pinnedNames }) { rankOf(it, board) }
    }

    /** Gives little-tried sources their places in a list from [recommended]; for the Explore page only. */
    fun exploreRecommended(
        items: List<ContentSourceInfo>,
        board: SourceScoreBoard? = cached,
    ): List<ContentSourceInfo> {
        if (board == null) return items
        return SourceScoring.exploreRecommended(
            recommended = items,
            day = board.day,
            sourceOf = { it.name },
            isPinned = { it.isPinned },
        ) { rankOf(it.mangaSource, board) }
    }

    /**
     * Search asks pinned sources first, in the reader's order, then those in the system language, then by rank. Stable,
     * and without exploration: whoever searches waits for the answer.
     */
    fun searchOrder(
        items: List<ContentSource>,
        pinnedNames: Set<String>,
        board: SourceScoreBoard?,
    ): List<ContentSource> {
        val system = Locale.getDefault()
        return recommendedSources(items, pinnedNames, board).sortedBy { source ->
            when {
                source.name in pinnedNames -> 0
                isSameLanguage(source.getLocale(), system) -> 1
                else -> 2
            }
        }
    }

    /** Read only the board. Never instantiate repositories or run probes to decorate a row. */
    fun discovery(context: android.content.Context): (ContentSource) -> SourceQuality? {
        val board = boardIfReady()?.takeIf { it.hasCommunity } ?: return { null }
        return lookup@{ source ->
            val identity = source.scoreIdentity() ?: return@lookup null
            val quality = board.quality(identity.name, identity.medium, identity.isAdult, System.currentTimeMillis())
                ?: return@lookup null
            quality.takeIf { runCatching { source.unwrap().usesPublicAddress(context) }.getOrDefault(false) }
        }
    }

    private fun ContentSource.usesPublicAddress(context: android.content.Context): Boolean = when (this) {
        is MihonMangaSource -> catalogueSource !is eu.kanade.tachiyomi.source.UnmeteredSource &&
            !MihonSourceAddressOverride.isOverridden(this)
        is TsundokuNovelSource -> upstreamSource !is eu.kanade.tachiyomi.source.UnmeteredSource &&
            !MihonSourceAddressOverride.isOverridden(this)
        is AniyomiAnimeSource -> animeCatalogueSource !is eu.kanade.tachiyomi.animesource.UnmeteredSource &&
            animeCatalogueSource !is eu.kanade.tachiyomi.source.UnmeteredSource &&
            !MihonSourceAddressOverride.isOverridden(this)
        is CloudstreamSource -> CloudstreamRequestScope.siteOverride(this) == null
        is org.skepsun.kototoro.ireader.model.IReaderMangaSource -> true
        is org.skepsun.kototoro.core.parser.kotatsu.KotatsuParserSource,
        is org.skepsun.kototoro.core.extensions.PluginContentSource ->
            // Reading declared presets would instantiate the parser. Conservatively hide even a manually
            // selected preset instead of attributing a private mirror to the public source.
            !org.skepsun.kototoro.core.prefs.SourceSettings(context, this).hasExplicitDomain
        else -> false
    }

    fun rankOf(source: ContentSource, board: SourceScoreBoard): SourceRank {
        val identity = source.scoreIdentity()
            ?: return SourceRank(SourceScoring.DEFAULT_PRIOR, SourceScoring.DEFAULT_PRIOR, 0.0, 0.0)
        return board.rank(identity.name, identity.medium, identity.isAdult)
    }

    private suspend fun load(): SourceScoreBoard {
        while (true) {
            val begun = synchronized(publishLock) { generation }
            val board = runCatchingCancellable { service.board() }
                .getOrElse { SourceScoreBoard(emptyList(), null, System.currentTimeMillis()) }
            val isCurrent = synchronized(publishLock) {
                (generation == begun).also { if (it) cached = board }
            }
            if (isCurrent) {
                _revision.update { it + 1 }
                return board
            }
        }
    }
}

/**
 * Regions do not matter ("en" and "en-US"), scripts do when both are known: a reader of Traditional Chinese is not
 * served by a Simplified source. Two sources without a locale count as the same.
 */
fun isSameLanguage(a: Locale?, b: Locale?): Boolean {
    if (a == null || b == null) return a == b
    if (a.language != b.language) return false
    val scriptA = a.knownScript()
    val scriptB = b.knownScript()
    return scriptA == null || scriptB == null || scriptA == scriptB
}

private fun Locale.knownScript(): String? = script.ifEmpty {
    when {
        language != "zh" -> ""
        country in TRADITIONAL_CHINESE_REGIONS -> "Hant"
        country in SIMPLIFIED_CHINESE_REGIONS -> "Hans"
        else -> ""
    }
}.ifEmpty { null }

private val TRADITIONAL_CHINESE_REGIONS = setOf("TW", "HK", "MO")
private val SIMPLIFIED_CHINESE_REGIONS = setOf("CN", "SG")
