package org.skepsun.kototoro.pure

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Resources
import android.net.ConnectivityManager
import androidx.preference.PreferenceManager
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldNotContain
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.BackupSettingsFilter
import org.skepsun.kototoro.core.prefs.ReaderControl
import org.skepsun.kototoro.reader.translate.domain.nameReviewAllowed
import org.skepsun.kototoro.reader.ui.compose.resolveReaderFloatingControls
import org.skepsun.kototoro.settings.PureSettingsPolicy
import org.skepsun.kototoro.settings.SettingsDestination

class PureTranslationLockTest {

    private val context = mockk<Context>()
    private val store = mutableMapOf<String, Any?>()
    private val preferences = mockk<SharedPreferences>()
    private val editor = mockk<SharedPreferences.Editor>()

    @BeforeEach
    fun setUp() {
        store.clear()
        mockkStatic(PreferenceManager::class)
        every { PreferenceManager.getDefaultSharedPreferences(context) } returns preferences
        every { context.getSystemService(Context.CONNECTIVITY_SERVICE) } returns mockk<ConnectivityManager>()
        every { context.resources } returns mockk<Resources> {
            every { getStringArray(any()) } returns emptyArray()
        }
        every { preferences.edit() } returns editor
        every { preferences.all } answers { store.toMap() }
        every { preferences.contains(any()) } answers { store.containsKey(firstArg()) }
        every { preferences.getBoolean(any(), any()) } answers {
            (store[firstArg()] as? Boolean) ?: secondArg()
        }
        every { preferences.getInt(any(), any()) } answers {
            (store[firstArg()] as? Int) ?: secondArg()
        }
        every { preferences.getString(any(), any()) } answers {
            (store[firstArg()] as? String) ?: secondArg()
        }
        @Suppress("UNCHECKED_CAST")
        every { preferences.getStringSet(any(), any()) } answers {
            (store[firstArg()] as? Set<String>)?.toMutableSet()
                ?: secondArg<Set<String>?>()?.toMutableSet()
        }
        every { editor.putBoolean(any(), any()) } answers {
            store[firstArg()] = secondArg<Boolean>()
            editor
        }
        every { editor.putString(any(), any()) } answers {
            store[firstArg()] = secondArg<String?>()
            editor
        }
        every { editor.putStringSet(any(), any()) } answers {
            store[firstArg()] = secondArg<Set<String>?>()?.toSet()
            editor
        }
        every { editor.remove(any()) } answers {
            store.remove(firstArg())
            editor
        }
        every { editor.apply() } returns Unit
        every { editor.commit() } returns true
    }

    @AfterEach
    fun tearDown() {
        unmockkStatic(PreferenceManager::class)
    }

    @Test
    fun `pure locks all chapter, details, reader, and glossary translation flags even when prefs are true`() {
        assumeTrue(EditionProfile.isPure, "Pure translation locks run on the pure edition flavor")

        val settings = AppSettings(context)
        // Even fresh defaults must exclude TRANSLATE and hide translate UI
        settings.isChapterTranslateButtonVisible.shouldBeFalse()
        settings.isDetailsTranslateButtonVisible.shouldBeFalse()
        settings.isReaderTranslationEnabled.shouldBeFalse()
        settings.isReaderTranslationShowTranslated.shouldBeFalse()
        settings.isBookGlossaryAutoFillEnabled.shouldBeFalse()
        settings.isPresetGlossaryEnabled.shouldBeFalse()
        settings.readerControls shouldNotContain ReaderControl.TRANSLATE

        // Attempting to enable them via raw prefs or setters must still read false
        store[AppSettings.KEY_CHAPTER_TRANSLATE_BUTTON] = true
        store[AppSettings.KEY_DETAILS_TRANSLATE_BUTTON] = true
        store[AppSettings.KEY_READER_TRANSLATION_ENABLED] = true
        store[AppSettings.KEY_READER_TRANSLATION_SHOW_TRANSLATED] = true
        store[AppSettings.KEY_BOOK_GLOSSARY_AUTO_FILL] = true
        store[AppSettings.KEY_PRESET_GLOSSARY] = true
        store[AppSettings.KEY_READER_CONTROLS] = setOf(ReaderControl.TRANSLATE.name, ReaderControl.BOOKMARK.name)

        settings.isChapterTranslateButtonVisible.shouldBeFalse()
        settings.isDetailsTranslateButtonVisible.shouldBeFalse()
        settings.isReaderTranslationEnabled.shouldBeFalse()
        settings.isReaderTranslationShowTranslated.shouldBeFalse()
        settings.isBookGlossaryAutoFillEnabled.shouldBeFalse()
        settings.isPresetGlossaryEnabled.shouldBeFalse()
        settings.readerControls shouldNotContain ReaderControl.TRANSLATE
    }

    @Test
    fun `pure disables name review and omits translate floating control when unavailable`() {
        assumeTrue(EditionProfile.isPure, "Pure flavor disables name review")

        nameReviewAllowed(incognito = false).shouldBeFalse()
        nameReviewAllowed(incognito = true).shouldBeFalse()
        nameReviewAllowed(incognito = null).shouldBeFalse()

        resolveReaderFloatingControls(
            configured = setOf(ReaderControl.TRANSLATE, ReaderControl.BOOKMARK),
            translationAvailable = false,
            translationContextualVisible = true,
        ) shouldNotContain ReaderControl.TRANSLATE
    }

    @Test
    fun `backup restore filter drops all translation, ocr, and glossary keys in pure`() {
        val translationKeys = listOf(
            AppSettings.KEY_CHAPTER_TRANSLATE_BUTTON,
            AppSettings.KEY_DETAILS_TRANSLATE_BUTTON,
            AppSettings.KEY_READER_TRANSLATION_ENABLED,
            AppSettings.KEY_READER_TRANSLATION_SHOW_TRANSLATED,
            AppSettings.KEY_READER_TRANSLATION_SOURCE_LANG,
            AppSettings.KEY_READER_TRANSLATION_TARGET_LANG,
            AppSettings.KEY_READER_TRANSLATION_OCR_MODE,
            AppSettings.KEY_READER_TRANSLATION_OCR_QUALITY,
            AppSettings.KEY_READER_TRANSLATION_MODE,
            AppSettings.KEY_READER_TRANSLATION_API_ENDPOINT,
            AppSettings.KEY_READER_TRANSLATION_API_KEY,
            AppSettings.KEY_READER_TRANSLATION_API_MODEL,
            AppSettings.KEY_READER_TRANSLATION_ONNX_MODEL_ID,
            AppSettings.KEY_BOOK_GLOSSARY_AUTO_FILL,
            AppSettings.KEY_PRESET_GLOSSARY,
            AppSettings.KEY_READER_CONTROLS,
        ) + AppSettings.READER_TRANSLATION_OCR_MODEL_KEYS

        translationKeys.forEach { key ->
            BackupSettingsFilter.isRestorableKey(key, isPure = true).shouldBeFalse()
        }
    }

    @Test
    fun `pure settings policy blocks all translation, ocr, and ai destinations`() {
        val blockedDestinations = listOf(
            SettingsDestination.AISettings,
            SettingsDestination.OcrModelsSettings,
            SettingsDestination.TranslationSettings,
            SettingsDestination.TranslationApiSettings,
        )
        blockedDestinations.forEach { dest ->
            PureSettingsPolicy.isDestinationAllowed(dest, isPure = true).shouldBeFalse()
            PureSettingsPolicy.isDestinationAllowed(dest, isPure = false).shouldBeTrue()
        }
    }
}
