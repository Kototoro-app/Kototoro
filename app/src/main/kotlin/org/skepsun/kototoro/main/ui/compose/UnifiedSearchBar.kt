package org.skepsun.kototoro.main.ui.compose

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.kyant.shapes.Capsule
import kotlin.math.roundToInt
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.prefs.InterfaceStyle
import org.skepsun.kototoro.core.ui.adaptive.LocalUiPresentationConfig
import org.skepsun.kototoro.core.ui.adaptive.tvFocusable
import org.skepsun.kototoro.core.ui.adaptive.tvTextInputFocusEscape
import org.skepsun.kototoro.core.ui.buttons.FilledIconButton
import org.skepsun.kototoro.core.ui.buttons.IconButton
import org.skepsun.kototoro.core.ui.compose.CompactTopBarItemSpacing
import org.skepsun.kototoro.core.ui.glass.GlassComponentRole
import org.skepsun.kototoro.core.ui.glass.rememberGlassControlPressIndication
import org.skepsun.kototoro.core.ui.glass.rememberGlassPressIndication
import org.skepsun.kototoro.core.ui.progress.CircularProgressIndicator
import org.skepsun.kototoro.core.ui.settings.rememberSyncedSearchFieldValue
import org.skepsun.kototoro.core.ui.theme.LocalInterfaceStyle
import org.skepsun.kototoro.core.ui.theme.LocalInterfaceStyleTokens

/**
 * Apple iOS 26-style in-place expanding Liquid Glass search bar.
 *
 * Uses the exact same crystal-clear [TopBarControlSurface] capsule and
 * [InterfaceStyleTokens.topBarButtonSize] height as [KototoroTopBar], reading [progressProvider]
 * exclusively inside layout and draw phases so the spring morph runs without recomposing the text
 * field or surrounding overlay. Cross-fades seamlessly between [restingPlaceholder] (`"Search..."`)
 * and the scope-specific [placeholder] (`"Search AniList"`, etc.) so dismissing back to the top bar
 * produces zero text flash.
 */
