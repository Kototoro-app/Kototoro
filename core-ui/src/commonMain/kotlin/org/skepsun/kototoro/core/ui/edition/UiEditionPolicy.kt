package org.skepsun.kototoro.core.ui.edition

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Shared edition-level UI capabilities consumed by both Android and desktop Compose screens.
 *
 * Standard edition keeps the full multi-media Kototoro experience; Pure edition narrows the product
 * to a manga-only, native Material 3 Expressive 1.5 + MaterialKolor HCT Monet experience.
 */
@Immutable
data class UiEditionPolicy(
    val isPureEdition: Boolean,
    val mangaOnly: Boolean,
    val useFixedMd3Expressive: Boolean,
    val disableLiquidGlassBackdrop: Boolean,
    val useMaterialKolorMonet: Boolean,
    val useCoverAdaptiveAccent: Boolean,
    val useFourTabWithDetachedSearch: Boolean,
    val useSplitButtonContinueBar: Boolean,
    val useConnectedButtonGroups: Boolean,
    val useExpressiveMaterialShapes: Boolean,
    val hideSpaces: Boolean,
    val hideAiAndCommunity: Boolean,
    val simplifiedSinglePageSettings: Boolean,
    val simplifiedFourControlReader: Boolean,
) {
    companion object {
        val Standard = UiEditionPolicy(
            isPureEdition = false,
            mangaOnly = false,
            useFixedMd3Expressive = false,
            disableLiquidGlassBackdrop = false,
            useMaterialKolorMonet = false,
            useCoverAdaptiveAccent = false,
            useFourTabWithDetachedSearch = false,
            useSplitButtonContinueBar = false,
            useConnectedButtonGroups = false,
            useExpressiveMaterialShapes = false,
            hideSpaces = false,
            hideAiAndCommunity = false,
            simplifiedSinglePageSettings = false,
            simplifiedFourControlReader = false,
        )

        val Pure = UiEditionPolicy(
            isPureEdition = true,
            mangaOnly = true,
            useFixedMd3Expressive = true,
            disableLiquidGlassBackdrop = true,
            useMaterialKolorMonet = true,
            useCoverAdaptiveAccent = true,
            useFourTabWithDetachedSearch = true,
            useSplitButtonContinueBar = true,
            useConnectedButtonGroups = true,
            useExpressiveMaterialShapes = true,
            hideSpaces = true,
            hideAiAndCommunity = true,
            simplifiedSinglePageSettings = true,
            simplifiedFourControlReader = true,
        )
    }
}

/** CompositionLocal providing the active [UiEditionPolicy] across shared Compose trees. */
val LocalUiEditionPolicy = staticCompositionLocalOf { UiEditionPolicy.Standard }
