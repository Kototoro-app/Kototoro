package org.skepsun.kototoro.search.ui.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Notes
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.jsonsource.SourceType
import org.skepsun.kototoro.core.ui.adaptive.TvTextButton
import org.skepsun.kototoro.core.ui.adaptive.tvFocusable
import org.skepsun.kototoro.core.ui.adaptive.tvTextInputFocusEscape
import org.skepsun.kototoro.core.ui.buttons.Button
import org.skepsun.kototoro.core.ui.buttons.IconButton
import org.skepsun.kototoro.core.ui.buttons.TextButton
import org.skepsun.kototoro.core.ui.progress.CircularProgressIndicator
import org.skepsun.kototoro.search.domain.ALL_SEARCH_CONTENT_KINDS
import org.skepsun.kototoro.search.domain.ALL_SOURCE_TYPES
import org.skepsun.kototoro.search.domain.SEARCH_CONTENT_KIND_OPTIONS
import org.skepsun.kototoro.search.domain.SOURCE_TYPE_OPTIONS
import org.skepsun.kototoro.search.domain.SearchContentKind

/**
 * Advanced and Filters stay in place; the active criteria and filter summaries scroll behind them.
 *
 * @param advancedValues the filled advanced criteria. They keep applying while the panel is collapsed, so
 * they are then shown as chips; the chip's cross is what removes one.
 * @param filterSummary names of the active filters, as outlined chips so they do not read as actions;
 * tapping one opens the same filter sheet. Its size is the filter chip's badge.
 * @param scopeLabel when set, a leading chip that toggles between searching every content source and
 * only the page the search was opened from ("In Favourites"). It is a scope, not a destination, so it
 * lives with the other search options instead of being a tab pair of its own.
 * @param scopeSelected whether the search is currently limited to that page. The source-search options
 * (advanced search, filters) do not apply to a page, so only the scope chip remains then.
 */
@Composable
fun SearchToolsRow(
    advancedExpanded: Boolean,
    onAdvancedClick: () -> Unit,
    advancedValues: SearchAdvancedValues,
    onRemoveCriterion: (SearchAdvancedField) -> Unit,
    onFiltersClick: () -> Unit,
    modifier: Modifier = Modifier,
    filterSummary: List<String> = emptyList(),
    scopeLabel: String? = null,
    scopeSelected: Boolean = false,
    onScopeClick: () -> Unit = {},
) {
    val showsSourceOptions = scopeLabel == null || !scopeSelected
    // With a third leading chip or large text the fixed chips no longer fit a phone, so everything scrolls.
    val pinsActions = scopeLabel == null && LocalDensity.current.fontScale < LargeFontScale
    val scopeChip: @Composable () -> Unit = {
        if (scopeLabel != null) {
            SearchCompactChip(
                text = scopeLabel,
                selected = scopeSelected,
                onClick = onScopeClick,
                leadingIcon = if (scopeSelected) {
                    { ChipIcon(Icons.Filled.Check) }
                } else {
                    null
                },
            )
        }
    }
    val actionChips: @Composable () -> Unit = {
        if (showsSourceOptions) {
            val criteriaCount = advancedValues.activeFields.size
            SearchCompactChip(
                text = stringResource(R.string.search_chip_advanced),
                selected = advancedExpanded || criteriaCount > 0,
                onClick = onAdvancedClick,
                badgeCount = criteriaCount,
                trailingIcon = {
                    ChipIcon(if (advancedExpanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown)
                },
            )
            SearchCompactChip(
                text = stringResource(R.string.search_chip_filters),
                selected = filterSummary.isNotEmpty(),
                onClick = onFiltersClick,
                badgeCount = filterSummary.size,
                leadingIcon = {
                    Icon(
                        painter = painterResource(R.drawable.ic_filter_menu),
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                },
            )
        }
    }
    val summaryChips: @Composable () -> Unit = {
        if (showsSourceOptions) {
            if (!advancedExpanded) {
                advancedValues.activeFields.forEach { field ->
                    val label = stringResource(
                        R.string.search_advanced_chip,
                        stringResource(field.labelRes()),
                        advancedValues[field].trim(),
                    )
                    SearchCriterionChip(
                        text = label,
                        onClick = onAdvancedClick,
                        onRemove = { onRemoveCriterion(field) },
                    )
                }
            }
            filterSummary.forEach { label ->
                SearchCompactChip(text = label, onClick = onFiltersClick, outlined = true)
            }
        }
    }
    Row(
        modifier = modifier.padding(start = SearchScreenEdge),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (pinsActions) {
            actionChips()
        }
        val scrollState = rememberScrollState()
        Row(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 40.dp)
                .fadingEnd(visible = scrollState.canScrollForward)
                .horizontalScroll(scrollState)
                .padding(end = SearchScreenEdge),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!pinsActions) {
                scopeChip()
                actionChips()
            }
            summaryChips()
        }
    }
}

