package org.skepsun.kototoro.settings.sources.unified

import android.content.Context
import org.skepsun.kototoro.core.model.getTitle
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.util.Log
import androidx.annotation.VisibleForTesting
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.core.model.ContentTypeFamily
import org.skepsun.kototoro.core.model.contentFamily
import org.skepsun.kototoro.core.util.ext.getDisplayMessage
import org.skepsun.kototoro.core.db.entity.JsonSourceEntity
import org.skepsun.kototoro.core.db.entity.JsonSourceType
import org.skepsun.kototoro.core.extensions.GlobalExtensionManager
import org.skepsun.kototoro.extensions.repo.MAX_REPOSITORY_PROBE_BYTES
import org.skepsun.kototoro.core.extensions.SourceInputIntent
import org.skepsun.kototoro.core.extensions.countSourceEntries
import org.skepsun.kototoro.core.extensions.detectSourceInput
import org.skepsun.kototoro.core.jsonsource.JsonSourceImportMetadata
import org.skepsun.kototoro.core.jsonsource.JsonSourceManager
import org.skepsun.kototoro.core.github.VersionId
import org.skepsun.kototoro.core.lnreader.LNReaderPluginInfo
import org.skepsun.kototoro.core.lnreader.LNReaderRepository
import org.skepsun.kototoro.core.lnreader.LNReaderPluginMetadata
import org.skepsun.kototoro.core.model.jsonsource.TVBoxStoredConfig
import org.skepsun.kototoro.core.model.ContentSourceAvailability
import org.skepsun.kototoro.core.network.jsonsource.JsonSourceHttpClient
import org.skepsun.kototoro.core.network.jsonsource.LegadoHttpClient
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.observeAsStateFlow
import org.skepsun.kototoro.core.ui.BaseViewModel
import org.skepsun.kototoro.core.util.ext.getDisplayMessage
import org.skepsun.kototoro.explore.data.ContentSourcesRepository
import org.skepsun.kototoro.explore.data.SourceAvailabilityRepository
import org.skepsun.kototoro.extensions.runtime.ExternalExtensionReloadGate
import org.skepsun.kototoro.extensions.runtime.LocalApkExtensionSupport
import org.skepsun.kototoro.extensions.install.ExtensionInstallDownloadState
import org.skepsun.kototoro.extensions.install.ExtensionInstallMode
import org.skepsun.kototoro.extensions.install.ExtensionInstallPolicy
import org.skepsun.kototoro.extensions.install.ExtensionInstallResult
import org.skepsun.kototoro.extensions.install.ExtensionInstallService
import org.skepsun.kototoro.extensions.install.SystemPackageInstallSession
import org.skepsun.kototoro.extensions.repo.ExternalExtensionRepo
import org.skepsun.kototoro.extensions.repo.ExternalExtensionRepoRepository
import org.skepsun.kototoro.extensions.repo.ExternalExtensionType
import org.skepsun.kototoro.extensions.repo.InstalledExtensionSignatureValidator
import org.skepsun.kototoro.extensions.repo.RepoAvailableExtension
import org.skepsun.kototoro.mihon.MihonExtensionManager
import org.skepsun.kototoro.aniyomi.AniyomiExtensionManager
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.model.ContentListFilter
import org.skepsun.kototoro.parsers.util.runCatchingCancellable
import org.skepsun.kototoro.ireader.IReaderExtensionManager
import org.skepsun.kototoro.sync.google.domain.ExtensionRemovalLog
import org.skepsun.kototoro.tsundoku.TsundokuExtensionManager
import org.skepsun.kototoro.settings.sources.extensions.ExtensionBatchUpdateStateMachine
import org.skepsun.kototoro.settings.sources.extensions.isNewerThanInstalled
import org.skepsun.kototoro.settings.sources.extensions.normalizeExtensionLanguageCode
import org.skepsun.kototoro.settings.sources.extensions.normalizePackageNameForMatching
import org.skepsun.kototoro.settings.sources.extensions.toInstalledIReaderPackageName
import javax.inject.Inject

private const val TAG = "UnifiedSourcesVM"
private const val REFRESH_PACKAGES_TIMEOUT_MS = 30_000L
private const val REPOSITORY_SWAP_RESTORE_TIMEOUT_MS = 8_000L
/** Coalesces bursts of catalog inputs into one rebuild (install progress ticks, DB churn). */
private const val CATALOG_RECOMPOSE_COALESCE_MS = 150L
/** How long "update all" still passes over a package updated on its own while the page lists its old version. */
private const val INSTALL_SETTLE_TIMEOUT_MS = 10_000L
/** Minimum gap between silent (non-user) catalog seeds; re-entering the screen reuses the snapshot. */
private const val SILENT_CATALOG_SEED_TTL_MS = 5 * 60_000L

/**
 * Process-wide snapshot of the last successful silent catalog seed. A new ViewModel instance
 * (screen re-entry) restores it instead of hitting the network again within the TTL.
 */
private object UnifiedCatalogSeedCache {
    @Volatile
    private var snapshot: Snapshot? = null

    class Snapshot(
        val fetchedAtMs: Long,
        val externalExtensions: List<RepoAvailableExtension>,
        val lnReaderPlugins: List<LnReaderAvailablePlugin>,
        val jsonPackages: List<UnifiedSourcePackageItem>,
    )

    fun freshOrNull(nowMs: Long = System.currentTimeMillis()): Snapshot? {
        val current = snapshot ?: return null
        return current.takeIf { nowMs - it.fetchedAtMs < SILENT_CATALOG_SEED_TTL_MS }
    }

    fun store(
        externalExtensions: List<RepoAvailableExtension>,
        lnReaderPlugins: List<LnReaderAvailablePlugin>,
        jsonPackages: List<UnifiedSourcePackageItem>,
    ) {
        snapshot = Snapshot(
            fetchedAtMs = System.currentTimeMillis(),
            externalExtensions = externalExtensions,
            lnReaderPlugins = lnReaderPlugins,
            jsonPackages = jsonPackages,
        )
    }
}

internal fun shouldRecommendMissingExtensionSource(
    sourceId: Long,
    installedSourceIds: Set<Long>,
): Boolean = sourceId !in installedSourceIds

internal data class MissingExtensionSourceCandidate(
    val sourceKey: String,
    val sourceId: Long,
    val kind: UnifiedSourceKind,
    val persistedDisplayName: String?,
)

/**
 * Missing Mihon/Aniyomi sources worth recommending: those still referenced by the user's
 * active favourites/history ([referencedSourceKeys]) whose extension is not installed.
 * [displayNamesByKey] (from `source_origins`) only supplies labels, never candidates.
 */
internal fun missingExtensionSourceCandidates(
    referencedSourceKeys: Collection<String>,
    displayNamesByKey: Map<String, String?>,
    installedSourceIds: Set<Long>,
): List<MissingExtensionSourceCandidate> = referencedSourceKeys.asSequence()
    .distinct()
    .mapNotNull { sourceKey ->
        val kind = when {
            sourceKey.startsWith("MIHON_") -> UnifiedSourceKind.MIHON
            sourceKey.startsWith("ANIYOMI_") -> UnifiedSourceKind.ANIYOMI
            else -> return@mapNotNull null
        }
        val sourceId = sourceKey.substringAfter('_').toLongOrNull() ?: return@mapNotNull null
        MissingExtensionSourceCandidate(sourceKey, sourceId, kind, displayNamesByKey[sourceKey])
    }
    .filter { shouldRecommendMissingExtensionSource(it.sourceId, installedSourceIds) }
    .toList()

internal fun resolveMissingExtensionSourceLabel(
    sourceKey: String,
    persistedDisplayName: String?,
    catalogNamesById: Map<Long, String>,
): String {
    val readablePersistedName = persistedDisplayName
        ?.trim()
        ?.takeIf { it.isNotBlank() && !it.equals(sourceKey, ignoreCase = true) }
    val sourceId = sourceKey.substringAfter('_', "").toLongOrNull()
    return readablePersistedName
        ?: sourceId?.let(catalogNamesById::get)?.trim()?.takeIf { it.isNotBlank() }
        ?: sourceKey
}

/**
 * SavedState keys written by the Activity/UI agent for process restoration of a source
 * recovery deep link (T5.2). Read in [UnifiedSourcesViewModel.init].
 */
const val DL_SAVED_STATE_TAB = "dl_initialTab"
const val DL_SAVED_STATE_PACKAGE = "dl_package"
const val DL_SAVED_STATE_SOURCE_KEY = "dl_sourceKey"

