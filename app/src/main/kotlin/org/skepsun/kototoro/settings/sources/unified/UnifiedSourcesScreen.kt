package org.skepsun.kototoro.settings.sources.unified


import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.core.extensions.SelectedSourcesDeletePlan
import org.skepsun.kototoro.core.extensions.SelectedSourcesNsfwAction
import org.skepsun.kototoro.core.extensions.resolveSelectedSourcesNsfwAction
import org.skepsun.kototoro.core.prefs.InterfaceStyle
import org.skepsun.kototoro.core.ui.theme.LocalInterfaceStyle
import org.skepsun.kototoro.core.ui.theme.LocalMaterialExpressiveComponentsEnabled
import org.skepsun.kototoro.settings.compose.SettingsContentHorizontalPadding
import org.skepsun.kototoro.extensions.install.ExtensionInstallPolicy
import org.skepsun.kototoro.extensions.repo.ExternalExtensionRepo
import org.skepsun.kototoro.settings.compose.SettingsAlertDialog
import org.skepsun.kototoro.settings.compose.SettingsDialogActionButton

enum class UnifiedToolbarFilterPanel {
    FILTER,
    LANGUAGE,
    MORE,
}

internal const val UNIFIED_SOURCES_TAB_SOURCES = 0
internal const val UNIFIED_SOURCES_TAB_REPOSITORIES = 1
internal const val UNIFIED_SOURCES_TAB_PACKAGES = 2
internal const val UNIFIED_SOURCES_TAB_COUNT = 3
internal val unifiedCardListPadding = PaddingValues(start = SettingsContentHorizontalPadding, top = 8.dp, end = SettingsContentHorizontalPadding, bottom = 8.dp)
internal val unifiedCardContentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
internal val unifiedCardSpacing = 8.dp

internal data class UnifiedSourcesVisualStyle(
    val chipShape: RoundedCornerShape,
    val cardShape: RoundedCornerShape,
    val rowShape: RoundedCornerShape,
    val rowHorizontalPadding: androidx.compose.ui.unit.Dp,
    val rowVerticalPadding: androidx.compose.ui.unit.Dp,
    val iconShape: RoundedCornerShape,
    val cardElevation: androidx.compose.ui.unit.Dp,
)

@Composable
internal fun rememberUnifiedSourcesVisualStyle(): UnifiedSourcesVisualStyle {
    val expressive = LocalMaterialExpressiveComponentsEnabled.current
    val isIosStyle = LocalInterfaceStyle.current == InterfaceStyle.IOS
    return UnifiedSourcesVisualStyle(
        chipShape = RoundedCornerShape(if (expressive) 16.dp else 8.dp),
        cardShape = RoundedCornerShape(if (expressive) 22.dp else 12.dp),
        rowShape = RoundedCornerShape(if (expressive) 20.dp else 0.dp),
        rowHorizontalPadding = if (expressive) 8.dp else 0.dp,
        rowVerticalPadding = if (expressive) 3.dp else 0.dp,
        iconShape = RoundedCornerShape(if (expressive) 12.dp else 8.dp),
        cardElevation = if (expressive || isIosStyle) 0.dp else 1.dp,
    )
}

private sealed interface UnifiedSourcesDialogState {
    /** The daily entry: one address, and the body decides which kind it is. */
    data class AddSourceAuto(val prefillUrl: String = "") : UnifiedSourcesDialogState

    data class AddRepositoryKind(val url: String? = null, val title: String? = null) : UnifiedSourcesDialogState
    data class AddRepositoryMode(
        val kind: UnifiedSourceKind,
        val prefillUrl: String? = null,
        val prefillTitle: String? = null,
    ) : UnifiedSourcesDialogState

    data class UrlInput(
        val kind: UnifiedSourceKind,
        val prefillUrl: String? = null,
        val prefillTitle: String? = null,
    ) : UnifiedSourcesDialogState

