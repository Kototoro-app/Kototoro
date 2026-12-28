package org.skepsun.kototoro.backups.ui.periodical

import androidx.lifecycle.viewModelScope
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.skepsun.kototoro.backups.ui.webdav.FakeWebDavServer
import org.skepsun.kototoro.backups.ui.webdav.WebDavTestDevice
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
    fun `clearing deletes the backups that were on screen and none uploaded since`() = runBlocking {
        val device = WebDavTestDevice(server, directory, dataVersion = 1)
        server.putBackup(1, listOf("seen"))
        val seen = device.uploader.listAllBackupFiles()
        val viewModel = PeriodicalBackupSettingsViewModel(
            device.settings, mockk(relaxed = true), device.uploader, device.uploads, device.manualRestore, device.state,
            mockk(relaxed = true), device.repository, mockk(relaxed = true), mockk(relaxed = true), device.context,
        )
        try {
            viewModel.webDavRemoteBackups.value = seen.map { WebDavRemoteBackupState(it) }
            val late = server.putBackup(2, listOf("late"))

            viewModel.clearWebDavRemoteBackups(seen)

            withTimeout(30_000) { viewModel.webDavRemoteBackups.first { it.isEmpty() } }
            assertEquals(listOf(late), server.names)
        } finally {
            (viewModel.viewModelScope.coroutineContext[Job])?.cancelAndJoin()
        }
    }
}
