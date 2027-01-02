package org.skepsun.kototoro.core.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.skepsun.kototoro.core.dictionary.MissingStarDictSynonymsException
import org.skepsun.kototoro.core.dictionary.OfflineDictionary
import org.skepsun.kototoro.core.dictionary.OfflineDictionaryLibrary
import org.skepsun.kototoro.core.dictionary.OfflineLookup
import org.skepsun.kototoro.core.ui.text.uiString

private enum class DictionaryManagerError { MissingSynonyms, Other }

@Composable
fun OfflineDictionaryManager(
    library: OfflineDictionaryLibrary,
    importFiles: suspend () -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var books by remember { mutableStateOf(emptyList<OfflineDictionary>()) }
    var busy by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<DictionaryManagerError?>(null) }
    var removing by remember { mutableStateOf<OfflineDictionary?>(null) }
    suspend fun update(operation: suspend () -> Unit) {
        error = null
        try {
            operation()
            books = library.dictionaries()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: MissingStarDictSynonymsException) {
            error = DictionaryManagerError.MissingSynonyms
        } catch (_: Exception) {
            error = DictionaryManagerError.Other
        } finally {
            busy = false
        }
    }
    fun submit(operation: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch { update(operation) }
    }
    LaunchedEffect(library) { update {} }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(uiString("offline_dictionaries")) }, text = {
        Column(Modifier.fillMaxWidth().heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(uiString("offline_dictionary_format"))
            error?.let {
                val label = when (it) {
                    DictionaryManagerError.MissingSynonyms -> uiString("offline_dictionary_missing_synonyms")
                    DictionaryManagerError.Other -> uiString("offline_dictionary_failed")
                }
                Text(label, color = MaterialTheme.colorScheme.error)
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            books.forEachIndexed { index, book ->
                HorizontalDivider()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(book.name, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Switch(book.enabled, { submit { library.setEnabled(book.id, it) } }, enabled = !busy,
                        modifier = Modifier.testTag("offline-toggle-${book.id}"))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton({ submit { library.move(book.id, -1) } }, enabled = !busy && index > 0) {
                        Text(uiString("move_up"))
                    }
                    TextButton({ submit { library.move(book.id, 1) } }, enabled = !busy && index < books.lastIndex) {
                        Text(uiString("move_down"))
                    }
                    TextButton({ removing = book }, enabled = !busy) { Text(uiString("delete")) }
                }
            }
        }
    }, confirmButton = {
        TextButton({ submit(importFiles) }, enabled = !busy, modifier = Modifier.testTag("offline-import")) {
            Text(uiString("import_button"))
        }
    }, dismissButton = { TextButton(onDismiss) { Text(uiString("close")) } })
    removing?.let { book ->
        AlertDialog(onDismissRequest = { removing = null }, title = { Text(uiString("delete")) },
            text = { Text(book.name) }, confirmButton = {
                TextButton({ removing = null; submit { library.remove(book.id) } }) { Text(uiString("delete")) }
            }, dismissButton = { TextButton({ removing = null }) { Text(uiString("cancel")) } })
    }
}

@Composable
fun OfflineLookupDialog(
    word: String,
    lookup: suspend (String) -> OfflineLookup?,
    onDismiss: () -> Unit,
    onOnline: (() -> Unit)? = null,
) {
    var result by remember(word) { mutableStateOf<OfflineLookup?>(null) }
    var loading by remember(word) { mutableStateOf(true) }
    var failed by remember(word) { mutableStateOf(false) }
    LaunchedEffect(word) {
        try {
            result = lookup(word)
            if (result == null) onOnline?.invoke() // Keep the existing online-only reader workflow.
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            failed = true
        } finally {
            loading = false
        }
    }
    AlertDialog(onDismissRequest = onDismiss, title = {
        Text(word.take(256), maxLines = 2, overflow = TextOverflow.Ellipsis)
    }, text = {
        val definition = result?.definition
        Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when {
                loading -> LinearProgressIndicator()
                failed -> Text(uiString("error"))
                definition != null -> {
                    Text(definition.dictionary, style = MaterialTheme.typography.labelLarge)
                    Text(definition.text, Modifier.testTag("offline-definition"))
                }
                result == null -> Text(uiString("offline_dictionary_none"))
                else -> Text(uiString("offline_dictionary_no_match"))
            }
        }
    }, confirmButton = { TextButton(onDismiss) { Text(uiString("close")) } }, dismissButton = {
        if (onOnline != null && !loading) {
            TextButton(onOnline) { Text(uiString("offline_dictionary_search_online")) }
        }
    })
}
