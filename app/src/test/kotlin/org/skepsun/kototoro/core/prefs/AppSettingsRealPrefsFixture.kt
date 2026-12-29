package org.skepsun.kototoro.core.prefs

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Resources
import android.net.ConnectivityManager
import androidx.preference.PreferenceManager
import io.mockk.every
import io.mockk.mockk
import org.skepsun.kototoro.sourcescore.SourceScoreKeyStore

/** An in-memory SharedPreferences that mimics AOSP's memory-first commit failure for real AppSettings tests. */
internal class TestSharedPreferences(
    private val disk: MutableMap<String, Any?>,
) : SharedPreferences {
    private val memory: MutableMap<String, Any?> = HashMap(disk)
    var failCommit: Boolean = false
    var commitCount: Int = 0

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
            commitCount++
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

/** Real AppSettings backed by [TestSharedPreferences], including separate local score/upload/key preference files. */
internal class AppSettingsRealPrefsFixture(seed: Map<String, MutableMap<String, Any?>> = emptyMap()) {
    val disk = mutableMapOf<String, MutableMap<String, Any?>>().apply {
        seed.forEach { (name, values) -> put(name, values.toMutableMap()) }
    }
    val defaultPrefs = TestSharedPreferences(disk.getOrPut("default") { mutableMapOf() })
    val localPrefs = TestSharedPreferences(disk.getOrPut(AppSettings.PREFS_SOURCE_SCORE_LOCAL) { mutableMapOf() })
    val uploadPrefs = TestSharedPreferences(disk.getOrPut(AppSettings.PREFS_SOURCE_SCORE_UPLOAD_LOCAL) { mutableMapOf() })
    val keyPrefs = TestSharedPreferences(disk.getOrPut(SourceScoreKeyStore.PREFS) { mutableMapOf() })

    fun newSettings(): AppSettings {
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
                    AppSettings.PREFS_SOURCE_SCORE_LOCAL -> localPrefs
                    SourceScoreKeyStore.PREFS -> keyPrefs
                    else -> defaultPrefs
                }
            }
        }
        every { PreferenceManager.getDefaultSharedPreferences(context) } returns defaultPrefs
        return AppSettings(context)
    }
}
