package org.skepsun.kototoro.desktop.app

import org.skepsun.kototoro.core.ui.text.uiString

import org.skepsun.kototoro.core.ui.buttons.Button
import org.skepsun.kototoro.core.ui.buttons.IconButton
import org.skepsun.kototoro.core.ui.buttons.OutlinedButton
import org.skepsun.kototoro.core.ui.buttons.TextButton
import org.skepsun.kototoro.core.ui.progress.CircularProgressIndicator
import org.skepsun.kototoro.core.ui.progress.LinearProgressIndicator
import org.skepsun.kototoro.core.ui.topbar.SourceResultsActionRail
import org.skepsun.kototoro.core.ui.topbar.TopBarTitleBlock
import org.skepsun.kototoro.core.ui.topbar.FloatingTopBarScaffold
import org.skepsun.kototoro.list.ui.compose.ContentCollectionError
import org.skepsun.kototoro.list.ui.compose.ContentGridLoadingSkeleton
import org.skepsun.kototoro.list.ui.compose.FolderCollageCover
import org.skepsun.kototoro.core.ui.topbar.TopBarActionItem
import org.skepsun.kototoro.main.ui.compose.CompactDropdownMenuItem
import org.skepsun.kototoro.main.ui.compose.CompactDropdownMenuText
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.skepsun.kototoro.reader.ui.compose.design.ReaderPanelIcons
import org.skepsun.kototoro.core.source.*
import org.skepsun.kototoro.desktop.runtime.DesktopNsfwTarget
import org.skepsun.kototoro.desktop.runtime.isNsfwSource
import org.skepsun.kototoro.core.ui.compose.CompactPosterCardStyle
import org.skepsun.kototoro.core.ui.compose.posterGridRowSpacing
import org.skepsun.kototoro.list.ui.compose.ContentCardBadgeGroups
import org.skepsun.kototoro.list.ui.compose.contentCardCounterLabel
import org.skepsun.kototoro.list.ui.compose.ContentCardBottomProgressBarHeight
import org.skepsun.kototoro.list.domain.ReadingProgress
import org.skepsun.kototoro.list.ui.compose.ContentCardBadgePill
import org.skepsun.kototoro.list.ui.compose.ContentCardBadgeText
import org.skepsun.kototoro.list.ui.compose.ContentCardBadgeTone
import org.skepsun.kototoro.list.ui.compose.ContentCardBottomProgressBar
import org.skepsun.kototoro.list.ui.compose.ContentCardPresentation
import org.skepsun.kototoro.list.ui.compose.ContentCompactCard
import org.skepsun.kototoro.list.ui.compose.ContentPosterCard
import org.skepsun.kototoro.list.ui.compose.ContentCollectionGrid
import org.skepsun.kototoro.list.ui.compose.ContentCollectionColumn
import org.skepsun.kototoro.list.ui.compose.ContentCollectionState
import org.skepsun.kototoro.list.ui.compose.rememberContentCollectionState
import org.skepsun.kototoro.list.ui.compose.TabletPosterCover
import org.skepsun.kototoro.list.ui.compose.contentCardBadgeMetricsFor
import org.skepsun.kototoro.list.ui.compose.rememberCoverRimBorderBrush
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop

@Composable
fun DesktopStartup(error: String?) = DesktopTheme {
    Box(Modifier.fillMaxSize().background(Canvas), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Text("Kototoro", fontSize = 32.sp, fontWeight = FontWeight.Bold)
            if (error == null) {
                CircularProgressIndicator()
                Text(desktopText("app.opening"), color = Muted)
            } else Text(desktopText("app.startFailed", error), color = MaterialTheme.colorScheme.error, modifier = Modifier.widthIn(max = 700.dp))
        }
    }
}

