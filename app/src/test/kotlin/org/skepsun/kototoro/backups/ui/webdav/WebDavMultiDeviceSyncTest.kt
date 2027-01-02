package org.skepsun.kototoro.backups.ui.webdav

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.skepsun.kototoro.R
import org.skepsun.kototoro.backups.data.BackupRepository
import org.skepsun.kototoro.backups.domain.BackupSection
import org.skepsun.kototoro.backups.domain.ownRemoteNamespace
import org.skepsun.kototoro.backups.ui.periodical.RemoteNamespace
import java.io.File

/** Several devices sharing one WebDAV directory. Runs in both flavors, each under its own file names. */
class WebDavMultiDeviceSyncTest {

    @TempDir
    lateinit var directory: File

    private val server = FakeWebDavServer()

    @AfterEach
    fun tearDown() = server.close()

    private fun device(
        name: String,
        vararg works: String,
        dataVersion: Int,
        retention: Int = 1,
        autoRestore: Boolean = true,
        upload: Boolean = true,
        uploadDue: Boolean = true,
        localCopy: Boolean = false,
        telegram: Boolean = false,
    ) = WebDavTestDevice(
        server, File(directory, name), works = works, dataVersion = dataVersion, retention = retention,
        isAutoRestoreEnabled = autoRestore, isUploadEnabled = upload, isUploadDue = uploadDue, keepsLocalCopy = localCopy,
        sendsToTelegram = telegram,
    )

    private fun test(block: suspend () -> Unit) = runBlocking { withTimeout(60_000) { block() } }

    // region Stale data must not replace newer data

    @Test
    fun `a device with old data merges the newer backup before it uploads`() = test {
        val a = device("a", "shared", "new-on-a", dataVersion = 11)
        val b = device("b", "shared", "only-on-b", dataVersion = 8)
        a.uploadNow()

        b.periodicalBackup()
        b.autoRestore()

        assertTrue("new-on-a" in b.library)
        assertEquals(setOf("shared", "new-on-a", "only-on-b"), server.everything())
        assertEquals(1, server.names.size)
    }

    @Test
    fun `the order in which the two startup jobs run does not matter and there is one upload`() = test {
        val a = device("a", "new-on-a", dataVersion = 11)
        val b = device("b", "only-on-b", dataVersion = 8)
        a.uploadNow()
        server.requests.clear()

        b.autoRestore()
        b.periodicalBackup()
        b.autoRestore()

        assertEquals(setOf("new-on-a", "only-on-b"), server.library(server.newest()))
        assertEquals(1, server.requests.count { it.startsWith("PUT") })
    }

    @Test
    fun `a backup that arrives between the merge and the upload is merged too`() = test {
        server.putBackup(12, listOf("first"))
        val b = device("b", "only-on-b", dataVersion = 8)
        var snapshots = 0
        b.onSnapshot = { if (++snapshots == 1) server.putBackup(13, listOf("late")) }

        b.autoRestore()

        assertEquals(2, snapshots)
        assertEquals(setOf("first", "late", "only-on-b"), b.library)
        assertEquals(b.library, server.everything())
        assertEquals(1, server.names.size)
    }

    @Test
    fun `a server that keeps changing gets no upload and is looked at again`() = test {
        server.putBackup(12, listOf("work-12"))
        val b = device("b", "only-on-b", dataVersion = 8)
        var version = 12
        b.onSnapshot = { server.putBackup(++version, listOf("work-$version")) }

        assertTrue(runCatching { b.autoRestore() }.isFailure)

        assertTrue(version in 13..20, "bounded")
        assertFalse(server.requests.any { it.startsWith("PUT") || it.startsWith("DELETE") })
        assertEquals(0L, b.lastCheckTime)
        b.onSnapshot = {}
        b.autoRestore()
        assertTrue(server.library(server.newest()).containsAll((12..version).map { "work-$it" } + "only-on-b"))
    }

