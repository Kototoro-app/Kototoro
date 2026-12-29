package org.skepsun.kototoro.core.prefs

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Resources
import android.net.ConnectivityManager
import androidx.preference.PreferenceManager
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assumptions.assumeFalse
import org.skepsun.kototoro.backups.domain.prepareBackupSettings
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.sourcescore.SourceScoreKeyStore
import org.skepsun.kototoro.sourcescore.domain.SourceScoreDays
import org.skepsun.kototoro.sourcescore.domain.SourceScoreUploadState

class AppSettingsSourceScoreUploadTest {

    private class FakeSharedPreferences(
        private val disk: MutableMap<String, Any?>,
    ) : SharedPreferences {
        private val memory: MutableMap<String, Any?> = HashMap(disk)
        var failCommit: Boolean = false

        private inner class EditorImpl : SharedPreferences.Editor {
            private val operations = mutableListOf<(MutableMap<String, Any?>) -> Unit>()

            override fun putString(key: String, value: String?): SharedPreferences.Editor {
                operations += { it[key] = value }
                return this
            }

            override fun putStringSet(key: String, values: MutableSet<String>?): SharedPreferences.Editor {
                operations += { it[key] = values?.toSet() }
                return this
            }

            override fun putInt(key: String, value: Int): SharedPreferences.Editor {
                operations += { it[key] = value }
                return this
            }

            override fun putLong(key: String, value: Long): SharedPreferences.Editor {
                operations += { it[key] = value }
                return this
            }

            override fun putFloat(key: String, value: Float): SharedPreferences.Editor {
                operations += { it[key] = value }
                return this
            }

            override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor {
                operations += { it[key] = value }
                return this
            }

            override fun remove(key: String): SharedPreferences.Editor {
                operations += { it.remove(key) }
                return this
            }

            override fun clear(): SharedPreferences.Editor {
                operations += { it.clear() }
                return this
            }

            override fun commit(): Boolean {
                operations.forEach { it(memory) }
                if (failCommit) return false
                operations.forEach { it(disk) }
                return true
            }

            override fun apply() {
                commit()
            }
        }

        override fun getAll(): MutableMap<String, *> = HashMap(memory)
        override fun getString(key: String, defValue: String?): String? = memory[key] as? String ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? =
            (memory[key] as? Set<String>)?.toMutableSet() ?: defValues
        override fun getInt(key: String, defValue: Int): Int = memory[key] as? Int ?: defValue
        override fun getLong(key: String, defValue: Long): Long = memory[key] as? Long ?: defValue
        override fun getFloat(key: String, defValue: Float): Float = memory[key] as? Float ?: defValue
        override fun getBoolean(key: String, defValue: Boolean): Boolean = memory[key] as? Boolean ?: defValue
        override fun contains(key: String): Boolean = memory.containsKey(key)
        override fun edit(): SharedPreferences.Editor = EditorImpl()
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) = Unit
    }

    private inner class Fixture(seed: Map<String, MutableMap<String, Any?>> = emptyMap()) {
        val disk = mutableMapOf<String, MutableMap<String, Any?>>().apply {
            seed.forEach { (name, values) -> put(name, values.toMutableMap()) }
        }
        val defaultPrefs = FakeSharedPreferences(disk.getOrPut("default") { mutableMapOf() })
        val uploadPrefs = FakeSharedPreferences(disk.getOrPut(AppSettings.PREFS_SOURCE_SCORE_UPLOAD_LOCAL) { mutableMapOf() })
        val keyPrefs = FakeSharedPreferences(disk.getOrPut(SourceScoreKeyStore.PREFS) { mutableMapOf() })

        fun newContext(): Context {
            val resources = mockk<Resources> {
                every { getStringArray(any()) } returns emptyArray()
            }
            val connectivity = mockk<ConnectivityManager>(relaxed = true)
            val context = mockk<Context> {
                every { this@mockk.resources } returns resources
                every { getSystemService(Context.CONNECTIVITY_SERVICE) } returns connectivity
                every { getSharedPreferences(any(), any()) } answers {
                    when (firstArg<String>()) {
                        AppSettings.PREFS_SOURCE_SCORE_UPLOAD_LOCAL -> uploadPrefs
                        SourceScoreKeyStore.PREFS -> keyPrefs
                        else -> defaultPrefs
                    }
                }
            }
            every { PreferenceManager.getDefaultSharedPreferences(context) } returns defaultPrefs
            return context
        }

        fun newSettings(): AppSettings = AppSettings(newContext())
    }

    @BeforeEach
    fun setUp() {
        mockkStatic(PreferenceManager::class)
    }

    @AfterEach
    fun tearDown() {
        unmockkStatic(PreferenceManager::class)
    }

    @Test
    fun `upgrade removes legacy default upload keys and conservatively migrates recent days when a local key exists`() {
        val fixture = Fixture()
        val today = SourceScoreDays.today(System.currentTimeMillis())
        val legacy = SourceScoreUploadState(
            uploadedDays = setOf(today - 1, today - 8),
            attemptedDays = setOf(today - 2),
            withdrawDays = setOf(today - 3),
            lastSubmittedAt = 123_456L,
        ).encode()
        fixture.defaultPrefs.edit()
            .putBoolean(AppSettings.KEY_SOURCE_SCORE_UPLOAD, true)
            .putLong(AppSettings.KEY_SOURCE_SCORE_UPLOAD_SINCE, today - 20)
            .putString(AppSettings.KEY_SOURCE_SCORE_UPLOAD_STATE, legacy)
            .commit()
        fixture.keyPrefs.edit()
            .putString(SourceScoreKeyStore.KEY_SEALED, "c2VhbGVk")
            .putString(SourceScoreKeyStore.KEY_IV, "aXY=")
            .commit()

        val settings = fixture.newSettings()

        assertFalse(fixture.defaultPrefs.contains(AppSettings.KEY_SOURCE_SCORE_UPLOAD))
        assertFalse(fixture.defaultPrefs.contains(AppSettings.KEY_SOURCE_SCORE_UPLOAD_SINCE))
        assertFalse(fixture.defaultPrefs.contains(AppSettings.KEY_SOURCE_SCORE_UPLOAD_STATE))
        assertFalse(settings.isSourceScoreUploadEnabled, "legacy upload consent must not be inherited")
        assertEquals(0L, settings.sourceScoreUploadSince)
        val migrated = SourceScoreUploadState.decode(settings.sourceScoreUploadState)
        assertEquals(setOf(today - 1, today - 2, today - 3), migrated.withdrawDays)
        assertEquals(setOf(today - 2), migrated.attemptedDays)
        assertEquals(123_456L, migrated.lastSubmittedAt)
        assertTrue(fixture.keyPrefs.contains(SourceScoreKeyStore.KEY_SEALED))
        assertTrue(fixture.keyPrefs.contains(SourceScoreKeyStore.KEY_IV))
    }

    @Test
    fun `legacy keys without a usable local key are only removed and never inherit state or consent`() {
        val fixture = Fixture()
        val today = SourceScoreDays.today(System.currentTimeMillis())
        fixture.defaultPrefs.edit()
            .putBoolean(AppSettings.KEY_SOURCE_SCORE_UPLOAD, true)
            .putLong(AppSettings.KEY_SOURCE_SCORE_UPLOAD_SINCE, today - 10)
            .putString(
                AppSettings.KEY_SOURCE_SCORE_UPLOAD_STATE,
                SourceScoreUploadState(uploadedDays = setOf(today - 1)).encode(),
            )
            .commit()
        fixture.keyPrefs.edit().putString(SourceScoreKeyStore.KEY_SEALED, "only-sealed").commit()

        val settings = fixture.newSettings()

        assertFalse(fixture.defaultPrefs.contains(AppSettings.KEY_SOURCE_SCORE_UPLOAD))
        assertFalse(fixture.defaultPrefs.contains(AppSettings.KEY_SOURCE_SCORE_UPLOAD_SINCE))
        assertFalse(fixture.defaultPrefs.contains(AppSettings.KEY_SOURCE_SCORE_UPLOAD_STATE))
        assertFalse(settings.isSourceScoreUploadEnabled)
        assertEquals(0L, settings.sourceScoreUploadSince)
        assertEquals(null, settings.sourceScoreUploadState)
    }

    @Test
    fun `upsertAll after a restore removes legacy keys that arrived in the backup or local defaults`() {
        val fixture = Fixture()
        val settings = fixture.newSettings()
        val today = SourceScoreDays.today(System.currentTimeMillis())
        fixture.defaultPrefs.edit()
            .putBoolean(AppSettings.KEY_SOURCE_SCORE_UPLOAD, true)
            .putLong(AppSettings.KEY_SOURCE_SCORE_UPLOAD_SINCE, today - 3)
            .putString(
                AppSettings.KEY_SOURCE_SCORE_UPLOAD_STATE,
                SourceScoreUploadState(uploadedDays = setOf(today - 1)).encode(),
            )
            .commit()

        settings.upsertAll(
            mapOf(
                AppSettings.KEY_SOURCE_SCORE_UPLOAD to true,
                AppSettings.KEY_SOURCE_SCORE_UPLOAD_SINCE to today - 2,
                AppSettings.KEY_SOURCE_SCORE_UPLOAD_STATE to SourceScoreUploadState(withdrawDays = setOf(today - 2)).encode(),
                "reader_theme" to "DARK",
            ),
        )

        assertFalse(fixture.defaultPrefs.contains(AppSettings.KEY_SOURCE_SCORE_UPLOAD))
        assertFalse(fixture.defaultPrefs.contains(AppSettings.KEY_SOURCE_SCORE_UPLOAD_SINCE))
        assertFalse(fixture.defaultPrefs.contains(AppSettings.KEY_SOURCE_SCORE_UPLOAD_STATE))
        assertFalse(settings.isSourceScoreUploadEnabled)
        assertEquals(null, settings.sourceScoreUploadState)
    }

    @Test
    fun `failed combined upload commit rolls back in-memory preferences and survives process recreation`() {
        assumeFalse(EditionProfile.isPure, "upload consent is always off in Pure")
        val fixture = Fixture()
        val settings = fixture.newSettings()
        val today = SourceScoreDays.today(System.currentTimeMillis())
        val original = SourceScoreUploadState(uploadedDays = setOf(today - 1)).encode()
        assertTrue(settings.updateSourceScoreUpload(true, today - 1, original))
        assertTrue(settings.isSourceScoreUploadEnabled)
        assertEquals(today - 1, settings.sourceScoreUploadSince)
        assertEquals(original, settings.sourceScoreUploadState)

        fixture.uploadPrefs.failCommit = true
        assertFalse(settings.updateSourceScoreUpload(false, 0L, null))
        // AOSP commit mutates the in-memory map before returning false; the settings helper must roll it back.
        assertTrue(settings.isSourceScoreUploadEnabled)
        assertEquals(today - 1, settings.sourceScoreUploadSince)
        assertEquals(original, settings.sourceScoreUploadState)
        assertFalse(settings.updateSourceScoreUploadState(null))
        assertEquals(original, settings.sourceScoreUploadState)

        // A new process-backed instance reads the same unchanged disk state.
        val recreated = Fixture(fixture.disk).newSettings()
        assertTrue(recreated.isSourceScoreUploadEnabled)
        assertEquals(today - 1, recreated.sourceScoreUploadSince)
        assertEquals(original, recreated.sourceScoreUploadState)
    }

    @Test
    fun `failed local legacy migration returns false and keeps legacy records for retry and backup gating`() {
        val fixture = Fixture()
        val today = SourceScoreDays.today(System.currentTimeMillis())
        fixture.defaultPrefs.edit()
            .putBoolean(AppSettings.KEY_SOURCE_SCORE_UPLOAD, true)
            .putLong(AppSettings.KEY_SOURCE_SCORE_UPLOAD_SINCE, today - 10)
            .putString(
                AppSettings.KEY_SOURCE_SCORE_UPLOAD_STATE,
                SourceScoreUploadState(uploadedDays = setOf(today - 1)).encode(),
            )
            .commit()
        fixture.keyPrefs.edit()
            .putString(SourceScoreKeyStore.KEY_SEALED, "c2VhbGVk")
            .putString(SourceScoreKeyStore.KEY_IV, "aXY=")
            .commit()
        fixture.uploadPrefs.failCommit = true

        val settings = fixture.newSettings()

        assertFalse(settings.migrateLegacySourceScoreUploadPrefs())
        assertTrue(fixture.defaultPrefs.contains(AppSettings.KEY_SOURCE_SCORE_UPLOAD))
        assertTrue(fixture.defaultPrefs.contains(AppSettings.KEY_SOURCE_SCORE_UPLOAD_SINCE))
        assertTrue(fixture.defaultPrefs.contains(AppSettings.KEY_SOURCE_SCORE_UPLOAD_STATE))
        assertTrue(fixture.disk.getValue("default").containsKey(AppSettings.KEY_SOURCE_SCORE_UPLOAD_STATE))
        assertNull(fixture.uploadPrefs.getString(AppSettings.KEY_SOURCE_SCORE_UPLOAD_STATE, null))
        assertNull(prepareBackupSettings(fixture.newContext()), "backup must stay blocked while legacy keys remain")

        fixture.uploadPrefs.failCommit = false
        assertTrue(settings.migrateLegacySourceScoreUploadPrefs())
        val migrated = SourceScoreUploadState.decode(settings.sourceScoreUploadState)
        assertEquals(setOf(today - 1), migrated.withdrawDays)
        assertFalse(fixture.defaultPrefs.contains(AppSettings.KEY_SOURCE_SCORE_UPLOAD))
        assertNotNull(prepareBackupSettings(fixture.newContext()))
    }

    @Test
    fun `failed legacy key removal restores memory and returns false until the commit succeeds`() {
        val fixture = Fixture()
        val settings = fixture.newSettings()
        val today = SourceScoreDays.today(System.currentTimeMillis())
        fixture.defaultPrefs.edit()
            .putBoolean(AppSettings.KEY_SOURCE_SCORE_UPLOAD, true)
            .putLong(AppSettings.KEY_SOURCE_SCORE_UPLOAD_SINCE, today - 3)
            .putString(
                AppSettings.KEY_SOURCE_SCORE_UPLOAD_STATE,
                SourceScoreUploadState(attemptedDays = setOf(today - 2)).encode(),
            )
            .commit()
        fixture.defaultPrefs.failCommit = true

        assertFalse(settings.migrateLegacySourceScoreUploadPrefs())
        assertTrue(fixture.defaultPrefs.contains(AppSettings.KEY_SOURCE_SCORE_UPLOAD))
        assertTrue(fixture.defaultPrefs.contains(AppSettings.KEY_SOURCE_SCORE_UPLOAD_SINCE))
        assertTrue(fixture.defaultPrefs.contains(AppSettings.KEY_SOURCE_SCORE_UPLOAD_STATE))
        assertTrue(fixture.disk.getValue("default").containsKey(AppSettings.KEY_SOURCE_SCORE_UPLOAD_STATE))

        fixture.defaultPrefs.failCommit = false
        assertTrue(settings.migrateLegacySourceScoreUploadPrefs())
        assertFalse(fixture.defaultPrefs.contains(AppSettings.KEY_SOURCE_SCORE_UPLOAD))
        assertFalse(fixture.defaultPrefs.contains(AppSettings.KEY_SOURCE_SCORE_UPLOAD_SINCE))
        assertFalse(fixture.defaultPrefs.contains(AppSettings.KEY_SOURCE_SCORE_UPLOAD_STATE))
        assertFalse(fixture.disk.getValue("default").containsKey(AppSettings.KEY_SOURCE_SCORE_UPLOAD_STATE))
    }

    @Test
    fun `backup admission stays closed on a failing process and opens after restart cleans the legacy keys`() {
        val fixture = Fixture()
        val today = SourceScoreDays.today(System.currentTimeMillis())
        fixture.defaultPrefs.edit()
            .putBoolean(AppSettings.KEY_SOURCE_SCORE_UPLOAD, true)
            .putLong(AppSettings.KEY_SOURCE_SCORE_UPLOAD_SINCE, today - 3)
            .putString(
                AppSettings.KEY_SOURCE_SCORE_UPLOAD_STATE,
                SourceScoreUploadState(withdrawDays = setOf(today - 1)).encode(),
            )
            .commit()
        fixture.defaultPrefs.failCommit = true

        assertNull(prepareBackupSettings(fixture.newContext()))
        assertTrue(fixture.defaultPrefs.contains(AppSettings.KEY_SOURCE_SCORE_UPLOAD))
        assertTrue(fixture.disk.getValue("default").containsKey(AppSettings.KEY_SOURCE_SCORE_UPLOAD_STATE))

        // A later process reads the unchanged disk state; once its migration commits, the backup gate opens.
        val restarted = Fixture(fixture.disk)
        assertNotNull(prepareBackupSettings(restarted.newContext()))
        assertFalse(restarted.defaultPrefs.contains(AppSettings.KEY_SOURCE_SCORE_UPLOAD))
        assertFalse(restarted.defaultPrefs.contains(AppSettings.KEY_SOURCE_SCORE_UPLOAD_SINCE))
        assertFalse(restarted.defaultPrefs.contains(AppSettings.KEY_SOURCE_SCORE_UPLOAD_STATE))
        assertFalse(restarted.disk.getValue("default").containsKey(AppSettings.KEY_SOURCE_SCORE_UPLOAD_STATE))
    }
}