    /** A recognised add failed: retry it, or choose the type by hand. */
    data class AddFailed(
        val kind: UnifiedSourceKind,
        val url: String,
        val title: String?,
        val message: String,
    ) : UnifiedSourcesDialogState

    /** Import finished: the flow ends by offering to browse what was just added. */
    data class ImportCompleted(
        val sourceIds: List<String>,
        val sourceCount: Int,
    ) : UnifiedSourcesDialogState

    data class InlineInput(
        val kind: UnifiedSourceKind,
        val prefillTitle: String? = null,
    ) : UnifiedSourcesDialogState

    data class TrustRepository(val repo: ExternalExtensionRepo) : UnifiedSourcesDialogState
    data class DeleteRepository(val repository: UnifiedSourceRepositoryItem) : UnifiedSourcesDialogState
    data class EditRepository(val repository: UnifiedSourceRepositoryItem) : UnifiedSourcesDialogState
    data class DeleteSelectedSources(val plan: SelectedSourcesDeletePlan) : UnifiedSourcesDialogState
    data class SetSelectedSourcesNsfw(
        val sourceIds: Set<String>,
    ) : UnifiedSourcesDialogState
    data class SetFilteredSourcesEnabled(
        val sourceIds: Set<String>,
        val enabled: Boolean,
    ) : UnifiedSourcesDialogState
    data class PackageDetails(val item: UnifiedSourcePackageItem) : UnifiedSourcesDialogState
    data class InstallChoice(
        val kind: UnifiedSourceKind,
        val name: String,
        val sourceCount: Int,
        val packageRequest: UnifiedSourcesEvent.ConfirmPackageInstall? = null,
        val importAction: UnifiedThirdPartyAction? = null,
    ) : UnifiedSourcesDialogState
    data class InstallError(val message: String) : UnifiedSourcesDialogState
    data class ThirdPartyDisclaimer(
        val action: UnifiedThirdPartyAction,
        /** What the recognised address is about to add, so the notice is a preview and not just a warning. */
        val previewCount: Int = 0,
        val previewNames: List<String> = emptyList(),
    ) : UnifiedSourcesDialogState
}

internal sealed interface UnifiedThirdPartyAction {
    data class AddRepositoryUrl(
        val kind: UnifiedSourceKind,
        val url: String,
        val title: String? = null,
        /** Set when the app recognised the type itself, so a failure offers a retry instead of a dead end. */
        val fromRecognisedAddress: Boolean = false,
    ) : UnifiedThirdPartyAction

    data class AddInlineRepository(
        val kind: UnifiedSourceKind,
        val content: String,
        val title: String? = null,
    ) : UnifiedThirdPartyAction

    data class OpenRepositoryFile(val kind: UnifiedSourceKind) : UnifiedThirdPartyAction
    data object OpenLocalJar : UnifiedThirdPartyAction
}