@Composable
fun DesktopApp(controller: DesktopController, closing: Boolean = false, fullscreen: Boolean = false,
    onToggleFullscreen: (() -> Unit)? = null, onExitRequest: () -> Unit = {}) = DesktopTheme(controller.state.collectAsState().value.appearance,
        controller.state.collectAsState().value.interfaceStyle) {
    val state by controller.state.collectAsState()
    val challenges = controller.session.browserChallenges
    val challenge = challenges?.pending?.collectAsState()?.value
    val blockedSites = challenges?.blocked?.collectAsState()?.value.orEmpty()
    var blockedDialogOpen by remember { mutableStateOf(false) }
    val browserScope = rememberCoroutineScope()
    val favouritesCollection = rememberContentCollectionState()
    val historyCollection = rememberContentCollectionState()
    val reading = state.screen == DesktopScreen.READER || state.screen == DesktopScreen.NOVEL ||
        state.screen == DesktopScreen.VIDEO
    LaunchedEffect(blockedSites.isEmpty(), challenge != null, reading) {
        if (blockedSites.isEmpty() || challenge != null || reading) blockedDialogOpen = false
    }
    val listState = if (state.screen == DesktopScreen.DETAILS && state.detailsOrigin != null) {
        state.copy(screen = requireNotNull(state.detailsOrigin))
    } else state
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val backdrop = rememberLayerBackdrop()
        // Record the canvas before controls draw, so a glass surface never samples itself.
        Box(Modifier.matchParentSize().layerBackdrop(backdrop).background(Canvas).background(desktopCanvasBrush()))
        val glassModel by controller.glass.model.collectAsState()
        // Android's floating top chrome: the page draws under it and scrolls beneath it; the bar (the generic
        // header, the challenge and failure notices, the progress line) floats over the page.
        val pagePadding = if (reading || listState.screen == DesktopScreen.HOME) 0.dp else 24.dp
        // The root bar keeps the window's full width; only the page content stops clear of the floating rail.
        val pageEndPadding = 0.dp
        // The rail covers the page's right edge, so scrolling content gets this end inset; readers keep full width.
        val contentRailEndPadding = if (reading) 0.dp else DesktopRailReservedWidth
        CompositionLocalProvider(LocalDesktopWindowWidth provides maxWidth, LocalDesktopBackdrop provides backdrop,
            org.skepsun.kototoro.core.ui.glass.LocalGlassTuning provides glassModel.tuning,
            LocalDesktopGlassEnabled provides glassModel.enabled) {
            Box(Modifier.fillMaxSize()) {
                // "more" is a master-detail page now: its sections and entries carry their own headings, and an
                // entry page shown in place must not get a second title or a second back arrow above it.
                val headerPage = !reading && listState.screen !in OwnChromeScreens &&
                    listState.screen != DesktopScreen.MORE
                // The progress line is not part of the bar: a load must not move the page's own bar and rows.
                val rootBar = headerPage || challenge != null || (blockedSites.isNotEmpty() && !reading) ||
                    state.error != null
                Box(Modifier.fillMaxSize()) {
                FloatingTopBarScaffold(
                    modifier = Modifier.fillMaxSize(),
                    backdropColor = Canvas, scrimColor = Canvas,
                    // Native video/browser windows cannot be recorded into a layer.
                    recordBackdrop = !reading && listState.screen != DesktopScreen.BROWSER,
                    topBar = { if (rootBar) Column(Modifier.fillMaxWidth()
                        .padding(start = pagePadding, end = pageEndPadding, top = pagePadding, bottom = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    if (headerPage) Header(listState, controller, !closing)
                    challenge?.let { pending ->
                        var windowNotice by remember(pending.id) { mutableStateOf<String?>(null) }
                        Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(20.dp)) {
                            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(desktopText("challenge.hint"))
                                Text(pending.url, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(onClick = { challenges.complete(pending.id, true) }, enabled = !closing,
                                        modifier = Modifier.testTag("challenge-continue")) { Text(desktopText("challenge.continue")) }
                                    OutlinedButton(onClick = { challenges.complete(pending.id, false) }, enabled = !closing,
                                        modifier = Modifier.testTag("challenge-cancel")) { Text(desktopText("challenge.cancel")) }
                                    OutlinedButton(onClick = {
                                        browserScope.launch {
                                            try {
                                                windowNotice = if (challenges.showWindow(pending.id)?.visible == true) {
                                                    desktopText("challenge.shown")
                                                } else desktopText("challenge.ended")
                                            } catch (error: CancellationException) { throw error }
                                            catch (_: Exception) { windowNotice = desktopText("challenge.showFailed") }
                                        }
                                    }, enabled = !closing, modifier = Modifier.testTag("challenge-show")) { Text(desktopText("challenge.show")) }
                                }
                                windowNotice?.let { Text(it) }
                            }
                        }
                    }
                    state.error?.let { Notice(it, true) { controller.dismissError() } }
                    } },
                ) { inner ->
                    // Pages with their own floating bar start it at this inset and scroll beneath it themselves; the
                    // others are placed below the bar.
                    val inset = if (rootBar) inner.calculateTopPadding() else pagePadding
                    // The page keeps its insets and stops clear of the floating rail: rows scroll beside the capsule
                    // instead of underneath it. The navigation bar and the details panel are laid over the whole page
                    // area instead: the bar reaches the window's bottom edge, and the panel draws above it.
                    val pageInsets = Modifier.fillMaxSize()
                        .padding(start = pagePadding, end = contentRailEndPadding, bottom = pagePadding)
                        // A reader keeps its own floating toolbars, so a notice above it pushes it down instead.
                        .padding(top = if (listState.screen in OwnChromeScreens || listState.screen in ScrollUnderScreens) 0.dp
                            else inset)
                    CompositionLocalProvider(LocalDesktopTopInset provides when (listState.screen) {
                        in OwnChromeScreens -> inset
                        in ScrollUnderScreens -> if (rootBar) inner.calculateTopPadding() else 0.dp
                        else -> 0.dp
                    }) {
                    Box(Modifier.fillMaxSize()) {
                    Box(pageInsets) {
                        val saveableStates = rememberSaveableStateHolder()
                        saveableStates.SaveableStateProvider(listState.screen.name) {
                            when (listState.screen) {
                                DesktopScreen.HOME -> DesktopHomePanel(controller, listState, !closing)
                                DesktopScreen.FEED -> DesktopFeedPanel(controller, listState, !closing)
                                DesktopScreen.UPDATED -> DesktopUpdatesPage(controller, state, !closing)
                                DesktopScreen.SUGGESTIONS -> DesktopSuggestionsPage(controller, state, !closing)
                                DesktopScreen.EXPLORE -> Browse(controller, listState, !closing)
                                DesktopScreen.SEARCH -> Unit // Search opens in a dialog now; the screen stays in the enum for saved state.
                                DesktopScreen.LIBRARY, DesktopScreen.HISTORY -> DesktopLibraryPanel(controller, listState, !closing,
                                    if (listState.screen == DesktopScreen.HISTORY) historyCollection else favouritesCollection)
                                DesktopScreen.DETAILS -> Details(controller, state)
                                DesktopScreen.READER -> DesktopReader(controller, state, closing, fullscreen, onToggleFullscreen)
                                DesktopScreen.NOVEL -> DesktopNovelReader(controller, state, closing, fullscreen, onToggleFullscreen)
                                DesktopScreen.VIDEO -> DesktopVideoPlayer(controller, state, closing, fullscreen, onToggleFullscreen)
                                DesktopScreen.PREFERENCES -> DesktopSourcePreferences(controller, state)
                                DesktopScreen.BROWSER -> BrowserPanel(controller.session)
                                DesktopScreen.DOWNLOADS -> DesktopDownloadsPanel(controller, closing)
                                DesktopScreen.BACKUPS -> DesktopBackupsPanel(controller, closing)
                                DesktopScreen.RECOMMENDATIONS -> DesktopRecommendations(controller, listState)
                                DesktopScreen.SERVICES -> DesktopServicesPage(controller, state)
                                DesktopScreen.EXTENSIONS -> DesktopExtensionsPanel(controller, closing)
                                DesktopScreen.READER_SETTINGS -> DesktopReaderSettingsPage(controller, listState)
                                DesktopScreen.SOURCE_SETTINGS -> DesktopSourceSettingsPage(controller, listState)
                                DesktopScreen.SETUP_WIZARD -> DesktopSetupWizard(controller, state)
                                DesktopScreen.SOURCE_TEST -> DesktopSourceTestPage(controller, state)
                                DesktopScreen.EXTENSION_SETTINGS -> DesktopExtensionSettingsPage(controller, state)
                                DesktopScreen.TAG_BLACKLIST -> DesktopTagBlacklistPage(controller, listState)
                                DesktopScreen.READING_STATS -> DesktopReadingStatsPage(controller, listState)
                                DesktopScreen.STORAGE -> DesktopStorageSettingsPage(controller, state)
                                DesktopScreen.DATA_CLEANUP -> DesktopDataCleanupPage(controller, state)
                                DesktopScreen.PLAYBACK_SETTINGS -> DesktopPlaybackSettingsPage(controller, state)
                                DesktopScreen.PROXY_SETTINGS -> DesktopProxySettingsPage(controller, state)
                                DesktopScreen.CHANGELOG -> DesktopChangelogPage(controller, state)
                                DesktopScreen.CRASH_LOGS -> DesktopCrashLogsPage(controller, state)
                                DesktopScreen.BOOKMARKS -> DesktopBookmarksPage(controller, listState, !closing)
                                DesktopScreen.DUPLICATES -> DesktopDuplicatesPage(controller, state)
                                DesktopScreen.REPLACE_RULES -> DesktopReplaceRulesPage(controller, state)
                                DesktopScreen.DICTIONARY_RULES -> DesktopDictionaryRulesPage(controller, state)
                                DesktopScreen.DOWNLOAD_SETTINGS -> DesktopDownloadSettingsPage(controller, state)
                                DesktopScreen.NAV_CONFIG -> DesktopNavigationConfigPage(controller, state)
                                DesktopScreen.GLASS_SETTINGS -> DesktopGlassSettingsPage(controller, state)
                                DesktopScreen.MORE -> DesktopMorePanel(controller, !closing, onExitRequest)
                            }
                        }
                    }
                    // The modal dim spans the whole page and swallows its clicks, so the right strip cannot fall
                    // through to the page. It sits below the rail, so the capsule itself stays clickable.
                    val detailsOpen = state.screen == DesktopScreen.DETAILS && state.detailsOrigin != null
                    if (detailsOpen) DesktopDetailsScrim(!state.busy && !closing) { controller.dismissDetails() }
                    // The vertical bar floats at the window's bottom-right corner, like Android's tablet bar, and is
                    // only as tall as its capsule (the rail clamps that to the window). Outside the capsule the page
                    // keeps its clicks and wheel.
                    if (!reading) Box(Modifier.align(Alignment.BottomEnd)) {
                        DesktopNavigationRail(controller, listState, !closing)
                    }
                    // Above the dim. pageInsets already stops clear of the rail, so the overlay does not add the
                    // reserved width a second time.
                    if (detailsOpen) {
                        Box(pageInsets) {
                            DesktopDetailsOverlay(controller, state, !state.busy && !closing)
                        }
                    }
                    }
                    }
                }
                // Over everything, at the top edge, without taking room from the bars below it. An install no longer
                // sets `busy` (the page stays usable), so its own progress keeps this edge line as a fallback for a
                // user who navigated away from the extensions page.
                if (state.busy || closing || state.extensionInstalls.isNotEmpty()) {
                    LinearProgressIndicator(Modifier.fillMaxWidth().align(Alignment.TopStart))
                }
                // Android's "captcha required" notification: a subtle corner pill so background challenges never push
                // the top bar or page content down. It sits left of the floating rail instead of under it.
                if (blockedSites.isNotEmpty() && challenge == null && !reading) {
                    BlockedSitesCornerPill(
                        count = blockedSites.size,
                        onClick = { blockedDialogOpen = true },
                        modifier = Modifier.align(Alignment.BottomEnd)
                            .padding(end = 20.dp + DesktopRailReservedWidth, bottom = 20.dp),
                    )
                }
                }
            }
            // Transient notes used to live in the top bar and never cleared, so one removed repository kept
            // ~70dp of the window and every list below it lost that height. They float over the page now and
            // retire themselves; errors stay in the top bar, where they can be read and copied.
            state.message?.let { message ->
                DesktopTransientMessage(message, controller::dismissMessage,
                    Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp))
            }
            LaunchedEffect(state.message) {
                if (state.message != null) {
                    delay(5_000)
                    controller.dismissMessage()
                }
            }
            // Android asks inside its reader; the question belongs to the window, not to one screen, so it overlays
            // whichever list or details page started the read.
            state.incognitoPrompt?.let { prompt ->
                DesktopIncognitoDialog(prompt, !closing, controller::resolveIncognitoPrompt,
                    controller::setIncognitoPromptDontAskAgain, controller::dismissIncognitoPrompt)
            }
            // A community work's other sources, from a chart or a similar-works rail on whichever page is showing.
            DesktopCommunitySourcePicker(controller)
            // The search lives over every page: opening it never changes the screen, and what was searched stays.
            GlobalSearchDialog(controller, state, !closing)
            if (blockedDialogOpen && blockedSites.isNotEmpty() && challenge == null && !reading) {
                BlockedSitesDialog(
                    sites = blockedSites,
                    enabled = !closing && !state.busy,
                    onVerify = { site ->
                        blockedDialogOpen = false
                        controller.verifyBlockedSite(site)
                    },
                    onDismissSite = { challenges?.dismissBlocked(it) },
                    onDismissAll = {
                        blockedDialogOpen = false
                        challenges?.dismissAllBlocked()
                    },
                    onClose = { blockedDialogOpen = false },
                )
            }
        }
    }
}

