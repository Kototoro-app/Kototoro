package org.skepsun.kototoro.reader.ui

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.ui.adaptive.LocalUiPresentationConfig
import org.skepsun.kototoro.core.ui.adaptive.TvTextButton
import org.skepsun.kototoro.core.ui.adaptive.tvGamepadConfirm

/** The blocking reader error owns a separate modal window; focus its real action, not the page. */
@Composable
internal fun ReaderLoadingErrorDialog(
    message: String,
    resolveActionStringId: Int,
    onDismiss: () -> Unit,
    onResolve: () -> Unit,
) {
    val isTv = LocalUiPresentationConfig.current.isTv
    val initialFocus = remember { FocusRequester() }
    val initialModifier = if (isTv) Modifier.focusRequester(initialFocus) else Modifier
    val canResolve = resolveActionStringId != 0
    LaunchedEffect(isTv, canResolve) {
        if (isTv) {
            // A dialog has its own Compose root, which may attach after this effect starts.
            repeat(20) {
                withFrameNanos { }
                if (runCatching { initialFocus.requestFocus() }.getOrDefault(false)) {
                    return@LaunchedEffect
                }
            }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        text = { Text(message) },
        confirmButton = {
            if (canResolve) {
                TvTextButton(
                    onClick = onResolve,
                    modifier = initialModifier.tvGamepadConfirm(true, onResolve),
                ) {
                    Text(stringResource(resolveActionStringId))
                }
            }
        },
        dismissButton = {
            TvTextButton(
                onClick = onDismiss,
                modifier = (if (canResolve) Modifier else initialModifier).tvGamepadConfirm(true, onDismiss),
            ) {
                Text(stringResource(R.string.close))
            }
        },
    )
}
