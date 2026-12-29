package org.skepsun.kototoro.extensions.install

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import androidx.core.content.FileProvider
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import java.io.File
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.jupiter.api.Assertions.assertEquals

/**
 * The real [SystemPackageInstaller], and with it the rule that only one session can be active, on a faked platform.
 * [reportInstalled] is what the system does when a package gets installed.
 */
internal class SystemInstallerFixture : AutoCloseable {

    private val receivers = CopyOnWriteArrayList<BroadcastReceiver>()
    private val installedVersions = ConcurrentHashMap<String, Int>()
    private val apkDir = Files.createTempDirectory("system-installer").toFile()
    private val resources = ConcurrentHashMap<SystemPackageInstallSession, Pair<File, BroadcastReceiver>>()

    private val packages = mockk<PackageManager> {
        every { getPackageInfo(any<String>(), any<Int>()) } answers {
            val version = installedVersions[firstArg<String>()] ?: throw PackageManager.NameNotFoundException()
            @Suppress("DEPRECATION")
            PackageInfo().apply { versionCode = version }
        }
    }
    private val context = mockk<Context>(relaxed = true) {
        every { packageManager } returns packages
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

    @Synchronized
    fun createSession(packageName: String, version: Long = 2): SystemPackageInstallSession {
        val apk = File.createTempFile("apk-$packageName-", ".apk", apkDir)
        return installer.createSession(apk, packageName, version).also { resources[it] = apk to receivers.last() }
    }

    fun reportInstalled(packageName: String, version: Int = 2) {
        setInstalledVersion(packageName, version)
        broadcast(packageName)
    }

    /** Without [broadcast], as the package manager and its broadcast are not in step on every device. */
    fun setInstalledVersion(packageName: String, version: Int) {
        installedVersions[packageName] = version
    }

    fun broadcast(packageName: String) {
        val intent = mockk<Intent> { every { data?.schemeSpecificPart } returns packageName }
        receivers.forEach { it.onReceive(context, intent) }
    }

    /** An open session needs its APK and its receiver; a closed one must leave neither behind. */
    fun assertOpen(isOpen: Boolean, session: SystemPackageInstallSession) {
        val (apk, receiver) = resources.getValue(session)
        assertEquals(
            Triple(isOpen, isOpen, isOpen),
            Triple(!session.isClosed(), apk.exists(), receiver in receivers),
            "session open, APK exists, receiver registered",
        )
    }

    override fun close() {
        unmockkStatic(FileProvider::class)
        apkDir.deleteRecursively()
    }

    private fun register(receiver: BroadcastReceiver): Intent? {
        receivers += receiver
        return null
    }
}