    @Test
    fun `an unreadable listing before the upload means no upload`() = test {
        server.putBackup(12, listOf("first"))
        val b = device("b", dataVersion = 8)
        b.onSnapshot = { server.intercept = { _, _ -> MockResponse().setResponseCode(503) } }

        assertTrue(runCatching { b.autoRestore() }.isFailure)

        assertFalse(server.requests.any { it.startsWith("PUT") })
        assertEquals(0L, b.lastCheckTime)
    }

    // endregion

    // region Retention

    @Test
    fun `retention never removes a backup this device has not merged`() = test {
        val c = device("c", "only-on-c", dataVersion = 20, autoRestore = false)
        val foreign = server.putBackup(12, listOf("new-on-a"))

        repeat(4) {
            c.nextDay()
            c.periodicalBackup()
        }

        assertEquals(2, server.names.size, "the unmerged one and the newest of its own")
        assertTrue(foreign in server.names)

        // Once some device has merged it, it is cleaned up.
        val b = device("b", "only-on-b", dataVersion = 50)
        b.autoRestore()
        assertEquals(1, server.names.size)
        assertEquals(setOf("new-on-a", "only-on-b", "only-on-c"), server.everything())
    }

    @Test
    fun `a backlog of unknown backups shrinks to the configured count`() = test {
        repeat(12) { server.putBackup(it + 1, listOf("work-$it")) }
        val b = device("b", dataVersion = 40, retention = 2)
        repeat(4) {
            b.nextDay()
            b.autoRestore()
        }
        assertEquals(2, server.names.size)
        assertEquals(List(12) { "work-$it" }.toSet(), server.library(server.newest()))
    }

    @Test
    fun `broken old backups do not keep the others from being merged`() = test {
        val waiting = listOf(1, 2).map { server.putBackup(it, listOf("work-$it")) }
        repeat(6) { server.putDamaged(10 + it) }
        server.putBackup(30, listOf("newest"))
        val b = device("b", dataVersion = 40)
        // One of the two good ones fails at first, so it waits among the broken ones.
        var hasFailed = false
        server.intercept = { method, name ->
            if (method == "GET" && name == waiting[0] && !hasFailed) {
                hasFailed = true
                MockResponse().setResponseCode(503)
            } else {
                null
            }
        }
        repeat(6) {
            b.nextDay()
            b.autoRestore()
        }
        assertTrue(hasFailed)
        assertEquals(setOf("work-1", "work-2", "newest"), b.library.toSet())
        assertEquals(7, server.names.size, "the broken ones stay")
    }

    @Test
    fun `an upload the server lists late is still cleaned up`() = test {
        val c = device("c", "only-on-c", dataVersion = 20, autoRestore = false)
        server.intercept = { method, name ->
            if (method == "PUT") server.hidden += name
            null
        }
        repeat(2) { c.uploadNow() }
        assertEquals(2, server.names.size)

        server.intercept = { _, _ -> null }
        server.hidden.clear()
        c.uploadNow()

        assertEquals(1, server.names.size)
    }

    @Test
    fun `replacing the library forgets what was merged into the old one`() = test {
        val first = server.putBackup(1, listOf("first"))
        val second = server.putBackup(2, listOf("second"))
        val c = device("c", dataVersion = 20, retention = 1, autoRestore = false)
        c.manualRestore.restore(c.uploader.listAllBackupFiles().last(), BackupRepository.RestoreMode.MERGE)
        assertTrue(c.state.isMerged(first))

        c.manualRestore.restoreLatest(BackupRepository.RestoreMode.SNAPSHOT_REPLACE, false, false)
        assertFalse(c.state.isMerged(first))
        assertTrue(c.state.isMerged(second))
        c.uploadNow()
        assertTrue(first in server.names)

        c.rejected += "second"
        c.manualRestore.restore(
            c.uploader.listAllBackupFiles().last(),
            BackupRepository.RestoreMode.SNAPSHOT_REPLACE,
        )
        assertFalse(c.state.isMerged(second))
    }