/** Fades the last 24dp of a scrolling row into whatever is behind it, to show there is more. */
private fun Modifier.fadingEnd(visible: Boolean): Modifier = if (!visible) {
    this
} else {
    graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            val fade = 24.dp.toPx()
            val isRtl = layoutDirection == LayoutDirection.Rtl
            drawRect(
                brush = Brush.horizontalGradient(
                    colors = listOf(Color.Black, Color.Transparent),
                    startX = if (isRtl) fade else size.width - fade,
                    endX = if (isRtl) 0f else size.width,
                ),
                blendMode = BlendMode.DstIn,
            )
        }
}

/**
 * A low-profile chip for search tools and suggestions: 32dp visual height with a 40dp touch target,
 * so rows of chips stay light without becoming hard to hit.
 */
@Composable
fun SearchCompactChip(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    outlined: Boolean = false,
    shape: Shape = RoundedCornerShape(SearchCompactChipHeight / 2),
    badgeCount: Int = 0,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
) {
    val colorScheme = MaterialTheme.colorScheme
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 40.dp) {
        Surface(
            onClick = onClick,
            modifier = modifier.tvFocusable(shape = shape, addFocusTarget = false),
            shape = shape,
            color = when {
                selected -> colorScheme.secondaryContainer
                outlined -> Color.Transparent
                else -> colorScheme.surfaceContainerHigh
            },
            contentColor = if (selected) colorScheme.onSecondaryContainer else colorScheme.onSurfaceVariant,
            border = if (outlined) BorderStroke(1.dp, colorScheme.outlineVariant) else null,
        ) {
            Row(
                modifier = Modifier
                    .height(SearchCompactChipHeight)
                    .padding(
                        start = if (leadingIcon != null) 8.dp else 12.dp,
                        end = if (trailingIcon != null) 8.dp else 12.dp,
                    ),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                leadingIcon?.invoke()
                Text(
                    text = text,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (badgeCount > 0) {
                    Box(
                        modifier = Modifier
                            .defaultMinSize(minWidth = 18.dp, minHeight = 18.dp)
                            .background(colorScheme.primary, CircleShape)
                            .padding(horizontal = 4.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = badgeCount.toString(),
                            style = MaterialTheme.typography.labelSmall,
                            color = colorScheme.onPrimary,
                            maxLines = 1,
                        )
                    }
                }
                trailingIcon?.invoke()
            }
        }
    }
}

