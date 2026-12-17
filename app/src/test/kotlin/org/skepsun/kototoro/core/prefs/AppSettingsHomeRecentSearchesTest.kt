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

class AppSettingsHomeRecentSearchesTest {
    private val context = mockk<Context>()
    private val preferences = mockk<SharedPreferences>()
    private val editor = mockk<SharedPreferences.Editor>(relaxed = true)
    private var storedVisibility: Boolean? = null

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
        every { preferences.getBoolean(AppSettings.KEY_HOME_SHOW_RECENT_SEARCHES, any()) } answers {
            storedVisibility ?: secondArg()
        }
        every { preferences.edit() } returns editor
        every { editor.putBoolean(AppSettings.KEY_HOME_SHOW_RECENT_SEARCHES, any()) } answers {
            storedVisibility = secondArg()
            editor
        }
    }

    @AfterEach
    fun tearDown() {
        unmockkStatic(PreferenceManager::class)
    }

    @Test
    fun `recent searches remain visible without an explicit choice`() {
        AppSettings(context).homeShowRecentSearches shouldBe true
    }

    @Test
    fun `hide and restore persist independently of search settings`() {
        val settings = AppSettings(context)
        settings.homeShowRecentSearches = false
        AppSettings(context).homeShowRecentSearches shouldBe false
        settings.homeShowRecentSearches = true
        AppSettings(context).homeShowRecentSearches shouldBe true

        verify(exactly = 1) { editor.putBoolean(AppSettings.KEY_HOME_SHOW_RECENT_SEARCHES, false) }
        verify(exactly = 1) { editor.putBoolean(AppSettings.KEY_HOME_SHOW_RECENT_SEARCHES, true) }
        verify(exactly = 0) { editor.putStringSet(AppSettings.KEY_SEARCH_SUGGESTION_TYPES, any()) }
        verify(exactly = 0) { editor.clear() }
    }
}
