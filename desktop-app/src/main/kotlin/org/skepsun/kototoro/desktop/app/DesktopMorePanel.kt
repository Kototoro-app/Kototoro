package org.skepsun.kototoro.desktop.app

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.skepsun.kototoro.core.appearance.VisualPreferenceKeys
import org.skepsun.kototoro.core.appearance.VisualPreset
import org.skepsun.kototoro.core.appearance.VisualPresets
import org.skepsun.kototoro.core.ui.settings.SettingsGroup
import org.skepsun.kototoro.core.ui.settings.SettingsRowDivider
import org.skepsun.kototoro.core.ui.settings.SettingsSectionHeader
import org.skepsun.kototoro.core.ui.settings.SettingsValueRow
import org.skepsun.kototoro.core.ui.theme.LocalInterfaceStyleTokens
import org.skepsun.kototoro.settings.compose.SettingsIconTone
import org.skepsun.kototoro.settings.compose.SettingsLeadingIcon
import org.skepsun.kototoro.settings.compose.SettingsMaterialIcons

/**
 * Android's "更多" tab, as a master-detail page on the desktop: the sections sit on the left and their entries on the
 * right; opening an entry keeps the section's entries on the left as the level-2 master list, and settings pages are
 * shown in place instead of taking the whole window. Entries that have no page of their own (extensions, downloads,
 * backups, the browser) stay actions and open their screen; the left bar returns to the sections as they do.
 */