@HiltViewModel
class UnifiedSourcesViewModel @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val catalogRepository: UnifiedSourceCatalogRepository,
    private val contentSourcesRepository: ContentSourcesRepository,
    private val sourceAvailabilityRepository: SourceAvailabilityRepository,
    private val packageRemovalCleanup: org.skepsun.kototoro.extensions.install.PackageRemovalCleanup,
    private val jsonSourceManager: JsonSourceManager,
    private val legadoHttpClient: LegadoHttpClient,
    @JsonSourceHttpClient private val okHttpClient: OkHttpClient,
    private val extensionRepoRepository: ExternalExtensionRepoRepository,
    private val installService: ExtensionInstallService,
    private val signatureValidator: InstalledExtensionSignatureValidator,
    private val settings: AppSettings,
    private val mihonExtensionManager: MihonExtensionManager,
    private val aniyomiExtensionManager: AniyomiExtensionManager,
    private val ireaderExtensionManager: IReaderExtensionManager,
    private val tsundokuExtensionManager: TsundokuExtensionManager,
    private val cloudstreamRuntimeManager: org.skepsun.kototoro.cloudstream.runtime.CloudstreamRuntimeManager,
    private val database: org.skepsun.kototoro.core.db.MangaDatabase,
    private val mirrorRepository: org.skepsun.kototoro.core.github.GitHubMirrorCatalogRepository,
    private val savedStateHandle: SavedStateHandle,
) : BaseViewModel() {

    suspend fun loadSourceOrder(): List<org.skepsun.kototoro.core.ui.compose.ReorderItem> =
        contentSourcesRepository.loadSourceOrder()

    suspend fun saveSourceOrder(names: List<String>) =
        contentSourcesRepository.saveSourceOrder(names)

    private val availableExternalExtensions = MutableStateFlow<List<RepoAvailableExtension>>(emptyList())
    private val availableLnReaderPlugins = MutableStateFlow<List<LnReaderAvailablePlugin>>(emptyList())
    private val availableJsonPackages = MutableStateFlow<List<UnifiedSourcePackageItem>>(emptyList())
    private val installingLnReaderPackageIds = MutableStateFlow<Set<String>>(emptySet())
    private val pendingUninstallIntents = ArrayDeque<Intent>()

    /** System uninstalls handed to the OS: package to its source names (gone once the package is removed). */
    private data class PendingUninstall(
        val packageName: String,
        val sourceNames: List<String>,
        val type: ExternalExtensionType?,
        val localApkEcosystem: String? = null,
    )
    private val pendingUninstalls = java.util.concurrent.ConcurrentHashMap<String, PendingUninstall>()
    private val lnReaderPackageSnapshot = combine(
        availableLnReaderPlugins,
        installingLnReaderPackageIds,
        availableJsonPackages,
    ) { plugins, installingIds, jsonPackages ->
        AvailablePackageSnapshot(plugins, installingIds, jsonPackages)
    }
    private val lnReaderRepository = LNReaderRepository(okHttpClient, jsonSourceManager, settings, mirrorRepository)
    private val batchUpdateState = ExtensionBatchUpdateStateMachine()

    /** Guards [batchUpdateState], [installClaims], [installerWait] and [holdsReloadGate]: installs end on IO threads. */
    private val batchLock = Any()

    /** The batch waiting for the system installer; cancelled together with the batch. */
    private var installerWait: Job? = null

    /** An install started from this page, from the request until its package needs no install any more. */
    private class InstallClaim(val packageName: String)

    /**
     * Unlike [ExtensionInstallService.installing] these also cover the system installer and the time [uiState]
     * needs to show the new version, so "update all" can pass over packages that are being updated on their own.
     */
    private val installClaims = MutableStateFlow<List<InstallClaim>>(emptyList())

    @VisibleForTesting
    internal val claimedPackages: Flow<List<String>> = installClaims.map { claims -> claims.map { it.packageName } }
    private val filterState = MutableStateFlow(
        UnifiedSourcesFilterState(
            languages = settings.extensionLanguages.normalizeLanguageCodes(),
            isStrictLanguageFilter = settings.isStrictExtensionLanguageFilter,
        ),
    )
    /**
     * Optimistic enabled-state overrides keyed by source id, merged into [uiState] on
     * every emission so the enable/disable switch never waits for the catalog rebuild.
     * Each entry is retired once the authoritative rebuild reports the same value.
     */
    private val _enabledOverrides = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    @Volatile
    private var pendingRepositoryEdit: Pair<UnifiedSourceRepositoryItem, UnifiedSourcesUiState.Ready>? = null
    private val _events = MutableSharedFlow<UnifiedSourcesEvent>(extraBufferCapacity = 1)
    val events: SharedFlow<UnifiedSourcesEvent> = _events.asSharedFlow()
    val updateAllInProgress: StateFlow<Boolean> = batchUpdateState.inProgress
    private var holdsReloadGate = false

    /**
     * Packages the running batch already updated (package id → repo version installed). The batch
     * reloads once at the end, so until then these rows are shown as installed from this map; a later,
     * newer repo version no longer matches and shows as an update again.
     */
    private val batchUpdatedVersions = MutableStateFlow<Map<String, Long>>(emptyMap())

    init {
        // Process restoration of a deep link: 5A writes these keys into saved state before
        // the ViewModel is recreated.
        savedStateHandle.get<String>(DL_SAVED_STATE_PACKAGE)
            ?.takeIf { it.isNotBlank() }
            ?.let(::setSearchQuery)
        // The repository filter dropdown needs each package's repositoryId, which only exists
        // once the configured repository indexes are merged in — previously that happened on
        // an explicit pull-refresh only, so on a cold page open every package carried a null
        // repository and the dropdown stayed hidden. Seed the available catalogs silently
        // once per ViewModel; a later manual refresh simply replaces the same state.
        if (availableExternalExtensions.value.isEmpty()) {
            val cachedSeed = UnifiedCatalogSeedCache.freshOrNull()
            if (cachedSeed != null) {
                availableExternalExtensions.value = cachedSeed.externalExtensions
                availableLnReaderPlugins.value = cachedSeed.lnReaderPlugins
                availableJsonPackages.value = cachedSeed.jsonPackages
            } else {
                viewModelScope.launch(Dispatchers.IO) {
                    runCatching {
                        withTimeoutOrNull(REFRESH_PACKAGES_TIMEOUT_MS) {
                            refreshAllCatalogPackages(externalExtensionTypes())
                            UnifiedCatalogSeedCache.store(
                                externalExtensions = availableExternalExtensions.value,
                                lnReaderPlugins = availableLnReaderPlugins.value,
                                jsonPackages = availableJsonPackages.value,
                            )
                        }
                    }
                }
            }
        }
    }

    /**
     * Applies a source-management deep link (parsed by the UI agent's
     * `UnifiedSourcesDeepLinkParser`): package filter → search query.
     */
    fun applyDeepLink(link: UnifiedSourcesDeepLink) {
        link.packageFilter
            ?.takeIf { it.isNotBlank() }
            ?.let(::setSearchQuery)
    }

    /**
     * Heavy catalog pipeline (rebuilds only on Room invalidation / runtime change / repo change).
     * Kept separate from [filterState] so search queries and filter chip toggles never trigger
     * a multi-second full catalog rebuild.
     */
    private val fullCatalogState: Flow<FullCatalogData> = combine(
        combine(
            catalogRepository.observeState(),
            availableExternalExtensions,
            combine(
                installService.downloadStates.distinctUntilChanged { a, b ->
                    a.size == b.size && a.all { (k, v) -> b.containsKey(k) && b[k]?.progressPercent == v.progressPercent }
                },
                installService.installing,
            ) { downloads, installing -> downloads to installing },
            lnReaderPackageSnapshot,
        ) { catalog, availableExtensions, downloadInputs, lnReaderSnapshot ->
            catalog
                .withAvailableExternalPackages(availableExtensions, downloadInputs.first, downloadInputs.second)
                .withAvailableLnReaderPackages(lnReaderSnapshot.plugins, lnReaderSnapshot.installingPackageIds)
                .withAvailableJsonPackages(lnReaderSnapshot.jsonPackages)
        },
        database.getSourceOriginsDao().observeAll().distinctUntilChanged(),
        database.getMangaDao().observeExtensionSourcesReferencedByUserState().distinctUntilChanged(),
        availableExternalExtensions,
    ) { catalog, sourceOrigins, referencedSourceKeys, availableExtensions ->
        catalog.toFullCatalogData(sourceOrigins, referencedSourceKeys, availableExtensions)
    }
        // Bursts (install progress ticks, DB writes from reading history) collapse into one rebuild,
        // and an identical rebuild is not re-emitted downstream.
        .debounceAfterFirst(CATALOG_RECOMPOSE_COALESCE_MS)
        .distinctUntilChanged()
        .flowOn(Dispatchers.Default).catch { e ->
        Log.e(TAG, "Error in fullCatalogState flow", e)
        emit(FullCatalogData())
    }

    private val baseSourcesUiState: Flow<UnifiedSourcesUiState.Ready> = combine(
        fullCatalogState,
        filterState,
        contentSourcesRepository.observeDiscovery(),
    ) { catalogData, filters, discovery ->
        val visibleRepositories = catalogData.repositories.filterBy(filters)
        val visiblePackages = catalogData.packages.filterBy(filters, catalogData.repositoriesById)
        val visibleSources = catalogData.sources
            .filterBy(filters, catalogData.repositoriesById, catalogData.packagesById)
            .withDiscovery(discovery)

        UnifiedSourcesUiState.Ready(
            filters = filters,
            repositories = visibleRepositories,
            packages = visiblePackages,
            sources = visibleSources,
            allRepositories = catalogData.repositories,
            allPackages = catalogData.packages,
            allSources = catalogData.sources,
            availableKinds = catalogData.availableKinds,
            availableContentTypes = catalogData.availableContentTypes,
            availableLocationTypes = catalogData.availableLocationTypes,
            availableLanguages = catalogData.availableLanguages,
            recommendedPackages = catalogData.recommendedPackages,
            missingSourcesWithoutMatch = catalogData.missingSourcesWithoutMatch,
            suggestedRepositoriesForMissing = catalogData.suggestedRepositoriesForMissing,
        )
    }.flowOn(Dispatchers.Default).catch { e ->
        Log.e(TAG, "Error in baseSourcesUiState flow", e)
        emit(
            UnifiedSourcesUiState.Ready(
                filters = filterState.value,
                repositories = emptyList(),
                packages = emptyList(),
                sources = emptyList(),
                allRepositories = emptyList(),
                allPackages = emptyList(),
                allSources = emptyList(),
                availableKinds = emptyList(),
                availableContentTypes = emptyList(),
                availableLocationTypes = emptyList(),
                availableLanguages = emptyList(),
            )
        )
    }

    val uiState: StateFlow<UnifiedSourcesUiState> = combine(
        baseSourcesUiState,
        _enabledOverrides,
        batchUpdatedVersions,
    ) { state, enabledOverrides, batchUpdated ->
        pruneAgreedEnabledOverrides(state, enabledOverrides)
        state.withEnabledOverrides(enabledOverrides).withBatchUpdatedPackages(batchUpdated)
    }.distinctUntilChanged().stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = UnifiedSourcesUiState.Loading,
    )

    val sideloadSystemApkUpdatesEnabled: StateFlow<Boolean> = settings.observeAsStateFlow(
        scope = viewModelScope,
        key = AppSettings.KEY_SIDELOAD_SYSTEM_APK_UPDATES,
        valueProducer = { isSideloadSystemApkUpdatesEnabled },
    )

    fun setSearchQuery(query: String) {
        filterState.update { it.copy(query = query) }
    }

    fun toggleKind(kind: UnifiedSourceKind) {
        filterState.update { state ->
            state.copy(kinds = state.kinds.toggle(kind))
        }
    }

    fun setKindFilter(kind: UnifiedSourceKind?) {
        filterState.update { state ->
            state.copy(kinds = kind?.let(::setOf) ?: emptySet())
        }
    }

    fun toggleContentType(contentType: ContentType) {
        filterState.update { state ->
            state.copy(contentTypes = state.contentTypes.toggle(contentType))
        }
    }

    fun setPrimaryContentTypeFilter(contentType: ContentType?) {
        setContentTypeFilter(contentType)
    }

    fun setContentTypeFilter(contentType: ContentType?) {
        filterState.update { state ->
            state.copy(contentTypes = contentType?.let(::setOf) ?: emptySet())
        }
    }

    fun setRepositoryFilter(repositoryId: String?) {
        filterState.update { it.copy(repositoryId = repositoryId) }
    }

    fun toggleLocationType(locationType: UnifiedRepositoryLocationType) {
        filterState.update { state ->
            state.copy(locationTypes = state.locationTypes.toggle(locationType))
        }
    }

    fun toggleLanguage(language: String) {
        val normalized = language.normalizeLanguageCode()
        if (normalized.isBlank()) {
            return
        }
        filterState.update { state ->
            state.copy(languages = state.languages.toggle(normalized))
        }
    }

    fun setEnabledFilter(filter: UnifiedEnabledFilter) {
        filterState.update { it.copy(enabledFilter = filter) }
    }

    fun setAvailabilityFilter(filter: UnifiedAvailabilityFilter) {
        filterState.update { it.copy(availabilityFilter = filter) }
    }

    fun setTestAvailabilityFilter(filter: UnifiedTestAvailabilityFilter) {
        filterState.update { it.copy(testAvailabilityFilter = filter) }
    }

    fun setNsfwFilter(filter: UnifiedNsfwFilter) {
        filterState.update { it.copy(nsfwFilter = filter) }
    }

    fun setLockFilter(filter: UnifiedLockFilter) {
        filterState.update { it.copy(lockFilter = filter) }
    }

    fun clearLanguages() {
        filterState.update { it.copy(languages = emptySet()) }
    }

    fun applyPreferredLanguages() {
        filterState.update {
            val availableLanguages = (uiState.value as? UnifiedSourcesUiState.Ready)
                ?.availableLanguages
                .orEmpty()
                .toSet()
            it.copy(
                languages = settings.contentLanguages.normalizeLanguageCodes()
                    .filterTo(LinkedHashSet()) { language -> language in availableLanguages },
            )
        }
    }

    fun setStrictLanguageFilter(isStrict: Boolean) {
        settings.isStrictExtensionLanguageFilter = isStrict
        filterState.update { it.copy(isStrictLanguageFilter = isStrict) }
    }

    fun toggleStrictLanguageFilter() {
        setStrictLanguageFilter(!filterState.value.isStrictLanguageFilter)
    }

    fun setPackageStatusFilter(filter: UnifiedPackageStatusFilter) {
        filterState.update { it.copy(packageStatusFilter = filter) }
    }

    fun clearFilters() {
        filterState.value = UnifiedSourcesFilterState(
            availabilityFilter = UnifiedAvailabilityFilter.AVAILABLE,
            packageStatusFilter = UnifiedPackageStatusFilter.ALL,
            isStrictLanguageFilter = settings.isStrictExtensionLanguageFilter,
        )
    }

    fun refreshInstalledSources() {
        val disabledSourcesBeforeRefresh = uiState.value.disabledSourcesForPackageRefresh()
        launchLoadingJob(Dispatchers.IO) {
            try {
                withTimeout(REFRESH_PACKAGES_TIMEOUT_MS) {
                    reloadExternalExtensionManagers()
                }
            } catch (e: TimeoutCancellationException) {
                emitMessage(appContext.getString(R.string.unified_sources_refresh_timeout))
            } finally {
                restoreDisabledSources(disabledSourcesBeforeRefresh)
            }
        }
    }

    fun refreshRepositories() {
        refreshPackageCatalog(reloadInstalledExtensions = false)
    }

    fun refreshPackages() {
        refreshPackageCatalog(reloadInstalledExtensions = true)
    }

    fun refreshPackagesAfterGroupApply() {
        // Group application has already persisted its source states. The debounced UI snapshot
        // can still describe the previous state and must not be written back after this refresh.
        refreshPackageCatalog(reloadInstalledExtensions = true, preserveDisabledSources = false)
    }

    private fun refreshPackageCatalog(
        refreshRepositories: Boolean = true,
        showLoading: Boolean = true,
        reloadInstalledExtensions: Boolean,
        preserveDisabledSources: Boolean = true,
    ) {
        val disabledSourcesBeforeRefresh = uiState.value.disabledSourcesForPackageRefresh(preserveDisabledSources)
        val refreshBlock: suspend kotlinx.coroutines.CoroutineScope.() -> Unit = {
            try {
                withTimeout(REFRESH_PACKAGES_TIMEOUT_MS) {
                    val types = externalExtensionTypes()
                    if (reloadInstalledExtensions) {
                        reloadExternalExtensionManagers()
                    }
                    if (refreshRepositories) {
                        types.forEach { type -> extensionRepoRepository.refresh(type) }
                    }
                    refreshAllCatalogPackages(types)
                    if (showLoading) {
                        emitRefreshFailures(types)
                    }
                }
            } catch (e: TimeoutCancellationException) {
                if (showLoading) {
                    emitMessage(appContext.getString(R.string.unified_sources_refresh_timeout))
                }
            } finally {
                restoreDisabledSources(disabledSourcesBeforeRefresh)
            }
        }
        if (showLoading) {
            launchLoadingJob(Dispatchers.IO, block = refreshBlock)
        } else {
            launchJob(Dispatchers.IO, block = refreshBlock)
        }
    }

    private suspend fun restoreDisabledSources(sources: List<ContentSource>) {
        if (sources.isNotEmpty()) {
            withContext(NonCancellable) {
                contentSourcesRepository.setSourcesEnabled(sources, false)
            }
        }
    }

    private suspend fun emitRefreshFailures(types: List<ExternalExtensionType>) {
        val failedRepositories = types
            .flatMap { type -> extensionRepoRepository.getByType(type) }
            .filter { !it.lastError.isNullOrBlank() }
            .map { it.displayName }
            .distinct()
        if (failedRepositories.isNotEmpty()) {
            emitMessage(
                appContext.getString(
                    R.string.unified_sources_refresh_partial_failed,
                    failedRepositories.take(3).joinToString(", "),
                ),
            )
        }
    }

    fun installPackage(packageId: String) {
        val item = currentPackage(packageId) ?: return
        installPackage(packageId, item.preferredInstallMode(sideloadSystemApkUpdatesEnabled.value))
    }

    fun installPackage(packageId: String, mode: ExtensionInstallMode) {
        val item = currentPackage(packageId) ?: return
        if (item.state == UnifiedSourcePackageState.INSTALLED || item.packageName in installService.downloadStates.value ||
            item.packageName in installService.installing.value
        ) {
            return
        }
        if (item.state == UnifiedSourcePackageState.UPDATE_AVAILABLE) {
            requestPackageInstall(item, mode, enableAfterInstall = null)
            return
        }
        when (settings.getExtensionInstallPolicy(item.kind.name)) {
            ExtensionInstallPolicy.ASK_EVERY_TIME -> {
                _events.tryEmit(
                    UnifiedSourcesEvent.ConfirmPackageInstall(
                        packageId = item.id,
                        kind = item.kind,
                        name = item.name,
                        sourceCount = item.sourceCount,
                        mode = mode,
                    ),
                )
            }
            ExtensionInstallPolicy.INSTALL_ONLY -> requestPackageInstall(item, mode, enableAfterInstall = false)
            ExtensionInstallPolicy.INSTALL_AND_ENABLE -> requestPackageInstall(item, mode, enableAfterInstall = true)
        }
    }

    fun confirmPackageInstall(
        packageId: String,
        mode: ExtensionInstallMode,
        policy: ExtensionInstallPolicy,
        remember: Boolean,
    ) {
        val item = currentPackage(packageId) ?: return
        if (remember) {
            settings.setExtensionInstallPolicy(item.kind.name, policy)
        }
        requestPackageInstall(
            item = item,
            mode = mode,
            enableAfterInstall = policy == ExtensionInstallPolicy.INSTALL_AND_ENABLE,
        )
    }

    fun getInstallPolicy(kind: UnifiedSourceKind): ExtensionInstallPolicy {
        return settings.getExtensionInstallPolicy(kind.name)
    }

    fun setInstallPolicy(kind: UnifiedSourceKind, policy: ExtensionInstallPolicy) {
        settings.setExtensionInstallPolicy(kind.name, policy)
    }

    fun installPackageWithSystemInstaller(packageId: String) {
        installPackage(packageId, ExtensionInstallMode.SYSTEM)
    }

    fun cancelPackageInstall(packageId: String) {
        val item = currentPackage(packageId) ?: return
        if (item.kind == UnifiedSourceKind.LNREADER) {
            installingLnReaderPackageIds.update { it - item.id }
            return
        }
        val packageName = item.packageName ?: return
        if (synchronized(batchLock) { batchUpdateState.shouldCancelCurrent(packageName) }) {
            cancelUpdateAll()
            return
        }
        installService.cancelDownload(packageName)
    }

    fun uninstallPackage(packageId: String) {
        val item = currentPackage(packageId) ?: return
        val ready = uiState.value as? UnifiedSourcesUiState.Ready ?: return
        launchLoadingJob(Dispatchers.IO) {
            val result = removePackage(item, ready)
            if (result.reloadExternalExtensionManagers) {
                reloadExternalExtensionManagers()
            }
            if (result.removedDirectly) {
                emitMessage(appContext.getString(R.string.removal_completed))
            }
            result.uninstallIntent?.let { dispatchUninstallIntents(listOf(it)) }
        }
    }

    fun deletePackages(packageIds: Set<String>) {
        if (packageIds.isEmpty()) {
            return
        }
        val ready = uiState.value as? UnifiedSourcesUiState.Ready ?: return
        val packageItems = ready.allPackages
            .filter { it.id in packageIds }
            .distinctBy { it.id }
        if (packageItems.isEmpty()) {
            return
        }
        launchLoadingJob(Dispatchers.IO) {
            val uninstallIntents = ArrayList<Intent>(packageItems.size)
            var removedDirectly = false
            var reloadExternalManagers = false
            packageItems.forEach { item ->
                val result = removePackage(item, ready)
                removedDirectly = removedDirectly || result.removedDirectly
                reloadExternalManagers = reloadExternalManagers || result.reloadExternalExtensionManagers
                result.uninstallIntent?.let(uninstallIntents::add)
            }
            if (reloadExternalManagers) {
                reloadExternalExtensionManagers()
            }
            if (removedDirectly) {
                emitMessage(appContext.getString(R.string.removal_completed))
            }
            dispatchUninstallIntents(uninstallIntents)
        }
    }

    fun onPackagePrimaryAction(packageId: String) {
        when (val item = currentPackage(packageId)?.state) {
            UnifiedSourcePackageState.AVAILABLE,
            UnifiedSourcePackageState.UPDATE_AVAILABLE -> installPackage(packageId)

            UnifiedSourcePackageState.UNTRUSTED,
            UnifiedSourcePackageState.INCOMPATIBLE -> currentPackage(packageId)?.let {
                _events.tryEmit(UnifiedSourcesEvent.PackageStateDetails(it))
            }

            UnifiedSourcePackageState.INSTALLING,
            UnifiedSourcePackageState.INSTALLED,
            null -> Unit
        }
    }

    fun onUpdateAllPackagesAction() {
        if (updateAllInProgress.value) {
            cancelUpdateAll()
        } else {
            startUpdateAll()
        }
    }

    fun onUninstallActivityResult() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { cleanUpCompletedUninstalls() }
            dispatchNextPendingUninstall()
        }
    }

    fun onInstallerActivityReturned(taskId: Int) {
        installService.onInstallerActivityReturned(taskId)
    }

    fun onInstallerOpened(intent: Intent, taskId: Int) {
        installService.onInstallerOpened(intent, taskId)
    }

    fun onInstallerLaunchFailed(intent: Intent) {
        installService.onInstallerLaunchFailed(intent)
    }

    fun importLocalJar(uri: Uri) {
        launchLoadingJob(Dispatchers.IO) {
            val fileName = resolveDisplayName(uri)
                ?.takeIf { it.isNotBlank() }
                ?: "plugin_${System.currentTimeMillis()}.jar"
            val pluginsDir = File(appContext.filesDir, "plugins").apply { mkdirs() }
            val destinationFile = File(pluginsDir, fileName)
            appContext.contentResolver.openInputStream(uri)?.use { input ->
                destinationFile.outputStream().use { output ->
                    input.copyTo(output)
                }
            } ?: throw IllegalArgumentException(appContext.getString(R.string.unified_sources_cannot_open_selected_jar))
            GlobalExtensionManager.initialize(appContext)
            emitMessage(appContext.getString(R.string.unified_sources_imported_plugin, fileName))
        }
    }

    /** Recognition is read-only. The normal add flow still owns disclosure, trust and installation. */
    fun resolveSourceAddress(url: String, title: String? = null) {
        launchLoadingJob(Dispatchers.IO) {
            val input = url.trim()
            if (input.isBlank()) return@launchLoadingJob
            val uri = Uri.parse(input)
            val link = if (uri.host == "add-repo" && uri.scheme in setOf("kototoro", "tachiyomi", "aniyomi", "anikku")) {
                UnifiedAddRepoDeepLinkParser.fromUri(uri)
            } else null
            if (link != null && UnifiedAddRepoDeepLinkParser.isSchemeRejected(uri.scheme, EditionProfile.isPure)) {
                emitMessage(appContext.getString(R.string.pure_unsupported_repository_deep_link))
                return@launchLoadingJob
            }
            val cleanUrl = link?.url ?: input
            if (detectSourceInput(cleanUrl) == SourceInputIntent.EXTENSION_FILE) {
                emitMessage(appContext.getString(R.string.unified_sources_address_is_file))
                return@launchLoadingJob
            }
            if (cleanUrl.repositoryHttpUrl() == null) {
                emitMessage(appContext.getString(R.string.extension_repo_invalid_url_message))
                return@launchLoadingJob
            }
            val explicit = link?.kind ?: link?.let { UnifiedAddRepoDeepLinkParser.kindFromScheme(uri.scheme) }
            if (explicit != null && !UnifiedAddRepoDeepLinkParser.isKindAllowed(explicit)) {
                emitMessage(appContext.getString(R.string.pure_unsupported_repository_kind))
                return@launchLoadingJob
            }
            var missingStatus: Int? = null
            val result = try {
                resolveRepositoryAddress(cleanUrl, explicit) { candidate ->
                    legadoHttpClient.get(candidate).use { response ->
                        missingStatus = response.code.takeIf { it == 404 || it == 410 }
                        if (missingStatus != null) return@use null
                        require(response.isSuccessful) {
                            appContext.getString(R.string.unified_sources_http_error, response.code)
                        }
                        val source = response.body.source()
                        require(!source.request(MAX_REPOSITORY_PROBE_BYTES + 1L)) {
                            appContext.getString(R.string.unified_sources_address_unrecognised)
                        }
                        source.readByteArray()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emitMessage(e.getDisplayMessage(appContext.resources))
                _events.emit(UnifiedSourcesEvent.SourceAddressUnrecognised(cleanUrl, title))
                return@launchLoadingJob
            }
            if (result == null) {
                emitMessage(missingStatus?.let { appContext.getString(R.string.unified_sources_http_error, it) }
                    ?: appContext.getString(R.string.unified_sources_address_unrecognised))
                _events.emit(UnifiedSourcesEvent.SourceAddressUnrecognised(cleanUrl, title))
                return@launchLoadingJob
            }
            if (!UnifiedAddRepoDeepLinkParser.isKindAllowed(result.kind)) {
                emitMessage(appContext.getString(R.string.pure_unsupported_repository_kind))
                return@launchLoadingJob
            }
            val names = result.preview?.let { previewSourceNames(result.kind, it, result.url) }.orEmpty()
            _events.emit(
                UnifiedSourcesEvent.SourceAddressResolved(
                    kind = result.kind,
                    url = result.url,
                    title = title,
                    previewCount = if (names.isNotEmpty()) names.size else result.preview?.let { countSourceEntries(it) } ?: 0,
                    previewNames = names,
                ),
            )
        }
    }

    /**
     * Names of what a body would import, read with the same inspectors the import itself uses, so the notice before
     * the add cannot promise something different from what lands in the source list.
     */
    private suspend fun previewSourceNames(
        kind: UnifiedSourceKind,
        body: String,
        url: String,
    ): List<String> = when (kind) {
        UnifiedSourceKind.LEGADO -> jsonSourceManager.inspectLegadoJson(body)
            .getOrNull()
            ?.map { it.bookSourceName }
            ?.filter { it.isNotBlank() }
            .orEmpty()
        UnifiedSourceKind.TVBOX -> jsonSourceManager.inspectTvBoxJson(body, sourceLocator = url)
            .getOrNull()
            .orEmpty()
        else -> emptyList()
    }

    fun addRepositoryFromUrl(
        kind: UnifiedSourceKind,
        url: String,
        title: String? = null,
        enableImportedSources: Boolean = true,
        /**
         * `true` for adds that came from an address the app recognised itself: the user never picked the type, so a
         * failure must offer to retry or to choose the type instead of ending on a message.
         */
        reportFailure: Boolean = false,
    ) {
        launchLoadingJob(Dispatchers.IO) {
            if (!reportFailure) {
                addRepositoryFromUrlImpl(kind, url, title, enableImportedSources)
                return@launchLoadingJob
            }
            try {
                addRepositoryFromUrlImpl(kind, url, title, enableImportedSources)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                emitMessage(e.getDisplayMessage(appContext.resources))
                _events.emit(
                    UnifiedSourcesEvent.SourceAddFailed(
                        kind = kind,
                        url = url.trim(),
                        title = title,
                        message = e.getDisplayMessage(appContext.resources).toString(),
                    ),
                )
            }
        }
    }

    private suspend fun addRepositoryFromUrlImpl(
        kind: UnifiedSourceKind,
        url: String,
        title: String?,
        enableImportedSources: Boolean,
        replacingExternalBaseUrl: String? = null,
    ): Boolean {
        val cleanUrl = url.trim()
        if (cleanUrl.isBlank()) return false
        if (!UnifiedAddRepoDeepLinkParser.isKindAllowed(kind)) {
            emitMessage(appContext.getString(R.string.pure_unsupported_repository_kind))
            return false
        }
        return when (kind) {
            UnifiedSourceKind.LEGADO -> {
                if (settings.legadoRepoUrls.containsRepositoryUrl(cleanUrl)) {
                    emitMessage(appContext.getString(R.string.unified_sources_repository_already_exists))
                    return false
                }
                val packageItem = fetchAvailableLegadoPackage(cleanUrl, title)
                settings.setRepositoryCustomName(repositoryIdForAction(kind, cleanUrl), title)
                settings.legadoRepoUrls = settings.legadoRepoUrls + cleanUrl
                availableJsonPackages.update { packages ->
                    (packages.filterNot { it.repositoryId == packageItem.repositoryId } + packageItem)
                        .sortedBy { it.name.lowercase() }
                }
                emitMessage(appContext.getString(R.string.unified_sources_repository_added))
                true
            }
            UnifiedSourceKind.JS -> {
                importJsonRepository(
                    kind = kind,
                    content = fetchRemoteText(cleanUrl),
                    sourceLocator = cleanUrl,
                    sourceTitle = title,
                    enableImportedSources = enableImportedSources,
                )
            }
            UnifiedSourceKind.TVBOX -> {
                if (settings.tvBoxRepoUrls.containsRepositoryUrl(cleanUrl)) {
                    emitMessage(appContext.getString(R.string.unified_sources_repository_already_exists))
                    return false
                }
                val packageItem = fetchAvailableTvBoxPackage(cleanUrl, title)
                settings.setRepositoryCustomName(repositoryIdForAction(kind, cleanUrl), title)
                settings.tvBoxRepoUrls = settings.tvBoxRepoUrls + cleanUrl
                availableJsonPackages.update { packages ->
                    (packages.filterNot { it.repositoryId == packageItem.repositoryId } + packageItem)
                        .sortedBy { it.name.lowercase() }
                }
                emitMessage(appContext.getString(R.string.unified_sources_repository_added))
                true
            }
            UnifiedSourceKind.LNREADER -> addLnReaderRepository(cleanUrl, title)
            UnifiedSourceKind.CLOUDSTREAM,
            UnifiedSourceKind.MIHON,
            UnifiedSourceKind.ANIYOMI,
            UnifiedSourceKind.IREADER,
            UnifiedSourceKind.JAR,
            UnifiedSourceKind.TSUNDOKU -> prepareExternalRepository(kind, cleanUrl, replacingExternalBaseUrl)
            UnifiedSourceKind.NATIVE -> {
                emitMessage(appContext.getString(R.string.unified_sources_native_no_repository))
                false
            }
        }
    }

    fun addRepositoryFromFile(kind: UnifiedSourceKind, uri: Uri, enableImportedSources: Boolean = true) {
        launchLoadingJob(Dispatchers.IO) {
            if (!UnifiedAddRepoDeepLinkParser.isKindAllowed(kind)) {
                emitMessage(appContext.getString(R.string.pure_unsupported_repository_kind))
                return@launchLoadingJob
            }
            val title = resolveDisplayName(uri)
            val content = appContext.contentResolver.openInputStream(uri)
                ?.bufferedReader()
                ?.use { it.readText() }
                ?: throw IllegalArgumentException(appContext.getString(R.string.unified_sources_cannot_open_selected_file))
            importJsonRepository(
                kind = kind,
                content = content,
                sourceLocator = uri.toString(),
                sourceTitle = title,
                enableImportedSources = enableImportedSources,
            )
        }
    }

    fun addRepositoryFromInline(
        kind: UnifiedSourceKind,
        content: String,
        title: String? = null,
        enableImportedSources: Boolean = true,
    ) {
        val cleanContent = content.trim()
        if (cleanContent.isBlank()) return
        launchLoadingJob(Dispatchers.Default) {
            if (!UnifiedAddRepoDeepLinkParser.isKindAllowed(kind)) {
                emitMessage(appContext.getString(R.string.pure_unsupported_repository_kind))
                return@launchLoadingJob
            }
            val inlineLocator = title
                ?.trim()
                ?.takeIf { it.isNotBlank() }
                ?: "inline:${kind.name.lowercase()}:${System.currentTimeMillis()}"
            importJsonRepository(
                kind = kind,
                content = cleanContent,
                sourceLocator = inlineLocator,
                sourceTitle = title,
                enableImportedSources = enableImportedSources,
            )
        }
    }

    fun refreshRepository(repositoryId: String) {
        val repository = (uiState.value as? UnifiedSourcesUiState.Ready)
            ?.allRepositories
            ?.firstOrNull { it.id == repositoryId }
            ?: return
        launchLoadingJob(Dispatchers.IO) {
            when (repository.kind) {
                UnifiedSourceKind.LEGADO -> {
                    val packageItem = fetchAvailableLegadoPackage(repository.url, repository.name)
                    availableJsonPackages.update { packages ->
                        packages.filterNot { it.repositoryId == repository.id } + packageItem
                    }
                    emitMessage(appContext.getString(R.string.unified_sources_repository_refreshed))
                }
                UnifiedSourceKind.TVBOX -> {
                    val packageItem = fetchAvailableTvBoxPackage(repository.url, repository.name)
                    availableJsonPackages.update { packages ->
                        packages.filterNot { it.repositoryId == repository.id } + packageItem
                    }
                    emitMessage(appContext.getString(R.string.unified_sources_repository_refreshed))
                }
                UnifiedSourceKind.JS -> {
                    if (repository.locationType == UnifiedRepositoryLocationType.INLINE_IMPORT ||
                        repository.locationType == UnifiedRepositoryLocationType.PRESET_ONLY
                    ) {
                        emitMessage(appContext.getString(R.string.unified_sources_repository_manual_refresh_only))
                        return@launchLoadingJob
                    }
                    importJsonRepository(
                        kind = repository.kind,
                        content = loadRepositoryText(repository.url),
                        sourceLocator = repository.url,
                        sourceTitle = repository.name,
                    )
                }
                UnifiedSourceKind.LNREADER -> {
                    refreshAvailableLnReaderPackages()
                    emitMessage(appContext.getString(R.string.unified_sources_repository_refreshed))
                }
                UnifiedSourceKind.CLOUDSTREAM,
                UnifiedSourceKind.MIHON,
                UnifiedSourceKind.ANIYOMI,
                UnifiedSourceKind.IREADER,
                UnifiedSourceKind.JAR,
                UnifiedSourceKind.TSUNDOKU -> refreshExternalRepository(repository)
                UnifiedSourceKind.NATIVE -> emitMessage(appContext.getString(R.string.unified_sources_native_no_repository))
            }
        }
    }

    fun deleteRepository(repositoryId: String) {
        val ready = uiState.value as? UnifiedSourcesUiState.Ready ?: return
        val repository = ready.allRepositories.firstOrNull { it.id == repositoryId } ?: return
        launchLoadingJob(Dispatchers.IO) {
            deleteRepositoryImpl(repository, ready)
        }
    }

    private suspend fun deleteRepositoryImpl(
        repository: UnifiedSourceRepositoryItem,
        ready: UnifiedSourcesUiState.Ready,
    ) {
        when (repository.kind) {
            UnifiedSourceKind.LEGADO -> {
                if (settings.legadoRepoUrls.containsRepositoryUrl(repository.url)) {
                    settings.legadoRepoUrls = settings.legadoRepoUrls.withoutRepositoryUrl(repository.url)
                    settings.setRepositoryCustomName(repository.id, null)
                    availableJsonPackages.update { packages ->
                        packages.filterNot { it.repositoryId == repository.id }
                    }
                    deleteImportedJsonRepositorySources(repository, ready)
                } else {
                    deleteImportedJsonRepositorySources(repository, ready)
                }
            }
            UnifiedSourceKind.TVBOX -> {
                if (settings.tvBoxRepoUrls.containsRepositoryUrl(repository.url)) {
                    settings.tvBoxRepoUrls = settings.tvBoxRepoUrls.withoutRepositoryUrl(repository.url)
                    settings.setRepositoryCustomName(repository.id, null)
                    availableJsonPackages.update { packages ->
                        packages.filterNot { it.repositoryId == repository.id }
                    }
                    deleteImportedJsonRepositorySources(repository, ready)
                } else {
                    deleteImportedJsonRepositorySources(repository, ready)
                }
            }
            UnifiedSourceKind.JS -> {
                deleteImportedJsonRepositorySources(repository, ready)
            }
            UnifiedSourceKind.LNREADER -> {
                settings.lnReaderRepoUrls = settings.lnReaderRepoUrls - repository.url
                settings.setRepositoryCustomName(repository.id, null)
                refreshAvailableLnReaderPackages()
                emitMessage(appContext.getString(R.string.unified_sources_repository_deleted))
            }
            UnifiedSourceKind.CLOUDSTREAM,
            UnifiedSourceKind.MIHON,
            UnifiedSourceKind.ANIYOMI,
            UnifiedSourceKind.IREADER,
            UnifiedSourceKind.JAR,
            UnifiedSourceKind.TSUNDOKU -> deleteExternalRepository(repository)
            UnifiedSourceKind.NATIVE -> emitMessage(appContext.getString(R.string.unified_sources_native_no_repository))
        }
    }

    fun editRepository(
        oldRepository: UnifiedSourceRepositoryItem,
        newKind: UnifiedSourceKind,
        newUrl: String,
        newName: String,
    ) {
        val trimmedUrl = newUrl.trim()
        val trimmedName = newName.trim()
        if (oldRepository.kind == newKind && oldRepository.url == trimmedUrl && oldRepository.name == trimmedName) {
            return
        }
        val ready = uiState.value as? UnifiedSourcesUiState.Ready ?: return
        // Everything runs in one sequential job so the add-side "already exists" check cannot race the delete.
        launchLoadingJob(Dispatchers.IO) {
            if (oldRepository.kind == newKind &&
                normalizeRepositoryUrlForAction(oldRepository.url) == normalizeRepositoryUrlForAction(trimmedUrl)
            ) {
                // Only the name changed: update it in place, never delete the repository.
                renameRepositoryInPlace(oldRepository, trimmedName)
                return@launchLoadingJob
            }
            // Capture per-source state (matched by source name) so it survives the repository swap.
            val captured = if (newKind.isJsonBackedKind() && oldRepository.kind.isJsonBackedKind()) {
                ready.allSources.filter { it.repositoryId == oldRepository.id }
            } else {
                emptyList()
            }
            // Add the new repository first: if that fails the old one is left untouched.
            val awaitsTrust = newKind.toExternalExtensionType() != null
            // External repositories are only added after the trust dialog; keep the old one until then.
            pendingRepositoryEdit = if (awaitsTrust) oldRepository to ready else null
            val replacing = if (awaitsTrust && oldRepository.kind == newKind) externalBaseUrlFor(oldRepository) else null
            // The dialog is prefilled with the current name. For a URL-list repository that never got a custom
            // one, an untouched value is derived from the old URL and must not stick to the new one.
            val keepsDerivedName = trimmedName == oldRepository.name &&
                isUrlListRepository(oldRepository) &&
                oldRepository.id !in settings.repositoryCustomNames
            val added = addRepositoryFromUrlImpl(
                newKind,
                trimmedUrl,
                trimmedName.takeIf { it.isNotBlank() && !keepsDerivedName },
                true,
                replacingExternalBaseUrl = replacing,
            )
            if (!added) {
                pendingRepositoryEdit = null
                return@launchLoadingJob
            }
            if (awaitsTrust) return@launchLoadingJob
            deleteRepositoryImpl(oldRepository, ready)
            if (captured.isNotEmpty()) {
                restoreCapturedSourceState(repositoryIdForAction(newKind, trimmedUrl), captured)
            }
        }
    }

    private suspend fun renameRepositoryInPlace(repository: UnifiedSourceRepositoryItem, newName: String) {
        if (newName.isBlank()) return
        when (repository.kind) {
            UnifiedSourceKind.LEGADO,
            UnifiedSourceKind.TVBOX -> {
                if (isUrlListRepository(repository)) {
                    settings.setRepositoryCustomName(repository.id, newName)
                } else {
                    jsonSourceManager.observeAllJsonSources()
                        .first()
                        .filter { it.jsonRepositoryIdForAction() == repository.id }
                        .forEach { entity ->
                            val config = entity.withRepositoryTitle(newName)
                            if (config != entity.config) {
                                jsonSourceManager.updateSource(entity.copy(config = config))
                            }
                        }
                }
            }
            UnifiedSourceKind.LNREADER -> settings.setRepositoryCustomName(repository.id, newName)
            UnifiedSourceKind.CLOUDSTREAM,
            UnifiedSourceKind.MIHON,
            UnifiedSourceKind.ANIYOMI,
            UnifiedSourceKind.IREADER,
            UnifiedSourceKind.JAR,
            UnifiedSourceKind.TSUNDOKU -> {
                // External repositories keep their name in the database; updating the row makes
                // the Room-backed catalog flow emit the new name to the UI.
                val type = repository.kind.toExternalExtensionType() ?: return
                val baseUrl = externalBaseUrlFor(repository) ?: return
                extensionRepoRepository.rename(type, baseUrl, newName)
            }
            UnifiedSourceKind.NATIVE,
            UnifiedSourceKind.JS -> Unit
        }
    }

    private fun isUrlListRepository(repository: UnifiedSourceRepositoryItem): Boolean = when (repository.kind) {
        UnifiedSourceKind.LEGADO -> settings.legadoRepoUrls.containsRepositoryUrl(repository.url)
        UnifiedSourceKind.TVBOX -> settings.tvBoxRepoUrls.containsRepositoryUrl(repository.url)
        UnifiedSourceKind.LNREADER -> true
        else -> false
    }

    private suspend fun restoreCapturedSourceState(newRepositoryId: String, captured: List<UnifiedSourceItem>) {
        val fresh = withTimeoutOrNull(REPOSITORY_SWAP_RESTORE_TIMEOUT_MS) {
            uiState
                .filterIsInstance<UnifiedSourcesUiState.Ready>()
                .first { state -> state.allSources.any { it.repositoryId == newRepositoryId } }
        }?.allSources?.filter { it.repositoryId == newRepositoryId } ?: return
        val oldByName = captured.associateBy { it.source.name }
        val matches = fresh.mapNotNull { item -> oldByName[item.source.name]?.let { item to it } }
        if (matches.isEmpty()) return
        // Enabled state first: locked sources ignore enable changes, and the lock is re-applied last.
        for (enabled in listOf(true, false)) {
            val group = matches.filter { (_, old) -> old.isEnabled == enabled }.map { (item, _) -> item.source }
            if (group.isNotEmpty()) contentSourcesRepository.setSourcesEnabled(group, enabled)
        }
        val pinned = matches.filter { (_, old) -> old.isPinned }.map { (item, _) -> item.source }
        if (pinned.isNotEmpty()) contentSourcesRepository.setIsPinned(pinned, true)
        for ((item, old) in matches) {
            old.lock?.let { contentSourcesRepository.setSourceLock(item.source, it) }
        }
    }

    fun cancelExternalRepository() {
        pendingRepositoryEdit = null
    }

    fun confirmExternalRepository(repo: ExternalExtensionRepo) {
        val pendingEdit = pendingRepositoryEdit
        pendingRepositoryEdit = null
        launchLoadingJob(Dispatchers.IO) {
            val replacing = pendingEdit?.first
                ?.takeIf { it.kind.toExternalExtensionType() == repo.type }
                ?.let { externalBaseUrlFor(it) }
            when (val result = extensionRepoRepository.confirmAddRepo(repo, replacing)) {
                is ExternalExtensionRepoRepository.AddRepoResult.Success -> {
                    pendingEdit?.let { (old, ready) ->
                        // A same-key edit already replaced the old repository inside confirmAddRepo.
                        if (old.kind.toExternalExtensionType() == null || externalBaseUrlFor(old) != null) {
                            deleteRepositoryImpl(old, ready)
                        }
                    }
                    emitMessage(appContext.getString(R.string.extension_repo_added_message, result.repo.displayName))
                    extensionRepoRepository.refresh(repo.type)
                    refreshAvailableExternalPackages(listOf(repo.type))
                }
                is ExternalExtensionRepoRepository.AddRepoResult.DuplicateFingerprint -> emitMessage(
                    appContext.getString(
                        R.string.extension_repo_duplicate_fingerprint_message,
                        result.existingRepo.displayName,
                    ),
                )
                is ExternalExtensionRepoRepository.AddRepoResult.FetchFailed -> emitMessage(
                    result.error.getDisplayMessage(appContext.resources),
                )
                ExternalExtensionRepoRepository.AddRepoResult.InvalidUrl -> emitMessage(
                    appContext.getString(R.string.extension_repo_invalid_url_message),
                )
                ExternalExtensionRepoRepository.AddRepoResult.RepoAlreadyExists -> emitMessage(
                    appContext.getString(R.string.extension_repo_already_exists_message),
                )
            }
        }
    }

    fun setSourceEnabled(sourceId: String, enabled: Boolean) {
        setSourcesEnabled(setOf(sourceId), enabled)
    }

    /**
     * Overrides the NSFW flag for the given sources. Only sources whose flag actually
     * changes are persisted, so sources already in the target state keep their current
     * (metadata or override based) behavior.
     */
    fun setSourcesNsfw(sourceIds: Set<String>, isNsfw: Boolean) {
        if (sourceIds.isEmpty()) {
            return
        }
        val sourceItems = (uiState.value as? UnifiedSourcesUiState.Ready)
            ?.allSources
            .orEmpty()
            .filter { it.id in sourceIds }
        if (sourceItems.isEmpty()) {
            return
        }
        val changedIds = sourceItems
            .filter { it.isNsfw != isNsfw }
            .mapTo(LinkedHashSet()) { it.id }
        if (changedIds.isEmpty()) {
            return
        }
        viewModelScope.launch(Dispatchers.Default) {
            settings.setSourceNsfwOverride(changedIds, isNsfw)
        }
    }

    fun setSourcesEnabled(sourceIds: Set<String>, enabled: Boolean) {
        if (sourceIds.isEmpty()) {
            return
        }
        val ready = uiState.value as? UnifiedSourcesUiState.Ready ?: return
        // Locked sources ignore bulk/single enable changes in the repository, so they must not get an
        // optimistic override either: it would never agree with the base state and the row would show
        // the wrong switch position until the screen is recreated.
        val sourceItems = ready.allSources.filter { it.id in sourceIds && it.lock == null }
        if (sourceItems.isEmpty()) {
            return
        }
        // Optimistic, instant feedback: the switch stops depending on the full catalog
        // rebuild. The authoritative DB write happens in the background and overrides are
        // retired as soon as the rebuild reports the same value.
        val changedIds = sourceItems.mapTo(HashSet()) { it.id }
        val previousOverrides = _enabledOverrides.value.filterKeys { it in changedIds }
        _enabledOverrides.update { overrides ->
            overrides + sourceItems.associate { it.id to enabled }
        }
        viewModelScope.launch(Dispatchers.Default) {
            val clearsAllEnabledFlag = !enabled && settings.isAllSourcesEnabled
            runCatching {
                if (clearsAllEnabledFlag) {
                    // Materialize the sources that stay enabled WITHOUT resurrecting the one
                    // being disabled, then drop the global flag.
                    val rest = ready.allSources.filter { it.id !in sourceIds }
                    if (rest.isNotEmpty()) {
                        contentSourcesRepository.setSourcesEnabled(rest.map { it.source }, true)
                    }
                    settings.isAllSourcesEnabled = false
                }
                contentSourcesRepository.setSourcesEnabled(sourceItems.map { it.source }, enabled)
            }.onFailure { e ->
                if (e is CancellationException) throw e
                // Roll back the optimistic override and restore the global flag, then report the error.
                _enabledOverrides.update { overrides -> (overrides - changedIds) + previousOverrides }
                if (clearsAllEnabledFlag) {
                    settings.isAllSourcesEnabled = true
                }
                emitMessage(e.getDisplayMessage(appContext.resources))
            }
            // Overrides are retired by [pruneAgreedEnabledOverrides] once the authoritative
            // rebuild agrees with them; never remove them here based on the merged state.
        }
    }

    /**
     * Retires override entries that the authoritative (un-overridden) base rebuild now
     * agrees with. Must compare against the base state — never the merged [uiState] — or
     * the first rebuild after a toggle would drop the override while the DB write is still
     * in flight and the switch would flicker back to the previous state. The re-emission
     * caused by this StateFlow update settles after one pass because the agreed keys are
     * no longer present.
     */
    private fun pruneAgreedEnabledOverrides(
        base: UnifiedSourcesUiState.Ready,
        overrides: Map<String, Boolean>,
    ) {
        if (overrides.isEmpty()) {
            return
        }
        val agreed = base.allSources.agreedOverrideIds(overrides)
        if (agreed.isEmpty()) {
            return
        }
        val baseById = base.allSources.associateBy { it.id }
        _enabledOverrides.update { map ->
            // Only drop when the CURRENT override also agrees with the authoritative base,
            // guarding against a re-toggle racing between the snapshot and the update.
            val drop = agreed.filterTo(mutableSetOf()) { id -> baseById[id]?.isEnabled == map[id] }
            if (drop.isEmpty()) map else map - drop
        }
    }

    fun setSourcesLock(sourceIds: Set<String>, locked: Boolean?) {
        if (sourceIds.isEmpty()) return
        val ready = uiState.value as? UnifiedSourcesUiState.Ready ?: return
        val sourceItems = ready.allSources.filter { it.id in sourceIds }
        if (sourceItems.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            for (item in sourceItems) {
                val targetLock = if (locked == true) item.isEnabled else locked
                contentSourcesRepository.setSourceLock(item.source, targetLock)
            }
        }
    }

    fun setSourcePinned(sourceId: String, pinned: Boolean) {
        val source = (uiState.value as? UnifiedSourcesUiState.Ready)
            ?.allSources
            ?.firstOrNull { it.id == sourceId }
            ?.source
            ?: return
        viewModelScope.launch(Dispatchers.Default) {
            contentSourcesRepository.setIsPinned(setOf(source), pinned)
        }
    }

    private fun currentPackage(packageId: String): UnifiedSourcePackageItem? {
        return (uiState.value as? UnifiedSourcesUiState.Ready)
            ?.allPackages
            ?.firstOrNull { it.id == packageId }
    }

    private suspend fun removePackage(
        item: UnifiedSourcePackageItem,
        ready: UnifiedSourcesUiState.Ready,
    ): PackageRemovalResult {
        if (item.state == UnifiedSourcePackageState.INSTALLING) {
            return PackageRemovalResult()
        }

        if (item.kind.isJsonBackedKind()) {
            val uiSourceIds = ready.allSources
                .filter { it.packageId == item.id }
                .map { it.id }
            val sourceIds = if (uiSourceIds.isNotEmpty()) {
                uiSourceIds
            } else {
                jsonSourceManager.observeAllJsonSources()
                    .first()
                    .filter { it.jsonPackageIdForAction() == item.id }
                    .map { it.id }
            }
            if (sourceIds.isEmpty()) {
                return PackageRemovalResult()
            }
            jsonSourceManager.deleteSourcesBatch(sourceIds)
            packageRemovalCleanup.afterJsonSourcesDeleted(sourceIds)
            return PackageRemovalResult(removedDirectly = true)
        }

        val packageName = item.packageName ?: return PackageRemovalResult()
        val packageSourceNames = ready.allSources.filter { it.packageId == item.id }.map { it.source.name }
        if (item.kind == UnifiedSourceKind.JAR) {
            val pluginDir = File(appContext.filesDir, "plugins")
            val jarFile = File(pluginDir, "$packageName.jar")
            if (jarFile.exists()) {
                jarFile.delete()
            }
            appContext.getSharedPreferences("jar_plugin_versions", Context.MODE_PRIVATE)
                .edit()
                .remove(packageName)
                .remove("${packageName}:repo")
                .remove("${packageName}:repoName")
                .apply()
            ExtensionRemovalLog.record(appContext, "jar", packageName)
            GlobalExtensionManager.initialize(appContext)
            packageRemovalCleanup.afterPackageRemoved(packageName, packageSourceNames)
            return PackageRemovalResult(removedDirectly = true)
        }

        if (item.kind == UnifiedSourceKind.CLOUDSTREAM) {
            val prefs = appContext.getSharedPreferences("cloudstream_plugin_versions", Context.MODE_PRIVATE)
            val archiveName = prefs.getString("${packageName}:archive", null) ?: "$packageName.cs3"
            val pluginDir = File(File(appContext.filesDir, "cloudstream"), "plugins")
            val pluginFile = File(pluginDir, archiveName)
            if (pluginFile.exists()) {
                pluginFile.delete()
            }
            prefs.edit()
                .remove(packageName)
                .remove("${packageName}:name")
                .remove("${packageName}:lang")
                .remove("${packageName}:repo")
                .remove("${packageName}:repoName")
                .remove("${packageName}:archive")
                .remove("${packageName}:icon")
                .apply()
            ExtensionRemovalLog.record(appContext, "cloudstream", packageName)
            cloudstreamRuntimeManager.initialize()
            packageRemovalCleanup.afterPackageRemoved(packageName, packageSourceNames)
            return PackageRemovalResult(removedDirectly = true)
        }

        val ecosystem = item.kind.toLocalApkEcosystem()
        val systemPackageName = if (item.kind == UnifiedSourceKind.IREADER && packageName.startsWith("ireader-")) {
            packageName.toInstalledIReaderPackageName()
        } else {
            packageName
        }
        val systemInstalled = isPackageInstalledOnDevice(systemPackageName)
        if (!systemInstalled) {
            val deletedLocal = ecosystem != null &&
                (
                LocalApkExtensionSupport.deleteManagedLocalPackage(
                    context = appContext,
                    ecosystem = ecosystem,
                    packageName = packageName,
                ) || LocalApkExtensionSupport.deleteManagedLocalPackage(
                    context = appContext,
                    ecosystem = ecosystem,
                    packageName = systemPackageName,
                )
                    )
            if (deletedLocal) {
                ExtensionRemovalLog.record(appContext, checkNotNull(ecosystem), packageName)
                packageRemovalCleanup.afterPackageRemoved(packageName, packageSourceNames)
                return PackageRemovalResult(
                    removedDirectly = true,
                    reloadExternalExtensionManagers = true,
                )
            }
            return PackageRemovalResult()
        }

        val uninstallIntent = buildUninstallIntent(item.kind, packageName)
        uninstallIntent.data?.schemeSpecificPart?.let { systemPkg ->
            pendingUninstalls[systemPkg] = PendingUninstall(
                packageName = packageName,
                sourceNames = packageSourceNames,
                type = item.kind.toExternalExtensionType(),
                localApkEcosystem = ecosystem,
            )
        }
        return PackageRemovalResult(
            uninstallIntent = uninstallIntent,
        )
    }

    private fun isPackageInstalledOnDevice(packageName: String): Boolean = try {
        @Suppress("DEPRECATION")
        appContext.packageManager.getPackageInfo(packageName, 0)
        true
    } catch (_: android.content.pm.PackageManager.NameNotFoundException) {
        false
    }

    /** After the system uninstaller returns: packages that are really gone get the same cleanup as a direct removal. */
    private suspend fun cleanUpCompletedUninstalls() {
        val gone = pendingUninstalls.filterKeys { !isPackageInstalledOnDevice(it) }
        if (gone.isEmpty()) return
        val types = HashSet<ExternalExtensionType?>()
        gone.forEach { (systemPkg, info) ->
            pendingUninstalls.remove(systemPkg)
            val ecosystem = info.localApkEcosystem
            if (ecosystem != null) {
                val deleted = LocalApkExtensionSupport.deleteManagedLocalPackage(
                    context = appContext,
                    ecosystem = ecosystem,
                    packageName = systemPkg,
                ) || LocalApkExtensionSupport.deleteManagedLocalPackage(
                    context = appContext,
                    ecosystem = ecosystem,
                    packageName = info.packageName,
                )
                if (deleted) {
                    ExtensionRemovalLog.record(appContext, ecosystem, systemPkg)
                }
            }
            packageRemovalCleanup.afterPackageRemoved(info.packageName, info.sourceNames)
            types += info.type
        }
        types.forEach { reloadExternalExtensionManagers(it) }
    }

    private fun buildUninstallIntent(kind: UnifiedSourceKind, packageName: String): Intent {
        val uninstallPkg = if (kind == UnifiedSourceKind.IREADER && packageName.startsWith("ireader-")) {
            packageName.toInstalledIReaderPackageName()
        } else {
            packageName
        }
        val action = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            Intent.ACTION_DELETE
        } else {
            @Suppress("DEPRECATION")
            Intent.ACTION_UNINSTALL_PACKAGE
        }
        return Intent(action, Uri.fromParts("package", uninstallPkg, null))
    }

    private suspend fun dispatchUninstallIntents(intents: List<Intent>) {
        if (intents.isEmpty()) {
            return
        }
        val iterator = intents.iterator()
        if (pendingUninstallIntents.isEmpty()) {
            val first = iterator.next()
            while (iterator.hasNext()) {
                pendingUninstallIntents.addLast(iterator.next())
            }
            _events.emit(UnifiedSourcesEvent.StartUninstall(first))
            return
        }
        while (iterator.hasNext()) {
            pendingUninstallIntents.addLast(iterator.next())
        }
    }

    private suspend fun dispatchNextPendingUninstall() {
        val next = pendingUninstallIntents.removeFirstOrNull() ?: return
        _events.emit(UnifiedSourcesEvent.StartUninstall(next))
    }

    private fun requestPackageInstall(
        item: UnifiedSourcePackageItem,
        mode: ExtensionInstallMode,
        enableAfterInstall: Boolean?,
    ) {
        if (item.jsonPayload != null) {
            requestJsonPackageInstall(item, enableAfterInstall ?: true)
        } else if (item.kind == UnifiedSourceKind.LNREADER && item.lnReaderPayload != null) {
            requestLnReaderInstall(item, enableAfterInstall)
        } else {
            requestInstall(
                item = item,
                batchId = null,
                mode = mode,
                enableAfterInstall = enableAfterInstall,
            )
        }
    }

    private fun requestJsonPackageInstall(item: UnifiedSourcePackageItem, enableAfterInstall: Boolean) {
        val payload = item.jsonPayload ?: return
        launchLoadingJob(Dispatchers.IO) {
            importJsonRepository(
                kind = item.kind,
                content = payload.content,
                sourceLocator = payload.sourceLocator,
                sourceTitle = payload.sourceTitle,
                enableImportedSources = enableAfterInstall,
            )
        }
    }

    /**
     * Installs [item] on its own, or for the batch [batchId].
     * @return false when nothing was started, so that no completion will follow.
     */
    private fun requestInstall(
        item: UnifiedSourcePackageItem,
        batchId: Int?,
        mode: ExtensionInstallMode = ExtensionInstallMode.LOCAL_APK,
        enableAfterInstall: Boolean? = null,
    ): Boolean {
        val extension = item.installPayload ?: return false
        val fromBatch = batchId != null
        val claim = claimInstall(extension.pkgName, fromBatch) ?: return false
        launchLoadingJob(Dispatchers.IO) {
            var isReloading = false
            suspend fun onInstalled() {
                // A running batch reloads once when it ends (finishBatchReload), not after every package (#778).
                val deferReload = batchId != null && synchronized(batchLock) { batchUpdateState.isRunning(batchId) }
                isReloading = !deferReload
                onPackageInstallCompleted(item, deferReload, enableAfterInstall)
            }
            try {
                when (val result = installService.install(extension, mode)) {
                    is ExtensionInstallResult.RequiresInstaller -> {
                        openInstaller(result.session, batchId)
                        result.session.awaitCompletion()
                        onInstalled()
                    }
                    ExtensionInstallResult.Completed -> {
                        onInstalled()
                    }
                }
            } catch (e: CancellationException) {
                if (!fromBatch) {
                    emitMessage(appContext.getString(R.string.canceled))
                }
            } catch (e: Throwable) {
                _events.emit(UnifiedSourcesEvent.InstallFailed(e.getDisplayMessage(appContext.resources)))
                if (fromBatch) {
                    emitMessage(appContext.getString(R.string.extension_update_failed, item.name))
                }
            } finally {
                if (isReloading) {
                    releaseClaimOnceListed(claim, item)
                } else {
                    releaseInstall(claim)
                }
            }
            if (batchId != null) {
                synchronized(batchLock) { handleBatchNextAction(batchUpdateState.finishCurrentInstall(batchId)) }
            }
        }
        return true
    }

    private suspend fun openInstaller(session: SystemPackageInstallSession, batchId: Int?) {
        try {
            if (batchId != null) {
                awaitSystemInstaller(session, batchId)
            }
            val userAction = session.awaitUserAction() ?: return
            if (batchId != null && !synchronized(batchLock) { batchUpdateState.markInstallerIntentDispatched(batchId) }) {
                throw CancellationException("The batch was cancelled before its installer opened")
            }
            _events.emit(UnifiedSourcesEvent.StartInstall(userAction))
        } catch (e: Throwable) {
            session.close()
            throw e
        }
    }

    /** The system installer handles one package at a time, and a batch must not take it from the user's own install. */
    private suspend fun awaitSystemInstaller(session: SystemPackageInstallSession, batchId: Int) {
        val wait = Job(currentCoroutineContext()[Job])
        try {
            synchronized(batchLock) {
                if (!batchUpdateState.isRunning(batchId)) wait.cancel() else installerWait = wait
            }
            withContext(wait) { installService.awaitSystemInstaller(session) }
        } finally {
            wait.cancel()
        }
    }

    /** Null when [packageName] is already being installed and must not be started again. */
    private fun claimInstall(packageName: String, fromBatch: Boolean): InstallClaim? = synchronized(batchLock) {
        val isBusy = packageName in installService.downloadStates.value ||
            packageName in installService.installing.value ||
            if (fromBatch) {
                installClaims.value.any { it.packageName == packageName }
            } else {
                // Only the batch's current package: the user may retry an own install whose installer got lost.
                batchUpdateState.shouldCancelCurrent(packageName)
            }
        if (isBusy) return null
        if (fromBatch) {
            batchUpdateState.beginInstall(packageName)
        }
        InstallClaim(packageName).also { claim -> installClaims.update { it + claim } }
    }

    private fun releaseInstall(claim: InstallClaim) {
        synchronized(batchLock) { installClaims.update { it - claim } }
    }

    /** Until the page has caught up, a batch would still take [item] for an update and install that version again. */
    private fun releaseClaimOnceListed(claim: InstallClaim, item: UnifiedSourcePackageItem) {
        launchJob(Dispatchers.Default) {
            try {
                withTimeoutOrNull(INSTALL_SETTLE_TIMEOUT_MS) {
                    uiState.first { state ->
                        state is UnifiedSourcesUiState.Ready && state.allPackages.none {
                            it.id == item.id && it.versionCode == item.versionCode &&
                                (it.state == UnifiedSourcePackageState.UPDATE_AVAILABLE ||
                                    it.state == UnifiedSourcePackageState.INSTALLING)
                        }
                    }
                }
            } finally {
                releaseInstall(claim)
            }
        }
    }

    private suspend fun onPackageInstallCompleted(
        item: UnifiedSourcePackageItem,
        deferReload: Boolean,
        enableAfterInstall: Boolean?,
    ) {
        if (!deferReload && item.kind.isHotReloadableExternalKind()) {
            reloadExternalExtensionManagers(item.kind.toExternalExtensionType())
            refreshPackageCatalog(
                refreshRepositories = false,
                showLoading = false,
                reloadInstalledExtensions = false,
            )
        } else if (!deferReload && item.kind == UnifiedSourceKind.CLOUDSTREAM) {
            refreshPackageCatalog(
                refreshRepositories = false,
                showLoading = false,
                reloadInstalledExtensions = false,
            )
        }
        val packageSources = catalogRepository.getSourcesForPackage(item.id).map { it.source }
        // A new build invalidates the old probe verdicts (EMPTY / CLOUDFLARE badges of the previous version).
        sourceAvailabilityRepository.clearAvailability(packageSources.map { it.name })
        if (enableAfterInstall != null && packageSources.isNotEmpty()) {
            contentSourcesRepository.setSourcesEnabled(packageSources, enableAfterInstall)
        }
        if (deferReload) {
            item.versionCode?.let { version -> batchUpdatedVersions.update { it + (item.id to version) } }
        } else {
            emitMessage(appContext.getString(R.string.unified_sources_package_installed))
        }
    }

    private fun requestLnReaderInstall(item: UnifiedSourcePackageItem, enableAfterInstall: Boolean?) {
        val plugin = item.lnReaderPayload ?: return
        if (item.state == UnifiedSourcePackageState.INSTALLED || item.id in installingLnReaderPackageIds.value) {
            return
        }
        installingLnReaderPackageIds.update { it + item.id }
        launchLoadingJob(Dispatchers.IO) {
            try {
                val enabled = enableAfterInstall ?: (uiState.value as? UnifiedSourcesUiState.Ready)
                    ?.allSources
                    ?.firstOrNull { it.packageId == item.id }
                    ?.isEnabled
                    ?: true
                val jsContent = fetchRemoteText(plugin.url)
                jsonSourceManager.importLNReaderPlugin(
                    jsContent = jsContent,
                    metadataOverride = LNReaderPluginMetadata(
                        id = plugin.id,
                        name = plugin.name,
                        site = plugin.site,
                        version = plugin.version,
                        lang = plugin.lang,
                        icon = plugin.iconUrl,
                    ),
                    enabled = enabled,
                ).getOrThrow()
                emitMessage(appContext.getString(R.string.unified_sources_package_installed))
            } finally {
                installingLnReaderPackageIds.update { it - item.id }
            }
        }
    }

    private fun startUpdateAll() = synchronized(batchLock) {
        val updatePackages = currentUpdatePackages()
        if (!batchUpdateState.start(updatePackages.mapNotNull { it.packageName })) {
            viewModelScope.launch { emitMessage(appContext.getString(R.string.no_extension_updates_available)) }
            return@synchronized
        }
        if (!holdsReloadGate) {
            holdsReloadGate = true
            ExternalExtensionReloadGate.hold()
        }
        handleBatchNextAction(batchUpdateState.nextAction())
    }

    /** Ends the batch's hold on package reloads and reloads the installed extensions once. */
    private fun finishBatchReload() {
        if (!holdsReloadGate) return
        holdsReloadGate = false
        ExternalExtensionReloadGate.release()
        refreshPackageCatalog(
            refreshRepositories = false,
            showLoading = false,
            reloadInstalledExtensions = true,
        )
    }

    override fun onCleared() {
        synchronized(batchLock) {
            batchUpdateState.cancel {}
            if (holdsReloadGate) {
                holdsReloadGate = false
                ExternalExtensionReloadGate.release(requestReload = true)
            }
        }
        super.onCleared()
    }

    private fun cancelUpdateAll() = synchronized(batchLock) {
        if (!updateAllInProgress.value) {
            return@synchronized
        }
        batchUpdateState.cancel { packageName ->
            installService.cancelDownload(packageName)
            installerWait?.cancel()
        }
        finishBatchReload()
        viewModelScope.launch { emitMessage(appContext.getString(R.string.extension_update_all_cancelled)) }
    }

    /** Call with [batchLock] held. */
    private fun handleBatchNextAction(action: ExtensionBatchUpdateStateMachine.NextAction) {
        var next = action
        if (next is ExtensionBatchUpdateStateMachine.NextAction.InstallNext) {
            val updates = currentUpdatePackages().asReversed().associateBy { it.packageName }
            // Packages that need no install here give no completion to go on from, so pass over them right away.
            while (next is ExtensionBatchUpdateStateMachine.NextAction.InstallNext) {
                val item = updates[next.packageName]
                val isStarted = item != null && requestInstall(
                    item = item,
                    batchId = batchUpdateState.batchId,
                    mode = item.preferredInstallMode(sideloadSystemApkUpdatesEnabled.value),
                )
                if (isStarted) return
                next = batchUpdateState.nextAction()
            }
        }
        if (next is ExtensionBatchUpdateStateMachine.NextAction.Completed) {
            finishBatchReload()
            viewModelScope.launch { emitMessage(appContext.getString(R.string.extension_update_all_complete)) }
        }
    }

    private fun currentUpdatePackages(): List<UnifiedSourcePackageItem> {
        return (uiState.value as? UnifiedSourcesUiState.Ready)
            ?.allPackages
            .orEmpty()
            .filter { it.state == UnifiedSourcePackageState.UPDATE_AVAILABLE }
    }

    private data class PackageRemovalResult(
        val removedDirectly: Boolean = false,
        val uninstallIntent: Intent? = null,
        val reloadExternalExtensionManagers: Boolean = false,
    )

    private suspend fun prepareExternalRepository(
        kind: UnifiedSourceKind,
        url: String,
        replacingBaseUrl: String? = null,
    ): Boolean {
        val type = kind.toExternalExtensionType()
            ?: throw IllegalArgumentException(
                appContext.getString(R.string.unified_sources_unsupported_repository_kind, kind.name),
            )
        return when (val result = extensionRepoRepository.prepareAddRepo(type, url, replacingBaseUrl)) {
            is ExternalExtensionRepoRepository.PrepareAddRepoResult.Ready -> {
                _events.emit(UnifiedSourcesEvent.TrustExternalRepository(result.repo))
                true
            }
            is ExternalExtensionRepoRepository.PrepareAddRepoResult.DuplicateFingerprint -> {
                emitMessage(
                    appContext.getString(
                        R.string.extension_repo_duplicate_fingerprint_message,
                        result.existingRepo.displayName,
                    ),
                )
                false
            }
            is ExternalExtensionRepoRepository.PrepareAddRepoResult.FetchFailed -> {
                emitMessage(result.error.getDisplayMessage(appContext.resources))
                false
            }
            ExternalExtensionRepoRepository.PrepareAddRepoResult.InvalidUrl -> {
                emitMessage(appContext.getString(R.string.extension_repo_invalid_url_message))
                false
            }
            is ExternalExtensionRepoRepository.PrepareAddRepoResult.RepoAlreadyExists -> {
                emitMessage(appContext.getString(R.string.extension_repo_already_exists_message))
                false
            }
        }
    }

    private suspend fun addLnReaderRepository(url: String, title: String?): Boolean {
        val current = settings.lnReaderRepoUrls
        if (url in current) {
            emitMessage(appContext.getString(R.string.unified_sources_repository_already_exists))
            return false
        }
        settings.setRepositoryCustomName(repositoryIdForAction(UnifiedSourceKind.LNREADER, url), title)
        settings.lnReaderRepoUrls = current + url
        refreshAvailableLnReaderPackages()
        emitMessage(appContext.getString(R.string.unified_sources_repository_added))
        return true
    }

    private suspend fun refreshExternalRepository(repository: UnifiedSourceRepositoryItem) {
        val type = repository.kind.toExternalExtensionType()
            ?: throw IllegalArgumentException(
                appContext.getString(R.string.unified_sources_unsupported_repository_kind, repository.kind.name),
            )
        val baseUrl = normalizeRepositoryUrlForAction(repository.url)
        val repo = extensionRepoRepository.getByType(type)
            .firstOrNull { normalizeRepositoryUrlForAction(it.baseUrl) == baseUrl }
        if (repo == null) {
            emitMessage(appContext.getString(R.string.unified_sources_repository_not_configured))
            return
        }
        extensionRepoRepository.refresh(repo)
        refreshAvailableExternalPackages(listOf(type))
        emitMessage(appContext.getString(R.string.unified_sources_repository_refreshed))
    }

    /** Stored base URL of an external repository item, or null when it is not (or no longer) registered. */
    private suspend fun externalBaseUrlFor(repository: UnifiedSourceRepositoryItem): String? {
        val type = repository.kind.toExternalExtensionType() ?: return null
        val url = normalizeRepositoryUrlForAction(repository.url)
        return extensionRepoRepository.getByType(type)
            .firstOrNull { normalizeRepositoryUrlForAction(it.baseUrl) == url }
            ?.baseUrl
    }

    private suspend fun deleteExternalRepository(repository: UnifiedSourceRepositoryItem) {
        val type = repository.kind.toExternalExtensionType()
            ?: throw IllegalArgumentException(
                appContext.getString(R.string.unified_sources_unsupported_repository_kind, repository.kind.name),
            )
        val baseUrl = normalizeRepositoryUrlForAction(repository.url)
        val repo = extensionRepoRepository.getByType(type)
            .firstOrNull { normalizeRepositoryUrlForAction(it.baseUrl) == baseUrl }
        if (repo == null) {
            emitMessage(appContext.getString(R.string.unified_sources_repository_not_configured))
            return
        }
        extensionRepoRepository.delete(repo)
        refreshAvailableExternalPackages()
        emitMessage(appContext.getString(R.string.unified_sources_repository_deleted))
    }

    private suspend fun importJsonRepository(
        kind: UnifiedSourceKind,
        content: String,
        sourceLocator: String?,
        sourceTitle: String?,
        enableImportedSources: Boolean? = null,
    ): Boolean {
        val result = when (kind) {
            UnifiedSourceKind.LEGADO -> jsonSourceManager.importLegadoJson(
                jsonContent = content,
                sourceLocator = sourceLocator,
                sourceTitle = sourceTitle,
                enabled = enableImportedSources,
            )
            UnifiedSourceKind.TVBOX -> jsonSourceManager.importTvBoxJson(
                jsonContent = content,
                sourceLocator = sourceLocator,
                sourceTitle = sourceTitle,
                enabled = enableImportedSources,
            )
            UnifiedSourceKind.JS -> jsonSourceManager.importJsSource(content, enabled = enableImportedSources)
            UnifiedSourceKind.LNREADER -> jsonSourceManager.importLNReaderPlugin(content, enabled = enableImportedSources)
            else -> Result.failure(
                IllegalArgumentException(
                    appContext.getString(
                        R.string.unified_sources_cannot_import_json,
                        kind.displayNameForMessage(appContext),
                    ),
                ),
            )
        }
        result
            .onSuccess { count ->
                if (kind == UnifiedSourceKind.LNREADER &&
                    !sourceLocator.isNullOrBlank() &&
                    sourceLocator.startsWith("http", ignoreCase = true)
                ) {
                    settings.lnReaderRepoUrls = settings.lnReaderRepoUrls + sourceLocator
                }
                val repositoryId = sourceLocator
                    ?.takeIf { it.isNotBlank() }
                    ?.let { repositoryIdForAction(kind, it) }
                // A repository import ends in its own dialog offering to browse, so it must not also fire a toast.
                if (count <= 0 || repositoryId == null) {
                    emitMessage(appContext.getString(R.string.unified_sources_imported_sources, count))
                }
                if (count > 0 && repositoryId != null) {
                    val importedIds = jsonSourceManager.observeAllJsonSources()
                        .first()
                        .filter { it.jsonRepositoryIdForAction() == repositoryId }
                        .map { it.id }
                    _events.emit(
                        UnifiedSourcesEvent.SourceImportCompleted(
                            kind = kind,
                            sourceIds = importedIds,
                            sourceCount = count,
                        ),
                    )
                }
            }
            .onFailure { error -> emitMessage(error.getDisplayMessage(appContext.resources)) }
        return result.isSuccess
    }

    private suspend fun deleteImportedJsonRepositorySources(
        repository: UnifiedSourceRepositoryItem,
        ready: UnifiedSourcesUiState.Ready,
    ) {
        val sourceIds = ready.allSources
            .filter { it.repositoryId == repository.id }
            .map { it.id }
        val ids = sourceIds.ifEmpty {
            jsonSourceManager.observeAllJsonSources()
                .first()
                .filter { it.jsonRepositoryIdForAction() == repository.id }
                .map { it.id }
        }
        if (ids.isNotEmpty()) {
            jsonSourceManager.deleteSourcesBatch(ids)
            packageRemovalCleanup.afterJsonSourcesDeleted(ids)
        }
        emitMessage(appContext.getString(R.string.unified_sources_repository_sources_deleted))
    }

    private suspend fun loadRepositoryText(locator: String): String {
        return when (resolveRepositoryLocationTypeForAction(locator)) {
            UnifiedRepositoryLocationType.REMOTE_URL -> fetchRemoteText(locator)
            UnifiedRepositoryLocationType.LOCAL_FILE -> {
                appContext.contentResolver.openInputStream(Uri.parse(locator))
                    ?.bufferedReader()
                    ?.use { it.readText() }
                    ?: throw IllegalArgumentException(appContext.getString(R.string.unified_sources_cannot_open_repository_file))
            }
            UnifiedRepositoryLocationType.INLINE_IMPORT,
            UnifiedRepositoryLocationType.PRESET_ONLY -> throw IllegalArgumentException(
                appContext.getString(R.string.unified_sources_repository_cannot_refresh),
            )
        }
    }

    private suspend fun fetchRemoteText(url: String): String {
        val response = legadoHttpClient.get(url)
        return try {
            if (!response.isSuccessful) {
                throw IllegalArgumentException(appContext.getString(R.string.unified_sources_http_error, response.code))
            }
            response.body?.string()?.takeIf { it.isNotBlank() }
                ?: throw IllegalArgumentException(appContext.getString(R.string.unified_sources_empty_response_body))
        } finally {
            response.close()
        }
    }

    private fun resolveDisplayName(uri: Uri): String? {
        return runCatching {
            appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (!cursor.moveToFirst()) return@use null
                    val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    cursor.getString(index.takeIf { it >= 0 } ?: return@use null)
                }
        }.getOrNull() ?: uri.lastPathSegment
    }

    private suspend fun emitMessage(message: String) {
        _events.emit(UnifiedSourcesEvent.Message(message))
    }

    /**
     * The package groups are independent ecosystems; awaiting them one after another made a cold
     * screen open pay the summed latency of every index — including dead repositories.
     */
    private suspend fun refreshAllCatalogPackages(types: List<ExternalExtensionType>) = coroutineScope {
        if (EditionProfile.isPure) {
            refreshAvailableExternalPackages(types)
            return@coroutineScope
        }
        listOf(
            async { refreshAvailableExternalPackages(types) },
            async { refreshAvailableLnReaderPackages() },
            async { refreshAvailableJsonPackages() },
        ).awaitAll()
    }

    private suspend fun refreshAvailableExternalPackages(types: List<ExternalExtensionType> = externalExtensionTypes()) = coroutineScope {
        // Fetch every ecosystem's catalog concurrently: a slow or dead repository must not stall
        // the other types' indexes behind it on a cold screen open.
        val refreshed = types
            .map { type -> async { extensionRepoRepository.getCatalogExtensions(type) } }
            .awaitAll()
            .flatten()
        val refreshedTypes = types.toSet()
        availableExternalExtensions.value = availableExternalExtensions.value.filterNot { it.type in refreshedTypes } + refreshed
    }

    private suspend fun refreshAvailableLnReaderPackages() = coroutineScope {
        val plugins = settings.lnReaderRepoUrls
            .map { repoUrl ->
                async {
                    lnReaderRepository.fetchPluginIndex(repoUrl)
                        .getOrNull()
                        .orEmpty()
                        .map { plugin ->
                            LnReaderAvailablePlugin(
                                plugin = plugin,
                                repoUrl = repoUrl,
                                repoName = repositoryTitleForAction(repoUrl, fallback = "LNReader"),
                            )
                        }
                }
            }
            .awaitAll()
            .flatten()
        availableLnReaderPlugins.value = plugins.withPreferredLnReaderVersions()
        fillMissingLnReaderIcons(availableLnReaderPlugins.value.map { it.plugin })
    }

    private suspend fun refreshAvailableJsonPackages() = coroutineScope {
        val fetches = settings.legadoRepoUrls.map { repoUrl ->
            async {
                try {
                    fetchAvailableLegadoPackage(repoUrl)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to load Legado repository $repoUrl", e)
                    null
                }
            }
        } + settings.tvBoxRepoUrls.map { repoUrl ->
            async {
                try {
                    fetchAvailableTvBoxPackage(repoUrl)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to load TVBox repository $repoUrl", e)
                    null
                }
            }
        }
        val packages = fetches.awaitAll().filterNotNull()
        availableJsonPackages.value = packages.sortedBy { it.name.lowercase() }
    }

    private suspend fun fetchAvailableLegadoPackage(
        repoUrl: String,
        preferredTitle: String? = null,
    ): UnifiedSourcePackageItem {
        val content = fetchRemoteText(repoUrl)
        val sources = jsonSourceManager.inspectLegadoJson(content).getOrThrow()
        require(sources.isNotEmpty()) { appContext.getString(R.string.unified_sources_empty_response_body) }
        val repoName = preferredTitle?.trim()?.takeIf { it.isNotBlank() }
            ?: UnifiedRecommendedRepositories.all.firstOrNull { preset ->
                preset.kind == UnifiedSourceKind.LEGADO &&
                    normalizeRepositoryUrlForAction(preset.url) == normalizeRepositoryUrlForAction(repoUrl)
            }?.name
            ?: repositoryTitleForAction(repoUrl, fallback = "Legado")
        val repositoryId = repositoryIdForAction(UnifiedSourceKind.LEGADO, repoUrl)
        return UnifiedSourcePackageItem(
            id = packageIdForAction(UnifiedSourceKind.LEGADO, repositoryId),
            kind = UnifiedSourceKind.LEGADO,
            name = repoName,
            packageName = repositoryId,
            repositoryId = repositoryId,
            repositoryName = repoName,
            versionName = null,
            versionCode = null,
            language = null,
            isInstalled = false,
            isNsfw = false,
            sourceCount = sources.size,
            sourceNames = sources.map { it.bookSourceName }.distinct().sorted(),
            jsonPayload = UnifiedJsonPackagePayload(
                content = content,
                sourceLocator = repoUrl,
                sourceTitle = repoName,
            ),
        )
    }

    private suspend fun fetchAvailableTvBoxPackage(
        repoUrl: String,
        preferredTitle: String? = null,
    ): UnifiedSourcePackageItem {
        val content = if (repoUrl.isMacCmsApiUrlForAction()) repoUrl else fetchRemoteText(repoUrl)
        val sourceNames = jsonSourceManager.inspectTvBoxJson(
            jsonContent = content,
            sourceLocator = repoUrl,
            sourceTitle = preferredTitle,
        ).getOrThrow()
        val repoName = preferredTitle?.trim()?.takeIf { it.isNotBlank() }
            ?: UnifiedRecommendedRepositories.all.firstOrNull { preset ->
                preset.kind == UnifiedSourceKind.TVBOX &&
                    normalizeRepositoryUrlForAction(preset.url) == normalizeRepositoryUrlForAction(repoUrl)
            }?.name
            ?: repositoryTitleForAction(repoUrl, fallback = "TVBox")
        val repositoryId = repositoryIdForAction(UnifiedSourceKind.TVBOX, repoUrl)
        return UnifiedSourcePackageItem(
            id = packageIdForAction(UnifiedSourceKind.TVBOX, repositoryId),
            kind = UnifiedSourceKind.TVBOX,
            name = repoName,
            packageName = repositoryId,
            repositoryId = repositoryId,
            repositoryName = repoName,
            versionName = null,
            versionCode = null,
            language = null,
            isInstalled = false,
            isNsfw = false,
            sourceCount = sourceNames.size,
            sourceNames = sourceNames,
            jsonPayload = UnifiedJsonPackagePayload(
                content = content,
                sourceLocator = repoUrl,
                sourceTitle = repoName,
            ),
        )
    }

    private suspend fun fillMissingLnReaderIcons(plugins: List<LNReaderPluginInfo>) {
        val iconsById = plugins
            .asSequence()
            .filter { it.id.isNotBlank() && it.iconUrl.isNotBlank() }
            .associate { it.id to it.iconUrl }
        if (iconsById.isEmpty()) return

        val timestamp = System.currentTimeMillis()
        jsonSourceManager.observeAllJsonSources()
            .first()
            .asSequence()
            .filter { it.type == JsonSourceType.LNREADER && it.iconUrl.isNullOrBlank() }
            .mapNotNull { source ->
                val metadata = LNReaderPluginMetadata.extractFromCode(source.config, source.id)
                val iconUrl = metadata?.id?.let(iconsById::get) ?: return@mapNotNull null
                source.id to iconUrl
            }
            .forEach { (sourceId, iconUrl) ->
                jsonSourceManager.fillMissingIconUrl(sourceId, iconUrl, timestamp)
            }
    }

    private suspend fun reloadExternalExtensionManagers(only: ExternalExtensionType? = null) {
        if (only == null || only == ExternalExtensionType.MIHON) mihonExtensionManager.loadExtensions()
        if (!EditionProfile.isPure) {
            if (only == null || only == ExternalExtensionType.ANIYOMI) aniyomiExtensionManager.loadExtensions()
            if (only == null || only == ExternalExtensionType.IREADER) ireaderExtensionManager.loadExtensions()
            if (only == null || only == ExternalExtensionType.TSUNDOKU) tsundokuExtensionManager.loadExtensions()
        }
    }

    private fun UnifiedSourceCatalogState.withAvailableExternalPackages(
        availableExtensions: List<RepoAvailableExtension>,
        downloadStates: Map<String, ExtensionInstallDownloadState>,
        installing: Set<String>,
    ): UnifiedSourceCatalogState {
        val externalInstalledPackages = packages
            .filter { it.kind.isExternalExtensionKind() && !it.packageName.isNullOrBlank() }
        val installedByKey = externalInstalledPackages.associateBy { item ->
            item.kind.toExternalExtensionType()?.normalizePackageNameForMatching(item.packageName.orEmpty())
        }
        val handledInstalledKeys = LinkedHashSet<String>()
        val availablePackages = availableExtensions.map { extension ->
            val installedKey = extension.type.normalizePackageNameForMatching(extension.pkgName)
            val installedPackage = installedByKey[installedKey]?.takeUnless { installed ->
                // Cloudstream/JAR plugins carry no signature, so a same-named build from another repository would
                // silently replace the one installed. Pin an installed plugin to the repository it came from.
                extension.isForeignToInstalledRepository(installed)
            }
            if (installedPackage != null) {
                handledInstalledKeys += installedKey
            }
            extension.toUnifiedPackageItem(
                installedPackage = installedPackage,
                downloadState = downloadStates[extension.pkgName],
                isInstalling = extension.pkgName in installing,
            )
        }
        val installedWithoutCatalogMatch = packages.filterNot { item ->
            item.kind.isExternalExtensionKind() &&
                item.kind.toExternalExtensionType()?.normalizePackageNameForMatching(item.packageName.orEmpty()) in handledInstalledKeys
        }
        return copy(
            packages = (installedWithoutCatalogMatch + availablePackages)
                .sortedWith(packageItemComparator)
                .withUniquePackageIds(),
        )
    }

    private fun UnifiedSourceCatalogState.withAvailableLnReaderPackages(
        availablePlugins: List<LnReaderAvailablePlugin>,
        installingPackageIds: Set<String>,
    ): UnifiedSourceCatalogState {
        val installedLnReaderPackages = packages
            .filter { it.kind == UnifiedSourceKind.LNREADER && !it.packageName.isNullOrBlank() }
        val installedByPluginId = installedLnReaderPackages.associateBy { it.packageName.orEmpty() }
        val installedBySourceId = installedLnReaderPackages.associateBy { it.id.substringAfterLast(':') }
        val handledPluginIds = LinkedHashSet<String>()
        val handledInstalledIds = LinkedHashSet<String>()
        val repositoryNames = repositories.associate { it.id to it.name }
        val availablePackages = availablePlugins.map { available ->
            val plugin = available.plugin
            val installedPackage = installedByPluginId[plugin.id]
                ?: installedBySourceId[lnReaderSourceId(plugin)]
            if (installedPackage != null) {
                handledPluginIds += plugin.id
                handledInstalledIds += installedPackage.id
            }
            val item = available.toUnifiedPackageItem(
                installedPackage = installedPackage,
                isInstalling = installingPackageIds.contains(available.packageId),
            )
            repositoryNames[item.repositoryId]?.let { item.copy(repositoryName = it) } ?: item
        }
        val installedWithoutCatalogMatch = packages.filterNot { item ->
            item.kind == UnifiedSourceKind.LNREADER && (item.packageName in handledPluginIds || item.id in handledInstalledIds)
        }
        return copy(
            packages = (installedWithoutCatalogMatch + availablePackages)
                .sortedWith(packageItemComparator)
                .withUniquePackageIds(),
        )
    }

    private fun UnifiedSourceCatalogState.withAvailableJsonPackages(
        availablePackages: List<UnifiedSourcePackageItem>,
    ): UnifiedSourceCatalogState {
        val installedById = packages
            .filter { it.kind == UnifiedSourceKind.LEGADO || it.kind == UnifiedSourceKind.TVBOX }
            .associateBy { it.id }
        val repositoryNames = repositories.associate { it.id to it.name }
        val mergedPackages = availablePackages.map { available ->
            val name = repositoryNames[available.repositoryId]
            val named = if (name == null) {
                available
            } else {
                available.copy(
                    name = name,
                    repositoryName = name,
                    jsonPayload = available.jsonPayload?.copy(sourceTitle = name),
                )
            }
            installedById[named.id]?.copy(
                repositoryId = named.repositoryId,
                repositoryName = named.repositoryName,
                jsonPayload = named.jsonPayload,
            ) ?: named
        }
        val availableIds = availablePackages.mapTo(HashSet()) { it.id }
        return copy(
            packages = (packages.filterNot { it.id in availableIds } + mergedPackages)
                .sortedWith(packageItemComparator)
                .withUniquePackageIds(),
        )
    }

    private fun RepoAvailableExtension.isForeignToInstalledRepository(installed: UnifiedSourcePackageItem): Boolean {
        if (type != ExternalExtensionType.CLOUDSTREAM && type != ExternalExtensionType.JAR) return false
        val installedRepoId = installed.repositoryId ?: return false
        return installedRepoId != repositoryIdForAction(installed.kind, repoUrl)
    }

    private fun RepoAvailableExtension.toUnifiedPackageItem(
        installedPackage: UnifiedSourcePackageItem?,
        downloadState: ExtensionInstallDownloadState?,
        isInstalling: Boolean = false,
    ): UnifiedSourcePackageItem {
        val isInstalled = installedPackage != null
        val isTrusted = installedPackage == null ||
            signatureValidator.isTrusted(installedPackage.packageName.orEmpty(), signatureHash)
        val state = when {
            downloadState != null || isInstalling -> UnifiedSourcePackageState.INSTALLING
            isInstalled && !isTrusted -> UnifiedSourcePackageState.UNTRUSTED
            !isCompatible -> UnifiedSourcePackageState.INCOMPATIBLE
            !isInstalled -> UnifiedSourcePackageState.AVAILABLE
            isNewerThanInstalled(installedPackage.versionCode) -> UnifiedSourcePackageState.UPDATE_AVAILABLE
            else -> UnifiedSourcePackageState.INSTALLED
        }
        val kind = type.toUnifiedKindForPackage()
        return UnifiedSourcePackageItem(
            id = installedPackage?.id ?: packageIdForAction(kind, pkgName),
            kind = kind,
            name = name,
            packageName = pkgName,
            repositoryId = repositoryIdForAction(kind, repoUrl),
            repositoryName = installedPackage?.repositoryName ?: repoName,
            versionName = versionName,
            versionCode = versionCode,
            libVersion = libVersion,
            language = lang.normalizeLanguageCode(),
            isInstalled = isInstalled,
            isNsfw = isNsfw,
            sourceCount = installedPackage?.sourceCount?.takeIf { it > 0 } ?: sourceNames.size,
            sourceNames = installedPackage?.sourceNames?.takeIf { it.isNotEmpty() } ?: sourceNames,
            iconUrl = iconUrl.takeIf { it.isNotBlank() } ?: installedPackage?.iconUrl,
            state = state,
            installedVersionName = installedPackage?.versionName,
            installProgressPercent = downloadState?.progressPercent,
            installLocation = installedPackage?.installLocation,
            installPayload = this,
            sourceWebsites = installedPackage?.sourceWebsites.orEmpty(),
        )
    }

    private fun LnReaderAvailablePlugin.toUnifiedPackageItem(
        installedPackage: UnifiedSourcePackageItem?,
        isInstalling: Boolean,
    ): UnifiedSourcePackageItem {
        val state = when {
            isInstalling -> UnifiedSourcePackageState.INSTALLING
            installedPackage == null -> UnifiedSourcePackageState.AVAILABLE
            isNewerLnReaderVersion(plugin.version, installedPackage.versionName) ->
                UnifiedSourcePackageState.UPDATE_AVAILABLE
            else -> UnifiedSourcePackageState.INSTALLED
        }
        return UnifiedSourcePackageItem(
            id = installedPackage?.id ?: packageId,
            kind = UnifiedSourceKind.LNREADER,
            name = plugin.name.ifBlank { plugin.id },
            packageName = plugin.id,
            repositoryId = repositoryIdForAction(UnifiedSourceKind.LNREADER, repoUrl),
            repositoryName = repoName,
            versionName = plugin.version.takeIf { it.isNotBlank() },
            versionCode = null,
            language = plugin.lang.normalizeLanguageCode(),
            isInstalled = installedPackage != null,
            isNsfw = false,
            sourceCount = installedPackage?.sourceCount ?: 1,
            sourceNames = installedPackage?.sourceNames ?: listOf(plugin.name.ifBlank { plugin.id }),
            iconUrl = plugin.iconUrl.takeIf { it.isNotBlank() } ?: installedPackage?.iconUrl,
            state = state,
            installedVersionName = installedPackage?.versionName,
            lnReaderPayload = plugin,
            sourceWebsites = installedPackage?.sourceWebsites ?: listOfNotNull(
                declaredSourceWebsite(plugin.name) { plugin.site },
            ),
        )
    }

    private data class FullCatalogData(
        val repositories: List<UnifiedSourceRepositoryItem> = emptyList(),
        val packages: List<UnifiedSourcePackageItem> = emptyList(),
        val sources: List<UnifiedSourceItem> = emptyList(),
        val repositoriesById: Map<String, UnifiedSourceRepositoryItem> = emptyMap(),
        val packagesById: Map<String, UnifiedSourcePackageItem> = emptyMap(),
        val availableKinds: List<UnifiedSourceKind> = emptyList(),
        val availableContentTypes: List<ContentType> = emptyList(),
        val availableLocationTypes: List<UnifiedRepositoryLocationType> = emptyList(),
        val availableLanguages: List<String> = emptyList(),
        val recommendedPackages: List<RecommendedPackageItem> = emptyList(),
        val missingSourcesWithoutMatch: List<MissingSourceHint> = emptyList(),
        val suggestedRepositoriesForMissing: List<UnifiedRecommendedRepository> = emptyList(),
    )

    private data class MissingRecommendations(
        val recommendedPackages: List<RecommendedPackageItem> = emptyList(),
        val missingSourcesWithoutMatch: List<MissingSourceHint> = emptyList(),
        val suggestedRepositoriesForMissing: List<UnifiedRecommendedRepository> = emptyList(),
    )

    private fun UnifiedSourceCatalogState.toFullCatalogData(
        sourceOrigins: List<org.skepsun.kototoro.core.db.entity.SourceOriginEntity>,
        referencedSourceKeys: List<String>,
        availableExtensions: List<RepoAvailableExtension>,
    ): FullCatalogData {
        val repositoriesById = repositories.associateBy { it.id }
        val enrichedPackages = packages.withUniquePackageIds().enrichWithSourceCoverage(sources)
        val packagesById = enrichedPackages.associateBy { it.id }
        val enrichedSources = sources.map { source ->
            if (source.kind == UnifiedSourceKind.JAR && source.repositoryName.isNullOrBlank()) {
                source.copy(repositoryName = source.packageId?.let(packagesById::get)?.repositoryName)
            } else {
                source
            }
        }
        val availableLanguages = (
            enrichedPackages.mapNotNull { it.language } + enrichedSources.mapNotNull { it.language }
        )
            .map { it.normalizeLanguageCode() }
            .filter { it.isNotBlank() }
            .distinct()
            .sorted()

        val recommendations = computeMissingSourceRecommendations(
            allSources = enrichedSources,
            allPackages = enrichedPackages,
            repositories = repositories,
            sourceOrigins = sourceOrigins,
            referencedSourceKeys = referencedSourceKeys,
            availableExtensions = availableExtensions,
        )

        return FullCatalogData(
            repositories = repositories,
            packages = enrichedPackages,
            sources = enrichedSources,
            repositoriesById = repositoriesById,
            packagesById = packagesById,
            availableKinds = (
                repositories.map { it.kind } + enrichedPackages.map { it.kind } + enrichedSources.map { it.kind }
            ).filter { UnifiedAddRepoDeepLinkParser.isKindAllowed(it) }.distinct().sortedBy { it.ordinal },
            availableContentTypes = enrichedSources
                .map { it.contentType }
                .filter { !EditionProfile.isPure || it.contentFamily() == ContentTypeFamily.MANGA }
                .distinct()
                .sortedBy { it.ordinal },
            availableLocationTypes = repositories.map { it.locationType }.distinct().sortedBy { it.ordinal },
            availableLanguages = availableLanguages,
            recommendedPackages = recommendations.recommendedPackages,
            missingSourcesWithoutMatch = recommendations.missingSourcesWithoutMatch,
            suggestedRepositoriesForMissing = recommendations.suggestedRepositoriesForMissing,
        )
    }

    /**
     * Builds the "Recommended" package group for the packages tab: Mihon/Aniyomi sources still
     * referenced by active favourites/history whose extension is not installed are matched
     * against the store indexes by source id. `source_origins` only supplies display names.
     * Matched extensions become install recommendations; the rest are surfaced together
     * with suggested repositories.
     */
    private fun computeMissingSourceRecommendations(
        allSources: List<UnifiedSourceItem>,
        allPackages: List<UnifiedSourcePackageItem>,
        repositories: List<UnifiedSourceRepositoryItem>,
        sourceOrigins: List<org.skepsun.kototoro.core.db.entity.SourceOriginEntity>,
        referencedSourceKeys: List<String>,
        availableExtensions: List<RepoAvailableExtension>,
    ): MissingRecommendations {
        if (referencedSourceKeys.isEmpty()) {
            return MissingRecommendations()
        }
        val installedSourceIds = allSources.asSequence()
            .filter { it.kind == UnifiedSourceKind.MIHON || it.kind == UnifiedSourceKind.ANIYOMI }
            .mapNotNull { it.source.name.substringAfter('_', "").toLongOrNull() }
            .toSet()
        val missingCandidates = missingExtensionSourceCandidates(
            referencedSourceKeys = referencedSourceKeys,
            displayNamesByKey = sourceOrigins.associate { it.sourceKey to it.displayName },
            installedSourceIds = installedSourceIds,
        ).filter { UnifiedAddRepoDeepLinkParser.isKindAllowed(it.kind) }
        if (missingCandidates.isEmpty()) {
            return MissingRecommendations()
        }
        val candidateIds = missingCandidates.mapTo(HashSet()) { it.sourceId }
        val catalogNamesById = availableExtensions.asSequence()
            .flatMap { extension ->
                extension.sourceNamesById.asSequence().map { (id, name) -> id to name }
            }
            .filter { (_, name) -> name.isNotBlank() }
            .toMap()
        val labelById = HashMap<Long, String>()
        missingCandidates.forEach { candidate ->
            labelById[candidate.sourceId] = resolveMissingExtensionSourceLabel(
                sourceKey = candidate.sourceKey,
                persistedDisplayName = candidate.persistedDisplayName,
                catalogNamesById = catalogNamesById,
            )
        }
        val recommendedPackages = allPackages
            .filter { item ->
                !item.isInstalled && item.installPayload?.sourceIds.orEmpty().any { it in candidateIds }
            }
            .map { item ->
                val covered = item.installPayload?.sourceIds.orEmpty()
                    .mapNotNull(labelById::get)
                    .distinct()
                RecommendedPackageItem(item = item, coversMissingSources = covered)
            }
            .sortedWith(
                compareByDescending<RecommendedPackageItem> { it.coversMissingSources.size }
                    .thenBy { it.item.name.lowercase() },
            )
        val coveredIds = recommendedPackages
            .asSequence()
            .flatMap { it.item.installPayload?.sourceIds.orEmpty().asSequence() }
            .toSet()
        val missingSourcesWithoutMatch = missingCandidates
            .filter { it.sourceId !in coveredIds }
            .map { candidate ->
                MissingSourceHint(
                    kind = candidate.kind,
                    sourceKey = candidate.sourceKey,
                    displayName = labelById[candidate.sourceId],
                )
            }
        val suggestedKinds = missingSourcesWithoutMatch.map { it.kind }.toSet()
        // Only actually configured repos count: the repository list always contains the
        // recommended presets (isConfigured=false) under the very same URL, so comparing
        // against all items would filter out every suggestion.
        // Normalized once up front instead of re-normalizing every configured URL per suggestion.
        val configuredNormalizedUrls = repositories
            .asSequence()
            .filter { it.isConfigured }
            .mapTo(HashSet()) { normalizeRepositoryUrlForAction(it.url) }
        val suggestedRepositoriesForMissing = suggestedKinds
            .flatMap(UnifiedRecommendedRepositories::byKind)
            .filter { suggestion ->
                normalizeRepositoryUrlForAction(suggestion.url) !in configuredNormalizedUrls
            }
            .distinctBy { it.url }
        return MissingRecommendations(
            recommendedPackages = recommendedPackages,
            missingSourcesWithoutMatch = missingSourcesWithoutMatch,
            suggestedRepositoriesForMissing = suggestedRepositoriesForMissing,
        )
    }

    private fun List<UnifiedSourcePackageItem>.enrichWithSourceCoverage(
        sources: List<UnifiedSourceItem>,
    ): List<UnifiedSourcePackageItem> {
        if (isEmpty()) {
            return this
        }
        val activeSourceCountByPackageId = sources
            .asSequence()
            .mapNotNull { source -> source.packageId }
            .groupBy { it }
            .mapValues { (_, packageIds) -> packageIds.size }
        return map { item ->
            val declaredCount = item.sourceCount.coerceAtLeast(item.sourceNames.size)
            val supportsShadowedSources = item.kind == UnifiedSourceKind.JAR
            val activeCount = if (supportsShadowedSources) {
                (activeSourceCountByPackageId[item.id] ?: 0).coerceIn(0, declaredCount)
            } else {
                declaredCount
            }
            val shadowedCount = if (supportsShadowedSources) {
                (declaredCount - activeCount).coerceAtLeast(0)
            } else {
                0
            }
            item.copy(
                activeSourceCount = activeCount,
                shadowedSourceCount = shadowedCount,
            )
        }
    }

    private fun List<UnifiedSourceRepositoryItem>.filterBy(
        filters: UnifiedSourcesFilterState,
    ): List<UnifiedSourceRepositoryItem> {
        val query = filters.query.trim()
        return asSequence()
            .filter { filters.kinds.isEmpty() || it.kind in filters.kinds }
            .filter { filters.locationTypes.isEmpty() || it.locationType in filters.locationTypes }
            .filter { query.isBlank() || it.matchesQuery(query) }
            .sortedWith(compareBy({ it.kind.ordinal }, { !it.isConfigured }, { it.name.lowercase() }))
            .toList()
    }

    private fun List<UnifiedSourcePackageItem>.filterBy(
        filters: UnifiedSourcesFilterState,
        repositoriesById: Map<String, UnifiedSourceRepositoryItem>,
    ): List<UnifiedSourcePackageItem> {
        val query = filters.query.trim()
        return asSequence()
            .filter { filters.kinds.isEmpty() || it.kind in filters.kinds }
            .filter { it.matchesRepositoryFilter(filters.repositoryId) }
            .filter { filters.locationTypes.isEmpty() || it.repositoryLocationType(repositoriesById) in filters.locationTypes }
            .filter { filters.languages.isEmpty() || it.language.matchesLanguageFilter(filters.languages, filters.isStrictLanguageFilter) }
            .filter {
                when (filters.packageStatusFilter) {
                    UnifiedPackageStatusFilter.ALL -> true
                    UnifiedPackageStatusFilter.UPDATE_AVAILABLE -> it.state == UnifiedSourcePackageState.UPDATE_AVAILABLE
                    UnifiedPackageStatusFilter.INSTALLED -> it.isInstalled
                    UnifiedPackageStatusFilter.NOT_INSTALLED -> !it.isInstalled
                }
            }
            .filter {
                when (filters.nsfwFilter) {
                    UnifiedNsfwFilter.ALL -> true
                    UnifiedNsfwFilter.SFW -> !it.isNsfw
                    UnifiedNsfwFilter.NSFW -> it.isNsfw
                }
            }
            .filter { query.isBlank() || it.matchesQuery(query) }
            .sortedWith(packageItemComparator)
            .toList()
    }

    private fun List<UnifiedSourceItem>.filterBy(
        filters: UnifiedSourcesFilterState,
        repositoriesById: Map<String, UnifiedSourceRepositoryItem>,
        packagesById: Map<String, UnifiedSourcePackageItem>,
    ): List<UnifiedSourceItem> {
        val query = filters.query.trim()
        return asSequence()
            .filter { filters.kinds.isEmpty() || it.kind in filters.kinds }
            .filter { filters.contentTypes.isEmpty() || it.contentType in filters.contentTypes }
            .filter { it.matchesRepositoryFilter(filters.repositoryId, packagesById) }
            .filter { filters.languages.isEmpty() || it.language.matchesLanguageFilter(filters.languages, filters.isStrictLanguageFilter) }
            .filter {
                when (filters.enabledFilter) {
                    UnifiedEnabledFilter.ALL -> true
                    UnifiedEnabledFilter.ENABLED -> it.isEnabled
                    UnifiedEnabledFilter.DISABLED -> !it.isEnabled
                }
            }
            .filter {
                when (filters.availabilityFilter) {
                    UnifiedAvailabilityFilter.ALL -> true
                    UnifiedAvailabilityFilter.AVAILABLE -> it.isAvailable && !it.isBroken
                    UnifiedAvailabilityFilter.UNAVAILABLE -> !it.isAvailable || it.isBroken
                }
            }
            .filter {
                when (filters.testAvailabilityFilter) {
                    UnifiedTestAvailabilityFilter.ALL -> true
                    UnifiedTestAvailabilityFilter.UNTESTED -> it.testAvailability == ContentSourceAvailability.UNKNOWN
                    UnifiedTestAvailabilityFilter.AVAILABLE -> it.testAvailability == ContentSourceAvailability.AVAILABLE
                    UnifiedTestAvailabilityFilter.UNAVAILABLE -> it.testAvailability == ContentSourceAvailability.EMPTY
                    UnifiedTestAvailabilityFilter.CLOUDFLARE -> it.testAvailability == ContentSourceAvailability.CLOUDFLARE
                }
            }
            .filter {
                when (filters.nsfwFilter) {
                    UnifiedNsfwFilter.ALL -> true
                    UnifiedNsfwFilter.SFW -> !it.isNsfw
                    UnifiedNsfwFilter.NSFW -> it.isNsfw
                }
            }
            .filter {
                when (filters.lockFilter) {
                    UnifiedLockFilter.ALL -> true
                    UnifiedLockFilter.LOCKED -> it.lock != null
                    UnifiedLockFilter.UNLOCKED -> it.lock == null
                }
            }
            .filter { filters.locationTypes.isEmpty() || it.repositoryLocationType(repositoriesById, packagesById) in filters.locationTypes }
            .filter { query.isBlank() || it.matchesQuery(query) }
            .sortedWith(compareByDescending<UnifiedSourceItem> { it.isPinned }.thenBy { it.title.lowercase() })
            .toList()
    }
}

