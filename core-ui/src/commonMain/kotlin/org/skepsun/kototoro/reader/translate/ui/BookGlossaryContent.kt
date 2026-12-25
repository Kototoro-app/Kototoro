package org.skepsun.kototoro.reader.translate.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.skepsun.kototoro.core.dictionary.GlossarySuggestion
import org.skepsun.kototoro.core.ui.adaptive.TvTextButton
import org.skepsun.kototoro.core.ui.adaptive.tvChipRing
import org.skepsun.kototoro.core.ui.adaptive.tvFocusable
import org.skepsun.kototoro.core.ui.adaptive.tvIconButtonRing
import org.skepsun.kototoro.core.ui.text.uiString
import org.skepsun.kototoro.reader.ui.compose.design.ReaderOptionDivider
import org.skepsun.kototoro.reader.ui.compose.design.ReaderOptionGroup
import org.skepsun.kototoro.reader.ui.compose.design.ReaderOptionSwitchRow
import org.skepsun.kototoro.reader.ui.compose.design.ReaderPanelIcons
import org.skepsun.kototoro.reader.ui.compose.design.currentReaderPanelColors

@Immutable
data class GlossaryTerm(val original: String, val translation: String)

/** What the glossary page is waiting for. */
enum class GlossaryTask { TRACKER_NAMES, NAMES_IN_TEXT }

/** What the last search for names came to when it offered nothing. */
enum class GlossaryNotice { NOTHING_NEW, FAILED, NO_TEXT }

@Immutable
data class BookGlossaryState(
    val terms: List<GlossaryTerm> = emptyList(),
    val suggestions: List<GlossarySuggestion> = emptyList(),
    /** Whether translations are being proposed for the [suggestions] that have none. */
    val isProposing: Boolean = false,
    /** Originals of the chosen [suggestions]. */
    val selected: Set<String> = emptySet(),
    /** Titles of the linked tracking sites that list characters; empty when the work is not linked. */
    val trackers: List<String> = emptyList(),
    /** Whether a model that can look for names is selected and downloaded. */
    val canSearchText: Boolean = false,
    /** Whether character names of linked works are added without asking. */
    val isAutomatic: Boolean = true,
    /** Whether the built-in terms are used; null when there are none for the target language. */
    val presets: Boolean? = null,
    val task: GlossaryTask? = null,
    val notice: GlossaryNotice? = null,
    /** The term removed last, which can be brought back. */
    val removed: GlossaryTerm? = null,
    /** Whether the glossary differs from the one the visible pages were translated with. */
    val isChanged: Boolean = false,
)

interface BookGlossaryActions {
    fun save(previous: GlossaryTerm?, term: GlossaryTerm)
    fun remove(term: GlossaryTerm)
    fun undoRemove()
    fun setAutomatic(value: Boolean)
    fun setPresets(value: Boolean)
    fun loadTrackerNames()
    fun searchText()
    fun toggle(suggestion: GlossarySuggestion)
    fun addSelected()
    fun dismissSuggestions()
    fun retranslatePage()
    fun retranslateChapter()
}

