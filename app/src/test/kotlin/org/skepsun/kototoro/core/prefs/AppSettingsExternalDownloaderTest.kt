package org.skepsun.kototoro.core.prefs

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Resources
import android.net.ConnectivityManager
import androidx.preference.PreferenceManager
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class AppSettingsExternalDownloaderTest {
    private val context = mockk<Context>()
    private val preferences = mockk<SharedPreferences>()
    private val editor = mockk<SharedPreferences.Editor>(relaxed = true)
    private var stored: String? = null

    @BeforeEach
    fun setUp() {
        mockkStatic(PreferenceManager::class)
        every { PreferenceManager.getDefaultSharedPreferences(context) } returns preferences
        every { context.getSystemService(Context.CONNECTIVITY_SERVICE) } returns mockk<ConnectivityManager>()
        every { context.resources } returns mockk<Resources> {
            every { getStringArray(any()) } returns emptyArray()
        }
        every { preferences.contains(any()) } returns false
        every { preferences.getString(any(), any()) } answers { secondArg() }
        every { preferences.getStringSet(any(), any()) } answers {
            (secondArg<Set<String>?>() ?: emptySet()).toMutableSet()
        }
        every { preferences.getBoolean(any(), any()) } answers { secondArg() }
        every { preferences.getString(AppSettings.KEY_DOWNLOADS_EXTERNAL_APP, any()) } answers { stored ?: secondArg() }
        every { preferences.edit() } returns editor
        every { editor.putString(AppSettings.KEY_DOWNLOADS_EXTERNAL_APP, any()) } answers {
            stored = secondArg()
            editor
        }
    }

    @AfterEach
    fun tearDown() {
        unmockkStatic(PreferenceManager::class)
    }

    @Test
    fun `nothing is preferred until chosen, and the choice can be changed and cleared`() {
        val settings = AppSettings(context)
        settings.externalDownloaderPackage shouldBe null
        settings.externalDownloaderPackage = "dm.app"
        settings.externalDownloaderPackage shouldBe "dm.app"
        settings.externalDownloaderPackage = "other.app"
        settings.externalDownloaderPackage shouldBe "other.app"
        settings.externalDownloaderPackage = null
        settings.externalDownloaderPackage shouldBe null
        stored = ""
        settings.externalDownloaderPackage shouldBe null
    }
}
