package org.skepsun.kototoro.settings.compose

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.jsonsource.SourceType
import org.skepsun.kototoro.core.model.titleResId
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.observeAsState
import org.skepsun.kototoro.core.ui.suggestions.SuggestionSourceOption
import org.skepsun.kototoro.core.ui.suggestions.SuggestionSourcesDialog
import org.skepsun.kototoro.core.ui.suggestions.suggestionSourceSummary
import org.skepsun.kototoro.parsers.model.ContentType

@Composable
fun SuggestionsSettingsScreen(
    settings: AppSettings,
    excludeTags: String,
    preferredTags: String,
    sourceOptions: List<SuggestionSourceOption<ContentType, SourceType>>,
    preferredSources: Set<String>,
    excludedSources: Set<String>,
    sourceUsage: SuggestionSourceUsage,
    onExcludeTagsChanged: (String) -> Unit,
    onPreferredTagsChanged: (String) -> Unit,
    onPreferredSourcesChanged: (Set<String>) -> Unit,
    onExcludedSourcesChanged: (Set<String>) -> Unit,
    onAdultContentClick: () -> Unit,
) {
    val isEnabled by settings.observeAsState(AppSettings.KEY_SUGGESTIONS) { isSuggestionsEnabled }
    val isWifiOnly by settings.observeAsState(AppSettings.KEY_SUGGESTIONS_WIFI_ONLY) { isSuggestionsWiFiOnly }
    val weighSources by settings.observeAsState(AppSettings.KEY_SUGGESTIONS_WEIGH_SOURCES) {
        isSuggestionsWeighSourcesByUse
    }
    val intervalHours by settings.observeAsState(AppSettings.KEY_SUGGESTIONS_INTERVAL_HOURS) {
        suggestionsUpdateIntervalHours
    }
    val isExcluded by settings.observeAsState(AppSettings.KEY_SUGGESTIONS_EXCLUDE_NSFW) { isSuggestionsExcludeNsfw }
    val isHiddenInBrowse by settings.observeAsState(AppSettings.KEY_DISABLE_NSFW) { isNsfwContentDisabled }
    val isAdultContentHidden = isExcluded || isHiddenInBrowse
    var showUsage by remember { mutableStateOf(false) }
    val includeDisabledSources by settings.observeAsState(AppSettings.KEY_SUGGESTIONS_DISABLED_SOURCES) {
        isSuggestionsIncludeDisabledSources
    }
    val notificationsEnabled by settings.observeAsState(AppSettings.KEY_SUGGESTIONS_NOTIFICATIONS) {
        isSuggestionsNotificationAvailable
    }
    val language by settings.observeAsState(
        org.skepsun.kototoro.suggestions.domain.SuggestionLanguage.PREFERENCE_KEY,
    ) { suggestionsLanguage }
    val languageOnly by settings.observeAsState(
        org.skepsun.kototoro.suggestions.domain.SuggestionLanguage.ONLY_PREFERENCE_KEY,
    ) { suggestionsLanguageOnly }

    if (showUsage) {
        SuggestionSourceUsageDialog(sourceUsage, weighSources, onDismiss = { showUsage = false })
    }
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(top = settingsContentTopInset())
                .padding(horizontal = SettingsContentHorizontalPadding, vertical = 20.dp),
        ) {
            SettingsPreferenceGroup(
                title = stringResource(R.string.suggestions),
                modifier = Modifier.fillMaxWidth(),
            ) {
                item {
                    SettingsSwitchPreference(
                        title = stringResource(R.string.suggestions_enable),
                        iconRes = R.drawable.ic_suggestion,
                        checked = isEnabled,
                        onCheckedChange = { settings.isSuggestionsEnabled = it },
                    )
                }
                item {
                    SettingsSwitchPreference(
                        title = stringResource(R.string.only_using_wifi),
                        iconRes = R.drawable.ic_wifi,
                        summary = stringResource(R.string.suggestions_wifi_only_summary),
                        checked = isWifiOnly,
                        enabled = isEnabled,
                        onCheckedChange = { checked ->
                            settings.prefs.edit().putBoolean(AppSettings.KEY_SUGGESTIONS_WIFI_ONLY, checked).apply()
                        },
                    )
                }
                item {
                    SettingsChoicePreference(
                        title = stringResource(R.string.suggestions_interval),
                        iconRes = R.drawable.ic_schedule,
                        summary = stringResource(R.string.suggestions_interval_summary),
                        value = intervalHours,
                        options = listOf(6, 12, 24, 0).let { hours ->
                            // A value set elsewhere stays listed so the row never shows nothing selected.
                            (hours + intervalHours).distinct().map { h ->
                                SettingsChoiceOption(
                                    h,
                                    if (h > 0) stringResource(R.string.suggestions_interval_hours, h)
                                    else stringResource(R.string.suggestions_interval_manual),
                                )
                            }
                        },
                        enabled = isEnabled,
                        onValueChange = { settings.suggestionsUpdateIntervalHours = it },
                    )
                }
                item {
                    SettingsActionPreference(
                        title = stringResource(R.string.adult_content),
                        iconRes = R.drawable.ic_nsfw,
                        summary = stringResource(
                            if (isAdultContentHidden) {
                                R.string.adult_content_not_suggested
                            } else {
                                R.string.adult_content_suggested
                            },
                        ),
                        onClick = onAdultContentClick,
                    )
                }
                item {
                    SettingsSwitchPreference(
                        title = stringResource(R.string.include_disabled_sources),
                        iconRes = R.drawable.ic_manga_source,
                        summary = stringResource(R.string.suggestions_disabled_sources_summary),
                        checked = includeDisabledSources,
                        enabled = isEnabled,
                        onCheckedChange = { checked ->
                            settings.prefs.edit().putBoolean(AppSettings.KEY_SUGGESTIONS_DISABLED_SOURCES, checked).apply()
                        },
                    )
                }
                item {
                    SettingsSwitchPreference(
                        title = stringResource(R.string.notifications_enable),
                        iconRes = R.drawable.ic_notification,
                        summary = stringResource(R.string.suggestions_notifications_summary),
                        checked = notificationsEnabled,
                        enabled = isEnabled,
                        onCheckedChange = { checked ->
                            settings.prefs.edit().putBoolean(AppSettings.KEY_SUGGESTIONS_NOTIFICATIONS, checked).apply()
                        },
                    )
                }
                item {
                    org.skepsun.kototoro.core.ui.suggestions.SuggestionLanguageSelector(
                        selected = language,
                        only = languageOnly,
                        onSelect = {
                            settings.suggestionsLanguage = it
                            if (it == org.skepsun.kototoro.suggestions.domain.SuggestionLanguage.ALL) {
                                settings.suggestionsLanguageOnly = false
                            }
                        },
                        onOnlyChanged = { settings.suggestionsLanguageOnly = it },
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        enabled = isEnabled,
                    )
                }
                item {
                    SettingsTextInputPreference(
                        title = stringResource(R.string.suggestions_excluded_genres),
                        iconRes = R.drawable.ic_tag,
                        summary = excludeTags.ifEmpty { stringResource(R.string.suggestions_excluded_genres_summary) },
                        value = excludeTags,
                        enabled = isEnabled,
                        onValueChange = onExcludeTagsChanged,
                    )
                }
                item {
                    SettingsTextInputPreference(
                        title = stringResource(R.string.suggestions_preferred_genres),
                        iconRes = R.drawable.ic_star_small,
                        summary = preferredTags.ifEmpty { stringResource(R.string.suggestions_preferred_genres_summary) },
                        value = preferredTags,
                        enabled = isEnabled,
                        onValueChange = onPreferredTagsChanged,
                    )
                }
                item {
                    SettingsSwitchPreference(
                        title = stringResource(R.string.suggestions_weigh_sources),
                        iconRes = R.drawable.ic_star_small,
                        summary = stringResource(R.string.suggestions_weigh_sources_summary),
                        checked = weighSources,
                        enabled = isEnabled,
                        onCheckedChange = { checked -> settings.isSuggestionsWeighSourcesByUse = checked },
                    )
                }
                item {
                    SettingsActionPreference(
                        title = stringResource(R.string.suggestions_source_usage),
                        summary = stringResource(R.string.suggestions_source_usage_summary),
                        iconRes = R.drawable.ic_manga_source,
                        onClick = { showUsage = true },
                    )
                }
                item {
                    SuggestionSourcesPreference(
                        title = stringResource(R.string.suggestions_preferred_sources),
                        iconRes = R.drawable.ic_star_small,
                        emptySummary = stringResource(R.string.suggestions_preferred_sources_summary),
                        options = sourceOptions,
                        selectedIds = preferredSources,
                        enabled = isEnabled,
                        onSelectedIdsChanged = onPreferredSourcesChanged,
                    )
                }
                item {
                    SuggestionSourcesPreference(
                        title = stringResource(R.string.suggestions_excluded_sources),
                        iconRes = R.drawable.ic_disable,
                        emptySummary = stringResource(R.string.suggestions_excluded_sources_summary),
                        options = sourceOptions,
                        selectedIds = excludedSources,
                        enabled = isEnabled,
                        onSelectedIdsChanged = onExcludedSourcesChanged,
                    )
                }
                item {
                    SettingsInfoPreference(
                        title = stringResource(R.string.suggestions_info),
                        iconRes = R.drawable.ic_info_outline,
                        summary = "",
                    )
                }
            }
        }
    }
}

