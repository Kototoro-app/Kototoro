package org.skepsun.kototoro.settings.sources

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.fragment.app.viewModels
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.core.nav.router
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.TriStateOption
import org.skepsun.kototoro.core.prefs.observeAsState
import org.skepsun.kototoro.core.ui.theme.KototoroTheme
import org.skepsun.kototoro.explore.data.SourcesSortOrder
import org.skepsun.kototoro.explore.data.titleResId
import org.skepsun.kototoro.explore.data.qualityOrder
import org.skepsun.kototoro.sourcescore.SourceScoreFeature
import org.skepsun.kototoro.settings.SettingsActivity
import org.skepsun.kototoro.settings.SourceScoreSettingsViewModel
import org.skepsun.kototoro.settings.compose.SourcesSettingsPage
import org.skepsun.kototoro.settings.compose.AdultContentFilterTarget
import org.skepsun.kototoro.settings.compose.SettingsChoiceOption
import org.skepsun.kototoro.settings.compose.ExtensionInstallBehaviorItem
import org.skepsun.kototoro.settings.compose.SourcesSettingsScreen
import org.skepsun.kototoro.settings.compose.SourcesSettingsUiState
import org.skepsun.kototoro.extensions.install.ExtensionInstallPolicy
import org.skepsun.kototoro.settings.sources.unified.UnifiedAddRepoDeepLinkParser
import org.skepsun.kototoro.settings.sources.unified.UnifiedSourceKind
import javax.inject.Inject

