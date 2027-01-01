package org.skepsun.kototoro.desktop.app

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.skepsun.kototoro.core.extensions.SourceEmptyHintKind
import org.skepsun.kototoro.core.extensions.sourceEmptyHintKind
import org.skepsun.kototoro.core.source.SourceEcosystem
import org.skepsun.kototoro.core.source.SourceListing
import org.skepsun.kototoro.source.host.PublicDiscoveryAddress
import org.skepsun.kototoro.sourcescore.domain.SourceQuality
import org.skepsun.kototoro.core.ui.buttons.Button
import org.skepsun.kototoro.core.ui.buttons.OutlinedButton
import org.skepsun.kototoro.core.ui.source.TabletSourceTile
import org.skepsun.kototoro.core.ui.source.SourceListRow
import org.skepsun.kototoro.desktop.runtime.DesktopNsfwTarget
import org.skepsun.kototoro.desktop.runtime.isNsfwSource
import org.skepsun.kototoro.explore.ui.compose.sourceQuickAccessMetrics

@Composable
internal fun rememberSourceQuality(controller: DesktopController, state: DesktopAppState): (SourceListing) -> SourceQuality? {
    val host = controller.session.scores.host
    val status by host.state.collectAsState()
    // Withdraw immediately; reading the private address preferences of scored rows belongs off the UI thread.
    if (!status.settings.download) return remember { { _: SourceListing -> null } }
    val eligible by key(status, state.sources, state.sourceNsfwOverrides) {
        produceState<Map<String, SourceQuality>>(emptyMap()) {
            value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                val read = host.discovery()
                val descriptors = controller.session.registry.installed().flatMap { it.sources }.associateBy { it.source.name }
                val store = controller.session.storage.preferences
                state.sources.mapNotNull { row ->
                    val name = row.source.name
                    val quality = read(row.source) ?: return@mapNotNull null
                    val supported = when (row.ecosystem) {
                        SourceEcosystem.MIHON, SourceEcosystem.ANIYOMI, SourceEcosystem.TSUNDOKU ->
                            descriptors[name]?.let { PublicDiscoveryAddress.extension(it, store) } == true
                        SourceEcosystem.KOTATSU, SourceEcosystem.KOTOTORO, SourceEcosystem.UMA ->
                            PublicDiscoveryAddress.parser(name, store)
                        else -> false
                    }
                    if (supported) name to quality else null
                }.toMap()
            }
        }
    }
    return remember(eligible) { { row -> eligible[row.source.name] } }
}

/**
 * The same source tile as Android quick access, with desktop source selection and icon fallback. Android's source
 * settings (§141) decide the order, whether this overview is a grid or a list, and the language headers.
 */