@Composable
internal fun DesktopMorePanel(controller: DesktopController, enabled: Boolean, onExitRequest: () -> Unit = {}) {
    val state by controller.state.collectAsState()
    var dialog by remember { mutableStateOf<DesktopMoreDialog?>(null) }
    var section by rememberSaveable { mutableStateOf(DesktopMoreSection.CONTENT) }
    var opened by rememberSaveable { mutableStateOf<DesktopMoreEntry?>(null) }
    // The levels a page opened inside the entry. The column draws the last one; "‹ back" pops it, so any page that
    // offers a list can keep drilling down without the stack being capped at a fixed depth.
    var trail by rememberSaveable(stateSaver = moreTrailSaver) {
        mutableStateOf<List<MoreSubTarget>>(emptyList())
    }

    val open: (DesktopMoreEntry) -> Unit = { entry ->
        if (entry.isAction) {
            // An action leaves this page; the left bar is level one again when the reader comes back.
            opened = null
            when (entry) {
                DesktopMoreEntry.EXTENSIONS -> controller.showExtensions()
                DesktopMoreEntry.DOWNLOADS -> controller.showDownloads()
                DesktopMoreEntry.BACKUPS -> controller.showBackups()
                DesktopMoreEntry.BROWSER -> controller.browser()
                else -> Unit
            }
        } else {
            opened = entry
        }
    }
    val topInset = Modifier.padding(top = LocalDesktopTopInset.current)
    // Read here, in composition: the AnimatedContent transitionSpec is not composable in this Compose version.
    val siblingShiftPx = with(LocalDensity.current) { MoreSiblingShift.roundToPx() }

    if (LocalDesktopWindowWidth.current >= 1000.dp) {
        Row(Modifier.fillMaxSize().then(topInset).testTag("settings-two-pane")) {
            Box(Modifier.width(MorePaneWidth).fillMaxHeight()) {
                AnimatedContent(
                    targetState = opened,
                    modifier = Modifier.fillMaxSize().clipToBounds(),
                    transitionSpec = {
                        if (initialState == null && targetState != null) {
                            // The section list slides left while the entry list arrives from the left.
                            (fadeIn(tween(MoreLevelDuration)) + slideInHorizontally(tween(MoreLevelDuration)) { -it }) togetherWith
                                (fadeOut(tween(MoreLevelDuration)) + slideOutHorizontally(tween(MoreLevelDuration)) { -it })
                        } else if (initialState != null && targetState == null) {
                            (fadeIn(tween(MoreLevelDuration)) + slideInHorizontally(tween(MoreLevelDuration)) { -it }) togetherWith
                                (fadeOut(tween(MoreLevelDuration)) + slideOutHorizontally(tween(MoreLevelDuration)) { it })
                        } else {
                            fadeIn(tween(MoreLevelDuration)) togetherWith fadeOut(tween(MoreLevelDuration))
                        }
                    },
                    label = "more-master",
                ) { entry ->
                    if (entry == null) {
                        DesktopMoreSectionList(section, enabled) { section = it }
                    } else {
                        DesktopMoreEntryList(entry.section, entry, enabled, onBack = { opened = null }, onOpen = open)
                    }
                }
            }
            Box(Modifier.width(1.dp).fillMaxHeight().background(MaterialTheme.colorScheme.outlineVariant))
            // The page already ends at the rail inset (`pageInsets`), so the detail pane must not inset again.
            Box(Modifier.weight(1f).fillMaxHeight()) {
                AnimatedContent(
                    targetState = opened,
                    modifier = Modifier.fillMaxSize().clipToBounds(),
                    transitionSpec = {
                        val initial = initialState
                        val target = targetState
                        if (initial == null && target != null) {
                            // The section's entries and the entry page meet from the left.
                            (fadeIn(tween(MoreLevelDuration)) + slideInHorizontally(tween(MoreLevelDuration)) { -it / 3 }) togetherWith
                                (fadeOut(tween(MoreLevelDuration)) + slideOutHorizontally(tween(MoreLevelDuration)) { it / 3 })
                        } else if (initial != null && target == null) {
                            (fadeIn(tween(MoreLevelDuration)) + slideInHorizontally(tween(MoreLevelDuration)) { it / 3 }) togetherWith
                                (fadeOut(tween(MoreLevelDuration)) + slideOutHorizontally(tween(MoreLevelDuration)) { -it / 3 })
                        } else if (initial != null && target != null) {
                            // Sibling entries: a short directional fade, up for the entry above and down for the one below.
                            if (target.ordinal < initial.ordinal) {
                                (fadeIn(tween(MoreSiblingDuration)) + slideInVertically(tween(MoreSiblingDuration)) { siblingShiftPx }) togetherWith
                                    (fadeOut(tween(MoreSiblingDuration)) + slideOutVertically(tween(MoreSiblingDuration)) { -siblingShiftPx })
                            } else {
                                (fadeIn(tween(MoreSiblingDuration)) + slideInVertically(tween(MoreSiblingDuration)) { -siblingShiftPx }) togetherWith
                                    (fadeOut(tween(MoreSiblingDuration)) + slideOutVertically(tween(MoreSiblingDuration)) { siblingShiftPx })
                            }
                        } else {
                            fadeIn(tween(MoreLevelDuration)) togetherWith fadeOut(tween(MoreLevelDuration))
                        }
                    },
                    label = "more-detail",
                ) { entry ->
                    if (entry == null) {
                        DesktopMoreSectionBody(section, enabled, open)
                    } else {
                        DesktopMoreInlinePane(entry, controller, state, enabled, onExitRequest) { dialog = it }
                    }
                }
            }
        }
    } else if (opened == null) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).then(topInset)
            .padding(horizontal = 24.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            DesktopMoreSection.entries.forEach { candidate ->
                DesktopMoreSectionBodyContent(candidate, enabled, open)
            }
        }
    } else {
        val entry = opened!!
        Column(Modifier.fillMaxSize().then(topInset)) {
            DesktopMoreLevelHeader(entry, onBack = { opened = null }, backTag = "more-back",
                trailing = if (entry == DesktopMoreEntry.CRASH_LOGS) {
                    { TextButton(onClick = { controller.clearCrashLogs() }, enabled = enabled, modifier = Modifier.testTag("crash-logs-clear")) {
                        Text(AndroidStrings["clear"])
                    } }
                } else null)
            Box(Modifier.weight(1f).fillMaxWidth()) {
                DesktopMoreInlineContent(entry, controller, state, enabled, onExitRequest) { dialog = it }
            }
        }
    }
    DesktopMoreDialogs(controller, state, enabled, dialog) { dialog = it }
}

private val MoreLevelDuration = 180
private val MoreSiblingDuration = 170
private val MoreSiblingShift = 14.dp

/** The width of the left list column; a name for the number the master-detail split has always used. */
private val MorePaneWidth = 280.dp