internal fun List<UnifiedSourceItem>.withDiscovery(
    discovery: org.skepsun.kototoro.explore.data.SourceDiscovery,
): List<UnifiedSourceItem> {
    val rows = map { row ->
        val quality = discovery.quality(row.source)
        if (quality == row.quality) row else row.copy(quality = quality)
    }
    val order = discovery.order ?: return rows
    if (rows.none { it.quality != null }) return rows
    return order.sorted(rows.sortedBy { it.manualPosition }, UnifiedSourceItem::isPinned, UnifiedSourceItem::quality)
}

internal fun <T> Set<T>.toggle(value: T): Set<T> {
    return if (value in this) this - value else this + value
}

private fun UnifiedSourceRepositoryItem.matchesQuery(query: String): Boolean {
    return name.contains(query, ignoreCase = true) ||
        url.contains(query, ignoreCase = true) ||
        website.contains(query, ignoreCase = true)
}

private fun UnifiedSourcePackageItem.matchesQuery(query: String): Boolean {
    return name.contains(query, ignoreCase = true) ||
        packageName.orEmpty().contains(query, ignoreCase = true) ||
        repositoryName.orEmpty().contains(query, ignoreCase = true) ||
        sourceNames.any { it.contains(query, ignoreCase = true) }
}

private fun UnifiedSourceItem.matchesQuery(query: String): Boolean {
    return title.contains(query, ignoreCase = true) ||
        id.contains(query, ignoreCase = true) ||
        packageName.orEmpty().contains(query, ignoreCase = true) ||
        repositoryName.orEmpty().contains(query, ignoreCase = true)
}