@Composable
internal fun DesktopSourceGrid(controller: DesktopController, state: DesktopAppState, enabled: Boolean) {
    var query by rememberSaveable { mutableStateOf("") }
    val settings = state.sourceSettings
    val scores = controller.session.scores.host
    val quality = rememberSourceQuality(controller, state)
    val sources = remember(quality, state.enabledSources, query, state.exploreFilter, settings, state.sourceNsfwOverrides) {
        val matches = state.enabledSources.filter {
            (it.displayName.contains(query, true) || it.source.locale.contains(query, true)) &&
                state.exploreFilter.accepts(it) &&
                !(settings.hidesNsfw(DesktopNsfwTarget.SOURCES) && it.isNsfwSource(state.sourceNsfwOverrides))
        }
        if (settings.sort == org.skepsun.kototoro.desktop.runtime.DesktopSourceSort.DEFAULT) {
            scores.recommended(matches) { it.source }
        } else settings.sorted(matches, quality)
    }
    val groups = remember(sources, settings) { settings.groups(sources) }
    val metrics = sourceQuickAccessMetrics(1.15f)
    // Android's floating browse bar: the title, search and filters float over the source grid, which scrolls beneath.
    val inset = LocalDesktopTopInset.current
    org.skepsun.kototoro.core.ui.topbar.FloatingTopBarScaffold(modifier = Modifier.fillMaxSize().testTag("source-pane"),
        backdropColor = Canvas, scrimColor = Canvas,
        topBarWidth = Modifier.desktopRailBleed().fillMaxWidth(), topBar = {
    Column(Modifier.fillMaxWidth().padding(top = inset, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            org.skepsun.kototoro.core.ui.topbar.TopBarTitleBlock(desktopText("nav.browse"))
            DesktopSearchField(query, { query = it }, desktopText("sourceGrid.search"), modifier = Modifier.weight(1f),
                enabled = enabled, tag = "source-grid-query")
            DesktopSourceFilterControls(
                state.exploreFilter, state.enabledSources, controller::exploreFilter, enabled, "explore",
            )
            DesktopTopBarButton({ controller.showExtensions() }, enabled = enabled,
                modifier = Modifier.testTag("source-grid-extensions")) { Text(desktopText("sourceGrid.extensions")) }
        }
        Text(desktopText("sourceGrid.sources", sources.size), fontWeight = FontWeight.SemiBold)
    }
    }) { inner ->
        val padding = PaddingValues(top = inner.calculateTopPadding())
        // Android's Explore empty states (§25): the header carries the count, so the body has to say *why* it is
        // empty and offer the one next step for that reason — the shared rule decides which reason it is.
        val emptyKind = sourceEmptyHintKind(
            totalSourceCount = state.enabledSources.size,
            visibleSourceCount = sources.size,
            isLoading = false,
        )
        if (emptyKind != SourceEmptyHintKind.NONE) {
            SourceGridEmptyState(emptyKind, enabled, topPadding = inner.calculateTopPadding(), resetFilters = {
                query = ""
                controller.exploreFilter(DesktopSourceFilter())
            }, controller::showExtensions)
            return@FloatingTopBarScaffold
        }
        if (settings.grid) {
            LazyVerticalGrid(GridCells.Adaptive(metrics.minCardWidth),
                modifier = Modifier.fillMaxSize().testTag("source-list"), contentPadding = padding,
                horizontalArrangement = Arrangement.spacedBy(metrics.gridSpacing),
                verticalArrangement = Arrangement.spacedBy(metrics.gridSpacing)) {
                groups.forEach { (language, entries) ->
                    if (language.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }, key = "header:$language") {
                        SourceGroupHeader(language)
                    }
                    items(entries, key = { it.source.name }) { source ->
                        var showsArtwork by remember(source.source.name) { mutableStateOf(false) }
                        TabletSourceTile(source.displayName, metrics.cardHeight + 18.dp, metrics.iconContainerSize,
                            metrics.iconSize, metrics.titleTextSize,
                            onClick = { controller.selectSource(source) },
                            modifier = Modifier.testTag("source:${source.source.name}"), enabled = enabled,
                            cardBackground = Color.Transparent,
                            supportingText = source.desktopSupportingText(),
                            quality = quality(source),
                            iconPlate = !showsArtwork,
                            icon = { iconModifier ->
                                DesktopSourceIcon(controller, source, iconModifier, 48.sp) { showsArtwork = it }
                            },
                        )
                    }
                }
            }
        } else {
            // Android's list mode: one source per row instead of a tile grid; the same tap target and tags.
            LazyColumn(Modifier.fillMaxSize().testTag("source-list-rows"), contentPadding = padding) {
                groups.forEach { (language, entries) ->
                    if (language.isNotEmpty()) item(key = "header:$language") { SourceGroupHeader(language) }
                    items(entries, key = { it.source.name }) { source ->
                        DesktopSourceRow(controller, source, enabled, selected = false, quality = quality(source))
                    }
                }
            }
        }
    }
}

/**
 * Why the source grid is empty, with the next step for that reason: no installable source sends the user to the
 * extension manager, filters (or the search box) that hid everything offer to reset them. Both sentences name the
 * reason, because "0 sources" over a blank area is what made this page look broken.
 */