/** The level-1 half of the page: the three sections, each one a row with the selection container behind it. */
@Composable
private fun DesktopMoreSectionList(selected: DesktopMoreSection, enabled: Boolean, onSelect: (DesktopMoreSection) -> Unit) {
    val tokens = LocalInterfaceStyleTokens.current
    val isIosStyle = LocalDesktopInterfaceStyle.current == DesktopInterfaceStyle.IOS
    // The right pane opens on a 14 sp/20 dp line inset 8 dp (SettingsSectionHeader at 8 + its leading), so its first
    // baseline sits at 22.8 dp. This list's 16 sp/24 dp line starts after the row's 12 dp padding, giving a baseline at
    // top + 12 + 17.5 dp: matching 22.8 dp needs a negative inset, so text baselines cannot be aligned with padding.
    // 16 dp is used here instead so the selection container keeps clear of the window edge; the level below uses the
    // same value so both left levels start on one line.
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())
        .padding(start = 24.dp, end = 24.dp, top = 16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        DesktopMoreSection.entries.forEach { candidate ->
            val isSelected = candidate == selected
            val background by animateColorAsState(
                if (isSelected) {
                    // Same two-branch rule as the navigation rail: the accent indicator on iOS, the Material
                    // container colour otherwise.
                    if (isIosStyle) MaterialTheme.colorScheme.onSurface.copy(alpha = .10f)
                    else MaterialTheme.colorScheme.secondaryContainer
                } else Color.Transparent,
                tween(MoreLevelDuration),
                label = "more-section-selection",
            )
            Row(Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(tokens.sectionCornerRadius))
                .background(background)
                .clickable(enabled = enabled) { onSelect(candidate) }
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .testTag("settings-section:${candidate.name}"),
                verticalAlignment = Alignment.CenterVertically) {
                Text(desktopMoreSectionLabel(candidate), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium,
                    color = selectedContentColor(isSelected, isIosStyle))
            }
        }
    }
}

