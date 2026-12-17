package org.skepsun.kototoro.desktop.app

import org.skepsun.kototoro.core.details.DetailsChapterRef
import org.skepsun.kototoro.core.appearance.VisualPreferenceKeys
import org.skepsun.kototoro.core.appearance.VisualPreset
import org.skepsun.kototoro.core.appearance.VisualPresets
import org.skepsun.kototoro.core.ui.buttons.OutlinedButton
import org.skepsun.kototoro.core.ui.compose.DetailsMediaStyle
import org.skepsun.kototoro.core.ui.compose.ExpandableDescriptionText
import org.skepsun.kototoro.core.ui.compose.NovelBookCoverFrame
import org.skepsun.kototoro.core.ui.compose.NovelCatalogEntryRow
import org.skepsun.kototoro.core.ui.compose.NovelEditorialSynopsisBody
import org.skepsun.kototoro.core.ui.compose.NovelHeroHeaderContent
import org.skepsun.kototoro.core.ui.compose.NovelMetricItem
import org.skepsun.kototoro.core.ui.compose.NovelMetricsStrip
import org.skepsun.kototoro.core.ui.compose.VideoHeroHeaderContent
import org.skepsun.kototoro.core.ui.compose.detailsMediaStylePolicy
import androidx.compose.ui.unit.TextUnit
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.skepsun.kototoro.core.source.SourceChapter
import org.skepsun.kototoro.core.ui.adaptive.*
import org.skepsun.kototoro.core.ui.chapters.*
import org.skepsun.kototoro.core.ui.settings.SettingsGroup
import org.skepsun.kototoro.core.ui.settings.SettingsRowDivider
import org.skepsun.kototoro.core.ui.settings.SettingsSectionHeader
import org.skepsun.kototoro.core.ui.settings.SettingsValueRow
import org.skepsun.kototoro.desktop.runtime.DesktopNavItem