    @Test
    fun `an upload does not depend on storing what was merged`() = test {
        val c = device("c", "only-on-c", dataVersion = 20, autoRestore = false)
        assertTrue(File(directory, "c/no_backup/webdav_sync_state.json.tmp").mkdir())

        repeat(2) { c.uploadNow() }

        assertEquals(1, server.names.size)
        assertEquals(setOf("only-on-c"), server.everything())
    }

    @Test
    fun `a manual upload keeps an unmerged newer backup and the next check merges it`() = test {
        val foreign = server.putBackup(12, listOf("new-on-a"))
        val b = device("b", "only-on-b", dataVersion = 8)

        b.uploadNow()
        assertTrue(foreign in server.names)

        b.autoRestore()
        assertTrue("new-on-a" in b.library)
        assertEquals(setOf("new-on-a", "only-on-b"), server.library(server.newest()))
        assertEquals(1, server.names.size)
    }

    @Test
    fun `the other edition's backups are merged but never counted or removed`() = test {
        val other = if (ownRemoteNamespace == RemoteNamespace.PURE) RemoteNamespace.V3 else RemoteNamespace.PURE
        val theirs = listOf(3, 4).map { server.putBackup(it, listOf("theirs-$it"), other) }
        repeat(2) { server.putBackup(12 + it, listOf("mine-$it")) }
        val b = device("b", dataVersion = 20)

        b.autoRestore()

        assertEquals(theirs, server.own(other))
        assertEquals(1, server.own().size)
        assertEquals(setOf("mine-0", "mine-1", "theirs-4"), b.library)
    }

    // endregion

    // region Incomplete restores

    @Test
    fun `a backup with records that cannot be stored is not replaced`() = test {
        val foreign = server.putBackup(12, listOf("good", "conflicting"))
        val b = device("b", "only-on-b", dataVersion = 8)
        b.rejected += "conflicting"

        assertTrue(runCatching { b.autoRestore() }.isFailure)

        assertEquals(listOf(foreign), server.names)
        assertEquals(0L, b.lastCheckTime)
        assertTrue("good" in b.library)
        assertEquals(WebDavSyncProblem.RECORDS_NOT_RESTORED, b.state.problem)

        // The user can still upload, which settles the matter without giving up the records on the server.
        b.uploadNow()
        assertNull(b.state.problem)
        assertTrue(foreign in server.names)
        b.nextDay()
        b.autoRestore()
        assertTrue(foreign in server.names)
        assertEquals(2, server.names.size)
    }

    @Test
    fun `a damaged newest backup is not passed over in favour of an older one`() = test {
        val older = server.putBackup(11, listOf("older"))
        val damaged = server.putDamaged(12)
        val b = device("b", "only-on-b", dataVersion = 8)

        assertTrue(runCatching { b.autoRestore() }.isFailure)

        assertEquals(listOf(older, damaged), server.names)
        assertEquals(0L, b.lastCheckTime)
        assertEquals(WebDavSyncProblem.NEWEST_DAMAGED, b.state.problem)

        // The device that wrote it uploads again.
        server.putBackup(13, listOf("older", "repaired"))
        b.autoRestore()
        assertNull(b.state.problem)
        assertEquals(setOf("older", "repaired", "only-on-b"), server.library(server.newest()))
        assertTrue(b.lastCheckTime > 0L)
    }

    @Test
    fun `a download cut off between two sections is not taken for the whole backup`() = test {
        val newest = server.putBackup(12, listOf("only-on-a"))
        val b = device("b", "only-on-b", dataVersion = 8)
        // The server announces no length, so only the archive itself can tell.
        server.intercept = { method, name ->
            if (method == "GET") server.cutAfterFirstSection(name) else null
        }

        assertTrue(runCatching { b.autoRestore() }.isFailure)
        assertTrue(
            runCatching {
                b.manualRestore.restoreLatest(BackupRepository.RestoreMode.MERGE, false, false)
            }.isFailure,
        )

        assertEquals(listOf(newest), server.names)
        assertEquals(setOf("only-on-b"), b.library.toSet())
        assertFalse(b.state.isMerged(newest))
        assertEquals(0L, b.lastCheckTime)

        server.intercept = { _, _ -> null }
        b.autoRestore()
        assertEquals(setOf("only-on-a", "only-on-b"), server.library(server.newest()))
    }

