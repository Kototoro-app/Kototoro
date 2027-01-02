package org.skepsun.kototoro.settings

import androidx.compose.runtime.CompositionLocalProvider
import org.skepsun.kototoro.core.ui.settings.LocalSettingsSearchTarget
import org.skepsun.kototoro.core.ui.settings.SettingsSearchTarget


import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.catch
import androidx.lifecycle.lifecycleScope
import androidx.preference.PreferenceManager
import com.google.android.material.snackbar.Snackbar
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.CacheControl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.network.LocalNetworkPermissionHelper
import java.net.Proxy
import org.skepsun.kototoro.backups.domain.BackupUtils
import org.skepsun.kototoro.backups.external.ExternalBackupApp
import org.skepsun.kototoro.backups.ui.backup.AniyomiBackupExportService
import org.skepsun.kototoro.backups.ui.backup.BackupService
import org.skepsun.kototoro.backups.ui.backup.MihonBackupExportService
import org.skepsun.kototoro.backups.ui.backup.UsagiBackupExportService
import org.skepsun.kototoro.backups.ui.periodical.PeriodicalBackupSettingsViewModel
import org.skepsun.kototoro.backups.ui.restore.ExternalBackupImportService
import org.skepsun.kototoro.core.model.ContentSource
import org.skepsun.kototoro.core.model.getTitle
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.core.nav.AppRouter
import org.skepsun.kototoro.core.nav.SystemInstallLauncherHost
import org.skepsun.kototoro.core.nav.applyHorizontalRouteCloseTransition
import org.skepsun.kototoro.core.nav.router
import org.skepsun.kototoro.core.background.BackgroundArtwork
import org.skepsun.kototoro.core.background.BackgroundArtworkRepository
import org.skepsun.kototoro.core.network.BaseHttpClient
import org.skepsun.kototoro.core.os.AppShortcutManager
import org.skepsun.kototoro.core.os.OpenDocumentTreeHelper
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.ui.BaseComposeActivity
import org.skepsun.kototoro.core.ui.adaptive.resolveUiPresentationConfig
import org.skepsun.kototoro.core.ui.compose.DynamicArtworkBackdrop
import org.skepsun.kototoro.core.util.ext.makeSnackbar
import org.skepsun.kototoro.sync.google.data.GoogleDriveSyncSettings
import org.skepsun.kototoro.core.ui.theme.KototoroTheme
import org.skepsun.kototoro.explore.data.ContentSourcesRepository
import org.skepsun.kototoro.core.ui.util.ActivityRecreationHandle
import org.skepsun.kototoro.core.ui.util.ReversibleActionObserver
import org.skepsun.kototoro.core.util.FileSize
import org.skepsun.kototoro.core.util.FoldableUtils
import org.skepsun.kototoro.core.util.ext.buildBundle
import org.skepsun.kototoro.core.util.ext.end
import org.skepsun.kototoro.core.util.ext.getDisplayMessage
import org.skepsun.kototoro.core.util.ext.getQuantityStringSafe
import org.skepsun.kototoro.core.util.ext.observeEvent
import org.skepsun.kototoro.core.util.ext.printStackTraceDebug
import org.skepsun.kototoro.core.util.ext.start
import org.skepsun.kototoro.core.util.ext.textAndVisible
import org.skepsun.kototoro.core.util.ext.tryLaunch
import org.skepsun.kototoro.download.ui.worker.DownloadWorker
import org.skepsun.kototoro.explore.data.SourcePresetsRepository
import org.skepsun.kototoro.local.data.LocalStorageManager
import org.skepsun.kototoro.parsers.util.await
import org.skepsun.kototoro.reader.translate.data.OnnxModelManager
import org.skepsun.kototoro.scrobbling.common.ui.ScrobblerAuthHelper
import org.skepsun.kototoro.settings.about.AboutSettingsRoute
import org.skepsun.kototoro.settings.about.AboutSettingsViewModel
import org.skepsun.kototoro.settings.about.AppUpdateActivity
import org.skepsun.kototoro.settings.about.changelog.ChangelogRoute
import org.skepsun.kototoro.settings.about.changelog.ChangelogViewModel
import org.skepsun.kototoro.settings.compose.SourcesSettingsPage
import org.skepsun.kototoro.settings.compose.SettingsAdaptiveShell
import org.skepsun.kototoro.settings.compose.AppearanceSettingsPage
import org.skepsun.kototoro.settings.compose.PureSettingsTabContentInternal
import org.skepsun.kototoro.settings.compose.SettingsAlertDialog
import org.skepsun.kototoro.settings.compose.SettingsChoiceOption
import org.skepsun.kototoro.settings.compose.SettingsDialogActionButton
import org.skepsun.kototoro.settings.compose.SettingsRootScreen
import org.skepsun.kototoro.settings.compose.SettingsSectionScaffold
import org.skepsun.kototoro.settings.compose.SettingsSearchTopBarAction
import org.skepsun.kototoro.settings.compose.SettingsSearchTopAppBar
import org.skepsun.kototoro.settings.compose.SettingsTopBarScaffold
import org.skepsun.kototoro.settings.compose.SpacesSettingsRoute
import org.skepsun.kototoro.settings.compose.buildSettingsRootSections
import org.skepsun.kototoro.settings.compose.settingsContentTopInset
import org.skepsun.kototoro.settings.nav.NavConfigRoute
import org.skepsun.kototoro.settings.nav.NavConfigViewModel
import org.skepsun.kototoro.settings.userdata.storage.DataCleanupSettingsRoute
import org.skepsun.kototoro.settings.userdata.storage.DataCleanupSettingsViewModel
import org.skepsun.kototoro.settings.discord.DiscordSettingsRoute
import org.skepsun.kototoro.settings.discord.DiscordSettingsViewModel
import org.skepsun.kototoro.settings.protect.ProtectSetupActivity
import org.skepsun.kototoro.settings.search.SettingsItem
import org.skepsun.kototoro.settings.search.SettingsSearchMenuProvider
import org.skepsun.kototoro.settings.search.SettingsSearchViewModel
import org.skepsun.kototoro.settings.support.TranslationApiSettingsSupport
import org.skepsun.kototoro.reader.translate.domain.TranslationApiProviderCatalog
import org.skepsun.kototoro.reader.translate.domain.TranslationApiRetry
import org.skepsun.kototoro.core.exceptions.resolve.SnackbarErrorObserver
import org.skepsun.kototoro.settings.sources.SourceSettingsRoute
import org.skepsun.kototoro.settings.sources.SourcesSettingsRoute
import org.skepsun.kototoro.settings.sources.SourcesSettingsViewModel
import org.skepsun.kototoro.settings.sources.unified.UnifiedSourceKind
import org.skepsun.kototoro.settings.sources.groups.SourceGroupsDialog
import org.skepsun.kototoro.settings.sources.unified.UnifiedSourcesActivity
import org.skepsun.kototoro.settings.sources.unified.UnifiedSourcesDeepLink
import org.skepsun.kototoro.settings.sources.unified.UNIFIED_SOURCES_TAB_COUNT
import org.skepsun.kototoro.settings.sources.unified.UnifiedSourcesTopBarTabs
import org.skepsun.kototoro.settings.sources.unified.UnifiedSourcesToolbarActions
import org.skepsun.kototoro.settings.sources.unified.UnifiedSourcesActionCapsule
import org.skepsun.kototoro.settings.sources.unified.UnifiedSourcesSearchTopBar
import org.skepsun.kototoro.settings.sources.unified.UnifiedToolbarFilterPanel
import org.skepsun.kototoro.settings.sources.unified.UnifiedSourcesRoute
import org.skepsun.kototoro.settings.sources.unified.UnifiedSourcesUiState
import org.skepsun.kototoro.settings.sources.unified.UnifiedSourcesViewModel
import org.skepsun.kototoro.settings.tracker.TrackerSettingsRoute
import org.skepsun.kototoro.settings.tracker.TrackerSettingsViewModel
import org.skepsun.kototoro.settings.userdata.BackupsSettingsRoute
import org.skepsun.kototoro.settings.replace.ReplaceRulesSettingsRoute
import org.skepsun.kototoro.dictionary.DictionaryRulesActivity
import org.skepsun.kototoro.settings.utils.RingtonePickContract
import org.skepsun.kototoro.suggestions.ui.SuggestionsWorker
import org.skepsun.kototoro.settings.users.TrackingUserAccountSummaryProvider
import org.skepsun.kototoro.tracker.ui.debug.TrackerDebugActivity
import org.skepsun.kototoro.tracker.work.TrackerNotificationHelper
import org.skepsun.kototoro.tracking.animeoffline.data.AnimeOfflineRepository
import org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteDiscoveryService
import org.skepsun.kototoro.scrobbling.discord.ui.DiscordAuthActivity
import org.skepsun.kototoro.core.parser.EmptyContentRepository
import org.skepsun.kototoro.core.parser.ContentRepository
import org.skepsun.kototoro.core.parser.JsContentRepository
import org.skepsun.kototoro.core.parser.ParserContentRepository
import org.skepsun.kototoro.core.parser.kotatsu.KotatsuParserRepository
import org.skepsun.kototoro.core.parser.legado.LegadoRepository
import org.skepsun.kototoro.core.parser.tvbox.TVBoxRepository
import org.skepsun.kototoro.parsers.model.ContentSource
import kotlin.coroutines.cancellation.CancellationException

