package org.skepsun.kototoro.backups.ui.periodical

import androidx.lifecycle.viewModelScope
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.skepsun.kototoro.R
import org.skepsun.kototoro.backups.domain.AutoSyncMethodSwitch
import org.skepsun.kototoro.backups.ui.webdav.FakeWebDavServer
import org.skepsun.kototoro.backups.ui.webdav.WebDavConnection
import org.skepsun.kototoro.backups.ui.webdav.WebDavTestDevice
import org.skepsun.kototoro.core.prefs.AppSettings
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class PeriodicalBackupSettingsViewModelTest {

    @TempDir
    lateinit var directory: File

    private val server = FakeWebDavServer()

    @BeforeEach
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
        server.close()
    }

    @Test
    fun `clearing deletes the backups that were on screen and none uploaded since`() = test { viewModel ->
        server.putBackup(1, listOf("seen"))
        viewModel.list()
        val seen = viewModel.webDavRemoteBackups.value.map { it.file }
        val late = server.putBackup(2, listOf("late"))

        viewModel.clearWebDavRemoteBackups(seen)

        viewModel.webDavRemoteBackups.first { it.isEmpty() }
        assertEquals(listOf(late), server.names)
    }

    @Test
    fun `the list is emptied when the connection is changed`() = test { viewModel ->
        server.putBackup(1, listOf("on-first"))
        viewModel.list()
        device.serverUrl = "https://second.test/"
        device.changes.emit(AppSettings.KEY_BACKUP_WEBDAV_URL)
        viewModel.webDavRemoteBackups.first { it.isEmpty() }
    }

    @Test
    fun `nothing is deleted from another server than the listed one`() = test { viewModel ->
        FakeWebDavServer().use { second ->
            second.put(server.putBackup(1, listOf("on-first")), FakeWebDavServer.archive(listOf("on-second")))
            for (delete in listOf<(List<BackupFileInfo>) -> Unit>(
                viewModel::clearWebDavRemoteBackups,
                { viewModel.deleteWebDavRemoteBackup(it.single()) },
            )) {
                device.serverUrl = server.url
                viewModel.list()
                val listed = viewModel.webDavRemoteBackups.value.map { it.file }
                // The confirmation was already open, so the emptied list does not help.
                device.serverUrl = second.url
                delete(listed)

                viewModel.webDavRemoteBackups.first { it.isEmpty() }
                viewModel.isWebDavRemoteBackupBusy.first { !it }
                var message = 0
                viewModel.onActionDone.first { it != null }?.consume { message = it.stringResId }
                assertEquals(R.string.webdav_remote_backups_outdated, message)
                assertEquals(1, second.names.size)
                assertEquals(1, server.names.size)
                assertEquals(emptyList<String>(), second.requests)
            }
        }
    }

    @Test
    fun `backups are inspected on the server that listed them`() = test { viewModel ->
        FakeWebDavServer().use { second ->
            repeat(2) { server.putBackup(it + 1, listOf("on-first")) }
            server.names.forEach { second.put(it, byteArrayOf(1)) }
            server.intercept = { method, _ ->
                if (method == "GET" && device.serverUrl == server.url) {
                    device.serverUrl = second.url
                    viewModel.refreshWebDavRemoteBackups()
                    runBlocking { viewModel.webDavRemoteBackups.first { it.isNotEmpty() && it.isListedNow() } }
                }
                null
            }
            val jobs = viewModel.viewModelScope.coroutineContext.job.children.toSet()
            viewModel.refreshWebDavRemoteBackups(inspectPayloads = true)
            (viewModel.viewModelScope.coroutineContext.job.children.toSet() - jobs).forEach { it.join() }

            assertEquals(2, server.requests.count { it.startsWith("GET") })
            assertEquals(0, second.requests.count { it.startsWith("GET") })
            val shown = viewModel.webDavRemoteBackups.value
            assertEquals(second.names.toSet(), shown.mapTo(HashSet()) { it.file.name }, "the later list stays")
            assertTrue(shown.isListedNow())
        }
    }

    private fun List<WebDavRemoteBackupState>.isListedNow() =
        all { it.file.directoryId == WebDavConnection(device.settings).directoryId }

    private lateinit var device: WebDavTestDevice

    private suspend fun PeriodicalBackupSettingsViewModel.list() {
        refreshWebDavRemoteBackups()
        webDavRemoteBackups.first { it.isNotEmpty() }
        isWebDavRemoteBackupBusy.first { !it }
    }

    private fun test(block: suspend (PeriodicalBackupSettingsViewModel) -> Unit) = runBlocking {
        device = WebDavTestDevice(server, directory, dataVersion = 1)
        val viewModel = PeriodicalBackupSettingsViewModel(
            device.settings, mockk(relaxed = true), device.uploader, device.uploads, device.manualRestore, device.state,
            mockk(relaxed = true), device.repository,
            AutoSyncMethodSwitch(device.settings, mockk(relaxed = true), mockk(relaxed = true)), device.context,
        )
        try {
            withTimeout(30_000) { block(viewModel) }
        } finally {
            (viewModel.viewModelScope.coroutineContext[Job])?.cancelAndJoin()
        }
    }
}