@Composable
internal fun DesktopSourcePane(controller: DesktopController, state: DesktopAppState, enabled: Boolean) {
    var filter by remember { mutableStateOf("") }
    // The rail lists every installed source, so it carries Android's two top-bar filters itself: the same filter also
    // narrows the works of whichever source is picked, which is how the Android tablet keeps one scope for both.
    val settings = state.sourceSettings
    // Switching a source off on the extensions page removes it here, as Android's enabled-only source list does.
    val quality = rememberSourceQuality(controller, state)
    val sources = settings.sorted(state.enabledSources.filter {
        (it.displayName.contains(filter, true) || it.source.locale.contains(filter, true)) &&
            state.exploreFilter.accepts(it) &&
            // Android's SOURCES_AND_BROWSE target: the rail is the only place Windows can hide an adult source.
            !(settings.hidesNsfw(DesktopNsfwTarget.SOURCES) && it.isNsfwSource(state.sourceNsfwOverrides))
    }, quality)
    Column(Modifier.width(240.dp).fillMaxHeight().background(MaterialTheme.colorScheme.surface,
        RoundedCornerShape(20.dp)).padding(16.dp).testTag("source-pane"),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(desktopText("browse.mySources"), fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = Ink)
        Button(onClick = {
            // The native picker accepts the same three containers the importer reads.
            val file = DesktopFileDialogs.openFile(desktopText("browse.importExtension"), "jar", "apk", "cs3")
                ?: return@Button
            controller.importJar(file.toPath())
        }, enabled = enabled, modifier = Modifier.fillMaxWidth()) { Text(desktopText("browse.importExtension")) }
        HorizontalDivider()
        Text(desktopText("browse.sources", sources.size), fontWeight = FontWeight.SemiBold)
        // On the rail card: the field contributes its outline, not a second tinted block inside the card.
        DesktopSearchField(filter, { filter = it }, desktopText("browse.findSource"),
            modifier = Modifier.fillMaxWidth(), onCard = true)
        DesktopSourceFilterControls(
            state.exploreFilter, state.enabledSources, controller::exploreFilter, enabled, "rail",
        )
        LazyColumn(Modifier.weight(1f).testTag("source-list")) {
            items(sources, key = { it.source.name }) { source ->
                // Android's source list row; the picked source wears the selection container.
                DesktopSourceRow(controller, source, enabled,
                    selected = state.selectedSource?.source?.name == source.source.name, quality = quality(source))
            }
            if (sources.isEmpty()) item { Text(desktopText("browse.sourcesEmpty"), fontSize = 12.sp, color = Muted) }
        }
    }
}

