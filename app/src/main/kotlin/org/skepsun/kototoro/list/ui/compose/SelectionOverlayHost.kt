package org.skepsun.kototoro.list.ui.compose

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.semantics.clearAndSetSemantics
import org.skepsun.kototoro.core.ui.glass.LocalGlassPrefs
import org.skepsun.kototoro.core.ui.glass.rememberGlassPrefsOrFallback
import org.skepsun.kototoro.main.ui.compose.LocalRootGlassMenuHost
import org.skepsun.kototoro.main.ui.compose.RootGlassMenuHost
import org.skepsun.kototoro.main.ui.compose.RootGlassMenuOverlay

internal class SelectionOverlayState {
    var reviewing by mutableStateOf(false)
    var dragging by mutableStateOf(false)
    var nestedSelections by mutableIntStateOf(0)
        private set

    @Composable
    fun ReportSelection() {
        DisposableEffect(this) {
            nestedSelections++
            onDispose { nestedSelections-- }
        }
    }
}

internal val LocalSelectionOverlay = staticCompositionLocalOf<SelectionOverlayState?> { null }

// A catalogue owns its review inside MainRouteScene. Sharing the parent's reviewing
// flag would hide the review itself from accessibility. Only report its chrome lifetime
// to the shell, including overlapping routes during a navigation transition.
@Composable
internal fun rememberCatalogueOverlay(selecting: Boolean): SelectionOverlayState {
    if (selecting) LocalSelectionOverlay.current?.ReportSelection()
    return remember { SelectionOverlayState() }
}

@Composable
internal fun Modifier.behindSelectionReview(): Modifier =
    if (LocalSelectionOverlay.current?.reviewing == true) {
        clearAndSetSemantics { }.focusProperties { canFocus = false }
    } else this

/** Standalone activities have no main-shell menu layer or preference provider. */
@Composable
internal fun StandaloneSelectionHost(content: @Composable BoxScope.() -> Unit) {
    val menu = remember { RootGlassMenuHost() }
    CompositionLocalProvider(
        LocalGlassPrefs provides rememberGlassPrefsOrFallback(),
        LocalRootGlassMenuHost provides menu,
        LocalSelectionOverlay provides remember { SelectionOverlayState() },
    ) {
        Box(Modifier.fillMaxSize()) {
            content()
            RootGlassMenuOverlay(menu, Modifier.matchParentSize())
        }
    }
}
