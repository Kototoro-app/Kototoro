package org.skepsun.kototoro.desktop.app

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import org.skepsun.kototoro.core.ui.glass.*

internal val LocalDesktopBackdrop = staticCompositionLocalOf<Backdrop?> { null }

/** Android's `glass_effect_enabled` master switch: off keeps the flat Material surface under every glass control. */
internal val LocalDesktopGlassEnabled = staticCompositionLocalOf { true }

/** Resolves host style/window availability; both platforms call the Android glass draw implementation in core-ui. */
@Composable
internal fun DesktopControlSurface(modifier: Modifier, shape: Shape,
    role: GlassComponentRole = GlassComponentRole.PillControl, content: @Composable BoxScope.() -> Unit) {
    // The page under a floating bar first (FloatingTopBarScaffold), so the glass refracts what scrolls beneath it.
    val backdrop = org.skepsun.kototoro.core.ui.compose.LocalLiquidGlassBackdrop.current ?: LocalDesktopBackdrop.current
    if (LocalDesktopInterfaceStyle.current == DesktopInterfaceStyle.IOS && backdrop != null && LocalDesktopGlassEnabled.current) {
        SharedLiquidGlassSurface(backdrop, LocalGlassTuning.current ?: emptyGlassTuningState(),
            GlassStyle(.82f, .24f, 0.dp, 4.dp), shape, role, modifier = modifier, content = content)
    } else {
        // Without a backdrop the glass style still falls back to the panel tone it was tuned against; the
        // palette-derived container belongs to the Material branch.
        val flat = if (LocalDesktopInterfaceStyle.current == DesktopInterfaceStyle.IOS) iosGlassPanelColor()
            else MaterialTheme.colorScheme.surfaceContainer
        Surface(modifier, shape = shape, color = flat,
            contentColor = MaterialTheme.colorScheme.onSurface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = .24f))) {
            Box(content = content)
        }
    }
}

/**
 * A control that already sits on a card: its tonal fill would add a third surface tone inside that card, so it keeps
 * only the hairline. Used by the source rail, where the card already separates itself from the page.
 */
@Composable
internal fun DesktopOutlinedControlSurface(modifier: Modifier, shape: Shape,
    content: @Composable BoxScope.() -> Unit) {
    val backdrop = org.skepsun.kototoro.core.ui.compose.LocalLiquidGlassBackdrop.current ?: LocalDesktopBackdrop.current
    if (LocalDesktopInterfaceStyle.current == DesktopInterfaceStyle.IOS && backdrop != null && LocalDesktopGlassEnabled.current) {
        SharedLiquidGlassSurface(backdrop, LocalGlassTuning.current ?: emptyGlassTuningState(),
            GlassStyle(.82f, .24f, 0.dp, 4.dp), shape, GlassComponentRole.PillControl, modifier = modifier, content = content)
    } else {
        Surface(modifier, shape = shape, color = androidx.compose.ui.graphics.Color.Transparent,
            contentColor = MaterialTheme.colorScheme.onSurface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = .38f))) {
            Box(content = content)
        }
    }
}

/**
 * A text button for a floating top bar. In the iOS style it sits on the same glass capsule as the search field and the
 * filter pill beside it (the Material style keeps its outlined button), so the rightmost action no longer reads as a
 * flat button next to glass controls.
 */
@Composable
internal fun DesktopTopBarButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    content: @Composable () -> Unit) {
    val glass = LocalDesktopInterfaceStyle.current == DesktopInterfaceStyle.IOS &&
        (org.skepsun.kototoro.core.ui.compose.LocalLiquidGlassBackdrop.current ?: LocalDesktopBackdrop.current) != null
    if (glass) {
        val height = org.skepsun.kototoro.core.ui.theme.LocalInterfaceStyleTokens.current.topBarButtonSize
        DesktopControlSurface(Modifier.height(height), androidx.compose.foundation.shape.RoundedCornerShape(percent = 50)) {
            androidx.compose.material3.TextButton(onClick, modifier = modifier.height(height), enabled = enabled,
                colors = androidx.compose.material3.ButtonDefaults.textButtonColors(
                    contentColor = MaterialTheme.colorScheme.onSurface)) { content() }
        }
    } else {
        androidx.compose.material3.OutlinedButton(onClick, modifier = modifier, enabled = enabled) { content() }
    }
}

/** An icon button for a floating top bar: a glass circle in the iOS style, the plain icon button otherwise. */
@Composable
internal fun DesktopTopBarIconButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    content: @Composable () -> Unit) {
    val glass = LocalDesktopInterfaceStyle.current == DesktopInterfaceStyle.IOS &&
        (org.skepsun.kototoro.core.ui.compose.LocalLiquidGlassBackdrop.current ?: LocalDesktopBackdrop.current) != null
    if (glass) {
        val size = org.skepsun.kototoro.core.ui.theme.LocalInterfaceStyleTokens.current.topBarButtonSize
        DesktopControlSurface(Modifier.size(size), androidx.compose.foundation.shape.CircleShape) {
            androidx.compose.material3.IconButton(onClick, modifier = modifier.size(size), enabled = enabled) { content() }
        }
    } else {
        androidx.compose.material3.IconButton(onClick, modifier = modifier, enabled = enabled) { content() }
    }
}
