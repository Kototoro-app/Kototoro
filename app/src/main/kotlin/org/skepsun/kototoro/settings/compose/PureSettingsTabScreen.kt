package org.skepsun.kototoro.settings.compose

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.SettingsBrightness
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.os.LocaleListCompat
import com.google.android.material.color.DynamicColors
import org.skepsun.kototoro.BuildConfig
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.nav.AppRouter
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.ReaderMode
import org.skepsun.kototoro.core.prefs.ScreenshotsPolicy
import org.skepsun.kototoro.core.prefs.TriStateOption
import org.skepsun.kototoro.core.prefs.observeAsState
import org.skepsun.kototoro.core.ui.settings.LocalSettingsSearchTarget
import org.skepsun.kototoro.core.ui.theme.PureSeedPalette
import org.skepsun.kototoro.core.util.LocaleComparator
import org.skepsun.kototoro.core.util.ext.getLocalesConfig
import org.skepsun.kototoro.core.util.ext.sortedWithSafe
import org.skepsun.kototoro.core.util.ext.toList
import org.skepsun.kototoro.parsers.util.toTitleCase
import org.skepsun.kototoro.settings.PureSettingsGroup
import org.skepsun.kototoro.settings.PureSettingsRow
import org.skepsun.kototoro.settings.SettingsActivity
import org.skepsun.kototoro.settings.SettingsDestination
import org.skepsun.kototoro.settings.protect.ProtectSetupActivity
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import java.util.Locale

/**
 * Single-page Kototoro Pure settings UI.
 *
 * Shared cross-stream entrypoint used by both the Pure bottom-bar Settings tab (`MainShellScene`)
 * and `SettingsActivity` root when running in Pure edition.
 */
@Composable
fun PureSettingsTabContent(
    contentPadding: PaddingValues,
    appRouter: AppRouter,
    settings: AppSettings,
    modifier: Modifier = Modifier,
) {
    PureSettingsTabContentInternal(
        contentPadding = contentPadding,
        appRouter = appRouter,
        settings = settings,
        modifier = modifier,
        onOpenDestination = null,
    )
}

