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
import io.mockk.verify
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class AppSettingsTrackerTwoWayProgressTest {
    private val context = mockk<Context>()
    private val preferences = mockk<SharedPreferences>()
    private val editor = mockk<SharedPreferences.Editor>(relaxed = true)
    private var storedOptIn: Boolean? = null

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
        every { preferences.getBoolean(AppSettings.KEY_TRACKER_TWO_WAY_PROGRESS, any()) } answers {
            storedOptIn ?: secondArg()
        }
        every { preferences.edit() } returns editor
        every { editor.putBoolean(AppSettings.KEY_TRACKER_TWO_WAY_PROGRESS, any()) } answers {
            storedOptIn = secondArg()
            editor
        }
    }

    @AfterEach
    fun tearDown() {
        unmockkStatic(PreferenceManager::class)
    }

    @Test
    fun `two way progress is off with no stored choice`() {
        AppSettings(context).trackerTwoWayProgressEnabled shouldBe false
    }

    @Test
    fun `opt in and opt out persist without changing existing tracker preferences`() {
        val settings = AppSettings(context)
        settings.trackerTwoWayProgressEnabled = true
        AppSettings(context).trackerTwoWayProgressEnabled shouldBe true
        settings.trackerTwoWayProgressEnabled = false
        AppSettings(context).trackerTwoWayProgressEnabled shouldBe false

        verify(exactly = 1) { editor.putBoolean(AppSettings.KEY_TRACKER_TWO_WAY_PROGRESS, true) }
        verify(exactly = 1) { editor.putBoolean(AppSettings.KEY_TRACKER_TWO_WAY_PROGRESS, false) }
        verify(exactly = 0) { editor.putBoolean(AppSettings.KEY_AUTO_TRACKING_SUGGESTIONS, any()) }
        verify(exactly = 0) { editor.clear() }
    }
}
