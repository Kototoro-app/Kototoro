package org.skepsun.kototoro.desktop.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay
import org.skepsun.kototoro.core.source.SourceContent
import org.skepsun.kototoro.core.ui.buttons.IconButton
import org.skepsun.kototoro.core.ui.compose.CompactPosterCardStyle
import org.skepsun.kototoro.list.ui.compose.TabletPosterCover
import org.skepsun.kototoro.list.ui.compose.rememberCoverRimBorderBrush
import org.skepsun.kototoro.reader.ui.compose.design.ReaderPanelIcons
import org.skepsun.kototoro.search.domain.AdvancedSearchParams
import org.skepsun.kototoro.search.domain.SearchHistoryRules
import org.skepsun.kototoro.search.domain.SearchKind

/** Pause after the last keystroke before the advanced search fields go to every source. */
private const val SEARCH_DEBOUNCE_MS = 500L

private fun SearchKind.label(): String = when (this) {
    SearchKind.SIMPLE -> AndroidStrings["all"]
    SearchKind.TITLE -> AndroidStrings["title"]
    SearchKind.AUTHOR -> AndroidStrings["author"]
    SearchKind.TAG -> AndroidStrings["tags"]
    SearchKind.ADVANCED -> AndroidStrings["advanced_search"]
}

/**
 * Android's global search, reached from the home page: one query asked of every enabled source on the shared search
 * rules. The works the user already has come first, the sources' answers follow grouped under the source as they
 * arrive, failed sources can be retried and the disabled ones asked too. Earlier queries are offered again.
 *
 * The page keeps its signature, but the search now lives in [GlobalSearchDialog]: the page's body is the shared
 * [GlobalSearchContent], which the dialog shows under its own query field.
 */
@Composable
internal fun DesktopGlobalSearchPage(controller: DesktopController, state: DesktopAppState, enabled: Boolean) {
    GlobalSearchContent(controller, state, enabled, Modifier.fillMaxSize()) {
        controller.rememberSearch()
        controller.details(it)
    }
}

/**
 * The search dialog: one query field, then the same results the page showed. It is drawn over whatever page is
 * showing; its content (query, results, kind) stays in the controller, so closing it loses nothing.
 */
@Composable
internal fun GlobalSearchDialog(controller: DesktopController, state: DesktopAppState, enabled: Boolean) {
    // The dialog composable stays in the tree while it is shut, so a query being typed survives an outside click.
    var query by remember { mutableStateOf(state.globalSearch.query) }
    // A search run from elsewhere (a chip, a title search) also lands in the field; typing alone changes nothing.
    LaunchedEffect(state.globalSearch.query) { query = state.globalSearch.query }
    if (!state.searchDialogOpen) return
    /** Enter and the "search" button run the query; typing alone asks nothing. */
    fun submit() {
        val value = query.trim()
        if (value.isEmpty()) return
        query = value
        controller.globalSearch(value)
        controller.rememberSearch()
    }
    Dialog(onDismissRequest = { controller.closeSearchDialog() },
        properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxWidth(0.72f).fillMaxHeight(0.86f), shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface) {
            Column(
                Modifier.fillMaxSize().padding(16.dp).onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (event.key) {
                        Key.Escape -> { controller.closeSearchDialog(); true }
                        Key.Enter -> { submit(); true }
                        else -> false
                    }
                },
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    DesktopSearchField(query, { query = it }, desktopText("globalSearch.open"),
                        modifier = Modifier.weight(1f), enabled = enabled, tag = "global-search-dialog-query",
                        autofocus = true)
                    TextButton({ submit() }, enabled = enabled) { Text(AndroidStrings["search"]) }
                    IconButton({ controller.closeSearchDialog() }, enabled = enabled) {
                        Icon(ReaderPanelIcons.TtsClose, contentDescription = desktopText("common.close"))
                    }
                }
                GlobalSearchContent(controller, state, enabled, Modifier.weight(1f)) {
                    controller.closeSearchDialog()
                    controller.details(it)
                }
            }
        }
    }
}