/** Screens that draw their own floating top bar (Android's main shell pages); the rest use the generic [Header]. */
private val OwnChromeScreens = setOf(DesktopScreen.LIBRARY, DesktopScreen.HISTORY, DesktopScreen.EXPLORE,
    DesktopScreen.HOME, DesktopScreen.FEED)

/**
 * Generic-header pages whose scrolling content starts at [LocalDesktopTopInset] itself, so their rows scroll beneath
 * the floating bar. Pages with fixed rows above their list are still placed below the bar.
 */
private val ScrollUnderScreens = setOf(DesktopScreen.MORE, DesktopScreen.SERVICES, DesktopScreen.READER_SETTINGS,
    DesktopScreen.SOURCE_SETTINGS, DesktopScreen.STORAGE, DesktopScreen.DATA_CLEANUP, DesktopScreen.PLAYBACK_SETTINGS,
    DesktopScreen.PROXY_SETTINGS, DesktopScreen.DOWNLOAD_SETTINGS, DesktopScreen.NAV_CONFIG, DesktopScreen.GLASS_SETTINGS, DesktopScreen.READING_STATS,
    DesktopScreen.REPLACE_RULES, DesktopScreen.SOURCE_TEST, DesktopScreen.EXTENSION_SETTINGS, DesktopScreen.SETUP_WIZARD, DesktopScreen.RECOMMENDATIONS,
    DesktopScreen.PREFERENCES, DesktopScreen.BACKUPS, DesktopScreen.UPDATED, DesktopScreen.SUGGESTIONS,
    DesktopScreen.BOOKMARKS, DesktopScreen.DOWNLOADS, DesktopScreen.CHANGELOG, DesktopScreen.CRASH_LOGS,
    DesktopScreen.DICTIONARY_RULES, DesktopScreen.TAG_BLACKLIST, DesktopScreen.SEARCH, DesktopScreen.DUPLICATES)

/**
 * Where a page with its own floating bar starts that bar: below the window's notices, or at the page margin. The page
 * pads its bar by it and lets its content scroll up to the top edge beneath.
 */
internal val LocalDesktopTopInset = androidx.compose.runtime.compositionLocalOf { 0.dp }

/**
 * A generic-header page whose toolbar rows (selection bar, tabs, actions) stay put while its list scrolls: [bar] floats
 * below the window's header at [inset], and [content] receives the space both take as its top padding. A page drawn
 * inside another shell passes the inset its own shell already applies; 0 then, so the bar does not repeat it.
 */
@Composable
internal fun DesktopPageBar(bar: @Composable () -> Unit, modifier: Modifier = Modifier,
    barWidth: Modifier = Modifier.fillMaxWidth(), inset: Dp = LocalDesktopTopInset.current,
    content: @Composable (PaddingValues) -> Unit) {
    // The scaffold takes its size from the caller, not from the page under the bar.
    FloatingTopBarScaffold(modifier = modifier.fillMaxHeight(), backdropColor = Canvas, scrimColor = Canvas,
        topBarWidth = barWidth, topBar = {
        Box(Modifier.fillMaxWidth().padding(top = inset, bottom = 12.dp)) { bar() }
    }) { inner -> content(PaddingValues(top = inner.calculateTopPadding())) }
}

