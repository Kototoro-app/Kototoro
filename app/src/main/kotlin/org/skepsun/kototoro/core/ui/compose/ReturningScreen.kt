package org.skepsun.kototoro.core.ui.compose

import androidx.compose.animation.EnterExitState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import org.skepsun.kototoro.core.ui.adaptive.LocalUiPresentationConfig
import kotlin.math.roundToInt

/**
 * How long the page that this screen had opened takes to leave from in front of it, before the system's animation
 * scale. Zero when no such page leaves, or when the two move side by side.
 */
internal val LocalReturnCoverMillis = staticCompositionLocalOf { 0 }

/**
 * How long a page that leaves still covers this screen. Parts that join while it does go unnoticed.
 *
 * Zero when nothing covers the screen, and on a TV, where the focus has to find its place in the first frame.
 */
@Composable
internal fun returnCoverMillis(): Int {
    val transition = LocalNavAnimatedVisibilityScope.current?.transition ?: return 0
    val millis = (LocalReturnCoverMillis.current * currentAnimatorScale()).roundToInt()
    val isEntering = Snapshot.withoutReadObservation { transition.currentState == EnterExitState.PreEnter }
    return if (isEntering && !LocalUiPresentationConfig.current.isTv) millis else 0
}

/**
 * Leaves [content] out of the first frame of a screen that comes back from behind a page.
 *
 * A covered screen is taken down, so going back has to build it again. This gives [content] a frame of its own,
 * instead of adding it to the work that the rest of the screen, or the change of the screen itself, brings with it.
 */
@Composable
internal fun NextFrameOnReturn(content: @Composable () -> Unit) {
    val isCovered = returnCoverMillis() > 0
    var isDue by remember { mutableStateOf(!isCovered) }
    if (isDue) {
        content()
    } else {
        // Set inside the frame. After it, the content would have to wait for yet another one.
        LaunchedEffect(Unit) { withFrameNanos { isDue = true } }
    }
}