/** Windows supplies destination actions and artwork to the shared Android tablet bar. */
@Composable
internal fun DesktopNavigationRail(controller: DesktopController, state: DesktopAppState, enabled: Boolean) {
    // The configured order from 更多 -> 导航配置, then Windows' "more" pinned last so the exit never disappears.
    val navSettings by controller.navSettings.collectAsState()
    val destinations = navSettings.items.map { TabletNavigationDestination(desktopNavItemId(it), desktopNavItemLabel(it)) } +
        TabletNavigationDestination(DESKTOP_NAV_MORE_ID, desktopText("common.more"))
    val selected = when (state.screen) {
        DesktopScreen.HOME, DesktopScreen.SEARCH -> desktopNavItemId(DesktopNavItem.HOME)
        DesktopScreen.FEED -> desktopNavItemId(DesktopNavItem.SUBSCRIPTIONS)
        DesktopScreen.LIBRARY -> desktopNavItemId(DesktopNavItem.FAVOURITES)
        DesktopScreen.EXPLORE, DesktopScreen.DETAILS, DesktopScreen.PREFERENCES -> desktopNavItemId(DesktopNavItem.BROWSE)
        DesktopScreen.HISTORY -> desktopNavItemId(DesktopNavItem.HISTORY)
        DesktopScreen.BOOKMARKS -> desktopNavItemId(DesktopNavItem.BOOKMARKS)
        DesktopScreen.UPDATED -> desktopNavItemId(DesktopNavItem.UPDATED)
        DesktopScreen.SUGGESTIONS -> desktopNavItemId(DesktopNavItem.SUGGESTIONS)
        else -> DESKTOP_NAV_MORE_ID
    }
    val updates = state.feed.updateRowsByOwnerId.size
    val navigate: (Int) -> Unit = { id -> when (id) {
        desktopNavItemId(DesktopNavItem.SUBSCRIPTIONS) -> controller.subscriptions()
        desktopNavItemId(DesktopNavItem.FAVOURITES) -> controller.library()
        desktopNavItemId(DesktopNavItem.BROWSE) -> controller.explore()
        desktopNavItemId(DesktopNavItem.HISTORY) -> controller.library(true)
        desktopNavItemId(DesktopNavItem.HOME) -> controller.home()
        desktopNavItemId(DesktopNavItem.BOOKMARKS) -> controller.showBookmarks()
        desktopNavItemId(DesktopNavItem.UPDATED) -> controller.showUpdates()
        desktopNavItemId(DesktopNavItem.SUGGESTIONS) -> controller.showSuggestions()
        else -> controller.more()
    } }
    // Re-selecting "browse" inside a source goes back to the source grid, like Android's tab re-tap.
    val reselect: (Int) -> Unit = { id ->
        if (id == desktopNavItemId(DesktopNavItem.BROWSE) && state.screen == DesktopScreen.EXPLORE &&
            state.selectedSource != null) {
            controller.exitSource()
        } else {
            navigate(id)
        }
    }
    // Android's tablet bar (iPhone Duo's vertical bar): destinations grouped in one capsule along the window's right
    // edge. Windows keeps the labels on, since a desktop window has the height and "更多" reads better named.
    // The bar floats over the page instead of holding a full-height column: it is as tall as its capsule and pinned to
    // the bottom-right corner, so the page runs to the window edge beneath it. The height is clamped to the space the
    // window gives, so a short window still compresses the capsule through resolveVerticalBarLayout.
    BoxWithConstraints(Modifier
        .width(DesktopRailReservedWidth)
        .testTag("tablet-navigation")) {
        val capsuleHeight = tabletVerticalBarCapsuleHeight(destinations.size, showLabels = true) +
            DesktopVerticalBarEdgeGap * 2
        Box(Modifier.height(minOf(maxHeight, capsuleHeight))) {
        TabletVerticalBar(destinations, selected, navigate, reselect,
            icon = { id, isSelected ->
                val resource = when (id) {
                    desktopNavItemId(DesktopNavItem.HOME) -> "ic_home"
                    desktopNavItemId(DesktopNavItem.SUBSCRIPTIONS) -> "ic_feed"
                    desktopNavItemId(DesktopNavItem.FAVOURITES) ->
                        if (isSelected) "ic_heart" else "ic_heart_outline"
                    desktopNavItemId(DesktopNavItem.BROWSE) -> "ic_explore_normal"
                    desktopNavItemId(DesktopNavItem.HISTORY) -> "ic_history"
                    desktopNavItemId(DesktopNavItem.BOOKMARKS) -> "ic_bookmark"
                    desktopNavItemId(DesktopNavItem.UPDATED) -> "ic_updated"
                    desktopNavItemId(DesktopNavItem.SUGGESTIONS) -> "ic_suggestion"
                    else -> "ic_more_vert"
                }
                androidx.compose.material3.BadgedBox(badge = {
                    if (id == desktopNavItemId(DesktopNavItem.SUBSCRIPTIONS) && updates > 0) {
                        androidx.compose.material3.Badge(Modifier.testTag("nav-feed-badge")) {
                            androidx.compose.material3.Text(if (updates > 99) "99+" else updates.toString())
                        }
                    }
                }) {
                    androidx.compose.material3.Icon(rememberDesktopPainter("icons/$resource.svg"), null,
                        modifier = Modifier.size(24.dp))
                }
            },
            capsule = { capsuleModifier, content ->
                DesktopControlSurface(capsuleModifier, RoundedCornerShape(percent = 50),
                    org.skepsun.kototoro.core.ui.glass.GlassComponentRole.BottomBar, content)
            },
            modifier = Modifier.padding(horizontal = DesktopVerticalBarEdgeGap, vertical = DesktopVerticalBarEdgeGap),
            showLabels = true, enabled = enabled,
            // Android's bar (KototoroBottomNav): the accent on iOS, the indicator's content colour on Material.
            selectedContentColor = if (LocalDesktopInterfaceStyle.current == DesktopInterfaceStyle.IOS) {
                androidx.compose.material3.MaterialTheme.colorScheme.primary
            } else androidx.compose.material3.MaterialTheme.colorScheme.onSecondaryContainer,
            indicatorColor = if (LocalDesktopInterfaceStyle.current == DesktopInterfaceStyle.IOS) {
                androidx.compose.material3.MaterialTheme.colorScheme.onSurface.copy(alpha = .10f)
            } else androidx.compose.material3.MaterialTheme.colorScheme.secondaryContainer,
            itemModifier = { id -> Modifier.testTag("nav:${destinations.first { it.id == id }.title}") },
        )
        }
    }
}