@Composable
internal fun PureSettingsTabContentInternal(
    contentPadding: PaddingValues,
    appRouter: AppRouter,
    settings: AppSettings,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberSaveable(saver = LazyListState.Saver) { LazyListState(0, 0) },
    onOpenDestination: ((SettingsDestination) -> Unit)? = null,
) {
    val context = LocalContext.current
    val layoutDirection = LocalLayoutDirection.current

    fun openSettingsDestination(destination: SettingsDestination) {
        if (onOpenDestination != null) {
            onOpenDestination(destination)
            return
        }
        when (destination) {
            is SettingsDestination.UnifiedSources -> {
                context.startActivity(
                    SettingsActivity.newUnifiedSourcesIntent(
                        context = context,
                        initialRepositoryKind = destination.initialRepositoryKind,
                        initialRepositoryUrl = destination.initialRepositoryUrl,
                    ),
                )
            }
            SettingsDestination.DownloadsSettings -> appRouter.openDownloadsSetting()
            SettingsDestination.UsersSettings -> appRouter.openTrackingAccountsSettings()
            SettingsDestination.AboutSettings -> appRouter.openAbout()
            SettingsDestination.BackupsSettings,
            SettingsDestination.SyncSettings,
            SettingsDestination.DataCleanupSettings,
            SettingsDestination.ChangelogSettings,
            -> {
                context.startActivity(
                    SettingsActivity.newDestinationIntent(context, destination),
                )
            }
            else -> appRouter.openSettings()
        }
    }

    // Reactive preference snapshots
    val isNsfwDisabled by settings.observeAsState(AppSettings.KEY_DISABLE_NSFW) {
        isNsfwContentDisabled
    }
    val themeMode by settings.observeAsState(AppSettings.KEY_THEME) { theme }
    val pureSeedKey by settings.observeAsState(AppSettings.KEY_PURE_SEED_COLOR) { pureSeedColorKey }
    val isAmoledTheme by settings.observeAsState(AppSettings.KEY_THEME_AMOLED) { isAmoledTheme }
    val isCoverAdaptiveTintEnabled by settings.observeAsState(AppSettings.KEY_PURE_COVER_ADAPTIVE_TINT) {
        isPureCoverAdaptiveTintEnabled
    }
    val isMainFabEnabled by settings.observeAsState(AppSettings.KEY_MAIN_FAB) { isMainFabEnabled }
    val appLocaleTag by settings.observeAsState(AppSettings.KEY_APP_LOCALE) {
        appLocales.toLanguageTags()
    }
    val defaultReaderMode by settings.observeAsState(AppSettings.KEY_READER_MODE) {
        defaultReaderMode
    }
    val isReaderKeepScreenOn by settings.observeAsState(AppSettings.KEY_READER_SCREEN_ON) {
        isReaderKeepScreenOn
    }
    val isReaderVolumeButtonsEnabled by settings.observeAsState(AppSettings.KEY_READER_VOLUME_BUTTONS) {
        isReaderVolumeButtonsEnabled
    }
    val isReaderDoublePageEnabled by settings.observeAsState(
        AppSettings.KEY_READER_DOUBLE_PAGES,
        AppSettings.KEY_READER_DOUBLE_FOLDABLE,
    ) {
        org.skepsun.kototoro.reader.ui.compose.isPureDoublePageEnabled(
            landscapeEnabled = isReaderDoubleOnLandscape,
            foldableEnabled = isReaderDoubleOnFoldable,
        )
    }
    val isReaderSmartZoomEnabled by settings.observeAsState(AppSettings.KEY_READER_SMART_ZOOM) {
        isReaderSmartZoomEnabled
    }
    val isTrackerEnabled by settings.observeAsState(AppSettings.KEY_TRACKER_ENABLED) {
        isTrackerEnabled
    }
    val downloadMeteredPolicy by settings.observeAsState(AppSettings.KEY_DOWNLOADS_METERED_NETWORK) {
        allowDownloadOnMeteredNetwork
    }
    val isAppProtected by settings.observeAsState(AppSettings.KEY_APP_PASSWORD) {
        !appPassword.isNullOrEmpty()
    }
    val screenshotsPolicy by settings.observeAsState(AppSettings.KEY_SCREENSHOTS_POLICY) {
        screenshotsPolicy
    }

    val localeOptions = remember(context) {
        val locales = context.getLocalesConfig()
            .toList()
            .sortedWithSafe(LocaleComparator())
        buildList {
            add(SettingsChoiceOption("", context.getString(R.string.follow_system)))
            locales.forEach { locale ->
                add(
                    SettingsChoiceOption(
                        value = locale.toLanguageTag(),
                        label = locale.getDisplayName(locale).toTitleCase(locale),
                    ),
                )
            }
        }
    }
    val screenshotsPolicyLabels = stringArrayResource(R.array.screenshots_policy)
    val screenshotsPolicyOptions = remember(screenshotsPolicyLabels) {
        ScreenshotsPolicy.entries.mapIndexed { index, value ->
            SettingsChoiceOption(
                value = value,
                label = screenshotsPolicyLabels.getOrElse(index) { value.name },
            )
        }
    }

    val activePalette = remember(pureSeedKey) {
        PureSeedPalette.entries.firstOrNull {
            it.key.equals(pureSeedKey, ignoreCase = true) || it.name.equals(pureSeedKey, ignoreCase = true)
        } ?: PureSeedPalette.Default
    }
    val isWallpaperDynamicSupported = remember {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && DynamicColors.isDynamicColorAvailable()
    }
    val availablePalettes = remember(isWallpaperDynamicSupported) {
        buildList {
            addAll(PureSeedPalette.curatedSeeds)
            if (isWallpaperDynamicSupported) {
                add(PureSeedPalette.WALLPAPER_DYNAMIC)
            }
        }
    }
    val wallpaperPreviewSeed = remember(context, isWallpaperDynamicSupported) {
        if (isWallpaperDynamicSupported) {
            runCatching {
                Color(ContextCompat.getColor(context, android.R.color.system_accent1_500))
            }.getOrNull()
        } else {
            null
        }
    }

    val navBottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val mergedContentPadding = PaddingValues(
        start = contentPadding.calculateLeftPadding(layoutDirection) + SettingsContentHorizontalPadding,
        end = contentPadding.calculateRightPadding(layoutDirection) + SettingsContentHorizontalPadding,
        top = contentPadding.calculateTopPadding() + 4.dp,
        bottom = maxOf(contentPadding.calculateBottomPadding(), navBottomInset) + 28.dp,
    )

    val searchTarget = LocalSettingsSearchTarget.current
    LaunchedEffect(searchTarget) {
        // The searched row reveals itself, but only once its group is composed.
        val row = PureSettingsRow.entries.firstOrNull { it.key == searchTarget?.key } ?: return@LaunchedEffect
        listState.scrollToItem(row.group.ordinal)
    }

    LazyColumn(
        state = listState,
        modifier = modifier
            .fillMaxSize()
            .background(settingsScreenBackgroundColor()),
        contentPadding = mergedContentPadding,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // Group 1 · 漫画源与插件 (Items 1–2)
        item(key = "pure_group_sources") {
            SettingsPreferenceGroup(title = stringResource(PureSettingsGroup.SOURCES.titleRes)) {
                row(PureSettingsRow.EXTENSIONS) { title ->
                    SettingsActionPreference(
                        title = title,
                        summary = stringResource(R.string.pure_settings_extensions_summary),
                        iconRes = R.drawable.ic_extension,
                        onClick = { openSettingsDestination(SettingsDestination.UnifiedSources()) },
                    )
                }
                row(PureSettingsRow.SHOW_NSFW) { title ->
                    SettingsSwitchPreference(
                        title = title,
                        summary = stringResource(R.string.pure_settings_show_nsfw_summary),
                        iconRes = R.drawable.ic_nsfw,
                        checked = !isNsfwDisabled,
                        onCheckedChange = { showNsfw ->
                            settings.isNsfwContentDisabled = !showNsfw
                        },
                    )
                }
            }
        }

        // Group 2 · 外观与语言 (Items 3–8)
        item(key = "pure_group_appearance") {
            SettingsPreferenceGroup(title = stringResource(PureSettingsGroup.APPEARANCE.titleRes)) {
                row(PureSettingsRow.THEME) { title ->
                    PureThemeModePreferenceRow(
                        title = title,
                        selectedMode = themeMode,
                        onSelectMode = { mode ->
                            if (settings.theme != mode) {
                                settings.theme = mode
                                AppCompatDelegate.setDefaultNightMode(mode)
                            }
                        },
                    )
                }
                row(PureSettingsRow.PALETTE) { title ->
                    PureMonetPalettePreferenceRow(
                        title = title,
                        palettes = availablePalettes,
                        selectedPalette = activePalette,
                        wallpaperPreviewSeed = wallpaperPreviewSeed,
                        onSelectPalette = { palette ->
                            settings.pureSeedColorKey = palette.key
                        },
                    )
                }
                row(PureSettingsRow.AMOLED) { title ->
                    SettingsSwitchPreference(
                        title = title,
                        summary = stringResource(R.string.pure_settings_amoled_summary),
                        iconRes = R.drawable.ic_palette,
                        checked = isAmoledTheme,
                        onCheckedChange = { settings.isAmoledTheme = it },
                    )
                }
                row(PureSettingsRow.COVER_TINT) { title ->
                    SettingsSwitchPreference(
                        title = title,
                        summary = stringResource(R.string.pure_settings_cover_tint_summary),
                        iconRes = R.drawable.ic_auto_fix,
                        checked = isCoverAdaptiveTintEnabled,
                        onCheckedChange = { settings.isPureCoverAdaptiveTintEnabled = it },
                    )
                }
                row(PureSettingsRow.CONTINUE_BUTTON) { title ->
                    SettingsSwitchPreference(
                        title = title,
                        summary = stringResource(R.string.main_screen_fab_summary),
                        iconRes = R.drawable.ic_shortcut,
                        checked = isMainFabEnabled,
                        onCheckedChange = { settings.isMainFabEnabled = it },
                    )
                }
                row(PureSettingsRow.LANGUAGE) { title ->
                    SettingsChoicePreference(
                        title = title,
                        value = matchAppLocaleTag(appLocaleTag, localeOptions.map { it.value }),
                        options = localeOptions,
                        iconRes = R.drawable.ic_language,
                        onValueChange = { tag ->
                            val locales = LocaleListCompat.forLanguageTags(tag)
                            settings.appLocales = locales
                            AppCompatDelegate.setApplicationLocales(locales)
                        },
                    )
                }
            }
        }

        // Group 3 · 漫画阅读与下载 (Items 9–16)
        item(key = "pure_group_reading_downloads") {
            SettingsPreferenceGroup(title = stringResource(PureSettingsGroup.READING.titleRes)) {
                row(PureSettingsRow.READING_MODE) { title ->
                    PureDefaultReadingModePreferenceRow(
                        title = title,
                        currentMode = defaultReaderMode,
                        onSelectMode = { mode ->
                            settings.prefs.edit { putString(AppSettings.KEY_READER_MODE, mode.name) }
                        },
                    )
                }
                row(PureSettingsRow.DOUBLE_PAGE) { title ->
                    SettingsSwitchPreference(
                        title = title,
                        summary = stringResource(R.string.pure_settings_double_page_summary),
                        iconRes = R.drawable.ic_split_horizontal,
                        checked = isReaderDoublePageEnabled,
                        onCheckedChange = { enabled ->
                            settings.isReaderDoubleOnLandscape = enabled
                            settings.isReaderDoubleOnFoldable = enabled
                        },
                    )
                }
                row(PureSettingsRow.SMART_ZOOM) { title ->
                    SettingsSwitchPreference(
                        title = title,
                        summary = stringResource(R.string.reader_smart_zoom_model_hint),
                        iconRes = R.drawable.ic_zoom_in,
                        checked = isReaderSmartZoomEnabled,
                        onCheckedChange = { settings.isReaderSmartZoomEnabled = it },
                    )
                }
                row(PureSettingsRow.KEEP_SCREEN_ON) { title ->
                    SettingsSwitchPreference(
                        title = title,
                        summary = stringResource(R.string.keep_screen_on_summary),
                        iconRes = R.drawable.ic_battery_outline,
                        checked = isReaderKeepScreenOn,
                        onCheckedChange = { settings.prefs.edit { putBoolean(AppSettings.KEY_READER_SCREEN_ON, it) } },
                    )
                }
                row(PureSettingsRow.VOLUME_BUTTONS) { title ->
                    SettingsSwitchPreference(
                        title = title,
                        summary = stringResource(R.string.switch_pages_volume_buttons_summary),
                        iconRes = R.drawable.ic_volume_up,
                        checked = isReaderVolumeButtonsEnabled,
                        onCheckedChange = {
                            settings.prefs.edit { putBoolean(AppSettings.KEY_READER_VOLUME_BUTTONS, it) }
                        },
                    )
                }
                row(PureSettingsRow.BACKGROUND_UPDATES) { title ->
                    SettingsSwitchPreference(
                        title = title,
                        summary = stringResource(R.string.pure_settings_background_updates_summary),
                        iconRes = R.drawable.ic_updated,
                        checked = isTrackerEnabled,
                        onCheckedChange = { settings.isTrackerEnabled = it },
                    )
                }
                row(PureSettingsRow.WIFI_ONLY_DOWNLOADS) { title ->
                    SettingsSwitchPreference(
                        title = title,
                        summary = stringResource(R.string.pure_settings_wifi_only_download_summary),
                        iconRes = R.drawable.ic_wifi,
                        checked = downloadMeteredPolicy == TriStateOption.DISABLED,
                        onCheckedChange = { wifiOnly ->
                            settings.allowDownloadOnMeteredNetwork = if (wifiOnly) {
                                TriStateOption.DISABLED
                            } else {
                                TriStateOption.ENABLED
                            }
                        },
                    )
                }
                row(PureSettingsRow.DOWNLOADS) { title ->
                    SettingsActionPreference(
                        title = title,
                        summary = stringResource(R.string.pure_settings_download_location_summary),
                        iconRes = R.drawable.ic_download,
                        onClick = { openSettingsDestination(SettingsDestination.DownloadsSettings) },
                    )
                }
            }
        }

        // Group 4 · 数据与追踪 (Items 17–20)
        item(key = "pure_group_data_tracking") {
            SettingsPreferenceGroup(title = stringResource(PureSettingsGroup.DATA.titleRes)) {
                row(PureSettingsRow.LOCAL_BACKUP) { title ->
                    SettingsActionPreference(
                        title = title,
                        summary = stringResource(R.string.pure_settings_local_backup_summary),
                        iconRes = R.drawable.ic_backup_restore,
                        onClick = { openSettingsDestination(SettingsDestination.BackupsSettings) },
                    )
                }
                row(PureSettingsRow.CLOUD_SYNC) { title ->
                    SettingsActionPreference(
                        title = title,
                        summary = stringResource(R.string.pure_settings_cloud_sync_summary),
                        iconRes = R.drawable.ic_sync,
                        onClick = { openSettingsDestination(SettingsDestination.SyncSettings) },
                    )
                }
                row(PureSettingsRow.TRACKING_ACCOUNTS) { title ->
                    SettingsActionPreference(
                        title = title,
                        summary = stringResource(R.string.pure_settings_tracking_accounts_summary),
                        iconRes = R.drawable.ic_user,
                        onClick = { openSettingsDestination(SettingsDestination.UsersSettings) },
                    )
                }
                row(PureSettingsRow.CLEAR_CACHE) { title ->
                    SettingsActionPreference(
                        title = title,
                        summary = stringResource(R.string.pure_settings_clear_cache_summary),
                        iconRes = R.drawable.ic_delete,
                        onClick = { openSettingsDestination(SettingsDestination.DataCleanupSettings) },
                    )
                }
            }
        }

        // Group 5 · 隐私与关于 (Items 21–23)
        item(key = "pure_group_privacy_about") {
            SettingsPreferenceGroup(title = stringResource(PureSettingsGroup.PRIVACY.titleRes)) {
                row(PureSettingsRow.APP_LOCK) { title ->
                    SettingsSwitchPreference(
                        title = title,
                        summary = stringResource(R.string.pure_settings_app_lock_summary),
                        iconRes = R.drawable.ic_lock,
                        checked = isAppProtected,
                        onCheckedChange = { enabled ->
                            if (enabled) {
                                context.startActivity(Intent(context, ProtectSetupActivity::class.java))
                            } else {
                                settings.appPassword = null
                            }
                        },
                    )
                }
                row(PureSettingsRow.SCREENSHOTS) { title ->
                    SettingsChoicePreference(
                        title = title,
                        value = screenshotsPolicy,
                        options = screenshotsPolicyOptions,
                        iconRes = R.drawable.ic_data_privacy,
                        onValueChange = { settings.screenshotsPolicy = it },
                    )
                }
                row(PureSettingsRow.ABOUT) { title ->
                    SettingsActionPreference(
                        title = title,
                        summary = stringResource(
                            R.string.pure_settings_about_summary,
                            BuildConfig.VERSION_NAME,
                        ),
                        iconRes = R.drawable.ic_info_outline,
                        onClick = { openSettingsDestination(SettingsDestination.AboutSettings) },
                    )
                }
            }
        }
    }
}

