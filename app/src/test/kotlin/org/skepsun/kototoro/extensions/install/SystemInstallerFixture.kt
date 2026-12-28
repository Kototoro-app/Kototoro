package org.skepsun.kototoro.extensions.install

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The real [SystemPackageInstaller], and with it the rule that only one session can be active, on a faked platform.
 * [reportInstalled] is the system's package broadcast.
 */
internal class SystemInstallerFixture : AutoCloseable {

    private val receivers = CopyOnWriteArrayList<BroadcastReceiver>()
    private val context = mockk<Context>(relaxed = true) {
        every { registerReceiver(any(), any()) } answers { register(firstArg()) }
        every { registerReceiver(any(), any(), any<Int>()) } answers { register(firstArg()) }
        every { registerReceiver(any(), any(), any(), any()) } answers { register(firstArg()) }
        every { registerReceiver(any(), any(), any(), any(), any<Int>()) } answers { register(firstArg()) }
        every { unregisterReceiver(any()) } answers { receivers.remove(firstArg<BroadcastReceiver>()) }
    }
    val installer = SystemPackageInstaller(context)

    init {
        mockkStatic(FileProvider::class)
        every { FileProvider.getUriForFile(any(), any(), any()) } returns mockk()
    }

    fun createSession(packageName: String): SystemPackageInstallSession = installer.createSession(
        apkFile = File("missing-$packageName.apk"),
        expectedPackageName = packageName,
        expectedVersionCode = 2,
    )

    fun reportInstalled(packageName: String) {
        val intent = mockk<Intent> { every { data?.schemeSpecificPart } returns packageName }
        receivers.forEach { it.onReceive(context, intent) }
    }

    override fun close() = unmockkStatic(FileProvider::class)

    private fun register(receiver: BroadcastReceiver): Intent? {
        receivers += receiver
        return null
    }
}
