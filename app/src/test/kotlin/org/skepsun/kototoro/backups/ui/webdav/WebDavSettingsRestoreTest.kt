package org.skepsun.kototoro.backups.ui.webdav

import android.content.Context
import android.content.res.Resources
import android.net.ConnectivityManager
import androidx.preference.PreferenceManager
import androidx.room.withTransaction
import androidx.sqlite.db.SupportSQLiteOpenHelper
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import org.json.JSONArray
import org.json.JSONObject
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeFalse
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.skepsun.kototoro.BuildConfig
import org.skepsun.kototoro.backups.data.BackupRepository
import org.skepsun.kototoro.backups.domain.BackupFlowPolicy
import org.skepsun.kototoro.backups.domain.BackupSection
import org.skepsun.kototoro.backups.domain.BackupWebDavRestoreCoordinator
import org.skepsun.kototoro.backups.domain.BackupWebDavUploadCoordinator
import org.skepsun.kototoro.backups.domain.ownRemoteNamespace
import org.skepsun.kototoro.backups.ui.periodical.WebDavBackupUploader
import org.skepsun.kototoro.backups.ui.periodical.createWebDavHttpClient
import org.skepsun.kototoro.backups.ui.periodical.parseWebDavResponse
import org.skepsun.kototoro.backups.webdav.WebDavBackupCatalog
import org.skepsun.kototoro.backups.webdav.WebDavBackupClient
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.search.domain.InMemorySharedPreferences
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** What a restore leaves in the preferences: the real settings and repository over an in-memory store. */
class WebDavSettingsRestoreTest {

    @TempDir
    lateinit var directory: File

    private val server = FakeWebDavServer()
    private val preferences = InMemorySharedPreferences()
    private val context = mockk<Context>(relaxed = true)

    private lateinit var settings: AppSettings
    private lateinit var repository: BackupRepository
    private lateinit var state: WebDavSyncState
    private lateinit var autoRestore: WebDavAutoRestoreRunner
    private lateinit var manualRestore: WebDavManualRestore

    private var onSnapshot: () -> Unit = {}