private fun UnifiedSourcePackageItem.repositoryLocationType(
    repositoriesById: Map<String, UnifiedSourceRepositoryItem>,
): UnifiedRepositoryLocationType? {
    return repositoryId?.let(repositoriesById::get)?.locationType
}

private fun UnifiedSourceItem.repositoryLocationType(
    repositoriesById: Map<String, UnifiedSourceRepositoryItem>,
    packagesById: Map<String, UnifiedSourcePackageItem>,
): UnifiedRepositoryLocationType? {
    return effectiveRepositoryId(packagesById)?.let(repositoriesById::get)?.locationType
}

internal fun String?.matchesLanguageFilter(languages: Set<String>, isStrict: Boolean = false): Boolean {
    val normalized = this?.normalizeLanguageCode().orEmpty()
    return if (isStrict) {
        normalized.isNotBlank() && normalized in languages
    } else {
        normalized.isBlank() || normalized in languages
    }
}

private fun Iterable<String>.normalizeLanguageCodes(): LinkedHashSet<String> {
    return mapTo(LinkedHashSet()) { it.normalizeLanguageCode() }
        .filterTo(LinkedHashSet()) { it.isNotBlank() }
}

private fun String.normalizeLanguageCode(): String {
    return normalizeExtensionLanguageCode()
}

