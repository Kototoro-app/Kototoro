package org.skepsun.kototoro.settings.compose

import android.os.Build
import android.view.WindowManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.view.WindowCompat
import java.util.Locale
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.model.titleResId
import org.skepsun.kototoro.core.ui.buttons.Button as ExpressiveButton
import org.skepsun.kototoro.core.ui.buttons.FilledTonalButton as ExpressiveFilledTonalButton
import org.skepsun.kototoro.core.ui.glass.findDialogWindow
import org.skepsun.kototoro.core.prefs.TrackingSuggestionSourcePolicy
import org.skepsun.kototoro.core.prefs.trackingSuggestionSourcePolicy
import org.skepsun.kototoro.details.ui.allowDetailsSuggestions
import org.skepsun.kototoro.parsers.model.ContentType

internal data class TrackingSuggestionSource(
    val key: String,
    val title: String,
    val origin: String?,
    val type: ContentType,
    val language: String,
) {
    val label get() = listOfNotNull(title, origin, language.takeIf(String::isNotEmpty)).joinToString(" · ")
}

internal fun filterTrackingSuggestionSources(
    sources: List<TrackingSuggestionSource>,
    name: String,
    type: ContentType?,
    language: String?,
): List<TrackingSuggestionSource> = sources.filter {
    it.title.contains(name.trim(), ignoreCase = true) && (type == null || it.type == type) &&
        (language == null || it.language == language)
}

internal fun selectedTrackingSuggestionSources(
    visible: List<TrackingSuggestionSource>,
    selected: Set<String>,
): Map<String, String> = visible.filter { it.key in selected }.associate { it.key to it.label }

internal fun trackingSuggestionBatchSourceNames(
    visible: List<TrackingSuggestionSource>,
    targets: Set<String>,
): List<String> {
    val affected = visible.filter { it.key in targets }
    val nameCounts = affected.groupingBy { it.title }.eachCount()
    return affected.map { if (nameCounts[it.title] == 1) it.title else it.label }
}