    @BeforeEach
    fun setUp() {
        mockkStatic(PreferenceManager::class)
        every { PreferenceManager.getDefaultSharedPreferences(context) } returns preferences
        every { context.resources } returns mockk<Resources>(relaxed = true) {
            every { getStringArray(any()) } returns emptyArray()
        }
        every { context.getSystemService(Context.CONNECTIVITY_SERVICE) } returns mockk<ConnectivityManager>()
        every { context.cacheDir } returns File(directory, "cache").apply { mkdirs() }
        every { context.noBackupFilesDir } returns File(directory, "no_backup").apply { mkdirs() }
        preferences.edit()
            .putString(AppSettings.KEY_BACKUP_WEBDAV_URL, server.url)
            .putString(AppSettings.KEY_BACKUP_WEBDAV_USERNAME, "mine")
            .putString(AppSettings.KEY_BACKUP_WEBDAV_PASSWORD, "my-password")
            .putBoolean(AppSettings.KEY_BACKUP_WEBDAV_ENABLED, true)
            .putBoolean(AppSettings.KEY_BACKUP_WEBDAV_AUTO_RESTORE, true)
            .putInt(AppSettings.KEY_BACKUP_PERIODICAL_COUNT, 3)
            .putString(MARKER, "local")
            .apply()

        mockkStatic("androidx.room.RoomDatabaseKt")
        coEvery { any<MangaDatabase>().withTransaction(any<suspend () -> Any?>()) } coAnswers {
            secondArg<suspend () -> Any?>().invoke()
        }
        settings = AppSettings(context)
        val database = mockk<MangaDatabase>(relaxed = true) {
            every { openHelper } returns mockk<SupportSQLiteOpenHelper>(relaxed = true)
        }
        val real = BackupRepository(
            context, database, settings, mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true),
            mockk(relaxed = true),
        )
        repository = mockk {
            every { resolveRestoreSemanticContext(any()) } answers { real.resolveRestoreSemanticContext(firstArg()) }
            coEvery { restoreBackup(any(), any(), any(), any(), any(), any(), any(), any()) } coAnswers {
                real.restoreBackup(arg(0), arg(1), arg(2), arg(3), arg(4), arg(5), arg(6), arg(7))
            }
            coEvery { createBackup(any(), any(), any()) } answers {
                onSnapshot()
                firstArg<ZipOutputStream>().writeSections(mapOf(MARKER to marker().orEmpty()))
            }
        }
        state = WebDavSyncState(context, settings)
        val http = OkHttpClient()
        val client =
            WebDavBackupClient(createWebDavHttpClient(http, 30), createWebDavHttpClient(http, 120), ::parseWebDavResponse)
        val uploader = WebDavBackupUploader(settings, client, state)
        val restores = BackupWebDavRestoreCoordinator(settings)
        autoRestore = WebDavAutoRestoreRunner(
            context, settings, repository, uploader, restores,
            BackupWebDavUploadCoordinator(settings, uploader, state), BackupFlowPolicy(settings), state,
        )
        manualRestore = WebDavManualRestore(context, repository, uploader, restores, state)
    }

    @AfterEach
    fun tearDown() {
        unmockkStatic(PreferenceManager::class)
        unmockkStatic("androidx.room.RoomDatabaseKt")
        server.close()
    }

    @Test
    fun `an automatic restore keeps this device's connection and takes the other settings`() = test {
        server.put(name(12), backup(theirSettings))
        val before = connection()

        autoRestore.run()

        assertEquals("theirs", marker())
        assertEquals(before, connection())
        assertEquals(1, server.requests.count { it.startsWith("PUT") })
        // The next one still finds the server.
        assertTrue(BackupFlowPolicy(settings).autoRestoreStartupDecision().allowed)
    }

    @Test
    fun `a manual restore keeps this device's connection in either mode`() = test {
        server.put(name(12), backup(theirSettings))
        val before = connection()
        for (mode in BackupRepository.RestoreMode.entries) {
            preferences.edit().putString(MARKER, "local").apply()
            manualRestore.restoreLatest(mode, includeOldGenerations = false, includeSources = false)
            assertEquals("theirs", marker(), mode.name)
            assertEquals(before, connection(), mode.name)
        }
    }

    @Test
    fun `a backup file still brings the connection to a new device`() = test {
        assumeFalse(EditionProfile.isPure, "Pure takes no connection from any backup")
        repository.restoreBackup(
            ZipInputStream(backup(theirSettings).inputStream()), setOf(BackupSection.INDEX, BackupSection.SETTINGS), null,
        )
        assertEquals("https://elsewhere.test/", settings.backupWebDavServerUrl)
        assertEquals("theirs", settings.backupWebDavUsername)
    }

    @Test
    fun `an older backup that turns up before the upload does not replace newer settings`() = test {
        server.put(name(12), backup(mapOf(MARKER to "newest")))
        var isLate = true
        onSnapshot = {
            if (isLate) server.putOldest(name(3), backup(mapOf(MARKER to "older")))
            isLate = false
        }

        autoRestore.run()

        assertEquals(2, server.requests.count { it.startsWith("GET") }, "both were merged")
        assertEquals("newest", marker())
    }

    @Test
    fun `an older backup brings no settings when the newest cannot be downloaded`() = test {
        server.put(name(3), backup(mapOf(MARKER to "older")))
        val newest = name(12)
        server.put(newest, backup(mapOf(MARKER to "newest")))
        state.addMerged(newest)
        server.intercept = { method, name ->
            if (method == "GET" && name == newest) MockResponse().setResponseCode(503) else null
        }

        autoRestore.run()

        assertEquals("local", marker())
    }

    @Test
    fun `settings changed after an upload are kept and uploaded the next day`() = test {
        for (isUploadEnabled in listOf(false, true)) {
            preferences.edit().putBoolean(AppSettings.KEY_BACKUP_WEBDAV_ENABLED, isUploadEnabled).apply()
            server.put(name(12), backup(mapOf(MARKER to "theirs")))
            settings.backupWebDavLastAutoRestoreCheckTime = 0L
            state.lastSyncUploadTime = 0L
            autoRestore.run()
            assertEquals("theirs", marker(), "a backup that is new here still brings its settings")

            for (value in listOf("changed", "changed again")) {
                preferences.edit().putString(MARKER, value).apply()
                server.requests.clear()
                settings.backupWebDavLastAutoRestoreCheckTime = 0L
                state.lastSyncUploadTime = 0L

                autoRestore.run()

                assertEquals(value, marker())
                assertEquals(1, server.requests.count { it.startsWith("PUT") })
                assertEquals(value, uploadedMarker())
            }
        }
    }

    private fun uploadedMarker(): String = ZipInputStream(server.bytes(server.newest()).inputStream()).use { zip ->
        generateSequence { zip.nextEntry }.first { it.name == BackupSection.SETTINGS.entryName }
        JSONArray(zip.readBytes().decodeToString()).getJSONObject(0).getString(MARKER)
    }

    private fun test(block: suspend () -> Unit) = runBlocking { withTimeout(60_000) { block() } }

    private fun marker(): String? = preferences.getString(MARKER, null)

    private fun connection(): Map<String, Any?> = theirSettings.keys.minus(MARKER).associateWith { preferences.all[it] }

    private fun name(version: Int) = WebDavBackupCatalog.remoteName(version, ownRemoteNamespace, "20261228-000000")

    private fun backup(settings: Map<String, Any>): ByteArray =
        ByteArrayOutputStream().also { output -> ZipOutputStream(output).use { it.writeSections(settings) } }.toByteArray()

    private fun ZipOutputStream.writeSections(settings: Map<String, Any>) {
        val index = mapOf(
            "app_id" to BuildConfig.APPLICATION_ID,
            "app_version" to 1,
            "semantic_schema_version" to 4,
            "transport_generation" to 3,
            "created_at" to 1,
        )
        for ((section, values) in listOf(BackupSection.INDEX to index, BackupSection.SETTINGS to settings)) {
            putNextEntry(ZipEntry(section.entryName))
            write(JSONArray().put(JSONObject(values)).toString().toByteArray())
            closeEntry()
        }
    }

    private companion object {
        /** Restored in both editions, and nothing in these tests reads it. */
        const val MARKER = AppSettings.KEY_JAR_PRIORITY_ORDER

        val theirSettings = mapOf<String, Any>(
            MARKER to "theirs",
            AppSettings.KEY_BACKUP_WEBDAV_URL to "https://elsewhere.test/",
            AppSettings.KEY_BACKUP_WEBDAV_PATH to "/theirs",
            AppSettings.KEY_BACKUP_WEBDAV_USERNAME to "theirs",
            AppSettings.KEY_BACKUP_WEBDAV_PASSWORD to "their-password",
            AppSettings.KEY_BACKUP_WEBDAV_ENABLED to false,
            AppSettings.KEY_BACKUP_WEBDAV_AUTO_RESTORE to false,
            AppSettings.KEY_BACKUP_WEBDAV_KEEP_LOCAL_COPY to false,
            AppSettings.KEY_BACKUP_PERIODICAL_COUNT to 1,
            AppSettings.KEY_BACKUP_PERIODICAL_FREQUENCY to "1",
        )
    }
}