/** The level-2 half of the left bar: "‹ Sections" then the open section's entries, the current one highlighted. */
@Composable
private fun DesktopMoreEntryList(
    section: DesktopMoreSection,
    selected: DesktopMoreEntry,
    enabled: Boolean,
    onBack: () -> Unit,
    onOpen: (DesktopMoreEntry) -> Unit,
) {
    val tokens = LocalInterfaceStyleTokens.current
    val isIosStyle = LocalDesktopInterfaceStyle.current == DesktopInterfaceStyle.IOS
    // Same top inset as the level-1 list above, so both left levels keep their first row on one line. The back row's
    // 14 sp/20 dp text lands lower than the breadcrumb's first baseline; a negative inset would be needed to meet it
    // exactly, so the two columns share the 16 dp inset instead.
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())
        .padding(start = 24.dp, end = 24.dp, top = 16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(tokens.sectionCornerRadius))
            .clickable(enabled = enabled, onClick = onBack)
            .padding(vertical = 12.dp)
            .testTag("more-back"),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource("icons/ic_arrow_forward.svg"), desktopText("common.back"), tint = Ink,
                modifier = Modifier.size(18.dp).graphicsLayer(scaleX = -1f))
            Spacer(Modifier.width(4.dp))
            Text(desktopText("more.sections"), style = MaterialTheme.typography.bodyMedium, color = Ink,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        DesktopMoreEntry.entries.filter { it.section == section }.forEach { candidate ->
            val isSelected = candidate == selected
            val background by animateColorAsState(
                if (isSelected) {
                    if (isIosStyle) MaterialTheme.colorScheme.onSurface.copy(alpha = .10f)
                    else MaterialTheme.colorScheme.secondaryContainer
                } else Color.Transparent,
                tween(MoreLevelDuration),
                label = "more-entry-selection",
            )
            Row(Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(tokens.sectionCornerRadius))
                .background(background)
                .clickable(enabled = enabled) { onOpen(candidate) }
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .testTag("more-entry:${candidate.name}"),
                verticalAlignment = Alignment.CenterVertically) {
                candidate.icon?.let { icon ->
                    SettingsLeadingIcon(
                        imageVector = SettingsMaterialIcons.Settings,
                        icon = painterResource(icon),
                        tone = SettingsIconTone.SECONDARY,
                    )
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(candidate.title, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium,
                        color = selectedContentColor(isSelected, isIosStyle))
                    candidate.summary?.let { summary ->
                        Text(summary, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2,
                            overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

/** The rail's content colours: the accent on iOS, the container's content on Material. */
@Composable
private fun selectedContentColor(isSelected: Boolean, isIosStyle: Boolean): Color = when {
    !isSelected -> MaterialTheme.colorScheme.onSurface
    isIosStyle -> MaterialTheme.colorScheme.primary
    else -> MaterialTheme.colorScheme.onSecondaryContainer
}

/** The level-1 right pane: the selected section's entries, one card each, as the old full page drew them. */
@Composable
private fun DesktopMoreSectionBody(
    section: DesktopMoreSection,
    enabled: Boolean,
    onOpen: (DesktopMoreEntry) -> Unit,
) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        DesktopMoreSectionBodyContent(section, enabled, onOpen)
    }
}

@Composable
private fun DesktopMoreSectionBodyContent(
    section: DesktopMoreSection,
    enabled: Boolean,
    onOpen: (DesktopMoreEntry) -> Unit,
) {
    SettingsSectionHeader(desktopMoreSectionLabel(section))
    val entries = DesktopMoreEntry.entries.filter { it.section == section }
    if (section == DesktopMoreSection.ABOUT) {
        // Android's about page keeps the support links in their own group; the browser tooling sits below them.
        DesktopMoreEntryGroup(entries.filter { it != DesktopMoreEntry.BROWSER }, enabled, onOpen)
        SettingsSectionHeader(desktopText("more.advancedTools"))
        DesktopMoreEntryGroup(entries.filter { it == DesktopMoreEntry.BROWSER }, enabled, onOpen)
    } else {
        DesktopMoreEntryGroup(entries, enabled, onOpen)
    }
}

@Composable
private fun DesktopMoreEntryGroup(entries: List<DesktopMoreEntry>, enabled: Boolean, onOpen: (DesktopMoreEntry) -> Unit) {
    SettingsGroup {
        entries.forEachIndexed { index, entry ->
            if (index > 0) SettingsRowDivider()
            SettingsValueRow(entry.title, entry.summary, null, enabled, { onOpen(entry) },
                testTag = entry.testTag, leadingIcon = entry.icon?.let { painterResource(it) })
        }
    }
}

/** The level-2 right pane: breadcrumb, then the entry's content without a header or back arrow of its own. */
@Composable
private fun DesktopMoreInlinePane(
    entry: DesktopMoreEntry,
    controller: DesktopController,
    state: DesktopAppState,
    enabled: Boolean,
    onExitRequest: () -> Unit,
    onDialog: (DesktopMoreDialog) -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        DesktopMoreBreadcrumb(entry, trailing = if (entry == DesktopMoreEntry.CRASH_LOGS) {
            // The crash-log page keeps no bar in place; its only action (and the list's summary) lives here.
            { TextButton(onClick = { controller.clearCrashLogs() }, enabled = enabled, modifier = Modifier.testTag("crash-logs-clear")) {
                Text(AndroidStrings["clear"])
            } }
        } else null)
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            DesktopMoreInlineContent(entry, controller, state, enabled, onExitRequest, onDialog)
        }
    }
}

@Composable
private fun DesktopMoreLevelHeader(
    entry: DesktopMoreEntry,
    onBack: () -> Unit,
    backTag: String,
    trailing: (@Composable () -> Unit)? = null,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onBack)
            .padding(horizontal = 24.dp, vertical = 12.dp)
            .testTag(backTag),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource("icons/ic_arrow_forward.svg"), desktopText("common.back"), tint = Ink,
                modifier = Modifier.size(18.dp).graphicsLayer(scaleX = -1f))
            Spacer(Modifier.width(4.dp))
            Text(desktopText("more.sections"), style = MaterialTheme.typography.bodyMedium, color = Ink)
        }
        DesktopMoreBreadcrumb(entry, trailing)
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable
private fun DesktopMoreBreadcrumb(entry: DesktopMoreEntry, trailing: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 6.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(desktopMoreSectionLabel(entry.section), style = MaterialTheme.typography.bodyMedium, color = Muted,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text("›", style = MaterialTheme.typography.bodyMedium, color = Muted)
        Text(entry.title, style = MaterialTheme.typography.titleSmall, color = Ink,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (trailing != null) {
            Spacer(Modifier.weight(1f))
            trailing()
        }
    }
}

/**
 * The entry's own page. Settings screens are drawn in place; each keeps its own scrolling and drops the shell header,
 * so the breadcrumb above is the only chrome. The actions never reach here.
 */
@Composable
private fun DesktopMoreInlineContent(
    entry: DesktopMoreEntry,
    controller: DesktopController,
    state: DesktopAppState,
    enabled: Boolean,
    onExitRequest: () -> Unit,
    onDialog: (DesktopMoreDialog) -> Unit,
) {
    when (entry) {
        DesktopMoreEntry.READER_SETTINGS -> Box(Modifier.fillMaxSize().padding(horizontal = 24.dp)) {
            DesktopReaderSettingsPage(controller, state)
        }
        DesktopMoreEntry.PLAYBACK -> Box(Modifier.fillMaxSize().padding(horizontal = 24.dp)) {
            DesktopPlaybackSettingsPage(controller, state)
        }
        DesktopMoreEntry.SOURCES -> Box(Modifier.fillMaxSize().padding(horizontal = 24.dp)) {
            DesktopSourceSettingsPage(controller, state)
        }
        DesktopMoreEntry.STORAGE -> Box(Modifier.fillMaxSize().padding(horizontal = 24.dp)) {
            DesktopStorageSettingsPage(controller, state)
        }
        DesktopMoreEntry.SERVICES -> Box(Modifier.fillMaxSize().padding(horizontal = 24.dp)) {
            DesktopServicesPage(controller, state)
        }
        DesktopMoreEntry.DOWNLOAD_SETTINGS -> Box(Modifier.fillMaxSize().padding(horizontal = 24.dp)) {
            DesktopDownloadSettingsPage(controller, state)
        }
        DesktopMoreEntry.NAV_CONFIG -> Box(Modifier.fillMaxSize().padding(horizontal = 24.dp)) {
            DesktopNavigationConfigPage(controller, state)
        }
        DesktopMoreEntry.APPEARANCE -> DesktopMoreAppearance(controller, state, enabled, onDialog)
        DesktopMoreEntry.APP_UPDATES -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp)) {
            DesktopAppUpdateSection(controller, state, enabled, onExitRequest, showTitle = false)
        }
        DesktopMoreEntry.CRASH_LOGS -> Box(Modifier.fillMaxSize().padding(horizontal = 24.dp)) {
            DesktopCrashLogsPage(controller, state, inline = true)
        }
        DesktopMoreEntry.SUPPORT -> DesktopMoreSupportLinks(controller, enabled)
        DesktopMoreEntry.EXTENSIONS, DesktopMoreEntry.DOWNLOADS, DesktopMoreEntry.BACKUPS,
        DesktopMoreEntry.BROWSER -> Unit
    }
}

