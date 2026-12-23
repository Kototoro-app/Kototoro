package org.skepsun.kototoro.video.ui.compose

import android.content.res.Configuration
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.launch
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.ui.adaptive.tvFocusable
import org.skepsun.kototoro.core.ui.adaptive.tvTakeInitialFocus
import org.skepsun.kototoro.core.ui.buttons.IconButton

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VideoPlayerInfoDialog(
    details: String,
    onDismissRequest: () -> Unit,
) {
    val dialogShape = RoundedCornerShape(18.dp)
    val isTv = isTvPlayerMenu()
    val scrollState = rememberScrollState()
    // The beam search from the close button does not reach the body: the two nodes overlap only in a
    // narrow vertical strip at the card's right edge, so a Down press used to leave the dialog with no
    // focus at all - every following key was swallowed. The two targets are therefore wired to each
    // other explicitly instead of relying on geometry.
    val closeRequester = remember { FocusRequester() }
    val bodyRequester = remember { FocusRequester() }
    val configuration = LocalConfiguration.current
    // The platform's default dialog width is a narrow column on a landscape phone: long URLs wrapped every
    // few words while the card filled the whole screen height. Landscape therefore uses the full Material
    // dialog width and keeps a margin to the window edges; portrait and TV keep the platform width.
    val isPhoneLandscape = !isTv && configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    BasicAlertDialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = !isPhoneLandscape),
        modifier = if (isTv) {
            Modifier
        } else {
            // The player draws under the display cutout. A split-screen or freeform window can also be
            // smaller than the margins, and sizeIn rejects negative sizes.
            Modifier
                .safeDrawingPadding()
                .sizeIn(
                    maxWidth = if (isPhoneLandscape) {
                        (configuration.screenWidthDp - 48).coerceAtLeast(0).dp
                    } else {
                        Dp.Unspecified
                    },
                    maxHeight = (configuration.screenHeightDp - 32).coerceAtLeast(0).dp,
                )
        },
    ) {
        Surface(
            shape = dialogShape,
            color = playerMenuContainerColor(phoneAlpha = 0.86f),
            contentColor = Color.White,
            modifier = Modifier.border(
                width = 1.dp,
                color = Color.White.copy(alpha = 0.16f),
                shape = dialogShape,
            ),
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(if (isPhoneLandscape) 8.dp else 16.dp),
                modifier = Modifier.padding(horizontal = 24.dp, vertical = if (isPhoneLandscape) 16.dp else 24.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    // The body is a scrollable read-only block, so the close button is the target that
                    // must be ringed the moment the dialog opens; the body is one D-pad step further.
                    modifier = Modifier
                        .fillMaxWidth()
                        .tvTakeInitialFocus(),
                ) {
                    Text(
                        text = stringResource(R.string.video_detail),
                        style = MaterialTheme.typography.headlineSmall,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(
                        onClick = onDismissRequest,
                        modifier = Modifier
                            .size(40.dp)
                            .focusRequester(closeRequester)
                            .focusProperties { down = bodyRequester }
                            .tvFocusable(shape = CircleShape, addFocusTarget = false),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = stringResource(R.string.close),
                            tint = Color.White,
                        )
                    }
                }
                SelectionContainer(modifier = Modifier.weight(1f, fill = false)) {
                    Text(
                        text = details,
                        style = MaterialTheme.typography.bodyMedium,
                        fontFamily = FontFamily.Monospace,
                        color = Color.White.copy(alpha = 0.82f),
                        modifier = Modifier
                            .fillMaxWidth()
                            // A 480dp body overflows a 1080p television: the card ran off the bottom edge
                            // and the last statistics were clipped behind the screen border, so the body
                            // has to stay well under half the screen.
                            .heightIn(max = if (isTv) 300.dp else 480.dp)
                            .then(
                                if (isTv) {
                                    Modifier
                                        .focusRequester(bodyRequester)
                                        .focusProperties { up = closeRequester }
                                        .tvScrollableBody(scrollState)
                                } else {
                                    Modifier
                                },
                            )
                            .verticalScroll(scrollState),
                    )
                }
            }
        }
    }
}

/**
 * Makes a read-only scrollable block drivable with a remote.
 *
 * A `verticalScroll` body is a dead focus stop on a television: the D-pad has nothing to move, so the
 * tail of a long details list is unreachable and the user only learns the dialog is scrollable by
 * accident. The block is therefore a focus target of its own, ringed, and up/down scroll it by most of
 * a viewport during the preview pass — at either end the key falls through so focus can leave again.
 */
@Composable
private fun Modifier.tvScrollableBody(scrollState: ScrollState): Modifier {
    val scope = rememberCoroutineScope()
    return this
        .tvFocusable(shape = RoundedCornerShape(12.dp))
        .onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) {
                return@onPreviewKeyEvent false
            }
            // viewportSize is zero until the first layout pass; fall back to a fixed nudge so an
            // early press still moves the text instead of doing nothing.
            val step = when (val viewport = scrollState.viewportSize) {
                0 -> BODY_SCROLL_MIN_STEP
                else -> viewport * BODY_SCROLL_FRACTION
            }
            when {
                event.key == Key.DirectionUp && scrollState.value > 0 -> {
                    scope.launch { scrollState.animateScrollBy(-step) }
                    true
                }

                event.key == Key.DirectionUp -> false

                event.key == Key.DirectionDown -> {
                    // Consumed even at the last line: without a focus target below, an unhandled Down
                    // would drop the focus out of the dialog and the remote would look dead.
                    if (scrollState.value < scrollState.maxValue) {
                        scope.launch { scrollState.animateScrollBy(step) }
                    }
                    true
                }

                else -> false
            }
        }
}

private const val BODY_SCROLL_FRACTION = 0.8f
private const val BODY_SCROLL_MIN_STEP = 480f