@Composable
private fun Header(state: DesktopAppState, controller: DesktopController, enabled: Boolean) {
    val title = when (state.screen) {
        DesktopScreen.HOME -> desktopText("nav.home")
        DesktopScreen.FEED -> AndroidStrings["feed"]
        DesktopScreen.UPDATED -> AndroidStrings["updated"]
        DesktopScreen.SUGGESTIONS -> AndroidStrings["suggestions"]
        DesktopScreen.SEARCH -> AndroidStrings["global_search"]
        DesktopScreen.EXPLORE -> state.selectedSource?.displayName ?: desktopText("screens.browseSource")
        DesktopScreen.LIBRARY -> desktopText("nav.favourites")
        DesktopScreen.HISTORY -> desktopText("screens.history")
        DesktopScreen.DOWNLOADS -> desktopText("screens.downloads")
        DesktopScreen.BACKUPS -> desktopText("screens.backups")
        DesktopScreen.RECOMMENDATIONS -> desktopText("screens.recommendations")
        DesktopScreen.SERVICES -> AndroidStrings["services"]
        DesktopScreen.READER_SETTINGS -> desktopText("screens.readerSettings")
        DesktopScreen.SOURCE_SETTINGS -> AndroidStrings["source_preferences"]
        DesktopScreen.SETUP_WIZARD -> AndroidStrings["setup_wizard"]
        DesktopScreen.SOURCE_TEST -> AndroidStrings["source_test_title"]
        DesktopScreen.EXTENSION_SETTINGS -> AndroidStrings["extension_settings"]
        DesktopScreen.TAG_BLACKLIST -> desktopText("screens.tagBlacklist")
        DesktopScreen.READING_STATS -> AndroidStrings["reading_stats"]
        DesktopScreen.STORAGE -> AndroidStrings["storage_and_network"]
        DesktopScreen.DATA_CLEANUP -> AndroidStrings["data_removal"]
        DesktopScreen.PLAYBACK_SETTINGS -> AndroidStrings["playback_settings"]
        DesktopScreen.PROXY_SETTINGS -> AndroidStrings["proxy"]
        DesktopScreen.CHANGELOG -> AndroidStrings["changelog"]
        DesktopScreen.CRASH_LOGS -> AndroidStrings["crash_logs"]
        DesktopScreen.REPLACE_RULES -> AndroidStrings["replace_rules"]
        DesktopScreen.DICTIONARY_RULES -> AndroidStrings["dictionary_rules"]
        DesktopScreen.DOWNLOAD_SETTINGS -> AndroidStrings["downloads"]
        DesktopScreen.BOOKMARKS -> AndroidStrings["bookmarks"]
        DesktopScreen.DUPLICATES -> AndroidStrings["library_duplicates_title"]
        DesktopScreen.NAV_CONFIG -> AndroidStrings["main_screen_sections"]
        DesktopScreen.GLASS_SETTINGS -> desktopText("glass.title")
        DesktopScreen.EXTENSIONS -> desktopText("screens.extensions")
        DesktopScreen.DETAILS -> desktopText("screens.details")
        DesktopScreen.READER, DesktopScreen.NOVEL, DesktopScreen.VIDEO -> state.chapter?.title ?: desktopText("screens.reader")
        DesktopScreen.PREFERENCES -> desktopText("screens.sourcePreferences")
        DesktopScreen.BROWSER -> desktopText("screens.browser")
        DesktopScreen.MORE -> desktopText("common.more")
    }
    // Android's settings top bar: every sub-page goes back from the same place, before its title.
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        state.screen.settingsBackTag?.let { tag ->
            IconButton({ controller.settingsBack() }, enabled = enabled, modifier = Modifier.testTag(tag)) {
                Icon(painterResource("icons/ic_arrow_forward.svg"), desktopText("common.back"), tint = Ink,
                    modifier = Modifier.size(22.dp).graphicsLayer(scaleX = -1f))
            }
        }
        Text(title, style = MaterialTheme.typography.headlineMedium, color = Ink,
            modifier = Modifier.heightIn(min = 40.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun BlockedSitesCornerPill(count: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val pillShape = RoundedCornerShape(percent = 50)
    DesktopControlSurface(modifier = modifier.testTag("challenge-blocked"), shape = pillShape) {
        Row(
            modifier = Modifier.clip(pillShape).clickable(onClick = onClick)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                painterResource("icons/ic_web.svg"),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.size(18.dp),
            )
            Text(desktopText("challenge.blockedBadge"), style = MaterialTheme.typography.labelLarge, color = Ink)
            Badge(
                containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                modifier = Modifier.testTag("challenge-blocked-count"),
            ) {
                Text(if (count > 99) "99+" else count.toString())
            }
        }
    }
}

@Composable
internal fun BlockedSitesDialog(
    sites: List<String>,
    enabled: Boolean,
    onVerify: (String) -> Unit,
    onDismissSite: (String) -> Unit,
    onDismissAll: () -> Unit,
    onClose: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onClose,
        modifier = Modifier.testTag("challenge-blocked-dialog"),
        title = { Text(desktopText("challenge.blockedDialogTitle")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    desktopText("challenge.blockedTitle", sites.size),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Column(
                    Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    sites.forEach { site ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                site.removePrefix("https://").removePrefix("http://").trimEnd('/'),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                { onVerify(site) },
                                enabled = enabled,
                                modifier = Modifier.testTag("challenge-blocked-verify:$site"),
                            ) { Text(desktopText("challenge.verify")) }
                            TextButton(
                                { onDismissSite(site) },
                                modifier = Modifier.testTag("challenge-blocked-dismiss:$site"),
                            ) { Text(desktopText("challenge.dismiss")) }
                        }
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onDismissAll, modifier = Modifier.testTag("challenge-blocked-dismiss-all")) {
                Text(desktopText("challenge.dismissAll"))
            }
        },
        confirmButton = {
            TextButton(onClose, modifier = Modifier.testTag("challenge-blocked-close")) {
                Text(desktopText("common.close"))
            }
        },
    )
}

/**
 * A floating note under the page: Android's transient message, dismissed by a tap or after a few seconds.
 * Errors keep [Notice], which stays in the top bar because a failure has to be readable and copyable.
 */
@Composable
private fun DesktopTransientMessage(message: String, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.clickable(onClick = onDismiss).testTag("notice-message"),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(20.dp),
        shadowElevation = 6.dp,
    ) {
        Text(message, color = MaterialTheme.colorScheme.onSurface, maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
    }
}

@Composable
private fun Notice(message: String, error: Boolean, onDismiss: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(16.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, top = 4.dp, bottom = 4.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            // Errors are selectable so a source failure can be copied into a report.
            SelectionContainer(Modifier.weight(1f)) {
                Text(message, color = if (error) MaterialTheme.colorScheme.error else Accent,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)
                        .testTag(if (error) "notice-error" else "notice-message"),
                    maxLines = if (error) 12 else 4, overflow = TextOverflow.Ellipsis)
            }
            IconButton(
                { onDismiss() },
                modifier = Modifier.testTag("notice-dismiss"),
            ) {
                Icon(ReaderPanelIcons.TtsClose, contentDescription = desktopText("common.close"),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun Browse(controller: DesktopController, state: DesktopAppState, enabled: Boolean) {
    // Browsing stays usable while a source loads: a newer request replaces the pending one.
    if (state.selectedSource == null) {
        DesktopSourceGrid(controller, state, enabled)
        return
    }
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        Box(Modifier.padding(top = LocalDesktopTopInset.current)) { DesktopSourcePane(controller, state, enabled) }
        Box(Modifier.weight(1f).fillMaxHeight()) { SourceResults(controller, state, enabled) }
    }
}

@Composable
private fun SourceResults(controller: DesktopController, state: DesktopAppState, enabled: Boolean) {
    val source = state.selectedSource
    if (source == null) {
        EmptyPanel(desktopText("browse.worksEmptyTitle"), desktopText("browse.worksEmptyDetail"))
        return
    }
    var query by remember(source.source.name, state.query) { mutableStateOf(state.query) }
    if (state.filterDialogOpen) DesktopFilters(controller, state, query)
    var tagCatalog by remember(source.source.name) { mutableStateOf(false) }
    val tagGroups = state.browseTagGroups.orEmpty()
    if (tagCatalog && tagGroups.isNotEmpty()) BrowseTagCatalog(tagGroups, state.browseTags, enabled,
        controller::toggleBrowseTag, { controller.clearBrowseTags() }, { tagCatalog = false })
    // Android's floating results bar keeps the search row and the tag chips over the grid. The source's own controls
    // (back, sort, filters, settings) are a fixed strip on the window's edge, inside the strip the floating rail
    // reserves; the grid keeps the rail's end inset, so it stays clear of the strip without shrinking the page.
    val inset = LocalDesktopTopInset.current
    // The strip's footprint from the window edge: its 12dp lead-in plus one 44dp control capsule. The bar's text keeps
    // this much clear so it never runs under the buttons, while the bar itself still reaches the edge.
    val actionStripWidth = 12.dp + 44.dp
    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize()) {
    FloatingTopBarScaffold(modifier = Modifier.fillMaxSize(), backdropColor = Canvas, scrimColor = Canvas,
        topBarWidth = Modifier.desktopRailBleed().fillMaxWidth(), topBar = {
    Column(Modifier.fillMaxWidth().padding(top = inset, end = actionStripWidth, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            // The source's name left the bar with its buttons; it leads the search row, as on the source grid.
            TopBarTitleBlock(source.displayName)
            DesktopSearchField(query, { query = it }, desktopText("browse.searchWorks"), enabled = enabled,
                modifier = Modifier.weight(1f), tag = "source-query")
            Button({ controller.browse(0, query) }, enabled = enabled) { Text(desktopText("browse.search")) }
        }
        BrowseTagRow(tagGroups, state.browseTags, enabled, controller::toggleBrowseTag) { tagCatalog = true }
    }
    }) { inner ->
    val barTop = inner.calculateTopPadding()
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        // Android's ExploreRepository filters every browse page through the global tag blacklist; the page in the
        // state stays untouched so paging and the endless list still follow what the source returned.
        val blacklist = remember(state.sourceSettings.tagBlacklist) { state.sourceSettings.tagBlacklistRules() }
        val visibleItems = remember(state.items, blacklist) {
            state.items.filter { content -> content.tags.none { blacklist.containsTagTitle(it.title) } }
        }
        // Android's paging list keeps fetching as you scroll: the grid's own footer composes only once its last rows are
        // reached, and each composition asks for the next batch — no manual 下一批 and no polling of the layout.
        Box(Modifier.weight(1f)) {
            when {
                // Android's list states for a page with nothing to show yet: skeletons while the first batch loads,
                // the error card with retry when it failed; the shared empty state only once the source answered.
                state.items.isEmpty() && state.busy -> BoxWithConstraints(Modifier.fillMaxWidth().padding(top = barTop)
                    .testTag("browse-loading")) {
                    // The grid's own Adaptive(112dp) cells and 8dp gaps, so the skeleton sits where the cards will.
                    ContentGridLoadingSkeleton(columns = ((maxWidth.value + 8f) / 120f).toInt(),
                        posterAspectRatio = 96f / 136f, contentPadding = PaddingValues(0.dp))
                }
                state.items.isEmpty() && state.error != null -> ContentCollectionError(
                    title = AndroidStrings["error_occurred"],
                    message = state.error,
                    icon = {
                        Icon(painterResource("icons/ic_error_large.svg"), contentDescription = null,
                            tint = MaterialTheme.colorScheme.error)
                    },
                    retryLabel = AndroidStrings["retry"],
                    onRetry = { controller.browse(state.offset, state.query) },
                    enabled = enabled,
                    modifier = Modifier.align(Alignment.Center).padding(top = barTop).testTag("browse-error"),
                    retryModifier = Modifier.testTag("browse-retry"),
                )
                else -> ContentGrid(visibleItems, enabled, controller.session.covers, controller::details,
                    onReachEnd = { controller.browseNextPage() }, endReached = state.browseExhausted,
                    endLabel = desktopText("browse.noMorePages"),
                    contentPadding = PaddingValues(top = barTop))
            }
        }
    }
    }
    }
    // Android's source-results bar, turned on its side: the same back button and action capsule stacked at the
    // window's top right. The bleed carries the fixed strip past the page's rail inset to the edge; the page beside it
    // keeps that inset, so the grid still stops clear of the rail.
    val orders = state.descriptor?.sortOrders.orEmpty()
    val popular = state.descriptor == null || "POPULARITY" in orders
    val latest = "UPDATED" in orders
    val currentOrder = state.browseOrder ?: state.descriptor?.defaultSortOrder.orEmpty()
    // Fills with the bleed so the strip's right edge lands on the window's edge; the reported width stays inside the
    // page, so the page beside it keeps its rail inset.
    Box(Modifier.desktopRailBleed().fillMaxWidth(), contentAlignment = Alignment.TopEnd) {
    SourceResultsActionRail(
        onBack = { if (enabled) controller.exitSource() },
        // Android's forward arrow, mirrored.
        backIcon = {
            Icon(painterResource("icons/ic_arrow_forward.svg"), contentDescription = null, tint = Ink,
                modifier = Modifier.size(22.dp).graphicsLayer(scaleX = -1f))
        },
        backLabel = desktopText("browse.backToSources"),
        actions = listOfNotNull(
            TopBarActionItem(
                key = "sort",
                icon = painterResource("icons/ic_sort.svg"),
                label = desktopText("browse.sort", DesktopSourceLabels.sortOrder(currentOrder)),
                enabled = enabled,
                modifier = Modifier.testTag("source-sort"),
                menu = { dismiss ->
                    // Mihon's two listings first, then every order a parser plugin declares.
                    if (popular) CompactDropdownMenuItem({ CompactDropdownMenuText(desktopText("browse.popular")) },
                        { dismiss(); query = ""; controller.browseUnfiltered() },
                        modifier = Modifier.testTag("source-listing:popular"))
                    if (latest) CompactDropdownMenuItem({ CompactDropdownMenuText(desktopText("browse.latest")) },
                        { dismiss(); query = ""; controller.browseUnfiltered(latest = true) },
                        modifier = Modifier.testTag("source-listing:latest"))
                    // Android's sort button opens the filter sheet, whose tag section this item stands for.
                    if (tagGroups.isNotEmpty()) {
                        CompactDropdownMenuItem({ CompactDropdownMenuText(
                            if (state.browseTags.isEmpty()) AndroidStrings["tags"]
                            else "${AndroidStrings["tags"]} (${state.browseTags.size})") },
                            { dismiss(); tagCatalog = true }, modifier = Modifier.testTag("source-tags"))
                        HorizontalDivider()
                    }
                    val others = orders.filter { it != "POPULARITY" && it != "UPDATED" }
                    if (others.isNotEmpty()) {
                        if (popular || latest) HorizontalDivider()
                        orders.forEach { order ->
                            CompactDropdownMenuItem({ CompactDropdownMenuText(DesktopSourceLabels.sortOrder(order)) },
                                { dismiss(); controller.browseOrdered(order) },
                                modifier = Modifier.testTag("source-sort:$order"),
                                trailingIcon = if (order == state.browseOrder) {
                                    { Icon(painterResource("icons/ic_check.svg"), null,
                                        tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp)) }
                                } else null)
                        }
                    }
                },
            ),
            TopBarActionItem(
                key = "filters",
                icon = painterResource("icons/ic_filter_menu.svg"),
                label = if (state.appliedFilters.isEmpty()) desktopText("browse.filters")
                    else desktopText("browse.filtersApplied"),
                onClick = { controller.filters() },
                enabled = enabled,
                badge = state.appliedFilters.isNotEmpty(),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("source-filters"),
            ).takeIf { state.descriptor?.isDynamicFilteringSupported == true },
            TopBarActionItem(
                key = "settings",
                icon = painterResource("icons/ic_settings.svg"),
                label = desktopText("browse.sourceSettings"),
                onClick = { controller.preferences() },
                enabled = enabled,
                modifier = Modifier.testTag("source-settings"),
            ).takeIf { state.descriptor?.isPreferencesSupported == true },
        ),
        moreIcon = painterResource("icons/ic_more_vert.svg"),
        moreLabel = desktopText("common.more"),
        surface = { modifier, content -> DesktopControlSurface(modifier, RoundedCornerShape(percent = 50), content = content) },
        menuHost = { expanded, onDismiss, _, content -> DropdownMenu(expanded, onDismiss, content = content) },
        modifier = Modifier.padding(top = inset, start = 12.dp),
        backModifier = Modifier.testTag("source-back"),
    )
    }
    }
}

