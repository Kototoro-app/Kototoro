package org.skepsun.kototoro.core.ui.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.isRenderEffectSupported
import org.skepsun.kototoro.core.ui.glass.LocalGlassPrefs

/**
 * The recorded page behind the main shell's immersive edges. iOS style hands over the liquid-glass route composite;
 * Material records its own layer only while the edge blur is on, so Material glass components never see a backdrop.
 */
internal val LocalImmersiveEdgeBackdrop = staticCompositionLocalOf<Backdrop?> { null }

/** How much of the tint gradient stays once the page under it is blurred; the blur carries the rest of the contrast. */
const val ImmersiveEdgeBlurTintScale = 0.55f

/** The edge blur radius for this device, or 0.dp when it is off or the platform has no RenderEffect (API < 31). */
@Composable
fun immersiveEdgeBlurRadius(): Dp {
    if (!isRenderEffectSupported()) return 0.dp
    return (LocalGlassPrefs.current?.edgeBlurRadiusDp ?: 0).coerceAtLeast(0).dp
}
