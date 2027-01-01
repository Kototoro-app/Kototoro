package org.skepsun.kototoro.settings.sources.unified

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.settings.sources.groups.SourceGroupsDialog
import org.skepsun.kototoro.core.nav.router
import org.skepsun.kototoro.core.ui.BaseComposeActivity
import org.skepsun.kototoro.settings.compose.SettingsSectionScaffold

@AndroidEntryPoint
class UnifiedSourcesActivity : BaseComposeActivity() {

    private val viewModel by viewModels<UnifiedSourcesViewModel>()
    private var pendingFileImportKind: UnifiedSourceKind? = null
    private var pendingFileImportEnabled = true
    private var activeDeepLink: UnifiedSourcesDeepLink? = null

    private val openRepositoryFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        val kind = pendingFileImportKind ?: return@registerForActivityResult
        pendingFileImportKind = null
        persistReadPermission(uri)
        viewModel.addRepositoryFromFile(kind, uri, pendingFileImportEnabled)
    }

    private val openLocalJar = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        persistReadPermission(uri)
        viewModel.importLocalJar(uri)
    }

    private val installLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        viewModel.onInstallerActivityReturned(taskId)
    }

    private val uninstallLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        viewModel.onUninstallActivityResult()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val addRepoResolution = intent.resolveAddRepoDeepLink()
        val initialKind: UnifiedSourceKind?
        val initialUrl: String?
        when (addRepoResolution) {
            is UnifiedAddRepoDeepLinkResolution.Accepted -> {
                initialKind = addRepoResolution.kind
                initialUrl = addRepoResolution.url
            }
            is UnifiedAddRepoDeepLinkResolution.Rejected -> {
                initialKind = null
                initialUrl = null
                if (savedInstanceState == null) {
                    Toast.makeText(
                        this,
                        R.string.pure_unsupported_repository_deep_link,
                        Toast.LENGTH_LONG,
                    ).show()
                }
            }
            UnifiedAddRepoDeepLinkResolution.None -> {
                initialKind = null
                initialUrl = null
            }
        }
        val deepLink = resolveDeepLink(intent, savedInstanceState)
        activeDeepLink = deepLink
        // T5.2: apply the deep link (parsed from the intent Uri and/or extras; restored from
        // saved state on process recreation so the target tab / filter survives a kill).
        viewModel.applyDeepLink(deepLink)
        setComposeContent {
            UnifiedSourcesContent(
                initialAddRepositoryKind = initialKind,
                initialAddRepositoryUrl = initialUrl,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        // Persist the resolved deep link under the parser's extra keys so a recreated
        // `onCreate(savedInstanceState != null)` can re-apply it (T5.2 process restoration).
        activeDeepLink?.let { link ->
            link.initialTab?.let { outState.putString(EXTRA_INITIAL_TAB, it) }
            link.packageFilter?.let { outState.putString(EXTRA_PACKAGE_FILTER, it) }
            link.sourceKey?.let { outState.putString(EXTRA_SOURCE_KEY, it) }
        }
    }

    /**
     * Resolves the [UnifiedSourcesDeepLink] for this launch: on process recreation the saved
     * state Bundle (written by [onSaveInstanceState]) wins; otherwise the intent's Uri query
     * parameters and extras are merged with Uri taking precedence (see
     * [UnifiedSourcesDeepLinkParser.merge]).
     */
    private fun resolveDeepLink(intent: Intent, savedInstanceState: Bundle?): UnifiedSourcesDeepLink {
        val restored = savedInstanceState?.let(UnifiedSourcesDeepLinkParser::fromExtras)
        if (restored != null && restored != UnifiedSourcesDeepLink()) {
            return restored
        }
        val uriLink = intent.data?.let(UnifiedSourcesDeepLinkParser::fromUri) ?: UnifiedSourcesDeepLink()
        val extrasLink = UnifiedSourcesDeepLinkParser.fromExtras(intent.extras)
        return UnifiedSourcesDeepLinkParser.merge(uriLink, extrasLink)
    }

    @Composable
    fun UnifiedSourcesContent(
        initialAddRepositoryKind: UnifiedSourceKind? = null,
        initialAddRepositoryUrl: String? = null,
        modifier: Modifier = Modifier,
    ) {
        var searchActive by rememberSaveable { mutableStateOf(false) }
        var activePanel by rememberSaveable { mutableStateOf<UnifiedToolbarFilterPanel?>(null) }
        val state by viewModel.uiState.collectAsStateWithLifecycle()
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
                onSave = viewModel::saveSourceOrder,
            )
        }
        if (showSourceGroups) {
            SourceGroupsDialog(
                onDismissRequest = { showSourceGroups = false },
                onApplied = viewModel::refreshPackagesAfterGroupApply,
            )
        }
        var tabReselectTrigger by remember { mutableStateOf<Pair<Int, Long>?>(null) }
        val closeSearch = {
            searchActive = false
            viewModel.setSearchQuery("")
        }
        val openFilter = {
            activePanel = UnifiedToolbarFilterPanel.FILTER
        }

        SettingsSectionScaffold(
            title = if (searchActive) null else stringResource(R.string.extension_management),
            titleContent = if (!searchActive) {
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
            } else {
                null
            },
            onNavigateUp = ::finish,
            searchContent = if (searchActive) {
                {
                    UnifiedSourcesSearchTopBar(
                        readyState = readyState,
                        onNavigateUp = closeSearch,
                        onSearchQueryChange = viewModel::setSearchQuery,
                        onFilterClick = openFilter,
                    )
                }
            } else {
                null
            },
            actions = {
                UnifiedSourcesActionCapsule(
                    readyState = readyState,
                    onSearchClick = { searchActive = true },
                    onFilterClick = openFilter,
                    onGroupsClick = { showSourceGroups = true },
                    onSourcePreferencesClick = if (pagerState.currentPage == UNIFIED_SOURCES_TAB_SOURCES &&
                        org.skepsun.kototoro.sourcescore.SourceScoreFeature.isAvailable) {
                        { startActivity(org.skepsun.kototoro.core.nav.AppRouter.sourcesSettingsIntent(this@UnifiedSourcesActivity)) }
                    } else null,
                    onSettingsClick = {
                        startActivity(org.skepsun.kototoro.core.nav.AppRouter.extensionSettingsIntent(this@UnifiedSourcesActivity))
                    },
                    reorderEnabled = !(loadingOrder || readyState == null || readyState.filters.query.isNotBlank()),
                    onReorderClick = {
                        loadingOrder = true
                        coroutineScope.launch {
                            try {
                                sourceOrder = viewModel.loadSourceOrder()
                            } catch (e: kotlinx.coroutines.CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                Toast.makeText(this@UnifiedSourcesActivity, e.localizedMessage, Toast.LENGTH_SHORT).show()
                            } finally {
                                loadingOrder = false
                            }
                        }
                    },
                )
            },
            modifier = modifier,
        ) {
            UnifiedSourcesRoute(
                searchActive = searchActive,
                onSearchActiveChange = { searchActive = it },
                activePanel = activePanel,
                onActivePanelChange = { activePanel = it },
                initialAddRepositoryKind = initialAddRepositoryKind,
                initialAddRepositoryUrl = initialAddRepositoryUrl,
                pagerState = pagerState,
                tabReselectTrigger = tabReselectTrigger,
                viewModel = viewModel,
                onBrowseSource = { item -> router.openList(item.source, null, null) },
                onOpenSourceSettings = { item -> router.openSourceSettings(item.source) },
                onOpenRepositoryFile = ::openRepositoryFilePicker,
                onOpenLocalJarPicker = ::openLocalJarPicker,
                onStartInstall = { intent ->
                    runCatching { installLauncher.launch(intent) }
                        .onSuccess { viewModel.onInstallerOpened(intent, taskId) }
                        .onFailure {
                            viewModel.onInstallerLaunchFailed(intent)
                            Toast.makeText(this@UnifiedSourcesActivity, it.message, Toast.LENGTH_SHORT).show()
                        }
                },
                onStartUninstall = { intent ->
                    runCatching { uninstallLauncher.launch(intent) }
                        .onFailure { Toast.makeText(this@UnifiedSourcesActivity, it.message, Toast.LENGTH_SHORT).show() }
                },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }

    private fun openRepositoryFilePicker(kind: UnifiedSourceKind, enableImportedSources: Boolean) {
        pendingFileImportKind = kind
        pendingFileImportEnabled = enableImportedSources
        openRepositoryFile.launch(
            arrayOf(
                "application/json",
                "text/plain",
                "application/javascript",
                "text/javascript",
                "*/*",
            ),
        )
    }

    private fun openLocalJarPicker() {
        openLocalJar.launch(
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

    companion object {

        const val EXTRA_INITIAL_REPOSITORY_KIND = "initial_repository_kind"
        const val EXTRA_INITIAL_REPOSITORY_URL = "initial_repository_url"
        const val EXTRA_INITIAL_TAB = UnifiedSourcesDeepLinkParser.EXTRA_INITIAL_TAB
        const val EXTRA_PACKAGE_FILTER = UnifiedSourcesDeepLinkParser.EXTRA_PACKAGE_FILTER
        const val EXTRA_SOURCE_KEY = UnifiedSourcesDeepLinkParser.EXTRA_SOURCE_KEY
        private const val HOST_ADD_REPO = "add-repo"

        fun newIntent(
            context: Context,
            initialRepositoryKind: UnifiedSourceKind? = null,
            initialRepositoryUrl: String? = null,
        ): Intent {
            return Intent(context, UnifiedSourcesActivity::class.java).apply {
                if (initialRepositoryKind != null) {
                    putExtra(EXTRA_INITIAL_REPOSITORY_KIND, initialRepositoryKind.name)
                }
                if (initialRepositoryUrl != null) {
                    putExtra(EXTRA_INITIAL_REPOSITORY_URL, initialRepositoryUrl)
                }
            }
        }

        /**
         * Deep-link intent (T5.2): carries both the parser extras (consumed by this Activity)
         * and the `dl_*` keys read directly by [UnifiedSourcesViewModel]'s SavedStateHandle,
         * so the link also survives process death.
         */
        fun newDeepLinkIntent(
            context: Context,
            link: UnifiedSourcesDeepLink,
        ): Intent {
            return Intent(context, UnifiedSourcesActivity::class.java).apply {
                link.initialTab?.let { putExtra(EXTRA_INITIAL_TAB, it) }
                link.packageFilter?.let { putExtra(EXTRA_PACKAGE_FILTER, it) }
                link.sourceKey?.let { putExtra(EXTRA_SOURCE_KEY, it) }
                link.initialTab?.let { putExtra(DL_SAVED_STATE_TAB, it) }
                link.packageFilter?.let { putExtra(DL_SAVED_STATE_PACKAGE, it) }
                link.sourceKey?.let { putExtra(DL_SAVED_STATE_SOURCE_KEY, it) }
            }
        }

        private fun Intent.resolveAddRepoDeepLink(): UnifiedAddRepoDeepLinkResolution {
            val extraKind = getStringExtra(EXTRA_INITIAL_REPOSITORY_KIND)
                ?.let { runCatching { enumValueOf<UnifiedSourceKind>(it) }.getOrNull() }
            val extraUrl = getStringExtra(EXTRA_INITIAL_REPOSITORY_URL)
            val deepLinkUri = data?.takeIf { uri ->
                action == Intent.ACTION_VIEW && (
                    uri.host == HOST_ADD_REPO ||
                        UnifiedAddRepoDeepLinkParser.isSchemeRejected(uri.scheme, EditionProfile.isPure)
                    )
            }
            return UnifiedAddRepoDeepLinkParser.resolve(
                uri = deepLinkUri,
                extraKind = extraKind,
                extraUrl = extraUrl,
                isPure = EditionProfile.isPure,
            )
        }
    }
}