@Composable
internal fun ContentGrid(contents: List<SourceContent>, enabled: Boolean, covers: DesktopCovers,
    onOpen: (SourceContent) -> Unit, progressOf: (SourceContent) -> Float? = { null },
    newChaptersOf: (SourceContent) -> Int = { 0 },
    /** Android's pin badge: only the favourites shelf carries it, so every other grid keeps the default. */
    pinnedOf: (SourceContent) -> Boolean = { false },
    /** Android's favourites folders: the works a folder card gathers, 0 for a single work. */
    folderSizeOf: (SourceContent) -> Int = { 0 },
    /** Up to 4 works whose covers form a collage for a favourites folder card. */
    folderCoversOf: (SourceContent) -> List<SourceContent> = { emptyList() },
    /** Null is plain browsing; a set turns each card into a selection target, as Android's list does on long press. */
    selectedIds: Set<Long>? = null, onToggleSelection: (SourceContent) -> Unit = {},
    /** Android's list mode: the shelves can render one work per row instead of the poster grid. */
    listMode: org.skepsun.kototoro.core.prefs.ListMode =
        org.skepsun.kototoro.core.prefs.ListMode.COMPACT_GRID,
    /** Android's grid size, percent of the default card width (the shelves' display options). */
    gridSize: Int = 100,
    metaOf: (SourceContent) -> String = { it.authors.joinToString().ifBlank { it.source.name } },
    captionOf: (SourceContent) -> String? = { null },
    /** Shared near-end loading requests one more batch per observed item count. */
    onReachEnd: (() -> Unit)? = null,
    /** Set when the source has no more batches: the footer then stops asking and the row below says so. */
    endReached: Boolean = false, collectionState: ContentCollectionState? = null,
    /** Android's grouped lists (history by date or progress): a header row whenever the label changes. */
    groupOf: ((SourceContent) -> String?)? = null,
    /** The floating top bar's height: rows start below it and scroll beneath it. */
    contentPadding: PaddingValues = PaddingValues(0.dp),
    /** Shown after the last row once [endReached], as Android's paging list ends (browse only). */
    endLabel: String? = null,
    /** Leads the rows and scrolls with them (a page's summary card and chips). */
    header: (@Composable () -> Unit)? = null) {
    if (contents.isEmpty()) {
        Box(Modifier.padding(contentPadding)) { EmptyPanel(desktopText("browse.noWorks"), desktopText("browse.noWorksDetail")) }
        return
    }
    val rows = remember(contents, groupOf) { contentRows(contents, groupOf) }
    if (!listMode.isGrid) {
        ContentRowList(contents, rows, enabled, covers, onOpen, progressOf, newChaptersOf, pinnedOf, folderSizeOf,
            folderCoversOf, selectedIds, onToggleSelection, metaOf, collectionState?.list,
            detailed = listMode == org.skepsun.kototoro.core.prefs.ListMode.DETAILED_LIST, contentPadding = contentPadding,
            header = header)
        return
    }
    val titleOverlay = listMode.hasTitleOverlay
    val gridScale = gridSize / 100f
    val isIosStyle = LocalDesktopInterfaceStyle.current == DesktopInterfaceStyle.IOS
    val rimBorderBrush = rememberCoverRimBorderBrush(isIosStyle, isDark = LocalDesktopDark.current)
    ContentCollectionGrid(count = rows.size, key = { rows[it].key(contents) },
        fullSpan = { rows[it] is ContentRow.Header }, contentType = { rows[it].javaClass },
        columns = GridCells.Adaptive((112 * gridScale).dp), state = collectionState?.grid ?: rememberLazyGridState(),
        verticalArrangement = Arrangement.spacedBy(posterGridRowSpacing(titleOverlay)),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxSize().testTag("content-grid"),
        contentPadding = contentPadding, header = header,
        canLoadMore = onReachEnd != null && !endReached,
        onLoadMore = { onReachEnd?.invoke() },
        footer = if (onReachEnd != null && !endReached) ({
            Box(Modifier.fillMaxWidth().height(40.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp).testTag("content-loading"), strokeWidth = 2.dp)
            }
        }) else if (endReached && endLabel != null) ({
            Box(Modifier.fillMaxWidth().height(48.dp), contentAlignment = Alignment.Center) {
                Text(endLabel, color = Muted, fontSize = 13.sp, modifier = Modifier.testTag("browse-no-more"))
            }
        }) else null,
    ) { index ->
        val row = rows[index]
        if (row is ContentRow.Header) ContentGroupHeader(row.title) else {
        val content = contents[(row as ContentRow.Work).index]
        val selecting = selectedIds != null
        val isSelected = selectedIds?.contains(content.id) == true
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val style = CompactPosterCardStyle(maxWidth, maxWidth * (136f / 96f), 12.dp)
            val metrics = remember(maxWidth) { contentCardBadgeMetricsFor(maxWidth) }
            val percent = progressOf(content)?.takeIf { ReadingProgress.isValid(it) }
            val hasProgressBar = percent != null && percent > 0f
            ContentPosterCard(ContentCardPresentation(content.id, content.title), style,
                caption = captionOf(content),
                rimBorderBrush = rimBorderBrush,
                onClick = { if (selecting) onToggleSelection(content) else onOpen(content) },
                onLongClick = { onToggleSelection(content) },
                enabled = enabled, isSelected = isSelected, compactOverlay = titleOverlay,
                cellContentPadding = PaddingValues(0.dp),
                // Android keeps the cover title clear of the progress bar the same way.
                titleBottomInset = if (titleOverlay && hasProgressBar) ContentCardBottomProgressBarHeight else 0.dp,
                isFolder = folderSizeOf(content) > 0,
                modifier = Modifier.testTag("content:${content.id}"),
                cover = {
                    DesktopFolderOrSingleCover(content, folderCoversOf(content), covers, Modifier.matchParentSize())
                },
                overlays = {
                    // The shared two-group layout Android's cards use: each badge is placed by its kind
                    // (the language with where the work comes from, the pin with its state) and the
                    // new-chapter counter leads the end capsule; only drawing the items is desktop's.
                    val newChapters = newChaptersOf(content)
                    val locale = content.source.locale.substringBefore('-').substringBefore('_').uppercase()
                    val shown = buildSet {
                        if (locale.isNotBlank()) add("language")
                        if (pinnedOf(content)) add("pin")
                        if (folderSizeOf(content) > 0) add("folder")
                    }
                    ContentCardBadgeGroups(
                        shown = shown,
                        counter = contentCardCounterLabel(newChapters),
                        isIosStyle = isIosStyle,
                        metrics = metrics,
                        edgePadding = 5.dp,
                        counterModifier = Modifier.testTag("content-new-chapters:${content.id}")
                            .semantics { contentDescription = desktopText("library.newChapters", newChapters) },
                    ) { key, color ->
                        when (key) {
                            "language" -> Box(Modifier.testTag("content-language:${content.id}")) {
                                ContentCardBadgeText(locale, color, metrics)
                            }
                            "pin" -> Icon(painterResource("icons/ic_pin.svg"), desktopText("library.pinned"),
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(metrics.iconSize).testTag("content-pinned:${content.id}"))
                            "folder" -> Row(verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                                modifier = Modifier.testTag("content-folder:${content.id}")) {
                                Icon(painterResource("icons/ic_folder.svg"), uiString("favourites_folder"),
                                    tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(metrics.iconSize))
                                ContentCardBadgeText(folderSizeOf(content).toString(), color, metrics)
                            }
                        }
                    }
                },
                progress = {
                    if (percent != null) ContentCardBottomProgressBar(percent,
                        Modifier.align(Alignment.BottomCenter).testTag("content-progress:${content.id}"))
                },
            )
        }
        }
    }
}

