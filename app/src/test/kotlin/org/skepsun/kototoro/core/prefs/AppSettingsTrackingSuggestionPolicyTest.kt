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
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class AppSettingsTrackingSuggestionPolicyTest {
    private val context = mockk<Context>()
    private val prefs = mockk<SharedPreferences>(relaxed = true)
    private val editor = mockk<SharedPreferences.Editor>(relaxed = true)
    private var hidden = """{"legacy":"Legacy label","jar:photo":"Photo"}"""
    private var enabled = setOf("mihon:other")

    @BeforeEach fun setup() {
        mockkStatic(PreferenceManager::class)
        every { PreferenceManager.getDefaultSharedPreferences(context) } returns prefs
        every { context.getSystemService(Context.CONNECTIVITY_SERVICE) } returns mockk<ConnectivityManager>()
        every { context.resources } returns mockk<Resources> { every { getStringArray(any()) } returns emptyArray() }
        every { prefs.getString(AppSettings.KEY_HIDDEN_TRACKING_SOURCES, any()) } answers { hidden }
        every { prefs.getStringSet(AppSettings.KEY_ENABLED_TRACKING_SOURCES, any()) } answers { enabled }
        every { prefs.edit() } returns editor
        every { editor.putString(AppSettings.KEY_HIDDEN_TRACKING_SOURCES, any()) } answers {
            hidden = secondArg<String>()
            editor
        }
        every { editor.putStringSet(AppSettings.KEY_ENABLED_TRACKING_SOURCES, any()) } answers {
            enabled = secondArg<Set<String>>()
            editor
        }
    }

    @AfterEach fun teardown() = unmockkStatic(PreferenceManager::class)

    @Test fun appliesOneEditorTransactionAndPreservesUntargetedLegacyOptOuts() {
        AppSettings(context).setTrackingSuggestionSourcePolicies(
            mapOf("jar:photo" to "Photo", "aniyomi:new" to "New"),
            TrackingSuggestionSourcePolicy.ENABLED,
        )
        verify(exactly = 1) { prefs.edit(); editor.apply() }
        assertEquals(
            TrackingSuggestionSourcePolicies(
                excluded = mapOf("legacy" to "Legacy label"),
                included = setOf("mihon:other", "jar:photo", "aniyomi:new"),
            ),
            AppSettings(context).trackingSuggestionSourcePolicies(),
        )
    }
}
