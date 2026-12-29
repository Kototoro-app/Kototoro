package org.skepsun.kototoro.extensions.install

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.skepsun.kototoro.BuildConfig

/**
 * Installs APKs with the system installer, one session at a time.
 *
 * The end of a session and the return of its installer are separate events: the package broadcast ends the session
 * while its installer still shows "Done". The return names no package, so installers are matched by the order they
 * were opened in: they lie on top of each other in the task that opened them, and the one on top returns first.
 * Other tasks (a repository link opened from a browser gets its own) are independent of that order.
 */
@Singleton
class SystemPackageInstaller @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val state = MutableStateFlow(InstallerState())

    /** The session becomes active, replacing any other, only with [SystemPackageInstallSession.awaitUserAction]. */
    fun createSession(
        apkFile: File,
        expectedPackageName: String,
        expectedVersionCode: Long,
    ): SystemPackageInstallSession {
        val closed = CompletableDeferred<Unit>()
        lateinit var installSession: SystemPackageInstallSession
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.data?.schemeSpecificPart == expectedPackageName) {
                    installSession.onPackageChanged()
                }
            }
        }

        fun cleanUp() {
            if (closed.complete(Unit)) {
                runCatching { context.unregisterReceiver(receiver) }
                apkFile.delete()
                onSessionClosed(installSession)
            }
        }

        val apkUri = FileProvider.getUriForFile(context, "${BuildConfig.APPLICATION_ID}.files", apkFile)
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(apkUri, APK_MIME_TYPE)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true)
        }
        installSession = SystemPackageInstallSession(
            intent = installIntent,
            closed = closed,
            isExpectedVersionInstalled = {
                isInstalledVersionSatisfied(
                    installedVersion = context.installedVersionCode(expectedPackageName),
                    expectedVersion = expectedVersionCode,
                )
            },
            onActivate = { activate(installSession) },
            onClose = ::cleanUp,
        )

        try {
            ContextCompat.registerReceiver(
                context,
                receiver,
                IntentFilter().apply {
                    addAction(Intent.ACTION_PACKAGE_ADDED)
                    addAction(Intent.ACTION_PACKAGE_REPLACED)
                    addDataScheme("package")
                },
                // Package broadcasts can originate from privileged OEM package manager processes.
                ContextCompat.RECEIVER_EXPORTED,
            )
            return installSession
        } catch (error: Throwable) {
            cleanUp()
            throw error
        }
    }

    /**
     * Makes [session] the active one once no other is and the installer opened last has returned, instead of
     * replacing it. Returns early when the package of [session] gets installed meanwhile.
     *
     * Neither event is certain: a session only ends while its owner awaits it, and a return is lost with its activity.
     * So each one waited for has a time limit of its own, after which that one, and no other, is given up.
     */
    suspend fun awaitTurn(session: SystemPackageInstallSession) = coroutineScope {
        val installed = launch { session.awaitInstalled() }
        while (true) {
            val blocker = activateUnlessBlocked(session) ?: break
            withTimeoutOrNull(blocker.limitMs) {
                merge(
                    state.map { it.blocker != blocker },
                    flow {
                        session.awaitClosed()
                        emit(true)
                    },
                ).first { it }
            } ?: giveUp(blocker)
        }
        installed.cancel()
    }

    /** The installer for [intent] is open in the task [taskId] now, whether or not its session is still active. */
    @Synchronized
    fun onInstallerOpened(intent: Intent, taskId: Int) {
        state.update { it.copy(opened = it.opened + OpenedInstaller(intent, taskId)) }
    }

    /** The installer for [intent] could not be opened, so it will not return. */
    @Synchronized
    fun onInstallerLaunchFailed(intent: Intent) = notifyReturned(intent)

    /** The installer opened last in the task [taskId] has returned, whether or not it installed anything. */
    @Synchronized
    fun onInstallerActivityReturned(taskId: Int) {
        val returned = state.value.opened.lastOrNull { it.taskId == taskId } ?: return
        state.update { it.copy(opened = it.opened - returned, givenUp = it.givenUp - returned.intent) }
        notifyReturned(returned.intent)
    }

    private fun notifyReturned(intent: Intent) {
        state.value.active?.takeIf { it.intent === intent }?.notifyInstallerReturned()
    }

    @Synchronized
    private fun onSessionClosed(session: SystemPackageInstallSession) {
        state.update { if (it.active === session) it.copy(active = null) else it }
    }

    @Synchronized
    private fun activate(session: SystemPackageInstallSession) {
        val current = state.value.active
        if (current === session || session.isClosed()) return
        current?.cancel()
        state.update { it.copy(active = session) }
    }

    /** @return what [session] has to wait for, or null when it is active or needs no installer any more */
    @Synchronized
    private fun activateUnlessBlocked(session: SystemPackageInstallSession): Blocker? {
        if (session.isClosed() || state.value.active === session) return null
        return state.value.blocker.also { if (it == null) activate(session) }
    }

    @Synchronized
    private fun giveUp(blocker: Blocker) {
        // Somebody else may have become the blocker right at the time limit.
        if (state.value.blocker != blocker) return
        state.update { it.copy(givenUp = it.givenUp + blocker.intent) }
        blocker.session?.cancel()
    }

    private data class InstallerState(
        /** The session the user is asked to install. */
        val active: SystemPackageInstallSession? = null,
        /** Installers that have not returned yet, the one opened last at the end. */
        val opened: List<OpenedInstaller> = emptyList(),
        /** Part of [opened] nobody waits for any more, still kept to recognise a late return. */
        val givenUp: Set<Intent> = emptySet(),
    ) {
        val blocker: Blocker?
            get() = active?.let { Blocker(it.intent, it, ABANDONED_SESSION_LIMIT_MS) }
                ?: opened.lastOrNull { it.intent !in givenUp }
                    ?.let { Blocker(it.intent, null, INSTALLER_RETURN_LIMIT_MS) }
    }

    private data class OpenedInstaller(val intent: Intent, val taskId: Int)

    /** An active [session], or without one only the installer for [intent] left on the screen. */
    private data class Blocker(val intent: Intent, val session: SystemPackageInstallSession?, val limitMs: Long)
}