/**
 * The search's body, shared by the dialog and the (now unreachable) page: the kind chips, the source filter, earlier
 * queries, the failed-source retry and the results grid. The query field itself is the caller's.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun GlobalSearchContent(controller: DesktopController, state: DesktopAppState, enabled: Boolean,
    modifier: Modifier = Modifier, onOpen: (SourceContent) -> Unit) {
    val search = state.globalSearch
    var advanced by remember { mutableStateOf(search.advanced) }
    LaunchedEffect(advanced) {
        if (search.kind != SearchKind.ADVANCED || advanced == search.advanced) return@LaunchedEffect
        delay(SEARCH_DEBOUNCE_MS)
        controller.globalSearchAdvanced(advanced)
    }
    val titles = remember(state.sources) { state.sources.associate { it.source.name to it.displayName } }
    val libraryIds = remember(search.history, search.favourites) { (search.history + search.favourites).mapTo(HashSet()) { it.id } }
    // The results key their cards by work, so a work shown in a library group is left out of the source groups.
    val sourceResults = remember(search.results, libraryIds) {
        search.results.mapValues { (_, works) -> works.filterNot { it.id in libraryIds } }.filterValues { it.isNotEmpty() }
    }
    val library = remember(search.history, search.favourites) { search.history + search.favourites }
    val hasResults = library.isNotEmpty() || sourceResults.isNotEmpty()
    val suggestions = remember(search.recent, search.query) { SearchHistoryRules.suggest(search.recent, search.query) }
    Column(modifier.fillMaxSize().testTag("global-search-panel"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (search.kind == SearchKind.ADVANCED) {
                DesktopSearchField(advanced.title, { advanced = advanced.copy(title = it) }, AndroidStrings["title"],
                    modifier = Modifier.weight(1f), enabled = enabled, tag = "global-search-title")
                DesktopSearchField(advanced.tags, { advanced = advanced.copy(tags = it) }, AndroidStrings["tags"],
                    modifier = Modifier.weight(1f), enabled = enabled, tag = "global-search-tags")
                DesktopSearchField(advanced.author, { advanced = advanced.copy(author = it) }, AndroidStrings["author"],
                    modifier = Modifier.weight(1f), enabled = enabled, tag = "global-search-author")
            }
            DesktopSourceFilterControls(search.filter, state.sources, controller::globalSearchFilter, enabled, "search")
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            SearchKind.entries.forEach { kind ->
                FilterChip(selected = search.kind == kind, onClick = { controller.globalSearchKind(kind) },
                    enabled = enabled, label = { Text(kind.label()) }, modifier = Modifier.testTag("global-search-kind:${kind.name}"))
            }
        }
        if (search.kind != SearchKind.ADVANCED && suggestions.isNotEmpty() && (search.query.isBlank() || !search.isActive)) {
            FlowRow(Modifier.testTag("global-search-recent"),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                suggestions.forEach { recent ->
                    AssistChip(onClick = { controller.globalSearch(recent) }, enabled = enabled,
                        label = { Text(recent) })
                }
                if (search.query.isBlank()) TextButton({ controller.clearSearchHistory() }, enabled = enabled,
                    modifier = Modifier.testTag("global-search-clear-history")) { Text(AndroidStrings["clear_search_history"]) }
            }
        }
        if (search.failed.isNotEmpty() && search.pending.isEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("global-search-failed")) {
                Text(desktopText("globalSearch.failed", search.failed.size))
                TextButton({ controller.retryFailedSearch() }, enabled = enabled) { Text(AndroidStrings["retry"]) }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                !search.isActive -> Unit
                !hasResults && search.pending.isEmpty() -> Column(
                    Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(AndroidStrings["nothing_found"])
                    if (!search.searchedDisabled) OutlinedButton({ controller.searchDisabledSources() }, enabled = enabled,
                        modifier = Modifier.testTag("global-search-disabled")) { Text(AndroidStrings["search_disabled_sources"]) }
                }
                else -> SearchResults(search.history, search.favourites, sourceResults, titles,
                    enabled, controller.session.covers, onOpen)
            }
            if (search.pending.isNotEmpty()) Text(desktopText("globalSearch.pending", search.pending.size),
                modifier = Modifier.align(Alignment.BottomCenter).padding(8.dp).testTag("global-search-pending"))
            else if (search.isActive && hasResults && !search.searchedDisabled) {
                OutlinedButton({ controller.searchDisabledSources() }, enabled = enabled,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(8.dp).testTag("global-search-disabled")) {
                    Text(AndroidStrings["search_disabled_sources"])
                }
            }
        }
    }
}

/** One source's row carries at most this many works; the header to its right says how many were left out. */
private const val MAX_SOURCE_RESULTS = 20