    @Test
    fun `a damaged backup of the other edition does not stop this one`() = test {
        val other = if (ownRemoteNamespace == RemoteNamespace.PURE) RemoteNamespace.V3 else RemoteNamespace.PURE
        server.putDamaged(12, other)
        val b = device("b", "only-on-b", dataVersion = 8)

        b.autoRestore()

        assertEquals(setOf("only-on-b"), server.library(server.newest()))
        assertTrue(b.lastCheckTime > 0L)
    }

    @Test
    fun `an incomplete manual restore says so and a complete one settles the problem`() = test {
        val older = server.putBackup(11, listOf("older"))
        server.putBackup(12, listOf("good", "conflicting"))
        val b = device("b", dataVersion = 8)
        b.rejected += "conflicting"
        assertTrue(runCatching { b.autoRestore() }.isFailure)

        assertEquals(
            R.string.data_restored_with_errors,
            b.manualRestore.restoreLatest(BackupRepository.RestoreMode.MERGE, false, false),
        )
        assertEquals(WebDavSyncProblem.RECORDS_NOT_RESTORED, b.state.problem)

        b.manualRestore.restore(
            b.uploader.listAllBackupFiles().single { it.name == older },
            BackupRepository.RestoreMode.MERGE,
        )
        assertEquals(WebDavSyncProblem.RECORDS_NOT_RESTORED, b.state.problem, "only the newest one matters")

        b.rejected.clear()
        assertEquals(
            R.string.webdav_restore_success,
            b.manualRestore.restoreLatest(BackupRepository.RestoreMode.MERGE, false, false),
        )
        assertNull(b.state.problem)
    }

    @Test
    fun `this device's own broken upload does not lock it out`() = test {
        val b = device("b", "only-on-b", dataVersion = 8)
        server.intercept = { method, name ->
            if (method == "PUT") {
                server.put(name, byteArrayOf(1, 2, 3))
                MockResponse().setResponseCode(507)
            } else {
                null
            }
        }
        assertTrue(runCatching { b.uploadNow() }.isFailure)
        server.intercept = { _, _ -> null }

        b.autoRestore()

        assertEquals(1, server.names.size)
        assertEquals(setOf("only-on-b"), server.library(server.newest()))
    }

    // endregion

    // region One at a time

    @Test
    fun `a manual upload waits for the running merge`() = test {
        server.putBackup(12, listOf("new-on-a"))
        val b = device("b", "only-on-b", dataVersion = 8)
        val isMerging = CompletableDeferred<Unit>()
        val mayFinish = CompletableDeferred<Unit>()
        b.onRestore = {
            isMerging.complete(Unit)
            mayFinish.await()
        }
        var snapshots = 0
        b.onSnapshot = {
            snapshots++
            assertTrue(mayFinish.isCompleted, "no snapshot may be taken during a merge")
        }
        runBlocking(Dispatchers.Default) {
            val merge = async { b.autoRestore() }
            isMerging.await()
            // Runs until it has to wait. Without the lock it would get as far as taking its snapshot.
            val upload = async(start = CoroutineStart.UNDISPATCHED) { b.uploadNow() }
            assertEquals(0, snapshots)
            assertTrue(upload.isActive)
            mayFinish.complete(Unit)
            merge.await()
            upload.await()
        }
        assertEquals(2, snapshots)
        assertEquals(setOf("new-on-a", "only-on-b"), server.library(server.newest()))
        assertEquals(1, server.names.size)
    }

