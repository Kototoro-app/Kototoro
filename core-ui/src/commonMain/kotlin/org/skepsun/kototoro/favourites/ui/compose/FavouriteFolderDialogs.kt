package org.skepsun.kototoro.favourites.ui.compose

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import org.skepsun.kototoro.core.ui.text.uiString

/** Longest folder name kept; the card title ellipsizes long before this. */
const val FAVOURITE_FOLDER_NAME_MAX_LENGTH = 80

/**
 * Where to put the selected works of a favourites category: one of the category's existing [folders], a new one
 * named in place, or out of any folder ([canRemove] when some selected work sits in one). [onConfirm] receives the
 * folder name, or null to take the works out.
 */
@Composable
fun FavouriteFolderPickerDialog(
    folders: List<String>,
    canRemove: Boolean,
    onConfirm: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    // null = new folder, "" = out of any folder, otherwise an existing name.
    var choice by rememberSaveable { mutableStateOf<String?>(folders.firstOrNull()) }
    var newName by rememberSaveable { mutableStateOf("") }
    val trimmed = newName.trim()
    val canConfirm = when (choice) {
        null -> trimmed.isNotEmpty()
        else -> true
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(uiString("favourites_folder_move")) },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                folders.forEach { folder ->
                    FolderChoiceRow(folder, selected = choice == folder, tag = "favourite-folder:$folder") {
                        choice = folder
                    }
                }
                FolderChoiceRow(uiString("favourites_folder_new"), selected = choice == null, tag = "favourite-folder-new") {
                    choice = null
                }
                if (choice == null) {
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it.take(FAVOURITE_FOLDER_NAME_MAX_LENGTH) },
                        singleLine = true,
                        label = { Text(uiString("favourites_folder_name")) },
                        modifier = Modifier.fillMaxWidth().padding(start = 8.dp).testTag("favourite-folder-name"),
                    )
                }
                if (canRemove) {
                    FolderChoiceRow(uiString("favourites_folder_remove"), selected = choice == "", tag = "favourite-folder-out") {
                        choice = ""
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    when (val selected = choice) {
                        null -> onConfirm(trimmed)
                        "" -> onConfirm(null)
                        else -> onConfirm(selected)
                    }
                },
                enabled = canConfirm,
                modifier = Modifier.testTag("favourite-folder-confirm"),
            ) { Text(uiString("done")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(uiString("cancel")) } },
    )
}

/** Renames folder [name]; a blank name is refused, the same name closes without a change. */
@Composable
fun FavouriteFolderRenameDialog(
    name: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    // The caret starts after the name, so appending or deleting needs no extra tap.
    var value by remember(name) { mutableStateOf(TextFieldValue(name, TextRange(name.length))) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(uiString("favourites_folder_rename")) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { next ->
                    value = if (next.text.length <= FAVOURITE_FOLDER_NAME_MAX_LENGTH) next else value
                },
                singleLine = true,
                label = { Text(uiString("favourites_folder_name")) },
                modifier = Modifier.fillMaxWidth().testTag("favourite-folder-rename-field"),
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(value.text.trim()) },
                enabled = value.text.isNotBlank(),
                modifier = Modifier.testTag("favourite-folder-rename-confirm"),
            ) { Text(uiString("save")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(uiString("cancel")) } },
    )
}

@Composable
private fun FolderChoiceRow(label: String, selected: Boolean, tag: String, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).testTag(tag),
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Text(label, style = MaterialTheme.typography.bodyLarge, maxLines = 2)
    }
}
