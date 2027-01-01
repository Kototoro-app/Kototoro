package org.skepsun.kototoro.explore.data

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import org.skepsun.kototoro.BuildConfig
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.LocalizedAppContext
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.core.db.dao.MangaSourcesDao
import org.skepsun.kototoro.core.db.entity.JsonSourceEntity
import org.skepsun.kototoro.core.db.entity.JsonSourceSummary
import org.skepsun.kototoro.core.db.entity.JsonSourceType
import org.skepsun.kototoro.core.db.entity.MangaSourceEntity
import org.skepsun.kototoro.core.jsonsource.JsonContentSource
import org.skepsun.kototoro.core.jsonsource.JsonSourceListSource
import org.skepsun.kototoro.core.jsonsource.TVBoxRepositorySelection
import org.skepsun.kototoro.core.jsonsource.TVBoxRepositorySelector
import org.skepsun.kototoro.core.model.ContentSourceInfo
import org.skepsun.kototoro.core.model.ContentSourceAvailability
import org.skepsun.kototoro.core.model.ContentTypeFamily
import org.skepsun.kototoro.core.model.contentFamily
import org.skepsun.kototoro.core.model.getTitle
import org.skepsun.kototoro.core.model.isLocal
import org.skepsun.kototoro.core.model.isNsfw
import org.skepsun.kototoro.core.model.unwrap
import org.skepsun.kototoro.core.model.isBroken
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.core.parser.external.ExternalContentSource
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.observeAsFlow
import org.skepsun.kototoro.core.ui.util.ReversibleHandle
import org.skepsun.kototoro.core.util.ext.flattenLatest
import org.skepsun.kototoro.core.util.ext.processLifecycleScope
import org.skepsun.kototoro.core.model.getContentType
import org.skepsun.kototoro.core.model.getLocale
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.parsers.util.mapNotNullToSet
import org.skepsun.kototoro.parsers.util.mapToSet
import java.util.Collections
import java.util.LinkedHashSet
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import org.skepsun.kototoro.parsers.network.CloudFlareHelper
import org.skepsun.kototoro.core.model.LocalMangaSource
import org.skepsun.kototoro.core.model.LocalNovelSource
import org.skepsun.kototoro.core.model.LocalVideoSource
import org.skepsun.kototoro.parsers.util.runCatchingCancellable
import org.skepsun.kototoro.sourcescore.SourceScoreFeature
import org.skepsun.kototoro.sourcescore.domain.SourceQuality
import org.skepsun.kototoro.sourcescore.domain.SourceQualityOrder
import org.skepsun.kototoro.sourcescore.SourceScoreRanker
import org.skepsun.kototoro.sourcescore.SourceScoreWorker
import org.skepsun.kototoro.space.data.ContentTypeBackfill
import org.skepsun.kototoro.sync.google.domain.SourceStateModifiedStore

private const val BrowseSourcesTraceTag = "BrowseSourcesTrace"

private inline fun traceBrowseSources(message: () -> String) {
    if (BuildConfig.DEBUG) {
        Log.d(BrowseSourcesTraceTag, message())
    }
}

internal class SourceDiscovery(
    val order: SourceQualityOrder? = null,
    val quality: (ContentSource) -> SourceQuality? = { null },
    val explore: (List<ContentSourceInfo>) -> List<ContentSourceInfo> = { it },
)

private data class EnabledSourcesSnapshot(
    val sources: List<ContentSourceInfo>,
    val disabledNames: Set<String>,
    val enabledNames: Set<String>,
    val allEnabled: Boolean,
)

