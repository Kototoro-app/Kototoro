package org.skepsun.kototoro.settings.sources.unified


import android.content.Intent
import android.graphics.drawable.Drawable
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.SearchOff
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import coil3.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import org.skepsun.kototoro.R
import org.skepsun.kototoro.aniyomi.model.AniyomiAnimeSource
import org.skepsun.kototoro.core.model.getSummary
import org.skepsun.kototoro.core.model.ContentSourceAvailability
import org.skepsun.kototoro.core.ui.adaptive.tvIconButtonRing
import org.skepsun.kototoro.core.ui.buttons.Button
import org.skepsun.kototoro.core.ui.buttons.FilledTonalButton
import org.skepsun.kototoro.core.ui.buttons.IconButton
import org.skepsun.kototoro.core.ui.buttons.OutlinedButton
import org.skepsun.kototoro.core.ui.compose.ContentSourceIcon
import org.skepsun.kototoro.core.ui.compose.EmptyStatePanel
import org.skepsun.kototoro.core.ui.compose.TvDropdownMenuItem
import org.skepsun.kototoro.core.ui.compose.VerticalScrollbar
import org.skepsun.kototoro.core.ui.compose.rememberSafePainter
import org.skepsun.kototoro.core.ui.progress.CircularProgressIndicator
import org.skepsun.kototoro.core.ui.progress.LinearProgressIndicator
import org.skepsun.kototoro.core.ui.theme.LocalMaterialExpressiveComponentsEnabled
import org.skepsun.kototoro.ireader.model.IReaderMangaSource
import org.skepsun.kototoro.mihon.model.MihonMangaSource
import org.skepsun.kototoro.settings.compose.SettingsContentHorizontalPadding
import org.skepsun.kototoro.settings.sources.test.SourceTestDialog

private object PackageIconMemoryCache {
    private val cache = ConcurrentHashMap<String, Drawable>()

    fun get(packageName: String): Drawable? = cache[packageName]

    fun put(packageName: String, drawable: Drawable) {
        cache[packageName] = drawable
    }
}

/** Divider start inset measured from the screen edge, independent of the list content margin. */
private val unifiedSourceDividerInset = (64.dp - SettingsContentHorizontalPadding).coerceAtLeast(0.dp)

/** Row content inset inside the list margin, so the text still sits 16dp from the screen edge. */
private val unifiedSourceRowContentInset = (16.dp - SettingsContentHorizontalPadding).coerceAtLeast(0.dp)

/**
 * Widens a row's viewport by [extension] on both sides, so its content can keep scrolling
 * out to the screen edge while the parent still applies the global content margin.
 */
private fun Modifier.extendHorizontalViewport(extension: Dp): Modifier = layout { measurable, constraints ->
    val extensionPx = extension.roundToPx()
    val viewportWidth = if (constraints.hasBoundedWidth) constraints.maxWidth else null
    val placeable = measurable.measure(
        viewportWidth?.let { constraints.copy(minWidth = it + extensionPx * 2, maxWidth = it + extensionPx * 2) }
            ?: constraints,
    )
    layout(viewportWidth ?: placeable.width, placeable.height) {
        placeable.placeRelative(if (viewportWidth != null) -extensionPx else 0, 0)
    }
}

