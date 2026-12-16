package org.skepsun.kototoro.core.ui.compose

import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf

enum class HeroTransitionPhase {
    Idle,
    EnteringDetails,
    ReturningFromDetails,
}

val LocalHeroTransitionInProgress: ProvidableCompositionLocal<Boolean> =
    staticCompositionLocalOf { false }

val LocalHeroReturnTransitionInProgress: ProvidableCompositionLocal<Boolean> =
    staticCompositionLocalOf { false }

// Phase changes at both ends of navigation. Invalidate only the carousel and
// cover that consume it instead of recomposing every route in the NavDisplay.
val LocalHeroTransitionPhase: ProvidableCompositionLocal<HeroTransitionPhase> =
    compositionLocalOf { HeroTransitionPhase.Idle }