@Composable
internal fun UnifiedMorphingSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    onClearQuery: () -> Unit,
    onSubmit: () -> Unit,
    onCloseClick: () -> Unit,
    placeholder: String,
    restingPlaceholder: String,
    restingQuery: String,
    isDismissing: Boolean,
    isQueryCommitted: Boolean,
    submitEnabled: Boolean,
    isLoading: Boolean,
    progressProvider: () -> Float,
    anchorRect: SearchBarMorphRect?,
    targetRowLeftPx: Float,
    targetRowTopPx: Float,
    targetRowWidthPx: Float,
    focusRequester: FocusRequester,
    onFieldFocusChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val tokens = LocalInterfaceStyleTokens.current
    val isTv = LocalUiPresentationConfig.current.isTv
    val pillHeight = tokens.topBarButtonSize
    val pillHeightPx = with(density) { pillHeight.toPx() }
    val itemSpacingPx = with(density) { CompactTopBarItemSpacing.toPx() }
    val closeSizePx = pillHeightPx
    val tvSubmitReservePx = if (isTv) pillHeightPx + itemSpacingPx else 0f
    val targetPillWidthPx = (targetRowWidthPx - closeSizePx - itemSpacingPx - tvSubmitReservePx)
        .coerceAtLeast(pillHeightPx)
    // In physical coordinates, place the search pill on the leading side and close button on the
    // trailing side for both LTR and RTL.
    val targetPillPhysicalLeftPx = if (isRtl) {
        targetRowLeftPx + closeSizePx + itemSpacingPx + tvSubmitReservePx
    } else {
        targetRowLeftPx
    }
    val targetPillRect = SearchBarMorphRect(
        left = targetPillPhysicalLeftPx,
        top = targetRowTopPx,
        width = targetPillWidthPx,
        height = pillHeightPx,
    )
    val startsCompactCircle = anchorRect != null && anchorRect.width <= anchorRect.height * 1.35f
    val circleCenterExtraPadPx = with(density) {
        (((pillHeightPx - tokens.topBarIconSize.toPx()) / 2f) - 12.dp.toPx()).coerceAtLeast(0f)
    }

    val fieldState = rememberSyncedSearchFieldValue(query)
    val currentText = fieldState.value.text
    var isFocused by remember { mutableStateOf(false) }
    val textStyle = MaterialTheme.typography.bodyMedium.copy(
        color = MaterialTheme.colorScheme.onSurface,
    )
    val placeholderColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f)
    val crossFadeBackToRestingText = isDismissing && !isQueryCommitted && currentText != restingQuery
    val restingDisplayText = restingQuery.ifBlank { restingPlaceholder }
    val restingDisplayColor = if (restingQuery.isNotBlank()) {
        MaterialTheme.colorScheme.onSurface
    } else {
        placeholderColor
    }

    Layout(
        modifier = modifier.fillMaxSize(),
        content = {
            // Child 0: Expanding Liquid Glass search pill (exact 44.dp match to KototoroTopBar).
            TopBarControlSurface(
                allowBackdrop = true,
                pressFeedbackEnabled = false,
            ) {
                val focusBorder = if (isTv && isFocused) {
                    Modifier.border(2.dp, MaterialTheme.colorScheme.primary, Capsule())
                } else {
                    Modifier
                }
                BasicTextField(
                    value = fieldState.value,
                    onValueChange = { fieldState.onValueChange(it, onQueryChange) },
                    modifier = Modifier
                        .fillMaxSize()
                        .focusRequester(focusRequester)
                        .onFocusChanged { focusState ->
                            isFocused = focusState.isFocused
                            onFieldFocusChanged(focusState.isFocused)
                        }
                        .tvTextInputFocusEscape(horizontalWhenIdle = true)
                        .then(focusBorder),
                    singleLine = true,
                    textStyle = textStyle,
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
                    decorationBox = { innerTextField ->
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                // Matches TopBarSearchPillContent's exact 12.dp start padding and 8.dp
                                // icon-to-text spacing so frame 0 / retract landing never shifts.
                                .padding(start = 12.dp, end = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier.graphicsLayer {
                                    if (startsCompactCircle && circleCenterExtraPadPx > 0.5f) {
                                        val shift = circleCenterExtraPadPx * (1f - progressProvider().coerceIn(0f, 1f))
                                        translationX = if (isRtl) -shift else shift
                                    }
                                },
                                contentAlignment = Alignment.Center,
                            ) {
                                if (isLoading) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Filled.Search,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(tokens.topBarIconSize),
                                    )
                                }
                            }
                            Spacer(Modifier.width(8.dp))
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .graphicsLayer {
                                        alpha = computeMorphingFieldTextAlpha(
                                            progress = progressProvider(),
                                            startsCompactCircle = startsCompactCircle,
                                        )
                                    },
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                val showsSummary = !isFocused && currentText.isNotEmpty()
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .graphicsLayer {
                                            alpha = if (showsSummary) {
                                                0f
                                            } else if (crossFadeBackToRestingText) {
                                                computeActivePlaceholderAlpha(progressProvider(), startsCompactCircle)
                                            } else {
                                                1f
                                            }
                                        },
                                ) {
                                    innerTextField()
                                }
                                if (currentText.isEmpty()) {
                                    if (!startsCompactCircle && restingPlaceholder != placeholder) {
                                        Text(
                                            text = restingPlaceholder,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = placeholderColor,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier
                                                .graphicsLayer {
                                                    alpha = computeRestingPlaceholderAlpha(
                                                        progress = progressProvider(),
                                                        startsCompactCircle = false,
                                                    )
                                                }
                                                .clearAndSetSemantics {},
                                        )
                                        Text(
                                            text = placeholder,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = placeholderColor,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.graphicsLayer {
                                                alpha = computeActivePlaceholderAlpha(
                                                    progress = progressProvider(),
                                                    startsCompactCircle = false,
                                                )
                                            },
                                        )
                                    } else {
                                        Text(
                                            text = placeholder,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = placeholderColor,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                } else {
                                    if (showsSummary) {
                                        Text(
                                            text = currentText,
                                            style = textStyle,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier
                                                .graphicsLayer {
                                                    alpha = if (crossFadeBackToRestingText) {
                                                        computeActivePlaceholderAlpha(
                                                            progress = progressProvider(),
                                                            startsCompactCircle = startsCompactCircle,
                                                        )
                                                    } else {
                                                        1f
                                                    }
                                                }
                                                .clearAndSetSemantics {},
                                        )
                                    }
                                    if (crossFadeBackToRestingText && !startsCompactCircle) {
                                        Text(
                                            text = restingDisplayText,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = restingDisplayColor,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier
                                                .graphicsLayer {
                                                    alpha = computeRestingPlaceholderAlpha(
                                                        progress = progressProvider(),
                                                        startsCompactCircle = false,
                                                    )
                                                }
                                                .clearAndSetSemantics {},
                                        )
                                    }
                                }
                            }
                            if (currentText.isNotEmpty()) {
                                val isIosClearStyle = LocalInterfaceStyle.current == InterfaceStyle.IOS
                                val clearIndication = if (isIosClearStyle) {
                                    rememberGlassPressIndication()
                                } else {
                                    LocalIndication.current
                                }
                                // Compact iOS-style circular clear badge inside the text field,
                                // visually distinct from the trailing glass dismiss button.
                                Box(
                                    modifier = Modifier
                                        .size(32.dp)
                                        .clip(CircleShape)
                                        .graphicsLayer {
                                            val fieldAlpha = computeMorphingFieldTextAlpha(
                                                progress = progressProvider(),
                                                startsCompactCircle = startsCompactCircle,
                                            )
                                            alpha = if (crossFadeBackToRestingText) {
                                                fieldAlpha * computeActivePlaceholderAlpha(
                                                    progress = progressProvider(),
                                                    startsCompactCircle = startsCompactCircle,
                                                )
                                            } else {
                                                fieldAlpha
                                            }
                                        }
                                        .tvFocusable(shape = CircleShape, addFocusTarget = false)
                                        .clickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = clearIndication,
                                            role = Role.Button,
                                            onClickLabel = stringResource(R.string.clear),
                                            onClick = {
                                                fieldState.clear(onQueryChange)
                                                onClearQuery()
                                            },
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(18.dp)
                                            .background(
                                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.24f),
                                                CircleShape,
                                            ),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Clear,
                                            contentDescription = stringResource(R.string.clear),
                                            tint = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.size(12.dp),
                                        )
                                    }
                                }
                            } else {
                                Spacer(Modifier.width(6.dp))
                            }
                        }
                    },
                )
            }

            // Child 1: Trailing circular Liquid Glass dismiss button (exact 44.dp circle matching the pill).
            val isIosCloseStyle = LocalInterfaceStyle.current == InterfaceStyle.IOS
            TopBarControlSurface(
                allowBackdrop = true,
            ) {
                if (isIosCloseStyle) {
                    val closeLabel = stringResource(R.string.close)
                    val closeIndication = rememberGlassControlPressIndication(
                        componentRole = GlassComponentRole.PillControl,
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .tvFocusable(shape = CircleShape, addFocusTarget = false)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = closeIndication,
                                role = Role.Button,
                                onClickLabel = closeLabel,
                                onClick = onCloseClick,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = closeLabel,
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                } else {
                    IconButton(
                        onClick = onCloseClick,
                        modifier = Modifier
                            .fillMaxSize()
                            .tvFocusable(shape = CircleShape, addFocusTarget = false),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = stringResource(R.string.close),
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }

            // Child 2 (optional): TV submit button beside the pill.
            if (isTv) {
                FilledIconButton(
                    onClick = onSubmit,
                    enabled = submitEnabled,
                    modifier = Modifier
                        .size(pillHeight)
                        .tvFocusable(shape = CircleShape, addFocusTarget = false),
                ) {
                    Icon(Icons.Filled.Search, contentDescription = stringResource(R.string.search))
                }
            }
        },
    ) { measurables, constraints ->
        val progress = progressProvider()
        val currentPillRect = interpolateSearchBarRect(
            anchor = anchorRect,
            target = targetPillRect,
            progress = progress,
        )
        val containerWidthPx = constraints.maxWidth.toFloat()
        fun physicalLeftToStartOffsetPx(physicalLeftPx: Float, widthPx: Float): Int {
            val startPx = if (isRtl) {
                containerWidthPx - physicalLeftPx - widthPx
            } else {
                physicalLeftPx
            }
            return startPx.roundToInt()
        }

        val clampedPillWidthPx = currentPillRect.width
            .coerceIn(1f, containerWidthPx.coerceAtLeast(1f))
            .roundToInt()
        val clampedPillHeightPx = currentPillRect.height
            .coerceIn(1f, constraints.maxHeight.toFloat().coerceAtLeast(1f))
            .roundToInt()
        val pillPlaceable = measurables[0].measure(
            Constraints.fixed(clampedPillWidthPx, clampedPillHeightPx),
        )
        val buttonSizePx = pillHeightPx.roundToInt().coerceAtLeast(1)
        val buttonConstraints = Constraints.fixed(buttonSizePx, buttonSizePx)
        val closePlaceable = measurables[1].measure(buttonConstraints)
        val tvSubmitPlaceable = measurables.getOrNull(2)?.measure(buttonConstraints)

        val closeAlpha = computeCloseButtonAlpha(progress)
        val closeScale = computeCloseButtonScale(progress)
        val closeLeftPx = if (isRtl) {
            targetRowLeftPx
        } else {
            targetRowLeftPx + targetRowWidthPx - closeSizePx
        }
        val submitLeftPx = if (isRtl) {
            targetRowLeftPx + closeSizePx + itemSpacingPx
        } else {
            targetRowLeftPx + targetPillWidthPx + itemSpacingPx
        }

        layout(constraints.maxWidth, constraints.maxHeight) {
            pillPlaceable.placeRelative(
                x = physicalLeftToStartOffsetPx(currentPillRect.left, currentPillRect.width),
                y = currentPillRect.top.roundToInt(),
            )
            if (tvSubmitPlaceable != null && closeAlpha > 0.01f) {
                tvSubmitPlaceable.placeRelativeWithLayer(
                    x = physicalLeftToStartOffsetPx(submitLeftPx, pillHeightPx),
                    y = targetRowTopPx.roundToInt(),
                ) {
                    alpha = closeAlpha
                    scaleX = closeScale
                    scaleY = closeScale
                }
            }
            if (closeAlpha > 0.01f) {
                closePlaceable.placeRelativeWithLayer(
                    x = physicalLeftToStartOffsetPx(closeLeftPx, closeSizePx),
                    y = targetRowTopPx.roundToInt(),
                ) {
                    alpha = closeAlpha
                    scaleX = closeScale
                    scaleY = closeScale
                }
            }
        }
    }
}