/** Android's appearance group: the visual preset, the theme/style/language pickers and the glass switch. */
@Composable
private fun DesktopMoreAppearance(
    controller: DesktopController,
    state: DesktopAppState,
    enabled: Boolean,
    onDialog: (DesktopMoreDialog) -> Unit,
) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SettingsGroup {
            // One press for a coherent look, above the fine-grained rows it writes: the dialog lists the exact theme
            // and interface style each preset sets, and the row below takes it back.
            SettingsValueRow(
                desktopText("more.visualPreset"),
                desktopText("more.visualPresetDetail"),
                VisualPresets.byId(state.visualPreset)?.let { desktopText(it.titleKey) }
                    ?: desktopText("visualPreset.none"),
                enabled,
                { onDialog(DesktopMoreDialog.VISUAL_PRESET) },
                testTag = "visual-preset",
            )
            val undo = state.visualPresetUndo
            if (undo != null) {
                SettingsRowDivider()
                SettingsValueRow(
                    desktopText("visualPreset.undo"),
                    desktopText(
                        "visualPreset.undoDetail",
                        undo[VisualPreferenceKeys.INTERFACE_STYLE]?.let { name ->
                            DesktopInterfaceStyle.entries.firstOrNull { it.name == name }?.title
                        } ?: "",
                    ),
                    null,
                    enabled,
                    { controller.undoVisualPreset() },
                    testTag = "visual-preset-undo",
                )
            }
            SettingsRowDivider()
            SettingsValueRow(desktopText("more.theme"), null, state.appearance.title, enabled,
                { onDialog(DesktopMoreDialog.THEME) }, testTag = "appearance")
            SettingsRowDivider()
            SettingsValueRow(desktopText("more.interfaceStyle"), null, state.interfaceStyle.title, enabled,
                { onDialog(DesktopMoreDialog.INTERFACE_STYLE) }, testTag = "interface-style")
            SettingsRowDivider()
            SettingsValueRow(desktopText("glass.title"), desktopText("glass.moreSummary"), null, enabled,
                { controller.showGlassSettings() }, testTag = "glass-settings-open")
            SettingsRowDivider()
            SettingsValueRow(desktopText("more.language"), desktopText("more.languageDetail"),
                state.language?.let { tag -> DesktopLanguages.bundled.firstOrNull { it.tag == tag }?.nativeName ?: tag }
                    ?: desktopText("more.languageSystem"),
                enabled, { onDialog(DesktopMoreDialog.LANGUAGE) }, testTag = "language")
        }
        DesktopTrackerSettings(controller, state, enabled)
    }
}