/** This full-screen modal is its own page, not a translucent surface over page artwork. */
internal fun trackingSuggestionDialogContainerColor(surface: Color): Color =
    surface.copy(alpha = 1f)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TrackingSuggestionSourcesDialog(
    sources: List<TrackingSuggestionSource>?,
    excluded: Set<String>,
    included: Set<String>,
    masterEnabled: Boolean,
    imagesEnabled: Boolean,
    onChange: (Map<String, String>, TrackingSuggestionSourcePolicy) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var type by rememberSaveable { mutableStateOf<ContentType?>(null) }
    var language by rememberSaveable { mutableStateOf<String?>(null) }
    var selected by remember(query, type, language) { mutableStateOf(emptySet<String>()) }
    val visible = remember(sources, query, type, language) {
        filterTrackingSuggestionSources(sources.orEmpty(), query, type, language)
    }
    val targets = remember(visible, selected) { selectedTrackingSuggestionSources(visible, selected) }
    var pendingBatch by remember { mutableStateOf<Pair<TrackingSuggestionSourcePolicy, Set<String>>?>(null) }
    val types = remember(sources) { sources.orEmpty().map { it.type }.distinct().sorted() }
    val languages = remember(sources) { sources.orEmpty().map { it.language }.distinct().sorted() }
    val allLabel = stringResource(R.string.all)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        TrackingSourceWindowStyle()
        val colors = MaterialTheme.colorScheme
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = trackingSuggestionDialogContainerColor(colors.surface),
            contentColor = colors.onSurface,
        ) {
            Column(
                Modifier
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .imePadding()
                    .padding(horizontal = 16.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(R.string.tracking_manage_sources), Modifier.weight(1f),
                        style = MaterialTheme.typography.titleLarge)
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) {
                        Text(stringResource(R.string.close))
                    }
                }
                if (!masterEnabled) {
                    Surface(
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    ) {
                        Text(
                            stringResource(R.string.tracking_manage_master_off),
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                TrackingSourceSearchField(query = query, onQueryChange = { query = it })
                Spacer(Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    val typeName = type?.let { stringResource(it.titleResId) } ?: allLabel
                    TrackingSourceMenu(
                        stringResource(R.string.tracking_manage_type_filter, typeName),
                        style = SourceMenuStyle.FILTER,
                        active = type != null,
                    ) {
                        DropdownMenuItem(text = { Text(allLabel) }, onClick = { it(); type = null })
                        types.forEach { option ->
                            DropdownMenuItem(text = { Text(stringResource(option.titleResId)) },
                                onClick = { it(); type = option })
                        }
                    }
                    val languageName = language?.let { languageLabel(it) } ?: allLabel
                    TrackingSourceMenu(
                        stringResource(R.string.tracking_manage_language_filter, languageName),
                        style = SourceMenuStyle.FILTER,
                        active = language != null,
                    ) {
                        DropdownMenuItem(text = { Text(allLabel) }, onClick = { it(); language = null })
                        languages.forEach { option ->
                            DropdownMenuItem(text = { Text(languageLabel(option)) }, onClick = { it(); language = option })
                        }
                    }
                }
                Spacer(Modifier.height(24.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (targets.isEmpty()) {
                        Box(Modifier.weight(1f).padding(start = 4.dp)) {
                            if (sources != null) {
                                Text(
                                    stringResource(R.string.tracking_manage_source_count, visible.size),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        if (visible.isNotEmpty()) {
                            TextButton(
                                onClick = { selected = visible.mapTo(mutableSetOf()) { it.key } },
                                modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                                contentPadding = PaddingValues(horizontal = 8.dp),
                            ) {
                                Text(stringResource(R.string.tracking_manage_select_filtered))
                            }
                        }
                    } else {
                        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { selected = emptySet() }, modifier = Modifier.size(48.dp)) {
                                Icon(
                                    Icons.Default.Close,
                                    contentDescription = stringResource(R.string.deselect_all),
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            Text(
                                stringResource(R.string.tracking_manage_selected_count, targets.size),
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                        TrackingSourceMenu(
                            stringResource(R.string.tracking_manage_batch_settings),
                            style = SourceMenuStyle.BATCH,
                        ) { close ->
                            TrackingSuggestionSourcePolicy.entries.forEach { policy ->
                                DropdownMenuItem(
                                    text = { Text(stringResource(policy.batchResource(), targets.size)) },
                                    onClick = {
                                        close()
                                        pendingBatch = policy to targets.keys.toSet()
                                    },
                                )
                            }
                        }
                    }
                }
                if (visible.isEmpty()) {
                    Text(stringResource(if (sources == null) R.string.loading_ else R.string.tracking_manage_no_sources),
                        modifier = Modifier.padding(vertical = 12.dp))
                }
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(top = 8.dp, bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    items(visible, key = { it.key }) { source ->
                        val checked = source.key in targets
                        val policy = trackingSuggestionSourcePolicy(source.key, excluded, included)
                        val onWhenMasterEnabled = allowDetailsSuggestions(true, excluded, source.key, source.type, imagesEnabled, included)
                        TrackingSourceRow(
                            source = source,
                            checked = checked,
                            policy = policy,
                            onWhenMasterEnabled = onWhenMasterEnabled,
                            onCheckedChange = { selected = if (it) selected + source.key else selected - source.key },
                            onChangePolicy = { onChange(mapOf(source.key to source.label), it) },
                        )
                    }
                }
            }
        }
    }
    pendingBatch?.let { (policy, keys) ->
        val stillVisibleTargets = selectedTrackingSuggestionSources(visible, keys)
        val scopeNames = trackingSuggestionBatchSourceNames(visible, stillVisibleTargets.keys)
        AlertDialog(
            onDismissRequest = { pendingBatch = null },
            shape = MaterialTheme.shapes.extraLarge,
            title = {
                Text(
                    stringResource(policy.batchTitleResource(), stillVisibleTargets.size),
                    style = MaterialTheme.typography.titleLarge,
                )
            },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        stringResource(
                            if (policy == TrackingSuggestionSourcePolicy.DISABLED) {
                                R.string.tracking_manage_disable_explanation
                            } else {
                                R.string.tracking_manage_batch_confirm
                            },
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = MaterialTheme.shapes.medium,
                    ) {
                        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                            Text(
                                stringResource(R.string.tracking_manage_batch_scope),
                                style = MaterialTheme.typography.labelMedium,
                            )
                            Text(
                                scopeNames.joinToString(stringResource(R.string.tracking_manage_scope_separator)),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 48.dp) {
                    ExpressiveButton(
                        enabled = stillVisibleTargets.isNotEmpty(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                        onClick = {
                            onChange(stillVisibleTargets, policy)
                            pendingBatch = null
                            selected = emptySet()
                        },
                    ) {
                        Text(stringResource(policy.batchActionResource()))
                    }
                }
            },
            dismissButton = {
                TextButton(
                    modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                    onClick = { pendingBatch = null },
                ) { Text(stringResource(android.R.string.cancel)) }
            },
        )
    }
}

@Composable
private fun TrackingSourceRow(
    source: TrackingSuggestionSource,
    checked: Boolean,
    policy: TrackingSuggestionSourcePolicy,
    onWhenMasterEnabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    onChangePolicy: (TrackingSuggestionSourcePolicy) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val status = when (policy) {
        TrackingSuggestionSourcePolicy.DEFAULT ->
            if (onWhenMasterEnabled) R.string.tracking_manage_default_on else R.string.tracking_manage_default_off
        TrackingSuggestionSourcePolicy.ENABLED -> R.string.enabled
        TrackingSuggestionSourcePolicy.DISABLED -> R.string.disabled
    }
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = if (checked) colors.secondaryContainer.copy(alpha = .48f) else Color.Transparent,
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(end = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(
                checked = checked,
                modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                    .semantics { contentDescription = source.label },
                onCheckedChange = onCheckedChange,
            )
            val (badge, onBadge) = when (Math.floorMod(source.key.hashCode(), 3)) {
                0 -> colors.primaryContainer to colors.onPrimaryContainer
                1 -> colors.secondaryContainer to colors.onSecondaryContainer
                else -> colors.tertiaryContainer to colors.onTertiaryContainer
            }
            val initial = source.title.takeIf(String::isNotEmpty)?.let { String(Character.toChars(it.codePointAt(0))) }
                ?.uppercase(Locale.ROOT).orEmpty()
            Surface(
                modifier = Modifier.size(28.dp),
                shape = MaterialTheme.shapes.small,
                color = badge,
                contentColor = onBadge,
            ) {
                Box(Modifier.clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
                    Text(initial, style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                }
            }
            Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
                Text(source.title, style = MaterialTheme.typography.bodyLarge, maxLines = 2,
                    overflow = TextOverflow.Ellipsis)
                Text(
                    listOfNotNull(source.origin, stringResource(source.type.titleResId),
                        languageLabel(source.language)).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
            TrackingSourceMenu(
                stringResource(status),
                modifier = Modifier.widthIn(max = 132.dp),
                style = SourceMenuStyle.STATUS,
                active = policy != TrackingSuggestionSourcePolicy.DEFAULT,
            ) { close ->
                TrackingSuggestionSourcePolicy.entries.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(stringResource(option.labelResource())) },
                        onClick = { close(); onChangePolicy(option) },
                    )
                }
            }
        }
    }
}

@Composable
private fun TrackingSourceWindowStyle() {
    val view = LocalView.current
    val lightIcons = MaterialTheme.colorScheme.surface.luminance() <= .5f
    SideEffect {
        val window = findDialogWindow(view) ?: return@SideEffect
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        @Suppress("DEPRECATION")
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        @Suppress("DEPRECATION")
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isStatusBarContrastEnforced = false
            window.isNavigationBarContrastEnforced = false
        }
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = !lightIcons
            isAppearanceLightNavigationBars = !lightIcons
        }
    }
}

@Composable
private fun TrackingSourceSearchField(query: String, onQueryChange: (String) -> Unit) {
    val label = stringResource(R.string.tracking_manage_source_search)
    val colors = MaterialTheme.colorScheme
    val interactions = remember { MutableInteractionSource() }
    val focused by interactions.collectIsFocusedAsState()
    BasicTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = label },
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface),
        cursorBrush = SolidColor(colors.primary),
        interactionSource = interactions,
        decorationBox = { field ->
            Surface(
                shape = CircleShape,
                color = colors.surfaceContainerHigh,
                border = if (focused) BorderStroke(1.dp, colors.primary) else null,
            ) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(Icons.Default.Search, null, Modifier.size(19.dp), tint = colors.onSurfaceVariant)
                    Box(Modifier.weight(1f)) {
                        if (query.isEmpty()) {
                            Text(label, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                        }
                        field()
                    }
                }
            }
        },
    )
}