@Composable
private fun SourceGridEmptyState(
    kind: SourceEmptyHintKind,
    enabled: Boolean,
    topPadding: Dp,
    resetFilters: () -> Unit,
    openExtensions: () -> Unit,
) {
    val filtered = kind == SourceEmptyHintKind.HIDDEN_BY_FILTERS
    // The floating search bar overlaps the content area, so the panel centres inside what is left of it instead of
    // starting at the very top (where its title would sit behind the bar).
    Box(Modifier.fillMaxSize().padding(top = topPadding).testTag("source-grid-empty"),
        contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 420.dp).padding(bottom = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                desktopText(if (filtered) "sourceGrid.filteredTitle" else "sourceGrid.noSourcesTitle"),
                fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = Ink,
                modifier = Modifier.testTag("source-grid-empty-title"),
            )
            Text(
                desktopText(if (filtered) "sourceGrid.filteredDetail" else "sourceGrid.empty"),
                color = Muted, textAlign = TextAlign.Center,
            )
            Button(
                onClick = { if (filtered) resetFilters() else openExtensions() },
                enabled = enabled,
                modifier = Modifier.testTag("source-grid-empty-action"),
            ) {
                Text(desktopText(if (filtered) "sourceGrid.filteredAction" else "sourceGrid.extensions"))
            }
        }
    }
}

/** Android's source list row (`KototoroSourceCard`), used by the list mode here and by the browse rail. */
@Composable
internal fun DesktopSourceRow(controller: DesktopController, source: SourceListing, enabled: Boolean, selected: Boolean,
    modifier: Modifier = Modifier, quality: SourceQuality? = null) {
    var showsArtwork by remember(source.source.name) { mutableStateOf(false) }
    SourceListRow(
        title = source.displayName,
        summary = source.desktopSupportingText(),
        quality = quality,
        iconPlate = !showsArtwork,
        icon = { iconModifier ->
            DesktopSourceIcon(controller, source, iconModifier, 18.sp) { showsArtwork = it }
        },
        modifier = modifier.testTag("source:${source.source.name}"),
        selected = selected,
        expressive = LocalDesktopInterfaceStyle.current == DesktopInterfaceStyle.IOS,
        enabled = enabled,
        onClick = { controller.selectSource(source) },
    )
}

@Composable
private fun SourceGroupHeader(language: String) {
    Text(language, fontSize = 12.sp, color = Muted, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.testTag("source-group:$language").padding(top = 8.dp, bottom = 4.dp))
}

/**
 * Android's source tile icon: the site's own favicon when [DesktopFavicons] can fetch one, the first letter of the
 * source name while it loads or when the site has nothing to offer. Both live in the same slot so a grid of tiles
 * does not shift when the icons arrive. [onArtworkChange] tells the host when the favicon is showing, so it can drop
 * the plate that only frames the letter.
 */
@Composable
internal fun DesktopSourceIcon(controller: DesktopController, source: SourceListing, modifier: Modifier,
    letterSize: TextUnit, onArtworkChange: (Boolean) -> Unit = {}) {
    val icon by produceState<ImageBitmap?>(initialValue = null, source.source.name, source.iconUrl, source.siteUrl) {
        value = controller.session.favicons.load(source)
    }
    val currentOnArtworkChange by rememberUpdatedState(onArtworkChange)
    LaunchedEffect(icon != null) { currentOnArtworkChange(icon != null) }
    Box(modifier, contentAlignment = Alignment.Center) {
        val bitmap = icon
        if (bitmap != null) {
            Image(bitmap, source.displayName, contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().testTag("source-icon:${source.source.name}"))
        } else {
            Text(source.displayName.take(1), fontSize = letterSize, color = Accent)
        }
    }
}

internal fun SourceListing.desktopSupportingText(): String =
    "${DesktopSourceLabels.ecosystem(ecosystem)} · " +
        "${source.locale.ifBlank { desktopText("common.multilingual") }} · " +
        DesktopSourceLabels.contentType(source.contentType)