private fun UnifiedSourceKind.toExternalExtensionType(): ExternalExtensionType? {
    return when (this) {
        UnifiedSourceKind.CLOUDSTREAM -> ExternalExtensionType.CLOUDSTREAM
        UnifiedSourceKind.MIHON -> ExternalExtensionType.MIHON
        UnifiedSourceKind.ANIYOMI -> ExternalExtensionType.ANIYOMI
        UnifiedSourceKind.IREADER -> ExternalExtensionType.IREADER
        UnifiedSourceKind.JAR -> ExternalExtensionType.JAR
        UnifiedSourceKind.TSUNDOKU -> ExternalExtensionType.TSUNDOKU
        else -> null
    }
}

private fun ExternalExtensionType.toUnifiedKindForPackage(): UnifiedSourceKind {
    return when (this) {
        ExternalExtensionType.CLOUDSTREAM -> UnifiedSourceKind.CLOUDSTREAM
        ExternalExtensionType.MIHON -> UnifiedSourceKind.MIHON
        ExternalExtensionType.ANIYOMI -> UnifiedSourceKind.ANIYOMI
        ExternalExtensionType.IREADER -> UnifiedSourceKind.IREADER
        ExternalExtensionType.JAR -> UnifiedSourceKind.JAR
        ExternalExtensionType.TSUNDOKU -> UnifiedSourceKind.TSUNDOKU
    }
}

