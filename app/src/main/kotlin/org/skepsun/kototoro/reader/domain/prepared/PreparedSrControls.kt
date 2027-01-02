package org.skepsun.kototoro.reader.domain.prepared

import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.skepsun.kototoro.R
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentChapter
import org.skepsun.kototoro.settings.compose.SettingsActionPreference
import org.skepsun.kototoro.settings.compose.SettingsChoiceOption
import org.skepsun.kototoro.settings.compose.SettingsChoicePreference

/** Release gate until archive revalidation cost and on-device integration pass the acceptance matrix. */
internal val preparedSrManagementAvailable: Boolean get() =
    org.skepsun.kototoro.BuildConfig.DEBUG && !org.skepsun.kototoro.core.edition.EditionProfile.isPure

@Composable
private fun runtime(): PreparedSrRuntime {
    val app = LocalContext.current.applicationContext
    return remember(app) { EntryPointAccessors.fromApplication(app, PreparedSrControlsEntryPoint::class.java).preparedSrRuntime() }
}

@Composable
internal fun PreparedSrStorageControls(rt: PreparedSrRuntime = runtime()) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var usage by remember { mutableStateOf<PreparedSrRuntime.Space?>(null) }
    var confirming by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(rt, refresh, lifecycle) {
        try {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (true) {
                    usage = rt.space()
                    failed = false
                    delay(5_000)
                }
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed = true }
    }
    fun change(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { Toast.makeText(ctx, R.string.prepared_sr_failed, Toast.LENGTH_LONG).show() }
            finally { busy = false; refresh++ }
        }
    }
    Column {
        val value = usage
        if (value != null && !failed) {
            SettingsChoicePreference(
                title = stringResource(R.string.prepared_sr_budget),
                iconRes = R.drawable.ic_zoom_in,
                value = value.quotaMb, enabled = !busy,
                options = listOf(0, 256, 512, 1024, 2048, 4096, 8192, 16384).map {
                    SettingsChoiceOption(it, if (it == 0) stringResource(R.string.prepared_sr_read_only) else Formatter.formatShortFileSize(ctx, it * 1024L * 1024L))
                },
                onValueChange = { change { rt.setQuota(it) } },
            )
        }
        SettingsActionPreference(
            title = stringResource(R.string.prepared_sr_clear),
            iconRes = R.drawable.ic_zoom_in,
            summary = when {
                failed -> stringResource(R.string.prepared_sr_failed)
                value == null -> stringResource(R.string.prepared_sr_checking)
                else -> stringResource(R.string.prepared_sr_space,
                    Formatter.formatShortFileSize(ctx, value.occupied),
                    Formatter.formatShortFileSize(ctx, value.reserved),
                    Formatter.formatShortFileSize(ctx, value.available))
            },
            showChevron = false, enabled = !busy && !failed && (value?.occupied ?: 0) > 0,
            onClick = { confirming = true },
        )
    }
    if (confirming) RemovePreparedDialog(all = true, onDismiss = { confirming = false }) {
        confirming = false; change { rt.clearPrepared() }
    }
}

@Composable
private fun RemovePreparedDialog(all: Boolean, onDismiss: () -> Unit, onRemove: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text(stringResource(R.string.prepared_sr_clear)) },
        text = { Text(stringResource(if (all) R.string.prepared_sr_clear_all_message else R.string.prepared_sr_clear_message)) },
        confirmButton = { TextButton(onClick = onRemove) { Text(stringResource(android.R.string.ok)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
}

@Composable
internal fun PreparedSrSelectionDialog(
    work: Content, chapters: List<ContentChapter>, onDismiss: () -> Unit,
    onTemporary: () -> Unit, onPersistent: (Set<Long>) -> Unit,
    providedRuntime: PreparedSrRuntime? = null,
) {
    var offline by remember { mutableStateOf(false) }
    if (!offline) {
        AlertDialog(
            onDismissRequest = onDismiss, title = { Text(stringResource(R.string.prepared_sr_choose)) },
            text = { Text(stringResource(R.string.prepared_sr_choose_summary)) },
            confirmButton = { TextButton(onClick = { offline = true }) { Text(stringResource(R.string.prepared_sr_offline)) } },
            dismissButton = { TextButton(onClick = onTemporary) { Text(stringResource(R.string.prepared_sr_temporary)) } },
        )
        return
    }
    val ctx = LocalContext.current
    val rt = providedRuntime ?: runtime()
    val scope = rememberCoroutineScope()
    var refresh by remember { mutableIntStateOf(0) }
    var confirming by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var remaining by remember { mutableLongStateOf(0L) }
    var budget by remember { mutableIntStateOf(0) }
    var states by remember(work.id, chapters, refresh) { mutableStateOf<Map<Long, PreparedSrRuntime.State>?>(null) }
    fun owner(id: Long) = PreparedSrIdentity.owner(work.source.name, work.id, id)
    LaunchedEffect(work.id, chapters, refresh) {
        try {
            failed = false
            val space = rt.space()
            budget = space.quotaMb
            remaining = space.available
            states = chapters.associate { it.id to rt.inspect(owner(it.id), it) }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed = true }
    }
    val eligible = states.orEmpty().filterValues { it.eligible }.keys
    val retained = states.orEmpty().filterValues { it.retained }.keys
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text(stringResource(R.string.prepared_sr_offline)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                val result = states
                if (failed) Text(stringResource(R.string.prepared_sr_failed))
                else if (result == null) Text(stringResource(R.string.prepared_sr_checking))
                else {
                    Text(stringResource(R.string.prepared_sr_counts,
                        eligible.size, chapters.size,
                        result.values.count { it.status == PreparedSrRuntime.Status.READY },
                        result.values.count { it.status == PreparedSrRuntime.Status.STALE },
                        result.values.count { it.status == PreparedSrRuntime.Status.MISSING_OUTPUT },
                        result.values.count { it.status == PreparedSrRuntime.Status.NOT_PREPARED },
                        result.values.count { it.status == PreparedSrRuntime.Status.UNAVAILABLE }))
                    if (budget == 0) Text(stringResource(R.string.prepared_sr_enable_hint))
                    else Text(stringResource(R.string.prepared_sr_available, Formatter.formatShortFileSize(ctx, remaining)))
                    if (retained.isNotEmpty()) TextButton(onClick = { confirming = true }) {
                        Text(stringResource(R.string.prepared_sr_clear_selected, retained.size))
                    }
                }
            }
        },
        confirmButton = { TextButton(enabled = !failed && eligible.isNotEmpty() && remaining > 0,
            onClick = { onPersistent(eligible) }) { Text(stringResource(R.string.prepared_sr_prepare_count, eligible.size)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
    if (confirming) RemovePreparedDialog(all = false, onDismiss = { confirming = false }) {
        confirming = false
        val owners = retained.map(::owner)
        scope.launch {
            try { rt.removeOwners(owners) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { Toast.makeText(ctx, R.string.prepared_sr_failed, Toast.LENGTH_LONG).show() }
            finally { refresh++ }
        }
    }
}