/** Gap between the vertical bar and the window edges; the bar is this much plus [TabletVerticalBarControlWidth] wide. */
internal val DesktopVerticalBarEdgeGap = 8.dp

/**
 * The width the floating bar takes from the window's right edge: its control column plus the gap on both sides.
 * Floating elements pinned to the bottom-right corner keep this much free so they never sit under the capsule.
 */
internal val DesktopRailReservedWidth = DesktopVerticalBarEdgeGap * 2 + TabletVerticalBarControlWidth

/** The rail id of "更多"; the configured destinations use their own stable ids so navigation never re-maps. */
internal const val DESKTOP_NAV_MORE_ID = 3

/** Stable ids for the configurable destinations, kept equal to the ids the rail has always used. */
internal fun desktopNavItemId(item: DesktopNavItem): Int = when (item) {
    DesktopNavItem.HOME -> 4
    DesktopNavItem.FAVOURITES -> 0
    DesktopNavItem.BROWSE -> 1
    DesktopNavItem.HISTORY -> 2
    DesktopNavItem.SUBSCRIPTIONS -> 5
    DesktopNavItem.BOOKMARKS -> 6
    DesktopNavItem.UPDATED -> 7
    DesktopNavItem.SUGGESTIONS -> 8
}

/** The label the rail and the configuration page both draw; the same words the desktop catalog gave each tab. */
internal fun desktopNavItemLabel(item: DesktopNavItem): String = when (item) {
    DesktopNavItem.HOME -> desktopText("nav.home")
    DesktopNavItem.FAVOURITES -> desktopText("nav.favourites")
    DesktopNavItem.BROWSE -> desktopText("nav.browse")
    DesktopNavItem.HISTORY -> desktopText("nav.history")
    DesktopNavItem.SUBSCRIPTIONS -> AndroidStrings["feed"]
    // Android's `NavItem.BOOKMARKS` takes `R.string.notes` for the same destination.
    DesktopNavItem.BOOKMARKS -> AndroidStrings["notes"]
    // Android's `NavItem.UPDATED` label is `R.string.updated`.
    DesktopNavItem.UPDATED -> AndroidStrings["updated"]
    // Android's `NavItem.SUGGESTIONS` label is `R.string.suggestions`.
    DesktopNavItem.SUGGESTIONS -> AndroidStrings["suggestions"]
}