/** A grouped list's row: a section title or the work at [Work.index] of the contents. */
internal sealed interface ContentRow {
    data class Header(val title: String, val position: Int) : ContentRow
    data class Work(val index: Int) : ContentRow

    fun key(contents: List<SourceContent>): Any = when (this) {
        is Header -> "header:$position:$title"
        is Work -> contents[index].id
    }
}

internal fun contentRows(contents: List<SourceContent>, groupOf: ((SourceContent) -> String?)?): List<ContentRow> {
    if (groupOf == null) return contents.indices.map(ContentRow::Work)
    val rows = ArrayList<ContentRow>(contents.size + 8)
    var previous: String? = null
    contents.forEachIndexed { index, content ->
        val group = groupOf(content)
        if (group != null && group != previous) rows += ContentRow.Header(group, rows.size)
        previous = group
        rows += ContentRow.Work(index)
    }
    return rows
}

@Composable
private fun ContentGroupHeader(title: String) {
    Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = Ink,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 2.dp).testTag("content-group:$title"))
}

/**
 * Android's LIST mode: a thumbnail, the title, one supporting line and the progress bar. Rows keep the card's
 * `content:<id>` tag and the same click/long-press semantics, so selection and navigation stay unchanged.
 */
@Composable
private fun ContentRowList(contents: List<SourceContent>, rows: List<ContentRow>, enabled: Boolean, covers: DesktopCovers,
    onOpen: (SourceContent) -> Unit, progressOf: (SourceContent) -> Float?, newChaptersOf: (SourceContent) -> Int,
    pinnedOf: (SourceContent) -> Boolean, folderSizeOf: (SourceContent) -> Int,
    folderCoversOf: (SourceContent) -> List<SourceContent>,
    selectedIds: Set<Long>?, onToggleSelection: (SourceContent) -> Unit, metaOf: (SourceContent) -> String,
    listState: LazyListState? = null,
    /** Android's DETAILED_LIST: a larger cover and the work's tags under the supporting line. */
    detailed: Boolean = false, contentPadding: PaddingValues = PaddingValues(0.dp),
    header: (@Composable () -> Unit)? = null) {
    val coverWidth = if (detailed) 72.dp else 48.dp
    val coverHeight = if (detailed) 108.dp else 72.dp
    val isIosStyle = LocalDesktopInterfaceStyle.current == DesktopInterfaceStyle.IOS
    val rimBorderBrush = rememberCoverRimBorderBrush(isIosStyle, isDark = LocalDesktopDark.current)
    ContentCollectionColumn(count = rows.size, key = { rows[it].key(contents) },
        contentType = { rows[it].javaClass },
        state = listState ?: rememberLazyListState(), modifier = Modifier.fillMaxSize().testTag("content-list"),
        contentPadding = contentPadding, header = header,
        verticalArrangement = Arrangement.spacedBy(8.dp)) { index ->
        val row = rows[index]
        if (row is ContentRow.Header) ContentGroupHeader(row.title) else {
        val content = contents[(row as ContentRow.Work).index]
        val selecting = selectedIds != null
        val isSelected = selectedIds?.contains(content.id) == true
        val percent = progressOf(content)?.takeIf { ReadingProgress.isValid(it) }
        val newChapters = newChaptersOf(content)
        ContentCompactCard(
            ContentCardPresentation(content.id, content.title, subtitle = metaOf(content),
                supportingText = if (detailed) content.tags.joinToString(" · ") { it.title }.ifBlank { null } else null),
            onClick = { if (selecting) onToggleSelection(content) else onOpen(content) },
            onLongClick = { onToggleSelection(content) },
            enabled = enabled, isSelected = isSelected,
            modifier = Modifier.testTag("content:${content.id}"),
            cover = {
                TabletPosterCover(content.title, CompactPosterCardStyle(coverWidth, coverHeight, 10.dp),
                    rimBorderBrush = rimBorderBrush, modifier = Modifier.width(coverWidth).height(coverHeight),
                    cover = {
                        DesktopFolderOrSingleCover(content, folderCoversOf(content), covers, Modifier.matchParentSize())
                    }, compactOverlay = false, isFolder = folderSizeOf(content) > 0)
            },
            titleLeading = {
                if (folderSizeOf(content) > 0) Icon(painterResource("icons/ic_folder.svg"),
                    uiString("favourites_folder"), tint = Accent,
                    modifier = Modifier.size(16.dp).testTag("content-folder:${content.id}"))
                if (pinnedOf(content)) Icon(painterResource("icons/ic_pin.svg"),
                    desktopText("library.pinned"), tint = Accent,
                    modifier = Modifier.size(16.dp).testTag("content-pinned:${content.id}"))
            },
            status = {
                if (newChapters > 0) Text(desktopText("library.newChapters", newChapters),
                    fontSize = 12.sp, color = Accent,
                    modifier = Modifier.padding(top = 5.dp).testTag("content-new-chapters:${content.id}"))
                if (percent != null) ContentCardBottomProgressBar(percent,
                    Modifier.fillMaxWidth().padding(top = 5.dp).testTag("content-progress:${content.id}"))
            },
        )
        }
    }
}

@Composable
private fun DesktopFolderOrSingleCover(
    content: SourceContent,
    folderCovers: List<SourceContent>,
    covers: DesktopCovers,
    modifier: Modifier = Modifier,
) {
    if (folderCovers.size > 1) {
        FolderCollageCover(count = folderCovers.size, modifier = modifier) { index ->
            DesktopCover(folderCovers[index], covers, Modifier.matchParentSize())
        }
    } else {
        DesktopCover(content, covers, modifier)
    }
}

@Composable
private fun Details(controller: DesktopController, state: DesktopAppState) {
    DesktopTabletDetails(controller, state)
}
@Composable
private fun EmptyPanel(title: String, detail: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, color = Ink)
            Text(detail, color = Muted)
        }
    }
}