/** The fixed translations of one book: entries can be typed, taken from a tracking site or found in the text. */
@Composable
fun BookGlossaryContent(
    state: BookGlossaryState,
    actions: BookGlossaryActions,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var editor by rememberSaveable(stateSaver = TermEditor.Saver) { mutableStateOf<TermEditor?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    val colors = currentReaderPanelColors()
    val terms = remember(state.terms, query) {
        val text = query.trim()
        if (text.isEmpty()) state.terms else state.terms.filter {
            it.original.contains(text, ignoreCase = true) || it.translation.contains(text, ignoreCase = true)
        }
    }

    Column(modifier) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = uiString("book_glossary_title"),
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.content,
                )
                Text(
                    text = uiString("book_glossary_summary"),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.contentSecondary,
                )
            }
            IconButton(onClick = onDismiss, modifier = Modifier.tvIconButtonRing()) {
                Icon(ReaderPanelIcons.TtsClose, uiString("close"), tint = colors.contentSecondary)
            }
        }
        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(14.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            modifier = Modifier.weight(1f).testTag("book-glossary-list"),
        ) {
            item(key = "actions") {
                AddTermsGroup(state, actions, onAdd = { editor = TermEditor() })
            }
            item(key = "automatic") {
                ReaderOptionGroup {
                    ReaderOptionSwitchRow(
                        label = uiString("book_glossary_auto"),
                        subtitle = uiString("book_glossary_auto_summary"),
                        checked = state.isAutomatic,
                        onCheckedChange = actions::setAutomatic,
                        modifier = Modifier.testTag("book-glossary-auto"),
                    )
                    if (state.presets != null) {
                        ReaderOptionDivider()
                        ReaderOptionSwitchRow(
                            label = uiString("book_glossary_presets"),
                            subtitle = uiString("book_glossary_presets_summary"),
                            checked = state.presets,
                            onCheckedChange = actions::setPresets,
                            modifier = Modifier.testTag("book-glossary-presets"),
                        )
                    }
                }
            }
            if (state.suggestions.isNotEmpty()) {
                item(key = "suggestions") {
                    SuggestionsGroup(state, actions, onEdit = {
                        editor = TermEditor(GlossaryTerm(it.original, it.translation), isNew = true)
                    })
                }
            }
            if (state.terms.isNotEmpty()) {
                item(key = "terms") {
                    ReaderOptionGroup(title = uiString("book_glossary_terms", state.terms.size)) {
                        if (state.terms.size > SEARCH_MIN_TERMS) {
                            OutlinedTextField(
                                value = query,
                                onValueChange = { query = it },
                                placeholder = { Text(uiString("search")) },
                                leadingIcon = { Icon(ReaderPanelIcons.Search, null, Modifier.size(20.dp)) },
                                singleLine = true,
                                shape = MaterialTheme.shapes.large,
                                modifier = Modifier.fillMaxWidth().padding(16.dp, 12.dp, 16.dp, 4.dp),
                            )
                        }
                        terms.forEachIndexed { index, term ->
                            if (index > 0) ReaderOptionDivider()
                            TermRow(
                                term = term,
                                onClick = { editor = TermEditor(term) },
                                onRemove = { actions.remove(term) },
                            )
                        }
                        if (terms.isEmpty()) {
                            Text(
                                text = uiString("nothing_found"),
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.contentSecondary,
                                modifier = Modifier.padding(16.dp),
                            )
                        }
                    }
                }
            }
        }
        GlossaryFooter(state, actions)
    }

    editor?.let { current ->
        GlossaryTermDialog(
            initial = current.term,
            title = uiString(if (current.term == null || current.isNew) "book_glossary_add" else "book_glossary_edit"),
            onSave = {
                actions.save(current.term.takeUnless { current.isNew }, it)
                editor = null
            },
            onDismiss = { editor = null },
        )
    }
}

/** @property isNew whether [term] only fills in the fields and is not in the glossary yet. */
private class TermEditor(val term: GlossaryTerm? = null, val isNew: Boolean = false) {
    companion object {
        /** Keeps the dialog open when the screen is rotated. */
        val Saver = listSaver<TermEditor?, Any>(
            save = { editor ->
                if (editor == null) {
                    emptyList()
                } else {
                    listOf(editor.isNew) + listOfNotNull(editor.term?.original, editor.term?.translation)
                }
            },
            restore = { saved ->
                val term = if (saved.size > 1) GlossaryTerm(saved[1] as String, saved[2] as String) else null
                TermEditor(term, isNew = saved[0] as Boolean)
            },
        )
    }
}

@Composable
private fun AddTermsGroup(state: BookGlossaryState, actions: BookGlossaryActions, onAdd: () -> Unit) {
    val isIdle = state.task == null
    ReaderOptionGroup {
        ActionRow(
            icon = ReaderPanelIcons.User,
            label = uiString("book_glossary_from_trackers"),
            summary = if (state.trackers.isEmpty()) {
                uiString("book_glossary_from_trackers_unlinked")
            } else {
                state.trackers.joinToString(" · ")
            },
            enabled = state.trackers.isNotEmpty() && isIdle,
            isBusy = state.task == GlossaryTask.TRACKER_NAMES,
            onClick = actions::loadTrackerNames,
            modifier = Modifier.testTag("book-glossary-trackers"),
        )
        if (state.canSearchText) {
            ReaderOptionDivider()
            ActionRow(
                icon = ReaderPanelIcons.Search,
                label = uiString("book_glossary_from_text"),
                summary = uiString("book_glossary_from_text_summary"),
                enabled = isIdle,
                isBusy = state.task == GlossaryTask.NAMES_IN_TEXT,
                onClick = actions::searchText,
                modifier = Modifier.testTag("book-glossary-search"),
            )
        }
        ReaderOptionDivider()
        ActionRow(
            icon = ReaderPanelIcons.Add,
            label = uiString("book_glossary_add"),
            summary = uiString("book_glossary_add_summary"),
            onClick = onAdd,
            modifier = Modifier.testTag("book-glossary-add"),
        )
        val notice = when (state.notice) {
            GlossaryNotice.NOTHING_NEW -> uiString("book_glossary_nothing_new")
            GlossaryNotice.FAILED -> uiString("book_glossary_failed")
            GlossaryNotice.NO_TEXT -> uiString("book_glossary_no_text")
            null -> null
        }
        AnimatedVisibility(notice != null) {
            val shown = remember { notice.orEmpty() }
            Text(
                text = notice ?: shown,
                style = MaterialTheme.typography.bodySmall,
                color = if (state.notice == GlossaryNotice.FAILED) {
                    MaterialTheme.colorScheme.error
                } else {
                    currentReaderPanelColors().contentSecondary
                },
                modifier = Modifier.padding(start = 52.dp, end = 16.dp, bottom = 12.dp),
            )
        }
    }
}

