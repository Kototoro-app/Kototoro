package org.skepsun.kototoro.settings.compose

import org.skepsun.kototoro.tracking.discovery.domain.AndroidTrackerTitles
import org.skepsun.kototoro.tracking.domain.TrackingTitleLanguage
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilterChip
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.skepsun.kototoro.scrobbling.common.ui.catalogLabel
import org.skepsun.kototoro.scrobbling.common.ui.labelId
import org.skepsun.kototoro.tracking.discovery.TrackingCatalogType
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.ui.compose.KototoroSnackbarHost
import org.skepsun.kototoro.core.ui.compose.rememberSafePainter
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService
import org.skepsun.kototoro.scrobbling.common.ui.scrobblerIconTint

data class UserTrackingAccountItem(
    val service: ScrobblerService,
    val title: String,
    val summary: String,
    val statsSummary: String?,
    val avatarUrl: String?,
    @DrawableRes val iconRes: Int,
)

data class UsersSettingsUiState(
    val accounts: List<UserTrackingAccountItem>,
    val autoSuggestions: Boolean,
    val twoWayProgress: Boolean,
    val autoSuggestionsForImageCollections: Boolean,
    val preferredTrackingSite: ScrobblerService,
    val preferredTrackingSiteOptions: List<SettingsChoiceOption<ScrobblerService>>,
)

@Composable
fun UsersSettingsScreen(
    trackingAccountsTitle: String,
    state: UsersSettingsUiState,
    snackbarHostState: SnackbarHostState,
    pendingAuthService: ScrobblerService?,
    onDismissAuthPrompt: () -> Unit,
    onConfirmAuthPrompt: (ScrobblerService) -> Unit,
    onTwoWayProgressChange: (Boolean) -> Unit,
    onAutoSuggestionsChange: (Boolean) -> Unit,
    onAutoSuggestionsForImageCollectionsChange: (Boolean) -> Unit,
    onManageSources: () -> Unit,
    onPreferredTrackingSiteChange: (ScrobblerService) -> Unit,
    onTrackingServiceClick: (ScrobblerService) -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier,
        snackbarHost = {
            KototoroSnackbarHost(hostState = snackbarHostState)
        },
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
    ) { innerPadding ->
        var type by rememberSaveable { mutableStateOf<TrackingCatalogType?>(null) }
        val listState = rememberSaveable(saver = LazyListState.Saver) { LazyListState(0, 0) }
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(
                start = SettingsContentHorizontalPadding,
                end = SettingsContentHorizontalPadding,
                top = settingsContentTopInset(),
                bottom = innerPadding.calculateBottomPadding() +
                    WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item(key = "browse_defaults") {
                SettingsPreferenceGroup(title = stringResource(R.string.discover)) {
                    item {
                        SettingsChoicePreference(
                            title = stringResource(R.string.tracker_title_language),
                            summary = stringResource(R.string.tracker_title_fallback), iconRes = R.drawable.ic_star_small,
                            value = AndroidTrackerTitles.mode,
                            options = TrackingTitleLanguage.entries.map { mode -> SettingsChoiceOption(mode, stringResource(mode.labelRes())) },
                            onValueChange = AndroidTrackerTitles::chooseMode,
                        )
                    }
                    item {
                        SettingsChoicePreference(
                            title = stringResource(R.string.preferred_tracking_site),
                            iconRes = R.drawable.ic_star_small,
                            value = state.preferredTrackingSite,
                            options = state.preferredTrackingSiteOptions,
                            summary = stringResource(R.string.preferred_tracking_site_summary),
                            onValueChange = onPreferredTrackingSiteChange,
                        )
                    }
                }
            }
            item(key = "tracking_suggestions") {
                SettingsPreferenceGroup(title = stringResource(R.string.tracking_suggestion_settings)) {
                    item {
                        SettingsSwitchPreference(
                            title = stringResource(R.string.tracking_suggestion_enabled),
                            summary = stringResource(R.string.tracking_suggestion_hint),
                            checked = state.autoSuggestions,
                            onCheckedChange = onAutoSuggestionsChange,
                        )
                    }
                    item {
                        SettingsSwitchPreference(
                            title = stringResource(R.string.tracking_suggestion_image_collections),
                            summary = stringResource(R.string.tracking_suggestion_image_collections_hint),
                            checked = state.autoSuggestionsForImageCollections,
                            onCheckedChange = onAutoSuggestionsForImageCollectionsChange,
                        )
                    }
                    item {
                        SettingsActionPreference(
                            title = stringResource(R.string.tracking_manage_sources),
                            summary = stringResource(R.string.tracking_manage_sources_hint),
                            onClick = onManageSources,
                        )
                    }
                }
            }
            item(key = "tracking_accounts") {
                SettingsPreferenceGroup(title = trackingAccountsTitle) {
                    item {
                        SettingsSwitchPreference(
                            title = stringResource(R.string.tracker_two_way_progress_experimental),
                            summary = stringResource(R.string.tracker_two_way_progress_experimental_summary),
                            checked = state.twoWayProgress,
                            onCheckedChange = onTwoWayProgressChange,
                        )
                    }
                    item {
                        val filterLabel = stringResource(R.string.tracking_catalog_filter)
                        LazyRow(
                            modifier = Modifier.semantics { contentDescription = filterLabel },
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            items(listOf(null) + TrackingCatalogType.entries) { choice ->
                                FilterChip(
                                    selected = type == choice,
                                    onClick = { type = choice },
                                    label = { Text(stringResource(choice?.labelId ?: R.string.all)) },
                                )
                            }
                        }
                    }
                    state.accounts.filter { account ->
                        type?.let { it in account.service.publicSite.catalogTypes } ?: true
                    }.forEach { account ->
                        item {
                            UserTrackingAccountRow(
                                item = account,
                                onClick = { onTrackingServiceClick(account.service) },
                            )
                        }
                    }
                }
            }
        }
    }

    pendingAuthService?.let { service ->
        SettingsAlertDialog(
            onDismissRequest = onDismissAuthPrompt,
            title = stringResource(service.titleResId),
            text = {
                Text(
                    text = stringResource(
                        R.string.scrobbler_auth_intro,
                        stringResource(service.titleResId),
                    ),
                )
            },
            confirmButton = {
                SettingsDialogActionButton(
                    text = stringResource(R.string.sign_in),
                    onClick = { onConfirmAuthPrompt(service) },
                )
            },
            dismissButton = {
                SettingsDialogActionButton(
                    text = stringResource(android.R.string.cancel),
                    onClick = onDismissAuthPrompt,
                )
            },
        )
    }
}