private enum class SourceMenuStyle { FILTER, BATCH, STATUS }

@Composable
private fun TrackingSourceMenu(
    label: String,
    modifier: Modifier = Modifier,
    style: SourceMenuStyle,
    active: Boolean = false,
    options: @Composable ColumnScope.(() -> Unit) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        val trigger = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
        val open = { expanded = true }
        val arrow: @Composable () -> Unit = {
            Icon(Icons.Default.ArrowDropDown, contentDescription = null, Modifier.size(16.dp))
        }
        val text: @Composable () -> Unit = {
            Text(
                label,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                style = if (style == SourceMenuStyle.BATCH) {
                    MaterialTheme.typography.labelLarge
                } else {
                    MaterialTheme.typography.labelMedium
                },
            )
        }
        when (style) {
            SourceMenuStyle.FILTER -> CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 48.dp) {
                FilterChip(
                    selected = active,
                    onClick = open,
                    label = { Box(Modifier.heightIn(min = 36.dp), contentAlignment = Alignment.CenterStart) { text() } },
                    trailingIcon = arrow,
                    shape = CircleShape,
                )
            }
            SourceMenuStyle.BATCH -> {
                // The padding reserves the full slot; Compose expands the actual tap target to 48dp.
                // At larger font scales allow the native button's content to grow instead of clipping.
                val compact = LocalDensity.current.fontScale <= 1f
                CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 48.dp) {
                    ExpressiveFilledTonalButton(
                        onClick = open,
                        modifier = if (compact) {
                            Modifier.padding(vertical = 6.dp).heightIn(max = 36.dp)
                        } else {
                            Modifier
                        },
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                    ) {
                        text()
                        Spacer(Modifier.width(4.dp))
                        arrow()
                    }
                }
            }
            SourceMenuStyle.STATUS -> TextButton(
                onClick = open,
                modifier = trigger,
                colors = ButtonDefaults.textButtonColors(
                    contentColor = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                ),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
            ) {
                text()
                arrow()
            }
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options { expanded = false }
        }
    }
}

