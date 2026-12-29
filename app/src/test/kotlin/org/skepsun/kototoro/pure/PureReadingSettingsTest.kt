package org.skepsun.kototoro.pure

import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.BackupSettingsFilter
import org.skepsun.kototoro.core.prefs.ReaderMode
import org.skepsun.kototoro.settings.compose.PURE_DEFAULT_READING_MODES
import org.skepsun.kototoro.settings.compose.pureDefaultReadingMode

class PureReadingSettingsTest {

    private val store = mutableMapOf<String, Any?>()
    private val editor = mockk<SharedPreferences.Editor> {
        every { putString(any(), any()) } answers {
            store[firstArg()] = secondArg<String?>()
            this@mockk
        }
        every { apply() } returns Unit
    }
    private val preferences = mockk<SharedPreferences>(relaxed = true) {
        every { edit() } returns editor
        every { getString(any(), any()) } answers { store[firstArg()] as? String ?: secondArg() }
        every { getBoolean(any(), any()) } answers { store[firstArg()] as? Boolean ?: secondArg() }
    }
    private val context = mockk<Context>(relaxed = true) {
        every { getSystemService(Context.CONNECTIVITY_SERVICE) } returns mockk<ConnectivityManager>()
    }
    private lateinit var settings: AppSettings

    @BeforeEach
    fun setUp() {
        mockkStatic(PreferenceManager::class)
        every { PreferenceManager.getDefaultSharedPreferences(context) } returns preferences
        settings = AppSettings(context)
    }

    @AfterEach
    fun tearDown() = unmockkStatic(PreferenceManager::class)

    @Test
    fun `each offered mode is stored and shown as itself`() {
        PURE_DEFAULT_READING_MODES shouldBe listOf(ReaderMode.REVERSED, ReaderMode.STANDARD, ReaderMode.WEBTOON)
        PURE_DEFAULT_READING_MODES.forEach { mode ->
            settings.prefs.edit { putString(AppSettings.KEY_READER_MODE, mode.name) }
            settings.defaultReaderMode shouldBe mode
            pureDefaultReadingMode(settings.defaultReaderMode) shouldBe mode
        }
    }

    @Test
    fun `modes of the full app show as left to right without being rewritten`() {
        listOf(ReaderMode.VERTICAL, ReaderMode.CONTINUOUS_HORIZONTAL).forEach { mode ->
            store[AppSettings.KEY_READER_MODE] = mode.name
            pureDefaultReadingMode(settings.defaultReaderMode) shouldBe ReaderMode.STANDARD
            store[AppSettings.KEY_READER_MODE] shouldBe mode.name
        }
    }

    @Test
    fun `screen stays on and volume buttons are off by default`() {
        settings.isReaderKeepScreenOn shouldBe true
        settings.isReaderVolumeButtonsEnabled shouldBe false
        store[AppSettings.KEY_READER_SCREEN_ON] = false
        store[AppSettings.KEY_READER_VOLUME_BUTTONS] = true
        settings.isReaderKeepScreenOn shouldBe false
        settings.isReaderVolumeButtonsEnabled shouldBe true
    }

    @Test
    fun `pure restores all three reading settings`() {
        listOf(
            AppSettings.KEY_READER_MODE,
            AppSettings.KEY_READER_SCREEN_ON,
            AppSettings.KEY_READER_VOLUME_BUTTONS,
        ).forEach { BackupSettingsFilter.isRestorableKey(it, isPure = true) shouldBe true }
    }
}