/** An applied advanced criterion: the label reopens the panel, the cross removes the criterion. */
@Composable
private fun SearchCriterionChip(
    text: String,
    onClick: () -> Unit,
    onRemove: () -> Unit,
) {
    val shape = RoundedCornerShape(SearchCompactChipHeight / 2)
    Surface(
        shape = shape,
        color = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(
            modifier = Modifier.height(SearchCompactChipHeight),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .tvFocusable(shape = shape, addFocusTarget = false)
                    .clickable(onClick = onClick)
                    .padding(start = 12.dp, end = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = text,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 180.dp),
                )
            }
            Box(
                modifier = Modifier
                    .size(SearchCompactChipHeight)
                    .tvFocusable(shape = CircleShape, addFocusTarget = false)
                    .clip(CircleShape)
                    .clickable(onClick = onRemove),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.Clear,
                    contentDescription = stringResource(R.string.search_advanced_chip_remove, text),
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@Composable
private fun ChipIcon(icon: ImageVector) {
    Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(16.dp))
}

/** What the active filters narrow the search to, for the tools row; empty when nothing is narrowed. */
@Composable
fun searchFilterSummaryLabels(
    sourceTypes: Set<SourceType>,
    contentKinds: Set<SearchContentKind>,
    pinnedOnly: Boolean,
    hideEmpty: Boolean,
    languagePresetTitle: String?,
): List<String> = buildList {
    if (contentKinds.size < ALL_SEARCH_CONTENT_KINDS.size) {
        add(SEARCH_CONTENT_KIND_OPTIONS.filter { it.kind in contentKinds }
            .map { stringResource(it.titleRes) }.joinToString(" · "))
    }
    if (sourceTypes.size < ALL_SOURCE_TYPES.size) {
        val single = SOURCE_TYPE_OPTIONS.singleOrNull { it.type in sourceTypes }
        add(if (single != null) stringResource(single.titleRes) else
            stringResource(R.string.search_source_type_count, sourceTypes.size))
    }
    languagePresetTitle?.let { add(it) }
    if (pinnedOnly) add(stringResource(R.string.pinned_sources_only))
    if (hideEmpty) add(stringResource(R.string.hide_empty_sources))
}

private val SearchScreenEdge = 12.dp
private val SearchCompactChipHeight = 32.dp
private const val LargeFontScale = 1.3f

private fun SearchAdvancedField.labelRes(): Int = when (this) {
    SearchAdvancedField.TITLE -> R.string.title
    SearchAdvancedField.AUTHOR -> R.string.author
    SearchAdvancedField.TAGS -> R.string.tags
}

private fun SearchAdvancedField.placeholderRes(): Int = when (this) {
    SearchAdvancedField.TITLE -> R.string.search_advanced_title_hint
    SearchAdvancedField.AUTHOR -> R.string.search_advanced_author_hint
    SearchAdvancedField.TAGS -> R.string.search_advanced_tags_hint
}

/**
 * The advanced criteria as one segmented group of rows, with its own reset and search actions.
 */
@Composable
fun SearchAdvancedFields(
    values: SearchAdvancedValues,
    onValuesChange: (SearchAdvancedValues) -> Unit,
    onSearch: () -> Unit,
    searchEnabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val fields = SearchAdvancedField.entries
    val focusRequesters = remember { fields.map { FocusRequester() } }
    val density = LocalDensity.current
    val textMeasurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelMedium
    val labels = fields.map { stringResource(it.labelRes()) }
    val labelWidth = with(density) {
        labels.maxOf { textMeasurer.measure(it, labelStyle).size.width }.toDp()
    }.coerceIn(56.dp, 96.dp)
    Box(modifier = modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        Column(
            modifier = Modifier.widthIn(max = 640.dp).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            fields.forEachIndexed { index, field ->
                SearchAdvancedRow(
                    field = field,
                    label = labels[index],
                    labelWidth = labelWidth,
                    value = values[field],
                    onValueChange = { onValuesChange(values.with(field, it)) },
                    shape = segmentShape(index, fields.size),
                    focusRequester = focusRequesters[index],
                    onNext = focusRequesters.getOrNull(index + 1)?.let { next -> { next.requestFocus() } },
                    onSearch = onSearch,
                )
            }
            Text(
                text = stringResource(R.string.search_advanced_tags_syntax),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
            )
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                TvTextButton(
                    onClick = { onValuesChange(SearchAdvancedValues()) },
                    enabled = values != SearchAdvancedValues(),
                ) {
                    Text(stringResource(R.string.reset))
                }
                Button(
                    onClick = onSearch,
                    enabled = searchEnabled,
                    modifier = Modifier
                        .heightIn(min = 40.dp)
                        .tvFocusable(enabled = searchEnabled, shape = CircleShape, addFocusTarget = false),
                    contentPadding = PaddingValues(horizontal = 20.dp),
                ) {
                    Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.search))
                }
            }
        }
    }
}

