package org.skepsun.kototoro.list.ui.compose

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.util.ext.getDisplayMessage
import org.skepsun.kototoro.core.ui.util.ReversibleHandle
import org.skepsun.kototoro.favourites.domain.FavouriteSelectionChange
import org.skepsun.kototoro.parsers.util.runCatchingCancellable

val LocalSelectionFeedback = staticCompositionLocalOf<SelectionFeedback?> { null }

@Composable
fun rememberSelectionFeedback(): SelectionFeedback {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    return remember(scope, context) { SelectionFeedback(context, scope) }
}

class SelectionFeedback(private val context: Context, private val scope: CoroutineScope) {
    val host = SnackbarHostState()

    fun show(change: FavouriteSelectionChange) =
        report(change.message, change.count, change.undo, change.category)

    fun report(messageId: Int, count: Int, undo: ReversibleHandle? = null, category: String? = null) {
        if (count == 0) return
        scope.launch {
            host.currentSnackbarData?.dismiss()
            val message = context.resources.getQuantityString(messageId, count, count, category)
            val action = undo?.let { context.getString(R.string.undo) }
            val result = host.showSnackbar(message, action, duration = SnackbarDuration.Short)
            if (undo != null && result == SnackbarResult.ActionPerformed) {
                runCatchingCancellable { undo.reverse() }.onFailure {
                    host.showSnackbar(it.getDisplayMessage(context.resources))
                }
            }
        }
    }
}

@Composable
fun BoxScope.SelectionFeedbackHost(
    feedback: SelectionFeedback,
    contentPadding: PaddingValues,
    selecting: Boolean = false,
) {
    val bottom = if (selecting) {
        WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + selectionBottomInset
    } else contentPadding.calculateBottomPadding()
    SnackbarHost(feedback.host, modifier = Modifier.align(Alignment.BottomCenter).behindSelectionReview().widthIn(max = 480.dp)
        .padding(bottom = bottom + 8.dp)) { data ->
        Snackbar(data, shape = RoundedCornerShape(28.dp))
    }
}
