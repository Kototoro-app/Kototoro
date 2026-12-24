package org.skepsun.kototoro.settings.compose

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.library.AndroidLanPairingSettingsSession
import org.skepsun.kototoro.core.network.LocalNetworkPermissionHelper

@Composable
internal fun LanPairingSettingsEntry() {
    var open by remember { mutableStateOf(false) }
    Button(onClick = { open = true }) { Text(stringResource(R.string.lan_pairing_experimental)) }
    if (open) LanPairingDialog(onClose = { open = false })
}

@Composable
private fun LanPairingDialog(onClose: () -> Unit) {
    val context = LocalContext.current
    val isTv = remember(context) { context.packageManager.hasSystemFeature("android.software.leanback") }
    val primaryFocus = remember { FocusRequester() }
    val primaryFocusModifier = if (isTv) Modifier.focusRequester(primaryFocus) else Modifier
    var permissionGranted by remember { mutableStateOf(LocalNetworkPermissionHelper.isGranted(context)) }
    val requestPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        permissionGranted = LocalNetworkPermissionHelper.isGranted(context)
    }
    val scope = rememberCoroutineScope()
    var session by remember { mutableStateOf<AndroidLanPairingSettingsSession?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    var invite by remember { mutableStateOf<AndroidLanPairingSettingsSession.Invite?>(null) }
    var approval by remember { mutableStateOf<Pair<String, CompletableDeferred<Boolean>>?>(null) }
    var scanning by remember { mutableStateOf(false) }
    val cameraAvailable = remember(context, isTv) { !isTv && supportsLanPairingCamera(context) }
    var cameraOpen by remember { mutableStateOf(false) }
    var cameraRequestPending by remember { mutableStateOf(false) }
    var cameraDenied by remember { mutableStateOf(false) }
    val requestCamera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (cameraRequestPending && scanning && job == null && permissionGranted) {
            cameraOpen = granted
            cameraDenied = !granted
        }
        cameraRequestPending = false
    }
    var nearby by remember { mutableStateOf(emptyList<AndroidLanPairingSettingsSession.Nearby>()) }
    var selected by remember { mutableStateOf<AndroidLanPairingSettingsSession.Nearby?>(null) }
    var manual by remember { mutableStateOf(false) }
    var code by remember { mutableStateOf("") }
    var qr by remember { mutableStateOf("") }
    var id by remember { mutableStateOf("") }
    var address by remember { mutableStateOf("") }
    var port by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<Int?>(null) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        permissionGranted = LocalNetworkPermissionHelper.isGranted(context)
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        job?.cancel()
        onClose() // Dispose the scope and all transient credentials; don't reopen on resume.
    }

    suspend fun confirm(name: String): Boolean {
        val result = CompletableDeferred<Boolean>()
        approval = name to result
        return try {
            result.await()
        } finally {
            approval = null
        }
    }

    fun runStep(block: suspend () -> Unit) {
        if (job != null || !LocalNetworkPermissionHelper.isGranted(context)) return
        message = null
        job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                block()
            } catch (_: TimeoutCancellationException) {
                message = R.string.lan_pairing_failed
            } catch (e: CancellationException) {
                throw e
            } catch (_: UnsatisfiedLinkError) {
                message = R.string.lan_pairing_no_engine
            } catch (_: Exception) {
                message = R.string.lan_pairing_failed
            } finally {
                invite = null
                approval = null
                job = null
            }
        }
        job?.start()
    }

    LaunchedEffect(scanning, permissionGranted) {
        if (!scanning || !permissionGranted) {
            cameraOpen = false
            cameraRequestPending = false
            cameraDenied = false
            qr = ""
        }
    }

    fun pair(block: suspend () -> Boolean) {
        scanning = false
        runStep {
            message = if (block()) R.string.lan_pairing_complete else R.string.lan_pairing_failed
        }
    }

    LaunchedEffect(session, scanning, permissionGranted) {
        val active = session ?: return@LaunchedEffect
        if (!scanning || !permissionGranted) return@LaunchedEffect
        try {
            active.nearby().collect { candidates ->
                nearby = candidates
                selected = candidates.firstOrNull { it.label == selected?.label }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            message = R.string.lan_pairing_failed
        } finally {
            scanning = false
            nearby = emptyList()
            selected = null
        }
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn)) {
        Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface.copy(alpha = 1f)) {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp).verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(stringResource(R.string.lan_pairing_experimental), style = MaterialTheme.typography.titleLarge)
                if (invite == null && approval == null) {
                    Text(stringResource(R.string.lan_pairing_description), style = MaterialTheme.typography.bodyMedium)
                    Text(stringResource(R.string.lan_pairing_trust), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                message?.let { Text(stringResource(it)) }
                val pending = approval
                val displayed = invite
                val active = session
                val focusCancel = permissionGranted && pending == null && (displayed != null || job != null)
                if (isTv) {
                    LaunchedEffect(permissionGranted, pending, displayed, job, active) {
                        primaryFocus.requestFocus()
                    }
                }
                when {
                    !permissionGranted -> {
                        Button(modifier = primaryFocusModifier, onClick = { requestPermission.launch(LocalNetworkPermissionHelper.PERMISSION) }) {
                            Text(stringResource(R.string.lan_pairing_allow_network))
                        }
                        Button(onClick = { context.startActivity(LocalNetworkPermissionHelper.createAppSettingsIntent(context)) }) {
                            Text(stringResource(R.string.settings))
                        }
                    }
                    pending != null -> {
                        Text(stringResource(R.string.lan_pairing_confirm_name, pending.first))
                        Button(modifier = primaryFocusModifier, onClick = { pending.second.complete(false) }) { Text(stringResource(R.string.lan_pairing_decline)) }
                        Button(onClick = { pending.second.complete(true) }) { Text(stringResource(R.string.lan_pairing_accept)) }
                    }
                    displayed != null -> LanInviteDetails(displayed)
                    scanning && cameraOpen && job == null -> LanPairingCamera(
                        onScan = { payload ->
                            if (cameraOpen && scanning && job == null && permissionGranted) {
                                qr = payload
                                cameraOpen = false
                            }
                        },
                        onCancel = { cameraOpen = false },
                    )
                    job != null -> Text(stringResource(R.string.lan_pairing_wait))
                    active == null -> Button(modifier = primaryFocusModifier, onClick = {
                        runStep {
                            val label = if (isTv) "Kototoro TV" else "Kototoro Android"
                            session = AndroidLanPairingSettingsSession.open(context, label)
                            if (session == null) message = R.string.lan_pairing_one_network
                        }
                    }) { Text(stringResource(R.string.lan_pairing_start)) }
                    else -> {
                        Button(modifier = primaryFocusModifier.fillMaxWidth(), onClick = {
                            scanning = false
                            pair { active.invite({ invite = it }, ::confirm) }
                        }) { Text(stringResource(R.string.lan_pairing_show_invite)) }
                        if (AndroidLanPairingSettingsSession.canDiscover) {
                            OutlinedButton(modifier = Modifier.fillMaxWidth(), enabled = !scanning, onClick = { manual = false; scanning = true }) {
                                Text(stringResource(R.string.lan_pairing_find))
                            }
                            if (scanning) {
                                if (cameraAvailable) {
                                    Button(enabled = !cameraRequestPending, onClick = {
                                        qr = ""
                                        cameraDenied = false
                                        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                                            PackageManager.PERMISSION_GRANTED
                                        ) {
                                            cameraOpen = true
                                        } else {
                                            cameraRequestPending = true
                                            requestCamera.launch(Manifest.permission.CAMERA)
                                        }
                                    }) { Text(stringResource(R.string.lan_pairing_scan_camera)) }
                                    if (cameraDenied) {
                                        Text(stringResource(R.string.lan_pairing_camera_denied))
                                        Button(onClick = {
                                            context.startActivity(LocalNetworkPermissionHelper.createAppSettingsIntent(context))
                                        }) { Text(stringResource(R.string.settings)) }
                                    }
                                }
                                nearby.forEach { item ->
                                    Button(onClick = { selected = item }, enabled = selected?.label != item.label) {
                                        Text(item.label)
                                    }
                                }
                                val qrLabel = AndroidLanPairingSettingsSession.qrCandidateLabel(qr)
                                val qrPeer = nearby.singleOrNull { it.label.substringBefore(' ') == qrLabel }
                                OutlinedTextField(
                                    value = qr, onValueChange = { qr = it.take(100) }, singleLine = true,
                                    label = { Text(stringResource(R.string.lan_pairing_qr_text)) },
                                    visualTransformation = PasswordVisualTransformation(),
                                )
                                if (qrLabel != null && qrPeer == null) {
                                    Text(stringResource(R.string.lan_pairing_scan_no_match))
                                }
                                Button(enabled = qrPeer != null, onClick = {
                                    val payload = qr
                                    qr = ""
                                    qrPeer?.let { peer -> pair { active.qr(peer, payload, ::confirm) } }
                                }) { Text(stringResource(R.string.lan_pairing_join_qr)) }
                            }
                        }
                        TextButton(onClick = { manual = !manual; scanning = false }) {
                            Text(stringResource(R.string.lan_pairing_manual))
                        }
                        if (manual) {
                            OutlinedTextField(id, { id = it.take(32) }, singleLine = true,
                                label = { Text(stringResource(R.string.lan_pairing_invite_id)) })
                            OutlinedTextField(address, { address = it.take(15) }, singleLine = true,
                                label = { Text(stringResource(R.string.lan_pairing_ipv4)) })
                            OutlinedTextField(port, { port = it.filter { ch -> ch in '0'..'9' }.take(5) }, singleLine = true,
                                label = { Text(stringResource(R.string.lan_pairing_port)) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                        }
                        if (manual || selected != null) {
                            OutlinedTextField(
                                code, { code = it.filter { ch -> ch in '0'..'9' }.take(6) }, singleLine = true,
                                label = { Text(stringResource(R.string.lan_pairing_code)) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                                visualTransformation = PasswordVisualTransformation(),
                            )
                            val numericPort = port.toIntOrNull()?.takeIf { it in 1..65535 }
                            Button(enabled = code.length == 6 && (!manual || (id.length == 32 && address.isNotEmpty() && numericPort != null)),
                                onClick = {
                                    val key = code
                                    val peer = selected
                                    val inputId = id
                                    val ipv4 = address
                                    code = ""
                                    if (manual && numericPort != null) {
                                        pair { active.manual(inputId, ipv4, numericPort, key, ::confirm) }
                                    } else if (peer != null) {
                                        pair { active.code(peer, key, ::confirm) }
                                    }
                                },
                            ) { Text(stringResource(R.string.lan_pairing_join_code)) }
                        }
                    }
                }
                Button(modifier = if (focusCancel) primaryFocusModifier else Modifier, onClick = onClose) {
                    Text(stringResource(android.R.string.cancel))
                }
            }
        }
    }
}

@Composable
private fun LanInviteDetails(invite: AndroidLanPairingSettingsSession.Invite) {
    val qr = remember(invite) {
        val matrix = QRCodeWriter().encode(invite.qr, BarcodeFormat.QR_CODE, 256, 256)
        val pixels = IntArray(matrix.width * matrix.height) {
            if (matrix[it % matrix.width, it / matrix.width]) Color.BLACK else Color.WHITE
        }
        Bitmap.createBitmap(pixels, matrix.width, matrix.height, Bitmap.Config.ARGB_8888).asImageBitmap()
    }
    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(Modifier.fillMaxWidth().padding(12.dp),
            horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Image(qr, contentDescription = stringResource(R.string.lan_pairing_qr), modifier = Modifier.size(160.dp))
            Text(invite.code.chunked(3).joinToString(" "), style = MaterialTheme.typography.headlineLarge)
        }
    }
    Text(stringResource(R.string.lan_pairing_manual_details, invite.address, invite.port, invite.invitationId),
        style = MaterialTheme.typography.bodySmall)
}
