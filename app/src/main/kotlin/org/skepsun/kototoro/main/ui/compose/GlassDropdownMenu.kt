package org.skepsun.kototoro.main.ui.compose

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import org.skepsun.kototoro.core.ui.glass.LocalGlassPrefs
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.zIndex
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.material3.MaterialTheme
import kotlin.math.roundToInt
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.CachedGlassShape
import org.skepsun.kototoro.core.ui.glass.dismissOnGlassCornerTap
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.shapes.RoundedRectangle
import org.skepsun.kototoro.core.ui.adaptive.LocalUiPresentationConfig
import org.skepsun.kototoro.core.ui.adaptive.tvFocusable
import org.skepsun.kototoro.core.ui.adaptive.tvTakeFocusWhenEmpty
import org.skepsun.kototoro.core.ui.glass.GlassDefaults
import org.skepsun.kototoro.core.ui.glass.GlassComponentRole
import org.skepsun.kototoro.core.ui.glass.GlassStyle
import org.skepsun.kototoro.core.ui.glass.GlassSurface
import org.skepsun.kototoro.core.ui.glass.autoCompositingBackdrop
import org.skepsun.kototoro.core.ui.compose.LocalLiquidGlassBackdrop
import org.skepsun.kototoro.core.ui.compose.currentAnimatorScale
import org.skepsun.kototoro.core.ui.menu.MorphingAnchorAlignment
import org.skepsun.kototoro.core.ui.menu.MorphingAnchorMenuStyle
import org.skepsun.kototoro.core.ui.menu.MorphingAnchorMenuSurface

@Stable
internal class RootGlassMenuHost {
    var request by mutableStateOf<RootGlassMenuRequest?>(null)

    /** True while an in-place morphing menu belonging to [groupKey] is expanding, open, or retracting. */
    fun isMorphActiveForGroup(groupKey: Any): Boolean {
        val current = request ?: return false
        return current.morph?.groupKey == groupKey
    }

    /**
     * Requests dismissal of [requestId]. Morphing menus stay mounted with `expanded = false` so
     * they can spring cleanly back into their anchor pill before [finishMorphExit] clears the host;
     * legacy glass menus clear immediately.
     */
    fun dismissRequest(requestId: Any) {
        val current = request ?: return
        if (current.id != requestId) return
        if (current.morph != null) {
            if (current.expanded) {
                request = current.copy(expanded = false)
            }
        } else {
            request = null
        }
    }

    /** Unmounts a retracting morphing menu once its close spring reaches the anchor pill. */
    fun finishMorphExit(requestId: Any) {
        val current = request ?: return
        if (current.id == requestId && !current.expanded) {
            request = null
        }
    }
}

/** Configuration for a same-window, zero-blur, in-place container-morphing root menu (Kototoro Pure). */
data class RootMorphMenuSpec(
    val alignment: MorphingAnchorAlignment,
    val groupKey: Any,
    val style: MorphingAnchorMenuStyle = MorphingAnchorMenuStyle(),
    val anchorContent: (@Composable (progressProvider: () -> Float) -> Unit)? = null,
)

internal val LocalRootGlassMenuHost = staticCompositionLocalOf<RootGlassMenuHost?> { null }

// A menu floats over arbitrary page content. A thin plate with a light blur leaves the text and
// buttons behind it legible between the menu's own rows, so the defaults stay on the dense side.
private const val DefaultMenuSurfaceAlpha = 0.62f
private val DefaultMenuBlurRadius = 16.dp
private val DefaultMenuGlassShape = CachedGlassShape(RoundedRectangle(20.dp))

internal fun menuPanelBackdrop(base: Backdrop): Backdrop = autoCompositingBackdrop(base)

/** Shared frosted glass plate parameters used by full-control filter panels (Favourites & Search). */
internal val FilterPanelGlassBlurRadius = DefaultMenuBlurRadius
internal const val FilterPanelGlassBaseAlpha = 0.48f
internal const val FilterPanelGlassSurfaceAlpha = 0.72f