@Composable
fun UnifiedSourcesRoute(
    onBrowseSource: (UnifiedSourceItem) -> Unit,
    onOpenSourceSettings: (UnifiedSourceItem) -> Unit,
    onOpenRepositoryFile: (UnifiedSourceKind, Boolean) -> Unit,
    onOpenLocalJarPicker: () -> Unit,
    onStartInstall: (Intent) -> Unit,
    onStartUninstall: (Intent) -> Unit,
    searchActive: Boolean,
    onSearchActiveChange: (Boolean) -> Unit,
    activePanel: UnifiedToolbarFilterPanel?,
    onActivePanelChange: (UnifiedToolbarFilterPanel?) -> Unit,
    initialAddRepositoryKind: UnifiedSourceKind? = null,
    initialAddRepositoryUrl: String? = null,
    modifier: Modifier = Modifier,
    pagerState: PagerState = rememberPagerState(pageCount = { UNIFIED_SOURCES_TAB_COUNT }),
    tabReselectTrigger: Pair<Int, Long>? = null,
    viewModel: UnifiedSourcesViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val isLoading by viewModel.isLoading.collectAsStateWithLifecycle()
    val updateAllInProgress by viewModel.updateAllInProgress.collectAsStateWithLifecycle()
    val sideloadSystemApkUpdatesEnabled by viewModel.sideloadSystemApkUpdatesEnabled.collectAsStateWithLifecycle()
    var activeDialog by remember { mutableStateOf<UnifiedSourcesDialogState?>(null) }
    var initialRepositoryHandled by rememberSaveable { mutableStateOf(false) }
    var selectedSourceIdList by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val selectedSourceIds = remember(selectedSourceIdList) { selectedSourceIdList.toSet() }
    var testSourcesList by remember { mutableStateOf<List<org.skepsun.kototoro.parsers.model.ContentSource>?>(null) }

    fun proceedThirdPartyAction(action: UnifiedThirdPartyAction, enableImportedSources: Boolean = true) {
        when (action) {
            is UnifiedThirdPartyAction.AddRepositoryUrl -> {
                viewModel.addRepositoryFromUrl(
                    kind = action.kind,
                    url = action.url,
                    title = action.title,
                    enableImportedSources = enableImportedSources,
                    reportFailure = action.fromRecognisedAddress,
                )
            }
            is UnifiedThirdPartyAction.AddInlineRepository -> {
                viewModel.addRepositoryFromInline(action.kind, action.content, action.title, enableImportedSources)
            }
            is UnifiedThirdPartyAction.OpenRepositoryFile -> {
                onOpenRepositoryFile(action.kind, enableImportedSources)
            }
            UnifiedThirdPartyAction.OpenLocalJar -> {
                onOpenLocalJarPicker()
            }
        }
    }

    LaunchedEffect(viewModel, context) {
        viewModel.events.collect { event ->
            when (event) {
                is UnifiedSourcesEvent.Message -> {
                    Toast.makeText(context, event.message, Toast.LENGTH_SHORT).show()
                }
                is UnifiedSourcesEvent.InstallFailed -> {
                    activeDialog = UnifiedSourcesDialogState.InstallError(event.message)
                }
                is UnifiedSourcesEvent.ConfirmPackageInstall -> {
                    activeDialog = UnifiedSourcesDialogState.InstallChoice(
                        kind = event.kind,
                        name = event.name,
                        sourceCount = event.sourceCount,
                        packageRequest = event,
                    )
                }
                is UnifiedSourcesEvent.TrustExternalRepository -> {
                    activeDialog = UnifiedSourcesDialogState.TrustRepository(event.repo)
                }
                is UnifiedSourcesEvent.StartInstall -> onStartInstall(event.intent)
                is UnifiedSourcesEvent.StartUninstall -> onStartUninstall(event.intent)
                is UnifiedSourcesEvent.PackageStateDetails -> {
                    activeDialog = UnifiedSourcesDialogState.PackageDetails(event.item)
                }
                is UnifiedSourcesEvent.SourceAddressResolved -> {
                    activeDialog = UnifiedSourcesDialogState.ThirdPartyDisclaimer(
                        action = UnifiedThirdPartyAction.AddRepositoryUrl(
                            kind = event.kind,
                            url = event.url,
                            title = event.title,
                            fromRecognisedAddress = true,
                        ),
                        previewCount = event.previewCount,
                        previewNames = event.previewNames,
                    )
                }
                is UnifiedSourcesEvent.SourceAddressUnrecognised -> {
                    activeDialog = UnifiedSourcesDialogState.AddRepositoryKind(event.url, event.title)
                }
                is UnifiedSourcesEvent.SourceAddFailed -> {
                    activeDialog = UnifiedSourcesDialogState.AddFailed(
                        kind = event.kind,
                        url = event.url,
                        title = event.title,
                        message = event.message,
                    )
                }
                is UnifiedSourcesEvent.SourceImportCompleted -> {
                    activeDialog = UnifiedSourcesDialogState.ImportCompleted(
                        sourceIds = event.sourceIds,
                        sourceCount = event.sourceCount,
                    )
                }
            }
        }
    }

    LaunchedEffect(initialAddRepositoryKind, initialAddRepositoryUrl, initialRepositoryHandled) {
        if (initialRepositoryHandled) return@LaunchedEffect
        activeDialog = when {
            initialAddRepositoryKind != null -> UnifiedSourcesDialogState.UrlInput(
                kind = initialAddRepositoryKind,
                prefillUrl = initialAddRepositoryUrl,
            )
            !initialAddRepositoryUrl.isNullOrBlank() -> UnifiedSourcesDialogState.AddSourceAuto(initialAddRepositoryUrl)
            else -> return@LaunchedEffect
        }
        initialRepositoryHandled = true
    }

    fun confirmSetFilteredSourcesEnabled(enabled: Boolean) {
        // Locked sources ignore bulk enable/disable, so they are neither counted nor confirmed.
        val sourceIds = (state as? UnifiedSourcesUiState.Ready)
            ?.sources
            .orEmpty()
            .filter { it.lock == null }
            .mapTo(LinkedHashSet()) { it.id }
        if (sourceIds.isNotEmpty()) {
            activeDialog = UnifiedSourcesDialogState.SetFilteredSourcesEnabled(sourceIds, enabled)
        }
    }

    UnifiedSourcesScreen(
        state = state,
        isLoading = isLoading,
        updateAllInProgress = updateAllInProgress,
        sideloadSystemApkUpdatesEnabled = sideloadSystemApkUpdatesEnabled,
        searchActive = searchActive,
        pagerState = pagerState,
        tabReselectTrigger = tabReselectTrigger,
        onSearchClick = { onSearchActiveChange(true) },
        onSearchClose = {
            onSearchActiveChange(false)
            viewModel.setSearchQuery("")
        },
        onSearchQueryChange = viewModel::setSearchQuery,
        onKindClick = viewModel::setKindFilter,
        onContentTypeClick = viewModel::setContentTypeFilter,
        onRepositoryFilterClick = viewModel::setRepositoryFilter,
        onPackageStatusClick = viewModel::setPackageStatusFilter,
        onLanguageFilterClick = { onActivePanelChange(UnifiedToolbarFilterPanel.LANGUAGE) },
        onMoreFiltersClick = { onActivePanelChange(UnifiedToolbarFilterPanel.FILTER) },
        onSourceEnabledChange = viewModel::setSourceEnabled,
        onEnableAllSources = { confirmSetFilteredSourcesEnabled(true) },
        onDisableAllSources = { confirmSetFilteredSourcesEnabled(false) },
        selectedSourceIds = selectedSourceIds,
        onSourceSelectionChange = { selectedSourceIdList = it.toList() },
        onSelectAllVisibleSources = {
            selectedSourceIdList = (state as? UnifiedSourcesUiState.Ready)
                ?.sources
                .orEmpty()
                .map { it.id }
        },
        onClearSourceSelection = { selectedSourceIdList = emptyList() },
        onEnableSelectedSources = {
            viewModel.setSourcesEnabled(selectedSourceIds, true)
            selectedSourceIdList = emptyList()
        },
        onDisableSelectedSources = {
            viewModel.setSourcesEnabled(selectedSourceIds, false)
            selectedSourceIdList = emptyList()
        },
        onLockSelectedSources = {
            viewModel.setSourcesLock(selectedSourceIds, true)
            selectedSourceIdList = emptyList()
        },
        onUnlockSelectedSources = {
            viewModel.setSourcesLock(selectedSourceIds, null)
            selectedSourceIdList = emptyList()
        },
        onTestSelectedSources = {
            val readySources = (state as? UnifiedSourcesUiState.Ready)?.allSources.orEmpty()
            val selected = readySources.filter { it.id in selectedSourceIds }.map { it.source }
            if (selected.isNotEmpty()) {
                testSourcesList = selected
            }
            selectedSourceIdList = emptyList()
        },
        onToggleSelectedSourcesNsfw = {
            val readyStateForNsfw = state as? UnifiedSourcesUiState.Ready ?: return@UnifiedSourcesScreen
            val selected = readyStateForNsfw.sources.filter { it.id in selectedSourceIds }
            when (resolveSelectedSourcesNsfwAction(selected.count { it.isNsfw }, selected.size)) {
                SelectedSourcesNsfwAction.NONE -> Unit
                SelectedSourcesNsfwAction.SET_NSFW -> {
                    viewModel.setSourcesNsfw(selectedSourceIds, true)
                    selectedSourceIdList = emptyList()
                }

                SelectedSourcesNsfwAction.SET_SFW -> {
                    viewModel.setSourcesNsfw(selectedSourceIds, false)
                    selectedSourceIdList = emptyList()
                }

                SelectedSourcesNsfwAction.CHOOSE -> {
                    activeDialog = UnifiedSourcesDialogState.SetSelectedSourcesNsfw(selectedSourceIds)
                }
            }
        },
        onDeleteSelectedSources = {
            val readyStateForDelete = state as? UnifiedSourcesUiState.Ready ?: return@UnifiedSourcesScreen
            activeDialog = UnifiedSourcesDialogState.DeleteSelectedSources(
                readyStateForDelete.buildDeletePlan(selectedSourceIds),
            )
        },
        onSourcePinnedChange = viewModel::setSourcePinned,
        onBrowseSource = onBrowseSource,
        onOpenSourceSettings = onOpenSourceSettings,
        onResetFilters = {
            viewModel.clearFilters()
            viewModel.clearLanguages()
        },
        onAddRepository = { preset ->
            activeDialog = if (preset != null) {
                UnifiedSourcesDialogState.UrlInput(
                    kind = preset.kind,
                    prefillUrl = preset.url,
                    prefillTitle = preset.name,
                )
            } else {
                UnifiedSourcesDialogState.AddSourceAuto()
            }
        },
        onRefreshRepository = { item -> viewModel.refreshRepository(item.id) },
        onDeleteRepository = { item -> activeDialog = UnifiedSourcesDialogState.DeleteRepository(item) },
        onEditRepository = { item -> activeDialog = UnifiedSourcesDialogState.EditRepository(item) },
        onUpdateAllPackages = viewModel::onUpdateAllPackagesAction,
        onPackagePrimaryAction = viewModel::onPackagePrimaryAction,
        onPackageSystemInstall = viewModel::installPackageWithSystemInstaller,
        onPackageUninstall = viewModel::uninstallPackage,
        onPackageCancelInstall = viewModel::cancelPackageInstall,
        onImportLocalJar = {
            activeDialog = UnifiedSourcesDialogState.ThirdPartyDisclaimer(UnifiedThirdPartyAction.OpenLocalJar)
        },
        onAddRecommendedRepository = { repo ->
            viewModel.addRepositoryFromUrl(repo.kind, repo.url, repo.name)
        },
        onPullRefresh = { tab ->
            when (tab) {
                UNIFIED_SOURCES_TAB_SOURCES -> viewModel.refreshInstalledSources()
                UNIFIED_SOURCES_TAB_REPOSITORIES -> viewModel.refreshRepositories()
                UNIFIED_SOURCES_TAB_PACKAGES -> viewModel.refreshPackages()
            }
        },
        modifier = modifier,
    )

    val readyState = state as? UnifiedSourcesUiState.Ready
    if (activePanel != null && readyState != null) {
        UnifiedCombinedFilterDialog(
            readyState = readyState,
            initialTab = if (activePanel == UnifiedToolbarFilterPanel.LANGUAGE) 1 else 0,
            onDismiss = { onActivePanelChange(null) },
            onClearAll = {
                viewModel.clearFilters()
                viewModel.clearLanguages()
            },
            onLanguageClick = viewModel::toggleLanguage,
            onApplyPreferredLanguages = viewModel::applyPreferredLanguages,
            onStrictLanguageFilterChange = viewModel::setStrictLanguageFilter,
            onEnabledFilterChange = viewModel::setEnabledFilter,
            onAvailabilityFilterChange = viewModel::setAvailabilityFilter,
            onTestAvailabilityFilterChange = viewModel::setTestAvailabilityFilter,
            onNsfwFilterChange = viewModel::setNsfwFilter,
            onLockFilterChange = viewModel::setLockFilter,
            onLocationTypeToggle = viewModel::toggleLocationType,
        )
    }

    when (val dialog = activeDialog) {
            is UnifiedSourcesDialogState.AddSourceAuto -> UnifiedSourceAddressDialog(
                initialUrl = dialog.prefillUrl,
                onDismiss = { activeDialog = null },
                onResolve = { address ->
                    viewModel.resolveSourceAddress(address)
                    activeDialog = null
                },
                onChooseKind = { activeDialog = UnifiedSourcesDialogState.AddRepositoryKind(it.trim()) },
            )

            is UnifiedSourcesDialogState.AddRepositoryKind -> UnifiedSelectionDialog(
                title = stringResource(R.string.add_repository),
                options = if (EditionProfile.isPure) {
                    listOf(
                        UnifiedSourceKind.JAR,
                        UnifiedSourceKind.MIHON,
                    )
                } else {
                    listOf(
                        UnifiedSourceKind.CLOUDSTREAM,
                        UnifiedSourceKind.LEGADO,
                        UnifiedSourceKind.TVBOX,
                        UnifiedSourceKind.LNREADER,
                        UnifiedSourceKind.JAR,
                        UnifiedSourceKind.MIHON,
                        UnifiedSourceKind.ANIYOMI,
                        UnifiedSourceKind.TSUNDOKU,
                        UnifiedSourceKind.IREADER,
                        UnifiedSourceKind.JS,
                    )
                },
                optionLabel = { kind -> context.getString(kind.dialogLabelResId()) },
            onDismiss = { activeDialog = null },
            onSelected = { kind ->
                activeDialog = if (!dialog.url.isNullOrBlank()) {
                    UnifiedSourcesDialogState.UrlInput(kind, dialog.url, dialog.title)
                } else if (kind.supportsJsonImport()) {
                    UnifiedSourcesDialogState.AddRepositoryMode(kind)
                } else {
                    UnifiedSourcesDialogState.UrlInput(kind = kind)
                }
            },
        )

            is UnifiedSourcesDialogState.AddRepositoryMode -> UnifiedSelectionDialog(
                title = stringResource(
                    R.string.add_repository_with_kind,
                    stringResource(dialog.kind.dialogLabelResId()),
                ),
                options = listOf(R.string.remote_url, R.string.local_file, R.string.paste_content),
                optionLabel = { context.getString(it) },
                onDismiss = { activeDialog = null },
                onSelected = { mode ->
                    activeDialog = when (mode) {
                        R.string.local_file -> UnifiedSourcesDialogState.ThirdPartyDisclaimer(
                            UnifiedThirdPartyAction.OpenRepositoryFile(dialog.kind),
                        )
                        R.string.paste_content -> UnifiedSourcesDialogState.InlineInput(
                            kind = dialog.kind,
                            prefillTitle = dialog.prefillTitle,
                        )
                    else -> UnifiedSourcesDialogState.UrlInput(
                        kind = dialog.kind,
                        prefillUrl = dialog.prefillUrl,
                        prefillTitle = dialog.prefillTitle,
                    )
                }
            },
        )

        is UnifiedSourcesDialogState.UrlInput -> UnifiedRepositoryUrlDialog(
            kind = dialog.kind,
            initialUrl = dialog.prefillUrl.orEmpty(),
            onDismiss = { activeDialog = null },
            onConfirm = { url ->
                activeDialog = UnifiedSourcesDialogState.ThirdPartyDisclaimer(
                    UnifiedThirdPartyAction.AddRepositoryUrl(dialog.kind, url, dialog.prefillTitle),
                )
            },
        )

        is UnifiedSourcesDialogState.InlineInput -> UnifiedInlineRepositoryDialog(
            kind = dialog.kind,
            onDismiss = { activeDialog = null },
            onConfirm = { content ->
                activeDialog = UnifiedSourcesDialogState.ThirdPartyDisclaimer(
                    UnifiedThirdPartyAction.AddInlineRepository(dialog.kind, content, dialog.prefillTitle),
                )
            },
        )

        is UnifiedSourcesDialogState.AddFailed -> SettingsAlertDialog(
            title = stringResource(R.string.error),
            onDismissRequest = { activeDialog = null },
            confirmButton = {
                SettingsDialogActionButton(
                    text = stringResource(R.string.retry),
                    onClick = {
                        activeDialog = null
                        viewModel.addRepositoryFromUrl(
                            kind = dialog.kind,
                            url = dialog.url,
                            title = dialog.title,
                            reportFailure = true,
                        )
                    },
                )
            },
            dismissButton = {
                SettingsDialogActionButton(
                    text = stringResource(R.string.unified_sources_choose_kind_manually),
                    onClick = { activeDialog = UnifiedSourcesDialogState.AddRepositoryKind(dialog.url, dialog.title) },
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(dialog.message)
                    Text(
                        text = stringResource(R.string.unified_sources_add_failed_next_step),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
        )

        is UnifiedSourcesDialogState.ImportCompleted -> {
            // The list can lag one frame behind the event, so the match happens when the dialog is built.
            val ready = state as? UnifiedSourcesUiState.Ready
            val added = ready?.allSources?.filter { it.id in dialog.sourceIds }.orEmpty()
            SettingsAlertDialog(
                title = stringResource(R.string.unified_sources_imported_sources, dialog.sourceCount),
                onDismissRequest = { activeDialog = null },
                confirmButton = {
                    SettingsDialogActionButton(
                        text = stringResource(R.string.unified_sources_browse_now),
                        onClick = {
                            activeDialog = null
                            added.firstOrNull()?.let(onBrowseSource)
                        },
                        enabled = added.isNotEmpty(),
                    )
                },
                dismissButton = {
                    SettingsDialogActionButton(
                        text = stringResource(R.string.close),
                        onClick = { activeDialog = null },
                    )
                },
                text = {
                    Text(
                        text = if (added.isEmpty()) {
                            stringResource(R.string.unified_sources_imported_none_enabled)
                        } else {
                            added.joinToString("、") { it.title }
                        },
                    )
                },
            )
        }

        is UnifiedSourcesDialogState.ThirdPartyDisclaimer -> UnifiedDisclaimerDialog(
            previewCount = dialog.previewCount,
            previewNames = dialog.previewNames,
            onDismiss = { activeDialog = null },
            onConfirm = {
                val kind = dialog.action.installKindOrNull()
                if (kind == null) {
                    proceedThirdPartyAction(dialog.action)
                    activeDialog = null
                } else {
                    when (viewModel.getInstallPolicy(kind)) {
                        ExtensionInstallPolicy.ASK_EVERY_TIME -> {
                            activeDialog = UnifiedSourcesDialogState.InstallChoice(
                                kind = kind,
                                name = context.getString(kind.dialogLabelResId()),
                                sourceCount = 0,
                                importAction = dialog.action,
                            )
                        }
                        ExtensionInstallPolicy.INSTALL_ONLY -> {
                            proceedThirdPartyAction(dialog.action, enableImportedSources = false)
                            activeDialog = null
                        }
                        ExtensionInstallPolicy.INSTALL_AND_ENABLE -> {
                            proceedThirdPartyAction(dialog.action, enableImportedSources = true)
                            activeDialog = null
                        }
                    }
                }
            },
        )

        is UnifiedSourcesDialogState.InstallChoice -> UnifiedInstallChoiceDialog(
            kind = dialog.kind,
            name = dialog.name,
            sourceCount = dialog.sourceCount,
            onDismiss = { activeDialog = null },
            onChoice = { policy, remember ->
                dialog.packageRequest?.let { request ->
                    viewModel.confirmPackageInstall(
                        packageId = request.packageId,
                        mode = request.mode,
                        policy = policy,
                        remember = remember,
                    )
                }
                dialog.importAction?.let { action ->
                    if (remember) {
                        viewModel.setInstallPolicy(dialog.kind, policy)
                    }
                    proceedThirdPartyAction(
                        action,
                        enableImportedSources = policy == ExtensionInstallPolicy.INSTALL_AND_ENABLE,
                    )
                }
                activeDialog = null
            },
        )

        is UnifiedSourcesDialogState.DeleteRepository -> UnifiedDeleteRepositoryDialog(
            repository = dialog.repository,
            onDismiss = { activeDialog = null },
            onConfirm = {
                viewModel.deleteRepository(dialog.repository.id)
                activeDialog = null
            },
        )

        is UnifiedSourcesDialogState.EditRepository -> UnifiedEditRepositoryDialog(
            repository = dialog.repository,
            onDismiss = { activeDialog = null },
            onConfirm = { newKind, newUrl, newName ->
                viewModel.editRepository(dialog.repository, newKind, newUrl, newName)
                activeDialog = null
            },
        )

        is UnifiedSourcesDialogState.SetFilteredSourcesEnabled -> UnifiedSetFilteredSourcesEnabledDialog(
            enabled = dialog.enabled,
            sourceCount = dialog.sourceIds.size,
            onDismiss = { activeDialog = null },
            onConfirm = {
                viewModel.setSourcesEnabled(dialog.sourceIds, dialog.enabled)
                activeDialog = null
            },
        )

        is UnifiedSourcesDialogState.DeleteSelectedSources -> UnifiedDeleteSelectedSourcesDialog(
            plan = dialog.plan,
            onDismiss = { activeDialog = null },
            onConfirm = {
                viewModel.deletePackages(dialog.plan.packageIds.toSet())
                selectedSourceIdList = emptyList()
                activeDialog = null
            },
        )

        is UnifiedSourcesDialogState.SetSelectedSourcesNsfw -> UnifiedSelectionDialog(
            title = stringResource(R.string.unified_sources_set_nsfw_title),
            options = listOf(true, false),
            optionLabel = { isNsfw ->
                context.getString(
                    if (isNsfw) {
                        R.string.unified_sources_mark_as_nsfw
                    } else {
                        R.string.unified_sources_mark_as_sfw
                    },
                )
            },
            onDismiss = { activeDialog = null },
            onSelected = { isNsfw ->
                viewModel.setSourcesNsfw(dialog.sourceIds, isNsfw)
                selectedSourceIdList = emptyList()
                activeDialog = null
            },
        )

        is UnifiedSourcesDialogState.TrustRepository -> UnifiedTrustRepositoryDialog(
            repo = dialog.repo,
            onDismiss = {
                viewModel.cancelExternalRepository()
                activeDialog = null
            },
            onConfirm = {
                viewModel.confirmExternalRepository(dialog.repo)
                activeDialog = null
            },
        )

        is UnifiedSourcesDialogState.PackageDetails -> UnifiedPackageStateDetailsDialog(
            item = dialog.item,
            onDismiss = { activeDialog = null },
            onManageRepositories = {
                activeDialog = UnifiedSourcesDialogState.AddRepositoryKind()
            },
            onUninstall = {
                viewModel.uninstallPackage(dialog.item.id)
                activeDialog = null
            },
        )

        is UnifiedSourcesDialogState.InstallError -> SettingsAlertDialog(
            title = stringResource(R.string.error),
            onDismissRequest = { activeDialog = null },
            confirmButton = {
                SettingsDialogActionButton(
                    text = stringResource(R.string.close),
                    onClick = { activeDialog = null },
                )
            },
            text = {
                Text(
                    text = dialog.message,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState()),
                )
            },
        )

        null -> Unit
    }

    testSourcesList?.let { sourcesToTest ->
        org.skepsun.kototoro.settings.sources.test.SourceTestDialog(
            sources = sourcesToTest,
            onDismiss = { testSourcesList = null },
        )
    }
}
