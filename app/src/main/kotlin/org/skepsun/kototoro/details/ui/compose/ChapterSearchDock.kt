package org.skepsun.kototoro.details.ui.compose

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.prefs.InterfaceStyle
import org.skepsun.kototoro.core.ui.buttons.IconButton
import org.skepsun.kototoro.core.ui.glass.GlassComponentRole
import org.skepsun.kototoro.core.ui.glass.GlassDefaults
import org.skepsun.kototoro.core.ui.glass.GlassSurface
import org.skepsun.kototoro.core.ui.theme.LocalInterfaceStyle
import org.skepsun.kototoro.list.ui.compose.smoothBetween

private const val FieldEndInset = 16f

/** Lets the search bar push this content, which ends [contentEnd] dp into the dock, out over the start edge. */
internal fun Modifier.pushedByChapterSearch(motion: ChapterSearchMotion, contentEnd: () -> Float): Modifier =
    layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        layout(placeable.width, placeable.height) {
            // Out of view it must not take taps or screen reader focus either.
            if (!motion.isCovering) {
                placeable.placeWithLayer(0, 0) {
                    if (motion.isActive) {
                        val end = contentEnd() - motion.frame.size.margin
                        val push = motion.frame.push(end)
                        translationX = push.dp.toPx() * if (layoutDirection == LayoutDirection.Rtl) -1f else 1f
                        alpha = 1f - (-push / end.coerceAtLeast(1f)).smoothBetween(.45f, 1f)
                    }
                }
            }
        }
    }

/** Hides the resting tools pill without dropping it while the search bar stands in for it. */
internal fun Modifier.replacedByChapterSearch(motion: ChapterSearchMotion): Modifier =
    layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        layout(placeable.width, placeable.height) {
            if (!motion.isActive) placeable.place(0, 0)
        }
    }

/**
 * The chapter search bar that grows out of the tools pill.
 *
 * Tools of [ChapterSearchSize.Bare] have no surface of their own: there the bar's surface fades in as it
 * leaves and fades out as it returns.
 */
@Composable
internal fun ChapterSearchDock(
    motion: ChapterSearchMotion,
    isOpen: Boolean,
    query: String,
    handlesBack: Boolean,
    onQueryChange: (String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    options: @Composable () -> Unit,
) {
    BackHandler(enabled = handlesBack && isOpen, onBack = onClose)
    if (!motion.isActive) return
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(motion.isFocusPending) {
        if (motion.isFocusPending) {
            focusRequester.requestFocus()
            keyboard?.show()
            motion.onFocused()
        }
    }
    LaunchedEffect(isOpen) {
        if (!isOpen) {
            keyboard?.hide()
            focusManager.clearFocus()
        }
    }
    val isDetached by remember(motion) { derivedStateOf { motion.frame.detached } }
    val width by remember(motion) { derivedStateOf { motion.frame.width } }
    val size by remember(motion) { derivedStateOf { motion.frame.size } }
    val fieldStart = size.toolsInset + SearchDockButtonSize
    val fieldWidth = width - 2 * size.openInset - fieldStart - FieldEndInset
    Box(
        modifier = modifier.fillMaxWidth().padding(horizontal = size.margin.dp).height(size.height.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        ChapterSearchSurface(
            motion = motion,
            modifier = Modifier.fillMaxSize().graphicsLayer {
                if (size == ChapterSearchSize.Bare) {
                    val frame = motion.frame
                    val moved = 1f - frame.barStart / (frame.width - frame.size.toolsWidth)
                    alpha = if (frame.detached) 1f else moved.smoothBetween(0f, .16f)
                }
            },
        )
        // The icons keep the boxes and insets of the tools pill, so that they stay put when it takes over again.
        Box(
            modifier = Modifier
                .offset { IntOffset((motion.frame.barStart + size.toolsInset).dp.roundToPx(), 0) }
                .size(SearchDockButtonSize.dp),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Default.Search,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface,
            )
        }
        val label = stringResource(R.string.search_chapters)
        BasicTextField(
            value = query,
            onValueChange = onQueryChange,
            enabled = isOpen,
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
            modifier = Modifier
                .offset { IntOffset((motion.frame.barStart + fieldStart).dp.roundToPx(), 0) }
                .width(fieldWidth.coerceAtLeast(1f).dp)
                .graphicsLayer { alpha = motion.frame.fieldAlpha }
                .focusRequester(focusRequester)
                .semantics { contentDescription = label },
            decorationBox = { field ->
                Box(Modifier.height(size.height.dp), contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                    field()
                }
            },
        )
        if (isDetached) {
            IconButton(
                onClick = onClose,
                enabled = isOpen,
                modifier = Modifier
                    .offset {
                        val inset = (size.height - SearchDockButtonSize) / 2f
                        IntOffset((motion.frame.closeStart + inset).dp.roundToPx(), 0)
                    }
                    .size(SearchDockButtonSize.dp)
                    .graphicsLayer {
                        val shown = motion.frame.closeAlpha
                        alpha = shown
                        scaleX = .5f + .5f * shown
                        scaleY = scaleX
                        rotationZ = -90f * (1f - shown)
                    },
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = stringResource(R.string.close),
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
        Box(Modifier.align(Alignment.CenterEnd).padding(end = size.toolsInset.dp)) { options() }
    }
}

/** The dock's own surface for all parts of the search bar. It follows the liquid between them. */
@Composable
private fun ChapterSearchSurface(motion: ChapterSearchMotion, modifier: Modifier) {
    val shape = motion.frame.shape
    if (LocalInterfaceStyle.current == InterfaceStyle.IOS) {
        GlassSurface(
            modifier = modifier,
            style = GlassDefaults.bottomBarChromeStyle(),
            shape = shape,
            componentRole = GlassComponentRole.BottomBar,
            pressFeedbackEnabled = false,
        ) {}
    } else {
        Surface(
            modifier = modifier,
            shape = shape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurface,
            shadowElevation = 6.dp,
        ) {}
    }
}