@Composable
private fun languageLabel(code: String): String = if (code.isEmpty()) {
    stringResource(R.string.tracking_manage_unknown_language)
} else Locale.forLanguageTag(code).displayName.ifBlank { code }

private fun TrackingSuggestionSourcePolicy.labelResource() = when (this) {
    TrackingSuggestionSourcePolicy.DEFAULT -> R.string.tracking_manage_default
    TrackingSuggestionSourcePolicy.ENABLED -> R.string.enable
    TrackingSuggestionSourcePolicy.DISABLED -> R.string.disable
}

private fun TrackingSuggestionSourcePolicy.batchResource() = when (this) {
    TrackingSuggestionSourcePolicy.DEFAULT -> R.string.tracking_manage_batch_default
    TrackingSuggestionSourcePolicy.ENABLED -> R.string.tracking_manage_batch_enable
    TrackingSuggestionSourcePolicy.DISABLED -> R.string.tracking_manage_batch_disable
}

private fun TrackingSuggestionSourcePolicy.batchTitleResource() = when (this) {
    TrackingSuggestionSourcePolicy.DEFAULT -> R.string.tracking_manage_reset_title
    TrackingSuggestionSourcePolicy.ENABLED -> R.string.tracking_manage_enable_title
    TrackingSuggestionSourcePolicy.DISABLED -> R.string.tracking_manage_disable_title
}

private fun TrackingSuggestionSourcePolicy.batchActionResource() = when (this) {
    TrackingSuggestionSourcePolicy.DEFAULT -> R.string.tracking_manage_default
    TrackingSuggestionSourcePolicy.ENABLED -> R.string.tracking_manage_enable_action
    TrackingSuggestionSourcePolicy.DISABLED -> R.string.tracking_manage_disable_action
}
