package org.skepsun.kototoro.list.ui.compose

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.ui.compose.LocalLiquidGlassBackdrop
import org.skepsun.kototoro.core.ui.compose.performSelectionHapticFeedback
import org.skepsun.kototoro.core.ui.glass.rememberGlassPrefsOrFallback
import org.skepsun.kototoro.main.ui.compose.ContentSelectionTopBarOverrideState
import org.skepsun.kototoro.main.ui.compose.LocalRootGlassMenuHost
import org.skepsun.kototoro.main.ui.compose.RootGlassMenuHost
import org.skepsun.kototoro.main.ui.compose.RootGlassMenuOverlay
import org.skepsun.kototoro.main.ui.compose.TopBarControlSurface

@Composable
internal fun GlassSelectionReview(
    state: ContentSelectionTopBarOverrideState,
    actions: List<SelectionToolbarItem>,
    origin: Offset,
    progress: State<Float>,
    reduced: Boolean,
    onCollapse: () -> Unit,
) {
    val glass = requireNotNull(state.glass)
    // Materialize only while reviewing. Iteration order matches the fan, including a reversed drag.
    val books = remember(glass.ids, glass.cards) { glass.ids.mapNotNull(glass.cards::get) }
    val haptics = LocalHapticFeedback.current
    val label = stringResource(R.string.selection_review_description)
    val count = pluralStringResource(R.plurals.selection_count, state.selectedCount, state.selectedCount)
    val source = LocalLiquidGlassBackdrop.current
    val prefs = rememberGlassPrefsOrFallback()
    val blurPage = source != null && prefs.isGlassEffectEnabled && !prefs.isReducedVisualEffectsEnabled
    val collapseFocus = remember { FocusRequester() }
    val menu = remember { RootGlassMenuHost() }
    val reviewLayer = rememberLayerBackdrop()
    BackHandler(onBack = onCollapse)
    BoxWithConstraints(Modifier.fillMaxSize().zIndex(30f)
        .focusProperties { onExit = { cancelFocusChange() } }.focusGroup()
        .semantics { paneTitle = label; isTraversalGroup = true }
        .pointerInput(Unit) { detectTapGestures { onCollapse() } }) {
        val safe = WindowInsets.safeDrawing.asPaddingValues()
        val short = maxHeight < 460.dp
        val header = if (short) 64.dp else 92.dp
        val top = safe.calculateTopPadding() + header
        val bottom = safe.calculateBottomPadding() + if (short) 78.dp else 104.dp
        // The blur samples only the library. The glass controls sample this second layer, which
        // includes the moving covers. No separate window or recursive backdrop capture is involved.
        Box(Modifier.fillMaxSize().layerBackdrop(reviewLayer)) {
            val shade = Color(0xFF090B11)
            Box(Modifier.fillMaxSize().graphicsLayer {
                alpha = (progress.value * 3.5f).coerceIn(0f, 1f)
            }.background(shade).then(if (blurPage) Modifier.drawBackdrop(
                backdrop = source, shape = { RectangleShape }, effects = { blur(24.dp.toPx()) },
                highlight = null, shadow = null, onDrawSurface = { drawRect(shade.copy(alpha = .60f)) },
            ) else Modifier))
            Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
                SelectionReviewGrid(
                    books = books,
                    keyOf = { it.id },
                    titleOf = { it.title },
                    removeLabel = { stringResource(R.string.selection_deselect, it.title) },
                    onRemove = { id ->
                        haptics.performSelectionHapticFeedback()
                        state.onDeselect(id)
                    },
                    stackCenter = origin,
                    progress = progress,
                    reducedMotion = reduced,
                    contentPadding = PaddingValues(top = top, bottom = bottom),
                ) { SelectionCoverArt(it) }
            }
            val fade = Modifier.graphicsLayer {
                alpha = ((progress.value - .53f) * 3f).coerceIn(0f, 1f)
            }
            // Protect both lines of the heading when a bright cover scrolls under it.
            Box(Modifier.fillMaxWidth().height(top + 18.dp).then(fade).background(Brush.verticalGradient(
                0f to shade, .73f to shade.copy(alpha = .97f), 1f to Color.Transparent,
            )))
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(bottom).then(fade)
                .background(Brush.verticalGradient(listOf(Color.Transparent, shade.copy(alpha = .74f)))))
        }
        CompositionLocalProvider(LocalLiquidGlassBackdrop provides reviewLayer, LocalRootGlassMenuHost provides menu) {
            Row(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(
                WindowInsetsSides.Horizontal + WindowInsetsSides.Top))
                .height(header).padding(horizontal = 20.dp)
                .pointerInput(Unit) { detectTapGestures { } },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f).padding(end = 12.dp).graphicsLayer {
                    val t = ((progress.value - .27f) * 2.5f).coerceIn(0f, 1f)
                    translationY = (1f - t) * 12.dp.toPx()
                    alpha = t
                }) {
                    Text(count, color = Color.White, fontSize = if (short) 20.sp else 26.sp,
                        fontWeight = FontWeight.Bold, letterSpacing = (-.6).sp, maxLines = 1,
                        style = MaterialTheme.typography.headlineSmall,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    if (!short && LocalDensity.current.fontScale < 1.5f) {
                        Text(stringResource(R.string.selection_review_hint), color = Color.White.copy(alpha = .75f),
                            style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                TopBarControlSurface(pressFeedbackEnabled = false, modifier = Modifier.graphicsLayer {
                    scaleX = ((progress.value - .18f) * 2.6f).coerceIn(0f, 1f)
                    scaleY = scaleX
                }) {
                    Box(Modifier.size(48.dp).focusRequester(collapseFocus)
                        .clickable(role = Role.Button, onClick = onCollapse),
                        contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.KeyboardArrowDown, stringResource(R.string.collapse),
                            Modifier.size(28.dp), tint = MaterialTheme.colorScheme.onSurface)
                    }
                }
            }
            LaunchedEffect(collapseFocus) { collapseFocus.requestFocus() }
            GlassSelectionActions(actions, state.selectedCount > 0, !short,
                Modifier.align(Alignment.BottomCenter).navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = if (short) 6.dp else 12.dp)
                    .widthIn(max = 460.dp).fillMaxWidth().graphicsLayer {
                        val t = ((progress.value - .15f) * 2f).coerceIn(0f, 1f)
                        translationY = (1f - t) * (size.height + 72.dp.toPx())
                    }) { action ->
                onCollapse()
                state.onActionClick(action)
            }
            RootGlassMenuOverlay(menu, Modifier.matchParentSize())
        }
    }
}