/** Android's support group: the same published URLs, each row opening the system browser. */
@Composable
private fun DesktopMoreSupportLinks(controller: DesktopController, enabled: Boolean) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SettingsGroup {
            val links = remember { desktopAboutLinks() }
            links.forEachIndexed { index, link ->
                if (index > 0) SettingsRowDivider()
                SettingsValueRow(link.title, link.url, null, enabled && link.openable,
                    { controller.openExternalUrl(link.title, link.url) },
                    testTag = "about-link:${link.key}")
            }
        }
    }
}

@Composable
private fun DesktopMoreDialogs(
    controller: DesktopController,
    state: DesktopAppState,
    enabled: Boolean,
    dialog: DesktopMoreDialog?,
    onDialog: (DesktopMoreDialog?) -> Unit,
) {
    when (dialog) {
        DesktopMoreDialog.VISUAL_PRESET -> DesktopChoiceSettingsDialog(
            title = desktopText("more.visualPreset"),
            summary = desktopText("more.visualPresetDetail"),
            bodyTag = "visual-preset-dialog",
            optionTagPrefix = "visual-preset",
            // The label carries the preview: what the preset sets is visible before anything is written.
            options = VisualPresets.all.map { preset -> visualPresetLabel(preset) to preset.id },
            selected = state.visualPreset,
            enabled = enabled,
            onPick = { id -> controller.applyVisualPreset(id); onDialog(null) },
            onDismiss = { onDialog(null) },
        )
        DesktopMoreDialog.THEME -> DesktopChoiceSettingsDialog(
            title = desktopText("more.theme"),
            summary = null,
            bodyTag = "appearance-dialog",
            optionTagPrefix = "appearance",
            options = DesktopAppearance.entries.map { it.title to it.name },
            selected = state.appearance.name,
            enabled = enabled,
            onPick = { name -> controller.appearance(DesktopAppearance.valueOf(name)); onDialog(null) },
            onDismiss = { onDialog(null) },
        )
        DesktopMoreDialog.INTERFACE_STYLE -> DesktopChoiceSettingsDialog(
            title = desktopText("more.interfaceStyle"),
            summary = null,
            bodyTag = "interface-style-dialog",
            optionTagPrefix = "interface-style",
            options = DesktopInterfaceStyle.entries.map { it.title to it.name },
            selected = state.interfaceStyle.name,
            enabled = enabled,
            onPick = { name -> controller.interfaceStyle(DesktopInterfaceStyle.valueOf(name)); onDialog(null) },
            onDismiss = { onDialog(null) },
        )
        DesktopMoreDialog.LANGUAGE -> DesktopChoiceSettingsDialog(
            title = desktopText("more.language"),
            summary = desktopText("more.languageDetail"),
            bodyTag = "language-dialog",
            optionTagPrefix = "language",
            options = listOf(desktopText("more.languageSystem") to "system") +
                DesktopLanguages.bundled.map { it.nativeName to it.tag },
            selected = state.language ?: "system",
            enabled = enabled,
            onPick = { tag -> controller.language(tag.takeUnless { it == "system" }); onDialog(null) },
            onDismiss = { onDialog(null) },
        )
        null -> Unit
    }
}