@Composable
private fun UserTrackingAccountRow(
    item: UserTrackingAccountItem,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        UserTrackingAccountAvatar(
            avatarUrl = item.avatarUrl,
            iconRes = item.iconRes,
        )
        Spacer(modifier = Modifier.size(16.dp))
        androidx.compose.foundation.layout.Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = item.service.catalogLabel(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!item.service.publicSite.supportsProgress) {
                Text(
                    text = stringResource(R.string.tracking_watchlist_only),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = item.summary,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            item.statsSummary?.let { stats ->
                Text(
                    text = stats,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(modifier = Modifier.size(8.dp))
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun UserTrackingAccountAvatar(
    avatarUrl: String?,
    @DrawableRes iconRes: Int,
) {
    Box(
        modifier = Modifier
            .size(42.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center,
    ) {
        if (avatarUrl.isNullOrBlank()) {
            Icon(
                painter = rememberSafePainter(iconRes),
                contentDescription = null,
                tint = scrobblerIconTint(iconRes, MaterialTheme.colorScheme.onSurfaceVariant),
                modifier = Modifier.size(22.dp),
            )
        } else {
            AsyncImage(
                model = avatarUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(42.dp),
                error = rememberSafePainter(iconRes),
                fallback = rememberSafePainter(iconRes),
            )
        }
    }
}

/** Keyed by the persisted key, so adding or reordering a language never mislabels an option. */
private fun TrackingTitleLanguage.labelRes(): Int = when (this) {
    TrackingTitleLanguage.DEFAULT -> R.string.tracker_title_default
    TrackingTitleLanguage.SYSTEM -> R.string.tracker_title_system
    TrackingTitleLanguage.ENGLISH -> R.string.tracker_title_en
    TrackingTitleLanguage.NATIVE -> R.string.tracker_title_native
    TrackingTitleLanguage.ROMAJI -> R.string.tracker_title_romaji
    TrackingTitleLanguage.CHINESE -> R.string.tracker_title_zh
}