@Singleton
class ContentSourcesRepository @Inject constructor(
    @LocalizedAppContext private val context: Context,
    private val db: MangaDatabase,
    private val settings: AppSettings,
    private val jsonSourceManager: org.skepsun.kototoro.core.jsonsource.JsonSourceManager,
    private val sourceTypeIdentifier: org.skepsun.kototoro.core.jsonsource.SourceTypeIdentifier,
    private val sourceGroupManager: org.skepsun.kototoro.core.jsonsource.SourceGroupManager,
    private val mihonExtensionManager: org.skepsun.kototoro.mihon.MihonExtensionManager,
    private val aniyomiExtensionManager: org.skepsun.kototoro.aniyomi.AniyomiExtensionManager,
    private val ireaderExtensionManager: org.skepsun.kototoro.ireader.IReaderExtensionManager,
    private val tsundokuExtensionManager: org.skepsun.kototoro.tsundoku.TsundokuExtensionManager,
    private val cloudstreamRuntimeManager: org.skepsun.kototoro.cloudstream.runtime.CloudstreamRuntimeManager,
    private val sourceAvailabilityRepository: SourceAvailabilityRepository,
    private val contentTypeBackfill: ContentTypeBackfill,
    private val sourceStateModifiedStore: SourceStateModifiedStore,
    private val sourceScoreRanker: SourceScoreRanker,
    private val sourceScoreSyncScheduler: SourceScoreWorker.Scheduler,
) {

    private val dao get() = db.getSourcesDao()
    private val jsonDao get() = db.getJsonSourceDao()
    private val isNewSourcesAssimilated = AtomicBoolean(false)
    private var lastReconciledLockRevision = -1
    private val cachedKotatsuSources = java.util.concurrent.ConcurrentHashMap<String, org.skepsun.kototoro.core.parser.kotatsu.KotatsuParserSource>()
    private val tvBoxRepositorySelection: StateFlow<TVBoxRepositorySelection> = combine(
        jsonDao.observeEnabledSummaries(),
        settings.observeAsFlow(AppSettings.KEY_ACTIVE_TVBOX_REPOSITORY) { activeTvBoxRepositoryId },
    ) { summaries, preferredId ->
        TVBoxRepositorySelector.resolve(
            options = summaries.mapNotNull { TVBoxRepositorySelector.option(it.type, it.config) },
            preferredId = preferredId,
        )
    }.distinctUntilChanged().stateIn(
        scope = processLifecycleScope,
        started = SharingStarted.Eagerly,
        initialValue = TVBoxRepositorySelection(),
    )
    private val enabledSources: StateFlow<List<ContentSourceInfo>> =
        createEnabledSourcesFlow()
            .distinctUntilChanged()
            .flowOn(Dispatchers.Default)
            .stateIn(
                scope = processLifecycleScope,
                started = SharingStarted.Eagerly,
                initialValue = emptyList(),
            )
    private val enabledBrowseSources: StateFlow<List<ContentSourceInfo>> =
        createEnabledBrowseSourcesFlow()
            .onEach { sources ->
                traceBrowseSources {
                    "browse_state emitted size=${sources.size} " +
                        "types=${sources.groupingBy { it.mangaSource.getContentType() }.eachCount()}"
                }
            }
            .distinctUntilChanged()
            .flowOn(Dispatchers.Default)
            .stateIn(
                scope = processLifecycleScope,
                started = SharingStarted.Eagerly,
                initialValue = emptyList(),
            )

    init {
        processLifecycleScope.launch(Dispatchers.IO) {
            combine(
                observeJarParserSourceChanges(),
                observeExternalExtensionChanges(),
                if (EditionProfile.isPure) kotlinx.coroutines.flow.flowOf(emptyList()) else cloudstreamRuntimeManager.sources,
            ) { _, _, _ -> Unit }.collect {
                traceBrowseSources {
                    "registry_change content=${org.skepsun.kototoro.core.extensions.GlobalExtensionManager.contentSources.value.size} " +
                        "manga=${org.skepsun.kototoro.core.extensions.GlobalExtensionManager.mangaSources.value.size} " +
                        "mihon=${mihonExtensionManager.installedExtensions.value.size} " +
                        "aniyomi=${aniyomiExtensionManager.installedExtensions.value.size} " +
                        "ireader=${ireaderExtensionManager.installedExtensions.value.size} " +
                        "tsundoku=${tsundokuExtensionManager.installedExtensions.value.size} " +
                        "cloudstream=${cloudstreamRuntimeManager.sources.value.size}"
                }
                cachedKotatsuSources.clear()
                assimilateNewSources(force = true)
            }
        }
    }

    val allContentSources: Set<ContentSource>
        get() {
            val set = LinkedHashSet<ContentSource>()
            org.skepsun.kototoro.core.extensions.GlobalExtensionManager.contentSources.value.forEach {
                if (!EditionProfile.isPure || it.getContentType().contentFamily() == ContentTypeFamily.MANGA) {
                    set.add(it)
                }
            }
            org.skepsun.kototoro.core.extensions.GlobalExtensionManager.mangaSources.value.forEach {
                val wrapped = cachedKotatsuSources.getOrPut(it.name) {
                    org.skepsun.kototoro.core.parser.kotatsu.KotatsuParserSource(it)
                }
                if (!EditionProfile.isPure || wrapped.getContentType().contentFamily() == ContentTypeFamily.MANGA) {
                    set.add(wrapped)
                }
            }
            if (!EditionProfile.isPure) {
                cloudstreamRuntimeManager.sources.value.forEach { set.add(it) }
            }
            return set
        }

    /** Inventory for per-source settings: installed runtime identities, not Browse visibility or presets. */
    internal fun observeRegisteredSources(): Flow<List<ContentSource>> = if (EditionProfile.isPure) {
        combine(
            observeJarParserSourceChanges(),
            mihonExtensionManager.installedExtensions,
        ) { _, _ ->
            buildList {
                addAll(allContentSources)
                add(LocalMangaSource)
                addAll(mihonExtensionManager.getMihonMangaSources())
            }
        }
    } else {
        combine(
            observeJarParserSourceChanges(),
            observeExternalExtensionChanges(),
            observeExternalSources(),
            jsonSourceManager.observeAllJsonSources(),
            cloudstreamRuntimeManager.sources,
        ) { _, _, external, json, _ ->
            buildList {
                addAll(allContentSources)
                addAll(listOf(LocalMangaSource, LocalNovelSource, LocalVideoSource))
                addAll(external)
                addAll(json.map(::JsonContentSource))
                addAll(mihonExtensionManager.getMihonMangaSources())
                addAll(aniyomiExtensionManager.installedExtensions.value.flatMap { extension ->
                    extension.catalogueSources.map { source ->
                        org.skepsun.kototoro.aniyomi.model.AniyomiAnimeSource(source, extension.pkgName, extension.isNsfw)
                    }
                })
                addAll(ireaderExtensionManager.getIReaderMangaSources())
                addAll(tsundokuExtensionManager.getTsundokuNovelSources())
            }
        }
    }

    suspend fun getAllAvailableSourcesUnfiltered(): List<ContentSource> {
        return getAllAvailableSources(filterToActiveTvBoxRepository = false)
    }

    suspend fun getAllAvailableSourcesForActiveTvBoxRepository(): List<ContentSource> {
        return getAllAvailableSources(filterToActiveTvBoxRepository = true)
    }

    private suspend fun getAllAvailableSources(filterToActiveTvBoxRepository: Boolean): List<ContentSource> {
        assimilateNewSources()
        if (EditionProfile.isPure) {
            val sources = canonicalizeSourcesByName(buildList {
                addAll(allContentSources)
                addAll(getEnabledMihonSources())
            })
            contentTypeBackfill.backfillAll(
                resolvedSources = sources + listOf(LocalMangaSource),
            )
            return sources
        }
        val candidates = buildList {
            addAll(allContentSources)
            addAll(getExternalSources())
            addAll(jsonSourceManager.observeAllJsonSources().first().map(::JsonContentSource))
            addAll(getEnabledMihonSources())
            addAll(getEnabledAniyomiSources())
            addAll(getEnabledIReaderSources())
            addAll(getEnabledTsundokuNovelSources())
        }
        val filteredCandidates = if (filterToActiveTvBoxRepository) {
            val selection = TVBoxRepositorySelector.resolve(
                options = jsonDao.observeEnabledSummaries().first().mapNotNull { summary ->
                    TVBoxRepositorySelector.option(summary.type, summary.config)
                },
                preferredId = settings.activeTvBoxRepositoryId,
            )
            candidates.filter { it.isVisibleForTvBoxRepository(selection.activeId) }
        } else {
            candidates
        }
        val sources = canonicalizeSourcesByName(filteredCandidates)
        contentTypeBackfill.backfillAll(
            resolvedSources = sources + listOf(LocalMangaSource, LocalNovelSource, LocalVideoSource),
        )
        return sources
    }

    suspend fun getAllAvailableSourcesForListing(): List<ContentSource> {
        assimilateNewSources()
        if (EditionProfile.isPure) {
            return canonicalizeSourcesByName(buildList {
                addAll(allContentSources)
                addAll(getEnabledMihonSources())
            })
        }
        return canonicalizeSourcesByName(buildList {
            addAll(allContentSources)
            addAll(getExternalSources())
            addAll(jsonDao.observeAllSummaries().first().map(::JsonSourceListSource))
            addAll(getEnabledMihonSources())
            addAll(getEnabledAniyomiSources())
            addAll(getEnabledIReaderSources())
            addAll(getEnabledTsundokuNovelSources())
        })
    }

    suspend fun getEnabledSources(): List<ContentSource> = getEnabledSources(allTvBoxRepositories = false)

    /** A search-only expansion, not a mutation of the active Browse repository. */
    suspend fun getEnabledSourcesAcrossTvBoxRepositories(): List<ContentSource> = getEnabledSources(allTvBoxRepositories = true)

    private suspend fun getEnabledSources(allTvBoxRepositories: Boolean): List<ContentSource> {
        normalizeAllEnabledFlagIfNeeded()
        assimilateNewSources()
        reconcileLocks()
        val order = sortOrder()
        val disabledNames = if (!settings.isAllSourcesEnabled) dao.findAll().filter { !it.isEnabled }.mapToSet { it.source } else emptySet<String>()

        return dao.findAll(!settings.isAllSourcesEnabled, order).toSources(settings.isNsfwContentDisabled, order)
            .let { enabledSources ->
                val list = ArrayList<ContentSource>()
                enabledSources.mapTo(list) { it.mangaSource }
                val mihonSources = getEnabledMihonSources()
                mihonSources.forEach {
                    if (settings.isAllSourcesEnabled || it.name !in disabledNames) list.add(it)
                }
                val activeTvBoxRepositoryId = if (EditionProfile.isPure) {
                    null
                } else {
                    val external = getExternalSources()
                    val jsonSnapshot = getEnabledJsonSources()
                    val jsonSources = jsonSnapshot.sources
                    val aniyomiSources = getEnabledAniyomiSources()
                    val ireaderSources = getEnabledIReaderSources()
                    val tsundokuSources = getEnabledTsundokuNovelSources()

                    external.forEach { if (settings.isAllSourcesEnabled || it.name !in disabledNames) list.add(it) }
                    jsonSources.forEach(list::add)
                    aniyomiSources.forEach {
                        if (settings.isAllSourcesEnabled || it.name !in disabledNames) list.add(it)
                    }
                    ireaderSources.forEach {
                        if (settings.isAllSourcesEnabled || it.name !in disabledNames) list.add(it)
                    }
                    tsundokuSources.forEach {
                        if (settings.isAllSourcesEnabled || it.name !in disabledNames) list.add(it)
                    }
                    jsonSnapshot.activeRepositoryId
                }

                // A parser its author marked broken only shows once the user enables it explicitly; "all sources
                // enabled" does not count, since it never asked about this source.
                val explicitlyEnabled = dao.findAll().filter { it.isEnabled }.mapToSet { it.source }
                list.retainAll { !it.isBroken || it.name in explicitlyEnabled }
                if (!EditionProfile.isPure) {
                    list.retainTvBoxScope(activeTvBoxRepositoryId, allTvBoxRepositories)
                }

                canonicalizeSourcesByName(list)
            }
            .let { result ->
                if (order == SourcesSortOrder.RECOMMENDED) rankSources(result.inManualOrder()) else result
            }
    }

    /** Called when a page that shows or asks sources opens: update the board and request a background sync. */
    fun onPageOpened() {
        if (!SourceScoreFeature.isAvailable) return
        processLifecycleScope.launch(Dispatchers.IO) {
            runCatchingCancellable { sourceScoreRanker.refresh() }
        }
        sourceScoreSyncScheduler.enqueue()
    }

    /**
     * Pinned first, then the system language, then higher rank; the reader's own order decides the rest. Never with
     * exploration.
     */
    suspend fun sortSearchSources(sources: List<ContentSource>): List<ContentSource> {
        val ordered = when (sortOrder()) {
            SourcesSortOrder.MANUAL, SourcesSortOrder.RECOMMENDED -> sources.inManualOrder()
            else -> sources
        }
        return sourceScoreRanker.searchOrder(ordered, pinnedSourceNames(), sourceScoreRanker.board())
    }

    /**
     * Pinned first, then by score, for lists that ask the best source first (alternatives, migration). Keeps the order
     * of [sources] where nothing is known; never with exploration.
     */
    suspend fun rankSources(sources: List<ContentSource>): List<ContentSource> =
        sourceScoreRanker.recommendedSources(sources, pinnedSourceNames(), sourceScoreRanker.board())

    /** Both discovery screens use the same explicit preference, independently of background search ranking. */
    internal fun observeDiscovery(): Flow<SourceDiscovery> {
        if (!SourceScoreFeature.isAvailable) return kotlinx.coroutines.flow.flowOf(SourceDiscovery())
        return combine(
            observeSortOrder(),
            sourceScoreRanker.revision,
            settings.observeAsFlow(AppSettings.KEY_SOURCE_SCORE_DOWNLOAD) { isSourceScoreDownloadEnabled },
            settings.observeAsFlow(AppSettings.KEY_SOURCE_NSFW_OVERRIDES) { sourceNsfwOverrides },
        ) { order, _, download, _ ->
            SourceDiscovery(
                order = order.qualityOrder,
                quality = if (download) sourceScoreRanker.discovery(context) else { _ -> null },
                // Browsing in Recommended already included deterministic daily exploration, even when
                // public scores were off. Badges and the two new explicit orders must not replace it.
                explore = { items ->
                    if (order == SourcesSortOrder.RECOMMENDED) sourceScoreRanker.exploreRecommended(items) else items
                },
            )
        }
    }

    private suspend fun List<ContentSource>.inManualOrder(): List<ContentSource> {
        val pinned = pinnedSourceNames()
        return manualSourceOrder(this, dao.findAll().associate { it.source to it.sortKey }, { it.name }) { it.name in pinned }
    }

    /** Scores do not exist in Pure, so an order that came with synced settings means the reader's own there. */
    private fun sortOrder(): SourcesSortOrder = settings.sourcesSortOrder.let {
        if (it.qualityOrder != null && !SourceScoreFeature.isAvailable) SourcesSortOrder.MANUAL else it
    }

    private suspend fun pinnedSourceNames(): Set<String> {
        val pinned = dao.findAllPinned().mapTo(HashSet()) { it.source }
        if (!EditionProfile.isPure) {
            runCatching {
                jsonSourceManager.observeEnabledJsonSources().first()
                    .filter { it.isPinned }
                    .mapTo(pinned) { it.id }
            }
            // The same as in the list of enabled sources, where external ones always count as pinned.
            getExternalSources().mapTo(pinned) { it.name }
        }
        return pinned
    }

    fun observeTvBoxRepositorySelection(): StateFlow<TVBoxRepositorySelection> = tvBoxRepositorySelection

    fun selectTvBoxRepository(repositoryId: String) {
        if (tvBoxRepositorySelection.value.options.any { it.id == repositoryId }) {
            if (settings.activeTvBoxRepositoryId != repositoryId) {
                org.skepsun.kototoro.core.parser.tvbox.TVBoxJarSpiderRuntime.clearAll()
            }
            settings.activeTvBoxRepositoryId = repositoryId
        }
    }

    /**
     * Gets all enabled Mihon sources as MihonMangaSource instances.
     * Filters sources based on user's app locale - only sources matching user's language are shown.
     *
     * @return List of enabled Mihon sources
     */
    private fun getEnabledMihonSources(): List<org.skepsun.kototoro.mihon.model.MihonMangaSource> {
        val allSources = mihonExtensionManager.getMihonMangaSources()
        val isNsfwDisabled = settings.isNsfwContentDisabled
        return allSources.filter { !isNsfwDisabled || !it.isNsfw() }
    }

    /**
     * Gets all enabled Aniyomi sources as AniyomiAnimeSource instances.
     */
    private fun getEnabledAniyomiSources(): List<org.skepsun.kototoro.aniyomi.model.AniyomiAnimeSource> {
        if (EditionProfile.isPure) return emptyList()
        val allSources = aniyomiExtensionManager.installedExtensions.value.flatMap { ext ->
            ext.catalogueSources.map { catalogueSource ->
                org.skepsun.kototoro.aniyomi.model.AniyomiAnimeSource(
                    animeCatalogueSource = catalogueSource,
                    pkgName = ext.pkgName,
                    isNsfw = ext.isNsfw
                )
            }
        }

        val isNsfwDisabled = settings.isNsfwContentDisabled

        // Note: We bypass `isExtensionsFilterLangEnabled` for Aniyomi because anime viewers
        // often watch subbed content regardless of the extension's declared language,
        // and Aniyomi extensions frequently mislabel locales or only offer 'en'/'pt-BR' etc.
        return allSources.filter { source ->
            if (isNsfwDisabled && source.isNsfw()) return@filter false
            true
        }
    }

    /**
     * Gets all enabled IReader sources as IReaderMangaSource instances.
     */
    private fun getEnabledIReaderSources(): List<org.skepsun.kototoro.ireader.model.IReaderMangaSource> {
        if (EditionProfile.isPure) return emptyList()
        val allSources = ireaderExtensionManager.getIReaderMangaSources()
        val isNsfwDisabled = settings.isNsfwContentDisabled
        return allSources.filter { !isNsfwDisabled || !it.isNsfw() }
    }

    /**
     * Gets all enabled Tsundoku novel sources as TsundokuNovelSource instances.
     *
     * Mirrors [getEnabledMihonSources]: the NSFW content setting is the only filter applied
     * (Tsundoku extensions declare no per-source language filter on Kototoro's side yet).
     */
    private fun getEnabledTsundokuNovelSources(): List<org.skepsun.kototoro.tsundoku.model.TsundokuNovelSource> {
        if (EditionProfile.isPure) return emptyList()
        val allSources = tsundokuExtensionManager.getTsundokuNovelSources()
        val isNsfwDisabled = settings.isNsfwContentDisabled
        return allSources.filter { !isNsfwDisabled || !it.isNsfw() }
    }

    /**
     * Observes all IReader sources.
     */
    private fun observeIReaderSources(): Flow<List<org.skepsun.kototoro.ireader.model.IReaderMangaSource>> {
        if (EditionProfile.isPure) return kotlinx.coroutines.flow.flowOf(emptyList())
        return combine(
            ireaderExtensionManager.installedExtensions,
            observeIsNsfwDisabled()
        ) { _, _ ->
            getEnabledIReaderSources()
        }
    }

    /**
     * Observes all Tsundoku novel sources.
     *
     * Mirrors [observeIReaderSources]: re-emits whenever the installed Tsundoku
     * extension pool or the NSFW content setting changes.
     */
    private fun observeTsundokuSources(): Flow<List<org.skepsun.kototoro.tsundoku.model.TsundokuNovelSource>> {
        if (EditionProfile.isPure) return kotlinx.coroutines.flow.flowOf(emptyList())
        return combine(
            tsundokuExtensionManager.installedExtensions,
            observeIsNsfwDisabled()
        ) { _, _ ->
            getEnabledTsundokuNovelSources()
        }
    }

    /**
     * Gets all enabled JSON sources as ContentSource instances.
     *
     * @return List of enabled JSON sources wrapped as ContentSource
     */
    private suspend fun getEnabledJsonSources(): EnabledJsonSourcesSnapshot {
        if (EditionProfile.isPure) {
            return EnabledJsonSourcesSnapshot(emptyList(), null)
        }
        val entities = jsonSourceManager.observeEnabledJsonSources().first()
        val selection = TVBoxRepositorySelector.resolve(
            options = entities.mapNotNull { TVBoxRepositorySelector.option(it.type, it.config) },
            preferredId = settings.activeTvBoxRepositoryId,
        )
        return EnabledJsonSourcesSnapshot(
            sources = entities.map(::JsonContentSource),
            activeRepositoryId = selection.activeId,
        )
    }

    suspend fun getPinnedEnabledSourcesAcrossTvBoxRepositories(): List<ContentSource> {
        val enabled = getEnabledSourcesAcrossTvBoxRepositories()
        val pinnedIds = dao.findAllPinned().mapToSet { it.source }
        return enabled.filter { source ->
            (source.unwrap() as? JsonContentSource)?.isPinned ?: (source.name in pinnedIds)
        }
    }

    suspend fun getPinnedSources(): Set<ContentSource> {
        assimilateNewSources()
        val skipNsfw = settings.isNsfwContentDisabled
        return canonicalizeSourcesByName(dao.findAllPinned().mapNotNull {
            it.source.toContentSourceOrNull()
                ?.takeUnless { x -> (skipNsfw && x.isNsfw()) || (EditionProfile.isPure && !x.isAllowedInPure()) }
        }).toSet()
    }

    suspend fun getTopSources(limit: Int): List<ContentSource> {
        assimilateNewSources()
        return canonicalizeSourcesByName(
            dao.findLastUsed(limit).toSources(settings.isNsfwContentDisabled, null).map { it.mangaSource },
        ).take(limit)
    }

    suspend fun getDisabledSources(): Set<ContentSource> {
        normalizeAllEnabledFlagIfNeeded()
        assimilateNewSources()
        reconcileLocks()
        val disabledNames = dao.findAll().filterNot { it.isEnabled }.mapToSet { it.source }
        return explicitlyDisabledSources(getAllAvailableSourcesUnfiltered(), disabledNames)
    }

    suspend fun queryParserSources(
        isDisabledOnly: Boolean,
        isNewOnly: Boolean,
        excludeBroken: Boolean,
        types: Set<ContentType>,
        query: String?,
        locale: String?,
        sortOrder: SourcesSortOrder?,
        sourceTypes: Set<org.skepsun.kototoro.core.jsonsource.SourceType>? = null,
    ): List<ContentSource> {
        assimilateNewSources()

        // Filter by source type if specified
        val shouldIncludeNative = sourceTypes == null ||
            org.skepsun.kototoro.core.jsonsource.SourceType.NATIVE in sourceTypes
        val shouldIncludeJson = sourceTypes == null ||
            sourceTypes.any { it != org.skepsun.kototoro.core.jsonsource.SourceType.NATIVE }

        // Get native sources
        val sources = if (shouldIncludeNative) {
            val entities = dao.findAll().toMutableList()
            if (isDisabledOnly && !settings.isAllSourcesEnabled) {
                entities.removeAll { it.isEnabled }
            }
            if (isNewOnly) {
                entities.retainAll { it.addedIn == BuildConfig.VERSION_CODE }
            }
            entities.toSources(
                skipNsfwSources = settings.isNsfwContentDisabled,
                sortOrder = sortOrder,
            ).run {
                mapTo(ArrayList<ContentSource>(size)) { it.mangaSource }
            }
        } else {
            ArrayList()
        }


        // Apply filters to all collected sources
        if (locale != null) {
            sources.retainAll { it.getLocale()?.language == locale }
        }
        if (excludeBroken) {
            sources.retainAll { !it.isBroken }
        }
        if (types.isNotEmpty()) {
            sources.retainAll { it.getContentType() in types }
        }
        if (!query.isNullOrEmpty()) {
            sources.retainAll {
                it.getTitle(context).contains(query, ignoreCase = true) || it.name.contains(query, ignoreCase = true)
            }
        }

        return sources
    }

    /**
     * Queries all sources (native and JSON) with filtering options.
     *
     * @param isDisabledOnly If true, only return disabled sources
     * @param isNewOnly If true, only return newly added sources
     * @param excludeBroken If true, exclude broken sources
     * @param types Filter by content types (manga, novel, video)
     * @param query Search query to filter by name
     * @param locale Filter by locale
     * @param sortOrder Sort order for results
     * @param sourceTypes Filter by source types (NATIVE, JSON_LEGADO, JSON_TVBOX)
     * @return List of sources matching the filters
     */
    suspend fun queryAllSources(
        isDisabledOnly: Boolean = false,
        isNewOnly: Boolean = false,
        excludeBroken: Boolean = false,
        types: Set<ContentType> = emptySet(),
        query: String? = null,
        locale: String? = null,
        sortOrder: SourcesSortOrder? = null,
        sourceTypes: Set<org.skepsun.kototoro.core.jsonsource.SourceType>? = null,
        includeDisabledSources: Boolean = false,
    ): List<ContentSource> {
        normalizeAllEnabledFlagIfNeeded()
        val result = mutableListOf<ContentSource>()

        // Add native sources if requested
        val shouldIncludeNative = sourceTypes == null ||
            org.skepsun.kototoro.core.jsonsource.SourceType.NATIVE in sourceTypes

        if (shouldIncludeNative) {
            val nativeSources = queryParserSources(
                isDisabledOnly = isDisabledOnly,
                isNewOnly = isNewOnly,
                excludeBroken = excludeBroken,
                types = types,
                query = query,
                locale = locale,
                sortOrder = sortOrder,
                sourceTypes = sourceTypes,
            )
            result.addAll(nativeSources)
        }

        // Add JSON sources if requested
        val shouldIncludeJson = !EditionProfile.isPure && (
            sourceTypes == null ||
                sourceTypes.any { it != org.skepsun.kototoro.core.jsonsource.SourceType.NATIVE }
            )

        if (shouldIncludeJson) {
            val jsonSources = queryJsonSources(
                isDisabledOnly = isDisabledOnly,
                query = query,
                sourceTypes = sourceTypes,
                includeDisabledSources = includeDisabledSources,
            )
            result.addAll(jsonSources)
        }

        // Add Mihon sources if requested
        val shouldIncludeMihon = sourceTypes == null ||
            org.skepsun.kototoro.core.jsonsource.SourceType.MIHON in sourceTypes

        if (shouldIncludeMihon) {
            val allMihon = mihonExtensionManager.getMihonMangaSources()
            val disabledNames = if (!settings.isAllSourcesEnabled) dao.findAll().filter { !it.isEnabled }.mapToSet { it.source } else emptySet<String>()
            val existingNames = result.mapToSet { it.name }
            val filteredMihon = allMihon.filter { source ->
                source.name !in existingNames &&
                (includeDisabledSources || if (isDisabledOnly) source.name in disabledNames else source.name !in disabledNames) &&
                (query.isNullOrEmpty() || source.displayName.contains(query, ignoreCase = true))
            }
            result.addAll(filteredMihon)
        }

        // Add Aniyomi sources if requested
        val shouldIncludeAniyomi = !EditionProfile.isPure && (
            sourceTypes == null ||
                org.skepsun.kototoro.core.jsonsource.SourceType.ANIYOMI in sourceTypes
            )

        if (shouldIncludeAniyomi) {
            val allAniyomi = aniyomiExtensionManager.installedExtensions.value.flatMap { ext ->
                ext.catalogueSources.map { catalogueSource ->
                    org.skepsun.kototoro.aniyomi.model.AniyomiAnimeSource(
                        animeCatalogueSource = catalogueSource,
                        pkgName = ext.pkgName,
                        isNsfw = ext.isNsfw
                    )
                }
            }
            val disabledNames = if (!settings.isAllSourcesEnabled) dao.findAll().filter { !it.isEnabled }.mapToSet { it.source } else emptySet<String>()
            val existingNames = result.mapToSet { it.name }
            val filteredAniyomi = allAniyomi.filter { source ->
                source.name !in existingNames &&
                (includeDisabledSources || if (isDisabledOnly) source.name in disabledNames else source.name !in disabledNames) &&
                (query.isNullOrEmpty() || source.displayName.contains(query, ignoreCase = true))
            }
            result.addAll(filteredAniyomi)
        }

        // Add IReader sources if requested
        val shouldIncludeIReader = !EditionProfile.isPure && (
            sourceTypes == null ||
                org.skepsun.kototoro.core.jsonsource.SourceType.IREADER in sourceTypes
            )

        if (shouldIncludeIReader) {
            val allIReader = ireaderExtensionManager.getIReaderMangaSources()
            val disabledNames = if (!settings.isAllSourcesEnabled) dao.findAll().filter { !it.isEnabled }.mapToSet { it.source } else emptySet<String>()
            val existingNames = result.mapToSet { it.name }
            val filteredIReader = allIReader.filter { source ->
                source.name !in existingNames &&
                (includeDisabledSources || if (isDisabledOnly) source.name in disabledNames else source.name !in disabledNames) &&
                (query.isNullOrEmpty() || source.displayName.contains(query, ignoreCase = true))
            }
            result.addAll(filteredIReader)
        }

        val shouldIncludeCloudstream = !EditionProfile.isPure && (
            sourceTypes == null ||
                org.skepsun.kototoro.core.jsonsource.SourceType.CLOUDSTREAM in sourceTypes
            )

        if (shouldIncludeCloudstream) {
            val allCloudstream = cloudstreamRuntimeManager.sources.value
            val disabledNames = if (!settings.isAllSourcesEnabled) dao.findAll().filter { !it.isEnabled }.mapToSet { it.source } else emptySet<String>()
            val existingNames = result.mapToSet { it.name }
            val filteredCloudstream = allCloudstream.filter { source ->
                source.name !in existingNames &&
                    (includeDisabledSources || if (isDisabledOnly) source.name in disabledNames else source.name !in disabledNames) &&
                    (query.isNullOrEmpty() || source.displayName.contains(query, ignoreCase = true))
            }
            result.addAll(filteredCloudstream)
        }

        if (locale != null) {
            result.retainAll { it.getLocale()?.language == locale }
        }
        if (types.isNotEmpty()) {
            result.retainAll { it.getContentType() in types }
        }

        val activePresetId = settings.activeSourcePresetId
        if (activePresetId != -1L) {
            val preset = db.getSourcePresetsDao().find(activePresetId)
            if (preset != null) {
                val languages = preset.languages.split(',').mapNotNullTo(LinkedHashSet()) {
                    it.trim().lowercase(Locale.ROOT).takeIf(String::isNotEmpty)
                }
                result.retainAll { source ->
                    source.getLocale()?.language?.lowercase(Locale.ROOT) in languages
                }
            }
        }

        return result
    }

    /**
     * Queries JSON sources with filtering options.
     *
     * @param isDisabledOnly If true, only return disabled sources
     * @param query Search query to filter by name
     * @param sourceTypes Filter by JSON source types (JSON_LEGADO, JSON_TVBOX)
     * @return List of JSON sources matching the filters
     */
    private suspend fun queryJsonSources(
        isDisabledOnly: Boolean,
        query: String?,
        sourceTypes: Set<org.skepsun.kototoro.core.jsonsource.SourceType>?,
        includeDisabledSources: Boolean,
    ): List<JsonSourceListSource> {
        // Get all JSON sources
        val allJsonSources = jsonDao.observeAllSummaries().first()

        // Filter by enabled/disabled
        var filtered = when {
            includeDisabledSources -> allJsonSources
            isDisabledOnly -> allJsonSources.filter { !it.enabled }
            else -> allJsonSources.filter { it.enabled }
        }

        // Filter by source type
        if (sourceTypes != null) {
            filtered = filtered.filter { entity ->
                val sourceType = sourceTypeIdentifier.getSourceType(entity.id)
                sourceType in sourceTypes
            }
        }

        // Filter by query
        if (!query.isNullOrEmpty()) {
            filtered = filtered.filter { entity ->
                entity.name.contains(query, ignoreCase = true) ||
                entity.id.contains(query, ignoreCase = true)
            }
        }

        return filtered.map(::JsonSourceListSource)
    }

    fun observeIsEnabled(source: ContentSource): Flow<Boolean> {
        // Check if it's a JSON source
        if (sourceTypeIdentifier.isJsonSource(source.name)) {
            return jsonSourceManager.observeAllJsonSources().map { entities ->
                entities.find { it.id == source.name }?.enabled ?: false
            }
        }
        return dao.observeIsEnabled(source.name).onStart { assimilateNewSources() }
    }

    /** Enabled and total counts, always derived from one source set and one NSFW filter. */
    private data class SourceCounts(val total: Int, val enabled: Int)

    private fun observeSourceCounts(): Flow<SourceCounts> {
        return combine(
            observeIsNsfwDisabled(),
            observeAllEnabled(),
            dao.observeAll(false, SourcesSortOrder.MANUAL),
            jsonDao.observeAllSummaries(),
            combine(
                observeJarParserSourceChanges(),
                observeExternalExtensionChanges(),
                cloudstreamRuntimeManager.sources,
                observeLocks(),
            ) { _, _, _, locks -> locks },
        ) { skipNsfw, allEnabled, rows, jsonSummaries, locks ->
            computeSourceCounts(skipNsfw, allEnabled, rows, jsonSummaries, locks)
        }.flowOn(Dispatchers.Default)
    }

    private fun computeSourceCounts(
        skipNsfw: Boolean,
        allEnabled: Boolean,
        rows: List<MangaSourceEntity>,
        jsonSummaries: List<JsonSourceSummary>,
        locks: Map<String, Boolean>,
    ): SourceCounts {
        // Same pool as the unified catalog: built-in + Cloudstream, Mihon/Aniyomi/IReader/Tsundoku, JSON.
        val sources = LinkedHashMap<String, ContentSource>()
        allContentSources.forEach { sources[it.name] = it }
        getEnabledMihonSources().forEach { sources[it.name] = it }
        if (!EditionProfile.isPure) {
            getEnabledAniyomiSources().forEach { sources[it.name] = it }
            getEnabledIReaderSources().forEach { sources[it.name] = it }
            getEnabledTsundokuNovelSources().forEach { sources[it.name] = it }
            jsonSummaries.forEach { sources[it.id] = JsonSourceListSource(it) }
        }
        val enabledRows = rows.filter { it.isEnabled }.mapToSet { it.source }
        val jsonById = jsonSummaries.associateBy { it.id }
        var total = 0
        var enabled = 0
        for ((name, source) in sources) {
            if (skipNsfw && source.isNsfw()) continue
            total++
            // Same rule as UnifiedSourceCatalogRepository: JSON uses its own flag, the rest the db row.
            // A lock overrides the stored flag, exactly as the unified list shows it.
            val isEnabled = locks[name] ?: jsonById[name]?.enabled ?: (allEnabled || name in enabledRows)
            if (isEnabled) enabled++
        }
        return SourceCounts(total = total, enabled = enabled)
    }

    fun observeEnabledSourcesCount(): Flow<Int> {
        return observeSourceCounts().map { it.enabled }.distinctUntilChanged().onStart { assimilateNewSources() }
    }

    fun observeAvailableSourcesCount(): Flow<Int> {
        return combine(
            observeIsNsfwDisabled(),
            observeAllEnabled().flatMapLatest { isAllSourcesEnabled ->
                dao.observeAll(!isAllSourcesEnabled, SourcesSortOrder.MANUAL)
            },
        ) { skipNsfw, enabledSources ->
            val enabled = enabledSources.mapToSet { it.source }
            allContentSources.count { x ->
                x.name !in enabled && (!skipNsfw || !x.isNsfw())
            }
        }.distinctUntilChanged().onStart { assimilateNewSources() }
    }

    fun observeTotalSourcesCount(): Flow<Int> {
        return observeSourceCounts().map { it.total }.distinctUntilChanged().onStart { assimilateNewSources() }
    }

    fun observeBuiltInSourcesCount(): Flow<Int> {
        return combine(
            observeIsNsfwDisabled(),
            org.skepsun.kototoro.core.extensions.GlobalExtensionManager.contentSources,
            org.skepsun.kototoro.core.extensions.GlobalExtensionManager.mangaSources
        ) { skipNsfw, _, _ ->
            allContentSources.count { !skipNsfw || !it.isNsfw() }
        }.distinctUntilChanged()
    }

    fun observeJsonSourcesCount(): Flow<Int> {
        if (EditionProfile.isPure) return kotlinx.coroutines.flow.flowOf(0)
        return jsonSourceManager.observeAllJsonSources().map { it.count() }.distinctUntilChanged()
    }

    fun observeMihonSourcesCount(): Flow<Int> {
        // getEnabledMihonSources already respects content language filter if enabled
        return observeMihonSources().map { it.size }.distinctUntilChanged()
    }

    fun observeAniyomiSourcesCount(): Flow<Int> {
        return observeAniyomiSources().map { it.size }.distinctUntilChanged()
    }

    fun observeIReaderSourcesCount(): Flow<Int> {
        return observeIReaderSources().map { it.size }.distinctUntilChanged()
    }

    fun observeExternalExtensionChanges(): Flow<Unit> {
        if (EditionProfile.isPure) {
            return mihonExtensionManager.installedExtensions.map { Unit }
        }
        return combine(
            mihonExtensionManager.installedExtensions,
            aniyomiExtensionManager.installedExtensions,
            ireaderExtensionManager.installedExtensions,
            tsundokuExtensionManager.installedExtensions,
        ) { _, _, _, _ ->
            Unit
        }
    }

    private fun observeJarParserSourceChanges(): Flow<Unit> {
        return combine(
            org.skepsun.kototoro.core.extensions.GlobalExtensionManager.contentSources,
            org.skepsun.kototoro.core.extensions.GlobalExtensionManager.mangaSources,
        ) { _, _ ->
            Unit
        }
    }

    fun observeEnabledSources(): StateFlow<List<ContentSourceInfo>> = enabledSources

    private fun createEnabledSourcesFlow(): Flow<List<ContentSourceInfo>> = combine(
        observeIsNsfwDisabled(),
        observeAllEnabled(),
        observeSortOrder(),
    ) { skipNsfw, allEnabled, order ->

        if (EditionProfile.isPure) {
            combine(
                dao.observeAll(false, order),
                observeJarParserSourceChanges(),
                mihonExtensionManager.installedExtensions,
            ) { entities, _, _ ->
                val disabledNames = if (!allEnabled) entities.filter { !it.isEnabled }.mapToSet { it.source } else emptySet<String>()
                val enabledNames = if (!allEnabled) entities.filter { it.isEnabled }.mapToSet { it.source } else emptySet<String>()
                val enabledEntities = if (!allEnabled) entities.filter { it.isEnabled } else entities
                val explicitlyEnabled = entities.filter { it.isEnabled }.mapToSet { it.source }
                val sources = enabledEntities.toSources(skipNsfw, order).filter { info ->
                    !info.mangaSource.isBroken || info.mangaSource.name in explicitlyEnabled
                }
                EnabledSourcesSnapshot(
                    sources = sources,
                    disabledNames = disabledNames,
                    enabledNames = enabledNames,
                    allEnabled = allEnabled,
                )
            }
        } else {
            combine(
                dao.observeAll(false, order),
                observeJarParserSourceChanges(),
                mihonExtensionManager.installedExtensions,
                aniyomiExtensionManager.installedExtensions,
                jsonSourceManager.observeEnabledJsonSources()
            ) { entities, _, _, _, _ ->
                val disabledNames = if (!allEnabled) entities.filter { !it.isEnabled }.mapToSet { it.source } else emptySet<String>()
                val enabledNames = if (!allEnabled) entities.filter { it.isEnabled }.mapToSet { it.source } else emptySet<String>()
                val enabledEntities = if (!allEnabled) entities.filter { it.isEnabled } else entities
                // Broken parsers need an explicit enable (see getEnabledSources); the entity flag, not "all enabled".
                val explicitlyEnabled = entities.filter { it.isEnabled }.mapToSet { it.source }
                val sources = enabledEntities.toSources(skipNsfw, order).filter { info ->
                    !info.mangaSource.isBroken || info.mangaSource.name in explicitlyEnabled
                }
                EnabledSourcesSnapshot(
                    sources = sources,
                    disabledNames = disabledNames,
                    enabledNames = enabledNames,
                    allEnabled = allEnabled,
                )
            }
        }.onEach { snapshot ->
            traceBrowseSources {
                "core_snapshot sources=${snapshot.sources.size} enabledNames=${snapshot.enabledNames.size} " +
                    "disabledNames=${snapshot.disabledNames.size} allEnabled=${snapshot.allEnabled}"
            }
        }
    }.flattenLatest()
        .combine(observeExternalSources()) { snapshot, external ->
            val list = ArrayList<ContentSourceInfo>()
            external.forEach {
                if (it.name !in snapshot.disabledNames) {
                    list.add(ContentSourceInfo(it, isEnabled = true, isPinned = true))
                }
            }
            list.addAll(snapshot.sources)
            snapshot.copy(sources = list).also {
                traceBrowseSources { "external_stage external=${external.size} total=${it.sources.size}" }
            }
        }
        .combine(observeJsonSources()) { snapshot, jsonSources ->
            val list = ArrayList<ContentSourceInfo>()
            list.addAll(snapshot.sources)

            val existingNames = snapshot.sources.mapToSet { it.mangaSource.name }
            jsonSources.forEach { jsonSource ->
                if (jsonSource.name !in existingNames) {
                    list.add(ContentSourceInfo(jsonSource, isEnabled = jsonSource.isEnabled, isPinned = jsonSource.isPinned))
                }
            }
            snapshot.copy(sources = list).also {
                traceBrowseSources { "json_stage json=${jsonSources.size} total=${it.sources.size}" }
            }
        }
        .combine(observeMihonSources()) { snapshot, mihonSources ->
            val list = ArrayList<ContentSourceInfo>()
            list.addAll(snapshot.sources)

            val existingNames = snapshot.sources.mapToSet { it.mangaSource.name }
            mihonSources.forEach { mihonSource ->
                val isVisible = if (snapshot.allEnabled) true else mihonSource.name in snapshot.enabledNames
                if (isVisible && mihonSource.name !in existingNames && mihonSource.name !in snapshot.disabledNames) {
                    list.add(ContentSourceInfo(mihonSource, isEnabled = true, isPinned = false))
                }
            }
            snapshot.copy(sources = list).also {
                traceBrowseSources { "mihon_stage extensions=${mihonSources.size} total=${it.sources.size}" }
            }
        }
        .combine(observeAniyomiSources()) { snapshot, aniyomiSources ->
            val list = ArrayList<ContentSourceInfo>()
            list.addAll(snapshot.sources)

            val existingNames = snapshot.sources.mapToSet { it.mangaSource.name }
            aniyomiSources.forEach { aniyomiSource ->
                val isVisible = if (snapshot.allEnabled) true else aniyomiSource.name in snapshot.enabledNames
                if (isVisible && aniyomiSource.name !in existingNames && aniyomiSource.name !in snapshot.disabledNames) {
                    list.add(ContentSourceInfo(aniyomiSource, isEnabled = true, isPinned = false))
                }
            }
            snapshot.copy(sources = list).also {
                traceBrowseSources { "aniyomi_stage extensions=${aniyomiSources.size} total=${it.sources.size}" }
            }
        }
        .combine(observeIReaderSources()) { snapshot, ireaderSources ->
            val list = ArrayList<ContentSourceInfo>()
            list.addAll(snapshot.sources)

            val existingNames = snapshot.sources.mapToSet { it.mangaSource.name }
            ireaderSources.forEach { ireaderSource ->
                val isVisible = if (snapshot.allEnabled) true else ireaderSource.name in snapshot.enabledNames
                if (isVisible && ireaderSource.name !in existingNames && ireaderSource.name !in snapshot.disabledNames) {
                    list.add(ContentSourceInfo(ireaderSource, isEnabled = true, isPinned = false))
                }
            }
            snapshot.copy(sources = list).also {
                traceBrowseSources { "ireader_stage extensions=${ireaderSources.size} total=${it.sources.size}" }
            }
        }
        .combine(observeTsundokuSources()) { snapshot, tsundokuSources ->
            val list = ArrayList<ContentSourceInfo>()
            list.addAll(snapshot.sources)

            val existingNames = snapshot.sources.mapToSet { it.mangaSource.name }
            tsundokuSources.forEach { tsundokuSource ->
                val isVisible = if (snapshot.allEnabled) true else tsundokuSource.name in snapshot.enabledNames
                if (isVisible && tsundokuSource.name !in existingNames && tsundokuSource.name !in snapshot.disabledNames) {
                    list.add(ContentSourceInfo(tsundokuSource, isEnabled = true, isPinned = false))
                }
            }
            canonicalizeSourceInfosByName(list).also {
                traceBrowseSources { "tsundoku_stage extensions=${tsundokuSources.size} total=${it.size}" }
            }
        }
        .combine(sourceAvailabilityRepository.observeAvailability()) { sources, availability ->
            sources.map { info ->
                info.copy(
                    availability = availability[info.mangaSource.name] ?: ContentSourceAvailability.UNKNOWN,
                )
            }.also {
                traceBrowseSources { "availability_stage entries=${availability.size} total=${it.size}" }
            }
        }
        .combine(tvBoxRepositorySelection) { sources, selection ->
            sources.filter { it.mangaSource.isVisibleForTvBoxRepository(selection.activeId) }
        }
        .combine(dao.observeAll()) { sources, positions ->
            when (sortOrder()) {
                // The scores rank what is not pinned; everything else about the order is still the reader's.
                SourcesSortOrder.MANUAL, SourcesSortOrder.RECOMMENDED,
                SourcesSortOrder.COMMUNITY_POPULARITY, SourcesSortOrder.STABILITY ->
                    manualSourceOrder(sources, positions.associate { it.source to it.sortKey }, { it.name }) { it.isPinned }
                else -> sources
            }
        }
        .combine(sourceScoreRanker.revision) { sources, _ ->
            if (sortOrder() == SourcesSortOrder.RECOMMENDED) sourceScoreRanker.recommended(sources) else sources
        }

    /**
     * 对齐 legado-with-MD3：浏览(发现)仅展示具备 exploreUrl 的源；仅提供 searchUrl 的源不应出现在浏览页。
     *
     * 说明：
     * - 仅针对 JSON_LEGADO 源做该过滤（避免误伤 JS/TVBox 等其它 JSON 类型）。
     * - 搜索仍使用 `getEnabledSources()`，不受影响。
     */
    fun observeEnabledBrowseSources(): StateFlow<List<ContentSourceInfo>> = enabledBrowseSources

    private fun createEnabledBrowseSourcesFlow(): Flow<List<ContentSourceInfo>> {
        return combine(
            observeEnabledSources(),
            settings.observeAsFlow(AppSettings.KEY_EXPLORE_HIDE_EMPTY_SOURCES) { isEmptySourcesHiddenInExplore },
        ) { sources, hideEmptySources ->
            if (hideEmptySources) {
                sources.filterNot {
                    it.availability == ContentSourceAvailability.EMPTY ||
                        it.availability == ContentSourceAvailability.CLOUDFLARE
                }
            } else {
                sources
            }
        }
    }

    /**
     * Observes all Aniyomi sources.
     */
    private fun observeAniyomiSources(): Flow<List<org.skepsun.kototoro.aniyomi.model.AniyomiAnimeSource>> {
        if (EditionProfile.isPure) return kotlinx.coroutines.flow.flowOf(emptyList())
        return combine(
            aniyomiExtensionManager.installedExtensions,
            observeIsNsfwDisabled()
        ) { _, _ ->
            getEnabledAniyomiSources()
        }
    }

    /**
     * Observes all enabled JSON sources as ContentSource instances.
     *
     * @return Flow emitting list of JSON sources wrapped as ContentSource
     */
    private fun observeJsonSources(): Flow<List<JsonSourceListSource>> {
        if (EditionProfile.isPure) return kotlinx.coroutines.flow.flowOf(emptyList())
        return combine(
            jsonDao.observeEnabledSummaries(),
            observeIsNsfwDisabled(),
            tvBoxRepositorySelection,
        ) { entities, skipNsfw, selection ->
            entities
                .filter { TVBoxRepositorySelector.isVisible(it.type, it.config, selection.activeId) }
                .map(::JsonSourceListSource)
                .filter { source -> !skipNsfw || !source.isNsfw() }
        }
    }

    /**
     * Observes all Mihon sources.
     *
     * @return Flow emitting list of Mihon sources
     */
    private fun observeMihonSources(): Flow<List<org.skepsun.kototoro.mihon.model.MihonMangaSource>> {
        return combine(
            mihonExtensionManager.installedExtensions,
            observeIsNsfwDisabled()
        ) { _, _ ->
            getEnabledMihonSources()
        }
    }

    fun observeAll(): Flow<List<Pair<ContentSource, Boolean>>> = dao.observeAll().map { entities ->
        val result = ArrayList<Pair<ContentSource, Boolean>>(entities.size)
        for (entity in entities) {
            val source = entity.source.toContentSourceOrNull() ?: continue
            if (source in allContentSources) {
                result.add(source to entity.isEnabled)
            }
        }
        result
    }.onStart { assimilateNewSources() }

    private val lockStore: org.skepsun.kototoro.settings.sources.lock.SourceLockStore?
        get() = runCatching { org.skepsun.kototoro.settings.sources.lock.SourceLockStore.get(context) }.getOrNull()

    fun lockState(name: String): Boolean? = lockStore?.get(name)

    fun observeLocks(): Flow<Map<String, Boolean>> = lockStore?.locks ?: kotlinx.coroutines.flow.flowOf(emptyMap())

    fun observeLock(source: ContentSource): Flow<Boolean?> = observeLocks().map { it[source.name] }.distinctUntilChanged()

    /** Locks the source at [lockedEnabled] (and applies that state), or unlocks it when null. */
    suspend fun setSourceLock(source: ContentSource, lockedEnabled: Boolean?) {
        val store = lockStore ?: return
        store.set(source.name, lockedEnabled)
        if (lockedEnabled != null) {
            setSourcesEnabledImpl(listOf(source), lockedEnabled, force = true)
        }
    }

    suspend fun setSourcesEnabled(sources: Collection<ContentSource>, isEnabled: Boolean): ReversibleHandle {
        setSourcesEnabledImpl(sources, isEnabled)
        return ReversibleHandle {
            setSourcesEnabledImpl(sources, !isEnabled)
        }
    }

    /**
     * Batched [setSourceLock]. Entries whose lock is already [lockedEnabled] are left alone, and unlocking a source that
     * has no lock writes nothing (no marker flood).
     */
    suspend fun setSourceLocks(entries: Map<ContentSource, Boolean?>) {
        val store = lockStore ?: return
        val changed = entries.filter { (source, lock) -> store.get(source.name) != lock }
        if (changed.isEmpty()) return
        store.setAll(changed.mapKeys { it.key.name })
        for (lock in listOf(true, false)) {
            val sources = changed.filterValues { it == lock }.keys
            if (sources.isNotEmpty()) setSourcesEnabledImpl(sources, lock, force = true)
        }
    }

    /**
     * Once per process and again after every external change of the lock prefs (settings sync): forces every locked source into its locked state. The lock map lives in its own
     * preferences, so a backup restore / sync can leave the DB row disagreeing with the lock (the list
     * shows the lock, Explore uses the DB). The lock always wins.
     */
    private suspend fun reconcileLocks() {
        val store = lockStore ?: return
        val revision = store.externalRevision.get()
        if (revision == lastReconciledLockRevision) return
        lastReconciledLockRevision = revision
        val locks = store.locks.value
        if (locks.isEmpty()) return
        val jsonOn = locks.filter { it.value && it.key.startsWith("JSON_") }.keys.toList()
        val jsonOff = locks.filter { !it.value && it.key.startsWith("JSON_") }.keys.toList()
        if (jsonOn.isNotEmpty()) jsonSourceManager.toggleSourcesBatch(jsonOn, true)
        if (jsonOff.isNotEmpty()) jsonSourceManager.toggleSourcesBatch(jsonOff, false)
        val nativeLocks = locks.filterKeys { !it.startsWith("JSON_") }
        if (nativeLocks.isNotEmpty()) {
            sourceStateModifiedStore.withLocalChanges(db, nativeLocks.keys) {
                for ((name, enabled) in nativeLocks) dao.setEnabled(name, enabled, BuildConfig.VERSION_CODE)
            }
        }
    }

    /**
     * Every source name the app knows about, with no NSFW / preset / language filtering:
     * all db rows plus every manager pool (built-in, JAR/plugin, Mihon, Aniyomi, IReader, Tsundoku, Cloudstream, JSON).
     */
    private suspend fun getUnfilteredPoolNames(): Set<String> {
        val names = LinkedHashSet<String>()
        getAllAvailableSourcesForListing().mapTo(names) { it.name }
        dao.findAll().mapTo(names) { it.source }
        return names
    }

    suspend fun setSourcesEnabledExclusive(sources: Set<ContentSource>) {
        val allNames = getUnfilteredPoolNames()
        val enabledNames = sources.map { it.name }.toSet()
        val locks = lockStore?.locks?.value.orEmpty()

        val jsonSourcesToEnable = mutableListOf<String>()
        val jsonSourcesToDisable = mutableListOf<String>()
        val nativeSourcesToEnable = mutableListOf<String>()
        val nativeSourcesToDisable = mutableListOf<String>()

        for (name in allNames) {
            val isEnabled = locks[name] ?: (name in enabledNames)
            if (name.startsWith("JSON_")) {
                if (isEnabled) jsonSourcesToEnable.add(name) else jsonSourcesToDisable.add(name)
            } else {
                if (isEnabled) nativeSourcesToEnable.add(name) else nativeSourcesToDisable.add(name)
            }
        }

        if (jsonSourcesToEnable.isNotEmpty()) jsonSourceManager.toggleSourcesBatch(jsonSourcesToEnable, true)
        if (jsonSourcesToDisable.isNotEmpty()) jsonSourceManager.toggleSourcesBatch(jsonSourcesToDisable, false)

        // Rows must exist before the UPDATEs below; done outside withLocalChanges to avoid re-entering it.
        assimilateNewSources(force = true)
        sourceStateModifiedStore.withLocalChanges(db) {
            for (name in nativeSourcesToEnable) dao.setEnabled(name, true, BuildConfig.VERSION_CODE)
            for (name in nativeSourcesToDisable) dao.setEnabled(name, false, BuildConfig.VERSION_CODE)
        }
        settings.isAllSourcesEnabled = false
    }

    suspend fun disableAllSources() {
        val currentEnabled = getEnabledSources()
        setSourcesEnabledImpl(currentEnabled, false)
        settings.isAllSourcesEnabled = false
    }

    suspend fun setPositions(sources: List<ContentSource>) {
        sourceStateModifiedStore.withLocalChanges(db) {
            val existing = dao.findAll()
            var nextKey = (existing.maxOfOrNull { it.sortKey } ?: -1) + 1
            dao.insertIfAbsent(sources.distinctBy { it.name }.map { source ->
                MangaSourceEntity(
                    source = source.name,
                    isEnabled = true,
                    sortKey = nextKey++,
                    addedIn = BuildConfig.VERSION_CODE,
                    lastUsedAt = 0,
                    isPinned = (source as? ContentSourceInfo)?.isPinned == true,
                    cfState = CloudFlareHelper.PROTECTION_NOT_DETECTED,
                )
            })
            val order = org.skepsun.kototoro.core.util.mergeManualOrder(
                dao.findAll().map { it.source }, sources.map { it.name },
            )
            for ((index, name) in order.withIndex()) {
                dao.setSortKey(name, index)
            }
        }
    }

    suspend fun setSourceSortKey(source: String, sortKey: Int) {
        sourceStateModifiedStore.withLocalChanges(db, setOf(source)) {
            dao.setSortKey(source, sortKey)
        }
    }

    /**
     * Gives the native sources a collision-free manual order: [leading] first (in the given order),
     * then every other row in its existing order.
     */
    suspend fun applySourceOrder(leading: List<String>) {
        sourceStateModifiedStore.withLocalChanges(db) {
            val existing = dao.findAll().sortedBy { it.sortKey }.map { it.source }
            val known = existing.toHashSet()
            val head = leading.distinct().filter { it in known }
            val headSet = head.toHashSet()
            val order = head + existing.filter { it !in headSet }
            for ((index, name) in order.withIndex()) {
                dao.setSortKey(name, index)
            }
        }
    }

    suspend fun getSourcesForReorder(): List<ContentSourceInfo> {
        assimilateNewSources()
        return createEnabledSourcesFlow().first().filterNot { it.isLocal }
    }

    suspend fun loadSourceOrder(): List<org.skepsun.kototoro.core.ui.compose.ReorderItem> =
        withContext(Dispatchers.IO) {
            getSourcesForReorder().map { source ->
                org.skepsun.kototoro.core.ui.compose.ReorderItem(
                    key = source.name,
                    title = source.getTitle(context),
                    group = buildList {
                        if (source.isPinned) add(context.getString(R.string.source_pinned))
                        if (settings.isSourcesGroupedByLanguage) add(source.locale.ifBlank { "—" })
                    }.joinToString(" · "),
                )
            }.sortedBy { it.group }
        }

    suspend fun saveSourceOrder(names: List<String>) = withContext(Dispatchers.IO) {
        val available = getSourcesForReorder().associateBy { it.name }
        setPositions(names.mapNotNull(available::get))
        settings.sourcesSortOrder = SourcesSortOrder.MANUAL
    }

    fun observeHasNewSources(): Flow<Boolean> = observeIsNsfwDisabled().map { skipNsfw ->
        val sources = dao.findAllFromVersion(BuildConfig.VERSION_CODE).toSources(skipNsfw, null)
        sources.isNotEmpty() && sources.size != allContentSources.size
    }.onStart { assimilateNewSources() }

    fun observeHasNewSourcesForBadge(): Flow<Boolean> = combine(
        settings.observeAsFlow(AppSettings.KEY_SOURCES_VERSION) { sourcesVersion },
        observeIsNsfwDisabled(),
    ) { version, skipNsfw ->
        if (version < BuildConfig.VERSION_CODE) {
            val sources = dao.findAllFromVersion(version).toSources(skipNsfw, null)
            sources.isNotEmpty()
        } else {
            false
        }
    }.onStart {
        emit(false)
        assimilateNewSources()
    }.distinctUntilChanged()

    fun clearNewSourcesBadge() {
        settings.sourcesVersion = BuildConfig.VERSION_CODE
    }

    private suspend fun assimilateNewSources(force: Boolean = false): Boolean {
        if (!force && isNewSourcesAssimilated.getAndSet(true)) {
            traceBrowseSources { "assimilate skipped force=false alreadyCompleted=true" }
            return false
        }
        val startedAt = SystemClock.elapsedRealtime()
        traceBrowseSources { "assimilate started force=$force" }
        isNewSourcesAssimilated.set(true)
        migrateBrokenSourceVisibility()
        val new = getNewSources()
        if (new.isEmpty()) {
            traceBrowseSources {
                "assimilate completed force=$force new=0 durationMs=${SystemClock.elapsedRealtime() - startedAt}"
            }
            return false
        }
        var maxSortKey = dao.getMaxSortKey()
        val isAllEnabled = settings.isAllSourcesEnabled
        // A new row of a locked source is created in its locked state, so the row never disagrees with the lock.
        val locks = lockStore?.locks?.value.orEmpty()
        val entities = new.map { x ->
            MangaSourceEntity(
                source = x.name,
                // A parser marked broken starts disabled even under "all sources enabled"; the user can enable it in
                // extension management. Group locks still win.
                isEnabled = locks[x.name] ?: (isAllEnabled && !x.isBroken),
                sortKey = ++maxSortKey,
                addedIn = BuildConfig.VERSION_CODE,
                lastUsedAt = 0,
                isPinned = false,
                cfState = CloudFlareHelper.PROTECTION_NOT_DETECTED,
            )
        }
        dao.insertIfAbsent(entities)
        traceBrowseSources {
            "assimilate completed force=$force new=${entities.size} durationMs=${SystemClock.elapsedRealtime() - startedAt}"
        }
        return true
    }

    /** Creates the db rows of every installed source that has none yet (public entry point of the assimilation). */
    suspend fun syncSourceRows() {
        assimilateNewSources(force = true)
    }

    /**
     * Broken parsers used to be hidden by a global "show broken sources" switch whatever their own enabled flag said,
     * so rows created under "all sources enabled" are enabled without the user ever choosing them. Now that the flag
     * decides, disable those rows once for everyone who kept the switch off, so nothing that was hidden appears.
     * Users who had the switch on keep seeing them. Retries until the plugins have loaded and report broken parsers.
     */
    private suspend fun migrateBrokenSourceVisibility() {
        if (settings.isBrokenSourceVisibilityMigrated) return
        val broken = allContentSources.filter { it.isBroken }.map { it.name }
        if (broken.isEmpty()) return
        if (!settings.isShowBrokenSources) {
            broken.forEach { dao.setEnabled(it, false, BuildConfig.VERSION_CODE) }
        }
        settings.isBrokenSourceVisibilityMigrated = true
        traceBrowseSources { "broken source visibility migrated broken=${broken.size} showBroken=${settings.isShowBrokenSources}" }
    }

    suspend fun isSetupRequired(): Boolean {
        return !settings.hasSeenPluginWelcome || (settings.sourcesVersion == 0 && dao.findAllEnabledNames().isEmpty())
    }

    suspend fun setIsPinned(sources: Collection<ContentSource>, isPinned: Boolean): ReversibleHandle {
        setSourcesPinnedImpl(sources, isPinned)
        return ReversibleHandle {
            setSourcesPinnedImpl(sources, !isPinned)
        }
    }

    suspend fun trackUsage(source: ContentSource) {
        if (!settings.isIncognitoModeEnabled(source.isNsfw())) {
            dao.setLastUsed(source.name, System.currentTimeMillis())
        }
    }

    private suspend fun setSourcesEnabledImpl(
        requested: Collection<ContentSource>,
        isEnabled: Boolean,
        force: Boolean = false,
    ) {
        val locks = if (force) emptyMap() else lockStore?.locks?.value.orEmpty()
        val sources = if (locks.isEmpty()) requested else requested.filter { it.name !in locks }
        if (sources.isEmpty()) return
        if (!isEnabled && settings.isAllSourcesEnabled) {
            materializeAllEnabledState()
        }

        val nativeSources = mutableListOf<String>()
        val jsonSources = mutableListOf<String>()
        for (source in sources) {
            if (source.name.startsWith("JSON_")) {
                jsonSources.add(source.name)
            } else {
                nativeSources.add(source.name)
            }
        }

        if (jsonSources.isNotEmpty()) {
            jsonSourceManager.toggleSourcesBatch(jsonSources, isEnabled)
        }

        if (nativeSources.isNotEmpty()) {
            sourceStateModifiedStore.withLocalChanges(db, nativeSources.toSet()) {
                for (name in nativeSources) {
                    dao.setEnabled(name, isEnabled, BuildConfig.VERSION_CODE)
                }
            }
        }
    }

    private suspend fun materializeAllEnabledState() {
        val allNames = getUnfilteredPoolNames()
        val locks = lockStore?.locks?.value.orEmpty()
        val nativeOn = mutableListOf<String>()
        val nativeOff = mutableListOf<String>()
        val jsonOn = mutableListOf<String>()
        val jsonOff = mutableListOf<String>()
        for (name in allNames) {
            val isEnabled = locks[name] ?: true
            val target = if (name.startsWith("JSON_")) {
                if (isEnabled) jsonOn else jsonOff
            } else {
                if (isEnabled) nativeOn else nativeOff
            }
            target.add(name)
        }

        if (jsonOn.isNotEmpty()) jsonSourceManager.toggleSourcesBatch(jsonOn, true)
        if (jsonOff.isNotEmpty()) jsonSourceManager.toggleSourcesBatch(jsonOff, false)

        if (nativeOn.isNotEmpty() || nativeOff.isNotEmpty()) {
            assimilateNewSources(force = true)
            sourceStateModifiedStore.withLocalChanges(db) {
                for (name in nativeOn) dao.setEnabled(name, true, BuildConfig.VERSION_CODE)
                for (name in nativeOff) dao.setEnabled(name, false, BuildConfig.VERSION_CODE)
            }
        }

        settings.isAllSourcesEnabled = false
    }

    private suspend fun normalizeAllEnabledFlagIfNeeded() {
        if (!settings.isAllSourcesEnabled) {
            return
        }
        if (dao.findAll().any { !it.isEnabled }) {
            settings.isAllSourcesEnabled = false
        }
    }

    private suspend fun getNewSources(): MutableSet<out ContentSource> {
        val entities = dao.findAll()
        val existing = entities.mapToSet { it.source }
        val result = LinkedHashSet<ContentSource>()
        val totalSources = buildList {
            addAll(allContentSources)
            addAll(getEnabledMihonSources())
            addAll(getEnabledAniyomiSources())
            addAll(getEnabledIReaderSources())
            addAll(getEnabledTsundokuNovelSources())
        }
        for (source in totalSources) {
            if (source.name !in existing) {
                result.add(source)
            }
        }
        return result
    }

    private suspend fun setSourcesPinnedImpl(sources: Collection<ContentSource>, isPinned: Boolean) {
        val nativeSources = mutableListOf<String>()
        val jsonSources = mutableListOf<String>()
        for (source in sources) {
            if (source.name.startsWith("JSON_")) {
                jsonSources.add(source.name)
            } else {
                nativeSources.add(source.name)
            }
        }

        if (jsonSources.isNotEmpty()) {
            jsonSourceManager.setSourcesPinnedBatch(jsonSources, isPinned)
        }

        if (nativeSources.isNotEmpty()) {
            sourceStateModifiedStore.withLocalChanges(db, nativeSources.toSet()) {
                for (name in nativeSources) {
                    dao.setPinned(name, isPinned, BuildConfig.VERSION_CODE)
                }
            }
        }
    }

    /**
     * Gets the source type label for a given source.
     * This is useful for displaying the source type in the UI.
     *
     * @param source The manga source
     * @return A human-readable label for the source type
     */
    fun getSourceTypeLabel(source: ContentSource): String {
        return sourceTypeIdentifier.getSourceTypeLabel(source.name)
    }

    /**
     * Observes sources grouped by content type.
     *
     * @param contentGroup The content group to filter by
     * @return Flow emitting list of sources in the specified content group
     */
    fun observeSourcesByContentGroup(
        contentGroup: org.skepsun.kototoro.core.jsonsource.ContentGroup
    ): Flow<List<ContentSourceInfo>> {
        return observeEnabledSources().map { sources ->
            sources.filter { sourceInfo ->
                sourceGroupManager.getContentGroup(sourceInfo.mangaSource) == contentGroup
            }
        }
    }

    /**
     * Observes sources grouped by origin type.
     *
     * @param originGroup The origin group to filter by
     * @return Flow emitting list of sources in the specified origin group
     */
    fun observeSourcesByOriginGroup(
        originGroup: org.skepsun.kototoro.core.jsonsource.OriginGroup
    ): Flow<List<ContentSourceInfo>> {
        return observeEnabledSources().map { sources ->
            sources.filter { sourceInfo ->
                sourceGroupManager.getOriginGroup(sourceInfo.mangaSource) == originGroup
            }
        }
    }

    /**
     * Observes counts of sources in each group.
     *
     * @return Flow emitting map of SourceGroup to count
     */
    fun observeGroupCounts(): Flow<Map<org.skepsun.kototoro.core.jsonsource.SourceGroup, Int>> {
        return observeEnabledSources().map { sources ->
            val mangaSources = sources.map { it.mangaSource }
            sourceGroupManager.getGroupCounts(mangaSources)
        }
    }

    /**
     * Checks if a source is a JSON source.
     *
     * @param source The manga source
     * @return true if the source is a JSON source
     */
    fun isJsonSource(source: ContentSource): Boolean {
        return sourceTypeIdentifier.isJsonSource(source.name)
    }

    /**
     * Gets the source type for a given source.
     *
     * @param source The manga source
     * @return The SourceType enum value
     */
    fun getSourceType(source: ContentSource): org.skepsun.kototoro.core.jsonsource.SourceType {
        return sourceTypeIdentifier.getSourceType(source.name)
    }

    private fun observeExternalSources(): Flow<List<ExternalContentSource>> {
        if (EditionProfile.isPure) return kotlinx.coroutines.flow.flowOf(emptyList())
        return callbackFlow {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    trySendBlocking(intent)
                }
            }
            ContextCompat.registerReceiver(
                context,
                receiver,
                IntentFilter().apply {
                    addAction(Intent.ACTION_PACKAGE_ADDED)
                    addAction(Intent.ACTION_PACKAGE_VERIFIED)
                    addAction(Intent.ACTION_PACKAGE_REPLACED)
                    addAction(Intent.ACTION_PACKAGE_REMOVED)
                    addAction(Intent.ACTION_PACKAGE_FULLY_REMOVED)
                    addDataScheme("package")
                },
                ContextCompat.RECEIVER_EXPORTED,
            )
            awaitClose { context.unregisterReceiver(receiver) }
        }.onStart {
            emit(null)
        }.map {
            getExternalSources()
        }.distinctUntilChanged()
            .conflate()
    }

    fun getExternalSources(): List<ExternalContentSource> {
        if (EditionProfile.isPure) return emptyList()
        return context.packageManager.queryIntentContentProviders(
            Intent("app.kototoro.parser.PROVIDE_MANGA"), 0,
        ).map { resolveInfo ->
            ExternalContentSource(
                packageName = resolveInfo.providerInfo.packageName,
                authority = resolveInfo.providerInfo.authority,
            )
        }
    }

    private fun List<MangaSourceEntity>.toSources(
        skipNsfwSources: Boolean,
        sortOrder: SourcesSortOrder?,
    ): MutableList<ContentSourceInfo> {
        val isAllEnabled = settings.isAllSourcesEnabled
        // The getter rebuilds the full set from three live flows; resolve it once per pass, not per row.
        val registrySources = allContentSources
        val result = ArrayList<ContentSourceInfo>(size)
        for (entity in this) {
            val source = entity.source.toContentSourceOrNull() ?: continue
            // JSON enable/pin state is owned by its own table; merge it in observeJsonSources instead.
            if (source is JsonContentSource) continue
            if (skipNsfwSources && source.isNsfw()) {
                continue
            }
            // Allow native sources, Mihon sources, and JSON sources
            val isKnownSource = if (EditionProfile.isPure) {
                source in registrySources ||
                    source is org.skepsun.kototoro.mihon.model.MihonMangaSource
            } else {
                source in registrySources ||
                    source is org.skepsun.kototoro.mihon.model.MihonMangaSource ||
                    source is org.skepsun.kototoro.aniyomi.model.AniyomiAnimeSource ||
                    source is org.skepsun.kototoro.ireader.model.IReaderMangaSource ||
                    source is org.skepsun.kototoro.tsundoku.model.TsundokuNovelSource ||
                    source is org.skepsun.kototoro.core.jsonsource.JsonContentSource
            }

            if (isKnownSource) {
                result.add(
                    ContentSourceInfo(
                        mangaSource = source,
                        isEnabled = (entity.isEnabled || isAllEnabled),
                        isPinned = entity.isPinned,
                    ),
                )
            }
        }
        if (sortOrder == SourcesSortOrder.ALPHABETIC) {
            result.sortWith(compareBy<ContentSourceInfo> { !it.isPinned }.thenBy { it.getTitle(context) })
        }
        return result
    }

    private fun observeIsNsfwDisabled() = settings.observeAsFlow(AppSettings.KEY_DISABLE_NSFW) {
        isNsfwContentDisabled
    }

    private data class EnabledJsonSourcesSnapshot(
        val sources: List<JsonContentSource>,
        val activeRepositoryId: String?,
    )

    private fun observeSortOrder() = settings.observeAsFlow(AppSettings.KEY_SOURCES_ORDER) {
        sortOrder()
    }

    private fun observeAllEnabled() = settings.observeAsFlow(AppSettings.KEY_SOURCES_ENABLED_ALL) {
        isAllSourcesEnabled
    }.onStart {
        normalizeAllEnabledFlagIfNeeded()
    }

    private fun String.toContentSourceOrNull(allowFallback: Boolean = true): ContentSource? {
        // Try Global Registry for PluginContentSources first
        org.skepsun.kototoro.core.extensions.GlobalExtensionManager.contentSources.value.find { it.name == this }?.let {
            if (!EditionProfile.isPure || it.getContentType().contentFamily() == ContentTypeFamily.MANGA) {
                return it
            }
            return null
        }
        org.skepsun.kototoro.core.extensions.GlobalExtensionManager.mangaSources.value.find { it.name == this }?.let {
            val wrapped = cachedKotatsuSources.getOrPut(it.name) {
                org.skepsun.kototoro.core.parser.kotatsu.KotatsuParserSource(it)
            }
            if (!EditionProfile.isPure || wrapped.getContentType().contentFamily() == ContentTypeFamily.MANGA) {
                return wrapped
            }
            return null
        }
        if (!EditionProfile.isPure) {
            cloudstreamRuntimeManager.findSourceByName(this)?.let { return it }
        }

        // Try Mihon sources
        if (startsWith("MIHON_")) {
            mihonExtensionManager.getMihonMangaSources().find { it.name == this }?.let { return it }
        }

        if (!EditionProfile.isPure) {
            // Try Aniyomi sources
            if (startsWith("ANIYOMI_")) {
                aniyomiExtensionManager.installedExtensions.value.flatMap { ext ->
                    ext.catalogueSources.map { catalogueSource ->
                        org.skepsun.kototoro.aniyomi.model.AniyomiAnimeSource(
                            animeCatalogueSource = catalogueSource,
                            pkgName = ext.pkgName,
                            isNsfw = ext.isNsfw
                        )
                    }
                }.find { it.name == this }?.let { return it }
            }

            // Try IReader sources
            if (startsWith("IREADER_")) {
                ireaderExtensionManager.getIReaderMangaSources().find { it.name == this }?.let { return it }
            }

            // Try Tsundoku sources
            if (startsWith("TSUNDOKU_")) {
                tsundokuExtensionManager.getTsundokuNovelSources().find { it.name == this }?.let { return it }
            }

            // Try JSON sources
            if (startsWith("JSON_")) {
                // The name is the entity id; hit the manager's per-id cache instead of re-running a
                // full-table observe per resolved source, which froze every listing pass.
                val entity = kotlinx.coroutines.runBlocking { jsonSourceManager.getById(this@toContentSourceOrNull) }
                if (entity != null) {
                    return org.skepsun.kototoro.core.jsonsource.JsonContentSource(entity)
                }
            }
        }

        if (!allowFallback) return null
        // Fallback to anonymous/static wrapper
        val fallback = org.skepsun.kototoro.core.model.ContentSource(this)
        if (EditionProfile.isPure && fallback != LocalMangaSource) {
            return null
        }
        return if (fallback == org.skepsun.kototoro.core.model.UnknownContentSource) null else fallback
    }

    private fun ContentSource.isAllowedInPure(): Boolean {
        val unwrapped = unwrap()
        return when (unwrapped) {
            LocalMangaSource -> true
            is org.skepsun.kototoro.mihon.model.MihonMangaSource -> true
            is org.skepsun.kototoro.core.extensions.PluginContentSource ->
                unwrapped.getContentType().contentFamily() == ContentTypeFamily.MANGA
            is org.skepsun.kototoro.core.parser.kotatsu.KotatsuParserSource ->
                unwrapped.delegate is org.skepsun.kototoro.core.extensions.PluginMangaSource &&
                    unwrapped.getContentType().contentFamily() == ContentTypeFamily.MANGA
            else -> false
        }
    }

    /**
     * Loaded source for [sourceName] across every ecosystem (Mihon, Aniyomi, IReader, JSON…), or the
     * static/unresolved placeholder from [org.skepsun.kototoro.core.model.ContentSource] when nothing provides it.
     */
    fun resolveSource(sourceName: String): ContentSource =
        sourceName.toContentSourceOrNull(allowFallback = false)
            ?: org.skepsun.kototoro.core.model.ContentSource(sourceName)

    fun isSourceAvailable(sourceName: String): Boolean {
        val source = org.skepsun.kototoro.core.model.ContentSource(sourceName)
        if (EditionProfile.isPure) {
            return when (source) {
                LocalMangaSource -> true
                LocalNovelSource,
                LocalVideoSource,
                is ExternalContentSource -> false
                else -> sourceName.toContentSourceOrNull(allowFallback = false) != null
            }
        }
        return when (source) {
            LocalMangaSource,
            LocalNovelSource,
            LocalVideoSource -> true
            is ExternalContentSource -> source.isAvailable(context)
            else -> sourceName.toContentSourceOrNull(allowFallback = false) != null
        }
    }

    private fun canonicalizeSourcesByName(sources: List<ContentSource>): List<ContentSource> {
        if (sources.size <= 1) {
            return sources
        }
        return LinkedHashMap<String, ContentSource>(sources.size).apply {
            sources.forEach { source ->
                putIfAbsent(source.name, source)
            }
        }.values.toList()
    }

    private fun canonicalizeSourceInfosByName(sources: List<ContentSourceInfo>): List<ContentSourceInfo> {
        if (sources.size <= 1) {
            return sources
        }
        return LinkedHashMap<String, ContentSourceInfo>(sources.size).apply {
            sources.forEach { source ->
                putIfAbsent(source.mangaSource.name, source)
            }
        }.values.toList()
    }
}