@Composable
fun SourcesSettingsRoute(
    settings: AppSettings,
    viewModel: SourcesSettingsViewModel,
    onSetupWizardClick: () -> Unit,
    onGlobalTagBlacklistClick: () -> Unit,
    page: SourcesSettingsPage = SourcesSettingsPage.PREFERENCES,
) {
    val isLinksEnabled = viewModel.isLinksEnabled.collectAsStateWithLifecycle().value
    val installedJarNames by viewModel.installedJarNames.collectAsStateWithLifecycle()
    val sourcesSortOrder = settings.observeAsState(AppSettings.KEY_SOURCES_ORDER) {
        sourcesSortOrder.takeIf { SourceScoreFeature.isAvailable || it.qualityOrder == null } ?: SourcesSortOrder.MANUAL
    }.value
    val isSourceScoreDownloadEnabled =
        settings.observeAsState(AppSettings.KEY_SOURCE_SCORE_DOWNLOAD) { isSourceScoreDownloadEnabled }.value
    val sourceScoreViewModel: SourceScoreSettingsViewModel = hiltViewModel()
    LaunchedEffect(Unit) { sourceScoreViewModel.onPageOpened() }
    var showRecommendedPrompt by remember { mutableStateOf(false) }
    val isSourcesGridMode = settings.observeAsState(AppSettings.KEY_SOURCES_GRID) { isSourcesGridMode }.value
    val isSourcesGroupedByLanguage =
        settings.observeAsState(AppSettings.KEY_SOURCES_GROUPED_BY_LANGUAGE) { isSourcesGroupedByLanguage }.value
    val jarPriorityOrder = settings.observeAsState(AppSettings.KEY_JAR_PRIORITY_ORDER) { jarPriorityOrder }.value
    val resolvedJarPriorityOrder = remember(jarPriorityOrder, installedJarNames) {
        viewModel.resolveJarPriorityOrder(jarPriorityOrder)
    }
    val isNsfwContentDisabled =
        settings.observeAsState(AppSettings.KEY_DISABLE_NSFW) { isNsfwContentDisabled }.value
    val isHistoryExcludeNsfw =
        settings.observeAsState(AppSettings.KEY_HISTORY_EXCLUDE_NSFW) { isHistoryExcludeNsfw }.value
    val isFavouritesExcludeNsfw =
        settings.observeAsState(AppSettings.KEY_FAVOURITES_EXCLUDE_NSFW) { isFavouritesExcludeNsfw }.value
    val isFeedExcludeNsfw =
        settings.observeAsState(AppSettings.KEY_FEED_EXCLUDE_NSFW) { isFeedExcludeNsfw }.value
    val isTrackerNsfwDisabled =
        settings.observeAsState(AppSettings.KEY_TRACKER_NO_NSFW) { isTrackerNsfwDisabled }.value
    val isSuggestionsExcludeNsfw =
        settings.observeAsState(AppSettings.KEY_SUGGESTIONS_EXCLUDE_NSFW) { isSuggestionsExcludeNsfw }.value
    val isBookmarksExcludeNsfw =
        settings.observeAsState(AppSettings.KEY_BOOKMARKS_EXCLUDE_NSFW) { isBookmarksExcludeNsfw }.value
    val incognitoModeForNsfw =
        settings.observeAsState(AppSettings.KEY_INCOGNITO_NSFW) { incognitoModeForNsfw }.value
    val globalTagBlacklist =
        settings.observeAsState(AppSettings.KEY_GLOBAL_TAG_BLACKLIST) { globalTagBlacklist }.value
    val isTagsWarningsEnabled =
        settings.observeAsState(AppSettings.KEY_TAGS_WARNINGS) { isTagsWarningsEnabled }.value
    val isMirrorSwitchingEnabled =
        settings.observeAsState(AppSettings.KEY_MIRROR_SWITCHING) { isMirrorSwitchingEnabled }.value
    val extensionInstallPolicies = settings.observeAsState(AppSettings.KEY_EXTENSION_INSTALL_POLICIES) {
        extensionInstallPolicies
    }.value
    val isSideloadSystemApkUpdatesEnabled = settings.observeAsState(
        AppSettings.KEY_SIDELOAD_SYSTEM_APK_UPDATES,
    ) { isSideloadSystemApkUpdatesEnabled }.value
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()
    var sourceOrder by remember { mutableStateOf<List<org.skepsun.kototoro.core.ui.compose.ReorderItem>?>(null) }
    var loadingOrder by remember { mutableStateOf(false) }

    sourceOrder?.let { items ->
        org.skepsun.kototoro.core.ui.compose.ReorderDialog(
            items = items,
            onDismissRequest = { sourceOrder = null },
            onSave = viewModel::saveSourceOrder,
        )
    }

    val sortOrderOptions = SourcesSortOrder.entries.filter {
        SourceScoreFeature.isAvailable || it.qualityOrder == null
    }.map {
        SettingsChoiceOption(it, stringResource(it.titleResId))
    }
    val incognitoOptions = listOf(
        SettingsChoiceOption(TriStateOption.ENABLED, stringResource(R.string.enable)),
        SettingsChoiceOption(TriStateOption.ASK, stringResource(R.string.ask_every_time)),
        SettingsChoiceOption(TriStateOption.DISABLED, stringResource(R.string.disable)),
    )
    val operationNotSupported = stringResource(R.string.operation_not_supported)
    val extensionInstallPolicyOptions = listOf(
        SettingsChoiceOption(ExtensionInstallPolicy.ASK_EVERY_TIME, stringResource(R.string.ask_every_time)),
        SettingsChoiceOption(ExtensionInstallPolicy.INSTALL_ONLY, stringResource(R.string.extension_install_only)),
        SettingsChoiceOption(
            ExtensionInstallPolicy.INSTALL_AND_ENABLE,
            stringResource(R.string.extension_install_and_enable),
        ),
    )
    val extensionInstallBehaviors = extensionInstallBehaviorTypes().map { kind ->
        ExtensionInstallBehaviorItem(
            type = kind.name,
            title = stringResource(kind.installBehaviorTitleResId()),
            iconRes = kind.installBehaviorIconResId(),
            policy = extensionInstallPolicies[kind.name] ?: ExtensionInstallPolicy.ASK_EVERY_TIME,
        )
    }

    val state = SourcesSettingsUiState(
        sourcesSortOrder = sourcesSortOrder,
        isSourcesGridMode = isSourcesGridMode,
        isSourcesGroupedByLanguage = isSourcesGroupedByLanguage,
        jarPriorityOrder = resolvedJarPriorityOrder,
        adultContentFilterTargets = buildSet {
            if (isNsfwContentDisabled) add(AdultContentFilterTarget.SOURCES_AND_BROWSE)
            if (isHistoryExcludeNsfw) add(AdultContentFilterTarget.HISTORY)
            if (isFavouritesExcludeNsfw) add(AdultContentFilterTarget.FAVOURITES)
            if (isFeedExcludeNsfw) add(AdultContentFilterTarget.FEED)
            if (isTrackerNsfwDisabled) add(AdultContentFilterTarget.UPDATES)
            if (isSuggestionsExcludeNsfw) add(AdultContentFilterTarget.SUGGESTIONS)
            if (isBookmarksExcludeNsfw) add(AdultContentFilterTarget.BOOKMARKS)
        },
        incognitoModeForNsfw = incognitoModeForNsfw,
        blacklistedTagCount = globalTagBlacklist.size,
        isTagsWarningsEnabled = isTagsWarningsEnabled,
        isMirrorSwitchingEnabled = isMirrorSwitchingEnabled,
        isHandleLinksEnabled = isLinksEnabled,
        extensionInstallBehaviors = extensionInstallBehaviors,
        isSideloadSystemApkUpdatesEnabled = isSideloadSystemApkUpdatesEnabled,
    )

    SourcesSettingsScreen(
        page = page,
        overviewTitle = stringResource(R.string.source_preferences_browsing),
        remoteSourcesTitle = "",
        adultFilteringTitle = stringResource(R.string.adult_content_filtering),
        moreTitle = stringResource(R.string.more),
        state = state,
        snackbarHostState = snackbarHostState,
        sortOrderOptions = sortOrderOptions,
        incognitoOptions = incognitoOptions,
        extensionInstallPolicyOptions = extensionInstallPolicyOptions,
        onSourcesSortOrderChange = { order ->
            settings.sourcesSortOrder = order
            sourceScoreViewModel.onPageOpened()
            if (order.qualityOrder != null && !isSourceScoreDownloadEnabled) {
                showRecommendedPrompt = true
            }
        },
        onReorderSourcesClick = {
            if (!loadingOrder) {
                loadingOrder = true
                coroutineScope.launch {
                    try {
                        sourceOrder = viewModel.loadSourceOrder()
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // ignore
                    } finally {
                        loadingOrder = false
                    }
                }
            }
        },
        onSourcesGridModeChange = { settings.isSourcesGridMode = it },
        onSourcesGroupedByLanguageChange = { settings.isSourcesGroupedByLanguage = it },
        onSetupWizardClick = onSetupWizardClick,
        onJarPriorityOrderChange = viewModel::persistJarPriorityOrder,
        onAdultContentFilterTargetsChange = { targets ->
            val hideFromSourcesAndBrowse = AdultContentFilterTarget.SOURCES_AND_BROWSE in targets
            val hideFromHistory = AdultContentFilterTarget.HISTORY in targets
            val hideFromFavourites = AdultContentFilterTarget.FAVOURITES in targets
            val hideFromFeed = AdultContentFilterTarget.FEED in targets
            val hideFromUpdates = AdultContentFilterTarget.UPDATES in targets
            val hideFromSuggestions = AdultContentFilterTarget.SUGGESTIONS in targets
            val hideFromBookmarks = AdultContentFilterTarget.BOOKMARKS in targets
            if (hideFromSourcesAndBrowse != isNsfwContentDisabled) {
                settings.isNsfwContentDisabled = hideFromSourcesAndBrowse
            }
            if (hideFromHistory != isHistoryExcludeNsfw) {
                settings.isHistoryExcludeNsfw = hideFromHistory
            }
            if (hideFromFavourites != isFavouritesExcludeNsfw) {
                settings.isFavouritesExcludeNsfw = hideFromFavourites
            }
            if (hideFromFeed != isFeedExcludeNsfw) {
                settings.isFeedExcludeNsfw = hideFromFeed
            }
            if (hideFromUpdates != isTrackerNsfwDisabled) {
                settings.isTrackerNsfwDisabled = hideFromUpdates
            }
            if (hideFromSuggestions != isSuggestionsExcludeNsfw) {
                settings.isSuggestionsExcludeNsfw = hideFromSuggestions
            }
            if (hideFromBookmarks != isBookmarksExcludeNsfw) {
                settings.isBookmarksExcludeNsfw = hideFromBookmarks
            }
            // Both choices decide which works the suggestions worker keeps.
            if (hideFromSuggestions != isSuggestionsExcludeNsfw || hideFromSourcesAndBrowse != isNsfwContentDisabled) {
                viewModel.rebuildSuggestions()
            }
        },
        onIncognitoModeForNsfwChange = { settings.incognitoModeForNsfw = it },
        onGlobalTagBlacklistClick = onGlobalTagBlacklistClick,
        onTagsWarningsEnabledChange = { settings.isTagsWarningsEnabled = it },
        onMirrorSwitchingChange = { settings.isMirrorSwitchingEnabled = it },
        onHandleLinksEnabledChange = { enabled ->
            runCatching {
                viewModel.setLinksEnabled(enabled)
            }.onFailure {
                coroutineScope.launch {
                    snackbarHostState.showSnackbar(message = operationNotSupported)
                }
            }
        },
        onExtensionInstallPolicyChange = settings::setExtensionInstallPolicy,
        onBatchSetExtensionInstallPolicy = { policy ->
            settings.setAllExtensionInstallPolicies(
                types = extensionInstallBehaviorTypes().map { it.name },
                policy = policy,
            )
        },
        onSideloadSystemApkUpdatesChange = { settings.isSideloadSystemApkUpdatesEnabled = it },
    )
    if (showRecommendedPrompt) {
        AlertDialog(
            onDismissRequest = { showRecommendedPrompt = false },
            title = { Text(stringResource(R.string.source_score_recommended_title)) },
            text = { Text(stringResource(R.string.source_score_recommended_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showRecommendedPrompt = false
                        sourceScoreViewModel.setDownloadEnabled(true)
                    },
                ) { Text(stringResource(R.string.source_score_enable)) }
            },
            dismissButton = {
                TextButton(onClick = { showRecommendedPrompt = false }) {
                    Text(stringResource(R.string.source_score_keep_local))
                }
            },
        )
    }
}