internal data class RootGlassMenuRequest(
    val id: Any,
    val backdrop: Backdrop?,
    val anchorBounds: Rect,
    val shape: Shape,
    val openAboveAnchor: Boolean,
    val scrollState: androidx.compose.foundation.ScrollState,
    val onDismissRequest: () -> Unit,
    val content: @Composable ColumnScope.() -> Unit,
    val expanded: Boolean = true,
    val morph: RootMorphMenuSpec? = null,
    // When true, the dismiss layer carves a hole over the anchor so a tap
    // there falls through to the toggle button (keeping its press gloss).
    // Defaults to false: the menu dismisses on any outside tap, as before.
    val anchorTapThrough: Boolean = false,
    // Opacity of the glass tint and blur behind the content. Short menus keep the light defaults; a
    // panel full of controls (the favourites filter) needs a denser plate to stay readable.
    val surfaceAlpha: Float = DefaultMenuSurfaceAlpha,
    val blurRadius: Dp = DefaultMenuBlurRadius,
    // The button that opened the menu. The root overlay is an in-window sibling of its anchor, so
    // when it disappears nothing hands the focus back and the ring falls to the first focusable of
    // the screen (the navigation rail) - on a remote that means losing your place in the top bar.
    // Anchors that care pass their requester and get the ring back when the menu closes.
    val anchorFocusRequester: FocusRequester? = null,
    val openBesideAnchor: Boolean = false,
)

