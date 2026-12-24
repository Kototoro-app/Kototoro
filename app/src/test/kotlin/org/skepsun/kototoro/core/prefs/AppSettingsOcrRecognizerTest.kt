package org.skepsun.kototoro.core.prefs

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Resources
import android.net.ConnectivityManager
import androidx.preference.PreferenceManager
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.settings.READER_TRANSLATION_VISIBLE_RECOGNIZER_MODEL_IDS

class AppSettingsOcrRecognizerTest {
    private val context = mockk<Context>()
    private val preferences = mockk<SharedPreferences>()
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
        every {
            preferences.getString(AppSettings.KEY_READER_TRANSLATION_PADDLE_OFFICIAL_MODEL_ID, any())
        } answers { stored ?: secondArg() }
    }

    @AfterEach
    fun tearDown() {
        unmockkStatic(PreferenceManager::class)
    }

    @Test
    fun `every recognizer offered in settings stays selected`() {
        val settings = AppSettings(context)
        READER_TRANSLATION_VISIBLE_RECOGNIZER_MODEL_IDS.forEach { modelId ->
            stored = modelId
            withClue(modelId) { settings.readerTranslationAdvancedRecModelId shouldBe modelId }
        }
    }

    @Test
    fun `unknown and unset recognizers use automatic selection`() {
        val settings = AppSettings(context)
        settings.readerTranslationAdvancedRecModelId shouldBe "AUTO"
        stored = "removed_model"
        settings.readerTranslationAdvancedRecModelId shouldBe "AUTO"
    }
}