/** Never infer disabled from repository, language or other visibility filters. */
internal fun explicitlyDisabledSources(inventory: List<ContentSource>, disabledNativeIds: Set<String>): Set<ContentSource> =
    inventory.filterTo(LinkedHashSet()) { source ->
        // JSON rows own their enable flag even if there is a conflicting native bookkeeping row.
        val json = source.unwrap() as? JsonContentSource
        if (json != null) !json.isEnabled else source.name in disabledNativeIds
    }


internal fun MutableList<ContentSource>.retainTvBoxScope(activeId: String?, allRepositories: Boolean) {
    if (!allRepositories) retainAll { it.isVisibleForTvBoxRepository(activeId) }
}

private fun ContentSource.isVisibleForTvBoxRepository(activeId: String?): Boolean {
    return when (val source = unwrap()) {
        is JsonContentSource -> source.isVisibleForTvBoxRepository(activeId)
        is JsonSourceListSource -> source.isVisibleForTvBoxRepository(activeId)
        else -> true
    }
}

/**
 * The order the reader arranged, over sources of every kind: pinned first, then by the position saved for each. One
 * without a position stays behind those with one.
 */
internal fun <T> manualSourceOrder(
    sources: List<T>,
    positions: Map<String, Int>,
    nameOf: (T) -> String,
    isPinned: (T) -> Boolean,
): List<T> = sources.sortedWith(compareBy<T> { !isPinned(it) }.thenBy { positions[nameOf(it)] ?: Int.MAX_VALUE })