@Composable
internal fun RootGlassMenuOverlay(
    host: RootGlassMenuHost,
    modifier: Modifier = Modifier,
) {
    val request = host.request ?: return
    val morphSpec = request.morph
    if (morphSpec != null) {
        RootMorphingMenuOverlay(
            host = host,
            request = request,
            morphSpec = morphSpec,
            modifier = modifier,
        )
        return
    }
    val backdrop = request.backdrop ?: return
    val prefs = LocalGlassPrefs.current
    val useBlur = prefs?.isGlassEffectEnabled != false && prefs?.isReducedVisualEffectsEnabled != true
    val dismissClick: () -> Unit = {
        host.request = null
        request.onDismissRequest()
    }
    BackHandler(onBack = dismissClick)
    val surfaceColor = MaterialTheme.colorScheme.surfaceContainer
    val density = LocalDensity.current
    val menuGapPx = with(density) { 4.dp.roundToPx() }
    var measuredMenuWidthPx by remember(request.id) { mutableStateOf(0) }
    var measuredMenuHeightPx by remember(request.id) { mutableStateOf(0) }
    val isTvPresentation = LocalUiPresentationConfig.current.isTv
    val latestDismissClick by rememberUpdatedState(dismissClick)
    // `clickable` makes its node focusable. On TV that turns the full-screen scrim into the first
    // D-pad stop of the overlay: the ring lands on nothing visible and OK dismisses the menu instead
    // of choosing an item, while the menu itself is never reachable. TVs have no finger, so the
    // scrim only listens for taps there.
    val scrimModifier = if (isTvPresentation) {
        Modifier.pointerInput(Unit) {
            detectTapGestures(onTap = { latestDismissClick() })
        }
    } else {
        Modifier.clickable(interactionSource = null, indication = null, onClick = dismissClick)
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .zIndex(100f),
    ) {
        val menuOffset = calculateRootGlassMenuOffset(
            rootSize = IntSize(
                width = with(density) { maxWidth.roundToPx() },
                height = with(density) { maxHeight.roundToPx() },
            ),
            menuSize = IntSize(measuredMenuWidthPx, measuredMenuHeightPx),
            anchorBounds = request.anchorBounds,
            gapPx = menuGapPx,
            openAboveAnchor = request.openAboveAnchor,
            openBesideAnchor = request.openBesideAnchor,
            rtl = LocalLayoutDirection.current == LayoutDirection.Rtl,
            edgeInsetPx = if (isTvPresentation) {
                with(density) { TV_MENU_EDGE_INSET_DP.dp.roundToPx() }
            } else {
                0
            },
        )
        // Dismiss layer. Most menus use one full-screen surface that dismisses
        // on any outside tap. With anchorTapThrough we instead carve a "hole"
        // over the anchor button so a tap there falls through to the toggle
        // pill below — keeping its press gloss while closing the menu (the
        // button's onClick toggles the menu shut).
        if (request.anchorTapThrough) {
            val rootSizePx = IntSize(
                width = with(density) { maxWidth.roundToPx() },
                height = with(density) { maxHeight.roundToPx() },
            )
            val anchor = request.anchorBounds
            val hitSlackPx = with(density) { 6.dp.roundToPx() }
            val holeLeft = (anchor.left - hitSlackPx).roundToInt().coerceIn(0, rootSizePx.width)
            val holeTop = (anchor.top - hitSlackPx).roundToInt().coerceIn(0, rootSizePx.height)
            val holeRight = (anchor.right + hitSlackPx).roundToInt().coerceIn(holeLeft, rootSizePx.width)
            val holeBottom = (anchor.bottom + hitSlackPx).roundToInt().coerceIn(holeTop, rootSizePx.height)

            @Composable
            fun DismissStrip(x: Int, y: Int, w: Int, h: Int) {
                if (w > 0 && h > 0) {
                    Box(
                        modifier = Modifier
                            .align(AbsoluteAlignment.TopLeft).absoluteOffset { IntOffset(x, y) }
                            .width(with(density) { w.toDp() })
                            .height(with(density) { h.toDp() })
                            .then(scrimModifier),
                    )
                }
            }

            // Top / bottom / left / right bands that dismiss, excluding the anchor hole.
            DismissStrip(0, 0, rootSizePx.width, holeTop)
            DismissStrip(0, holeBottom, rootSizePx.width, rootSizePx.height - holeBottom)
            DismissStrip(0, holeTop, holeLeft, holeBottom - holeTop)
            DismissStrip(holeRight, holeTop, rootSizePx.width - holeRight, holeBottom - holeTop)
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(scrimModifier),
            )
        }
        val menuBackdrop = remember(backdrop) { menuPanelBackdrop(backdrop) }
        val borderColor = Color.White.copy(alpha = 0.22f)
        val basePlateColor = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = FilterPanelGlassBaseAlpha)
        Box(
            modifier = Modifier
                .align(AbsoluteAlignment.TopLeft)
                .absoluteOffset { menuOffset }
                .alpha(if (measuredMenuWidthPx > 0 && measuredMenuHeightPx > 0) 1f else 0f)
                // The menu is composed after the key press that opened it, so a single request
                // misses it; this keeps asking until the first item holds the focus, and starts
                // over for the next menu. Without it the remote keeps driving the screen behind
                // the overlay and the items never get a ring.
                .then(if (isTvPresentation) Modifier.tvTakeFocusWhenEmpty(request.id) else Modifier)
                .widthIn(max = maxWidth)
                .wrapContentWidth()
                .heightIn(max = maxHeight * 0.65f)
                .zIndex(1f)
                .onGloballyPositioned {
                    measuredMenuWidthPx = it.size.width
                    measuredMenuHeightPx = it.size.height
                }
                .then(
                    if (useBlur && request.shape is CachedGlassShape) {
                        Modifier.dismissOnGlassCornerTap(request.shape, dismissClick)
                    } else Modifier,
                )
                .then(
                    if (!useBlur) {
                        Modifier
                            .background(basePlateColor, request.shape)
                            .background(surfaceColor, request.shape)
                            .border(1.dp, borderColor, request.shape)
                    } else {
                        Modifier
                            .drawBackdrop(
                                backdrop = menuBackdrop,
                                shape = { request.shape },
                                effects = {
                                    vibrancy()
                                    blur(request.blurRadius.toPx())
                                },
                                // Menus are passive floating containers (not a press target
                                // themselves); like sheets they render without any highlight.
                                highlight = null,
                                onDrawBehind = {
                                    drawRect(basePlateColor)
                                },
                                onDrawSurface = {
                                    drawRect(surfaceColor.copy(alpha = request.surfaceAlpha))
                                },
                            )
                            .then(
                                if (request.shape is CachedGlassShape) {
                                    request.shape.foreground(borderColor)
                                } else {
                                    Modifier.border(1.dp, borderColor, request.shape)
                                },
                            )
                    },
                ),
        ) {
            CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
                CompactMenuContent(request.scrollState, request.content)
            }
        }
        // Declared last so it is disposed after the menu itself: the menu's own take-focus effect is
        // cancelled by then and cannot steal the ring back. On TV this is the only thing that puts
        // the focus where the user left it; off TV the popup window handles it and this is a no-op.
        if (isTvPresentation) {
            val anchorFocusRequester = request.anchorFocusRequester
            DisposableEffect(request.id) {
                onDispose {
                    // Only when the menu is really gone: a submenu that swaps the request for another
                    // one must not pull the ring back to the anchor it is opening from.
                    if (anchorFocusRequester != null && host.request == null) {
                        runCatching { anchorFocusRequester.requestFocus() }
                    }
                }
            }
        }
    }
}

