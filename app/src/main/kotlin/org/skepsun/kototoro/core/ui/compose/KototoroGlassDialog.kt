package org.skepsun.kototoro.core.ui.compose

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.CachedGlassShape
import com.kyant.shapes.RoundedRectangle
import org.skepsun.kototoro.core.ui.glass.GlassComponentRole
import org.skepsun.kototoro.core.ui.glass.GlassDefaults
import org.skepsun.kototoro.core.ui.glass.GlassSurface

/**
 * What is drawn behind the activity's compose modal layer, captured by `BaseComposeActivity` while a modal is shown
 * and only in the iOS interface style. Null otherwise, which makes [KototoroGlassDialog] a plain Material panel.
 *
 * This is deliberately not [LocalLiquidGlassBackdrop]: modals such as `ModalBottomSheet` content live in their own
 * window, where that backdrop is not valid, and they rely on it being absent.
 */
val LocalComposeModalBackdrop = staticCompositionLocalOf<Backdrop?> { null }

/**
 * A dialog drawn in the activity's own window, so it can sample the screen behind it (iOS style: Backdrop glass;
 * every other style: a stable Material surface, the same fallback [GlassSurface] uses everywhere). Show it from
 * `BaseComposeActivity.showComposeModal`; a platform `AlertDialog` is a separate window and cannot do this.
 */
private val DialogGlassShape = CachedGlassShape(RoundedRectangle(28.dp))

@Composable
fun KototoroGlassDialog(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    BackHandler(onBack = onDismissRequest)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.45f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismissRequest,
            )
            .systemBarsPadding()
            .padding(horizontal = 24.dp, vertical = 24.dp),
        contentAlignment = Alignment.Center,
    ) {
        GlassSurface(
            modifier = modifier
                .widthIn(max = 480.dp)
                .fillMaxWidth()
                // Swallows taps inside the panel so only the scrim dismisses.
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                ),
            shape = DialogGlassShape,
            // Denser than the sheet default: a dialog's text sits over arbitrary page content, so the tint has to hold
            // contrast on its own and the glass only adds depth.
            style = GlassDefaults.prominentStyle().copy(
                containerAlpha = 0.82f,
                minimumContainerAlpha = 0.62f,
            ),
            componentRole = GlassComponentRole.Sheet,
            backdropOverride = LocalComposeModalBackdrop.current,
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(24.dp), content = content)
        }
    }
}