/**
 * What the left column draws. [Sections] and [Entries] are the fixed two levels; [Deeper] is the top of the stack a
 * page pushed, so its depth grows with the stack instead of stopping at a third level. [key] names the level, not the
 * selected row: changing the selection must not replay the level transition.
 */
private sealed interface MoreLeftState {
    val depth: Int
    val key: Int

    data object Sections : MoreLeftState {
        override val depth = 0
        override val key = 0
    }

    data class Entries(val entry: DesktopMoreEntry) : MoreLeftState {
        override val depth = 1
        override val key = 1 + entry.ordinal
    }

    data class Deeper(
        val entry: DesktopMoreEntry,
        val target: MoreSubTarget,
        val level: Int,
        /** The upper level's name, printed by "‹ <name>". */
        val backLabel: String,
    ) : MoreLeftState {
        override val depth = level + 1
        override val key = 100 + level * 10 + target.kind.ordinal
    }
}

/** A row a deeper level offers; the same shape for every page that supplies a list. */
private data class MoreLevelRow(
    val key: String,
    val title: String,
    val summary: String? = null,
    val icon: String? = null,
    val testTag: String,
)

/**
 * A level below the entry list. A page pushes one by calling its `onOpenSource`-style callback; the More shell does not
 * need to know how the page drew the list, only that a row was chosen.
 */
private sealed interface MoreSubTarget {
    val key: String
    val kind: MoreSubKind

    /** The name of this level; a level pushed on top of it prints it in its "‹ back" row. */
    val title: String

    fun withKey(key: String): MoreSubTarget

    data class Source(override val key: String, override val title: String) : MoreSubTarget {
        override val kind = MoreSubKind.SOURCES
        override fun withKey(key: String) = Source(key, title)
    }
}

private enum class MoreSubKind { SOURCES }

/** A level is rebuilt from its key and title, the two fields the "‹ back" row and the page identity need. */
private val moreTrailSaver = listSaver<List<MoreSubTarget>, String>(
    save = { trail -> trail.flatMap { listOf(it.key, it.title) } },
    restore = { saved ->
        saved.chunked(2).map { MoreSubTarget.Source(key = it[0], title = it[1]) }
    },
)

/** The categories the wide settings window lists on the left; each one draws its entries on the right. */
private enum class DesktopMoreSection {
    CONTENT,
    SETTINGS,
    ABOUT,
}

private fun desktopMoreSectionLabel(section: DesktopMoreSection): String = when (section) {
    DesktopMoreSection.CONTENT -> desktopText("more.content")
    DesktopMoreSection.SETTINGS -> AndroidStrings["settings"]
    DesktopMoreSection.ABOUT -> AndroidStrings["about"]
}

/**
 * One entry of a section. The ones with an inline page keep the section's entries on the left; [isAction] entries open
 * their own screen and leave this page, exactly as the old rows did.
 */
private enum class DesktopMoreEntry(val section: DesktopMoreSection, val icon: String?) {
    EXTENSIONS(DesktopMoreSection.CONTENT, "icons/ic_extension.svg"),
    DOWNLOADS(DesktopMoreSection.CONTENT, "icons/ic_download.svg"),
    BACKUPS(DesktopMoreSection.CONTENT, "icons/ic_backup_restore.svg"),
    READER_SETTINGS(DesktopMoreSection.SETTINGS, "icons/ic_read.svg"),
    PLAYBACK(DesktopMoreSection.SETTINGS, "icons/ic_content_video.svg"),
    SOURCES(DesktopMoreSection.SETTINGS, "icons/ic_source_builtin.svg"),
    STORAGE(DesktopMoreSection.SETTINGS, "icons/ic_storage.svg"),
    SERVICES(DesktopMoreSection.SETTINGS, "icons/ic_suggestion.svg"),
    DOWNLOAD_SETTINGS(DesktopMoreSection.SETTINGS, "icons/ic_download.svg"),
    NAV_CONFIG(DesktopMoreSection.SETTINGS, "icons/ic_settings.svg"),
    APPEARANCE(DesktopMoreSection.SETTINGS, null),
    APP_UPDATES(DesktopMoreSection.ABOUT, "icons/ic_updated.svg"),
    CRASH_LOGS(DesktopMoreSection.ABOUT, null),
    SUPPORT(DesktopMoreSection.ABOUT, null),
    BROWSER(DesktopMoreSection.ABOUT, "icons/ic_web.svg"),
    ;

