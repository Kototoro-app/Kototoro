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
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class AppSettingsObserveChangesTest {

    private class FakePreferences : SharedPreferences {
        private val memory = mutableMapOf<String, Any?>()
        private val listeners = java.util.Collections.synchronizedSet(
            LinkedHashSet<SharedPreferences.OnSharedPreferenceChangeListener>(),
        )
        val listenerCount: Int get() = synchronized(listeners) { listeners.size }

        private inner class EditorImpl : SharedPreferences.Editor {
            private val operations = mutableListOf<(MutableMap<String, Any?>) -> Unit>()
            private val changedKeys = LinkedHashSet<String>()

            override fun putString(key: String, value: String?): SharedPreferences.Editor {
                operations += { it[key] = value }
                changedKeys += key
                return this
            }

            override fun putStringSet(key: String, values: MutableSet<String>?): SharedPreferences.Editor {
                operations += { it[key] = values?.toSet() }
                changedKeys += key
                return this
            }

            override fun putInt(key: String, value: Int): SharedPreferences.Editor {
                operations += { it[key] = value }
                changedKeys += key
                return this
            }

            override fun putLong(key: String, value: Long): SharedPreferences.Editor {
                operations += { it[key] = value }
                changedKeys += key
                return this
            }

            override fun putFloat(key: String, value: Float): SharedPreferences.Editor {
                operations += { it[key] = value }
                changedKeys += key
                return this
            }

            override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor {
                operations += { it[key] = value }
                changedKeys += key
                return this
            }

            override fun remove(key: String): SharedPreferences.Editor {
                operations += { it.remove(key) }
                changedKeys += key
                return this
            }

            override fun clear(): SharedPreferences.Editor {
                operations += { it.clear() }
                changedKeys += memory.keys
                return this
            }

            override fun commit(): Boolean {
                operations.forEach { it(memory) }
                val snapshot = synchronized(listeners) { listeners.toList() }
                snapshot.forEach { listener ->
                    changedKeys.forEach { key -> listener.onSharedPreferenceChanged(this@FakePreferences, key) }
                }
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
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
            synchronized(listeners) { listeners += listener }
        }
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
            synchronized(listeners) { listeners -= listener }
        }
    }

    private val context = mockk<Context>()
    private val preferences = FakePreferences()

    @BeforeEach
    fun setUp() {
        mockkStatic(PreferenceManager::class)
        every { PreferenceManager.getDefaultSharedPreferences(context) } returns preferences
        every { context.getSystemService(Context.CONNECTIVITY_SERVICE) } returns mockk<ConnectivityManager>()
        every { context.resources } returns mockk<Resources> {
            every { getStringArray(any()) } returns emptyArray()
        }
    }

    @AfterEach
    fun tearDown() {
        unmockkStatic(PreferenceManager::class)
    }

    @Test
    fun `observeChanges and subscribe do not touch local score prefs and still receive default changes`() = runBlocking {
        val settings = AppSettings(context)
        val callbacks = mutableListOf<String?>()
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key -> callbacks += key }
        val received = async(Dispatchers.IO) {
            settings.observeChanges().take(1).toList()
        }
        settings.subscribe(listener)
        try {
            withTimeout(5_000) {
                while (preferences.listenerCount < 2) delay(5)
            }

            settings.isReaderOptimizationEnabled = true

            assertEquals(
                listOf(AppSettings.KEY_READER_OPTIMIZE),
                withTimeout(5_000) { received.await() },
            )
            assertEquals(listOf(AppSettings.KEY_READER_OPTIMIZE), callbacks)

            settings.unsubscribe(listener)
            callbacks.clear()
            settings.isReaderOptimizationEnabled = false
            assertTrue(callbacks.isEmpty(), "unsubscribed listener must stop receiving default changes")
        } finally {
            settings.unsubscribe(listener)
        }
        verify(exactly = 0) { context.getSharedPreferences(any(), any()) }
    }
}