private fun UnifiedSourceKind.isExternalExtensionKind(): Boolean {
    return when (this) {
        UnifiedSourceKind.JAR,
        UnifiedSourceKind.CLOUDSTREAM,
        UnifiedSourceKind.MIHON,
        UnifiedSourceKind.ANIYOMI,
        UnifiedSourceKind.IREADER,
        UnifiedSourceKind.TSUNDOKU -> true
        else -> false
    }
}

private fun UnifiedSourceKind.toLocalApkEcosystem(): String? {
    return when (this) {
        UnifiedSourceKind.MIHON -> "mihon"
        UnifiedSourceKind.ANIYOMI -> "aniyomi"
        UnifiedSourceKind.IREADER -> "ireader"
        UnifiedSourceKind.TSUNDOKU -> "tsundoku"
        else -> null
    }
}

private fun UnifiedSourceKind.isJsonBackedKind(): Boolean {
    return when (this) {
        UnifiedSourceKind.LEGADO,
        UnifiedSourceKind.TVBOX,
        UnifiedSourceKind.JS,
        UnifiedSourceKind.LNREADER -> true
        else -> false
    }
}

private fun JsonSourceEntity.jsonPackageIdForAction(): String? {
    return when (type) {
        JsonSourceType.LEGADO -> {
            val repositoryId = jsonRepositoryIdForAction()
            packageIdForAction(UnifiedSourceKind.LEGADO, repositoryId ?: "imported")
        }
        JsonSourceType.TVBOX -> {
            val repositoryId = jsonRepositoryIdForAction()
            packageIdForAction(UnifiedSourceKind.TVBOX, repositoryId ?: "inline")
        }
        JsonSourceType.JS -> packageIdForAction(UnifiedSourceKind.JS, id)
        JsonSourceType.LNREADER -> packageIdForAction(UnifiedSourceKind.LNREADER, id)
    }
}

