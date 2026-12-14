package org.skepsun.kototoro.desktop.app

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import java.awt.image.BufferedImage
import java.io.Closeable
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.skepsun.kototoro.core.library.DesktopLanLocalLink
import org.skepsun.kototoro.core.library.DesktopLanPeerSession
import org.skepsun.kototoro.core.library.LanProgressImportResult
import org.skepsun.kototoro.core.library.LibraryLanProgressSync
import org.skepsun.kototoro.core.ui.buttons.Button
import org.skepsun.kototoro.core.ui.buttons.OutlinedButton
import org.skepsun.kototoro.core.ui.settings.SettingsActionRow
import org.skepsun.kototoro.core.ui.settings.SettingsGroup
import org.skepsun.kototoro.core.ui.settings.SettingsSectionHeader
import org.skepsun.kototoro.desktop.runtime.DesktopNsfwTarget
import org.skepsun.kototoro.desktop.runtime.isNsfwSource
import org.jetbrains.skia.Image as SkiaImage

@Composable
internal fun DesktopLanSyncSettings(controller: DesktopController, enabled: Boolean) {
    val native = remember { DesktopLanNative.installed() }
    val available by produceState(false, native) { value = withContext(Dispatchers.IO) { native.available() } }
    DesktopLanEntry(
        experimental = available,
        loadNative = native::load,
        enabled = enabled,
        openSession = {
            val desktop = controller.session
            DesktopLanIdentity.open(desktop.storage.paths.root) { keys, pass, grants ->
                DesktopLanPeerSession(keys, pass, grants, "Kototoro Desktop",
                    LibraryLanProgressSync(desktop.storage.database) { name ->
                        val listing = desktop.sourceListings().singleOrNull { it.source.name == name }
                            ?: return@LibraryLanProgressSync null
                        listing.siteUrl ?: desktop.sources.describe(name).takeIf { it.source.name == name }?.homepage
                    }) {
                    val disabled = desktop.disabledSources()
                    val hideAdult = controller.state.value.sourceSettings.hidesNsfw(DesktopNsfwTarget.SOURCES)
                    val overrides = desktop.sourceNsfwOverrides()
                    desktop.sourceListings().filterNot { it.source.name in disabled || (hideAdult && it.isNsfwSource(overrides)) }
                        .mapTo(mutableSetOf()) { it.source.name }
                }
            }
        },
        refresh = { controller.refreshAfterDriveSync() },
    )
}

@Composable
internal fun DesktopLanEntry(
    experimental: Boolean,
    enabled: Boolean,
    openSession: () -> DesktopLanPeerSession,
    refresh: suspend () -> Unit,
    loadNative: () -> Unit = { DesktopLanNative.installed().load() },
) {
    if (!experimental) return
    var open by remember { mutableStateOf(false) }
    SettingsSectionHeader(AndroidStrings["lan_pairing_experimental"])
    SettingsGroup {
        SettingsActionRow(AndroidStrings["lan_sync_devices"], summary = AndroidStrings["lan_sync_drive_notice"]) {
            Button(onClick = { open = true }, enabled = enabled, modifier = Modifier.testTag("desktop-lan-open")) {
                Text(AndroidStrings["lan_sync_devices"])
            }
        }
    }
    if (open) DesktopLanDialog(openSession, refresh, loadNative) { open = false }
}

private enum class LanEditor { Code, Qr, Sync, Forget }
private class PendingConsent(val name: String, val answer: CompletableDeferred<Boolean>)