class SystemPackageInstallSession internal constructor(
    internal val intent: Intent,
    private val closed: Deferred<Unit>,
    private val isExpectedVersionInstalled: () -> Boolean,
    private val onActivate: () -> Unit,
    private val onClose: () -> Unit,
) {
    private val completion = CompletableDeferred<Unit>()
    private val installerReturned = CompletableDeferred<Unit>()
    private val packageChanges = MutableStateFlow(0)

    internal fun isClosed(): Boolean = closed.isCompleted

    /** The installer to open, or null when the package has been installed in the meantime. */
    suspend fun awaitUserAction(): Intent? {
        onActivate()
        return intent.takeUnless { isClosed() }
    }

    /** For an owner that gives up before opening the installer; otherwise [awaitCompletion] closes the session. */
    fun close() {
        onClose()
    }

    suspend fun awaitCompletion() {
        try {
            withTimeout(MAX_INSTALL_DURATION_MS) {
                val installed = launch { awaitInstalled() }
                // Prefer package broadcasts, then verify the installed version when the installer returns.
                select<Unit> {
                    completion.onAwait { Unit }
                    installerReturned.onAwait {
                        withTimeout(INSTALLER_RETURN_GRACE_PERIOD_MS) { pollExpectedVersion() }
                    }
                }
                installed.cancel()
            }
        } catch (error: TimeoutCancellationException) {
            throw CancellationException("Package installation was cancelled or did not finish", error)
        } finally {
            onClose()
        }
    }

    /** The broadcast does not tell the version, and something else may have installed one below the expected. */
    internal fun onPackageChanged() {
        if (isExpectedVersionInstalled()) finish() else packageChanges.update { it + 1 }
    }

    /** Finishes the session if the package manager lags behind its own broadcast; any other version changes nothing. */
    internal suspend fun awaitInstalled() {
        packageChanges.first { changes ->
            changes > 0 && withTimeoutOrNull(BROADCAST_RECHECK_MS) { pollExpectedVersion() } != null
        }
        finish()
    }

    private fun finish() {
        completion.complete(Unit)
        onClose()
    }

    private suspend fun pollExpectedVersion() {
        while (!isExpectedVersionInstalled()) {
            delay(INSTALLED_VERSION_POLL_INTERVAL_MS)
        }
    }

    internal suspend fun awaitClosed() = closed.await()

    internal fun notifyInstallerReturned() {
        installerReturned.complete(Unit)
    }

    internal fun cancel() {
        completion.completeExceptionally(CancellationException("Package installation was superseded"))
        onClose()
    }
}

private const val APK_MIME_TYPE = "application/vnd.android.package-archive"
private const val INSTALLED_VERSION_POLL_INTERVAL_MS = 200L
private const val INSTALLER_RETURN_GRACE_PERIOD_MS = 10_000L
private const val MAX_INSTALL_DURATION_MS = 5 * 60_000L

/** How long the version is looked up after a package broadcast. */
private const val BROADCAST_RECHECK_MS = 10_000L

/** Longer than any session lasts whose owner awaits it. */
private const val ABANDONED_SESSION_LIMIT_MS = MAX_INSTALL_DURATION_MS + INSTALLER_RETURN_GRACE_PERIOD_MS

/** How long the installer of a finished session may stay open before the next one is opened on top of it. */
private const val INSTALLER_RETURN_LIMIT_MS = 30_000L

internal fun isInstalledVersionSatisfied(installedVersion: Long?, expectedVersion: Long): Boolean {
    return installedVersion != null && installedVersion >= expectedVersion
}

@Suppress("DEPRECATION")
private fun Context.installedVersionCode(packageName: String): Long? {
    return runCatching {
        PackageInfoCompat.getLongVersionCode(packageManager.getPackageInfo(packageName, 0))
    }.getOrNull()
}