private fun JsonSourceEntity.withRepositoryTitle(title: String): String {
    return when (type) {
        JsonSourceType.LEGADO -> {
            val meta = JsonSourceImportMetadata.parse(config) ?: return config
            JsonSourceImportMetadata.attach(config, meta.sourceLocator, title, meta.importKind)
        }
        JsonSourceType.TVBOX -> runCatching {
            val root = org.json.JSONObject(config)
            val meta = root.optJSONObject("meta") ?: return@runCatching config
            meta.put("sourceTitle", title)
            root.toString()
        }.getOrDefault(config)
        JsonSourceType.JS,
        JsonSourceType.LNREADER -> config
    }
}

private fun JsonSourceEntity.jsonRepositoryIdForAction(): String? {
    return when (type) {
        JsonSourceType.LEGADO -> {
            val locator = JsonSourceImportMetadata.parse(config)
                ?.sourceLocator
                ?.trim()
                ?.takeIf { it.isNotBlank() }
                ?: return null
            repositoryIdForAction(UnifiedSourceKind.LEGADO, locator)
        }
        JsonSourceType.TVBOX -> {
            val locator = runCatching { TVBoxStoredConfig.parse(config) }
                .getOrNull()
                ?.meta
                ?.sourceLocator
                ?.trim()
                ?.takeIf { it.isNotBlank() }
                ?: return null
            repositoryIdForAction(UnifiedSourceKind.TVBOX, locator)
        }
        JsonSourceType.JS,
        JsonSourceType.LNREADER -> null
    }
}