internal fun calculateRootGlassMenuOffset(
    rootSize: IntSize,
    menuSize: IntSize,
    anchorBounds: Rect,
    gapPx: Int,
    openAboveAnchor: Boolean,
    edgeInsetPx: Int = 0,
    openBesideAnchor: Boolean = false,
    rtl: Boolean = false,
): IntOffset {
    // A television cuts roughly 5% off each edge as overscan, so a menu pinned to x = 0 or to the
    // right edge loses its plate border and the end of its labels. Keep the whole panel between the
    // insets instead; off TV the inset is zero and this is the old clamp.
    val maxX = (rootSize.width - menuSize.width - edgeInsetPx).coerceAtLeast(0)
    val minX = edgeInsetPx.coerceAtMost(maxX)
    val x = when {
        !openBesideAnchor && rtl -> anchorBounds.left.toInt()
        !openBesideAnchor -> anchorBounds.right.toInt() - menuSize.width
        anchorBounds.center.x < rootSize.width / 2 -> anchorBounds.right.toInt() + gapPx
        else -> anchorBounds.left.toInt() - menuSize.width - gapPx
    }.coerceIn(minX, maxX)
    val preferredY = when {
        openBesideAnchor -> anchorBounds.center.y.toInt() - menuSize.height / 2
        openAboveAnchor -> anchorBounds.top.toInt() - menuSize.height - gapPx
        else -> anchorBounds.bottom.toInt() + gapPx
    }
    val maxY = (rootSize.height - menuSize.height - edgeInsetPx).coerceAtLeast(0)
    val minY = edgeInsetPx.coerceAtMost(maxY)
    val y = preferredY.coerceIn(minY, maxY)
    return IntOffset(x, y)
}

/**
 * [anchorBounds] only matters while [expanded]. Pass null otherwise: reading a position that `onGloballyPositioned`
 * updates makes the caller run again on every frame in which the button moves, such as while a page scrolls.
 */