@Composable
internal fun UnifiedSourceList(
    modifier: Modifier = Modifier,
    listState: LazyListState,
    sources: List<UnifiedSourceItem>,
    onBrowseSource: (UnifiedSourceItem) -> Unit,
    onOpenSourceSettings: (UnifiedSourceItem) -> Unit,
    onSourceEnabledChange: (String, Boolean) -> Unit,
    onEnableAllSources: () -> Unit,
    onDisableAllSources: () -> Unit,
    selectedSourceIds: Set<String>,
    onSourceSelectionChange: (Set<String>) -> Unit,
    onSourcePinnedChange: (String, Boolean) -> Unit,
    // False when nothing is installed at all, as opposed to everything being filtered away.
    hasAnySources: Boolean = true,
    onAddSource: () -> Unit = {},
    onResetFilters: () -> Unit = {},
    packageNames: Map<String, String> = emptyMap(),
) {
    val expressive = LocalMaterialExpressiveComponentsEnabled.current
    // Multi-source packages are collapsed into a single expandable group by default.
    // Only the groups the user explicitly expands are kept open, so newly appearing
    // groups (e.g. after a filter change) start collapsed as well.
    val collapsiblePackageIds = remember(sources) {
        buildSet {
            sources.groupBy { it.packageId }.forEach { (packageId, members) ->
                if (packageId != null && members.size > 1) add(packageId)
            }
        }
    }
    var expandedPackageIdList by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val expandedPackageIds = remember(expandedPackageIdList) { expandedPackageIdList.toSet() }
    val collapsedPackageIds = remember(collapsiblePackageIds, expandedPackageIds) {
        collapsiblePackageIds - expandedPackageIds
    }
    val displayRows = remember(sources, collapsedPackageIds, packageNames) {
        buildGroupedUnifiedSourceRows(sources, collapsedPackageIds, packageNames)
    }
    var showSourceTest by rememberSaveable { mutableStateOf(false) }
    Box(modifier = modifier) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            // Same symmetrical margin as the repositories and packages tabs, so grouped
            // source containers (package headers and their member rows) are inset equally
            // on both sides instead of hugging the start edge.
            contentPadding = PaddingValues(
                start = SettingsContentHorizontalPadding,
                top = 4.dp,
                end = SettingsContentHorizontalPadding,
                bottom = 4.dp,
            ),
        ) {
            // Bulk actions over an empty catalogue are a row of dead buttons above the one thing the
            // user can do, which is to add a source.
            if (hasAnySources) item(key = "source_actions") {
                // Keep the first action chip aligned with the global content margin while the
                // actions row stays horizontally scrollable out to the screen edge: the row
                // widens its own viewport past the list margin instead of shrinking the margin
                // of every row below it.
                LazyRow(
                    modifier = Modifier
                        .fillMaxWidth().keepHorizontalSwipes()
                        .extendHorizontalViewport(SettingsContentHorizontalPadding)
                        .padding(bottom = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(start = SettingsContentHorizontalPadding),
                ) {
                    item(key = "enable_all_sources") {
                        CompactActionChip(
                            onClick = onEnableAllSources,
                            enabled = sources.isNotEmpty(),
                            leadingIcon = {
                                Icon(
                                    painter = painterResource(R.drawable.ic_check),
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            },
                            label = { Text(stringResource(R.string.unified_sources_enable_all)) },
                        )
                    }
                    item(key = "disable_all_sources") {
                        CompactActionChip(
                            onClick = onDisableAllSources,
                            enabled = sources.isNotEmpty(),
                            leadingIcon = {
                                Icon(
                                    painter = painterResource(R.drawable.ic_disable),
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            },
                            label = { Text(stringResource(R.string.unified_sources_disable_all)) },
                        )
                    }
                    item(key = "expand_all_groups") {
                        CompactActionChip(
                            onClick = { expandedPackageIdList = collapsiblePackageIds.toList() },
                            enabled = collapsiblePackageIds.isNotEmpty(),
                            leadingIcon = {
                                Icon(
                                    painter = painterResource(R.drawable.ic_expand_more),
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            },
                            label = { Text(stringResource(R.string.unified_sources_expand_all)) },
                        )
                    }
                    item(key = "test_all_sources") {
                        CompactActionChip(
                            onClick = { showSourceTest = true },
                            enabled = sources.any { it.isEnabled },
                            leadingIcon = { Icon(painterResource(R.drawable.ic_play), null, Modifier.size(16.dp)) },
                            label = { Text(stringResource(R.string.source_test_all)) },
                        )
                    }
                    item(key = "collapse_all_groups") {
                        CompactActionChip(
                            onClick = { expandedPackageIdList = emptyList() },
                            enabled = collapsiblePackageIds.isNotEmpty(),
                            leadingIcon = {
                                Icon(
                                    painter = painterResource(R.drawable.ic_expand_more),
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp).rotate(180f),
                                )
                            },
                            label = { Text(stringResource(R.string.unified_sources_collapse_all)) },
                        )
                    }
                }
            }
            items(displayRows, key = { it.key }) { row ->
                when (row) {
                    is UnifiedSourceDisplayRow.SourceItem -> {
                        val item = row.item
                        val isSelected = item.id in selectedSourceIds
                        UnifiedSourceRow(
                            item = item,
                            isSelectionMode = selectedSourceIds.isNotEmpty(),
                            isSelected = isSelected,
                            groupColor = rememberPackageGroupColor(row.groupPackageId),
                            onSelectionToggle = {
                                onSourceSelectionChange(selectedSourceIds.toggle(item.id))
                            },
                            onBrowseSource = onBrowseSource,
                            onOpenSourceSettings = onOpenSourceSettings,
                            onSourceEnabledChange = onSourceEnabledChange,
                            onSourcePinnedChange = onSourcePinnedChange,
                        )
                        if (expressive) {
                            Spacer(modifier = Modifier.height(3.dp))
                        } else {
                            HorizontalDivider(modifier = Modifier.padding(start = unifiedSourceDividerInset))
                        }
                    }
                    is UnifiedSourceDisplayRow.PackageHeader -> {
                        val memberIds = row.members.mapTo(HashSet()) { it.id }
                        val allMembersSelected = memberIds.isNotEmpty() && memberIds.all { it in selectedSourceIds }
                        UnifiedSourcePackageHeader(
                            packageName = row.packageName,
                            kind = row.kind,
                            sourceCount = row.sourceCount,
                            collapsed = row.collapsed,
                            isSelectionMode = selectedSourceIds.isNotEmpty(),
                            isChecked = allMembersSelected,
                            groupColor = rememberPackageGroupColor(row.packageId),
                            onClick = {
                                if (selectedSourceIds.isNotEmpty()) {
                                    val updated = selectedSourceIds.toMutableSet().apply {
                                        if (allMembersSelected) removeAll(memberIds) else addAll(memberIds)
                                    }
                                    onSourceSelectionChange(updated)
                                } else {
                                    expandedPackageIdList = togglePackageExpanded(expandedPackageIds, row.packageId).toList()
                                }
                            },
                            onLongClick = {
                                // Long-press selects every currently-visible member of this package group.
                                // `row.members` is built from the already-filtered `sources`, so this only
                                // picks the sources actually shown under the current filter.
                                onSourceSelectionChange(selectedSourceIds + memberIds)
                            },
                            onToggleCollapse = {
                                expandedPackageIdList = togglePackageExpanded(expandedPackageIds, row.packageId).toList()
                            },
                        )
                        if (expressive) {
                            Spacer(modifier = Modifier.height(3.dp))
                        } else {
                            HorizontalDivider(modifier = Modifier.padding(start = unifiedSourceDividerInset))
                        }
                    }
                }
            }
            if (displayRows.isEmpty()) {
                item(key = "sources_empty_state") {
                    if (hasAnySources) {
                        EmptyStatePanel(
                            icon = Icons.Outlined.SearchOff,
                            title = stringResource(R.string.no_sources_found),
                            message = stringResource(R.string.no_sources_found_desc),
                            actionLabel = stringResource(R.string.reset_filter),
                            onAction = onResetFilters,
                        )
                    } else {
                        // Nothing is installed: "adjust your filters" would send the user looking
                        // for a filter that is not the problem.
                        EmptyStatePanel(
                            icon = Icons.Outlined.Extension,
                            title = stringResource(R.string.no_manga_sources),
                            message = stringResource(R.string.unified_sources_empty_none_desc),
                            actionLabel = stringResource(R.string.add_source),
                            onAction = onAddSource,
                        )
                    }
                }
            }
        }
        VerticalScrollbar(
            state = listState,
            alwaysVisible = true,
            contentPadding = PaddingValues(vertical = 4.dp),
        )
        if (showSourceTest) {
            SourceTestDialog(sources = sources.filter { it.isEnabled }.map { it.source }, onDismiss = { showSourceTest = false })
        }
    }
}

/**
 * A display-level row for the unified sources list.
 *
 * Packages that expose more than one source (e.g. one multilingual Mihon/Aniyomi APK
 * shipping the same site per language) are collapsed into a single [PackageHeader] so the
 * sources tab does not explode into one row per language. Everything else stays a plain
 * [SourceItem].
 */
internal sealed interface UnifiedSourceDisplayRow {
    val key: String

    data class PackageHeader(
        val packageId: String,
        val packageName: String,
        val kind: UnifiedSourceKind,
        val sourceCount: Int,
        val collapsed: Boolean,
        val members: List<UnifiedSourceItem>,
    ) : UnifiedSourceDisplayRow {
        override val key: String get() = "pkg:$packageId"
    }

    data class SourceItem(
        val item: UnifiedSourceItem,
        val groupPackageId: String? = null,
    ) : UnifiedSourceDisplayRow {
        override val key: String get() = item.id
    }
}

/**
 * Builds the display rows for the sources tab, grouping multi-source packages into a single
 * expandable header at the position of their first source while preserving the overall order.
 * Single-source packages and package-less sources keep their existing flat rows.
 */
internal fun buildGroupedUnifiedSourceRows(
    sources: List<UnifiedSourceItem>,
    collapsedPackageIds: Set<String>,
    packageNames: Map<String, String> = emptyMap(),
): List<UnifiedSourceDisplayRow> {
    val byPackage = LinkedHashMap<String, MutableList<UnifiedSourceItem>>()
    sources.forEach { source ->
        source.packageId?.let { packageId ->
            byPackage.getOrPut(packageId) { mutableListOf() }.add(source)
        }
    }
    val multiSourcePackages = byPackage.filterValues { it.size > 1 }
    if (multiSourcePackages.isEmpty()) {
        return sources.map(UnifiedSourceDisplayRow::SourceItem)
    }
    val groupable = multiSourcePackages.keys
    val placedPackages = HashSet<String>()
    return buildList {
        for (source in sources) {
            val packageId = source.packageId
            if (packageId != null && packageId in groupable) {
                if (placedPackages.add(packageId)) {
                    val members = multiSourcePackages.getValue(packageId)
                    add(
                        UnifiedSourceDisplayRow.PackageHeader(
                            packageId = packageId,
                            packageName = packageNames[packageId]?.takeIf { it.isNotBlank() }
                                ?: resolveUnifiedSourceGroupName(members, packageId),
                            kind = members.first().kind,
                            sourceCount = members.size,
                            collapsed = packageId in collapsedPackageIds,
                            members = members,
                        ),
                    )
                    if (packageId !in collapsedPackageIds) {
                        members.forEach { add(UnifiedSourceDisplayRow.SourceItem(it, packageId)) }
                    }
                }
            } else {
                add(UnifiedSourceDisplayRow.SourceItem(source))
            }
        }
    }
}

private fun resolveUnifiedSourceGroupName(
    members: List<UnifiedSourceItem>,
    fallback: String,
): String {
    val first = members.first()
    val preferredName = when (first.kind) {
        UnifiedSourceKind.JAR -> first.repositoryName?.takeIf { it.isNotBlank() }
        UnifiedSourceKind.MIHON -> (first.source as? MihonMangaSource)?.catalogueSource?.name
        UnifiedSourceKind.ANIYOMI -> (first.source as? AniyomiAnimeSource)?.animeCatalogueSource?.name
        UnifiedSourceKind.IREADER -> (first.source as? IReaderMangaSource)?.catalogueSource?.name
        else -> first.packageName?.takeIf { it.isNotBlank() }
    }
    val fallbackName = when (first.kind) {
        UnifiedSourceKind.MIHON,
        UnifiedSourceKind.ANIYOMI,
        UnifiedSourceKind.IREADER -> first.title
        else -> first.packageName
    }
    return preferredName?.takeIf { it.isNotBlank() }
        ?: fallbackName?.takeIf { it.isNotBlank() }
        ?: first.packageName?.takeIf { it.isNotBlank() }
        ?: fallback
}

private fun togglePackageExpanded(current: Set<String>, packageId: String): Set<String> =
    if (packageId in current) current - packageId else current + packageId

/**
 * Soft container palette for multi-source package groups. Each package is assigned a stable
 * hue derived from its id, so every group keeps one distinct color (light + dark variants).
 */
private val packageGroupPaletteLight = listOf(
    Color(0xFFE7F0FA), // soft blue
    Color(0xFFE4F2E4), // soft green
    Color(0xFFFAEEDD), // soft amber
    Color(0xFFEEE7F7), // soft violet
    Color(0xFFFAE8EE), // soft pink
    Color(0xFFE0F2EF), // soft teal
    Color(0xFFF7F1DC), // soft yellow
    Color(0xFFE8EDF2), // soft blue-grey
)

private val packageGroupPaletteDark = listOf(
    Color(0xFF223343), // deep blue
    Color(0xFF203124), // deep green
    Color(0xFF372C1F), // deep amber-brown
    Color(0xFF312740), // deep violet
    Color(0xFF3A2830), // deep pink-plum
    Color(0xFF1F3230), // deep teal
    Color(0xFF373320), // deep olive-yellow
    Color(0xFF2A303B), // deep blue-grey
)

internal fun packageGroupColorIndex(packageId: String): Int =
    (packageId.hashCode() and 0x7fffffff) % packageGroupPaletteLight.size

@Composable
internal fun rememberPackageGroupColor(packageId: String?): Color? {
    if (packageId == null) return null
    val palette = if (isSystemInDarkTheme()) packageGroupPaletteDark else packageGroupPaletteLight
    return palette[packageGroupColorIndex(packageId)]
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun UnifiedSourcePackageHeader(
    packageName: String,
    kind: UnifiedSourceKind,
    sourceCount: Int,
    collapsed: Boolean,
    isSelectionMode: Boolean,
    isChecked: Boolean,
    groupColor: Color?,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onToggleCollapse: () -> Unit,
) {
    val style = rememberUnifiedSourcesVisualStyle()
    val containerColor = groupColor ?: if (collapsed) {
        MaterialTheme.colorScheme.surfaceContainerHigh
    } else {
        MaterialTheme.colorScheme.surfaceContainer
    }
    val groupIconContainer = groupColor ?: MaterialTheme.colorScheme.tertiaryContainer
    val groupIconTint = if (groupColor != null) {
        MaterialTheme.colorScheme.onSurfaceVariant
    } else {
        MaterialTheme.colorScheme.onTertiaryContainer
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = style.rowHorizontalPadding, vertical = 2.dp)
            .clip(style.rowShape)
            .background(containerColor, style.rowShape)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .background(groupIconContainer, style.iconShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = rememberSafePainter(kind.packageIconRes()),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = groupIconTint,
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = packageName,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                CompactTag(text = kind.displayLabel())
                CompactTag(text = stringResource(R.string.unified_sources_package_group_count, sourceCount))
            }
        }
        if (isSelectionMode) {
            Checkbox(
                checked = isChecked,
                onCheckedChange = { onClick() },
                modifier = Modifier.size(32.dp),
            )
        }
        // Collapse/expand arrow stays available in selection mode too, so the user can
        // still fold the group while batch-selecting. The IconButton consumes the tap,
        // so it does not double as a group toggle.
        IconButton(
            onClick = onToggleCollapse,
            modifier = Modifier.size(40.dp).tvIconButtonRing(),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_expand_more),
                contentDescription = stringResource(if (collapsed) R.string.expand else R.string.collapse),
                modifier = Modifier
                    .size(20.dp)
                    .rotate(if (collapsed) -90f else 0f),
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun UnifiedSourceRow(
    item: UnifiedSourceItem,
    isSelectionMode: Boolean,
    isSelected: Boolean,
    groupColor: Color?,
    onSelectionToggle: () -> Unit,
    onBrowseSource: (UnifiedSourceItem) -> Unit,
    onOpenSourceSettings: (UnifiedSourceItem) -> Unit,
    onSourceEnabledChange: (String, Boolean) -> Unit,
    onSourcePinnedChange: (String, Boolean) -> Unit,
) {
    val context = LocalContext.current
    var menuExpanded by rememberSaveable(item.id) { mutableStateOf(false) }
    // Optimistic toggle: flip the switch on tap immediately and reconcile when the
    // authoritative item state from the catalog lands (re-keys this remember once the DB
    // round trip re-emits), so the UI never waits seconds for feedback.
    var localEnabled by remember(item.id, item.isEnabled) { mutableStateOf(item.isEnabled) }
    val expressive = LocalMaterialExpressiveComponentsEnabled.current
    val style = rememberUnifiedSourcesVisualStyle()
    val rowContainerColor = when {
        isSelected -> MaterialTheme.colorScheme.secondaryContainer
        groupColor != null -> groupColor
        expressive -> MaterialTheme.colorScheme.surfaceContainerLow
        else -> MaterialTheme.colorScheme.background
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = style.rowHorizontalPadding, vertical = style.rowVerticalPadding)
            .background(rowContainerColor, style.rowShape)
            .combinedClickable(
                onClick = {
                    if (isSelectionMode) {
                        onSelectionToggle()
                    } else {
                        onBrowseSource(item)
                    }
                },
                onLongClick = onSelectionToggle,
            )
            .padding(
                start = if (expressive) 12.dp else unifiedSourceRowContentInset,
                top = 7.dp,
                end = 4.dp,
                bottom = 7.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (isSelectionMode) {
            Box(modifier = Modifier.size(36.dp), contentAlignment = Alignment.Center) {
                Checkbox(
                    checked = isSelected,
                    onCheckedChange = { onSelectionToggle() },
                    modifier = Modifier.size(32.dp),
                )
            }
        } else {
            var showsArtwork by remember(item.source.name) { mutableStateOf(false) }
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .then(
                        if (showsArtwork) Modifier else Modifier.background(
                            groupColor ?: MaterialTheme.colorScheme.surfaceContainerHigh,
                            style.iconShape,
                        ),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                ContentSourceIcon(
                    source = item.source,
                    modifier = Modifier.size(if (showsArtwork) 36.dp else 24.dp),
                    contentDescription = item.title,
                    onArtworkChange = { showsArtwork = it },
                )
            }
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = item.title,
                    modifier = Modifier.weight(1f, fill = false),
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (item.lock != null) {
                    Icon(
                        painter = painterResource(R.drawable.ic_lock),
                        contentDescription = stringResource(R.string.source_lock_locked),
                        modifier = Modifier.size(14.dp),
                        tint = MaterialTheme.colorScheme.tertiary,
                    )
                }
                if (item.isPinned) {
                    Icon(
                        painter = painterResource(R.drawable.ic_pin_small),
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                CompactTag(text = item.kind.displayLabel())
                if (!item.isAvailable || item.isBroken) {
                    CompactTag(text = stringResource(R.string.unavailable), tone = CompactTagTone.Warning)
                }
                when (item.testAvailability) {
                    ContentSourceAvailability.AVAILABLE -> CompactTag(
                        text = stringResource(R.string.source_test_available),
                        tone = CompactTagTone.TestedAvailable,
                    )
                    ContentSourceAvailability.EMPTY -> CompactTag(
                        text = stringResource(R.string.source_test_unavailable),
                        tone = CompactTagTone.TestedUnavailable,
                    )
                    ContentSourceAvailability.CLOUDFLARE -> CompactTag(
                        text = stringResource(R.string.source_test_cloudflare),
                        tone = CompactTagTone.TestedCloudflare,
                    )
                    ContentSourceAvailability.UNKNOWN -> Unit
                }
            }
            org.skepsun.kototoro.core.ui.source.SourceQualityBadges(item.quality)
            Text(
                text = item.source.getSummary(context, item.contentType) ?: buildSourceSubtitle(item),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box {
            IconButton(
                onClick = { menuExpanded = true },
                modifier = Modifier.size(40.dp).tvIconButtonRing(),
            ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_more_vert),
                        contentDescription = stringResource(R.string.more_filters),
                        modifier = Modifier.size(18.dp),
                    )
                }
            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
            ) {
                    TvDropdownMenuItem(
                        text = { Text(stringResource(R.string.browse_available_extensions)) },
                    onClick = {
                        menuExpanded = false
                        onBrowseSource(item)
                    },
                )
                    TvDropdownMenuItem(
                        text = { Text(stringResource(if (item.isPinned) R.string.unpin else R.string.pin)) },
                    onClick = {
                        menuExpanded = false
                        onSourcePinnedChange(item.id, !item.isPinned)
                    },
                )
                    TvDropdownMenuItem(
                        text = { Text(stringResource(R.string.settings)) },
                    onClick = {
                        menuExpanded = false
                        onOpenSourceSettings(item)
                    },
                )
            }
        }
        Switch(
            checked = localEnabled,
            enabled = item.lock == null,
            onCheckedChange = { newValue ->
                localEnabled = newValue
                onSourceEnabledChange(item.id, newValue)
            },
        )
    }
}

@Composable
internal fun UnifiedRepositoryList(
    modifier: Modifier = Modifier,
    listState: LazyListState,
    repositories: List<UnifiedSourceRepositoryItem>,
    onAddRepository: (UnifiedSourceRepositoryItem?) -> Unit,
    onRefreshRepository: (UnifiedSourceRepositoryItem) -> Unit,
    onDeleteRepository: (UnifiedSourceRepositoryItem) -> Unit,
    onEditRepository: (UnifiedSourceRepositoryItem) -> Unit = {},
) {
    val expressive = LocalMaterialExpressiveComponentsEnabled.current
    val style = rememberUnifiedSourcesVisualStyle()
    val (configured, presets) = remember(repositories) {
        repositories.partition { it.isConfigured }
    }
    Box(modifier = modifier) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = unifiedCardListPadding,
            verticalArrangement = Arrangement.spacedBy(unifiedCardSpacing),
        ) {
            item(key = "add_repository_header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.configured_repositories),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Button(
                        onClick = { onAddRepository(null) },
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Add,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(stringResource(R.string.add_repository))
                    }
                }
            }
            if (configured.isEmpty()) {
                item(key = "no_configured_repo_hint") {
                    Surface(
                        shape = style.cardShape,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.no_extension_repositories),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = stringResource(R.string.no_extension_repositories_text),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            } else {
                items(configured, key = { it.id }) { item ->
                    UnifiedRepositoryCard(
                        item = item,
                        style = style,
                        expressive = expressive,
                        onRefresh = { onRefreshRepository(item) },
                        onDelete = { onDeleteRepository(item) },
                        onEdit = { onEditRepository(item) },
                        onAdd = null,
                    )
                }
            }
            if (presets.isNotEmpty()) {
                item(key = "preset_repositories_header") {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = stringResource(R.string.preset_repositories),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(vertical = 4.dp),
                    )
                }
                items(presets, key = { it.id }) { item ->
                    UnifiedRepositoryCard(
                        item = item,
                        style = style,
                        expressive = expressive,
                        onRefresh = null,
                        onDelete = null,
                        onAdd = { onAddRepository(item) },
                    )
                }
            } else if (configured.isEmpty()) {
                item(key = "repo_empty_state") {
                    EmptyStatePanel(
                        icon = Icons.Outlined.SearchOff,
                        title = stringResource(R.string.no_extension_repositories),
                        message = stringResource(R.string.no_sources_found_desc),
                    )
                }
            }
        }
        VerticalScrollbar(
            state = listState,
            alwaysVisible = true,
            // Vertical padding only: the scrollbar hugs the screen edge (global end inset);
            // the cards' horizontal padding must not push it inwards.
            contentPadding = PaddingValues(vertical = 8.dp),
        )
    }
}