private fun UnifiedSourceKind.isHotReloadableExternalKind(): Boolean {
    return toLocalApkEcosystem() != null
}

private val UnifiedSourcePackageState.sortOrder: Int
    get() = when (this) {
        UnifiedSourcePackageState.UPDATE_AVAILABLE -> 0
        UnifiedSourcePackageState.UNTRUSTED -> 1
        UnifiedSourcePackageState.INCOMPATIBLE -> 2
        UnifiedSourcePackageState.INSTALLING -> 3
        UnifiedSourcePackageState.INSTALLED -> 4
        UnifiedSourcePackageState.AVAILABLE -> 5
    }

private val packageItemComparator = compareByDescending<UnifiedSourcePackageItem> { it.isInstalled }
    .thenBy { it.state.sortOrder }
    .thenBy { it.kind.ordinal }
    .thenBy { it.name.lowercase() }

private fun externalExtensionTypes(): List<ExternalExtensionType> {
    if (EditionProfile.isPure) {
        return listOf(
            ExternalExtensionType.JAR,
            ExternalExtensionType.MIHON,
        )
    }
    return listOf(
        ExternalExtensionType.JAR,
        ExternalExtensionType.CLOUDSTREAM,
        ExternalExtensionType.MIHON,
        ExternalExtensionType.ANIYOMI,
        ExternalExtensionType.IREADER,
        ExternalExtensionType.TSUNDOKU,
    )
}

internal fun UnifiedSourcesUiState.disabledSourcesForPackageRefresh(
    preserveDisabledSources: Boolean = true,
): List<ContentSource> {
    if (!preserveDisabledSources) return emptyList()
    return (this as? UnifiedSourcesUiState.Ready)
        ?.allSources
        .orEmpty()
        .asSequence()
        .filterNot(UnifiedSourceItem::isEnabled)
        .map(UnifiedSourceItem::source)
        .distinctBy(ContentSource::name)
        .toList()
}

private fun repositoryIdForAction(kind: UnifiedSourceKind, url: String): String {
    return "repo:${kind.name}:${normalizeRepositoryUrlForAction(url)}"
}

private fun Set<String>.containsRepositoryUrl(url: String): Boolean {
    val normalizedUrl = normalizeRepositoryUrlForAction(url)
    return any { normalizeRepositoryUrlForAction(it) == normalizedUrl }
}

private fun Set<String>.withoutRepositoryUrl(url: String): Set<String> {
    val normalizedUrl = normalizeRepositoryUrlForAction(url)
    return filterNotTo(linkedSetOf()) { normalizeRepositoryUrlForAction(it) == normalizedUrl }
}

private fun packageIdForAction(kind: UnifiedSourceKind, value: String): String {
    return "package:${kind.name}:${value.trim()}"
}

private fun lnReaderPackageIdForAction(repoUrl: String, pluginId: String): String {
    return packageIdForAction(UnifiedSourceKind.LNREADER, "${normalizeRepositoryUrlForAction(repoUrl)}:${pluginId.trim()}")
}

internal data class LnReaderAvailablePlugin(
    val plugin: LNReaderPluginInfo,
    val repoUrl: String,
    val repoName: String,
) {
    val packageId: String = lnReaderPackageIdForAction(repoUrl, plugin.id)
}

internal fun List<LnReaderAvailablePlugin>.withPreferredLnReaderVersions(): List<LnReaderAvailablePlugin> {
    val preferredBySourceId = LinkedHashMap<String, LnReaderAvailablePlugin>()
    forEach { candidate ->
        val sourceId = lnReaderSourceId(candidate.plugin)
        val current = preferredBySourceId[sourceId]
        if (current == null || compareLnReaderVersions(candidate.plugin.version, current.plugin.version) > 0) {
            preferredBySourceId[sourceId] = candidate
        }
    }
    return preferredBySourceId.values.toList()
}

internal fun isNewerLnReaderVersion(candidate: String, installed: String?): Boolean {
    if (installed.isNullOrBlank() || candidate.isBlank()) return false
    return compareLnReaderVersions(candidate, installed) > 0
}

private fun compareLnReaderVersions(left: String, right: String): Int {
    return VersionId(left.normalizedLnReaderVersion()).compareTo(VersionId(right.normalizedLnReaderVersion()))
}

private fun String.normalizedLnReaderVersion(): String {
    return trim().removePrefix("v").removePrefix("V")
}

private fun lnReaderSourceId(plugin: LNReaderPluginInfo): String {
    val sourceKey = plugin.site.ifBlank { plugin.id }
    return "JSON_LNREADER_${sourceKey.hashCode().toUInt().toString(16).uppercase()}"
}

private data class AvailablePackageSnapshot(
    val plugins: List<LnReaderAvailablePlugin>,
    val installingPackageIds: Set<String>,
    val jsonPackages: List<UnifiedSourcePackageItem>,
)

private fun UnifiedSourceKind.displayNameForMessage(context: Context): String {
    return when (this) {
        UnifiedSourceKind.NATIVE -> context.getString(R.string.source_type_native)
        UnifiedSourceKind.JAR -> context.getString(R.string.source_type_jar)
        UnifiedSourceKind.CLOUDSTREAM -> context.getString(R.string.source_type_cloudstream)
        UnifiedSourceKind.MIHON -> context.getString(R.string.source_type_mihon)
        UnifiedSourceKind.ANIYOMI -> context.getString(R.string.source_type_aniyomi)
        UnifiedSourceKind.IREADER -> context.getString(R.string.source_type_ireader)
        UnifiedSourceKind.TSUNDOKU -> context.getString(R.string.source_type_tsundoku)
        UnifiedSourceKind.LEGADO -> context.getString(R.string.source_type_legado)
        UnifiedSourceKind.TVBOX -> context.getString(R.string.source_type_tvbox)
        UnifiedSourceKind.JS -> context.getString(R.string.source_type_js)
        UnifiedSourceKind.LNREADER -> context.getString(R.string.source_type_lnreader)
    }
}

private fun normalizeRepositoryUrlForAction(url: String): String {
    val trimmed = url.trim()
    val lower = trimmed.lowercase()
    if (
        lower.endsWith(".json") &&
        !lower.endsWith("/index.min.json") &&
        !lower.endsWith("/plugins.json") &&
        !lower.endsWith("/repo.json")
    ) {
        return trimmed.trimEnd('/')
    }
    return trimmed
        .trimEnd('/')
        .removeSuffix("/index.pb")
        .removeSuffix("/index.min.json")
        .removeSuffix("/plugins.json")
        .removeSuffix("/repo.json")
        .removeSuffix("/repo")
        .trimEnd('/')
}

private fun String.isMacCmsApiUrlForAction() = resolveSourceKindWithoutBody(this) == UnifiedSourceKind.TVBOX

private fun repositoryTitleForAction(url: String, fallback: String): String {
    val uri = runCatching { Uri.parse(url) }.getOrNull()
    val host = uri?.host?.trim().orEmpty()
    val tail = uri?.lastPathSegment?.trim().orEmpty()
    return when {
        host.isNotBlank() && tail.isNotBlank() -> "$host / $tail"
        host.isNotBlank() -> host
        tail.isNotBlank() -> tail
        else -> fallback
    }
}

private fun resolveRepositoryLocationTypeForAction(locator: String): UnifiedRepositoryLocationType {
    return when {
        locator.startsWith("content://", ignoreCase = true) -> UnifiedRepositoryLocationType.LOCAL_FILE
        locator.startsWith("file://", ignoreCase = true) -> UnifiedRepositoryLocationType.LOCAL_FILE
        locator.startsWith("http://", ignoreCase = true) -> UnifiedRepositoryLocationType.REMOTE_URL
        locator.startsWith("https://", ignoreCase = true) -> UnifiedRepositoryLocationType.REMOTE_URL
        else -> UnifiedRepositoryLocationType.INLINE_IMPORT
    }
}

/**
 * Merges optimistic enabled-state overrides into a ready state so toggle feedback does
 * not depend on the catalog rebuild. See [UnifiedSourcesViewModel._enabledOverrides].
 */
internal fun UnifiedSourcesUiState.Ready.withBatchUpdatedPackages(
    updated: Map<String, Long>,
): UnifiedSourcesUiState.Ready {
    if (updated.isEmpty()) return this
    val mergedAll = allPackages.withBatchUpdatedPackages(updated)
    val mergedVisible = packages.withBatchUpdatedPackages(updated)
    if (mergedAll === allPackages && mergedVisible === packages) return this
    return copy(allPackages = mergedAll, packages = mergedVisible)
}

internal fun List<UnifiedSourcePackageItem>.withBatchUpdatedPackages(
    updated: Map<String, Long>,
): List<UnifiedSourcePackageItem> {
    fun UnifiedSourcePackageItem.isUpdated() =
        state == UnifiedSourcePackageState.UPDATE_AVAILABLE && versionCode != null && updated[id] == versionCode
    if (none { it.isUpdated() }) return this
    return map { item ->
        if (item.isUpdated()) {
            item.copy(state = UnifiedSourcePackageState.INSTALLED, installedVersionName = item.versionName)
        } else {
            item
        }
    }
}

internal fun UnifiedSourcesUiState.Ready.withEnabledOverrides(
    overrides: Map<String, Boolean>,
): UnifiedSourcesUiState.Ready {
    if (overrides.isEmpty()) {
        return this
    }
    val mergedAll = allSources.withEnabledOverrides(overrides)
    val mergedVisible = sources.withEnabledOverrides(overrides)
    // Keep the same instance when no override changes anything, so downstream collectors and
    // Compose see an identical state instead of a fresh copy on every merge.
    if (mergedAll === allSources && mergedVisible === sources) {
        return this
    }
    return copy(
        allSources = mergedAll,
        sources = mergedVisible,
    )
}

internal fun List<UnifiedSourceItem>.withEnabledOverrides(
    overrides: Map<String, Boolean>,
): List<UnifiedSourceItem> {
    if (overrides.isEmpty()) {
        return this
    }
    var changed = false
    val merged = map { item ->
        val value = overrides[item.id]
        if (value == null || item.isEnabled == value) {
            item
        } else {
            changed = true
            item.copy(isEnabled = value)
        }
    }
    return if (changed) merged else this
}

/**
 * Ids whose override matches the authoritative item state on this list. Used to retire
 * optimistic overrides only once the rebuild agrees with them (never before, or the
 * switch would flicker back while the DB write is still in flight).
 */
internal fun List<UnifiedSourceItem>.agreedOverrideIds(
    overrides: Map<String, Boolean>,
): Set<String> = mapNotNullTo(mutableSetOf()) { item ->
    item.id.takeIf { overrides[it] == item.isEnabled }
}
