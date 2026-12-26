package org.skepsun.kototoro.reader.translate.ui

import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.imePadding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.skepsun.kototoro.core.dictionary.GlossarySuggestion
import org.skepsun.kototoro.core.ui.compose.TvModalBottomSheet
import org.skepsun.kototoro.reader.ui.compose.design.currentReaderPanelColors

/** @param onSearchText looks for names in the chapter that is open. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BookGlossarySheet(
    book: GlossaryBook,
    viewModel: BookGlossaryViewModel,
    onSearchText: () -> Unit,
    onRetranslatePage: () -> Unit,
    onRetranslateChapter: () -> Unit,
    onDismiss: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(book) { viewModel.open(book) }
    fun retranslate(action: () -> Unit) {
        viewModel.onRetranslate()
        onDismiss()
        action()
    }
    TvModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = currentReaderPanelColors().container,
    ) {
        BookGlossaryContent(
            state = state,
            actions = object : BookGlossaryActions {
                override fun save(previous: GlossaryTerm?, term: GlossaryTerm) = viewModel.save(previous, term)
                override fun remove(term: GlossaryTerm) = viewModel.remove(term)
                override fun undoRemove() = viewModel.undoRemove()
                override fun setAutomatic(value: Boolean) = viewModel.setAutomatic(value)
                override fun setPresets(value: Boolean) = viewModel.setPresets(value)
                override fun loadTrackerNames() = viewModel.loadTrackerNames()
                override fun searchText() = onSearchText()
                override fun toggle(suggestion: GlossarySuggestion) = viewModel.toggle(suggestion)
                override fun addSelected() = viewModel.addSelected()
                override fun dismissSuggestions() = viewModel.dismissSuggestions()
                override fun retranslatePage() = retranslate(onRetranslatePage)
                override fun retranslateChapter() = retranslate(onRetranslateChapter)
            },
            onDismiss = onDismiss,
            modifier = Modifier.fillMaxHeight(0.9f).imePadding(),
        )
    }
}