    @Test
    fun `an automatic restore that waited does nothing once it is switched off`() = test {
        server.putBackup(12, listOf("new-on-a"))
        val b = device("b", "only-on-b", dataVersion = 8)
        val mayFinish = CompletableDeferred<Unit>()
        runBlocking {
            val other = launch(start = CoroutineStart.UNDISPATCHED) { b.state.exclusive { mayFinish.await() } }
            val restore = async(start = CoroutineStart.UNDISPATCHED) { b.autoRestore() }
            assertTrue(restore.isActive)
            b.isAutoRestoreEnabled = false
            mayFinish.complete(Unit)
            other.join()
            restore.await()
        }
        assertEquals(emptyList<String>(), server.requests)
        assertEquals(setOf("only-on-b"), b.library.toSet())
        assertNull(b.state.problem)
    }

    @Test
    fun `cancellation and errors release the lock`() = test {
        server.putBackup(12, listOf("new-on-a"))
        val b = device("b", dataVersion = 8)
        val isMerging = CompletableDeferred<Unit>()
        b.onRestore = {
            isMerging.complete(Unit)
            CompletableDeferred<Unit>().await()
        }
        runBlocking(Dispatchers.Default) {
            val merge = launch { b.autoRestore() }
            isMerging.await()
            merge.cancelAndJoin()
        }
        assertEquals(0L, b.lastCheckTime)
        assertNull(b.state.problem)

        b.onRestore = { throw IllegalStateException("broken database") }
        assertTrue(runCatching { b.autoRestore() }.isFailure)

        b.onRestore = {}
        b.autoRestore()
        assertTrue("new-on-a" in b.library)
    }

    @Test
    fun `a manual restore holds the lock and lets the merged backup be cleaned up`() = test {
        val foreign = server.putBackup(12, listOf("new-on-a"))
        val c = device("c", "only-on-c", dataVersion = 20, autoRestore = false)

        c.manualRestore.restoreLatest(BackupRepository.RestoreMode.MERGE, includeOldGenerations = false, includeSources = false)
        c.uploadNow()

        assertFalse(foreign in server.names)
        assertEquals(setOf("new-on-a", "only-on-c"), server.everything())
    }

    // endregion

    // region Periodical backups

    @Test
    fun `without automatic restore the periodical backup only uploads and trims its own files`() = test {
        val c = device("c", "only-on-c", dataVersion = 20, retention = 2, autoRestore = false)
        repeat(4) {
            c.nextDay()
            c.periodicalBackup()
            c.periodicalBackup()
        }
        assertEquals(4, server.requests.count { it.startsWith("PUT") }, "at most once per interval")
        assertFalse(server.requests.any { it.startsWith("GET") })
        assertEquals(2, server.names.size)
        assertEquals(24, c.dataVersion)
    }

    @Test
    fun `local and Telegram copies do not depend on the server`() = test {
        server.intercept = { _, _ -> MockResponse().setResponseCode(503) }
        val b = device("b", "only-on-b", dataVersion = 8, localCopy = true, telegram = true)

        b.periodicalBackup()
        assertTrue(runCatching { b.autoRestore() }.isFailure)
        b.periodicalBackup()

        assertEquals(listOf(setOf("only-on-b")), b.localCopies)
        assertEquals(listOf(setOf("only-on-b")), b.telegramCopies)
        assertEquals(WebDavSyncProblem.UPLOAD_FAILED, b.state.problem)
    }

    @Test
    fun `daily merged uploads do not hold back the local copy`() = test {
        val b = device("b", "only-on-b", dataVersion = 8, localCopy = true)
        b.lastUploadTime = System.currentTimeMillis() - WebDavTestDevice.DAY
        b.periodicalBackup()
        assertEquals(1, b.localCopies.size)
    }

    @Test
    fun `an empty server receives the first backup once`() = test {
        val b = device("b", "only-on-b", dataVersion = 8)
        b.periodicalBackup()
        b.autoRestore()
        b.autoRestore()
        assertEquals(1, server.names.size)
        assertEquals(setOf("only-on-b"), server.everything())
    }