@Composable
private fun SuggestionSourcesPreference(
    title: String,
    emptySummary: String,
    @androidx.annotation.DrawableRes iconRes: Int? = null,
    options: List<SuggestionSourceOption<ContentType, SourceType>>,
    selectedIds: Set<String>,
    enabled: Boolean,
    onSelectedIdsChanged: (Set<String>) -> Unit,
) {
    var showDialog by remember { mutableStateOf(false) }
    val summary = remember(options, selectedIds, emptySummary) {
        suggestionSourceSummary(selectedIds, options, emptySummary)
    }
    SettingsActionPreference(
        title = title,
        summary = summary,
        iconRes = iconRes,
        enabled = enabled,
        onClick = { showDialog = true },
    )

    if (showDialog) {
        SuggestionSourcesDialog(
            title = title,
            options = options,
            selectedIds = selectedIds,
            contentTypes = remember(options) { options.map { it.contentType }.distinct().sorted() },
            sourceTypes = remember(options) { options.map { it.sourceType }.distinct().sorted() },
            contentLabel = { stringResource(it.titleResId) },
            sourceLabel = { stringResource(it.titleResId) },
            onDismiss = { showDialog = false },
            onConfirm = {
                onSelectedIdsChanged(it)
                showDialog = false
            },
            renderDialog = { dialog ->
                SettingsAlertDialog(
                    title = dialog.title,
                    onDismissRequest = dialog.onDismiss,
                    confirmButton = dialog.confirmButton,
                    dismissButton = dialog.dismissButton,
                    text = dialog.text,
                )
            },
        )
    }
}

internal val SourceType.titleResId: Int
    get() = when (this) {
        SourceType.NATIVE -> R.string.source_type_native
        SourceType.JSON_LEGADO -> R.string.source_type_legado
        SourceType.JSON_TVBOX -> R.string.source_type_tvbox
        SourceType.JSON_JS -> R.string.source_type_js
        SourceType.JSON_LNREADER -> R.string.source_type_lnreader
        SourceType.EXTERNAL -> R.string.external_source
        SourceType.MIHON -> R.string.source_type_mihon
        SourceType.ANIYOMI -> R.string.source_type_aniyomi
        SourceType.IREADER -> R.string.source_type_ireader
        SourceType.TSUNDOKU -> R.string.source_type_tsundoku
        SourceType.CLOUDSTREAM -> R.string.source_type_cloudstream
    }