private fun SettingsItemGroupScope.row(row: PureSettingsRow, content: @Composable (title: String) -> Unit) =
    item(searchKey = row.key) { content(stringResource(row.titleRes)) }

private data class PureSegmentOption<T>(
    val value: T,
    val label: String,
    val icon: ImageVector? = null,
)

/**
 * The option to show for a stored language that is no longer offered: resources then resolve through the same
 * language (en-GB reads the default English), or through the system languages when nothing matches.
 */
internal fun matchAppLocaleTag(stored: String, options: List<String>): String = when {
    stored in options -> stored
    else -> {
        val language = Locale.forLanguageTag(stored).language
        options.firstOrNull { it.isNotEmpty() && Locale.forLanguageTag(it).language == language }.orEmpty()
    }
}

@Composable
private fun PureThemeModePreferenceRow(
    title: String,
    selectedMode: Int,
    onSelectMode: (Int) -> Unit,
) {
    val options = listOf(
        PureSegmentOption(
            value = AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM,
            label = stringResource(R.string.pure_settings_theme_system),
            icon = Icons.Rounded.SettingsBrightness,
        ),
        PureSegmentOption(
            value = AppCompatDelegate.MODE_NIGHT_NO,
            label = stringResource(R.string.pure_settings_theme_light),
            icon = Icons.Rounded.LightMode,
        ),
        PureSegmentOption(
            value = AppCompatDelegate.MODE_NIGHT_YES,
            label = stringResource(R.string.pure_settings_theme_dark),
            icon = Icons.Rounded.DarkMode,
        ),
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
        PureConnectedSegmentRow(
            options = options,
            selectedValue = selectedMode,
            onSelected = onSelectMode,
        )
    }
}