/** Android tablet details keep artwork/metadata separate from the independently scrolling chapter list. */
@Composable
internal fun DesktopTabletDetails(controller: DesktopController, state: DesktopAppState) {
    val content = state.content ?: return
    val mediaStylePolicy = remember(content.source.contentType) {
        detailsMediaStylePolicy(content.source.contentType)
    }
    val initialVideoGrid = remember(content.id, content.chapters, state.chapterBranch, mediaStylePolicy) {
        if (!mediaStylePolicy.useInlineEpisodePreview) {
            false
        } else {
            val branchChapters = chaptersOfBranch(content.chapters.orEmpty(), SourceChapter::branch, state.chapterBranch)
            val titles = branchChapters.map { stripEpisodeLinePrefix(desktopChapterTitle(it), state.chapterBranch) }
            titles.isNotEmpty() && !hasLongEpisodeTitles(titles)
        }
    }
    val directory = remember(content.id) { DesktopDetailsChapterState(initialGrid = initialVideoGrid) }
    val sourceDisplayName = remember(state.sources, content.source.name) {
        state.sources.firstOrNull { it.source.name == content.source.name }?.displayName ?: content.source.name
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        DesktopArtworkBackground(
            content = content,
            cache = controller.session.covers,
            modifier = Modifier.matchParentSize(),
        )
        val expanded = tabletLayoutClass(LocalDesktopWindowWidth.current.value.toInt(), true) == TabletLayoutClass.EXPANDED
        val summary: @Composable (Modifier) -> Unit = { modifier ->
            Column(modifier, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(content.title, style = if (expanded) MaterialTheme.typography.headlineLarge else MaterialTheme.typography.titleLarge)
                Text(content.authors.joinToString(" · ").ifBlank { desktopText("details.authorsUnknown") }, color = Muted)
                Text(sourceDisplayName, color = Accent, fontSize = 12.sp)
                // One prominent action that names the chapter it opens, then the secondary actions grouped by task.
                DesktopDetailsPrimaryButton(controller, state, content)
                DesktopDetailsSecondaryRow(controller, state, content, Modifier.fillMaxWidth())
            }
        }
        val availableTabs = remember(mediaStylePolicy.showBookmarksTab) {
            if (mediaStylePolicy.showBookmarksTab) DesktopDetailsTab.entries
            else listOf(DesktopDetailsTab.CHAPTERS)
        }
        var tab by remember(content.id, availableTabs) { mutableStateOf(DesktopDetailsTab.CHAPTERS) }
        val activeTab = if (tab in availableTabs) tab else DesktopDetailsTab.CHAPTERS
        val bookmarks = remember(state.bookmarks, content.id) { state.bookmarks.count { it.contentId == content.id } }
        val metadata: @Composable (Modifier) -> Unit = { modifier ->
            Column(modifier.then(if (expanded) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)) {
                if (mediaStylePolicy.useCenteredHeroHeader) {
                    val allChapters = content.chapters.orEmpty()
                    val branchChapters = remember(allChapters, state.chapterBranch) {
                        chaptersOfBranch(allChapters, SourceChapter::branch, state.chapterBranch)
                    }
                    val currentEpisodeIndex = remember(branchChapters, state.detailsChapterId) {
                        state.detailsChapterId?.let { id -> branchChapters.indexOfFirst { it.id == id } } ?: -1
                    }
                    val episodeProgress = remember(branchChapters.size, currentEpisodeIndex) {
                        when {
                            branchChapters.isEmpty() -> null
                            currentEpisodeIndex >= 0 -> "${currentEpisodeIndex + 1}/${branchChapters.size}"
                            else -> "0/${branchChapters.size}"
                        }
                    }
                    val metadataLine = remember(content.state, episodeProgress, content.authors) {
                        listOfNotNull(
                            desktopContentStatusLabel(content.state),
                            episodeProgress,
                            content.authors.take(2).joinToString(" · ").takeIf { it.isNotBlank() },
                        ).joinToString(" · ")
                    }
                    val progressFraction = if (currentEpisodeIndex >= 0 && branchChapters.isNotEmpty()) {
                        (currentEpisodeIndex + 1).toFloat() / branchChapters.size.toFloat()
                    } else {
                        null
                    }
                    VideoHeroHeaderContent(
                        title = content.title,
                        alternateTitlesText = content.altTitles.firstOrNull { it.isNotBlank() }.orEmpty(),
                        metadataSummary = metadataLine,
                        onMetadataClick = { tab = DesktopDetailsTab.CHAPTERS },
                        heroClearanceHeight = if (expanded) 128.dp else 160.dp,
                        progressPercent = progressFraction,
                        sourceChips = {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                            ) {
                                Text(
                                    text = sourceDisplayName,
                                    color = Accent,
                                    style = MaterialTheme.typography.labelMedium,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                                )
                            }
                        },
                        primaryPlayAction = {
                            DesktopDetailsPrimaryButton(
                                controller = controller,
                                state = state,
                                content = content,
                                shape = RoundedCornerShape(999.dp),
                                fillWidth = false,
                                modifier = Modifier.widthIn(min = 200.dp, max = 360.dp),
                            )
                        },
                        quickActions = {
                            // Task order: how this work gets read first, then whether it is kept.
                            if (!state.readerIncognito) {
                                DesktopIncognitoReadingButton(
                                    !state.busy && allChapters.isNotEmpty(),
                                    { controller.readIncognito() },
                                    Modifier.heightIn(min = 42.dp),
                                )
                            }
                            OutlinedButton(
                                onClick = { controller.toggleFavourite() },
                                enabled = !state.busy,
                                shape = RoundedCornerShape(999.dp),
                                modifier = Modifier.heightIn(min = 42.dp).testTag("preview-favourite"),
                            ) {
                                Text(desktopFavouriteLabel(state.isFavourite))
                            }
                        },
                    )
                } else if (mediaStylePolicy.style == DetailsMediaStyle.NOVEL) {
                    val novelChapters = content.chapters.orEmpty()
                    val novelMetadataLine = remember(content.state, novelChapters.size) {
                        listOfNotNull(
                            desktopContentStatusLabel(content.state),
                            novelChapters.size.takeIf { it > 0 }?.let { "${it}" },
                        ).joinToString(" · ")
                    }
                    NovelHeroHeaderContent(
                        title = content.title,
                        authorText = content.authors.filter { it.isNotBlank() }.joinToString(" · ").ifBlank {
                            content.authors.firstOrNull().orEmpty()
                        },
                        alternateTitlesText = content.altTitles.firstOrNull { it.isNotBlank() }.orEmpty(),
                        bookMetadataLine = novelMetadataLine,
                        coverSlot = {
                            NovelBookCoverFrame(width = if (expanded) 136.dp else 120.dp) {
                                DesktopCover(
                                    content = content,
                                    cache = controller.session.covers,
                                    modifier = Modifier.fillMaxSize().background(Accent.copy(alpha = .06f)),
                                    large = true,
                                )
                            }
                        },
                        titleExtraSlot = {
                            Text(
                                text = content.title,
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold,
                            )
                        },
                        sourceChipsSlot = {
                            Text(
                                text = sourceDisplayName,
                                color = Accent,
                                style = MaterialTheme.typography.labelMedium,
                            )
                        },
                        quickActionsSlot = {
                            DesktopDetailsPrimaryButton(
                                controller = controller,
                                state = state,
                                content = content,
                                shape = RoundedCornerShape(999.dp),
                                fillWidth = false,
                                minHeight = 42.dp,
                            )
                            if (!state.readerIncognito) {
                                DesktopIncognitoReadingButton(
                                    !state.busy && !content.chapters.isNullOrEmpty(),
                                    { controller.readIncognito() },
                                    Modifier.heightIn(min = 42.dp),
                                )
                            }
                            OutlinedButton(
                                onClick = { controller.toggleFavourite() },
                                enabled = !state.busy,
                                shape = RoundedCornerShape(999.dp),
                                modifier = Modifier.heightIn(min = 42.dp).testTag("preview-favourite"),
                            ) {
                                Text(desktopFavouriteLabel(state.isFavourite))
                            }
                        },
                    )
                    val desktopChapters = content.chapters.orEmpty()
                    val currentChapterIdx = state.detailsChapterId?.let { id ->
                        desktopChapters.indexOfFirst { it.id == id }
                    } ?: -1
                    val desktopMetrics = buildList {
                        add(
                            NovelMetricItem(
                                label = AndroidStrings["chapters"],
                                value = "${desktopChapters.size}",
                                subtitle = desktopContentStatusLabel(content.state),
                            ),
                        )
                        add(
                            NovelMetricItem(
                                label = AndroidStrings["details_my_reading"],
                                value = if (currentChapterIdx >= 0 && desktopChapters.isNotEmpty()) {
                                    "${((currentChapterIdx + 1) * 100 / desktopChapters.size)}%"
                                } else {
                                    AndroidStrings["details_not_started"]
                                },
                                subtitle = if (currentChapterIdx >= 0 && desktopChapters.isNotEmpty()) {
                                    "${currentChapterIdx + 1}/${desktopChapters.size}"
                                } else {
                                    null
                                },
                            ),
                        )
                        state.detailsReadingTime?.takeUnless { it.isEmpty }?.let { rt ->
                            add(
                                NovelMetricItem(
                                    label = desktopText("details.readingTime"),
                                    value = desktopReadingTimeText(rt),
                                ),
                            )
                        }
                        if (content.rating > 0f) {
                            add(
                                NovelMetricItem(
                                    label = AndroidStrings["rating"],
                                    value = "${(content.rating * 10f).toInt() / 10f} ★",
                                ),
                            )
                        }
                    }
                    NovelMetricsStrip(items = desktopMetrics)
                } else if (expanded) {
                    DesktopCover(content, controller.session.covers, Modifier.width(180.dp).aspectRatio(2f / 3f)
                        .align(Alignment.CenterHorizontally).clip(RoundedCornerShape(16.dp))
                        .background(Accent.copy(alpha = .06f)), large = true)
                    summary(Modifier.fillMaxWidth())
                } else Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    DesktopCover(content, controller.session.covers, Modifier.width(140.dp).aspectRatio(2f / 3f)
                        .clip(RoundedCornerShape(16.dp)).background(Accent.copy(alpha = .06f)), large = true)
                    summary(Modifier.weight(1f))
                }
                content.description?.takeIf(String::isNotBlank)?.let {
                    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface) {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(desktopText("details.synopsis"), style = MaterialTheme.typography.titleMedium)
                            // Android's description: three lines fading out, a click on the text unfolds it all.
                            var expandedSynopsis by remember(content.id) { mutableStateOf(false) }
                            val cleanedSynopsis = it.replace(Regex("<[^>]*>"), "")
                            if (mediaStylePolicy.style == DetailsMediaStyle.NOVEL) {
                                NovelEditorialSynopsisBody(
                                    text = cleanedSynopsis,
                                    expanded = expandedSynopsis,
                                    onExpandedChange = { expandedSynopsis = it },
                                    collapsedMaxLines = mediaStylePolicy.synopsisCollapsedMaxLines,
                                    lineHeightScale = mediaStylePolicy.synopsisLineHeightScale,
                                    modifier = Modifier.testTag("details-description"),
                                )
                            } else {
                                ExpandableDescriptionText(
                                    text = cleanedSynopsis,
                                    expanded = expandedSynopsis,
                                    onExpandedChange = { expandedSynopsis = it },
                                    collapsedMaxLines = mediaStylePolicy.synopsisCollapsedMaxLines,
                                    modifier = Modifier.testTag("details-description"),
                                )
                            }
                        }
                    }
                }
                if (mediaStylePolicy.style == DetailsMediaStyle.NOVEL) {
                    val chapterCount = content.chapters?.size ?: 0
                    NovelCatalogEntryRow(
                        title = AndroidStrings["details_view_catalog"],
                        subtitle = if (chapterCount > 0) desktopText("details.chapters", chapterCount) else null,
                        onClick = { tab = DesktopDetailsTab.CHAPTERS },
                    )
                }
                DesktopDetailsInfo(content, enabled = !state.busy, warnings = state.sourceSettings,
                    readingTime = state.detailsReadingTime, heroVisible = mediaStylePolicy.useCenteredHeroHeader)
                if (content.source.contentType in setOf("MANGA", "NOVEL", "VIDEO")) {
                    DesktopAniListProgress(controller, content.id, state.chapterBranch, content.source.contentType == "VIDEO")
                    DesktopAniListBinding(controller, content)
                }
                DesktopCommunityRating(controller, content)
                DesktopDetailsRelated(controller, state)
            }
        }
        val tabs: @Composable (Modifier) -> Unit = { tabsModifier ->
            if (availableTabs.size > 1) {
                Row(tabsModifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    availableTabs.forEach { candidate ->
                        val label = when (candidate) {
                            DesktopDetailsTab.CHAPTERS -> desktopText("details.chapters", content.chapters?.size ?: 0)
                            DesktopDetailsTab.BOOKMARKS -> if (mediaStylePolicy.style == DetailsMediaStyle.NOVEL) {
                                "${AndroidStrings["notes"]} · $bookmarks"
                            } else {
                                desktopText("details.tabBookmarks", bookmarks)
                            }
                        }
                        OutlinedButton({ tab = candidate }, enabled = !state.busy,
                            colors = ButtonDefaults.outlinedButtonColors(containerColor =
                                if (activeTab == candidate) Accent.copy(alpha = .12f) else Color.Transparent),
                            modifier = Modifier.weight(1f, fill = false).testTag("details-tab:${candidate.name}")) {
                            Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
        if (expanded) {
            TabletDetailsPanes(Modifier.fillMaxSize().testTag("details-two-pane"),
                summary = { paneModifier ->
                    Surface(paneModifier, shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = .92f)) { metadata(Modifier.fillMaxSize()) }
                },
                chapters = { paneModifier ->
                    Column(paneModifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        tabs(Modifier.fillMaxWidth())
                        when (activeTab) {
                            DesktopDetailsTab.CHAPTERS -> DesktopDetailsChapters(controller, state, directory,
                                Modifier.weight(1f))
                            DesktopDetailsTab.BOOKMARKS -> DesktopDetailsBookmarks(controller, state,
                                Modifier.weight(1f))
                        }
                    }
                },
            )
        } else {
            Column(Modifier.fillMaxSize().testTag("details-stacked"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                tabs(Modifier.fillMaxWidth())
                when (activeTab) {
                    DesktopDetailsTab.CHAPTERS -> DesktopDetailsChapters(controller, state, directory,
                        Modifier.weight(1f), leadingContent = { metadata(Modifier.fillMaxWidth()) })
                    DesktopDetailsTab.BOOKMARKS -> DesktopDetailsBookmarks(controller, state, Modifier.weight(1f))
                }
            }
        }
    }
}

/** Android's details tabs; the Windows panes switch between the same two lists instead of scrolling past both. */
internal enum class DesktopDetailsTab { CHAPTERS, BOOKMARKS }

/** Android's chapter list pipeline: one branch, then order and search, then volume headers on what remains. */
internal data class DesktopChapterList(
    val options: List<ChapterBranchOption>,
    val selectedBranch: String?,
    val count: Int,
    val sections: List<ChapterSection<SourceChapter>>,
)

internal fun desktopChapterList(chapters: List<SourceChapter>, branch: String?, query: String,
    reversed: Boolean): DesktopChapterList {
    val collator = java.text.Collator.getInstance()
    val options = chapterBranchOptions(chapters, SourceChapter::branch, nullsFirst(Comparator { a, b -> collator.compare(a, b) }))
    val branchChapters = chaptersOfBranch(chapters, SourceChapter::branch, branch)
    val visible = branchChapters.let { if (reversed) it.asReversed() else it }
        .filter { query.isEmpty() || chapterMatchesQuery(query, it.title,
            it.numberLabel(), it.volume.takeIf { volume -> volume > 0 }?.toString()) }
    return DesktopChapterList(options, branchChapters.firstOrNull()?.branch.takeIf { options.isNotEmpty() },
        branchChapters.size, withVolumeSections(visible, SourceChapter::volume, SourceChapter::scanlator))
}