    @Test
    fun `an upload that falls due after today's check looks at the server first`() = test {
        val b = device("b", "only-on-b", dataVersion = 8)
        b.autoRestore()
        server.putBackup(30, listOf("new-on-a"))
        b.lastUploadTime = System.currentTimeMillis() - 30 * WebDavTestDevice.DAY

        b.periodicalBackup()
        b.autoRestore()

        assertEquals(setOf("new-on-a", "only-on-b"), server.library(server.newest()))
    }

    // endregion

    @Test
    fun `only the newest backup brings its settings`() = test {
        repeat(3) { server.putBackup(it + 1, listOf("work-$it")) }
        val b = device("b", dataVersion = 8)
        b.autoRestore()
        assertEquals(listOf(false, false, true), b.restoredSections.map { BackupSection.SETTINGS in it })
        assertEquals(listOf(true, true, false), b.olderBackups.map { it != null }, "nor does an older one replace what is here")
        assertSame(b.olderBackups[0], b.olderBackups[1], "the later of the older ones may change what the earlier brought")
    }

    // region A backup is merged once

    @Test
    fun `between periodical uploads the library is uploaded daily without restoring the own backup`() =
        uploadsDaily(isUploadDue = false)

    @Test
    fun `with a periodical upload due the library is uploaded once a day without restoring the own backup`() =
        uploadsDaily(isUploadDue = true)

    private fun uploadsDaily(isUploadDue: Boolean) = test {
        server.putBackup(12, listOf("new-on-a"))
        val b = device("b", "only-on-b", dataVersion = 8, uploadDue = isUploadDue)
        b.autoRestore()
        assertEquals(1, b.restoredSections.size, "an unknown newest backup is merged once")

        repeat(3) { day ->
            b.nextDay()
            b.library += "day-$day"
            server.requests.clear()
            repeat(2) {
                b.periodicalBackup()
                b.autoRestore()
            }
            assertEquals(1, server.requests.count { it.startsWith("PUT") })
            assertEquals(b.library.toSet(), server.library(server.newest()))
        }
        assertEquals(1, b.restoredSections.size)
        assertEquals(1, server.names.size)
    }

    @Test
    fun `a merged backup of an old format is no reason to upload the next day either`() = test {
        server.putBackup(12, listOf("old"))
        val b = device("b", dataVersion = 8, uploadDue = false)
        b.schema = BackupRepository.RestoreSemanticContext(3, 1)
        repeat(2) {
            b.nextDay()
            b.autoRestore()
        }
        assertEquals(1, b.restoredSections.size)
        assertFalse(server.requests.any { it.startsWith("PUT") })

        b.isUploadDue = true
        b.nextDay()
        b.autoRestore()
        assertEquals(1, server.requests.count { it.startsWith("PUT") })
    }

    @Test
    fun `an older backup that is found after the newest was merged brings no settings`() = test {
        val b = device("b", "only-on-b", dataVersion = 8)
        b.autoRestore()
        server.putOldest(server.newest().replace("-v9-", "-v3-"), FakeWebDavServer.archive(listOf("older")))
        b.nextDay()
        b.autoRestore()
        assertEquals(listOf(false), b.restoredSections.map { BackupSection.SETTINGS in it })
        assertEquals(listOf(true), b.olderBackups.map { it != null })
        assertEquals(setOf("older", "only-on-b"), server.everything())
    }

    @Test
    fun `a merged backup of the other edition is not restored again`() = test {
        val other = if (ownRemoteNamespace == RemoteNamespace.PURE) RemoteNamespace.V3 else RemoteNamespace.PURE
        server.putBackup(3, listOf("theirs"), other)
        val b = device("b", dataVersion = 8, uploadDue = false)
        repeat(3) {
            b.nextDay()
            b.autoRestore()
        }
        assertEquals(1, b.restoredSections.size)
        assertEquals(3, server.requests.count { it.startsWith("PUT") })

        server.putBackup(4, listOf("theirs", "theirs-new"), other)
        b.nextDay()
        b.autoRestore()
        assertTrue("theirs-new" in b.library)
    }