@Composable
private fun DesktopLanDialog(
    openSession: () -> DesktopLanPeerSession,
    refresh: suspend () -> Unit,
    loadNative: () -> Unit,
    close: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var session by remember { mutableStateOf<DesktopLanPeerSession?>(null) }
    var interfaces by remember { mutableStateOf(emptyList<DesktopLanLocalLink>()) }
    var selectedLink by remember { mutableStateOf<DesktopLanLocalLink?>(null) }
    var peers by remember { mutableStateOf(emptyList<String>()) }
    var selectedPeer by remember { mutableStateOf<String?>(null) }
    var editor by remember { mutableStateOf<LanEditor?>(null) }
    var includeWorks by remember(selectedPeer) { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }
    var invitation by remember { mutableStateOf<DesktopLanPeerSession.Invite?>(null) }
    var nearby by remember { mutableStateOf<List<DesktopLanDiscovery.Candidate>?>(null) }
    var finding by remember { mutableStateOf(false) }
    var endpoint by remember { mutableStateOf<Pair<String, Int>?>(null) }
    var pending by remember { mutableStateOf<PendingConsent?>(null) }
    var address by remember { mutableStateOf("") }
    var port by remember { mutableStateOf("") }
    var invitationId by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var qr by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var report by remember { mutableStateOf<LanProgressImportResult?>(null) }
    var loading by remember { mutableStateOf(true) }

    fun clearInputs() {
        code = ""; qr = ""; invitationId = ""; address = ""; port = ""
    }

    LaunchedEffect(Unit) {
        try {
            val current = withContext(Dispatchers.IO) { openSession() }
            interfaces = withContext(Dispatchers.IO) { DesktopLanLocalLink.available() }
            selectedLink = interfaces.singleOrNull()
            peers = current.pairedPins()
            session = current
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { message = "lan_sync_failed" }
        finally { loading = false }
    }

    suspend fun consent(name: String): Boolean {
        // Display text supplied by the approved channel, never use it as a routing identity.
        val decision = PendingConsent(name, CompletableDeferred())
        pending = decision
        return try { decision.answer.await() } finally { pending = null }
    }

    fun runStep(pairing: Boolean = false, block: suspend () -> Unit) {
        if (job != null) return
        report = null
        message = null
        job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                if (pairing) withContext(Dispatchers.IO) { loadNative() }
                block()
            } catch (_: UnsatisfiedLinkError) { message = "lan_pairing_no_engine" }
            catch (_: TimeoutCancellationException) { message = "lan_sync_failed" }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { message = "lan_sync_failed" }
            finally {
                invitation = null
                endpoint = null
                finding = false
                pending = null
                job = null
                clearInputs()
            }
        }
        job?.start()
    }

    suspend fun complete(result: LanProgressImportResult) {
        report = result
        editor = null
        if (result.changed > 0) refresh()
    }

    suspend fun paired(active: DesktopLanPeerSession, success: Boolean) {
        message = if (success) "lan_pairing_complete" else "lan_pairing_failed"
        if (success) {
            peers = active.pairedPins()
            editor = null
        }
    }

    suspend fun showInvitation(active: DesktopLanPeerSession, link: DesktopLanLocalLink) {
        var registration: Closeable? = null
        try {
            paired(active, active.showInvite(link, { next ->
                invitation = next
                // Multicast can be unavailable; display the manual details regardless.
                withContext(Dispatchers.IO + NonCancellable) {
                    registration = try {
                        DesktopLanDiscovery.advertise(link, next.id, next.port)
                    } catch (_: Exception) { null }
                }
            }, { consent(it.name) }))
        } finally {
            withContext(Dispatchers.IO + NonCancellable) { runCatching { registration?.close() } }
        }
    }

    suspend fun acceptSync(active: DesktopLanPeerSession, link: DesktopLanLocalLink, peer: String) {
        var registration: Closeable? = null
        try {
            complete(active.listenSync(link, peer, includeWorks) { host, p ->
                endpoint = host to p
                withContext(Dispatchers.IO + NonCancellable) {
                    registration = try {
                        DesktopLanDiscovery.advertise(link, active.newSyncHint(peer), p, sync = true)
                    } catch (_: Exception) { null } // Manual address still works when multicast is blocked.
                }
            })
        } finally {
            withContext(Dispatchers.IO + NonCancellable) { runCatching { registration?.close() } }
        }
    }

    AlertDialog(
        onDismissRequest = close,
        title = { Text(AndroidStrings["lan_pairing_experimental"]) },
        text = {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 465.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val active = session
                val link = selectedLink
                val peer = selectedPeer
                val approval = pending
                val invite = invitation
                val listening = endpoint
                message?.let { Text(AndroidStrings[it]) }
                report?.let {
                    Text(lanText("lan_sync_summary", it.changed, it.unchanged, it.addedWorks))
                    if (it.skipped > 0) {
                        Text(lanText("lan_sync_unmatched", it.missingWork, it.unavailableSource, it.ambiguousWork))
                    }
                }
                when {
                    loading -> Text(AndroidStrings["lan_sync_loading"])
                    approval != null -> {
                        Text(lanText("lan_pairing_confirm_name", approval.name))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton({ approval.answer.complete(false) }) { Text(AndroidStrings["lan_pairing_decline"]) }
                            Button({ approval.answer.complete(true) }) { Text(AndroidStrings["lan_pairing_accept"]) }
                        }
                    }
                    invite != null -> {
                        Text(invite.code)
                        val image = remember(invite) { desktopLanQr(invite.qrText) }
                        Image(image, AndroidStrings["lan_pairing_qr"], modifier = Modifier.size(144.dp))
                        Text(lanText("lan_pairing_manual_details", invite.address, invite.port, invite.id))
                    }
                    listening != null -> {
                        Text(lanText("lan_sync_endpoint", listening.first, listening.second))
                        Text(AndroidStrings["lan_sync_incoming"])
                    }
                    job != null -> Text(AndroidStrings[if (finding) "lan_sync_finding" else "lan_sync_wait"])
                    active != null -> {
                        Text(lanText("lan_sync_this_device", active.localLabel))
                        if (peer != null && editor != LanEditor.Forget) {
                            Row(
                                modifier = Modifier.fillMaxWidth().toggleable(includeWorks, role = Role.Checkbox) { includeWorks = it },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(checked = includeWorks, onCheckedChange = null)
                                Text(AndroidStrings["lan_sync_with_works"])
                            }
                            Text(AndroidStrings["lan_sync_works_hint"])
                        }
                        LanMenu(link?.let { "${it.interfaceName} · ${it.address}" } ?: AndroidStrings["lan_pairing_one_network"],
                            interfaces, { "${it.interfaceName} · ${it.address}" }) {
                                selectedLink = it; nearby = null; editor = null; clearInputs()
                            }
                        LanMenu(peer?.let { lanText("lan_sync_peer", it.take(12)) } ?: AndroidStrings["lan_sync_devices"],
                            peers, { lanText("lan_sync_peer", it.take(12)) }) { selectedPeer = it; editor = null; clearInputs() }
                        if (peers.isEmpty()) Text(AndroidStrings["lan_sync_no_devices"])
                        Text(AndroidStrings["lan_pairing_trust"])
                        when (editor) {
                            LanEditor.Forget -> if (peer != null) {
                                Text(lanText("lan_sync_forget_prompt", peer.take(12)))
                                Button({ runStep { active.forget(peer); peers = active.pairedPins(); selectedPeer = null; editor = null } }) {
                                    Text(AndroidStrings["lan_sync_forget"])
                                }
                            }
                            LanEditor.Code, LanEditor.Qr, LanEditor.Sync -> {
                                OutlinedTextField(address, { address = it.take(15) }, singleLine = true,
                                    label = { Text(AndroidStrings["lan_pairing_ipv4"]) })
                                OutlinedTextField(port, { port = it.filter { c -> c in '0'..'9' }.take(5) }, singleLine = true,
                                    label = { Text(AndroidStrings["lan_pairing_port"]) })
                                if (editor == LanEditor.Code) {
                                    OutlinedTextField(invitationId, { invitationId = it.take(32) }, singleLine = true,
                                        label = { Text(AndroidStrings["lan_pairing_invite_id"]) })
                                    OutlinedTextField(code, { code = it.filter { c -> c in '0'..'9' }.take(6) }, singleLine = true,
                                        visualTransformation = PasswordVisualTransformation(),
                                        label = { Text(AndroidStrings["lan_pairing_code"]) })
                                } else if (editor == LanEditor.Qr) {
                                    OutlinedTextField(qr, { qr = it.take(100) }, singleLine = true,
                                        visualTransformation = PasswordVisualTransformation(),
                                        label = { Text(AndroidStrings["lan_pairing_qr_text"]) })
                                }
                                val number = port.toIntOrNull()?.takeIf { it in 1..65535 }
                                val step = editor
                                val valid = link != null && number != null && address.isNotBlank() && when (step) {
                                    LanEditor.Code -> invitationId.length == 32 && code.length == 6
                                    LanEditor.Qr -> qr.isNotBlank()
                                    LanEditor.Sync -> peer != null
                                    else -> false
                                }
                                if (link != null && number != null) {
                                    Button(onClick = {
                                        val host = address; val id = invitationId; val input = code; val qrText = qr
                                        runStep(pairing = step != LanEditor.Sync) {
                                            when (step) {
                                                LanEditor.Code -> paired(active, active.pairWithCode(link, host, number, id, input, { consent(it.name) }))
                                                LanEditor.Qr -> paired(active, active.pairWithQr(link, host, number, qrText, { consent(it.name) }))
                                                LanEditor.Sync -> complete(active.connectSync(link, requireNotNull(peer), host, number, includeWorks))
                                                else -> Unit
                                            }
                                        }
                                    }, enabled = valid) {
                                        Text(AndroidStrings[when (step) {
                                            LanEditor.Code -> "lan_pairing_join_code"
                                            LanEditor.Qr -> "lan_pairing_join_qr"
                                            else -> "lan_sync_connect_now"
                                        }])
                                    }
                                }
                            }
                            null -> {
                                if (link != null) {
                                    Button({ nearby = null; runStep(pairing = true) { showInvitation(active, link) } }) {
                                        Text(AndroidStrings["lan_pairing_show_invite"])
                                    }
                                    OutlinedButton({
                                        nearby = null
                                        runStep {
                                            nearby = try {
                                                runInterruptible(Dispatchers.IO) { DesktopLanDiscovery.browse(link) }
                                            } catch (e: CancellationException) { throw e }
                                            catch (_: Exception) { emptyList() }
                                        }
                                    }, modifier = Modifier.testTag("desktop-lan-find")) {
                                        Text(AndroidStrings["lan_pairing_find"])
                                    }
                                    nearby?.let { candidates ->
                                        if (candidates.isEmpty()) Text(AndroidStrings["lan_pairing_scan_no_match"])
                                        else LanMenu(AndroidStrings["lan_pairing_find"], candidates, { it.name }) {
                                            address = it.address
                                            port = it.port.toString()
                                            invitationId = it.id
                                            nearby = null
                                            editor = LanEditor.Code
                                        }
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        OutlinedButton({ editor = LanEditor.Code }) { Text(AndroidStrings["lan_pairing_join_code"]) }
                                        OutlinedButton({ editor = LanEditor.Qr }) { Text(AndroidStrings["lan_pairing_join_qr"]) }
                                    }
                                    if (peer != null) {
                                        Text(AndroidStrings["lan_sync_steps"])
                                        Button({
                                            runStep {
                                                finding = true
                                                val match = runInterruptible(Dispatchers.IO) {
                                                    DesktopLanDiscovery.browse(link, sync = true)
                                                        .singleOrNull { active.matchesSyncHint(it.id, peer) }
                                                }
                                                if (match == null) message = "lan_sync_no_match"
                                                else complete(active.connectSync(link, peer, match.address, match.port, includeWorks))
                                            }
                                        }, modifier = Modifier.testTag("desktop-lan-sync-find")) {
                                            Text(AndroidStrings["lan_sync_find"])
                                        }
                                        OutlinedButton({ runStep { acceptSync(active, link, peer) } }) {
                                            Text(AndroidStrings["lan_sync_ready"])
                                        }
                                        OutlinedButton({ editor = LanEditor.Sync }) { Text(AndroidStrings["lan_sync_enter_endpoint"]) }
                                    }
                                }
                                if (peer != null) OutlinedButton({ editor = LanEditor.Forget }) { Text(AndroidStrings["lan_sync_forget"]) }
                            }
                        }
                        if (editor != null) OutlinedButton({ editor = null; clearInputs() }) { Text(desktopText("common.cancel")) }
                    }
                }
            }
        },
        confirmButton = { OutlinedButton(close) { Text(desktopText("common.cancel")) } },
    )
}

@Composable
private fun <T> LanMenu(value: String, choices: List<T>, label: (T) -> String, choose: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Column {
        OutlinedButton({ expanded = true }, enabled = choices.isNotEmpty()) { Text(value) }
        DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            for (option in choices) DropdownMenuItem(
                text = { Text(label(option)) }, onClick = { expanded = false; choose(option) },
            )
        }
    }
}

private fun lanText(key: String, vararg args: Any?): String = AndroidStrings.format(key, *args)

private fun desktopLanQr(text: String): ImageBitmap {
    val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 192, 192)
    val image = BufferedImage(matrix.width, matrix.height, BufferedImage.TYPE_INT_RGB)
    try {
        for (y in 0 until matrix.height) for (x in 0 until matrix.width) {
            image.setRGB(x, y, if (matrix[x, y]) 0 else 0xffffff)
        }
        val encoded = ByteArrayOutputStream().also { ImageIO.write(image, "png", it) }.toByteArray()
        return SkiaImage.makeFromEncoded(encoded).use { it.toComposeImageBitmap() }
    } finally { image.flush() }
}
