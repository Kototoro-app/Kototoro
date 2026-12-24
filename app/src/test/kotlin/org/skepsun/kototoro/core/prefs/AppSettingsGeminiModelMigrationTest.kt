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

class AppSettingsGeminiModelMigrationTest {
    private val context = mockk<Context>()
    private val preferences = mockk<SharedPreferences>()
    private val editor = mockk<SharedPreferences.Editor>(relaxed = true)
    private val stored = mutableMapOf<String, String>()
    private val google = "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions"

    @BeforeEach
    fun setUp() {
        mockkStatic(PreferenceManager::class)
        every { PreferenceManager.getDefaultSharedPreferences(context) } returns preferences
        every { context.getSystemService(Context.CONNECTIVITY_SERVICE) } returns mockk<ConnectivityManager>()
        every { context.resources } returns mockk<Resources> {
            every { getStringArray(any()) } returns emptyArray()
        }
        every { preferences.contains(any()) } answers { firstArg<String>() in stored }
        every { preferences.getString(any(), any()) } answers { stored[firstArg()] ?: secondArg() }
        every { preferences.getStringSet(any(), any()) } answers {
            (secondArg<Set<String>?>() ?: emptySet()).toMutableSet()
        }
        every { preferences.getBoolean(any(), any()) } answers { secondArg() }
        every { preferences.edit() } returns editor
        every { editor.putString(any(), any()) } answers {
            stored[firstArg()] = secondArg()
            editor
        }
    }

    @AfterEach
    fun tearDown() {
        unmockkStatic(PreferenceManager::class)
    }

    @Test
    fun `a retired model saved for Google is replaced`() {
        stored[AppSettings.KEY_READER_TRANSLATION_API_PROVIDER_PRESET] = "GEMINI"
        stored[AppSettings.KEY_READER_TRANSLATION_API_MODEL] = "gemini-2.0-flash-lite"

        AppSettings(context).readerTranslationApiModel shouldBe "gemini-3.1-flash-lite"
    }

    @Test
    fun `a retired model on Google's address is replaced without the preset`() {
        stored[AppSettings.KEY_READER_TRANSLATION_API_PROVIDER_PRESET] = "CUSTOM"
        stored[AppSettings.KEY_READER_TRANSLATION_API_ENDPOINT] = google
        stored[AppSettings.KEY_READER_TRANSLATION_API_MODEL] = "gemini-2.0-flash"

        AppSettings(context).readerTranslationApiModel shouldBe "gemini-3.6-flash"
    }

    @Test
    fun `a model that is still served is kept`() {
        stored[AppSettings.KEY_READER_TRANSLATION_API_PROVIDER_PRESET] = "GEMINI"
        stored[AppSettings.KEY_READER_TRANSLATION_API_MODEL] = "gemini-2.5-flash"
        val before = stored.toMap()

        AppSettings(context)

        stored shouldBe before
    }

    @Test
    fun `a retired name on another host is kept`() {
        stored[AppSettings.KEY_READER_TRANSLATION_API_PROVIDER_PRESET] = "CUSTOM"
        stored[AppSettings.KEY_READER_TRANSLATION_API_ENDPOINT] = "https://proxy.example/v1"
        stored[AppSettings.KEY_READER_TRANSLATION_API_MODEL] = "gemini-2.0-flash"
        val before = stored.toMap()

        AppSettings(context)

        stored shouldBe before
    }
}
