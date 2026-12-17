package org.skepsun.kototoro.settings.compose

import android.os.Build
import android.view.WindowManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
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
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(
                Modifier
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .imePadding()
                    .padding(horizontal = 16.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(R.string.tracking_manage_sources), Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium)
                    TextButton(onClick = onDismiss, modifier = Modifier.sizeIn(minHeight = 48.dp)) {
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
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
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
                HorizontalDivider(
                    modifier = Modifier.padding(top = 8.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .38f),
                )
                if (sources != null) {
                    Text(
                        stringResource(R.string.tracking_manage_source_count, visible.size),
                        modifier = Modifier.padding(start = 2.dp, top = 12.dp, bottom = 4.dp),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    val allSelected = visible.isNotEmpty() && targets.size == visible.size
                    TextButton(modifier = Modifier.sizeIn(minHeight = 48.dp), enabled = visible.isNotEmpty(), onClick = {
                        selected = if (allSelected) emptySet() else visible.mapTo(mutableSetOf()) { it.key }
                    }) {
                        Text(stringResource(if (allSelected) R.string.deselect_all else R.string.tracking_manage_select_filtered))
                    }
                    TrackingSourceMenu(
                        stringResource(R.string.tracking_manage_selected, targets.size),
                        style = SourceMenuStyle.BATCH,
                        enabled = targets.isNotEmpty(),
                    ) { close ->
                        TrackingSuggestionSourcePolicy.entries.forEach { policy ->
                            DropdownMenuItem(text = { Text(stringResource(policy.batchResource(), targets.size)) },
                                onClick = {
                                    close()
                                    pendingBatch = policy to targets.keys.toSet()
                                })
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
        AlertDialog(
            onDismissRequest = { pendingBatch = null },
            title = {
                Text(stringResource(policy.batchResource(), stillVisibleTargets.size),
                    style = MaterialTheme.typography.titleMedium)
            },
            text = { Text(stringResource(R.string.tracking_manage_batch_confirm)) },
            confirmButton = {
                Button(modifier = Modifier.sizeIn(minHeight = 48.dp), enabled = stillVisibleTargets.isNotEmpty(), onClick = {
                    onChange(stillVisibleTargets, policy)
                    pendingBatch = null
                    selected = emptySet()
                }) { Text(stringResource(R.string.tracking_manage_apply)) }
            },
            dismissButton = {
                TextButton(modifier = Modifier.sizeIn(minHeight = 48.dp), onClick = { pendingBatch = null }) {
                    Text(stringResource(android.R.string.cancel))
                }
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
        color = if (checked) colors.secondaryContainer.copy(alpha = .48f) else colors.surfaceContainerLow,
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(
                checked = checked,
                modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                    .semantics { contentDescription = source.label },
                onCheckedChange = onCheckedChange,
            )
            Column(Modifier.weight(1f).padding(end = 4.dp, top = 4.dp, bottom = 4.dp)) {
                Text(source.title, style = MaterialTheme.typography.bodyLarge)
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
    enabled: Boolean = true,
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
            Text(label, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
        }
        when (style) {
            SourceMenuStyle.FILTER -> FilterChip(
                selected = active, onClick = open, label = text, modifier = trigger,
                trailingIcon = arrow, shape = CircleShape,
            )
            SourceMenuStyle.BATCH -> FilledTonalButton(onClick = open, modifier = trigger, enabled = enabled) {
                text()
                arrow()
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
        DropdownMenu(expanded = expanded && enabled, onDismissRequest = { expanded = false }) {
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