    val isAction: Boolean
        get() = this == EXTENSIONS || this == DOWNLOADS || this == BACKUPS || this == BROWSER

    val title: String
        get() = when (this) {
            EXTENSIONS -> desktopText("more.extensions")
            DOWNLOADS -> desktopText("more.downloads")
            BACKUPS -> desktopText("more.backups")
            READER_SETTINGS -> desktopText("screens.readerSettings")
            PLAYBACK -> AndroidStrings["playback_settings"]
            SOURCES -> AndroidStrings["source_preferences"]
            STORAGE -> AndroidStrings["storage_and_network"]
            SERVICES -> AndroidStrings["services"]
            DOWNLOAD_SETTINGS -> desktopText("downloadsSettings.title")
            NAV_CONFIG -> AndroidStrings["main_screen_sections"]
            APPEARANCE -> desktopText("more.appearance")
            APP_UPDATES -> AndroidStrings["updates"]
            CRASH_LOGS -> AndroidStrings["crash_logs"]
            SUPPORT -> AndroidStrings["about_group_support"]
            BROWSER -> desktopText("more.browser")
        }

    val summary: String?
        get() = when (this) {
            EXTENSIONS -> AndroidStrings["extension_management_summary"]
            DOWNLOADS -> desktopText("more.downloadsSummary")
            BACKUPS -> desktopText("more.backupsSummary")
            READER_SETTINGS -> desktopText("reader.settingsSummary")
            PLAYBACK -> desktopText("playback.moreSummary")
            SOURCES -> AndroidStrings["source_preferences_summary"]
            STORAGE -> desktopText("storage.moreSummary")
            SERVICES -> desktopText("more.servicesSummary")
            DOWNLOAD_SETTINGS -> desktopText("downloadsSettings.moreSummary")
            NAV_CONFIG -> desktopText("navSettings.moreSummary")
            APPEARANCE -> null
            APP_UPDATES -> null
            CRASH_LOGS -> AndroidStrings["crash_logs_summary"]
            SUPPORT -> null
            BROWSER -> desktopText("more.browserSummary")
        }

    /** The tags the old full page exposed, so the existing UI probes keep finding the same rows. */
    val testTag: String
        get() = when (this) {
            EXTENSIONS -> "nav:${desktopText("more.extensions")}"
            DOWNLOADS -> "nav:${desktopText("more.downloads")}"
            BACKUPS -> "nav:${desktopText("more.backups")}"
            READER_SETTINGS -> "reader-settings-open"
            PLAYBACK -> "playback-settings-open"
            SOURCES -> "source-settings-open"
            STORAGE -> "storage-settings-open"
            SERVICES -> "services-open"
            DOWNLOAD_SETTINGS -> "download-settings-open"
            NAV_CONFIG -> "nav-config-open"
            APPEARANCE -> "appearance-open"
            APP_UPDATES -> "more-app-updates"
            CRASH_LOGS -> "app-crash-logs"
            SUPPORT -> "more-support-links"
            BROWSER -> "nav:${desktopText("more.browser")}"
        }
}

private enum class DesktopMoreDialog {
    VISUAL_PRESET,
    THEME,
    INTERFACE_STYLE,
    LANGUAGE,
}

/** "iOS · 分组 — 跟随系统 · iOS 风格": the preset's name plus the two values it writes, so the dialog previews it. */
private fun visualPresetLabel(preset: VisualPreset): String {
    val theme = DesktopAppearance.entries.firstOrNull { it.name == preset.values[VisualPreferenceKeys.THEME] }?.title.orEmpty()
    val style = DesktopInterfaceStyle.entries.firstOrNull {
        it.name == preset.values[VisualPreferenceKeys.INTERFACE_STYLE]
    }?.title.orEmpty()
    return "${desktopText(preset.titleKey)} — $theme · $style"
}
