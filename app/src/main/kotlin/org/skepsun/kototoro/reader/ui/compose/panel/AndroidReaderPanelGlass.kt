package org.skepsun.kototoro.reader.ui.compose.panel

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.BackdropQuality
import com.kyant.backdrop.BottomClippedBackdrop
import org.skepsun.kototoro.core.prefs.InterfaceStyle
import org.skepsun.kototoro.core.ui.adaptive.LocalUiPresentationConfig
import org.skepsun.kototoro.core.ui.compose.LocalLiquidGlassBackdrop
import org.skepsun.kototoro.core.ui.glass.GlassComponentRole
import org.skepsun.kototoro.core.ui.glass.GlassDefaults
import org.skepsun.kototoro.core.ui.glass.GlassSurface
import org.skepsun.kototoro.core.ui.glass.autoCompositingBackdrop
import org.skepsun.kototoro.core.ui.theme.LocalInterfaceStyle
import org.skepsun.kototoro.details.ui.compose.chapterPanelEffectInputScale
import org.skepsun.kototoro.reader.ui.compose.design.ReaderChromeSurfaces
import org.skepsun.kototoro.reader.ui.compose.design.ReaderControlTokens

// The panel host itself is shared in core-ui (`ReaderPanelHost`); Android adds its glass and style decision.

@Composable
internal fun rememberReaderPanelSurfaceMode(eInk: Boolean): ReaderPanelSurfaceMode = readerPanelSurfaceMode(
    isIosStyle = LocalInterfaceStyle.current == InterfaceStyle.IOS,
    eInk = eInk,
    hasBackdrop = LocalLiquidGlassBackdrop.current != null,
    isTv = LocalUiPresentationConfig.current.isTv,
)

/**
 * Passive reader sheets (options / navigation / chapters) sit over the live manga backdrop and host
 * interactive controls inside them; sheet-wide press feedback causes blank-glass touches and child
 * taps to flash the entire panel edge and lens. Individual child controls retain their own feedback.
 */
internal const val READER_PANEL_SHEET_PRESS_FEEDBACK_ENABLED = false

internal fun readerPanelSheetBackdrop(
    base: Backdrop,
    visibleHeightPxProvider: (() -> Float)? = null,
): Backdrop = if (visibleHeightPxProvider != null) {
    object : Backdrop by base, BottomClippedBackdrop {
        override val visibleHeightPx: Float
            get() = visibleHeightPxProvider().coerceAtLeast(0f)
        override val effectInputScale: Float
            get() = chapterPanelEffectInputScale(BackdropQuality.inputScale)
        override val prefersAutoCompositing: Boolean
            get() = true
    }
} else {
    object : Backdrop by base {
        override val effectInputScale: Float
            get() = chapterPanelEffectInputScale(BackdropQuality.inputScale)
        override val prefersAutoCompositing: Boolean
            get() = true
    }
}

/** Android's liquid glass sheet, provided to the shared reader panels by `KototoroTheme`. */
object AndroidReaderPanelGlass : ReaderPanelGlass {
    @Composable
    override fun Sheet(
        shape: Shape,
        visibleHeightPxProvider: (() -> Float)?,
        content: @Composable () -> Unit,
    ) {
        val baseBackdrop = LocalLiquidGlassBackdrop.current
        val sheetBackdrop = remember(baseBackdrop, visibleHeightPxProvider) {
            baseBackdrop?.let { readerPanelSheetBackdrop(it, visibleHeightPxProvider) }
        }
        GlassSurface(
            modifier = Modifier.fillMaxSize(),
            style = GlassDefaults.prominentStyle(),
            shape = shape,
            componentRole = GlassComponentRole.Sheet,
            backdropOverride = sheetBackdrop,
            pressFeedbackEnabled = READER_PANEL_SHEET_PRESS_FEEDBACK_ENABLED,
        ) {
            content()
        }
    }
}

/** Android's glass for the shared reader chrome (top capsules, title chip, floating buttons, progress dock). */
object AndroidReaderChromeSurfaces : ReaderChromeSurfaces {
    @Composable
    override fun Pill(shape: Shape, modifier: Modifier, content: @Composable () -> Unit) {
        val baseBackdrop = LocalLiquidGlassBackdrop.current
        val chromeBackdrop = remember(baseBackdrop) { baseBackdrop?.let(::autoCompositingBackdrop) }
        GlassSurface(
            modifier = modifier,
            shape = shape,
            style = GlassDefaults.topBarChromeStyle().copy(
                containerAlpha = 0.84f,
                shadowElevation = ReaderControlTokens.ChromeShadowElevation,
            ),
            // Reader top control surfaces are floating pill controls (capsules),
            // not edge-to-edge bar panels.
            componentRole = GlassComponentRole.PillControl,
            backdropOverride = chromeBackdrop,
        ) {
            content()
        }
    }

    @Composable
    override fun Dock(shape: Shape, modifier: Modifier, content: @Composable () -> Unit) {
        val baseBackdrop = LocalLiquidGlassBackdrop.current
        val chromeBackdrop = remember(baseBackdrop) { baseBackdrop?.let(::autoCompositingBackdrop) }
        GlassSurface(
            modifier = modifier,
            shape = shape,
            style = GlassDefaults.bottomBarChromeStyle().copy(
                containerAlpha = 0.86f,
                shadowElevation = ReaderControlTokens.ChromeShadowElevation,
            ),
            // Reader bottom docks are compact floating control clusters, not a
            // passive nav bar — pill chrome (hairline + press gloss).
            componentRole = GlassComponentRole.PillControl,
            backdropOverride = chromeBackdrop,
        ) {
            content()
        }
    }
}