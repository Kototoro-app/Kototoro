package org.skepsun.kototoro.main.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withResumed
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.skepsun.kototoro.R
import org.skepsun.kototoro.backups.domain.BackupStartupCoordinator
import org.skepsun.kototoro.browser.AdListUpdateWorker
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.core.exceptions.resolve.SnackbarErrorObserver
import org.skepsun.kototoro.core.nav.router
import org.skepsun.kototoro.core.nav.SystemInstallLauncherHost
import org.skepsun.kototoro.core.parser.ContentDataRepository
import org.skepsun.kototoro.core.parser.ContentLinkResolver
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.observeAsFlow
import org.skepsun.kototoro.core.ui.BaseComposeActivity
import org.skepsun.kototoro.core.ui.widgets.BottomNavState
import org.skepsun.kototoro.core.util.FoldableUtils
import org.skepsun.kototoro.core.util.ShareHelper
import org.skepsun.kototoro.core.util.ext.animatorDurationScale
import org.skepsun.kototoro.core.util.ext.observe
import org.skepsun.kototoro.core.util.ext.observeEvent
import org.skepsun.kototoro.details.service.ContentPrefetchService
import org.skepsun.kototoro.tracking.discovery.domain.EntityType
import org.skepsun.kototoro.explore.data.SourcePresetsRepository
import org.skepsun.kototoro.explore.ui.model.BrowseGroupTab
import org.skepsun.kototoro.explore.ui.model.SourceTag
import org.skepsun.kototoro.extensions.install.ExtensionInstallService
import org.skepsun.kototoro.local.ui.LocalIndexUpdateWorker
import org.skepsun.kototoro.local.ui.LocalStorageCleanupWorker
import org.skepsun.kototoro.main.ui.compose.ComposeAppNavBarDelegator
import org.skepsun.kototoro.main.ui.compose.KototoroApp
import org.skepsun.kototoro.main.ui.compose.MainAppState
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.reader.ui.ReaderState
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.search.domain.ALL_SEARCH_CONTENT_KINDS
import org.skepsun.kototoro.search.domain.AdvancedSearchParams
import org.skepsun.kototoro.search.domain.SearchContentKind
import org.skepsun.kototoro.search.domain.SearchKind
import org.skepsun.kototoro.search.domain.sourceTypesFromTags
import org.skepsun.kototoro.search.ui.compose.SearchNavigationRequest
import org.skepsun.kototoro.search.ui.suggestion.SearchSuggestionViewModel
import org.skepsun.kototoro.search.ui.suggestion.SearchSuggestionState
import org.skepsun.kototoro.space.ui.SpaceViewModel
import org.skepsun.kototoro.space.ui.SpaceNavigationSessionUiState
import org.skepsun.kototoro.space.ui.SpaceNavigationSessionViewModel
import org.skepsun.kototoro.space.ui.ImmersiveSpaceSessionRegistry
import org.skepsun.kototoro.space.ui.SpaceAction
import org.skepsun.kototoro.space.ui.SpaceResumeUiState
import org.skepsun.kototoro.space.ui.SpaceResumeViewModel
import org.skepsun.kototoro.space.ui.SpaceUiState
import org.skepsun.kototoro.space.ui.SpaceTransitionCurtainController
import org.skepsun.kototoro.space.domain.SpaceFeatureFlagsRepository
import org.skepsun.kototoro.space.domain.SpaceId
import org.skepsun.kototoro.space.domain.SpaceSessionSnapshot
import org.skepsun.kototoro.space.domain.SpaceRepository
import org.skepsun.kototoro.space.data.SpaceRoutePreferencesController
import org.skepsun.kototoro.space.data.SpaceSourcePresetController
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : BaseComposeActivity(), SystemInstallLauncherHost {

    companion object {
        const val EXTRA_RESUME_SPACE_ID = "main_activity.resume_space_id"
        const val EXTRA_RESTORE_IMMERSIVE_SPACE_ID = "main_activity.restore_immersive_space_id"
    }

    @Inject
    lateinit var installService: dagger.Lazy<ExtensionInstallService>

    private val systemInstallLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        if (::installService.isInitialized) {
            installService.get().onInstallerActivityReturned(taskId)
        }
    }

    override fun launchSystemInstall(intent: Intent) {
        runCatching { systemInstallLauncher.launch(intent) }.onSuccess {
            if (::installService.isInitialized) {
                installService.get().onInstallerOpened(intent, taskId)
            }
        }.onFailure { error ->
            if (::installService.isInitialized) {
                installService.get().onInstallerLaunchFailed(intent)
            }
            Toast.makeText(
                this,
                getString(R.string.welcome_install_system_launch_failed, error.message.orEmpty()),
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    @Inject
    lateinit var spaceRoutePreferencesController: SpaceRoutePreferencesController

    @Inject
    lateinit var spaceSourcePresetController: SpaceSourcePresetController

    @Inject
    lateinit var spaceRepository: SpaceRepository

    @Inject
    lateinit var immersiveSpaceSessionRegistry: ImmersiveSpaceSessionRegistry

    @Inject
    lateinit var spaceFeatureFlagsRepository: SpaceFeatureFlagsRepository

    @Inject
    lateinit var spaceTransitionCurtainController: SpaceTransitionCurtainController

    @Inject
    lateinit var settings: AppSettings

    @Inject
    lateinit var backupStartupCoordinator: BackupStartupCoordinator

    @Inject
    lateinit var sourcePresetsRepository: SourcePresetsRepository

    @Inject
    lateinit var contentDataRepository: ContentDataRepository

    @Inject
    lateinit var librarySearchQueries: org.skepsun.kototoro.search.domain.LibrarySearchQueries

    private val spaceViewModel by viewModels<SpaceViewModel>()
    private val spaceNavigationSessionViewModel by viewModels<SpaceNavigationSessionViewModel>()
    private val spaceResumeViewModel by viewModels<SpaceResumeViewModel>()

    @Inject
    lateinit var pageSaveHelperFactory: org.skepsun.kototoro.reader.ui.PageSaveHelper.Factory

    private val viewModel by viewModels<MainViewModel>()
    private val searchSuggestionViewModel by viewModels<SearchSuggestionViewModel>()
    private lateinit var pageSaveHelper: org.skepsun.kototoro.reader.ui.PageSaveHelper

    private var isFoldUnfolded = false
    private var spaceResumeObserverInstalled = false
    private val navStateFlow = MutableStateFlow(BottomNavState())
    private lateinit var composeNavBarDelegator: ComposeAppNavBarDelegator

    private lateinit var topBarController: MainChromeController


    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        syncSpaceRuntime()
        pageSaveHelper = pageSaveHelperFactory.create(this)
        topBarController = MainChromeController(
            settings = settings,
            searchSuggestionViewModel = searchSuggestionViewModel,
            decorViewProvider = { window.decorView },
        )
        topBarController.restoreSearchQuery(savedInstanceState?.getString(STATE_TOP_BAR_QUERY).orEmpty())
        topBarController.applyConfiguredLanguagePreset()

        composeNavBarDelegator = ComposeAppNavBarDelegator(navStateFlow)

        lifecycleScope.launch {
            settings.observeAsFlow(AppSettings.KEY_NAV_MAIN) { mainNavItems }
                .collect { items ->
                    composeNavBarDelegator.setupMenu(items)
                }
        }
        lifecycleScope.launch {
            settings.observeAsFlow(AppSettings.KEY_NAV_LABELS) { isNavLabelsVisible }
                .collect { isVisible ->
                    composeNavBarDelegator.showLabels = isVisible
                }
        }

        viewModel.feedCounter.observe(this) { count ->
            val targetId = if (EditionProfile.isPure) R.id.nav_records else R.id.nav_feed
            if (count > 0) {
                composeNavBarDelegator.setBadgeNumber(targetId, count)
            } else {
                composeNavBarDelegator.clearBadge(targetId)
            }
        }

        // The unified frosted search overlay delegates live & paginated metadata search to
        // MetadataSearchViewModel so SearchSuggestionViewModel only provides instant local history.
        searchSuggestionViewModel.setRemoteMetadataSuggestionsEnabled(false)

        setComposeContent {
            val suggestionState = searchSuggestionViewModel.suggestionState.collectAsStateWithLifecycle(
                initialValue = SearchSuggestionState(),
            )
            val activeMetadataService by searchSuggestionViewModel.activeMetadataService.collectAsStateWithLifecycle()
            val activeSpaceContentType by searchSuggestionViewModel.activeSpaceContentType.collectAsStateWithLifecycle()
            val appUpdate by viewModel.appUpdate.collectAsStateWithLifecycle(initialValue = null)
            val isIncognitoModeEnabled by viewModel.isIncognitoModeEnabled.collectAsStateWithLifecycle()
            val isResumeEnabled by viewModel.isResumeEnabled.collectAsStateWithLifecycle()
            val sourcePresets by sourcePresetsRepository.observeAll().collectAsStateWithLifecycle(initialValue = emptyList())
            val lastReadContent by viewModel.lastReadContent.collectAsStateWithLifecycle()
            val backgroundArtwork by viewModel.backgroundArtwork.collectAsStateWithLifecycle()
            val spaceFlags by spaceFeatureFlagsRepository.flags.collectAsStateWithLifecycle()
            val spaceEnabled = spaceFlags.entitySpaceEnabled
            val spaceUiState by if (spaceEnabled) {
                spaceViewModel.uiState.collectAsStateWithLifecycle()
            } else {
                remember { mutableStateOf(SpaceUiState()) }
            }
            val spaceNavigationSessionUiState = if (spaceEnabled) {
                spaceNavigationSessionViewModel.uiState.collectAsStateWithLifecycle()
            } else {
                remember {
                    mutableStateOf(SpaceNavigationSessionUiState())
                }
            }
            val spaceResumeUiState by if (spaceEnabled) {
                spaceResumeViewModel.uiState.collectAsStateWithLifecycle()
            } else {
                remember { mutableStateOf(SpaceResumeUiState()) }
            }
            // This state bridges tasks and must remain current while MainActivity is stopped;
            // lifecycle-gated collection would expose a stale IDLE frame when the task returns.
            val spaceTransitionState by spaceTransitionCurtainController.state.collectAsStateWithLifecycle()
            val mainTransitionSuppressionTarget by immersiveSpaceSessionRegistry
                .mainTransitionSuppressionTarget
                .collectAsStateWithLifecycle()
            CompositionLocalProvider(LocalMainChromeController provides topBarController) {
            KototoroApp(
                mainAppState = MainAppState(
                    appSettings = settings,
                    navStateFlow = navStateFlow,
                    pageSaveHelper = pageSaveHelper,
                    lastReadContent = lastReadContent,
                    backgroundArtwork = backgroundArtwork,
                    searchSuggestionState = suggestionState,
                    onRetrySearchSuggestions = searchSuggestionViewModel::retrySuggestions,
                    onSearchSourceToggle = searchSuggestionViewModel::onSourceToggle,
                    librarySearchQueries = librarySearchQueries,
                    activeMetadataService = activeMetadataService,
                    activeSpaceContentType = activeSpaceContentType,
                    onSearchOverlayScopeChange = searchSuggestionViewModel::setOverlayScope,
                    onApplyLibrarySearch = { scope, query ->
                        librarySearchQueries.set(scope, query)
                        if (query.isNotBlank()) {
                            searchSuggestionViewModel.saveQuery(query.trim())
                        }
                    },
                    onClearSearchHistory = searchSuggestionViewModel::clearSearchHistory,
                    onSaveSearchQuery = searchSuggestionViewModel::saveQuery,
                    onOpenDirectSearchLink = { rawQuery ->
                        val trimmed = rawQuery.trim()
                        if (ContentLinkResolver.isValidLink(trimmed)) {
                            topBarController.clearSearchQuery()
                            router.openDetails(trimmed.toUri())
                            true
                        } else {
                            false
                        }
                    },
                    onOpenTrackingWork = { item ->
                        router.openTrackingSiteDetails(
                            service = item.service,
                            remoteId = item.remoteId,
                            url = item.url,
                        )
                    },
                    onOpenTrackingEntity = { entity ->
                        router.openTrackingEntityDetails(
                            service = entity.service,
                            entityType = entity.entityType,
                            remoteId = entity.remoteId,
                            name = entity.name,
                            altName = entity.altName,
                            coverUrl = entity.coverUrl,
                            url = entity.url,
                        )
                    },
                    onOpenSearchSourceResults = { section, searchQuery ->
                        if (section.listFilter == null) {
                            router.openSearch(section.source, searchQuery)
                        } else {
                            router.openList(section.source, section.listFilter, section.sortOrder)
                        }
                    },
                    onOpenFavouriteSearchCategory = { match, searchQuery ->
                        router.openFavorites(match.category, match.mangaIds, searchQuery)
                    },
                    onShareSearchSelection = { items ->
                        ShareHelper(this@MainActivity).shareContentLinks(items)
                    },
                    onSaveSearchSelection = { items ->
                        router.showDownloadDialog(items)
                    },
                    onFavouriteSearchSelection = { items ->
                        router.showFavoriteDialog(items)
                    },
                    onQueryChanged = topBarController::updateSearchQuery,
                    initialSearchKind = SearchKind.SIMPLE,
                    initialSearchSourceTypes = searchSuggestionViewModel.getSourceTypes(),
                    initialSearchContentKinds = searchSuggestionViewModel.getContentKinds(),
                    onSearchWithOptions = ::submitSearchWithOptions,
                    onSearchOverlaySourceTypesChange = searchSuggestionViewModel::setSourceTypes,
                    onSearchOverlayContentKindsChange = searchSuggestionViewModel::setContentKinds,
                    onSearchOverlayDismiss = topBarController::syncSearchSuggestionFilters,
                    query = topBarController.searchQuery,
                    isResumeEnabled = isResumeEnabled,
                    onResumeClick = viewModel::openLastReader,
                    spaceUiState = spaceUiState,
                    spaceTransitionState = spaceTransitionState,
                    onSpaceTransitionCovered = spaceTransitionCurtainController::reveal,
                    onSpaceCurtainCoverFinished = spaceTransitionCurtainController::markCovered,
                    onSpaceCurtainRevealFinished = spaceTransitionCurtainController::markRevealFinished,
                    onSpaceAction = if (spaceEnabled) {
                        { action ->
                            when (action) {
                                SpaceAction.OpenSwitcher,
                                SpaceAction.DismissSwitcher -> spaceViewModel.onAction(action)
                                is SpaceAction.SelectSpace -> {
                                    selectSpaceAndRestoreImmersiveSession(action.spaceId)
                                }
                            }
                        }
                    } else {
                        {}
                    },
                    spaceNavigationSessionUiState = spaceNavigationSessionUiState,
                    onSpaceSessionChanged = if (spaceEnabled) {
                        { snapshot: SpaceSessionSnapshot -> spaceNavigationSessionViewModel.save(snapshot) }
                    } else {
                        { _: SpaceSessionSnapshot -> }
                    },
                    spaceTransitionSuppressionTarget = mainTransitionSuppressionTarget,
                    onSpaceTransitionSuppressionConsumed =
                        immersiveSpaceSessionRegistry::completeMainTransitionSuppression,
                    spaceResumeUiState = spaceResumeUiState,
                    onSpaceResume = if (spaceEnabled) {
                        { spaceId ->
                            spaceViewModel.onAction(SpaceAction.DismissSwitcher)
                            if (immersiveSpaceSessionRegistry.hasActiveSession(spaceId)) {
                                selectSpaceAndRestoreImmersiveSession(spaceId)
                                null
                            } else {
                                spaceResumeViewModel.resume(spaceId)
                            }
                        }
                    } else {
                        { null }
                    },
                    onContentSuggestionClick = { content ->
                        router.openResolvedDetails(content)
                    },
                    onLocalEntitySuggestionClick = { suggestion ->
                        router.openResolvedDetails(suggestion.representative)
                    },
                    onTrackingEntitySuggestionClick = { entity ->
                        when (entity.entityType) {
                            EntityType.WORK -> router.openTrackingSiteDetails(
                                service = entity.service,
                                remoteId = entity.remoteId,
                                url = entity.url,
                            )
                            EntityType.PERSON,
                            EntityType.CHARACTER,
                            EntityType.ORGANIZATION,
                            -> router.openTrackingEntityDetails(
                                service = entity.service,
                                entityType = entity.entityType,
                                remoteId = entity.remoteId,
                                name = entity.name,
                                altName = entity.altName,
                                coverUrl = entity.coverUrl,
                                url = entity.url,
                            )
                        }
                    },
                    onSourceSuggestionClick = { source ->
                        this.router.openList(source, null, null)
                    },
                    onDeleteQuery = searchSuggestionViewModel::deleteQuery,
                    onOpenListOptions = {
                        this.router.showListConfigSheet(org.skepsun.kototoro.list.ui.config.ListConfigSection.General)
                    },
                    onHomeDisplayOptionsClick = {
                        this.router.showHomeSectionsConfigSheet()
                    },
                    onSettingsClick = {
                        this.router.openSettings()
                    },
                    onHelpClick = {
                        this.router.openAbout()
                    },
                    onSourceSettingsClick = {
                        this.router.openSourcesSettings()
                    },
                    onManageSourcesClick = {
                        this.router.openManageSources()
                    },
                    onGlobalTagBlacklistClick = {
                        this.router.openGlobalTagBlacklist()
                    },
                    onTrackingAccountsClick = {
                        this.router.openTrackingAccountsSettings()
                    },
                    isAppUpdateAvailable = appUpdate != null,
                    onAppUpdateClick = {
                        this.router.openAppUpdate()
                    },
                    isIncognitoModeEnabled = isIncognitoModeEnabled,
                    onIncognitoToggle = {
                        viewModel.setIncognitoMode(!isIncognitoModeEnabled)
                    },
                    onTopBarHeightChanged = { height ->
                        if (topBarController.topBarHeightPx != height) {
                            topBarController.topBarHeightPx = height
                            viewModel.setTopBarHeightPx(height)
                        }
                    },
                    onBottomNavHeightChanged = { height ->
                        if (topBarController.bottomNavHeightPx != height) {
                            topBarController.bottomNavHeightPx = height
                            viewModel.setBottomNavHeightPx(height)
                        }
                    },
                    onContentInsetsChanged = { topInset, bottomInset ->
                        if (topBarController.containerTopInsetPx != topInset || topBarController.containerBottomInsetPx != bottomInset) {
                            topBarController.containerTopInsetPx = topInset
                            topBarController.containerBottomInsetPx = bottomInset
                            viewModel.setContentInsetsPx(topInset, bottomInset)
                        }
                    },
                    onNavDestinationChanged = { itemId ->
                        composeNavBarDelegator.syncSelectedItem(itemId)
                    },
                    pendingSearchNavigation = topBarController.searchNavigationRequest,
                    onSearchNavigationHandled = topBarController::consumeSearchNavigation,
                    isLanguagePresetFilterVisible = topBarController.isLanguagePresetFilterVisible,
                    languagePresetEntries = sourcePresets,
                    onLanguagePresetSelected = { presetId ->
                        settings.activeSourcePresetId = presetId
                    },
                    onManageLanguagePresets = router::openSourcePresets,
                    selectedContentType = topBarController.activeFilterContentType,
                    enabledContentTypes = topBarController.enabledContentTypes,
                    isContentTypeFilterVisible = topBarController.isContentTypeFilterVisible,
                    onContentTypeSelected = { type ->
                        if (type == null || type in topBarController.enabledContentTypes) {
                            val tab = when (type) {
                                ContentType.NOVEL -> BrowseGroupTab.Novel
                                ContentType.VIDEO -> BrowseGroupTab.Video
                                ContentType.MANGA -> BrowseGroupTab.Content
                                else -> BrowseGroupTab.All
                            }
                            topBarController.currentFilterCallback?.onContentTypeSelected(tab)
                            topBarController.refreshFilters()
                        }
                    },
                    selectedSourceTags = topBarController.activeFilterSourceTags,
                    sourceTagEntries = topBarController.availableSourceTags,
                    enabledSourceTags = topBarController.enabledSourceTags,
                    isSourceTagFilterVisible = topBarController.isSourceTagFilterVisible,
                    onSourceTagFilterClick = topBarController::onSourceTagFilterClick,
                    onSourceTagSelected = { tag ->
                        if (tag == null || tag in topBarController.enabledSourceTags) {
                            topBarController.currentFilterCallback?.onSourceTagSelected(tag)
                            topBarController.refreshFilters()
                        }
                    },
                    sourceTagCustomMenuContent = topBarController.filterPanelContent,
                ),
            )
            }
        }

        installSpaceResumeObserverIfEnabled()
        viewModel.onOpenReader.observeEvent(this) { request ->
            openResumeDestination(request.content, request.state, request.localVideoUrl)
        }
        viewModel.onError.observeEvent(this, SnackbarErrorObserver(window.decorView, exceptionResolver, null))
        if (!EditionProfile.isPure) {
            viewModel.onFirstStart.observeEvent(this) { this.router.showWelcomeSheet() }
        }
        viewModel.isBottomNavPinned.observe(this, ::setNavbarPinned)

        if (savedInstanceState == null) {
            onFirstStart()
        }

        consumeResumeSpaceIntent(intent)
        observeFoldableState()

    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeResumeSpaceIntent(intent)
    }

    private fun consumeResumeSpaceIntent(intent: Intent) {
        if (!settings.isEntitySpaceEnabled) {
            intent.removeExtra(EXTRA_RESTORE_IMMERSIVE_SPACE_ID)
            intent.removeExtra(EXTRA_RESUME_SPACE_ID)
            return
        }
        intent.getStringExtra(EXTRA_RESTORE_IMMERSIVE_SPACE_ID)?.let { rawSpaceId ->
            intent.removeExtra(EXTRA_RESTORE_IMMERSIVE_SPACE_ID)
            val spaceId = SpaceId(rawSpaceId)
            if (immersiveSpaceSessionRegistry.hasActiveSession(spaceId)) {
                restoreActiveImmersiveSession(spaceId)
                intent.removeExtra(EXTRA_RESUME_SPACE_ID)
                return
            }
        }
        val rawSpaceId = intent.getStringExtra(EXTRA_RESUME_SPACE_ID) ?: return
        intent.removeExtra(EXTRA_RESUME_SPACE_ID)
        spaceResumeViewModel.resume(SpaceId(rawSpaceId))
    }

    private fun restoreActiveImmersiveSession(spaceId: SpaceId) {
        if (!immersiveSpaceSessionRegistry.hasActiveSession(spaceId)) return
        lifecycleScope.launch {
            spaceRepository.activeSpace.first { it == spaceId }
            immersiveSpaceSessionRegistry.restore(spaceId, this@MainActivity)
        }
    }

    private fun selectSpaceAndRestoreImmersiveSession(spaceId: SpaceId) {
        if (immersiveSpaceSessionRegistry.hasActiveSession(spaceId)) {
            immersiveSpaceSessionRegistry.suppressMainTransitionTo(spaceId)
            lifecycleScope.launch {
                try {
                    if (!coverSpaceTransition(spaceId, showOnTarget = false)) {
                        immersiveSpaceSessionRegistry.completeMainTransitionSuppression(spaceId)
                        return@launch
                    }
                    if (immersiveSpaceSessionRegistry.restore(
                        spaceId,
                        this@MainActivity,
                        suppressAnimation = true,
                    )) {
                        lifecycle.currentStateFlow.first { state ->
                            !state.isAtLeast(Lifecycle.State.RESUMED)
                        }
                        if (!spaceViewModel.selectSpaceAndAwait(spaceId)) {
                            immersiveSpaceSessionRegistry.completeMainTransitionSuppression(spaceId)
                            spaceTransitionCurtainController.reveal(spaceId)
                        }
                    } else {
                        immersiveSpaceSessionRegistry.completeMainTransitionSuppression(spaceId)
                        if (!spaceViewModel.selectSpaceAndAwait(spaceId)) {
                            spaceTransitionCurtainController.reveal(spaceId)
                        }
                    }
                } catch (error: CancellationException) {
                    immersiveSpaceSessionRegistry.completeMainTransitionSuppression(spaceId)
                    spaceTransitionCurtainController.cancel(spaceId)
                    throw error
                }
            }
            return
        }
        lifecycleScope.launch {
            try {
                if (!coverSpaceTransition(spaceId)) return@launch
                if (spaceViewModel.selectSpaceAndAwait(spaceId)) {
                    immersiveSpaceSessionRegistry.restore(
                        spaceId,
                        this@MainActivity,
                        suppressAnimation = true,
                    )
                } else {
                    spaceTransitionCurtainController.reveal(spaceId)
                }
            } catch (error: CancellationException) {
                spaceTransitionCurtainController.cancel(spaceId)
                throw error
            }
        }
    }

    private suspend fun coverSpaceTransition(
        spaceId: SpaceId,
        showOnTarget: Boolean = true,
    ): Boolean {
        val activeSpaceId = spaceRepository.activeSpace.value
        if (activeSpaceId == spaceId) return true
        return spaceTransitionCurtainController.cover(
            from = activeSpaceId,
            target = spaceId,
            animated = !settings.isReducedVisualEffectsEnabled && animatorDurationScale > 0f,
            showOnTarget = showOnTarget,
        )
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_TOP_BAR_QUERY, topBarController.searchQuery)
    }

    override fun onResume() {
        super.onResume()
        syncSpaceRuntime()
        if (topBarController.currentFilterCallback != null) {
            topBarController.refreshFilters()
        } else {
            topBarController.clearActiveFilters()
        }
    }

    private fun syncSpaceRuntime() {
        if (settings.isEntitySpaceEnabled) {
            spaceRoutePreferencesController.start()
            spaceSourcePresetController.start()
            installSpaceResumeObserverIfEnabled()
        } else {
            spaceRoutePreferencesController.stop()
            spaceSourcePresetController.stop()
        }
    }

    private fun installSpaceResumeObserverIfEnabled() {
        if (spaceResumeObserverInstalled || !settings.isEntitySpaceEnabled) return
        spaceResumeObserverInstalled = true
        spaceResumeViewModel.onError.observeEvent(this, SnackbarErrorObserver(window.decorView, exceptionResolver, null))
        spaceResumeViewModel.onOpenReader.observeEvent(this) { request ->
            openResumeDestination(request.content, request.state, request.localVideoUrl, request.contentType)
        }
    }

    private fun openResumeDestination(
        content: Content,
        state: ReaderState?,
        localVideoUrl: String?,
        contentType: ContentType? = null,
    ) {
        if (localVideoUrl != null) {
            // History cards don't carry episode lists. Open the indexed file directly,
            // without requiring a remote details request before starting the player.
            router.openVideo(localVideoUrl, manga = content, state = state)
        } else {
            router.openReader(manga = content, state = state, contentTypeOverride = contentType)
        }
    }

    override fun onPostResume() {
        super.onPostResume()
        val activeSpaceId = spaceRepository.activeSpace.value
        val shouldRestore = shouldRestoreImmersiveSessionFromMain(
            immersiveSwitchEnabled = spaceFeatureFlagsRepository.flags.value.effectiveImmersiveSwitchEnabled,
            hasActiveSession = immersiveSpaceSessionRegistry.hasActiveSession(activeSpaceId),
            transitionSuppressionTarget = immersiveSpaceSessionRegistry.mainTransitionSuppressionTarget.value,
        )
        if (shouldRestore) {
            immersiveSpaceSessionRegistry.restore(activeSpaceId, this)
        }
    }

    private fun submitSearchWithOptions(
        query: String,
        kind: SearchKind,
        sourceTypes: Set<org.skepsun.kototoro.core.jsonsource.SourceType>,
        contentKinds: Set<SearchContentKind>,
        advancedQuery: AdvancedSearchParams?,
        pinnedOnly: Boolean,
        hideEmpty: Boolean,
    ) {
        val resolvedKind = if (
            !advancedQuery?.title.isNullOrBlank() ||
            !advancedQuery?.tags.isNullOrBlank() ||
            !advancedQuery?.author.isNullOrBlank()
        ) {
            SearchKind.ADVANCED
        } else {
            kind
        }
        val trimmedQuery = query.trim()
        if (trimmedQuery.isEmpty() && advancedQuery == null) {
            return
        }
        openSearchInMain(
            query = trimmedQuery,
            kind = resolvedKind,
            sourceTypes = sourceTypes,
            contentKinds = contentKinds,
            advancedTitle = advancedQuery?.title?.takeIf { it.isNotBlank() },
            advancedTags = advancedQuery?.tags?.takeIf { it.isNotBlank() },
            advancedAuthor = advancedQuery?.author?.takeIf { it.isNotBlank() },
            pinnedOnly = pinnedOnly,
            hideEmpty = hideEmpty,
        )
        if (resolvedKind != SearchKind.TAG && trimmedQuery.isNotBlank()) {
            searchSuggestionViewModel.saveQuery(trimmedQuery)
        }
    }

    private fun openSearchInMain(
        query: String,
        kind: SearchKind,
        sourceTypes: Set<org.skepsun.kototoro.core.jsonsource.SourceType>,
        contentKinds: Set<SearchContentKind>,
        advancedTitle: String? = null,
        advancedTags: String? = null,
        advancedAuthor: String? = null,
        pinnedOnly: Boolean = false,
        hideEmpty: Boolean = false,
    ) {
        topBarController.requestSearchNavigation(
            SearchNavigationRequest(
                query = query,
                kind = kind,
                sourceTypes = sourceTypes,
                contentKinds = contentKinds,
                advancedQuery = AdvancedSearchParams(
                    query = query,
                    title = advancedTitle.orEmpty(),
                    tags = advancedTags.orEmpty(),
                    author = advancedAuthor.orEmpty(),
                ).takeIf {
                    it.title.isNotBlank() || it.tags.isNotBlank() || it.author.isNotBlank()
                },
                pinnedOnly = pinnedOnly,
                hideEmpty = hideEmpty,
                requestId = 0L,
            ),
        )
    }

    private fun onFirstStart() = try {
        lifecycleScope.launch(Dispatchers.Main) {
            withContext(Dispatchers.Default) {
                LocalStorageCleanupWorker.enqueue(applicationContext)
                // Local index / ad list refresh moved off direct startService: a service
                // started from the ON_RESUME dispatch can be rejected with
                // BackgroundServiceStartNotAllowedException when the uid record still
                // carries a stale background procstate (process restart after idle),
                // which crashed startup. WorkManager has no such restriction.
                LocalIndexUpdateWorker.enqueue(applicationContext)
                if (settings.isAdBlockEnabled) {
                    AdListUpdateWorker.enqueue(applicationContext)
                }
            }
            lifecycle.withResumed {
                ContentPrefetchService.prefetchLast(this@MainActivity)
                requestNotificationsPermission()
                backupStartupCoordinator.startOnFirstLaunch(lifecycleScope)
            }
        }
    } catch (e: IllegalStateException) {
        e.printStackTrace()
    }

    private fun requestNotificationsPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                1,
            )
        }
    }

    private fun setNavbarPinned(isPinned: Boolean) = Unit


    private fun observeFoldableState() {
        val foldableState = FoldableUtils.observeFoldableState(this, this)

        lifecycleScope.launch {
            foldableState.collect { unfolded ->
                if (unfolded != isFoldUnfolded) {
                    isFoldUnfolded = unfolded
                    adjustLayoutForFoldableState()
                }
            }
        }
    }

    private fun adjustLayoutForFoldableState() { }
}

internal fun shouldRestoreImmersiveSessionFromMain(
    immersiveSwitchEnabled: Boolean,
    hasActiveSession: Boolean,
    transitionSuppressionTarget: SpaceId?,
): Boolean = immersiveSwitchEnabled && hasActiveSession && transitionSuppressionTarget == null

private const val STATE_TOP_BAR_QUERY = "main_activity.top_bar_query"