/** The extension types whose install behavior can be set, one by one or as a batch. */
internal fun extensionInstallBehaviorTypes(
    isPure: Boolean = EditionProfile.isPure,
): List<UnifiedSourceKind> = allExtensionInstallBehaviorTypes.filter {
    UnifiedAddRepoDeepLinkParser.isKindAllowed(it, isPure)
}

private val allExtensionInstallBehaviorTypes = listOf(
    UnifiedSourceKind.LEGADO,
    UnifiedSourceKind.LNREADER,
    UnifiedSourceKind.TVBOX,
    UnifiedSourceKind.JS,
    UnifiedSourceKind.MIHON,
    UnifiedSourceKind.ANIYOMI,
    UnifiedSourceKind.IREADER,
    UnifiedSourceKind.JAR,
    UnifiedSourceKind.CLOUDSTREAM,
)

private fun UnifiedSourceKind.installBehaviorTitleResId(): Int = when (this) {
    UnifiedSourceKind.LEGADO -> R.string.source_type_legado_json
    UnifiedSourceKind.LNREADER -> R.string.source_type_lnreader
    UnifiedSourceKind.TVBOX -> R.string.source_type_tvbox_json
    UnifiedSourceKind.JS -> R.string.source_type_js_source
    UnifiedSourceKind.MIHON -> R.string.source_type_mihon_apk
    UnifiedSourceKind.ANIYOMI -> R.string.source_type_aniyomi_apk
    UnifiedSourceKind.IREADER -> R.string.source_type_ireader_apk
    UnifiedSourceKind.TSUNDOKU -> R.string.source_type_tsundoku_apk
    UnifiedSourceKind.JAR -> R.string.source_type_jar
    UnifiedSourceKind.CLOUDSTREAM -> R.string.source_type_cloudstream
    UnifiedSourceKind.NATIVE -> R.string.source_type_native
}

private fun UnifiedSourceKind.installBehaviorIconResId(): Int = when (this) {
    UnifiedSourceKind.LEGADO -> R.drawable.ic_source_legado
    UnifiedSourceKind.LNREADER -> R.drawable.ic_source_lnreader
    UnifiedSourceKind.TVBOX -> R.drawable.ic_source_tvbox
    UnifiedSourceKind.JS -> R.drawable.ic_source_js
    UnifiedSourceKind.MIHON -> R.drawable.ic_source_mihon
    UnifiedSourceKind.ANIYOMI -> R.drawable.ic_source_aniyomi
    UnifiedSourceKind.IREADER -> R.drawable.ic_source_ireader
    UnifiedSourceKind.TSUNDOKU -> R.drawable.ic_source_tsundoku
    UnifiedSourceKind.CLOUDSTREAM -> R.drawable.ic_source_cloudstream
    UnifiedSourceKind.JAR,
    UnifiedSourceKind.NATIVE -> R.drawable.ic_extension
}
