package org.skepsun.kototoro.core.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue

/**
 * Keeps local IME selection and composing spans intact while an asynchronous host echoes query
 * updates back into a Compose text field. Programmatic replacements (such as reopening an active
 * library filter or completing a recent query) place the cursor at the end of the text instead of
 * resetting it to index 0.
 */
@Stable
class SearchFieldValueSyncState(initialQuery: String) {
    var value by mutableStateOf(
        TextFieldValue(
            text = initialQuery,
            selection = TextRange(initialQuery.length),
        ),
    )
        private set

    private val pendingEdits = mutableListOf<String>()

    fun onValueChange(
        newValue: TextFieldValue,
        onQueryChange: (String) -> Unit,
    ) {
        val textChanged = newValue.text != value.text
        value = newValue
        if (textChanged) {
            pendingEdits.add(newValue.text)
            onQueryChange(newValue.text)
        }
    }

    fun clear(onQueryChange: (String) -> Unit) {
        if (value.text.isEmpty() && value.selection == TextRange.Zero) {
            return
        }
        value = TextFieldValue(text = "", selection = TextRange.Zero)
        pendingEdits.add("")
        onQueryChange("")
    }

    fun syncExternalQuery(query: String) {
        val echoedIndex = pendingEdits.lastIndexOf(query)
        when {
            query == value.text -> pendingEdits.clear()
            echoedIndex >= 0 -> repeat(echoedIndex + 1) { pendingEdits.removeAt(0) }
            else -> {
                value = TextFieldValue(
                    text = query,
                    selection = TextRange(query.length),
                )
                pendingEdits.clear()
            }
        }
    }
}

@Composable
fun rememberSyncedSearchFieldValue(query: String): SearchFieldValueSyncState {
    val state = remember { SearchFieldValueSyncState(query) }
    LaunchedEffect(query) {
        state.syncExternalQuery(query)
    }
    return state
}