@Composable
private fun ActionRow(
    icon: ImageVector,
    label: String,
    summary: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    isBusy: Boolean = false,
) {
    val colors = currentReaderPanelColors()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .tvFocusable(shape = MaterialTheme.shapes.small, addFocusTarget = false)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        // The summary stays readable: it says what is missing for a disabled action.
        val fade = Modifier.alpha(if (enabled || isBusy) 1f else 0.45f)
        Icon(icon, contentDescription = null, tint = colors.accent, modifier = fade.size(22.dp))
        Column(Modifier.weight(1f)) {
            Text(
                modifier = fade,
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = colors.content,
            )
            Text(text = summary, style = MaterialTheme.typography.bodySmall, color = colors.contentSecondary)
        }
        if (isBusy) {
            CircularProgressIndicator(color = colors.accent, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun SuggestionsGroup(
    state: BookGlossaryState,
    actions: BookGlossaryActions,
    onEdit: (GlossarySuggestion) -> Unit,
) {
    val colors = currentReaderPanelColors()
    ReaderOptionGroup(title = uiString("book_glossary_found", state.suggestions.size)) {
        state.suggestions.forEachIndexed { index, suggestion ->
            if (index > 0) ReaderOptionDivider()
            val isSelected = suggestion.original in state.selected
            val needsTranslation = suggestion.translation.isEmpty()
            // A proposed translation is often changed, so its text opens the editor and only the box selects it.
            val opensEditor = needsTranslation || suggestion.isGuess
            val toggle = Modifier.toggleable(isSelected, role = Role.Checkbox) { actions.toggle(suggestion) }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .tvFocusable(shape = MaterialTheme.shapes.small, addFocusTarget = false)
                    .then(
                        if (opensEditor) {
                            Modifier.clickable(role = Role.Button) { onEdit(suggestion) }
                        } else {
                            toggle
                        },
                    )
                    .padding(start = 16.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
            ) {
                TermText(
                    original = suggestion.original,
                    translation = suggestion.translation.ifEmpty { uiString("book_glossary_enter_translation") },
                    isPlaceholder = needsTranslation,
                    note = if (suggestion.isGuess) uiString("book_glossary_guess") else null,
                    modifier = Modifier.weight(1f),
                )
                // As wide as the button of a term, so that the columns of both lists line up.
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(48.dp)
                        .then(
                            if (opensEditor && !needsTranslation) {
                                Modifier.tvFocusable(shape = MaterialTheme.shapes.small, addFocusTarget = false).then(toggle)
                            } else {
                                Modifier
                            },
                        ),
                ) {
                    if (needsTranslation && state.isProposing) {
                        CircularProgressIndicator(
                            color = colors.accent,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(16.dp),
                        )
                    } else if (needsTranslation) {
                        Icon(
                            ReaderPanelIcons.ArrowForward,
                            contentDescription = null,
                            tint = colors.contentSecondary,
                            modifier = Modifier.size(16.dp),
                        )
                    } else {
                        Checkbox(
                            checked = isSelected,
                            onCheckedChange = null,
                            colors = CheckboxDefaults.colors(
                                checkedColor = colors.accent,
                                checkmarkColor = colors.onAccent,
                                uncheckedColor = colors.contentSecondary,
                            ),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TermRow(term: GlossaryTerm, onClick: () -> Unit, onRemove: () -> Unit) {
    val colors = currentReaderPanelColors()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .tvFocusable(shape = MaterialTheme.shapes.small, addFocusTarget = false)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(start = 16.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
    ) {
        TermText(term.original, term.translation, modifier = Modifier.weight(1f))
        IconButton(onClick = onRemove, modifier = Modifier.tvIconButtonRing()) {
            Icon(
                ReaderPanelIcons.Delete,
                contentDescription = uiString("delete"),
                tint = colors.contentSecondary,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

/** The two sides of an entry in equal columns, so that a list of them reads like a table. */
@Composable
private fun TermText(
    original: String,
    translation: String,
    modifier: Modifier = Modifier,
    isPlaceholder: Boolean = false,
    note: String? = null,
) {
    val colors = currentReaderPanelColors()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = modifier,
    ) {
        Text(
            text = original,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.contentSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Column(Modifier.weight(1f)) {
            Text(
                text = translation,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (isPlaceholder) FontWeight.Normal else FontWeight.Medium,
                color = if (isPlaceholder) colors.accent else colors.content,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (note != null) {
                Text(text = note, style = MaterialTheme.typography.bodySmall, color = colors.contentSecondary)
            }
        }
    }
}

/** The next step stays in reach below the list: adding what was found, or translating again after a change. */
@Composable
private fun GlossaryFooter(state: BookGlossaryState, actions: BookGlossaryActions) {
    when {
        state.suggestions.isNotEmpty() -> FooterBar {
            TvTextButton(onClick = actions::dismissSuggestions) { Text(uiString("cancel")) }
            FilledTonalButton(
                onClick = actions::addSelected,
                enabled = state.selected.isNotEmpty(),
                modifier = Modifier.tvChipRing(MaterialTheme.shapes.extraLarge).testTag("book-glossary-add-selected"),
            ) { Text(uiString("book_glossary_add_selected", state.selected.size)) }
        }
        state.removed != null -> FooterBar(uiString("book_glossary_removed", state.removed.original)) {
            TvTextButton(onClick = actions::undoRemove) { Text(uiString("undo")) }
        }
        state.isChanged -> FooterBar(uiString("book_glossary_changed")) {
            TvTextButton(onClick = actions::retranslateChapter) {
                Text(uiString("reader_translation_retranslate_current_chapter"))
            }
            FilledTonalButton(
                onClick = actions::retranslatePage,
                modifier = Modifier.tvChipRing(MaterialTheme.shapes.extraLarge),
            ) { Text(uiString("reader_translation_retranslate_current_page")) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FooterBar(message: String? = null, buttons: @Composable () -> Unit) {
    val colors = currentReaderPanelColors()
    Surface(color = colors.card, contentColor = colors.content, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 10.dp)) {
            if (message != null) {
                Text(message, style = MaterialTheme.typography.bodySmall, color = colors.contentSecondary)
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                modifier = Modifier.fillMaxWidth(),
            ) { buttons() }
        }
    }
}

/**
 * Edits one entry.
 *
 * @param words words of the text the entry comes from, to choose the original from.
 * @param defaultTranslation the translation to start with for an original.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GlossaryTermDialog(
    initial: GlossaryTerm?,
    title: String,
    onSave: (GlossaryTerm) -> Unit,
    onDismiss: () -> Unit,
    words: List<String> = emptyList(),
    defaultTranslation: (String) -> String = { "" },
) {
    var original by rememberSaveable(initial) { mutableStateOf(initial?.original.orEmpty()) }
    var translation by rememberSaveable(initial) { mutableStateOf(initial?.translation.orEmpty()) }
    val canSave = original.isNotBlank() && translation.isNotBlank()
    val save = { if (canSave) onSave(GlossaryTerm(original.trim(), translation.trim())) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (words.isNotEmpty()) {
                    Column {
                        Text(uiString("book_glossary_choose_word"), style = MaterialTheme.typography.bodySmall)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            words.forEach { word ->
                                SuggestionChip(
                                    onClick = {
                                        original = word
                                        translation = defaultTranslation(word)
                                    },
                                    label = { Text(word) },
                                    modifier = Modifier.tvChipRing(),
                                )
                            }
                        }
                    }
                }
                OutlinedTextField(
                    value = original,
                    onValueChange = { original = it.replace('\n', ' ') },
                    label = { Text(uiString("book_glossary_original")) },
                    maxLines = 3,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth().testTag("book-glossary-original"),
                )
                OutlinedTextField(
                    value = translation,
                    onValueChange = { translation = it.replace('\n', ' ') },
                    label = { Text(uiString("book_glossary_translation")) },
                    maxLines = 3,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { save() }),
                    modifier = Modifier.fillMaxWidth().testTag("book-glossary-translation"),
                )
            }
        },
        confirmButton = {
            TvTextButton(onClick = save, enabled = canSave, modifier = Modifier.testTag("book-glossary-save")) {
                Text(uiString("save"))
            }
        },
        dismissButton = { TvTextButton(onClick = onDismiss) { Text(uiString("cancel")) } },
    )
}

private const val SEARCH_MIN_TERMS = 12