@Composable
private fun SearchAdvancedRow(
    field: SearchAdvancedField,
    label: String,
    labelWidth: Dp,
    value: String,
    onValueChange: (String) -> Unit,
    shape: Shape,
    focusRequester: FocusRequester,
    onNext: (() -> Unit)?,
    onSearch: () -> Unit,
) {
    var isFocused by remember { mutableStateOf(false) }
    val colorScheme = MaterialTheme.colorScheme
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier
            .fillMaxWidth()
            .focusRequester(focusRequester)
            .onFocusChanged { isFocused = it.isFocused }
            .tvTextInputFocusEscape(),
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = colorScheme.onSurface),
        cursorBrush = SolidColor(colorScheme.primary),
        keyboardOptions = KeyboardOptions(imeAction = if (onNext != null) ImeAction.Next else ImeAction.Search),
        keyboardActions = KeyboardActions(onNext = { onNext?.invoke() }, onSearch = { onSearch() }),
        // The whole row decorates the field, so a tap anywhere on it starts editing.
        decorationBox = { innerTextField ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colorScheme.surfaceContainerHigh, shape)
                    .border(2.dp, if (isFocused) colorScheme.primary else Color.Transparent, shape)
                    .heightIn(min = 48.dp)
                    .padding(start = 14.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val iconModifier = Modifier.size(18.dp)
                when (field) {
                    SearchAdvancedField.TITLE -> Icon(
                        Icons.AutoMirrored.Filled.Notes, null, iconModifier, colorScheme.onSurfaceVariant,
                    )

                    SearchAdvancedField.AUTHOR -> Icon(
                        Icons.Filled.Person, null, iconModifier, colorScheme.onSurfaceVariant,
                    )

                    SearchAdvancedField.TAGS -> Icon(
                        painterResource(R.drawable.ic_tag), null, iconModifier, colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(10.dp))
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.width(labelWidth),
                )
                Spacer(Modifier.width(10.dp))
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) {
                        Text(
                            text = stringResource(field.placeholderRes()),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    innerTextField()
                }
                if (value.isNotEmpty()) {
                    IconButton(
                        onClick = { onValueChange("") },
                        modifier = Modifier
                            .size(40.dp)
                            .tvFocusable(shape = CircleShape, addFocusTarget = false),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Clear,
                            contentDescription = stringResource(R.string.clear),
                            modifier = Modifier.size(16.dp),
                            tint = colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    Spacer(Modifier.width(10.dp))
                }
            }
        },
    )
}

/** Outer corners round by 20dp and the seams by 6dp: one group visually split into rows. */
private fun segmentShape(index: Int, count: Int): Shape {
    val outer = 20.dp
    val seam = 6.dp
    val top = if (index == 0) outer else seam
    val bottom = if (index == count - 1) outer else seam
    return RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom)
}

@Composable
fun SearchFeedbackCard(
    message: String,
    modifier: Modifier = Modifier,
    loading: Boolean = false,
    isError: Boolean = false,
    onRetry: (() -> Unit)? = null,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = if (isError) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (loading) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            } else {
                Icon(
                    imageVector = Icons.Filled.Search,
                    contentDescription = null,
                    tint = if (isError) MaterialTheme.colorScheme.onErrorContainer else
                        MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = if (isError) MaterialTheme.colorScheme.onErrorContainer else
                    MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            if (onRetry != null) {
                TextButton(
                    onClick = onRetry,
                    modifier = Modifier.tvFocusable(shape = RoundedCornerShape(12.dp), addFocusTarget = false),
                ) {
                    Text(stringResource(R.string.retry))
                }
            }
        }
    }
}

/** Shown above a library list while the overlay's page tab is filtering it. */
@Composable
fun LibrarySearchBanner(
    query: String,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Row(
            modifier = Modifier.padding(start = 14.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Filled.Search,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = stringResource(R.string.library_search_active, query),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            IconButton(
                onClick = onClear,
                modifier = Modifier.tvFocusable(shape = CircleShape, addFocusTarget = false),
            ) {
                Icon(
                    imageVector = Icons.Filled.Clear,
                    contentDescription = stringResource(R.string.clear),
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}