    @Test
    fun `an unreadable backup of the other edition does not stop the daily upload`() = test {
        val other = if (ownRemoteNamespace == RemoteNamespace.PURE) RemoteNamespace.V3 else RemoteNamespace.PURE
        for (uploadDue in listOf(false, true)) {
            server.names.forEach(server::remove)
            server.putBackup(12, listOf("mine"))
            val theirs = server.putBackup(3, listOf("theirs"), other)
            val b = device("b-$uploadDue", dataVersion = 8, uploadDue = uploadDue)
            server.intercept = { method, name ->
                if (method == "GET" && name == theirs) MockResponse().setResponseCode(403) else null
            }
            fun uploadCount() = server.requests.count { it.startsWith("PUT") }

            repeat(3) { day ->
                b.nextDay()
                b.library += "day-$day"
                server.requests.clear()
                // The worker's retries and more starts of the app.
                repeat(4) { assertTrue(runCatching { b.autoRestore() }.isFailure) }
                assertEquals(1, uploadCount())
                assertTrue(server.requests.count { it == "GET $theirs" } >= 4, "every run tries the other edition again")
                assertEquals(b.library.toSet(), server.library(server.newest()))
                assertNull(b.state.problem)
            }

            // Readable again on the same day: merged, but there is no second upload.
            server.intercept = { _, _ -> null }
            b.autoRestore()
            assertTrue("theirs" in b.library)
            assertTrue(b.lastCheckTime > 0L)
            assertEquals(1, uploadCount())

            b.nextDay()
            server.requests.clear()
            b.autoRestore()
            assertEquals(1, uploadCount())
            assertTrue("theirs" in server.library(server.newest()))
        }
    }

    @Test
    fun `a manual restore reads all that the automatic one would`() = test {
        for (namespace in listOf(RemoteNamespace.V3, RemoteNamespace.PURE)) {
            server.putBackup(12, listOf("work"), namespace)
            val automatic = device("a-$namespace", dataVersion = 8, uploadDue = false)
            automatic.autoRestore()
            val manual = device("m-$namespace", dataVersion = 8)
            manual.manualRestore.restore(
                manual.uploader.listAllBackupFiles().first { it.namespace == namespace },
                BackupRepository.RestoreMode.MERGE,
            )
            val read = manual.restoredSections.single()
            assertTrue(BackupSection.TRACKS in read && BackupSection.TRACK_LOGS in read)
            val isOwn = namespace == ownRemoteNamespace
            val expected = automatic.restoredSections.single { (BackupSection.SETTINGS in it) == isOwn }
            assertEquals(emptySet<BackupSection>(), expected - read)
        }
    }

    // endregion

    // region Uploads at the same time

    @Test
    fun `retention keeps the backup just uploaded when others arrive before the cleanup`() = test {
        for (retention in 1..2) {
            server.names.forEach { server.remove(it) }
            val a = device("a$retention", "only-on-a", dataVersion = 20, retention = retention, autoRestore = false)
            var isUploaded = false
            server.intercept = { method, _ ->
                if (method == "PUT") isUploaded = true
                if (method == "PROPFIND" && isUploaded) {
                    isUploaded = false
                    repeat(retention) { server.putBackup(30 + it, listOf("on-b-$it")) }
                }
                null
            }
            a.uploadNow()
            assertEquals(List(retention) { "on-b-$it" }.toSet() + "only-on-a", server.everything())

            // The next upload has all of it, so the kept one goes then.
            server.intercept = { _, _ -> null }
            val kept = server.names.first()
            a.uploadNow()
            assertFalse(kept in server.names)
        }
    }

    // endregion

    // region The connection is changed meanwhile

    @Test
    fun `a sync ends on the server it started with`() = test {
        FakeWebDavServer().use { second ->
            val foreign = server.putBackup(12, listOf("new-on-a"))
            // A copy of the directory, so the same name may be there.
            second.put(foreign, FakeWebDavServer.archive(listOf("on-second")))
            for (isChangedEarly in listOf(true, false)) {
                val b = device("b-$isChangedEarly", "only-on-b", dataVersion = 8)
                if (isChangedEarly) b.onRestore = { b.serverUrl = second.url } else b.onSnapshot = { b.serverUrl = second.url }

                b.autoRestore()

                assertEquals(emptyList<String>(), second.requests)
                assertEquals(1, server.names.size)
                assertTrue("only-on-b" in server.everything())
                assertFalse(b.state.isMerged(foreign), "nothing is known about the second server")
                b.serverUrl = server.url
                assertTrue(b.state.isMerged(server.newest()))
            }
        }
    }