@Composable
fun GlassDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    offset: DpOffset = DpOffset(0.dp, 0.dp),
    alignToAnchorEnd: Boolean = false,
    useRootOverlay: Boolean = false,
    anchorTapThrough: Boolean = false,
    anchorBounds: Rect? = null,
    openAboveAnchor: Boolean = false,
    shape: Shape = DefaultMenuGlassShape,
    style: GlassStyle = GlassDefaults.prominentStyle(),
    anchorFocusRequester: FocusRequester? = null,
    surfaceAlpha: Float = DefaultMenuSurfaceAlpha,
    blurRadius: Dp = DefaultMenuBlurRadius,
    openBesideAnchor: Boolean = false,
    morphSpec: RootMorphMenuSpec? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scrollState = rememberScrollState()
    val configuration = LocalConfiguration.current
    val maxMenuHeight = remember(configuration.screenHeightDp) {
        (configuration.screenHeightDp.dp * 0.65f).coerceAtLeast(320.dp)
    }
    val rootHost = LocalRootGlassMenuHost.current
    val backdrop = LocalLiquidGlassBackdrop.current
    val requestId = remember { Any() }
    val isMorphRootCapable = useRootOverlay &&
        morphSpec != null &&
        anchorBounds != null &&
        rootHost != null
    val useMorphRootMenu = isMorphRootCapable && expanded
    val useLegacyRootMenu = useRootOverlay &&
        morphSpec == null &&
        expanded &&
        anchorBounds != null &&
        rootHost != null &&
        backdrop != null

    DisposableEffect(useRootOverlay, rootHost, requestId) {
        onDispose {
            if (rootHost?.request?.id == requestId) {
                rootHost.request = null
            }
        }
    }
    // A state-only close (menu item tap, toggle-button tap) flips `expanded`
    // off but does not itself clear the host request. For morphing menus,
    // `dismissRequest` flips `expanded = false` so the overlay plays its
    // retract spring before unmounting; for legacy menus, it clears immediately.
    // Guarded by id so we never clobber a newer menu's request (e.g. a submenu
    // that replaces the overflow menu in the same click handler).
    LaunchedEffect(expanded, isMorphRootCapable, useLegacyRootMenu, requestId) {
        if (isMorphRootCapable) {
            if (!expanded) {
                rootHost?.dismissRequest(requestId)
            }
        } else if (!useLegacyRootMenu && rootHost?.request?.id == requestId) {
            rootHost.request = null
        }
    }
    if (isMorphRootCapable) {
        if (useMorphRootMenu) {
            SideEffect {
                rootHost.request = RootGlassMenuRequest(
                    id = requestId,
                    backdrop = null,
                    anchorBounds = anchorBounds,
                    shape = shape,
                    openAboveAnchor = openAboveAnchor,
                    openBesideAnchor = openBesideAnchor,
                    scrollState = scrollState,
                    onDismissRequest = onDismissRequest,
                    content = content,
                    expanded = true,
                    morph = morphSpec,
                    anchorTapThrough = false,
                    anchorFocusRequester = anchorFocusRequester,
                    surfaceAlpha = surfaceAlpha,
                    blurRadius = blurRadius,
                )
            }
        }
    } else if (useLegacyRootMenu) {
        SideEffect {
            rootHost.request = RootGlassMenuRequest(
                id = requestId,
                backdrop = backdrop,
                anchorBounds = anchorBounds,
                shape = shape,
                openAboveAnchor = openAboveAnchor,
                openBesideAnchor = openBesideAnchor,
                scrollState = scrollState,
                onDismissRequest = onDismissRequest,
                content = content,
                expanded = true,
                morph = null,
                anchorTapThrough = anchorTapThrough,
                anchorFocusRequester = anchorFocusRequester,
                surfaceAlpha = surfaceAlpha,
                blurRadius = blurRadius,
            )
        }
    } else {
        // A popup window is clamped to the screen, so a menu anchored near the right edge ends up
        // glued to it — and a television eats roughly 5% of each edge as overscan, which would clip
        // the plate and its labels. Nudging the window inwards keeps the whole menu inside the
        // safe area; menus anchored mid-screen just move a little, which is invisible.
        val tvOffset = if (LocalUiPresentationConfig.current.isTv) {
            DpOffset(offset.x - TV_MENU_EDGE_INSET_DP.dp, offset.y)
        } else {
            offset
        }
        DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        offset = if (alignToAnchorEnd) {
            tvOffset
        } else {
            tvOffset
        },
        shape = shape,
        containerColor = Color.Transparent,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        border = null,
        ) {
        val menuModifier = Modifier
            .heightIn(max = maxMenuHeight)
            .wrapContentWidth()
            .wrapContentWidth()
        GlassSurface(
            modifier = menuModifier,
            shape = shape,
            style = style,
            // DropdownMenu is rendered in a separate Popup window. A layer backdrop
            // from the main window would be sampled with the wrong coordinate origin.
            dialogSurface = true,
            componentRole = GlassComponentRole.Menu,
        ) {
            CompactMenuContent(scrollState, content)
        }
        }
    }
}