/** The default reading modes Pure offers, in display order. */
internal val PURE_DEFAULT_READING_MODES = listOf(ReaderMode.REVERSED, ReaderMode.STANDARD, ReaderMode.WEBTOON)

/**
 * The offered mode to highlight for a stored default. Modes only the full app offers read as left to right, the way
 * the Pure reader's own mode sheet shows them; the stored value stays until the reader picks another one.
 */
internal fun pureDefaultReadingMode(stored: ReaderMode): ReaderMode =
    if (stored in PURE_DEFAULT_READING_MODES) stored else ReaderMode.STANDARD

@Composable
private fun PureDefaultReadingModePreferenceRow(
    title: String,
    currentMode: ReaderMode,
    onSelectMode: (ReaderMode) -> Unit,
) {
    val options = PURE_DEFAULT_READING_MODES.map { mode ->
        PureSegmentOption(
            value = mode,
            label = stringResource(
                when (mode) {
                    ReaderMode.REVERSED -> R.string.pure_settings_direction_rtl
                    ReaderMode.WEBTOON -> R.string.pure_reader_mode_webtoon
                    else -> R.string.pure_settings_direction_ltr
                },
            ),
        )
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = stringResource(R.string.pure_settings_reading_mode_summary),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        PureConnectedSegmentRow(
            options = options,
            selectedValue = pureDefaultReadingMode(currentMode),
            onSelected = onSelectMode,
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun <T> PureConnectedSegmentRow(
    options: List<PureSegmentOption<T>>,
    selectedValue: T,
    onSelected: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        // A label that needs a second line makes the whole row taller, so the segments stay aligned.
        modifier = modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        options.forEachIndexed { index, option ->
            val isSelected = option.value == selectedValue
            val shape = when {
                options.size == 1 -> RoundedCornerShape(16.dp)
                isSelected -> RoundedCornerShape(16.dp)
                index == 0 -> RoundedCornerShape(
                    topStart = 16.dp,
                    bottomStart = 16.dp,
                    topEnd = 6.dp,
                    bottomEnd = 6.dp,
                )
                index == options.lastIndex -> RoundedCornerShape(
                    topStart = 6.dp,
                    bottomStart = 6.dp,
                    topEnd = 16.dp,
                    bottomEnd = 16.dp,
                )
                else -> RoundedCornerShape(6.dp)
            }
            val containerColor by animateColorAsState(
                targetValue = if (isSelected) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                },
                animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
                label = "pure_segment_bg",
            )
            val contentColor by animateColorAsState(
                targetValue = if (isSelected) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
                label = "pure_segment_fg",
            )
            Surface(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 42.dp)
                    .fillMaxHeight()
                    .clip(shape)
                    .semantics {
                        role = Role.RadioButton
                        selected = isSelected
                    }
                    .clickable { onSelected(option.value) },
                shape = shape,
                color = containerColor,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    if (option.icon != null) {
                        Icon(
                            imageVector = option.icon,
                            contentDescription = null,
                            tint = contentColor,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                    }
                    Text(
                        text = option.label,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                        color = contentColor,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun PureMonetPalettePreferenceRow(
    title: String,
    palettes: List<PureSeedPalette>,
    selectedPalette: PureSeedPalette,
    wallpaperPreviewSeed: Color?,
    onSelectPalette: (PureSeedPalette) -> Unit,
) {
    val context = LocalContext.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = selectedPalette.displayLabel(context),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            palettes.forEach { palette ->
                val label = palette.displayLabel(context)
                val swatchColor = palette.resolvedSeedColor(wallpaperPreviewSeed)
                PureSeedSwatchItem(
                    color = swatchColor,
                    isDynamicWallpaper = palette.isDynamicWallpaper,
                    selected = palette == selectedPalette,
                    label = label,
                    onClick = { onSelectPalette(palette) },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PureSeedSwatchItem(
    color: Color,
    isDynamicWallpaper: Boolean,
    selected: Boolean,
    label: String,
    onClick: () -> Unit,
) {
    val ringColor = MaterialTheme.colorScheme.primary
    val innerScale by animateFloatAsState(
        targetValue = if (selected) 0.86f else 1f,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "pure_swatch_scale",
    )
    val ringScale by animateFloatAsState(
        targetValue = if (selected) 1f else 0.72f,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "pure_swatch_ring_scale",
    )
    val iconTint = if (color.luminance() > 0.55f) Color(0xFF1A1A1A) else Color.White

    Box(
        modifier = Modifier
            .size(46.dp)
            .semantics {
                contentDescription = label
                role = Role.RadioButton
                this.selected = selected
            }
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            // Expressive 10-lobe scalloped active ring around the chosen Monet HCT seed.
            Canvas(
                modifier = Modifier
                    .size(46.dp)
                    .scale(ringScale),
            ) {
                val cx = size.width / 2f
                val cy = size.height / 2f
                val strokeWidth = 2.2.dp.toPx()
                val baseRadius = (size.minDimension / 2f) - strokeWidth - 0.8.dp.toPx()
                val amplitude = 1.9.dp.toPx()
                val lobes = 10
                val steps = 120
                val path = Path()
                for (i in 0..steps) {
                    val angle = (2.0 * PI * i) / steps
                    val radius = baseRadius + amplitude * cos(lobes * angle).toFloat()
                    val x = cx + radius * cos(angle).toFloat()
                    val y = cy + radius * sin(angle).toFloat()
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                path.close()
                drawPath(
                    path = path,
                    color = ringColor,
                    style = Stroke(width = strokeWidth),
                )
            }
        }
        Box(
            modifier = Modifier
                .size(36.dp)
                .scale(innerScale)
                .clip(CircleShape)
                .background(color),
            contentAlignment = Alignment.Center,
        ) {
            when {
                selected -> Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(18.dp),
                )
                isDynamicWallpaper -> Icon(
                    imageVector = Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

private fun PureSeedPalette.displayLabel(context: Context): String = context.getString(
    when (this) {
        PureSeedPalette.WARM_TERRACOTTA -> R.string.pure_palette_warm_terracotta
        PureSeedPalette.SUNSET_GOLD -> R.string.pure_palette_sunset_gold
        PureSeedPalette.TOTORO_SAGE -> R.string.pure_palette_totoro_sage
        PureSeedPalette.COBALT_BLUE -> R.string.pure_palette_cobalt_blue
        PureSeedPalette.PLUM_BERRY -> R.string.pure_palette_plum_berry
        PureSeedPalette.WALLPAPER_DYNAMIC -> R.string.pure_palette_wallpaper_dynamic
    },
)
