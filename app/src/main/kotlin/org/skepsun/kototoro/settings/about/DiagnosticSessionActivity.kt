package org.skepsun.kototoro.settings.about

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.skepsun.kototoro.BuildConfig
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.logs.DiagnosticSession
import org.skepsun.kototoro.core.logs.appDiagnostics
import org.skepsun.kototoro.core.ui.BaseComposeActivity
import org.skepsun.kototoro.core.ui.crashlog.DiagnosticSessionContent
import org.skepsun.kototoro.core.ui.crashlog.DiagnosticSessionLabels

class DiagnosticExportState : ViewModel() {
    // Survives rotation, not process death. Only a snapshot explicitly handed to the picker is eligible.
    var pending: String? = null
}

class DiagnosticSessionActivity : BaseComposeActivity() {
    private val export by viewModels<DiagnosticExportState>()

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setComposeContent {
            var state by remember { mutableStateOf(appDiagnostics.status()) }
            LaunchedEffect(state) {
                lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                    state = appDiagnostics.status()
                    while (state == DiagnosticSession.State.RECORDING) {
                        delay(1_000)
                        state = appDiagnostics.status()
                    }
                }
            }
            val report = remember(state) {
                appDiagnostics.report(BuildConfig.VERSION_CODE, Build.VERSION.SDK_INT)
            }
            val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
                val snapshot = export.pending
                export.pending = null
                if (uri != null && snapshot != null) lifecycleScope.launch {
                    val success = withContext(Dispatchers.IO) {
                        try {
                            contentResolver.openOutputStream(uri, "wt")?.use {
                                it.write(snapshot.toByteArray(Charsets.UTF_8))
                            } != null
                        } catch (_: java.io.IOException) {
                            false
                        } catch (_: SecurityException) {
                            false
                        } catch (_: IllegalArgumentException) {
                            false
                        }
                    }
                    Toast.makeText(this@DiagnosticSessionActivity, if (success) R.string.diag_saved else R.string.diag_failed, Toast.LENGTH_SHORT).show()
                }
            }
            Scaffold(topBar = {
                TopAppBar(title = { Text(stringResource(R.string.diag_title)) }, navigationIcon = {
                    IconButton(onClick = ::finish) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
                    }
                })
            }) { padding ->
                DiagnosticSessionContent(
                    recording = state == DiagnosticSession.State.RECORDING,
                    report = report,
                    labels = DiagnosticSessionLabels(
                        stringResource(R.string.diag_summary), stringResource(R.string.diag_start),
                        stringResource(R.string.diag_reproduce), stringResource(R.string.diag_stop),
                        stringResource(R.string.diag_preview), stringResource(R.string.diag_save),
                        stringResource(R.string.share), stringResource(R.string.diag_discard),
                    ),
                    onStart = { appDiagnostics.begin(); state = appDiagnostics.status() },
                    onStop = { appDiagnostics.stop(); state = appDiagnostics.status() },
                    onSave = { export.pending = it; save.launch("kototoro-diagnostics.txt") },
                    onShare = { confirmedReport ->
                        val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                            .putExtra(Intent.EXTRA_TEXT, confirmedReport)
                        startActivity(Intent.createChooser(send, getString(R.string.share)))
                    },
                    onDiscard = { appDiagnostics.clear(); state = appDiagnostics.status() },
                    modifier = Modifier.fillMaxSize().padding(padding),
                )
            }
        }
    }
}