@Composable
private fun UnifiedRepositoryCard(
    item: UnifiedSourceRepositoryItem,
    style: UnifiedSourcesVisualStyle,
    expressive: Boolean,
    onRefresh: (() -> Unit)?,
    onDelete: (() -> Unit)?,
    onEdit: (() -> Unit)? = null,
    onAdd: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    org.skepsun.kototoro.core.ui.extensions.ExtensionRepositoryCard(
        title = item.name,
        location = item.url,
        modifier = modifier,
        shape = style.cardShape,
        iconShape = style.iconShape,
        elevation = style.cardElevation,
        containerColor = if (expressive) MaterialTheme.colorScheme.surfaceContainerLow
            else MaterialTheme.colorScheme.surface,
        error = item.lastError?.takeIf(String::isNotBlank)?.let {
            stringResource(R.string.unified_sources_repository_last_refresh_failed, it)
        },
        leading = {
            Icon(painter = rememberSafePainter(item.kind.packageIconRes()), contentDescription = null,
                modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
        },
        badges = {
            CompactTag(text = item.kind.displayLabel())
            CompactTag(text = item.locationType.displayLabel())
            if (item.isConfigured && item.lastError.isNullOrBlank()) {
                CompactTag(text = stringResource(R.string.installed), tone = CompactTagTone.TestedAvailable)
            }
        },
        actions = {
            if (item.isConfigured) {
                if (onEdit != null) {
                    CompactActionChip(onClick = onEdit, label = { Text(stringResource(R.string.edit)) })
                }
                if (onRefresh != null) {
                    CompactActionChip(onClick = onRefresh,
                        label = { Text(stringResource(R.string.refresh_action)) })
                }
                if (onDelete != null) {
                    CompactActionChip(onClick = onDelete, label = { Text(stringResource(R.string.delete)) })
                }
            } else if (item.isPreset && onAdd != null) {
                Button(onClick = onAdd, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
                    modifier = Modifier.height(30.dp)) {
                    Text(stringResource(R.string.add), style = MaterialTheme.typography.labelSmall)
                }
            }
        },
    )
}

@Composable
internal fun UnifiedPackageList(
    modifier: Modifier = Modifier,
    listState: LazyListState,
    packages: List<UnifiedSourcePackageItem>,
    recommendedPackages: List<RecommendedPackageItem> = emptyList(),
    missingSourcesWithoutMatch: List<MissingSourceHint> = emptyList(),
    suggestedRepositoriesForMissing: List<UnifiedRecommendedRepository> = emptyList(),
    updateAllInProgress: Boolean,
    onUpdateAllPackages: () -> Unit,
    onPackagePrimaryAction: (String) -> Unit,
    onPackageSystemInstall: (String) -> Unit,
    onPackageUninstall: (String) -> Unit,
    onPackageCancelInstall: (String) -> Unit,
    onImportLocalJar: () -> Unit,
    onAddRecommendedRepository: (UnifiedRecommendedRepository) -> Unit = {},
    sideloadSystemApkUpdatesEnabled: Boolean = false,
) {
    var recommendedExpanded by rememberSaveable { mutableStateOf(false) }
    val updateAvailableCount = remember(packages) {
        packages.count { it.state == UnifiedSourcePackageState.UPDATE_AVAILABLE }
    }
    Box(modifier = modifier) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = unifiedCardListPadding,
            verticalArrangement = Arrangement.spacedBy(unifiedCardSpacing),
        ) {
            if (recommendedPackages.isNotEmpty() || missingSourcesWithoutMatch.isNotEmpty()) {
                item(key = "recommended_header") {
                    RecommendedSectionHeader(
                        missingCount = missingSourcesWithoutMatch.size,
                        recommendedCount = recommendedPackages.size,
                        expanded = recommendedExpanded,
                        onToggle = { recommendedExpanded = !recommendedExpanded },
                    )
                }
                if (recommendedExpanded) {
                    items(recommendedPackages, key = { "recommended_" + it.item.id }) { recommended ->
                        UnifiedPackageRow(
                            item = recommended.item,
                            coverageLabel = recommended.coversMissingSources.joinToString(", "),
                            isHighlighted = true,
                            onPrimaryAction = { onPackagePrimaryAction(recommended.item.id) },
                            onSystemInstall = { onPackageSystemInstall(recommended.item.id) },
                            onUninstall = { onPackageUninstall(recommended.item.id) },
                            onCancelInstall = { onPackageCancelInstall(recommended.item.id) },
                            updateSideloadEnabled = sideloadSystemApkUpdatesEnabled,
                        )
                    }
                    if (missingSourcesWithoutMatch.isNotEmpty()) {
                        item(key = "missing_sources_hint") {
                            MissingSourcesCard(
                                missingSources = missingSourcesWithoutMatch,
                                suggestedRepositories = suggestedRepositoriesForMissing,
                                onAddRepository = onAddRecommendedRepository,
                            )
                        }
                    }
                }
            }
            // The banner is the single "update all" entry point; keep it while a run is in
            // progress so it can still be cancelled after the last update is applied.
            if (updateAvailableCount > 0 || updateAllInProgress) {
                item(key = "update_all_banner") {
                    val style = rememberUnifiedSourcesVisualStyle()
                    ElevatedCard(
                        modifier = Modifier.fillMaxWidth(),
                        shape = style.cardShape,
                        colors = CardDefaults.elevatedCardColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                        ),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(
                                modifier = Modifier.weight(1f, fill = false),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.AutoAwesome,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(20.dp),
                                )
                                Text(
                                    text = stringResource(R.string.update_all_available_banner, updateAvailableCount),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Button(
                                onClick = onUpdateAllPackages,
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                            ) {
                                Box(
                                    modifier = Modifier.size(14.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (updateAllInProgress) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(14.dp),
                                            strokeWidth = 2.dp,
                                            color = MaterialTheme.colorScheme.onPrimary,
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = stringResource(
                                        if (updateAllInProgress) {
                                            R.string.cancel_update_all_packages
                                        } else {
                                            R.string.update_all_packages
                                        },
                                    ),
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            }
                        }
                    }
                }
            }
            item(key = "package_actions") {
                LazyRow(
                    modifier = Modifier
                        .fillMaxWidth().keepHorizontalSwipes()
                        .padding(bottom = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    item(key = "import_local_jar") {
                        CompactActionChip(
                            onClick = onImportLocalJar,
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Filled.Add,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            },
                            label = { Text(stringResource(R.string.import_local_jar)) },
                        )
                    }
                }
            }
            items(packages, key = { it.id }) { item ->
                UnifiedPackageRow(
                    item = item,
                    onPrimaryAction = { onPackagePrimaryAction(item.id) },
                    onSystemInstall = { onPackageSystemInstall(item.id) },
                    onUninstall = { onPackageUninstall(item.id) },
                    onCancelInstall = { onPackageCancelInstall(item.id) },
                    updateSideloadEnabled = sideloadSystemApkUpdatesEnabled,
                )
            }
            if (packages.isEmpty() && recommendedPackages.isEmpty() && missingSourcesWithoutMatch.isEmpty()) {
                item(key = "packages_empty_state") {
                    EmptyStatePanel(
                        icon = Icons.Outlined.SearchOff,
                        title = stringResource(R.string.no_packages_found),
                        message = stringResource(R.string.no_packages_found_desc),
                    )
                }
            }
        }
        VerticalScrollbar(
            state = listState,
            alwaysVisible = true,
            // Vertical padding only: the scrollbar hugs the screen edge (global end inset);
            // the cards' horizontal padding must not push it inwards.
            contentPadding = PaddingValues(vertical = 8.dp),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RecommendedSectionHeader(
    missingCount: Int,
    recommendedCount: Int,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    val style = rememberUnifiedSourcesVisualStyle()
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 0f else -90f,
        animationSpec = tween(durationMillis = 180),
        label = "recommended_chevron",
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(style.cardShape)
            .clickable(onClick = onToggle)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .background(MaterialTheme.colorScheme.primaryContainer, style.iconShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Filled.AutoAwesome,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = stringResource(R.string.packages_recommended_header),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                if (recommendedCount > 0) {
                    CompactTag(stringResource(R.string.packages_recommended_count, recommendedCount))
                }
            }
            Text(
                text = stringResource(R.string.packages_recommended_caption),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (missingCount > 0) {
            CompactTag(
                text = stringResource(R.string.packages_recommended_missing_count, missingCount),
                isWarning = true,
            )
        }
        Icon(
            imageVector = Icons.Filled.ExpandMore,
            contentDescription = stringResource(
                if (expanded) R.string.collapse else R.string.expand,
            ),
            modifier = Modifier
                .size(22.dp)
                .rotate(chevronRotation),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun MissingSourcesCard(
    missingSources: List<MissingSourceHint>,
    suggestedRepositories: List<UnifiedRecommendedRepository>,
    onAddRepository: (UnifiedRecommendedRepository) -> Unit,
) {
    val style = rememberUnifiedSourcesVisualStyle()
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        shape = style.cardShape,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .background(MaterialTheme.colorScheme.secondaryContainer, style.iconShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.SearchOff,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
                Text(
                    text = stringResource(R.string.packages_missing_sources_hint, missingSources.size),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                missingSources.take(10).forEach { source ->
                    CompactTag(source.label)
                }
                if (missingSources.size > 10) {
                    CompactTag("+" + (missingSources.size - 10))
                }
            }
            if (suggestedRepositories.isNotEmpty()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.15f))
                Text(
                    text = stringResource(R.string.packages_missing_sources_add_repo),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    suggestedRepositories.forEach { repo ->
                        CompactActionChip(
                            onClick = { onAddRepository(repo) },
                            label = {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Add,
                                        contentDescription = null,
                                        modifier = Modifier.size(14.dp),
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                    Text(repo.name, style = MaterialTheme.typography.labelMedium)
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UnifiedPackageRow(
    item: UnifiedSourcePackageItem,
    onPrimaryAction: () -> Unit,
    onSystemInstall: () -> Unit,
    onUninstall: () -> Unit,
    onCancelInstall: () -> Unit,
    coverageLabel: String? = null,
    isHighlighted: Boolean = false,
    updateSideloadEnabled: Boolean = false,
) {
    val context = LocalContext.current
    val canOpenWebsite = item.sourceWebsites.isNotEmpty() &&
        item.state != UnifiedSourcePackageState.UNTRUSTED &&
        item.state != UnifiedSourcePackageState.INCOMPATIBLE
    var showWebsites by remember(item.id) { mutableStateOf(false) }
    if (showWebsites && canOpenWebsite) {
        UnifiedSelectionDialog(
            title = stringResource(R.string.open_website),
            options = item.sourceWebsites,
            optionLabel = { website -> website.label },
            onDismiss = { showWebsites = false },
            onSelected = { website ->
                showWebsites = false
                val intent = Intent(Intent.ACTION_VIEW, website.url.toUri())
                    .addCategory(Intent.CATEGORY_BROWSABLE)
                runCatching { context.startActivity(intent) }.onFailure {
                    Toast.makeText(context, R.string.operation_not_supported, Toast.LENGTH_SHORT).show()
                }
            },
        )
    }
    val expressive = LocalMaterialExpressiveComponentsEnabled.current
    val style = rememberUnifiedSourcesVisualStyle()
    ElevatedCard(
        modifier = if (isHighlighted) {
            Modifier
                .fillMaxWidth()
                .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f), style.cardShape)
        } else {
            Modifier.fillMaxWidth()
        },
        shape = style.cardShape,
        colors = CardDefaults.elevatedCardColors(
            containerColor = if (expressive) {
                MaterialTheme.colorScheme.surfaceContainerLow
            } else {
                MaterialTheme.colorScheme.surface
            },
        ),
        elevation = CardDefaults.elevatedCardElevation(
            defaultElevation = style.cardElevation,
        ),
    ) {
        Column(
            modifier = Modifier.padding(unifiedCardContentPadding),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                UnifiedPackageIcon(item = item)
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = item.name,
                            modifier = Modifier.weight(1f, fill = false),
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        CompactTag(item.kind.displayLabel())
                        CompactTag(item.state.displayLabel(), isWarning = item.state.isWarning)
                    }
                    Text(
                        text = buildPackageSubtitle(item),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (coverageLabel != null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.AutoAwesome,
                                contentDescription = null,
                                modifier = Modifier.size(12.dp),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = stringResource(R.string.packages_recommended_covers, coverageLabel),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
                val isInstalling = item.state == UnifiedSourcePackageState.INSTALLING
                val installProgress = item.installProgressPercent
                AnimatedVisibility(
                    visible = isInstalling || installProgress != null,
                    enter = expandVertically(),
                    exit = shrinkVertically(),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = if (installProgress != null) {
                                    stringResource(R.string.package_download_progress, installProgress)
                                } else {
                                    stringResource(R.string.loading_)
                                },
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        if (installProgress != null) {
                            LinearProgressIndicator(
                                progress = { installProgress / 100f },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        } else {
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                item.language.normalizedLanguageTag()?.let { CompactTag(it) }
                if (item.installedVersionName != null && item.state == UnifiedSourcePackageState.UPDATE_AVAILABLE) {
                    CompactTag(stringResource(R.string.installed_version_pattern, item.installedVersionName))
                }
                if (item.isNsfw) {
                    CompactTag(stringResource(R.string.nsfw), isWarning = true)
                }
                if (item.shadowedSourceCount > 0) {
                    CompactTag(
                        text = stringResource(R.string.unified_sources_shadowed_count, item.shadowedSourceCount),
                        isWarning = true,
                    )
                }
            }
            if (item.sourceNames.isNotEmpty()) {
                Text(
                    text = item.sourceNames.take(8).joinToString(", "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                when (item.state) {
                    UnifiedSourcePackageState.AVAILABLE,
                    UnifiedSourcePackageState.UPDATE_AVAILABLE -> {
                        if (
                            item.kind.isSideloadKind() &&
                            item.installLocation == null
                        ) {
                            CompactActionChip(
                                onClick = onSystemInstall,
                                label = { Text(stringResource(R.string.install_extension)) },
                            )
                        }
                        CompactActionChip(
                            onClick = onPrimaryAction,
                            label = { Text(item.primaryActionLabel(updateSideloadEnabled)) },
                        )
                    }
                    UnifiedSourcePackageState.UNTRUSTED,
                    UnifiedSourcePackageState.INCOMPATIBLE -> {
                        CompactActionChip(
                            onClick = onPrimaryAction,
                            label = { Text(item.primaryActionLabel(updateSideloadEnabled)) },
                        )
                    }
                        UnifiedSourcePackageState.INSTALLING -> {
                            val chipText = if (item.installProgressPercent != null) {
                                stringResource(R.string.package_download_progress, item.installProgressPercent)
                            } else {
                                item.primaryActionLabel(updateSideloadEnabled).ifBlank { stringResource(R.string.loading_) }
                            }
                            CompactActionChip(
                                onClick = onPrimaryAction,
                                enabled = false,
                                label = { Text(chipText) },
                            )
                        }
                    UnifiedSourcePackageState.INSTALLED -> Unit
                }
                if (item.isInstalled) {
                    CompactActionChip(
                        onClick = onUninstall,
                        label = { Text(stringResource(R.string.remove)) },
                    )
                }
                if (canOpenWebsite) {
                    CompactActionChip(
                        onClick = { showWebsites = true },
                        label = { Text(stringResource(R.string.open_website)) },
                    )
                }
                if (item.state == UnifiedSourcePackageState.INSTALLING) {
                    CompactActionChip(
                        onClick = onCancelInstall,
                        label = { Text(stringResource(android.R.string.cancel)) },
                    )
                }
            }
        }
    }
}

@Composable
private fun UnifiedPackageIcon(
    item: UnifiedSourcePackageItem,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val fallbackPainter = rememberSafePainter(item.kind.packageIconRes())
    val installedPackageName = remember(item.kind, item.packageName, item.isInstalled) {
        item.installedIconPackageName()
    }
    var installedIcon by remember(installedPackageName) {
        mutableStateOf(installedPackageName?.let { PackageIconMemoryCache.get(it) })
    }
    LaunchedEffect(installedPackageName) {
        if (installedPackageName != null && installedIcon == null) {
            val icon = withContext(Dispatchers.IO) {
                runCatching { context.packageManager.getApplicationIcon(installedPackageName) }.getOrNull()
            }
            if (icon != null) {
                PackageIconMemoryCache.put(installedPackageName, icon)
                installedIcon = icon
            }
        }
    }
    val iconModel = installedIcon ?: item.iconUrl
    val style = rememberUnifiedSourcesVisualStyle()

    Box(
        modifier = modifier
            .size(32.dp)
            .background(MaterialTheme.colorScheme.secondaryContainer, style.iconShape),
        contentAlignment = Alignment.Center,
    ) {
        if (iconModel != null) {
            AsyncImage(
                model = iconModel,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                placeholder = fallbackPainter,
                error = fallbackPainter,
                fallback = fallbackPainter,
            )
        } else {
            Icon(
                painter = fallbackPainter,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
    }
}