// The shelf cards' size from DesktopHomePanel: search reuses it instead of inventing its own.
private val SEARCH_CARD_WIDTH = 112.dp
private val SEARCH_CARD_HEIGHT = 158.dp
private val SEARCH_CARD_GAP = 8.dp

/**
 * The results body. The works the user already has (history, then favourites) keep the grouped poster grid they had,
 * while each source's answer becomes one horizontal row under its own header, so a source with many works can no
 * longer push the other sources off the page.
 */
@Composable
private fun SearchResults(history: List<SourceContent>, favourites: List<SourceContent>,
    sourceResults: Map<String, List<SourceContent>>, titles: Map<String, String>, enabled: Boolean,
    covers: DesktopCovers, onOpen: (SourceContent) -> Unit) {
    val isIosStyle = LocalDesktopInterfaceStyle.current == DesktopInterfaceStyle.IOS
    val rim = rememberCoverRimBorderBrush(isIosStyle, isDark = LocalDesktopDark.current)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // The library groups keep the poster grid: as many fixed-width cards as the window fits, one Row per line.
        val columns = remember(maxWidth) {
            ((maxWidth + SEARCH_CARD_GAP) / (SEARCH_CARD_WIDTH + SEARCH_CARD_GAP)).toInt().coerceAtLeast(1)
        }
        LazyColumn(Modifier.fillMaxSize().testTag("global-search-results"),
            verticalArrangement = Arrangement.spacedBy(SEARCH_CARD_GAP)) {
            if (history.isNotEmpty()) {
                item(key = "history-header") { SearchSectionHeader(AndroidStrings["history"]) }
                items(history.chunked(columns), key = { "history:${it.first().id}" }) { row ->
                    SearchCardRow(row, enabled, covers, rim, onOpen)
                }
            }
            if (favourites.isNotEmpty()) {
                item(key = "favourites-header") { SearchSectionHeader(AndroidStrings["favourites"]) }
                items(favourites.chunked(columns), key = { "favourites:${it.first().id}" }) { row ->
                    SearchCardRow(row, enabled, covers, rim, onOpen)
                }
            }
            sourceResults.forEach { (name, works) ->
                item(key = "source:$name") {
                    SearchSourceRow(titles[name] ?: name, works, enabled, covers, rim, onOpen)
                }
            }
        }
    }
}

@Composable
private fun SearchCardRow(row: List<SourceContent>, enabled: Boolean, covers: DesktopCovers, rim: Brush,
    onOpen: (SourceContent) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(SEARCH_CARD_GAP)) {
        row.forEach { SearchResultCard(it, enabled, covers, rim, onOpen) }
    }
}

/** One source: its name, the count it left out and a single horizontal row of the first [MAX_SOURCE_RESULTS] works. */
@Composable
private fun SearchSourceRow(title: String, works: List<SourceContent>, enabled: Boolean, covers: DesktopCovers,
    rim: Brush, onOpen: (SourceContent) -> Unit) {
    val shown = remember(works) { works.take(MAX_SOURCE_RESULTS) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SearchSectionHeader(title, remaining = works.size - shown.size)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(SEARCH_CARD_GAP),
            modifier = Modifier.fillMaxWidth().testTag("global-search-source:$title")) {
            items(shown, key = { it.id }) { SearchResultCard(it, enabled, covers, rim, onOpen) }
        }
    }
}

@Composable
private fun SearchSectionHeader(title: String, remaining: Int = 0) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
        if (remaining > 0) Text("+$remaining", style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SearchResultCard(content: SourceContent, enabled: Boolean, covers: DesktopCovers, rim: Brush,
    onOpen: (SourceContent) -> Unit) {
    val style = remember { CompactPosterCardStyle(SEARCH_CARD_WIDTH, SEARCH_CARD_HEIGHT, 12.dp) }
    TabletPosterCover(content.title, style, rim,
        cover = { DesktopCover(content, covers, Modifier.matchParentSize()) },
        modifier = Modifier.width(SEARCH_CARD_WIDTH).height(SEARCH_CARD_HEIGHT)
            .clickable(enabled = enabled) { onOpen(content) }
            .testTag("content:${content.id}"))
}