    @Test
    fun `an upload cleans up where it uploaded`() = test {
        FakeWebDavServer().use { second ->
            val b = device("b", "only-on-b", dataVersion = 8, autoRestore = false)
            b.uploadNow()
            val old = server.newest()
            second.put(old, FakeWebDavServer.archive(listOf("on-second")))
            server.intercept = { method, _ ->
                if (method == "PUT") b.serverUrl = second.url
                null
            }
            b.uploadNow()
            assertEquals(emptyList<String>(), second.requests)
            assertFalse(old in server.names)
        }
    }

    @Test
    fun `a listed backup is not looked up on another server`() = test {
        FakeWebDavServer().use { second ->
            val name = server.putBackup(12, listOf("on-first"))
            second.put(name, FakeWebDavServer.archive(listOf("on-second")))
            val b = device("b", dataVersion = 8)
            val listed = b.uploader.listAllBackupFiles().single()
            b.serverUrl = second.url
            val error = runCatching { b.manualRestore.restore(listed, BackupRepository.RestoreMode.MERGE) }
            assertTrue(error.exceptionOrNull() is WebDavConnectionChangedException)
            assertEquals(emptySet<String>(), b.library.toSet())
        }
    }

    // endregion

    // region Switches changed during the wait

    @Test
    fun `a periodical backup that waited leaves the upload to an automatic restore switched on meanwhile`() = test {
        val b = device("b", "only-on-b", dataVersion = 8, autoRestore = false, localCopy = true)
        b.periodicalBackupAfterWait { b.isAutoRestoreEnabled = true }
        assertEquals(emptyList<String>(), server.requests)
        assertEquals(1, b.localCopies.size)
    }

    @Test
    fun `a periodical backup that waited does not upload once that is switched off`() = test {
        val b = device("b", "only-on-b", dataVersion = 8, autoRestore = false, localCopy = true)
        b.periodicalBackupAfterWait { b.isUploadEnabled = false }
        assertEquals(emptyList<String>(), server.requests)
        // The switch is the one of the whole periodical backup.
        assertEquals(0, b.localCopies.size)
    }

    @Test
    fun `switching WebDAV off also stops the automatic restore that is still on`() = test {
        server.putBackup(12, listOf("new-on-a"))
        for (uploadDue in listOf(false, true)) {
            val b = device("b-$uploadDue", "only-on-b", dataVersion = 8, upload = false, uploadDue = uploadDue)
            repeat(2) {
                b.nextDay()
                b.periodicalBackup()
                b.autoRestore()
            }
            assertEquals(emptyList<String>(), server.requests)
            assertEquals(setOf("only-on-b"), b.library.toSet())

            // Switched on again, it merges before it uploads, as it did before.
            b.isUploadEnabled = true
            b.autoRestore()
            assertEquals(setOf("new-on-a", "only-on-b"), server.library(server.newest()))

            server.names.forEach(server::remove)
            server.putBackup(12, listOf("new-on-a"))
            server.requests.clear()
        }
    }

    private suspend fun WebDavTestDevice.periodicalBackupAfterWait(change: () -> Unit) = coroutineScope {
        val mayFinish = CompletableDeferred<Unit>()
        val other = launch(start = CoroutineStart.UNDISPATCHED) { state.exclusive { mayFinish.await() } }
        val backup = launch(start = CoroutineStart.UNDISPATCHED) { periodicalBackup() }
        assertTrue(backup.isActive)
        change()
        mayFinish.complete(Unit)
        other.join()
        backup.join()
    }

    // endregion
}