@AndroidEntryPoint
class SettingsActivity :
    BaseComposeActivity(),
    SystemInstallLauncherHost {

    override fun launchSystemInstall(intent: Intent) {
        runCatching { unifiedSourcesInstallLauncher.launch(intent) }
            .onSuccess { unifiedSourcesViewModel.onInstallerOpened(intent, taskId) }
            .onFailure { error ->
                unifiedSourcesViewModel.onInstallerLaunchFailed(intent)
                Toast.makeText(
                    this,
                    getString(R.string.welcome_install_system_launch_failed, error.message.orEmpty()),
                    Toast.LENGTH_SHORT,
                ).show()
            }
    }

    @Inject
    lateinit var activityRecreationHandle: ActivityRecreationHandle

    @Inject
    lateinit var appShortcutManager: AppShortcutManager

    @Inject
    lateinit var sourcePresetsRepository: SourcePresetsRepository

    @Inject
    lateinit var storageManager: LocalStorageManager

    @Inject
    lateinit var backgroundArtworkRepository: BackgroundArtworkRepository

    @Inject
    lateinit var downloadsScheduler: DownloadWorker.Scheduler

    @Inject
    lateinit var animeOfflineRepository: AnimeOfflineRepository

    @Inject
    lateinit var mangaRepositoryFactory: ContentRepository.Factory

    @Inject
    lateinit var scrobblerAuthHelper: ScrobblerAuthHelper

    @Inject
    lateinit var trackingUserAccountSummaryProvider: TrackingUserAccountSummaryProvider

    @Inject
    lateinit var trackingDiscoveryService: TrackingSiteDiscoveryService

    @Inject
    lateinit var trackerNotificationHelper: TrackerNotificationHelper

    @Inject
    @BaseHttpClient
    lateinit var okHttpClient: OkHttpClient

    @Inject
    lateinit var suggestionsScheduler: SuggestionsWorker.Scheduler

    @Inject
    lateinit var suggestionRepository: org.skepsun.kototoro.suggestions.domain.SuggestionRepository

    @Inject
    lateinit var contentSourcesRepository: ContentSourcesRepository

    @Inject
    lateinit var googleDriveSyncSettings: GoogleDriveSyncSettings

    @Inject
    lateinit var onnxModelManager: OnnxModelManager

    private val isMasterDetails
        get() = resolveUiPresentationConfig(this, kototoroAppSettings).isTv ||
            FoldableUtils.shouldUseTabletLayout(this, kototoroAppSettings) && if (kototoroAppSettings.tabletUiMode == org.skepsun.kototoro.core.prefs.TabletUiMode.STRICT) {
            resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        } else {
            true
        }

    private val viewModel: SettingsSearchViewModel by viewModels()
    private val aboutSettingsViewModel: AboutSettingsViewModel by viewModels()
    private val periodicalBackupSettingsViewModel: PeriodicalBackupSettingsViewModel by viewModels()
    private val discordSettingsViewModel: DiscordSettingsViewModel by viewModels()
    private val sourcesSettingsViewModel: SourcesSettingsViewModel by viewModels()
    private val unifiedSourcesViewModel: UnifiedSourcesViewModel by viewModels()
    private val storageAndNetworkSettingsViewModel: StorageAndNetworkSettingsViewModel by viewModels()
    private val dataCleanupSettingsViewModel: DataCleanupSettingsViewModel by viewModels()
    private val navConfigViewModel: NavConfigViewModel by viewModels()
    private val changelogViewModel: ChangelogViewModel by viewModels()
    private val trackerSettingsViewModel: TrackerSettingsViewModel by viewModels()

    private var isFoldUnfolded = false
    private var composeDestination: SettingsDestination? by mutableStateOf(null)
    private var settingsSearchTarget by mutableStateOf<SettingsSearchTarget?>(null)
    private var settingsSearchDestination: SettingsDestination? = null
    private var settingsSearchRequestId = 0

    /** Set when a search result opened a destination, so going back returns to the result list. */
    private var keepSearchForDestination: SettingsDestination? = null
    // A page opened from a search result goes back to those results, not to a reset settings root.
    private var returnToSearchResults = false
    private var pendingSettingsDialog by mutableStateOf<SettingsDialogState?>(null)
    private sealed interface SettingsDialogState {
        data class Confirmation(
            val titleRes: Int,
            val messageRes: Int,
            val confirmRes: Int,
            val onConfirm: () -> Unit,
        ) : SettingsDialogState

        data class ModelPicker(
            val titleRes: Int,
            val models: List<String>,
            val selectedIndex: Int? = null,
            val onSelected: (String) -> Unit,
        ) : SettingsDialogState

        data class ProxyTestResult(val message: String) : SettingsDialogState
    }
    private val composeNavigationStack = ArrayDeque<SettingsDestination>()
    private var ttsSettingsCoordinator: TtsSettingsCoordinator? = null
    private var isDataCleanupObserversBound = false
    private var translationApiFetchModelsJob: Job? = null
    private var proxyTestJob: Job? = null
    private val downloadsStorageTick = MutableStateFlow(0)
    private val downloadsDozeTick = MutableStateFlow(0)
    private val usersResumeTick = MutableStateFlow(0)
    private val trackerDozeTick = MutableStateFlow(0)
    private val trackerNotificationTick = MutableStateFlow(0)
    private val proxyTestSummaryFlow = MutableStateFlow<String?>(null)
    private val proxyIsTestRunningFlow = MutableStateFlow(false)
    private val suggestionsExcludeTagsFlow = MutableStateFlow("")
    private val suggestionsPreferredTagsFlow = MutableStateFlow("")
    private var hasAppliedCloseRouteTransition = false
    private var pendingExternalBackupApp: ExternalBackupApp? = null
    private var pendingUnifiedSourcesFileImportKind: UnifiedSourceKind? = null
    private var pendingUnifiedSourcesFileImportEnabled = true
    private var unifiedSourcesSearchActive by mutableStateOf(false)
    private var unifiedSourcesActivePanel by mutableStateOf<UnifiedToolbarFilterPanel?>(null)
    private var isLegacyTopBarVisible = false
    private val contentRoot: View
        get() = window.decorView

    private val composeBackCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            handleComposeNavigateUp()
        }
    }

    private val pickDownloadsPagesDirectory = OpenDocumentTreeHelper(this) { uri ->
        if (uri == null) return@OpenDocumentTreeHelper
        onDownloadsPagesDirectoryPicked(uri)
    }

    private val ignoreDownloadsDozeLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        downloadsDozeTick.update { it + 1 }
    }

    private val ignoreTrackerDozeLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        trackerDozeTick.update { it + 1 }
    }

    private var pendingLocalNetworkPermissionAction: (() -> Unit)? = null
    private val localNetworkPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val action = pendingLocalNetworkPermissionAction
        pendingLocalNetworkPermissionAction = null
        if (granted) {
            action?.invoke()
        } else {
            showConfirmationDialog(
                titleRes = R.string.local_network_permission_required_title,
                messageRes = R.string.local_network_permission_required_message,
                confirmRes = R.string.local_network_permission_open_settings,
                onConfirm = {
                    runCatching {
                        startActivity(LocalNetworkPermissionHelper.createAppSettingsIntent(this))
                    }
                },
            )
        }
    }

    private val backupSelectCall = registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            router.showBackupRestoreDialog(uri)
        }
    }

    private val externalBackupSelectCall = registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            val app = pendingExternalBackupApp ?: return@registerForActivityResult
            if (ExternalBackupImportService.start(this, uri, app)) {
                Toast.makeText(this, R.string.import_backup_started_background, Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, R.string.operation_not_supported, Toast.LENGTH_SHORT).show()
            }
        }
        pendingExternalBackupApp = null
    }

    private val backupCreateCall = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri ->
        if (uri != null && !BackupService.start(this, uri)) {
            Toast.makeText(this, R.string.operation_not_supported, Toast.LENGTH_SHORT).show()
        }
    }

    private val mihonBackupExportCall = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri ->
        if (uri != null && !MihonBackupExportService.start(this, uri)) {
            Toast.makeText(this, R.string.operation_not_supported, Toast.LENGTH_SHORT).show()
        }
    }

    private val kotatsuBackupExportCall = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri ->
        if (uri != null && !BackupService.startKotatsuExport(this, uri)) {
            Toast.makeText(this, R.string.operation_not_supported, Toast.LENGTH_SHORT).show()
        }
    }

    private val aniyomiBackupExportCall = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri ->
        if (!EditionProfile.isPure && uri != null && !AniyomiBackupExportService.start(this, uri)) {
            Toast.makeText(this, R.string.operation_not_supported, Toast.LENGTH_SHORT).show()
        }
    }

    private val usagiBackupExportCall = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri ->
        if (uri != null && !UsagiBackupExportService.start(this, uri)) {
            Toast.makeText(this, R.string.operation_not_supported, Toast.LENGTH_SHORT).show()
        }
    }

    private val backupOutputSelectCall = OpenDocumentTreeHelper(this) { uri ->
        if (uri != null) {
            val takeFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            contentResolver.takePersistableUriPermission(uri, takeFlags)
            kototoroAppSettings.periodicalBackupDirectory = uri
            periodicalBackupSettingsViewModel.updateSummaryData()
        }
    }

    private val ringtonePickContract = registerForActivityResult(
        RingtonePickContract(R.string.notification_sound),
    ) { uri ->
        kototoroAppSettings.notificationSound = uri ?: return@registerForActivityResult
    }

    private val openUnifiedSourcesRepositoryFile = registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        val kind = pendingUnifiedSourcesFileImportKind ?: return@registerForActivityResult
        pendingUnifiedSourcesFileImportKind = null
        persistReadPermission(uri)
        unifiedSourcesViewModel.addRepositoryFromFile(kind, uri, pendingUnifiedSourcesFileImportEnabled)
    }

    private val openUnifiedSourcesLocalJar = registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        persistReadPermission(uri)
        unifiedSourcesViewModel.importLocalJar(uri)
    }

    private val unifiedSourcesInstallLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        unifiedSourcesViewModel.onInstallerActivityReturned(taskId)
    }

    private val unifiedSourcesUninstallLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        unifiedSourcesViewModel.onUninstallActivityResult()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        savedInstanceState?.let { state ->
            pendingUnifiedSourcesFileImportKind = state.getString(STATE_PENDING_UNIFIED_IMPORT_KIND)
                ?.let { name -> runCatching { UnifiedSourceKind.valueOf(name) }.getOrNull() }
            pendingUnifiedSourcesFileImportEnabled = state.getBoolean(STATE_PENDING_UNIFIED_IMPORT_ENABLED, true)
        }
        setLegacyTopBarVisible(false)
        addMenuProvider(
            SettingsSearchMenuProvider(viewModel) {
                isLegacyTopBarVisible
            },
        )
        onBackPressedDispatcher.addCallback(this, composeBackCallback)
        val restoredDestination = savedInstanceState?.toComposeDestination()
        val initialComposeDestination = (restoredDestination ?: resolveDefaultComposeDestination(intent))?.let {
            PureSettingsPolicy.resolveDestination(it, EditionProfile.isPure)
        }
        composeDestination = initialComposeDestination
        setComposeContent {
            val backgroundArtwork by backgroundArtworkRepository.observe()
                .catch { emit(BackgroundArtwork()) }
                .collectAsStateWithLifecycle(initialValue = BackgroundArtwork())
            val isSettingsSearchActive by viewModel.isSearchActive.collectAsStateWithLifecycle()
            DynamicArtworkBackdrop(
                content = backgroundArtwork.content,
                imageUri = backgroundArtwork.imageUri,
                imageOpacity = backgroundArtwork.imageOpacity,
                overlayStrength = backgroundArtwork.overlayStrength,
                blurRadius = backgroundArtwork.blurRadius,
                prepareStaticBlur = false,
            ) {
                SettingsAdaptiveShell(
                    isTwoPane = isMasterDetails,
                    destination = composeDestination,
                    destinationKey = ::composeDestinationStateKey,
                    modifier = Modifier.fillMaxSize(),
                    searchActive = isSettingsSearchActive,
                    rootContent = { modifier -> RenderSettingsRootContent(modifier) },
                    destinationContent = { destination -> RenderComposeDestination(destination) },
                )
                RenderSettingsDialog()
            }
        }
        if (initialComposeDestination != null) {
            openComposeDestination(initialComposeDestination, shouldRestoreFragment = false)
        } else {
            openDefaultDestination()
        }
        viewModel.onNavigateToPreference.observeEvent(this, ::navigateToPreference)

        observeFoldableState()
    }

    override fun onResume() {
        super.onResume()
        when (composeDestination) {
            SettingsDestination.DownloadsSettings -> {
                downloadsStorageTick.update { it + 1 }
                downloadsDozeTick.update { it + 1 }
            }
            SettingsDestination.UsersSettings -> {
                usersResumeTick.update { it + 1 }
            }
            SettingsDestination.SuggestionsSettings -> {
                refreshSuggestionsTags()
            }
            SettingsDestination.TrackerSettings -> {
                trackerDozeTick.update { it + 1 }
                trackerNotificationTick.update { it + 1 }
            }
            else -> Unit
        }
        // 从后台恢复或状态变化后，立即按当前折叠状态调整布局
        adjustLayoutForFoldableState()
    }

    override fun onDestroy() {
        translationApiFetchModelsJob?.cancel()
        ttsSettingsCoordinator?.stop()
        ttsSettingsCoordinator = null
        super.onDestroy()
    }

    override fun finish() {
        super.finish()
        applyCloseRouteTransitionIfNeeded()
    }

    override fun finishAfterTransition() {
        super.finishAfterTransition()
        applyCloseRouteTransitionIfNeeded()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        pendingUnifiedSourcesFileImportKind?.let { outState.putString(STATE_PENDING_UNIFIED_IMPORT_KIND, it.name) }
        outState.putBoolean(STATE_PENDING_UNIFIED_IMPORT_ENABLED, pendingUnifiedSourcesFileImportEnabled)
            when (val destination = composeDestination) {
                SettingsDestination.Root -> {
                    outState.putString(STATE_COMPOSE_DESTINATION, COMPOSE_DESTINATION_ROOT)
                }
                SettingsDestination.AppearanceSettings -> {
                    outState.putString(STATE_COMPOSE_DESTINATION, COMPOSE_DESTINATION_APPEARANCE_SETTINGS)
                }
                SettingsDestination.AppearanceListSettings -> {
                    outState.putString(STATE_COMPOSE_DESTINATION, COMPOSE_DESTINATION_APPEARANCE_LIST_SETTINGS)
                }
                SettingsDestination.AppearanceDetailsSettings -> {
                    outState.putString(STATE_COMPOSE_DESTINATION, COMPOSE_DESTINATION_APPEARANCE_DETAILS_SETTINGS)
                }
                SettingsDestination.AppearanceHomeSettings -> {
                    outState.putString(STATE_COMPOSE_DESTINATION, COMPOSE_DESTINATION_APPEARANCE_HOME_SETTINGS)
                }
                SettingsDestination.AppearanceInterfaceSettings -> {
                    outState.putString(STATE_COMPOSE_DESTINATION, COMPOSE_DESTINATION_APPEARANCE_INTERFACE_SETTINGS)
                }
                SettingsDestination.AppearanceGlassSettings -> {
                    outState.putString(STATE_COMPOSE_DESTINATION, COMPOSE_DESTINATION_APPEARANCE_GLASS_SETTINGS)
                }
                SettingsDestination.AppearanceImmersiveSettings -> {
                    outState.putString(STATE_COMPOSE_DESTINATION, COMPOSE_DESTINATION_APPEARANCE_IMMERSIVE_SETTINGS)
                }
                SettingsDestination.AppearanceBadgesSettings -> {
                    outState.putString(STATE_COMPOSE_DESTINATION, COMPOSE_DESTINATION_APPEARANCE_BADGES_SETTINGS)
                }
                SettingsDestination.AppearanceSearchFiltersSettings -> {
                    outState.putString(STATE_COMPOSE_DESTINATION, COMPOSE_DESTINATION_APPEARANCE_SEARCH_FILTERS_SETTINGS)
                }
                SettingsDestination.AppearanceNavigationSettings -> {
                    outState.putString(STATE_COMPOSE_DESTINATION, COMPOSE_DESTINATION_APPEARANCE_NAVIGATION_SETTINGS)
                }
                SettingsDestination.PanoramaSettings -> {
                    outState.putString(STATE_COMPOSE_DESTINATION, COMPOSE_DESTINATION_PANORAMA_SETTINGS)
                }
                SettingsDestination.UsersSettings -> {
                    outState.putString(STATE_COMPOSE_DESTINATION, COMPOSE_DESTINATION_USERS_SETTINGS)
                }
                SettingsDestination.SpacesSettings -> {
                    outState.putString(STATE_COMPOSE_DESTINATION, COMPOSE_DESTINATION_SPACES_SETTINGS)
                }
                SettingsDestination.AISettings -> {
                    outState.putString(STATE_COMPOSE_DESTINATION, COMPOSE_DESTINATION_AI_SETTINGS)
                }
                SettingsDestination.OcrModelsSettings -> {
                    outState.putString(STATE_COMPOSE_DESTINATION, COMPOSE_DESTINATION_OCR_MODELS_SETTINGS)
                }
                SettingsDestination.AiImageEnhancementSettings -> {
                    outState.putString(STATE_COMPOSE_DESTINATION, COMPOSE_DESTINATION_AI_IMAGE_ENHANCEMENT_SETTINGS)
                }
                SettingsDestination.AiVideoEnhancementSettings -> {
                    outState.putString(STATE_COMPOSE_DESTINATION, COMPOSE_DESTINATION_AI_VIDEO_ENHANCEMENT_SETTINGS)
                }
                SettingsDestination.TtsSettings -> {
                    outState.putString(STATE_COMPOSE_DESTINATION, COMPOSE_DESTINATION_TTS_SETTINGS)
                }
                SettingsDestination.PlaybackSettings -> {
                    outState.putString(STATE_COMPOSE_DESTINATION, COMPOSE_DESTINATION_PLAYBACK_SETTINGS)
                }
                SettingsDestination.ReaderSettings -> {
                    outState.putString(STATE_COMPOSE_DESTINATION, COMPOSE_DESTINATION_READER_SETTINGS)
                }
                SettingsDestination.ReplaceRulesSettings -> {
                    outState.putString(STATE_COMPOSE_DESTINATION, COMPOSE_DESTINATION_REPLACE_RULES_SETTINGS)
                }
                SettingsDestination.SourcesSettings -> {
                    outState.putString(STATE_COMPOSE_DESTINATION, COMPOSE_DESTINATION_SOURCES_SETTINGS)
                }
                SettingsDestination.ExtensionSettings -> {
                    outState.putString(STATE_COMPOSE_DESTINATION, COMPOSE_DESTINATION_EXTENSION_SETTINGS)
                }
                SettingsDestination.SuggestionsSettings -> {
                    outState.putString(STATE_COMPOSE_DESTINATION, COMPOSE_DESTINATION_SUGGESTIONS_SETTINGS)
                }
                SettingsDestination.SyncSettings -> {
                    outState.putString(STATE_COMPOSE_DESTINATION, COMPOSE_DESTINATION_SYNC_SETTINGS)
                }
                SettingsDestination.BackupsSettings -> {
                    outState.putString(STATE_COMPOSE_DESTINATION, COMPOSE_DESTINATION_BACKUPS_SETTINGS)
                }
                SettingsDestination.TranslationSettings -> {
                    outState.putString(STATE_COMPOSE_DESTINATION, COMPOSE_DESTINATION_TRANSLATION_SETTINGS)
                }
                SettingsDestination.TranslationApiSettings -> {
                    outState.putString(STATE_COMPOSE_DESTINATION, COMPOSE_DESTINATION_TRANSLATION_API_SETTINGS)
                }
                SettingsDestination.StorageAndNetworkSettings -> {
                    outState.putString(STATE_COMPOSE_DESTINATION, COMPOSE_DESTINATION_STORAGE_AND_NETWORK_SETTINGS)
                }
                SettingsDestination.CacheLimitsSettings -> {
                    outState.putString(STATE_COMPOSE_DESTINATION, COMPOSE_DESTINATION_CACHE_LIMITS_SETTINGS)
                }
                SettingsDestination.DataCleanupSettings -> {
                    outState.putString(STATE_COMPOSE_DESTINATION, COMPOSE_DESTINATION_DATA_CLEANUP_SETTINGS)
                }
                SettingsDestination.DownloadsSettings -> {
                    outState.putString(STATE_COMPOSE_DESTINATION, COMPOSE_DESTINATION_DOWNLOADS_SETTINGS)
                }
                SettingsDestination.TrackerSettings -> {
                    outState.putString(STATE_COMPOSE_DESTINATION, COMPOSE_DESTINATION_TRACKER_SETTINGS)
                }
                SettingsDestination.NotificationSettings -> {
                    outState.putString(STATE_COMPOSE_DESTINATION, COMPOSE_DESTINATION_NOTIFICATION_SETTINGS)
                }
                SettingsDestination.ServicesSettings -> {
                    outState.putString(STATE_COMPOSE_DESTINATION, COMPOSE_DESTINATION_SERVICES_SETTINGS)
                }
                SettingsDestination.DiscordSettings -> {
                    outState.putString(STATE_COMPOSE_DESTINATION, COMPOSE_DESTINATION_DISCORD_SETTINGS)
                }
                SettingsDestination.ProxySettings -> {
                    outState.putString(STATE_COMPOSE_DESTINATION, COMPOSE_DESTINATION_PROXY_SETTINGS)
                }
                SettingsDestination.NavConfigSettings -> {
                    outState.putString(STATE_COMPOSE_DESTINATION, COMPOSE_DESTINATION_NAV_CONFIG_SETTINGS)
                }
                SettingsDestination.ChangelogSettings -> {
                    outState.putString(STATE_COMPOSE_DESTINATION, COMPOSE_DESTINATION_CHANGELOG_SETTINGS)
                }
                SettingsDestination.AboutSettings -> {
                    outState.putString(STATE_COMPOSE_DESTINATION, COMPOSE_DESTINATION_ABOUT_SETTINGS)
                }
                is SettingsDestination.SourceSettings -> {
                    outState.putString(STATE_COMPOSE_DESTINATION, COMPOSE_DESTINATION_SOURCE_SETTINGS)
                    outState.putString(STATE_SOURCE_SETTINGS_SOURCE, destination.sourceName)
                }
                is SettingsDestination.UnifiedSources -> {
                    val unifiedDestination = composeDestination as? SettingsDestination.UnifiedSources ?: return
                    outState.putString(STATE_COMPOSE_DESTINATION, COMPOSE_DESTINATION_UNIFIED_SOURCES)
                    outState.putString(
                        STATE_UNIFIED_SOURCES_KIND,
                        unifiedDestination.initialRepositoryKind?.name,
                    )
                    outState.putString(
                        STATE_UNIFIED_SOURCES_URL,
                        unifiedDestination.initialRepositoryUrl,
                    )
                }
                null -> Unit
            }
    }

    fun setSectionTitle(title: CharSequence?) {
        setTitle(title ?: getString(R.string.settings))
    }

    private fun updateUnifiedSourcesSearchActive(active: Boolean) {
        unifiedSourcesSearchActive = active
    }

    private fun setLegacyTopBarVisible(isVisible: Boolean) {
        isLegacyTopBarVisible = false
        invalidateOptionsMenu()
    }

    private fun renderComposeContent(
        showLegacyTopBar: Boolean,
        destination: SettingsDestination,
    ) {
        setLegacyTopBarVisible(showLegacyTopBar)
    }

    @Composable
    private fun RenderComposeSection(
        title: String?,
        titleContent: (@Composable () -> Unit)? = null,
        searchContent: (@Composable () -> Unit)? = null,
        actions: (@Composable BoxScope.() -> Unit)? = null,
        content: @Composable () -> Unit,
    ) {
        SettingsSectionScaffold(
            title = title,
            titleContent = titleContent,
            onNavigateUp = if (isMasterDetails) null else ::handleComposeNavigateUp,
            showTopBar = true,
            searchContent = searchContent,
            actions = actions,
            content = {
                CompositionLocalProvider(
                    LocalSettingsSearchTarget provides settingsSearchTarget.takeIf {
                        composeDestination == settingsSearchDestination
                    },
                ) { content() }
            },
        )
    }

    fun openDestination(destination: SettingsDestination, args: Bundle?, isFromRoot: Boolean) {
        val resolvedDestination = PureSettingsPolicy.resolveDestination(destination, EditionProfile.isPure)
        if (isFromRoot) {
            composeNavigationStack.clear()
            if (resolvedDestination != SettingsDestination.Root) {
                composeNavigationStack.addLast(SettingsDestination.Root)
            }
        }
        when (resolvedDestination) {
            SettingsDestination.Root -> openComposeDestination(
                resolvedDestination,
                shouldRestoreFragment = false,
                pushCurrentToStack = false,
            )
            SettingsDestination.AppearanceSettings,
            SettingsDestination.AppearanceListSettings,
            SettingsDestination.AppearanceDetailsSettings,
            SettingsDestination.AppearanceHomeSettings,
            SettingsDestination.AppearanceInterfaceSettings,
            SettingsDestination.AppearanceGlassSettings,
            SettingsDestination.AppearanceImmersiveSettings,
            SettingsDestination.AppearanceBadgesSettings,
            SettingsDestination.AppearanceSearchFiltersSettings,
            SettingsDestination.AppearanceNavigationSettings,
            SettingsDestination.PanoramaSettings,
            SettingsDestination.UsersSettings,
            SettingsDestination.SpacesSettings,
            SettingsDestination.AISettings,
            SettingsDestination.OcrModelsSettings,
            SettingsDestination.AiImageEnhancementSettings,
            SettingsDestination.AiVideoEnhancementSettings,
            SettingsDestination.TtsSettings,
            SettingsDestination.PlaybackSettings,
            SettingsDestination.ReaderSettings,
            SettingsDestination.ReplaceRulesSettings,
            SettingsDestination.SourcesSettings,
            SettingsDestination.ExtensionSettings,
            SettingsDestination.SuggestionsSettings,
            SettingsDestination.SyncSettings,
            SettingsDestination.BackupsSettings,
            SettingsDestination.TranslationSettings,
            SettingsDestination.TranslationApiSettings,
            SettingsDestination.StorageAndNetworkSettings,
            SettingsDestination.CacheLimitsSettings,
            SettingsDestination.DataCleanupSettings,
            SettingsDestination.DownloadsSettings,
            SettingsDestination.TrackerSettings,
            SettingsDestination.NotificationSettings,
            SettingsDestination.ServicesSettings,
            SettingsDestination.DiscordSettings,
            SettingsDestination.ProxySettings,
            SettingsDestination.NavConfigSettings,
            SettingsDestination.ChangelogSettings,
            SettingsDestination.AboutSettings,
            is SettingsDestination.SourceSettings,
            is SettingsDestination.UnifiedSources -> openComposeDestination(
                resolvedDestination,
                shouldRestoreFragment = false,
                pushCurrentToStack = !isFromRoot,
            )
        }
    }

    private fun openDefaultDestination() {
        resolveDefaultComposeDestination(intent)?.let { destination ->
            openComposeDestination(destination, shouldRestoreFragment = false)
            return
        }
        openComposeDestination(SettingsDestination.Root, shouldRestoreFragment = false)
    }

    private fun resolveDefaultComposeDestination(intent: Intent?): SettingsDestination? {
        val explicitDestination = intent?.getStringExtra(EXTRA_SETTINGS_DESTINATION)
            ?.let(::decodeSimpleComposeDestination)
        val rawDestination = explicitDestination ?: resolveInitialUnifiedSourcesDestination(intent) ?: when (intent?.action) {
            AppRouter.ACTION_SUGGESTIONS -> SettingsDestination.SuggestionsSettings
            AppRouter.ACTION_SYNC_SETTINGS,
            AppRouter.ACTION_PERIODIC_BACKUP,
            AppRouter.ACTION_HISTORY -> SettingsDestination.BackupsSettings
            AppRouter.ACTION_TRANSLATION -> SettingsDestination.TranslationSettings
            AppRouter.ACTION_TRACKER -> SettingsDestination.TrackerSettings
            AppRouter.ACTION_TRACKING_ACCOUNTS -> SettingsDestination.UsersSettings
            AppRouter.ACTION_MANAGE_DISCORD -> SettingsDestination.DiscordSettings
            AppRouter.ACTION_PROXY -> SettingsDestination.ProxySettings
            AppRouter.ACTION_READER -> SettingsDestination.ReaderSettings
            AppRouter.ACTION_SOURCES -> SettingsDestination.SourcesSettings
            AppRouter.ACTION_EXTENSION_SETTINGS -> SettingsDestination.ExtensionSettings
            AppRouter.ACTION_MANAGE_DOWNLOADS -> SettingsDestination.DownloadsSettings
            AppRouter.ACTION_MANAGE_SOURCES -> null
            AppRouter.ACTION_SOURCE -> intent.getStringExtra(AppRouter.KEY_SOURCE)
                ?.takeIf { it.isNotBlank() }
                ?.let(SettingsDestination::SourceSettings)
            AppRouter.ACTION_ABOUT -> SettingsDestination.AboutSettings
            Intent.ACTION_VIEW -> when (intent.data?.host) {
                HOST_ADD_REPO -> null
                HOST_ABOUT -> SettingsDestination.AboutSettings
                else -> SettingsDestination.Root
            }
            else -> SettingsDestination.Root
        }
        return rawDestination?.let { PureSettingsPolicy.resolveDestination(it, EditionProfile.isPure) }
    }

    private fun navigateToPreference(item: SettingsItem) {
        settingsSearchDestination = item.destination
        // Also drops the target of the previous result when this one only opens a page.
        val target = item.searchTarget(++settingsSearchRequestId)
        settingsSearchTarget = target
        // A row of the root page shows where the results are, so the search has to close.
        val isOnRootPage = item.destination == SettingsDestination.Root
        keepSearchForDestination = item.destination.takeUnless { isOnRootPage }
        returnToSearchResults = !isOnRootPage
        val args = target?.let {
            buildBundle(1) {
                putString(ARG_PREF_KEY, it.key)
            }
        }
        openDestination(item.destination, args, true)
    }

    private fun shouldKeepComposeHistory(): Boolean = true

    private fun openComposeDestination(
        destination: SettingsDestination,
        shouldRestoreFragment: Boolean,
        pushCurrentToStack: Boolean = true,
    ) {
        val targetDestination = PureSettingsPolicy.resolveDestination(destination, EditionProfile.isPure)
        if (keepSearchForDestination == targetDestination) {
            keepSearchForDestination = null
        } else if (targetDestination == SettingsDestination.Root && returnToSearchResults) {
            returnToSearchResults = false
        } else {
            returnToSearchResults = false
            viewModel.discardSearch()
        }
        if (targetDestination !is SettingsDestination.UnifiedSources) {
            updateUnifiedSourcesSearchActive(false)
            unifiedSourcesActivePanel = null
        }
        val currentComposeDestination = composeDestination
        if (targetDestination == SettingsDestination.Root) {
            composeNavigationStack.clear()
        } else if (
            pushCurrentToStack &&
            shouldKeepComposeHistory() &&
            currentComposeDestination != null &&
            currentComposeDestination != targetDestination
        ) {
            composeNavigationStack.addLast(currentComposeDestination)
        } else if (!shouldKeepComposeHistory()) {
            composeNavigationStack.clear()
        }
        composeDestination = targetDestination
        prepareComposeDestination(targetDestination)
        renderComposeContent(showLegacyTopBar = false, destination = targetDestination)
        composeBackCallback.isEnabled = true
    }

    private fun prepareComposeDestination(destination: SettingsDestination) {
        when (destination) {
            SettingsDestination.UsersSettings -> {
                usersResumeTick.update { it + 1 }
            }
            SettingsDestination.TtsSettings -> {
                if (ttsSettingsCoordinator == null) {
                    ttsSettingsCoordinator = TtsSettingsCoordinator(this, kototoroAppSettings).also { it.start() }
                }
            }
            SettingsDestination.SourcesSettings -> {
                sourcesSettingsViewModel.refreshLinksEnabled()
            }
            SettingsDestination.ExtensionSettings -> Unit
            is SettingsDestination.UnifiedSources -> {
                updateUnifiedSourcesSearchActive(false)
                unifiedSourcesActivePanel = null
            }
            SettingsDestination.SuggestionsSettings -> {
                refreshSuggestionsTags()
            }
            SettingsDestination.BackupsSettings -> {
                periodicalBackupSettingsViewModel.updateSummaryData()
            }
            SettingsDestination.DataCleanupSettings -> {
                bindDataCleanupObservers()
            }
            SettingsDestination.DownloadsSettings -> {
                downloadsStorageTick.update { it + 1 }
                downloadsDozeTick.update { it + 1 }
            }
            is SettingsDestination.SourceSettings -> {
                intent.putExtra(AppRouter.KEY_SOURCE, destination.sourceName)
            }
            SettingsDestination.TrackerSettings -> {
                trackerDozeTick.update { it + 1 }
                trackerNotificationTick.update { it + 1 }
            }
            else -> Unit
        }
    }

    private fun composeDestinationStateKey(destination: SettingsDestination): String {
        return when (destination) {
            SettingsDestination.Root -> COMPOSE_DESTINATION_ROOT
            SettingsDestination.AppearanceSettings -> COMPOSE_DESTINATION_APPEARANCE_SETTINGS
            SettingsDestination.AppearanceListSettings -> COMPOSE_DESTINATION_APPEARANCE_LIST_SETTINGS
            SettingsDestination.AppearanceDetailsSettings -> COMPOSE_DESTINATION_APPEARANCE_DETAILS_SETTINGS
            SettingsDestination.AppearanceHomeSettings -> COMPOSE_DESTINATION_APPEARANCE_HOME_SETTINGS
            SettingsDestination.AppearanceInterfaceSettings -> COMPOSE_DESTINATION_APPEARANCE_INTERFACE_SETTINGS
            SettingsDestination.AppearanceGlassSettings -> COMPOSE_DESTINATION_APPEARANCE_GLASS_SETTINGS
            SettingsDestination.AppearanceImmersiveSettings -> COMPOSE_DESTINATION_APPEARANCE_IMMERSIVE_SETTINGS
            SettingsDestination.AppearanceBadgesSettings -> COMPOSE_DESTINATION_APPEARANCE_BADGES_SETTINGS
            SettingsDestination.AppearanceSearchFiltersSettings -> COMPOSE_DESTINATION_APPEARANCE_SEARCH_FILTERS_SETTINGS
            SettingsDestination.AppearanceNavigationSettings -> COMPOSE_DESTINATION_APPEARANCE_NAVIGATION_SETTINGS
            SettingsDestination.PanoramaSettings -> COMPOSE_DESTINATION_PANORAMA_SETTINGS
            SettingsDestination.UsersSettings -> COMPOSE_DESTINATION_USERS_SETTINGS
            SettingsDestination.SpacesSettings -> COMPOSE_DESTINATION_SPACES_SETTINGS
            SettingsDestination.AISettings -> COMPOSE_DESTINATION_AI_SETTINGS
            SettingsDestination.OcrModelsSettings -> COMPOSE_DESTINATION_OCR_MODELS_SETTINGS
            SettingsDestination.AiImageEnhancementSettings -> COMPOSE_DESTINATION_AI_IMAGE_ENHANCEMENT_SETTINGS
            SettingsDestination.AiVideoEnhancementSettings -> COMPOSE_DESTINATION_AI_VIDEO_ENHANCEMENT_SETTINGS
            SettingsDestination.TtsSettings -> COMPOSE_DESTINATION_TTS_SETTINGS
            SettingsDestination.PlaybackSettings -> COMPOSE_DESTINATION_PLAYBACK_SETTINGS
            SettingsDestination.ReaderSettings -> COMPOSE_DESTINATION_READER_SETTINGS
            SettingsDestination.ReplaceRulesSettings -> COMPOSE_DESTINATION_REPLACE_RULES_SETTINGS
            SettingsDestination.SourcesSettings -> COMPOSE_DESTINATION_SOURCES_SETTINGS
            SettingsDestination.ExtensionSettings -> COMPOSE_DESTINATION_EXTENSION_SETTINGS
            SettingsDestination.SuggestionsSettings -> COMPOSE_DESTINATION_SUGGESTIONS_SETTINGS
            SettingsDestination.SyncSettings -> COMPOSE_DESTINATION_SYNC_SETTINGS
            SettingsDestination.BackupsSettings -> COMPOSE_DESTINATION_BACKUPS_SETTINGS
            SettingsDestination.TranslationSettings -> COMPOSE_DESTINATION_TRANSLATION_SETTINGS
            SettingsDestination.TranslationApiSettings -> COMPOSE_DESTINATION_TRANSLATION_API_SETTINGS
            SettingsDestination.StorageAndNetworkSettings -> COMPOSE_DESTINATION_STORAGE_AND_NETWORK_SETTINGS
            SettingsDestination.CacheLimitsSettings -> COMPOSE_DESTINATION_CACHE_LIMITS_SETTINGS
            SettingsDestination.DataCleanupSettings -> COMPOSE_DESTINATION_DATA_CLEANUP_SETTINGS
            SettingsDestination.DownloadsSettings -> COMPOSE_DESTINATION_DOWNLOADS_SETTINGS
            SettingsDestination.TrackerSettings -> COMPOSE_DESTINATION_TRACKER_SETTINGS
            SettingsDestination.NotificationSettings -> COMPOSE_DESTINATION_NOTIFICATION_SETTINGS
            SettingsDestination.ServicesSettings -> COMPOSE_DESTINATION_SERVICES_SETTINGS
            SettingsDestination.DiscordSettings -> COMPOSE_DESTINATION_DISCORD_SETTINGS
            SettingsDestination.ProxySettings -> COMPOSE_DESTINATION_PROXY_SETTINGS
            SettingsDestination.NavConfigSettings -> COMPOSE_DESTINATION_NAV_CONFIG_SETTINGS
            SettingsDestination.ChangelogSettings -> COMPOSE_DESTINATION_CHANGELOG_SETTINGS
            SettingsDestination.AboutSettings -> COMPOSE_DESTINATION_ABOUT_SETTINGS
            is SettingsDestination.SourceSettings -> "source:${destination.sourceName}"
            is SettingsDestination.UnifiedSources -> "unified:${destination.initialRepositoryKind}:${destination.initialRepositoryUrl}"
        }
    }

    /** The page is titled like the row that opens it, which each edition words in its own way. */
    private val trackingAccountsTitleRes
        get() = if (EditionProfile.isPure) R.string.pure_settings_tracking_accounts_title else R.string.tracking_accounts

    private fun composeDestinationTitle(destination: SettingsDestination): String {
        return when (destination) {
            SettingsDestination.Root -> getString(R.string.settings)
            SettingsDestination.AppearanceSettings -> getString(R.string.appearance)
            SettingsDestination.AppearanceListSettings -> getString(R.string.appearance_group_lists)
            SettingsDestination.AppearanceDetailsSettings -> getString(R.string.appearance_group_details)
            SettingsDestination.AppearanceHomeSettings -> getString(R.string.appearance_group_home)
            SettingsDestination.AppearanceInterfaceSettings ->
                getString(R.string.appearance_group_interface_and_behavior)
            SettingsDestination.AppearanceGlassSettings -> getString(R.string.appearance_group_glass_tuner)
            SettingsDestination.AppearanceImmersiveSettings -> getString(R.string.appearance_group_immersive)
            SettingsDestination.AppearanceBadgesSettings -> getString(R.string.badges_in_lists)
            SettingsDestination.AppearanceSearchFiltersSettings -> getString(R.string.search_bar_filters)
            SettingsDestination.AppearanceNavigationSettings -> getString(R.string.appearance_navigation_group)
            SettingsDestination.PanoramaSettings -> getString(R.string.panorama_settings_title)
            SettingsDestination.UsersSettings -> getString(trackingAccountsTitleRes)
            SettingsDestination.SpacesSettings -> getString(R.string.spaces)
            SettingsDestination.AISettings -> getString(R.string.ai_settings)
            SettingsDestination.OcrModelsSettings -> getString(R.string.reader_translation_ocr_models_title)
            SettingsDestination.AiImageEnhancementSettings -> getString(R.string.ai_image_enhancement_settings)
            SettingsDestination.AiVideoEnhancementSettings -> getString(R.string.ai_video_enhancement_settings)
            SettingsDestination.TtsSettings -> getString(R.string.tts_settings_title)
            SettingsDestination.PlaybackSettings -> getString(R.string.playback_settings)
            SettingsDestination.ReaderSettings -> getString(R.string.reader_settings)
            SettingsDestination.ReplaceRulesSettings -> getString(R.string.replace_rules)
            SettingsDestination.SourcesSettings -> getString(R.string.source_preferences)
            SettingsDestination.ExtensionSettings -> getString(R.string.extension_settings)
            SettingsDestination.SuggestionsSettings -> getString(R.string.suggestions)
            SettingsDestination.SyncSettings -> getString(R.string.sync_settings)
            SettingsDestination.BackupsSettings -> getString(R.string.backup_restore)
            SettingsDestination.TranslationSettings -> getString(R.string.translation_settings)
            SettingsDestination.TranslationApiSettings -> getString(R.string.ai_api_settings)
            SettingsDestination.StorageAndNetworkSettings -> getString(R.string.storage_and_network)
            SettingsDestination.CacheLimitsSettings -> getString(R.string.cache_limits)
            SettingsDestination.DataCleanupSettings -> getString(R.string.data_removal)
            SettingsDestination.DownloadsSettings -> getString(R.string.downloads)
            SettingsDestination.TrackerSettings -> getString(R.string.check_for_new_chapters)
            SettingsDestination.NotificationSettings -> getString(R.string.notifications)
            SettingsDestination.ServicesSettings -> getString(R.string.services)
            SettingsDestination.DiscordSettings -> getString(R.string.discord)
            SettingsDestination.ProxySettings -> getString(R.string.proxy)
            SettingsDestination.NavConfigSettings -> getString(R.string.main_screen_sections)
            SettingsDestination.ChangelogSettings -> getString(R.string.changelog)
            SettingsDestination.AboutSettings -> getString(R.string.help_and_feedback)
            is SettingsDestination.SourceSettings -> resolveSourceSettingsTitle(
                intent.getStringExtra(AppRouter.KEY_SOURCE_TITLE),
                org.skepsun.kototoro.core.model.ContentSource(destination.sourceName).getTitle(this),
            )
            is SettingsDestination.UnifiedSources -> getString(R.string.extension_management)
        }
    }

    @Composable
    private fun RenderAppearanceSettings(page: AppearanceSettingsPage) {
        AppearanceSettingsRoute(
            page = page,
            settings = kototoroAppSettings,
            activityRecreationHandle = activityRecreationHandle,
            appShortcutManager = appShortcutManager,
            sourcePresetsRepository = sourcePresetsRepository,
            onOpenNavConfig = { openDestination(SettingsDestination.NavConfigSettings, null, false) },
            onOpenPanoramaSettings = { openDestination(SettingsDestination.PanoramaSettings, null, false) },
            onOpenProtectSetup = { startActivity(Intent(this, ProtectSetupActivity::class.java)) },
            onOpenGlassSettings = {
                openDestination(SettingsDestination.AppearanceGlassSettings, null, false)
            },
            onOpenBadgesSettings = {
                openDestination(SettingsDestination.AppearanceBadgesSettings, null, false)
            },
            onOpenSearchFiltersSettings = {
                openDestination(SettingsDestination.AppearanceSearchFiltersSettings, null, false)
            },
            onOpenNavigationSettings = {
                openDestination(SettingsDestination.AppearanceNavigationSettings, null, false)
            },
            onOpenListSettings = {
                openDestination(SettingsDestination.AppearanceListSettings, null, false)
            },
            onOpenDetailsSettings = {
                openDestination(SettingsDestination.AppearanceDetailsSettings, null, false)
            },
            onOpenHomeSettings = {
                openDestination(SettingsDestination.AppearanceHomeSettings, null, false)
            },
            onOpenInterfaceSettings = {
                openDestination(SettingsDestination.AppearanceInterfaceSettings, null, false)
            },
            onOpenImmersiveSettings = {
                openDestination(SettingsDestination.AppearanceImmersiveSettings, null, false)
            },
        )
    }

    @Composable
    private fun RenderComposeDestination(destination: SettingsDestination) {
        when (destination) {
            SettingsDestination.Root -> {
                RenderSettingsRootContent(modifier = Modifier.fillMaxSize())
            }
            SettingsDestination.AppearanceSettings -> RenderComposeSection(title = getString(R.string.appearance)) {
                RenderAppearanceSettings(AppearanceSettingsPage.OVERVIEW)
            }
            SettingsDestination.AppearanceListSettings -> RenderComposeSection(
                title = getString(R.string.appearance_group_lists),
            ) {
                RenderAppearanceSettings(AppearanceSettingsPage.LISTS)
            }
            SettingsDestination.AppearanceDetailsSettings -> RenderComposeSection(
                title = getString(R.string.appearance_group_details),
            ) {
                RenderAppearanceSettings(AppearanceSettingsPage.DETAILS)
            }
            SettingsDestination.AppearanceHomeSettings -> RenderComposeSection(
                title = getString(R.string.appearance_group_home),
            ) {
                RenderAppearanceSettings(AppearanceSettingsPage.HOME)
            }
            SettingsDestination.AppearanceInterfaceSettings -> RenderComposeSection(
                title = getString(R.string.appearance_group_interface_and_behavior),
            ) {
                RenderAppearanceSettings(AppearanceSettingsPage.INTERFACE)
            }
            SettingsDestination.AppearanceGlassSettings -> RenderComposeSection(
                title = getString(R.string.appearance_group_glass_tuner),
            ) {
                RenderAppearanceSettings(AppearanceSettingsPage.GLASS)
            }
            SettingsDestination.AppearanceImmersiveSettings -> RenderComposeSection(
                title = getString(R.string.appearance_group_immersive),
            ) {
                RenderAppearanceSettings(AppearanceSettingsPage.IMMERSIVE)
            }
            SettingsDestination.AppearanceBadgesSettings -> RenderComposeSection(
                title = getString(R.string.badges_in_lists),
            ) {
                RenderAppearanceSettings(AppearanceSettingsPage.BADGES)
            }
            SettingsDestination.AppearanceSearchFiltersSettings -> RenderComposeSection(
                title = getString(R.string.search_bar_filters),
            ) {
                RenderAppearanceSettings(AppearanceSettingsPage.SEARCH_FILTERS)
            }
            SettingsDestination.AppearanceNavigationSettings -> RenderComposeSection(
                title = getString(R.string.appearance_navigation_group),
            ) {
                RenderAppearanceSettings(AppearanceSettingsPage.NAVIGATION)
            }
            SettingsDestination.PanoramaSettings -> RenderComposeSection(
                title = getString(R.string.panorama_settings_title),
            ) {
                PanoramaSettingsRoute(settings = kototoroAppSettings)
            }
            SettingsDestination.UsersSettings -> RenderComposeSection(title = getString(trackingAccountsTitleRes)) {
                val refreshKey by usersResumeTick.collectAsStateWithLifecycle()
                UsersSettingsRoute(
                    settings = kototoroAppSettings,
                    scrobblerAuthHelper = scrobblerAuthHelper,
                    trackingUserAccountSummaryProvider = trackingUserAccountSummaryProvider,
                    trackingDiscoveryService = trackingDiscoveryService,
                    contentSourcesRepository = contentSourcesRepository,
                    refreshKey = refreshKey,
                    onOpenScrobblerSettings = { service ->
                        router.openScrobblerSettings(service)
                    },
                )
            }
            SettingsDestination.SpacesSettings -> RenderComposeSection(title = getString(R.string.spaces)) {
                SpacesSettingsRoute(settings = kototoroAppSettings)
            }
            SettingsDestination.AISettings -> RenderComposeSection(title = getString(R.string.ai_settings)) {
                AISettingsRoute(
                    onOpenOcrModels = { openDestination(SettingsDestination.OcrModelsSettings, null, false) },
                    onOpenApiSettings = { openDestination(SettingsDestination.TranslationApiSettings, null, false) },
                    onOpenTranslationSettings = { openDestination(SettingsDestination.TranslationSettings, null, false) },
                    onOpenImageEnhancementSettings = {
                        openDestination(SettingsDestination.AiImageEnhancementSettings, null, false)
                    },
                    onOpenTtsSettings = { openDestination(SettingsDestination.TtsSettings, null, false) },
                    onOpenVideoEnhancementSettings = {
                        openDestination(SettingsDestination.AiVideoEnhancementSettings, null, false)
                    },
                )
            }
            SettingsDestination.OcrModelsSettings -> RenderComposeSection(
                title = getString(R.string.reader_translation_ocr_models_title),
            ) {
                OcrModelsRoute(
                    onnxModelManager = onnxModelManager,
                    settings = kototoroAppSettings,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            SettingsDestination.AiImageEnhancementSettings -> RenderComposeSection(
                title = getString(R.string.ai_image_enhancement_settings),
            ) {
                AIImageEnhancementSettingsRoute(
                    settings = kototoroAppSettings,
                    onnxModelManager = onnxModelManager,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            SettingsDestination.AiVideoEnhancementSettings -> RenderComposeSection(
                title = getString(R.string.ai_video_enhancement_settings),
            ) {
                AIVideoEnhancementSettingsRoute(
                    settings = kototoroAppSettings,
                )
            }
            SettingsDestination.TtsSettings -> RenderComposeSection(title = getString(R.string.tts_settings_title)) {
                TtsSettingsRoute(
                    settings = kototoroAppSettings,
                    coordinator = requireNotNull(ttsSettingsCoordinator),
                    modifier = Modifier.fillMaxSize(),
                )
            }
            SettingsDestination.PlaybackSettings -> RenderComposeSection(title = getString(R.string.playback_settings)) {
                PlaybackSettingsRoute(
                    settings = kototoroAppSettings,
                    onAiSettingsClick = {
                        openDestination(SettingsDestination.AISettings, null, false)
                    },
                )
            }
            SettingsDestination.ReaderSettings -> RenderComposeSection(title = getString(R.string.reader_settings)) {
                ReaderSettingsRoute(
                    settings = kototoroAppSettings,
                    initialNovelPage = intent.getBooleanExtra("open_novel_reader_settings", false),
                    onReaderTapActionsClick = {
                        startActivity(Intent(this, org.skepsun.kototoro.settings.reader.ReaderTapGridConfigActivity::class.java))
                    },
                    onReaderAiSettingsEntryClick = {
                        openDestination(SettingsDestination.AISettings, null, false)
                    },
                    onReplaceRulesClick = {
                        openDestination(SettingsDestination.ReplaceRulesSettings, null, false)
                    },
                    onDictionaryRulesClick = {
                        if (!EditionProfile.isPure) {
                            startActivity(Intent(this, DictionaryRulesActivity::class.java))
                        }
                    },
                )
            }
            SettingsDestination.ReplaceRulesSettings -> RenderComposeSection(title = getString(R.string.replace_rules)) {
                ReplaceRulesSettingsRoute()
            }
            SettingsDestination.StorageAndNetworkSettings -> RenderComposeSection(
                title = getString(R.string.storage_and_network),
            ) {
                    StorageAndNetworkSettingsRoute(
                        settings = kototoroAppSettings,
                        viewModel = storageAndNetworkSettingsViewModel,
                    onOpenCacheLimits = {
                        openDestination(SettingsDestination.CacheLimitsSettings, null, false)
                    },
                    onOpenDataRemoval = {
                        openDestination(SettingsDestination.DataCleanupSettings, null, false)
                    },
                    onOpenProxySettings = {
                        openDestination(SettingsDestination.ProxySettings, null, false)
                    },
                )
            }
            SettingsDestination.CacheLimitsSettings -> RenderComposeSection(title = getString(R.string.cache_limits)) {
                CacheLimitsSettingsRoute(
                    settings = kototoroAppSettings,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            SettingsDestination.DataCleanupSettings -> RenderComposeSection(title = getString(R.string.data_removal)) {
                DataCleanupSettingsRoute(
                    settings = kototoroAppSettings,
                    viewModel = dataCleanupSettingsViewModel,
                    onClearLocalManga = ::confirmClearLocalManga,
                    onClearLocalNovels = ::confirmClearLocalNovels,
                    onClearLocalVideos = ::confirmClearLocalVideos,
                    onClearSearchHistory = ::confirmClearSearchHistory,
                    onClearCookies = ::confirmClearCookies,
                    onDeleteReadChapters = ::confirmCleanupChapters,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            SettingsDestination.SuggestionsSettings -> RenderComposeSection(title = getString(R.string.suggestions)) {
                SuggestionsSettingsRoute(
                    settings = kototoroAppSettings,
                    suggestionsScheduler = suggestionsScheduler,
                    contentSourcesRepository = contentSourcesRepository,
                    suggestionRepository = suggestionRepository,
                    excludeTagsFlow = suggestionsExcludeTagsFlow,
                    preferredTagsFlow = suggestionsPreferredTagsFlow,
                    onAdultContentClick = { openDestination(SettingsDestination.SourcesSettings, null, false) },
                )
            }
            SettingsDestination.SyncSettings -> RenderComposeSection(title = getString(R.string.sync_settings)) {
                SyncSettingsRoute(
                    settings = kototoroAppSettings,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            SettingsDestination.BackupsSettings -> RenderComposeSection(title = getString(R.string.backup_restore)) {
                BackupsSettingsRoute(
                    settings = kototoroAppSettings,
                    googleDriveSyncSettings = googleDriveSyncSettings,
                    viewModel = periodicalBackupSettingsViewModel,
                    onBackupOutputClick = {
                        if (!backupOutputSelectCall.tryLaunch(null)) {
                            Toast.makeText(this, R.string.operation_not_supported, Toast.LENGTH_SHORT).show()
                        }
                    },
                    onCreateBackupClick = {
                        if (!backupCreateCall.tryLaunch(BackupUtils.generateFileName(this))) {
                            Toast.makeText(this, R.string.operation_not_supported, Toast.LENGTH_SHORT).show()
                        }
                    },
                    onExportMihonBackupClick = {
                        if (!mihonBackupExportCall.tryLaunch(BackupUtils.generateMihonBackupFileName(this))) {
                            Toast.makeText(this, R.string.operation_not_supported, Toast.LENGTH_SHORT).show()
                        }
                    },
                    onExportKotatsuBackupClick = {
                        if (!kotatsuBackupExportCall.tryLaunch(BackupUtils.generateKotatsuBackupFileName(this))) {
                            Toast.makeText(this, R.string.operation_not_supported, Toast.LENGTH_SHORT).show()
                        }
                    },
                    onExportAniyomiBackupClick = {
                        if (!aniyomiBackupExportCall.tryLaunch(BackupUtils.generateAniyomiBackupFileName(this))) {
                            Toast.makeText(this, R.string.operation_not_supported, Toast.LENGTH_SHORT).show()
                        }
                    },
                    onExportUsagiBackupClick = {
                        if (!usagiBackupExportCall.tryLaunch(BackupUtils.generateUsagiBackupFileName(this))) {
                            Toast.makeText(this, R.string.operation_not_supported, Toast.LENGTH_SHORT).show()
                        }
                    },
                    onRestoreBackupClick = {
                        if (!backupSelectCall.tryLaunch(arrayOf("*/*"))) {
                            Toast.makeText(this, R.string.operation_not_supported, Toast.LENGTH_SHORT).show()
                        }
                    },
                    onImportExternalBackupFilePick = { app ->
                        pendingExternalBackupApp = app
                        if (!externalBackupSelectCall.tryLaunch(arrayOf("*/*"))) {
                            pendingExternalBackupApp = null
                            Toast.makeText(this, R.string.operation_not_supported, Toast.LENGTH_SHORT).show()
                        }
                    },
                )
            }
            SettingsDestination.TranslationSettings -> RenderComposeSection(
                title = getString(R.string.translation_settings),
            ) {
                TranslationSettingsRoute(
                    settings = kototoroAppSettings,
                    onnxModelManager = onnxModelManager,
                    onOpenOcrModels = { openDestination(SettingsDestination.OcrModelsSettings, null, false) },
                    onOpenApiSettings = { openDestination(SettingsDestination.TranslationApiSettings, null, false) },
                )
            }
            SettingsDestination.TranslationApiSettings -> RenderComposeSection(
                title = getString(R.string.ai_api_settings),
            ) {
                TranslationApiSettingsRoute(
                    settings = kototoroAppSettings,
                    onFetchModelsClick = ::fetchAndPickTranslationApiModel,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            SettingsDestination.DownloadsSettings -> RenderComposeSection(title = getString(R.string.downloads)) {
                val storageRefreshKey by downloadsStorageTick.collectAsStateWithLifecycle()
                val dozeRefreshKey by downloadsDozeTick.collectAsStateWithLifecycle()
                DownloadsSettingsRoute(
                    settings = kototoroAppSettings,
                    storageManager = storageManager,
                    storageRefreshKey = storageRefreshKey,
                    dozeRefreshKey = dozeRefreshKey,
                    onOpenMangaDirectories = { router.openDirectoriesSettings() },
                    onAllowMeteredNetworkChange = { option ->
                        kototoroAppSettings.allowDownloadOnMeteredNetwork = option
                        updateDownloadsConstraints()
                    },
                    onRequestIgnoreDoze = ::startDownloadsIgnoreDozeActivity,
                    onPickPagesDirectory = { initialUri ->
                        pickDownloadsPagesDirectory.tryLaunch(initialUri)
                    },
                )
            }
            SettingsDestination.TrackerSettings -> RenderComposeSection(
                title = getString(R.string.check_for_new_chapters),
            ) {
                val dozeRefreshKey by trackerDozeTick.collectAsStateWithLifecycle()
                val notificationRefreshKey by trackerNotificationTick.collectAsStateWithLifecycle()
                TrackerSettingsRoute(
                    settings = kototoroAppSettings,
                    notificationHelper = trackerNotificationHelper,
                    viewModel = trackerSettingsViewModel,
                    dozeRefreshKey = dozeRefreshKey,
                    notificationRefreshKey = notificationRefreshKey,
                    onTrackCategoriesClick = { router.showTrackerCategoriesConfigSheet() },
                    onOpenNotificationsSettings = ::openTrackerNotificationsSettings,
                    onOpenTrackerDebug = {
                        startActivity(Intent(this, TrackerDebugActivity::class.java))
                    },
                    onRequestIgnoreDoze = ::startTrackerIgnoreDozeActivity,
                    onOpenTrackerWarning = ::openTrackerWarning,
                )
            }
            SettingsDestination.NotificationSettings -> RenderComposeSection(title = getString(R.string.notifications)) {
                NotificationSettingsRoute(
                    settings = kototoroAppSettings,
                    onNotificationSoundClick = {
                        ringtonePickContract.launch(kototoroAppSettings.notificationSound)
                    },
                    onNotificationVibrateClick = {
                        trackerNotificationHelper.updateChannels()
                        startSettingsActivitySafe(
                            Intent(android.provider.Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                                .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, packageName)
                                .putExtra(
                                    android.provider.Settings.EXTRA_CHANNEL_ID,
                                    TrackerNotificationHelper.CHANNEL_ID,
                                ),
                        )
                    },
                )
            }
            SettingsDestination.ServicesSettings -> RenderComposeSection(title = getString(R.string.services)) {
                ServicesSettingsRoute(
                    settings = kototoroAppSettings,
                    onSuggestionsClick = {
                        openDestination(SettingsDestination.SuggestionsSettings, null, false)
                    },
                    onStatsClick = { router.openStatistic() },
                    onDiscordSettingsClick = {
                        openDestination(SettingsDestination.DiscordSettings, null, false)
                    },
                )
            }
            SettingsDestination.DiscordSettings -> RenderComposeSection(title = getString(R.string.discord)) {
                DiscordSettingsRoute(
                    settings = kototoroAppSettings,
                    viewModel = discordSettingsViewModel,
                    onTokenClick = ::openDiscordSignIn,
                    onLogoutClick = ::logoutDiscord,
                )
            }
            SettingsDestination.ProxySettings -> RenderComposeSection(title = getString(R.string.proxy)) {
                ProxySettingsRoute(
                    settings = kototoroAppSettings,
                    testSummaryFlow = proxyTestSummaryFlow,
                    isTestRunningFlow = proxyIsTestRunningFlow,
                    onTestConnection = ::testProxyConnection,
                )
            }
            SettingsDestination.NavConfigSettings -> RenderComposeSection(
                title = getString(R.string.main_screen_sections),
            ) {
                NavConfigRoute(
                    viewModel = navConfigViewModel,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            SettingsDestination.ChangelogSettings -> RenderComposeSection(title = getString(R.string.changelog)) {
                ChangelogRoute(
                    viewModel = changelogViewModel,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            SettingsDestination.AboutSettings -> RenderComposeSection(title = getString(R.string.help_and_feedback)) {
                AboutSettingsRoute(
                    settings = kototoroAppSettings,
                    viewModel = aboutSettingsViewModel,
                    onCheckUpdate = {
                        startActivity(Intent(this, AppUpdateActivity::class.java))
                    },
                    onChangelogClick = {
                        openDestination(SettingsDestination.ChangelogSettings, null, false)
                    },
                    onLinkClick = { key -> openAboutLink(key) },
                    onDiagnosticsClick = {
                        startActivity(android.content.Intent(this, org.skepsun.kototoro.settings.about.DiagnosticSessionActivity::class.java))
                    },
                    onCrashLogsClick = {
                        startActivity(org.skepsun.kototoro.settings.about.crashlog.CrashLogActivity.newIntent(this))
                    },
                )
            }
            is SettingsDestination.SourceSettings -> RenderComposeSection(
                title = composeDestinationTitle(destination),
            ) {
                SourceSettingsRoute(appRouter = router)
            }
            SettingsDestination.ExtensionSettings -> RenderComposeSection(title = getString(R.string.extension_settings)) {
                SourcesSettingsRoute(
                    settings = kototoroAppSettings,
                    viewModel = sourcesSettingsViewModel,
                    onSetupWizardClick = { router.showWelcomeSheet() },
                    onGlobalTagBlacklistClick = {},
                    page = SourcesSettingsPage.EXTENSIONS,
                )
            }
            SettingsDestination.SourcesSettings -> RenderComposeSection(title = getString(R.string.source_preferences)) {
                SourcesSettingsRoute(
                    settings = kototoroAppSettings,
                    viewModel = sourcesSettingsViewModel,
                    onSetupWizardClick = { router.showWelcomeSheet() },
                    onGlobalTagBlacklistClick = {
                        startActivity(
                            Intent(
                                this,
                                org.skepsun.kototoro.settings.sources.blacklist.GlobalTagBlacklistActivity::class.java,
                            ),
                        )
                    },
                )
            }
            is SettingsDestination.UnifiedSources -> {
                val state by unifiedSourcesViewModel.uiState.collectAsStateWithLifecycle()
                val readyState = state as? UnifiedSourcesUiState.Ready
                val pagerState = rememberPagerState(pageCount = { UNIFIED_SOURCES_TAB_COUNT })
                val coroutineScope = rememberCoroutineScope()
                var sourceOrder by remember { mutableStateOf<List<org.skepsun.kototoro.core.ui.compose.ReorderItem>?>(null) }
                var loadingOrder by remember { mutableStateOf(false) }
                var showSourceGroups by rememberSaveable { mutableStateOf(false) }
                sourceOrder?.let { items ->
                    org.skepsun.kototoro.core.ui.compose.ReorderDialog(
                        items = items,
                        onDismissRequest = { sourceOrder = null },
                        onSave = unifiedSourcesViewModel::saveSourceOrder,
                    )
                }
                if (showSourceGroups) {
                    SourceGroupsDialog(onDismissRequest = { showSourceGroups = false })
                }
                var tabReselectTrigger by remember { mutableStateOf<Pair<Int, Long>?>(null) }
                val closeSearch = {
                    updateUnifiedSourcesSearchActive(false)
                    unifiedSourcesViewModel.setSearchQuery("")
                }
                val openFilter = {
                    unifiedSourcesActivePanel = UnifiedToolbarFilterPanel.FILTER
                }
                val toolbarActions: @Composable (Modifier) -> Unit = { modifier ->
                    UnifiedSourcesActionCapsule(
                        readyState = readyState,
                        onSearchClick = { updateUnifiedSourcesSearchActive(true) },
                        onFilterClick = openFilter,
                        onGroupsClick = { showSourceGroups = true },
                        onSourcePreferencesClick = if (pagerState.currentPage ==
                            org.skepsun.kototoro.settings.sources.unified.UNIFIED_SOURCES_TAB_SOURCES &&
                            org.skepsun.kototoro.sourcescore.SourceScoreFeature.isAvailable) {
                            { openDestination(SettingsDestination.SourcesSettings, null, false) }
                        } else null,
                        onSettingsClick = { openDestination(SettingsDestination.ExtensionSettings, null, false) },
                        reorderEnabled = !(loadingOrder || readyState == null || readyState.filters.query.isNotBlank()),
                        onReorderClick = {
                            loadingOrder = true
                            coroutineScope.launch {
                                try {
                                    sourceOrder = unifiedSourcesViewModel.loadSourceOrder()
                                } catch (e: kotlinx.coroutines.CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    Toast.makeText(this@SettingsActivity, e.localizedMessage, Toast.LENGTH_SHORT).show()
                                } finally {
                                    loadingOrder = false
                                }
                            }
                        },
                        modifier = modifier,
                    )
                }
                RenderComposeSection(
                    title = null,
                    titleContent = if (!unifiedSourcesSearchActive) {
                        {
                            UnifiedSourcesTopBarTabs(
                                pagerState = pagerState,
                                onTabClick = { tabIndex ->
                                    if (pagerState.currentPage == tabIndex) {
                                        tabReselectTrigger = tabIndex to System.currentTimeMillis()
                                    } else {
                                        coroutineScope.launch {
                                            pagerState.animateScrollToPage(tabIndex)
                                        }
                                    }
                                },
                                readyState = readyState,
                            )
                        }
                    } else null,
                    searchContent = if (unifiedSourcesSearchActive) {
                        {
                            UnifiedSourcesSearchTopBar(
                                readyState = readyState,
                                onNavigateUp = closeSearch,
                                onSearchQueryChange = unifiedSourcesViewModel::setSearchQuery,
                                onFilterClick = openFilter,
                            )
                        }
                    } else {
                        null
                    },
                    actions = { toolbarActions(Modifier) },
                ) {
                    UnifiedSourcesRoute(
                        searchActive = unifiedSourcesSearchActive,
                        onSearchActiveChange = ::updateUnifiedSourcesSearchActive,
                        activePanel = unifiedSourcesActivePanel,
                        onActivePanelChange = { unifiedSourcesActivePanel = it },
                        initialAddRepositoryKind = destination.initialRepositoryKind,
                        initialAddRepositoryUrl = destination.initialRepositoryUrl,
                        pagerState = pagerState,
                        tabReselectTrigger = tabReselectTrigger,
                        viewModel = unifiedSourcesViewModel,
                        onBrowseSource = { item -> router.openList(item.source, null, null) },
                        onOpenSourceSettings = { item -> router.openSourceSettings(item.source) },
                        onOpenRepositoryFile = ::openUnifiedSourcesRepositoryFilePicker,
                        onOpenLocalJarPicker = ::openUnifiedSourcesLocalJarPicker,
                        onStartInstall = { intent ->
                            runCatching { unifiedSourcesInstallLauncher.launch(intent) }
                                .onSuccess { unifiedSourcesViewModel.onInstallerOpened(intent, taskId) }
                                .onFailure {
                                    unifiedSourcesViewModel.onInstallerLaunchFailed(intent)
                                    Toast.makeText(this, it.message, Toast.LENGTH_SHORT).show()
                                }
                        },
                        onStartUninstall = { intent ->
                            runCatching { unifiedSourcesUninstallLauncher.launch(intent) }
                                .onFailure { Toast.makeText(this, it.message, Toast.LENGTH_SHORT).show() }
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }

    @Composable
    private fun RenderSettingsRootContent(modifier: Modifier = Modifier) {
        val searchResults by viewModel.content.collectAsStateWithLifecycle()
        val searchQuery by viewModel.queryText.collectAsStateWithLifecycle()
        val isSearchActive by viewModel.isSearchActive.collectAsStateWithLifecycle()
        val listState = rememberSaveable(saver = LazyListState.Saver) { LazyListState(0, 0) }
        val pureListState = rememberSaveable(saver = LazyListState.Saver) { LazyListState(0, 0) }
        SettingsTopBarScaffold(
            title = getString(R.string.settings),
            onNavigateUp = ::handleComposeNavigateUp,
            modifier = modifier,
            searchContent = if (isSearchActive) {
                {
                    SettingsSearchTopAppBar(
                        query = searchQuery,
                        onNavigateUp = viewModel::discardSearch,
                        onQueryChange = viewModel::onQueryChanged,
                    )
                }
            } else {
                null
            },
            actions = {
                SettingsSearchTopBarAction(
                    onStartSearch = {
                        // Leaving the search without picking a result must not reveal the previous one.
                        settingsSearchTarget = null
                        viewModel.startSearch()
                    },
                )
            },
        ) { innerPadding ->
            if (EditionProfile.isPure && !isSearchActive) {
                CompositionLocalProvider(
                    LocalSettingsSearchTarget provides settingsSearchTarget.takeIf {
                        settingsSearchDestination == SettingsDestination.Root
                    },
                ) {
                    PureSettingsTabContentInternal(
                        contentPadding = innerPadding,
                        appRouter = router,
                        settings = kototoroAppSettings,
                        listState = pureListState,
                        onOpenDestination = { destination ->
                            // Coming back must not scroll to the searched row again.
                            settingsSearchTarget = null
                            openDestination(destination, null, true)
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            } else {
                SettingsRootScreen(
                    sections = if (EditionProfile.isPure) {
                        emptyList()
                    } else {
                        buildSettingsRootSections(
                            context = this,
                            onOpenDestination = { composeDestination ->
                                openDestination(composeDestination, null, true)
                            },
                        )
                    },
                    searchQuery = searchQuery,
                    searchResults = searchResults,
                    onSearchResultClick = { item -> navigateToPreference(item) },
                    searchActive = isSearchActive,
                    listState = listState,
                    topInset = innerPadding.calculateTopPadding(),
                    applyHorizontalDisplayCutoutPadding = false,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }

    @Composable
    private fun RenderSettingsDialog() {
        val dialog = pendingSettingsDialog ?: return
        when (dialog) {
            is SettingsDialogState.Confirmation -> {
                SettingsAlertDialog(
                    title = stringResource(dialog.titleRes),
                    onDismissRequest = { dismissSettingsDialog(dialog) },
                    text = { Text(stringResource(dialog.messageRes)) },
                    confirmButton = {
                        SettingsDialogActionButton(
                            text = stringResource(dialog.confirmRes),
                            onClick = { confirmSettingsDialog(dialog) },
                        )
                    },
                    dismissButton = {
                        SettingsDialogActionButton(
                            text = stringResource(android.R.string.cancel),
                            onClick = { dismissSettingsDialog(dialog) },
                        )
                    },
                )
            }
            is SettingsDialogState.ModelPicker -> {
                SettingsAlertDialog(
                    title = stringResource(dialog.titleRes),
                    onDismissRequest = { dismissSettingsDialog(dialog) },
                    text = {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 360.dp),
                        ) {
                            itemsIndexed(dialog.models) { index, model ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .selectable(
                                            selected = dialog.selectedIndex == index,
                                            onClick = { selectModel(dialog, index) },
                                        )
                                        .padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    if (dialog.selectedIndex != null) {
                                        RadioButton(
                                            selected = dialog.selectedIndex == index,
                                            onClick = null,
                                        )
                                    }
                                    Text(
                                        text = model,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    )
                                }
                            }
                            }
                    },
                    confirmButton = {},
                    dismissButton = {
                        SettingsDialogActionButton(
                            text = stringResource(android.R.string.cancel),
                            onClick = { dismissSettingsDialog(dialog) },
                        )
                    },
                )
            }
            is SettingsDialogState.ProxyTestResult -> {
                org.skepsun.kototoro.core.ui.settings.ProxyTestResultDialog(
                    message = dialog.message,
                    onDismiss = { dismissSettingsDialog(dialog) },
                    renderDialog = { org.skepsun.kototoro.settings.compose.AndroidPreferenceDialog(it) },
                )
            }
        }
    }

    private fun showConfirmationDialog(
        titleRes: Int,
        messageRes: Int,
        confirmRes: Int,
        onConfirm: () -> Unit,
    ) {
        pendingSettingsDialog = SettingsDialogState.Confirmation(
            titleRes = titleRes,
            messageRes = messageRes,
            confirmRes = confirmRes,
            onConfirm = onConfirm,
        )
    }

    private fun dismissSettingsDialog(dialog: SettingsDialogState) {
        if (pendingSettingsDialog === dialog) {
            pendingSettingsDialog = null
        }
    }

    private fun confirmSettingsDialog(dialog: SettingsDialogState.Confirmation) {
        if (pendingSettingsDialog !== dialog) return
        pendingSettingsDialog = null
        dialog.onConfirm()
    }

    private fun selectModel(dialog: SettingsDialogState.ModelPicker, index: Int) {
        if (pendingSettingsDialog !== dialog) return
        val model = dialog.models.getOrNull(index).orEmpty()
        pendingSettingsDialog = null
        if (model.isNotBlank()) {
            dialog.onSelected(model)
        }
    }

    private fun bindDataCleanupObservers() {
        if (isDataCleanupObserversBound) return
        isDataCleanupObserversBound = true
        dataCleanupSettingsViewModel.onError.observeEvent(this, SnackbarErrorObserver(contentRoot))
        dataCleanupSettingsViewModel.onActionDone.observeEvent(this, ReversibleActionObserver(contentRoot))
        dataCleanupSettingsViewModel.onChaptersCleanedUp.observeEvent(this, ::onDataCleanupChaptersCleanedUp)
        dataCleanupSettingsViewModel.onStorageChanged.observeEvent(this) {
            storageAndNetworkSettingsViewModel.refreshStorageUsage()
        }
        dataCleanupSettingsViewModel.onLocalContentCleanedUp.observeEvent(this, ::onLocalContentCleanedUp)
    }

    private fun onDataCleanupChaptersCleanedUp(result: Pair<Int, Long>) {
        val text = if (result.first == 0 && result.second == 0L) {
            getString(R.string.no_chapters_deleted)
        } else {
            getString(
                R.string.chapters_deleted_pattern,
                resources.getQuantityStringSafe(R.plurals.chapters, result.first, result.first),
                FileSize.BYTES.format(this, result.second),
            )
        }
        showContentSnackbar(text)
    }

    private fun showContentSnackbar(text: CharSequence) {
        try {
            contentRoot.makeSnackbar(text, Snackbar.LENGTH_SHORT).show()
        } catch (_: RuntimeException) {
            Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
        }
    }

    private fun confirmClearSearchHistory() {
        showConfirmationDialog(
            titleRes = R.string.clear_search_history,
            messageRes = R.string.text_clear_search_history_prompt,
            confirmRes = R.string.clear,
            onConfirm = dataCleanupSettingsViewModel::clearSearchHistory,
        )
    }

    private fun confirmClearCookies() {
        showConfirmationDialog(
            titleRes = R.string.clear_cookies,
            messageRes = R.string.text_clear_cookies_prompt,
            confirmRes = R.string.clear,
            onConfirm = dataCleanupSettingsViewModel::clearCookies,
        )
    }

    private fun confirmCleanupChapters() {
        showConfirmationDialog(
            titleRes = R.string.delete_read_chapters,
            messageRes = R.string.delete_read_chapters_prompt,
            confirmRes = R.string.delete,
            onConfirm = dataCleanupSettingsViewModel::cleanupChapters,
        )
    }

    private fun onLocalContentCleanedUp(result: DataCleanupSettingsViewModel.LocalContentCleanupResult) {
        val labelRes = when (result.kind) {
            org.skepsun.kototoro.local.data.StorageContentKind.MANGA -> R.string.local_manga_storage
            org.skepsun.kototoro.local.data.StorageContentKind.NOVEL -> R.string.local_novel_storage
            org.skepsun.kototoro.local.data.StorageContentKind.VIDEO -> R.string.local_video_storage
        }
        val text = if (result.removedCount == 0 && result.bytesFreed == 0L) {
            getString(R.string.no_local_content_deleted)
        } else {
            getString(
                R.string.local_content_deleted_pattern,
                getString(labelRes),
                resources.getQuantityStringSafe(R.plurals.items, result.removedCount, result.removedCount),
                FileSize.BYTES.format(this, result.bytesFreed),
            )
        }
        showContentSnackbar(text)
    }

    private fun confirmClearLocalManga() {
        showConfirmationDialog(
            titleRes = R.string.clear_local_manga_storage,
            messageRes = R.string.clear_local_manga_storage_prompt,
            confirmRes = R.string.clear,
            onConfirm = dataCleanupSettingsViewModel::clearLocalMangaContent,
        )
    }

    private fun confirmClearLocalNovels() {
        showConfirmationDialog(
            titleRes = R.string.clear_local_novel_storage,
            messageRes = R.string.clear_local_novel_storage_prompt,
            confirmRes = R.string.clear,
            onConfirm = dataCleanupSettingsViewModel::clearLocalNovelContent,
        )
    }

    private fun confirmClearLocalVideos() {
        showConfirmationDialog(
            titleRes = R.string.clear_local_video_storage,
            messageRes = R.string.clear_local_video_storage_prompt,
            confirmRes = R.string.clear,
            onConfirm = dataCleanupSettingsViewModel::clearLocalVideoContent,
        )
    }

    private fun fetchAndPickTranslationApiModel() {
        translationApiFetchModelsJob?.cancel()
        translationApiFetchModelsJob = lifecycleScope.launch {
            try {
                val providerId = kototoroAppSettings.readerTranslationApiProviderPreset
                val endpoint = TranslationApiProviderCatalog.resolveChatEndpoint(
                    providerId,
                    kototoroAppSettings.readerTranslationApiEndpoint,
                )
                if (endpoint.isBlank()) {
                    Toast.makeText(this@SettingsActivity, R.string.reader_translation_api_endpoint_missing, Toast.LENGTH_SHORT).show()
                    return@launch
                }
                val modelsUrl = TranslationApiSettingsSupport.buildModelsUrl(endpoint, providerId)
                val key = kototoroAppSettings.readerTranslationApiKey.trim()
                val models = withContext(Dispatchers.IO) {
                    val requestBuilder = Request.Builder().get().url(modelsUrl)
                    TranslationApiProviderCatalog.applyAuthentication(requestBuilder, providerId, key)
                    TranslationApiRetry.executeWithRetry(okHttpClient, requestBuilder.build()).use { response ->
                        if (!response.isSuccessful) return@withContext emptyList<String>()
                        TranslationApiSettingsSupport.parseModelIds(response.body?.string().orEmpty())
                    }
                }
                if (models.isEmpty()) {
                    Toast.makeText(this@SettingsActivity, R.string.reader_translation_api_models_fetch_failed, Toast.LENGTH_SHORT).show()
                    return@launch
                }
                showTranslationApiModelPicker(models)
            } catch (_: Throwable) {
                Toast.makeText(this@SettingsActivity, R.string.reader_translation_api_models_fetch_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showTranslationApiModelPicker(models: List<String>) {
        val current = kototoroAppSettings.readerTranslationApiModel.trim()
        val selected = models.indexOf(current).coerceAtLeast(0)
        pendingSettingsDialog = SettingsDialogState.ModelPicker(
            titleRes = R.string.reader_translation_api_models_pick_title,
            models = models,
            selectedIndex = selected,
            onSelected = { chosen ->
                PreferenceManager.getDefaultSharedPreferences(this).edit {
                    putString(AppSettings.KEY_READER_TRANSLATION_API_MODEL, chosen)
                }
            },
        )
    }

    private fun handleComposeNavigateUp() {
        val currentDestination = composeDestination ?: return
        val previousDestination = composeNavigationStack.lastOrNull()
        if (currentDestination == SettingsDestination.Root) {
            if (viewModel.isSearching) {
                // Back closes the search first; leaving settings takes a second press.
                viewModel.discardSearch()
                return
            }
            finishFromComposeDestination(currentDestination)
            return
        }
        if (shouldKeepComposeHistory() && previousDestination != null) {
            onLeavingComposeDestination(currentDestination)
            composeNavigationStack.removeLast()
            openComposeDestination(
                destination = previousDestination,
                shouldRestoreFragment = false,
                pushCurrentToStack = false,
            )
            return
        }
        if (isMasterDetails && !PureSettingsPolicy.returnsToCaller(currentDestination)) {
            onLeavingComposeDestination(currentDestination)
            openComposeDestination(
                destination = SettingsDestination.Root,
                shouldRestoreFragment = false,
                pushCurrentToStack = false,
            )
            return
        }
        finishFromComposeDestination(currentDestination)
    }

    private fun onLeavingComposeDestination(destination: SettingsDestination) {
        if (destination == SettingsDestination.TtsSettings) {
            ttsSettingsCoordinator?.stop()
            ttsSettingsCoordinator = null
        }
    }

    private fun finishFromComposeDestination(destination: SettingsDestination) {
        onLeavingComposeDestination(destination)
        composeBackCallback.isEnabled = false
        finishAfterTransition()
    }

    private fun openUnifiedSourcesRepositoryFilePicker(kind: UnifiedSourceKind, enableImportedSources: Boolean) {
        pendingUnifiedSourcesFileImportKind = kind
        pendingUnifiedSourcesFileImportEnabled = enableImportedSources
        openUnifiedSourcesRepositoryFile.launch(
            arrayOf(
                "application/json",
                "text/plain",
                "application/javascript",
                "text/javascript",
                "*/*",
            ),
        )
    }

    private fun openUnifiedSourcesLocalJarPicker() {
        openUnifiedSourcesLocalJar.launch(
            arrayOf(
                "application/java-archive",
                "application/zip",
                "*/*",
            ),
        )
    }

    private fun persistReadPermission(uri: Uri) {
        runCatching {
            contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        }
    }

    private fun resolveInitialUnifiedSourcesDestination(intent: Intent?): SettingsDestination.UnifiedSources? {
        if (intent == null) {
            return null
        }
        if (intent.action == AppRouter.ACTION_MANAGE_SOURCES) {
            return SettingsDestination.UnifiedSources(
                initialRepositoryKind = intent.getStringExtra(EXTRA_UNIFIED_SOURCES_KIND)
                    ?.let { runCatching { enumValueOf<UnifiedSourceKind>(it) }.getOrNull() },
                initialRepositoryUrl = intent.getStringExtra(EXTRA_UNIFIED_SOURCES_URL),
            )
        }
        if (intent.action == Intent.ACTION_VIEW && intent.data?.host == HOST_ADD_REPO) {
            return SettingsDestination.UnifiedSources(
                initialRepositoryKind = when (intent.data?.scheme) {
                    "aniyomi", "anikku" -> UnifiedSourceKind.ANIYOMI
                    else -> UnifiedSourceKind.MIHON
                },
                initialRepositoryUrl = intent.data?.getQueryParameter("url"),
            )
        }
        return null
    }

    private fun refreshSuggestionsTags() {
        suggestionsExcludeTagsFlow.value =
            kototoroAppSettings.prefs.getString(AppSettings.KEY_SUGGESTIONS_EXCLUDE_TAGS, "") ?: ""
        suggestionsPreferredTagsFlow.value =
            kototoroAppSettings.prefs.getString(AppSettings.KEY_SUGGESTIONS_PREFERRED_TAGS, "") ?: ""
    }

    private fun clearSuperResolutionCache() {
        lifecycleScope.launch(Dispatchers.IO) {
            val srCacheDir = java.io.File(cacheDir, "sr_cache")
            var deletedCount = 0
            if (srCacheDir.exists() && srCacheDir.isDirectory) {
                srCacheDir.listFiles()?.forEach { file ->
                    if (file.delete()) {
                        deletedCount++
                    }
                }
            }
            withContext(Dispatchers.Main) {
                Toast.makeText(
                    this@SettingsActivity,
                    getString(R.string.reader_super_resolution_cache_cleared) + " ($deletedCount files)",
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    private fun openDiscordSignIn() {
        startActivity(Intent(this, DiscordAuthActivity::class.java))
    }

    private fun logoutDiscord() {
        kototoroAppSettings.discordToken = null
        kototoroAppSettings.discordRefreshToken = null
        kototoroAppSettings.discordCodeVerifier = null
    }

    private fun onDownloadsPagesDirectoryPicked(uri: Uri) {
        storageManager.takePermissions(uri)
        val doc = DocumentFile.fromTreeUri(this, uri)?.takeIf { it.canWrite() }
        kototoroAppSettings.setPagesSaveDir(doc?.uri)
        downloadsStorageTick.update { it + 1 }
    }

    private fun openTrackerNotificationsSettings(onUnsupported: () -> Unit) {
        when {
            android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O -> {
                val intent = Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, packageName)
                if (!startSettingsActivitySafe(intent)) {
                    onUnsupported()
                }
            }
            !trackerNotificationHelper.getAreNotificationsEnabled() -> {
                val intent = Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                    .setData(android.net.Uri.fromParts("package", packageName, null))
                if (!startSettingsActivitySafe(intent)) {
                    onUnsupported()
                }
            }
            else -> {
                openDestination(SettingsDestination.NotificationSettings, null, false)
            }
        }
    }

    private fun openTrackerWarning(onUnsupported: () -> Unit) {
        val intent = Intent(Intent.ACTION_VIEW, "https://dontkillmyapp.com/".toUri())
        if (!startSettingsActivitySafe(intent)) {
            onUnsupported()
        }
    }

    private fun startTrackerIgnoreDozeActivity(): Boolean {
        return startIgnoreDozeActivity(this, ignoreTrackerDozeLauncher)
    }

    private fun updateDownloadsConstraints() {
        lifecycleScope.launch {
            runCatching {
                when (kototoroAppSettings.allowDownloadOnMeteredNetwork) {
                    org.skepsun.kototoro.core.prefs.TriStateOption.ENABLED -> downloadsScheduler.updateConstraints(true)
                    org.skepsun.kototoro.core.prefs.TriStateOption.ASK -> Unit
                    org.skepsun.kototoro.core.prefs.TriStateOption.DISABLED -> downloadsScheduler.updateConstraints(false)
                }
            }.onFailure {
                it.printStackTrace()
            }
        }
    }

    private fun startDownloadsIgnoreDozeActivity(): Boolean {
        return startIgnoreDozeActivity(this, ignoreDownloadsDozeLauncher)
    }

    private fun testProxyConnection() {
        if (kototoroAppSettings.proxyType != Proxy.Type.DIRECT &&
            LocalNetworkPermissionHelper.needsPermissionForHost(this, kototoroAppSettings.proxyAddress)
        ) {
            pendingLocalNetworkPermissionAction = ::runProxyConnectionTest
            localNetworkPermissionLauncher.launch(LocalNetworkPermissionHelper.PERMISSION)
            return
        }
        runProxyConnectionTest()
    }

    private fun runProxyConnectionTest() {
        proxyTestJob?.cancel()
        proxyTestJob = lifecycleScope.launch {
            proxyTestSummaryFlow.value = getString(R.string.loading_)
            proxyIsTestRunningFlow.value = true
            try {
                withContext(Dispatchers.Default) {
                    val request = Request.Builder()
                        .get()
                        .url("http://neverssl.com")
                        .cacheControl(CacheControl.FORCE_NETWORK)
                        .build()
                    okHttpClient.newCall(request).await().use { response ->
                        check(response.isSuccessful) { response.message }
                    }
                }
                showProxyTestResult(null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                e.printStackTraceDebug()
                showProxyTestResult(e)
            } finally {
                proxyIsTestRunningFlow.value = false
                proxyTestSummaryFlow.value = null
            }
        }
    }

    private fun showProxyTestResult(error: Throwable?) {
        pendingSettingsDialog = SettingsDialogState.ProxyTestResult(
            message = error?.getDisplayMessage(resources) ?: getString(R.string.connection_ok),
        )
    }

    private fun openAboutLink(key: String): Boolean {
        val urlRes = when (key) {
            org.skepsun.kototoro.core.prefs.AppSettings.KEY_LINK_WEBLATE -> R.string.url_weblate
            org.skepsun.kototoro.core.prefs.AppSettings.KEY_LINK_GITHUB -> R.string.url_github
            org.skepsun.kototoro.core.prefs.AppSettings.KEY_LINK_DONATE -> R.string.url_donate
            org.skepsun.kototoro.core.prefs.AppSettings.KEY_LINK_AFDIAN -> R.string.url_afdian
            org.skepsun.kototoro.core.prefs.AppSettings.KEY_LINK_MANUAL -> R.string.url_user_manual
            org.skepsun.kototoro.core.prefs.AppSettings.KEY_LINK_DISCORD -> R.string.url_discord
            else -> return false
        }
        val title = when (key) {
            org.skepsun.kototoro.core.prefs.AppSettings.KEY_LINK_WEBLATE -> getString(R.string.about_app_translation_summary)
            org.skepsun.kototoro.core.prefs.AppSettings.KEY_LINK_GITHUB -> getString(R.string.source_code)
            org.skepsun.kototoro.core.prefs.AppSettings.KEY_LINK_DONATE -> getString(R.string.about_donate)
            org.skepsun.kototoro.core.prefs.AppSettings.KEY_LINK_AFDIAN -> getString(R.string.about_donate_afdian)
            org.skepsun.kototoro.core.prefs.AppSettings.KEY_LINK_MANUAL -> getString(R.string.user_manual)
            org.skepsun.kototoro.core.prefs.AppSettings.KEY_LINK_DISCORD -> getString(R.string.about_discord)
            else -> null
        }
        return if (router.openExternalBrowser(getString(urlRes), title)) {
            true
        } else {
            Toast.makeText(this, R.string.operation_not_supported, Toast.LENGTH_SHORT).show()
            false
        }
    }

    private fun startSettingsActivitySafe(intent: Intent): Boolean {
        return runCatching {
            startActivity(intent)
        }.isSuccess
    }

    companion object {

        private const val HOST_ABOUT = "about"
        private const val HOST_ADD_REPO = "add-repo"
        const val EXTRA_USE_HORIZONTAL_ROUTE_TRANSITION = "use_horizontal_route_transition"
        const val ARG_PREF_KEY = "pref_key"
        private const val EXTRA_SETTINGS_DESTINATION = "extra_settings_destination"
        private const val EXTRA_UNIFIED_SOURCES_KIND = "extra_unified_sources_kind"
        private const val EXTRA_UNIFIED_SOURCES_URL = "extra_unified_sources_url"
        private const val STATE_COMPOSE_DESTINATION = "compose_destination"
        private const val STATE_SOURCE_SETTINGS_SOURCE = "source_settings_source"
        private const val STATE_UNIFIED_SOURCES_KIND = "unified_sources_kind"
        private const val STATE_UNIFIED_SOURCES_URL = "unified_sources_url"
        private const val STATE_PENDING_UNIFIED_IMPORT_KIND = "pending_unified_import_kind"
        private const val STATE_PENDING_UNIFIED_IMPORT_ENABLED = "pending_unified_import_enabled"
        private const val COMPOSE_DESTINATION_ROOT = "root"
        private const val COMPOSE_DESTINATION_APPEARANCE_SETTINGS = "appearance_settings"
        private const val COMPOSE_DESTINATION_APPEARANCE_LIST_SETTINGS = "appearance_list_settings"
        private const val COMPOSE_DESTINATION_APPEARANCE_DETAILS_SETTINGS = "appearance_details_settings"
        private const val COMPOSE_DESTINATION_APPEARANCE_HOME_SETTINGS = "appearance_home_settings"
        private const val COMPOSE_DESTINATION_APPEARANCE_INTERFACE_SETTINGS = "appearance_interface_settings"
        private const val COMPOSE_DESTINATION_APPEARANCE_GLASS_SETTINGS = "appearance_glass_settings"
        private const val COMPOSE_DESTINATION_APPEARANCE_IMMERSIVE_SETTINGS = "appearance_immersive_settings"
        private const val COMPOSE_DESTINATION_APPEARANCE_BADGES_SETTINGS = "appearance_badges_settings"
        private const val COMPOSE_DESTINATION_APPEARANCE_SEARCH_FILTERS_SETTINGS = "appearance_search_filters_settings"
        private const val COMPOSE_DESTINATION_APPEARANCE_NAVIGATION_SETTINGS = "appearance_navigation_settings"
        private const val COMPOSE_DESTINATION_PANORAMA_SETTINGS = "panorama_settings"
        private const val COMPOSE_DESTINATION_USERS_SETTINGS = "users_settings"
        private const val COMPOSE_DESTINATION_SPACES_SETTINGS = "spaces_settings"
        private const val COMPOSE_DESTINATION_AI_SETTINGS = "ai_settings"
        private const val COMPOSE_DESTINATION_OCR_MODELS_SETTINGS = "ocr_models_settings"
        private const val COMPOSE_DESTINATION_AI_IMAGE_ENHANCEMENT_SETTINGS = "ai_image_enhancement_settings"
        private const val COMPOSE_DESTINATION_AI_VIDEO_ENHANCEMENT_SETTINGS = "ai_video_enhancement_settings"
        private const val COMPOSE_DESTINATION_TTS_SETTINGS = "tts_settings"
        private const val COMPOSE_DESTINATION_PLAYBACK_SETTINGS = "playback_settings"
        private const val COMPOSE_DESTINATION_READER_SETTINGS = "reader_settings"
        private const val COMPOSE_DESTINATION_REPLACE_RULES_SETTINGS = "replace_rules_settings"
        private const val COMPOSE_DESTINATION_SOURCES_SETTINGS = "sources_settings"
        private const val COMPOSE_DESTINATION_EXTENSION_SETTINGS = "extension_settings"
        private const val COMPOSE_DESTINATION_SUGGESTIONS_SETTINGS = "suggestions_settings"
        private const val COMPOSE_DESTINATION_SYNC_SETTINGS = "sync_settings"
        private const val COMPOSE_DESTINATION_BACKUPS_SETTINGS = "backups_settings"
        private const val COMPOSE_DESTINATION_TRANSLATION_SETTINGS = "translation_settings"
        private const val COMPOSE_DESTINATION_TRANSLATION_API_SETTINGS = "translation_api_settings"
        private const val COMPOSE_DESTINATION_STORAGE_AND_NETWORK_SETTINGS = "storage_and_network_settings"
        private const val COMPOSE_DESTINATION_CACHE_LIMITS_SETTINGS = "cache_limits_settings"
        private const val COMPOSE_DESTINATION_DATA_CLEANUP_SETTINGS = "data_cleanup_settings"
        private const val COMPOSE_DESTINATION_DOWNLOADS_SETTINGS = "downloads_settings"
        private const val COMPOSE_DESTINATION_TRACKER_SETTINGS = "tracker_settings"
        private const val COMPOSE_DESTINATION_NOTIFICATION_SETTINGS = "notification_settings"
        private const val COMPOSE_DESTINATION_SERVICES_SETTINGS = "services_settings"
        private const val COMPOSE_DESTINATION_DISCORD_SETTINGS = "discord_settings"
        private const val COMPOSE_DESTINATION_PROXY_SETTINGS = "proxy_settings"
        private const val COMPOSE_DESTINATION_NAV_CONFIG_SETTINGS = "nav_config_settings"
        private const val COMPOSE_DESTINATION_CHANGELOG_SETTINGS = "changelog_settings"
        private const val COMPOSE_DESTINATION_ABOUT_SETTINGS = "about_settings"
        private const val COMPOSE_DESTINATION_SOURCE_SETTINGS = "source_settings"
        private const val COMPOSE_DESTINATION_UNIFIED_SOURCES = "unified_sources"

        fun newDestinationIntent(
            context: Context,
            destination: SettingsDestination,
        ): Intent {
            return when (destination) {
                is SettingsDestination.UnifiedSources -> newUnifiedSourcesIntent(
                    context = context,
                    initialRepositoryKind = destination.initialRepositoryKind,
                    initialRepositoryUrl = destination.initialRepositoryUrl,
                )
                is SettingsDestination.SourceSettings -> Intent(context, SettingsActivity::class.java)
                    .setAction(AppRouter.ACTION_SOURCE)
                    .putExtra(AppRouter.KEY_SOURCE, destination.sourceName)
                else -> Intent(context, SettingsActivity::class.java)
                    .putExtra(EXTRA_SETTINGS_DESTINATION, encodeSimpleComposeDestination(destination))
                    .putExtra(EXTRA_USE_HORIZONTAL_ROUTE_TRANSITION, true)
            }
        }

        private fun encodeSimpleComposeDestination(destination: SettingsDestination): String = when (destination) {
            SettingsDestination.Root -> COMPOSE_DESTINATION_ROOT
            SettingsDestination.UsersSettings -> COMPOSE_DESTINATION_USERS_SETTINGS
            SettingsDestination.SyncSettings -> COMPOSE_DESTINATION_SYNC_SETTINGS
            SettingsDestination.BackupsSettings -> COMPOSE_DESTINATION_BACKUPS_SETTINGS
            SettingsDestination.DataCleanupSettings -> COMPOSE_DESTINATION_DATA_CLEANUP_SETTINGS
            SettingsDestination.DownloadsSettings -> COMPOSE_DESTINATION_DOWNLOADS_SETTINGS
            SettingsDestination.ChangelogSettings -> COMPOSE_DESTINATION_CHANGELOG_SETTINGS
            SettingsDestination.AboutSettings -> COMPOSE_DESTINATION_ABOUT_SETTINGS
            else -> COMPOSE_DESTINATION_ROOT
        }

        private fun decodeSimpleComposeDestination(encoded: String): SettingsDestination? = when (encoded) {
            COMPOSE_DESTINATION_ROOT -> SettingsDestination.Root
            COMPOSE_DESTINATION_USERS_SETTINGS -> SettingsDestination.UsersSettings
            COMPOSE_DESTINATION_SYNC_SETTINGS -> SettingsDestination.SyncSettings
            COMPOSE_DESTINATION_BACKUPS_SETTINGS -> SettingsDestination.BackupsSettings
            COMPOSE_DESTINATION_DATA_CLEANUP_SETTINGS -> SettingsDestination.DataCleanupSettings
            COMPOSE_DESTINATION_DOWNLOADS_SETTINGS -> SettingsDestination.DownloadsSettings
            COMPOSE_DESTINATION_CHANGELOG_SETTINGS -> SettingsDestination.ChangelogSettings
            COMPOSE_DESTINATION_ABOUT_SETTINGS -> SettingsDestination.AboutSettings
            else -> null
        }

        fun newUnifiedSourcesIntent(
            context: Context,
            initialRepositoryKind: UnifiedSourceKind? = null,
            initialRepositoryUrl: String? = null,
        ): Intent {
            return Intent(context, SettingsActivity::class.java)
                .setAction(AppRouter.ACTION_MANAGE_SOURCES)
                .apply {
                    if (initialRepositoryKind != null) {
                        putExtra(EXTRA_UNIFIED_SOURCES_KIND, initialRepositoryKind.name)
                    }
                    if (initialRepositoryUrl != null) {
                        putExtra(EXTRA_UNIFIED_SOURCES_URL, initialRepositoryUrl)
                    }
                }
        }
    }

    private fun applyCloseRouteTransitionIfNeeded() {
        if (hasAppliedCloseRouteTransition) {
            return
        }
        if (!intent.getBooleanExtra(EXTRA_USE_HORIZONTAL_ROUTE_TRANSITION, false)) {
            return
        }
        hasAppliedCloseRouteTransition = true
        applyHorizontalRouteCloseTransition()
    }

    private fun Bundle.toComposeDestination(): SettingsDestination? {
        return when (getString(STATE_COMPOSE_DESTINATION)) {
            COMPOSE_DESTINATION_ROOT -> SettingsDestination.Root
            COMPOSE_DESTINATION_APPEARANCE_SETTINGS -> SettingsDestination.AppearanceSettings
            COMPOSE_DESTINATION_APPEARANCE_LIST_SETTINGS -> SettingsDestination.AppearanceListSettings
            COMPOSE_DESTINATION_APPEARANCE_DETAILS_SETTINGS -> SettingsDestination.AppearanceDetailsSettings
            COMPOSE_DESTINATION_APPEARANCE_HOME_SETTINGS -> SettingsDestination.AppearanceHomeSettings
            COMPOSE_DESTINATION_APPEARANCE_INTERFACE_SETTINGS -> SettingsDestination.AppearanceInterfaceSettings
            COMPOSE_DESTINATION_APPEARANCE_GLASS_SETTINGS -> SettingsDestination.AppearanceGlassSettings
            COMPOSE_DESTINATION_APPEARANCE_IMMERSIVE_SETTINGS -> SettingsDestination.AppearanceImmersiveSettings
            COMPOSE_DESTINATION_APPEARANCE_BADGES_SETTINGS -> SettingsDestination.AppearanceBadgesSettings
            COMPOSE_DESTINATION_APPEARANCE_SEARCH_FILTERS_SETTINGS ->
                SettingsDestination.AppearanceSearchFiltersSettings
            COMPOSE_DESTINATION_APPEARANCE_NAVIGATION_SETTINGS ->
                SettingsDestination.AppearanceNavigationSettings
            COMPOSE_DESTINATION_PANORAMA_SETTINGS -> SettingsDestination.PanoramaSettings
            COMPOSE_DESTINATION_USERS_SETTINGS -> SettingsDestination.UsersSettings
            COMPOSE_DESTINATION_SPACES_SETTINGS -> SettingsDestination.SpacesSettings
            COMPOSE_DESTINATION_AI_SETTINGS -> SettingsDestination.AISettings
            COMPOSE_DESTINATION_OCR_MODELS_SETTINGS -> SettingsDestination.OcrModelsSettings
            COMPOSE_DESTINATION_AI_IMAGE_ENHANCEMENT_SETTINGS -> SettingsDestination.AiImageEnhancementSettings
            COMPOSE_DESTINATION_AI_VIDEO_ENHANCEMENT_SETTINGS -> SettingsDestination.AiVideoEnhancementSettings
            COMPOSE_DESTINATION_TTS_SETTINGS -> SettingsDestination.TtsSettings
            COMPOSE_DESTINATION_PLAYBACK_SETTINGS -> SettingsDestination.PlaybackSettings
            COMPOSE_DESTINATION_READER_SETTINGS -> SettingsDestination.ReaderSettings
            COMPOSE_DESTINATION_REPLACE_RULES_SETTINGS -> SettingsDestination.ReplaceRulesSettings
            COMPOSE_DESTINATION_SOURCES_SETTINGS -> SettingsDestination.SourcesSettings
            COMPOSE_DESTINATION_EXTENSION_SETTINGS -> SettingsDestination.ExtensionSettings
            COMPOSE_DESTINATION_SUGGESTIONS_SETTINGS -> SettingsDestination.SuggestionsSettings
            COMPOSE_DESTINATION_SYNC_SETTINGS -> SettingsDestination.SyncSettings
            COMPOSE_DESTINATION_BACKUPS_SETTINGS -> SettingsDestination.BackupsSettings
            COMPOSE_DESTINATION_TRANSLATION_SETTINGS -> SettingsDestination.TranslationSettings
            COMPOSE_DESTINATION_TRANSLATION_API_SETTINGS -> SettingsDestination.TranslationApiSettings
            COMPOSE_DESTINATION_STORAGE_AND_NETWORK_SETTINGS -> SettingsDestination.StorageAndNetworkSettings
            COMPOSE_DESTINATION_CACHE_LIMITS_SETTINGS -> SettingsDestination.CacheLimitsSettings
            COMPOSE_DESTINATION_DATA_CLEANUP_SETTINGS -> SettingsDestination.DataCleanupSettings
            COMPOSE_DESTINATION_DOWNLOADS_SETTINGS -> SettingsDestination.DownloadsSettings
            COMPOSE_DESTINATION_TRACKER_SETTINGS -> SettingsDestination.TrackerSettings
            COMPOSE_DESTINATION_NOTIFICATION_SETTINGS -> SettingsDestination.NotificationSettings
            COMPOSE_DESTINATION_SERVICES_SETTINGS -> SettingsDestination.ServicesSettings
            COMPOSE_DESTINATION_DISCORD_SETTINGS -> SettingsDestination.DiscordSettings
            COMPOSE_DESTINATION_PROXY_SETTINGS -> SettingsDestination.ProxySettings
            COMPOSE_DESTINATION_NAV_CONFIG_SETTINGS -> SettingsDestination.NavConfigSettings
            COMPOSE_DESTINATION_CHANGELOG_SETTINGS -> SettingsDestination.ChangelogSettings
            COMPOSE_DESTINATION_ABOUT_SETTINGS -> SettingsDestination.AboutSettings
            COMPOSE_DESTINATION_SOURCE_SETTINGS -> getString(STATE_SOURCE_SETTINGS_SOURCE)
                ?.takeIf { it.isNotBlank() }
                ?.let(SettingsDestination::SourceSettings)
            COMPOSE_DESTINATION_UNIFIED_SOURCES -> SettingsDestination.UnifiedSources(
                initialRepositoryKind = getString(STATE_UNIFIED_SOURCES_KIND)
                    ?.let { runCatching { enumValueOf<UnifiedSourceKind>(it) }.getOrNull() },
                initialRepositoryUrl = getString(STATE_UNIFIED_SOURCES_URL),
            )
            else -> null
        }
    }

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

    private fun adjustLayoutForFoldableState() {
        // 设置页不改变屏幕方向，仅保持默认方向
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED

        // 仅在折叠屏展开且窗口满足双栏宽度时重建，避免分屏窄窗口反复重建
        setLegacyTopBarVisible(false)
    }
}

internal fun resolveSourceSettingsTitle(routeTitle: String?, resolvedTitle: String): String {
    return routeTitle?.trim()?.takeIf { it.isNotEmpty() } ?: resolvedTitle
}