@Composable
private fun RootMorphingMenuOverlay(
    host: RootGlassMenuHost,
    request: RootGlassMenuRequest,
    morphSpec: RootMorphMenuSpec,
    modifier: Modifier = Modifier,
) {
    val prefs = LocalGlassPrefs.current
    val reducedMotion = (prefs?.isReducedVisualEffectsEnabled == true) || currentAnimatorScale() == 0f
    val isTvPresentation = LocalUiPresentationConfig.current.isTv
    var overlayOriginInRoot by remember { mutableStateOf(Offset.Zero) }
    val dismissClick: () -> Unit = {
        host.dismissRequest(request.id)
        request.onDismissRequest()
    }
    val latestDismissClick by rememberUpdatedState(dismissClick)

    BackHandler(enabled = request.expanded, onBack = dismissClick)

    val scrimModifier = if (!request.expanded) {
        Modifier
    } else if (isTvPresentation) {
        Modifier.pointerInput(Unit) {
            detectTapGestures(onTap = { latestDismissClick() })
        }
    } else {
        Modifier.clickable(
            interactionSource = null,
            indication = null,
            onClick = dismissClick,
        )
    }

    val localAnchorBounds = request.anchorBounds.translate(
        translateX = -overlayOriginInRoot.x,
        translateY = -overlayOriginInRoot.y,
    )
    val effectiveStyle = if (isTvPresentation) {
        morphSpec.style.copy(
            edgeInset = maxOf(morphSpec.style.edgeInset, TV_MENU_EDGE_INSET_DP.dp),
        )
    } else {
        morphSpec.style
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .zIndex(100f)
            .onGloballyPositioned { coords ->
                overlayOriginInRoot = coords.boundsInRoot().topLeft
            },
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(scrimModifier),
        )
        MorphingAnchorMenuSurface(
            expanded = request.expanded,
            anchorBounds = localAnchorBounds,
            alignment = morphSpec.alignment,
            onExitFinished = { host.finishMorphExit(request.id) },
            groupKey = morphSpec.groupKey,
            reducedMotion = reducedMotion,
            openAboveAnchor = request.openAboveAnchor,
            style = effectiveStyle,
            startContainerColor = MaterialTheme.colorScheme.surfaceContainer,
            endContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            borderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.24f),
            contentModifier = if (isTvPresentation && request.expanded) {
                Modifier.tvTakeFocusWhenEmpty(request.id)
            } else {
                Modifier
            },
            anchorContent = morphSpec.anchorContent,
            modifier = Modifier.zIndex(1f),
        ) {
            CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
                CompactMenuContent(request.scrollState, request.content)
            }
        }
        if (isTvPresentation) {
            val anchorFocusRequester = request.anchorFocusRequester
            DisposableEffect(request.id) {
                onDispose {
                    if (anchorFocusRequester != null && host.request == null) {
                        runCatching { anchorFocusRequester.requestFocus() }
                    }
                }
            }
        }
    }
}

@Composable
private fun CompactMenuContent(
    scrollState: androidx.compose.foundation.ScrollState,
    content: @Composable ColumnScope.() -> Unit,
) {
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 48.dp) {
        Column(
            modifier = Modifier
                .width(IntrinsicSize.Max)
                .verticalScroll(scrollState)
                .padding(vertical = 4.dp),
            content = content,
        )
    }
}

/** Keeps the visible plate out of a television's overscan band. */
private const val TV_MENU_EDGE_INSET_DP = 24
