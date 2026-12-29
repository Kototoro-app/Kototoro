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
import org.json.JSONArray
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.edition.EditionProfile

class AppSettingsBackupRestoreCompatTest {

	private val context = mockk<Context>()
	private val preferences = mockk<SharedPreferences>(relaxed = true)
	private val editor = mockk<SharedPreferences.Editor>(relaxed = true)

	@BeforeEach
	fun setUp() {
		mockkStatic(PreferenceManager::class)
		every { PreferenceManager.getDefaultSharedPreferences(context) } returns preferences
		every { context.resources } returns mockk<Resources> {
			every { getStringArray(any()) } returns emptyArray()
		}
		every { context.getSystemService(Context.CONNECTIVITY_SERVICE) } returns mockk<ConnectivityManager>()
		every { preferences.edit() } returns editor
		every { preferences.getBoolean(any(), any()) } answers { secondArg() }
		every { preferences.getInt(any(), any()) } answers { secondArg() }
		every { preferences.getLong(any(), any()) } answers { secondArg() }
		every { preferences.getFloat(any(), any()) } answers { secondArg() }
		every { preferences.getString(any(), any()) } answers { secondArg() }
		every { preferences.getStringSet(any(), any()) } answers { (secondArg<Set<String>?>() ?: emptySet()).toMutableSet() }
	}

	@AfterEach
	fun tearDown() {
		unmockkStatic(PreferenceManager::class)
	}

	@Test
	fun `reader menu blur stays visible until explicitly hidden`() {
		val settings = AppSettings(context)
		if (EditionProfile.isPure) {
			// Pure draws no blur: it stays hidden by default and against a restored "show" value.
			settings.isReaderMenuBlurHidden shouldBe true
			every { preferences.getBoolean(AppSettings.KEY_READER_HIDE_MENU_BLUR, any()) } returns false
			AppSettings(context).isReaderMenuBlurHidden shouldBe true
			return
		}
		settings.isReaderMenuBlurHidden shouldBe false

		settings.isReaderMenuBlurHidden = true
		verify { editor.putBoolean(AppSettings.KEY_READER_HIDE_MENU_BLUR, true) }
		every { preferences.getBoolean(AppSettings.KEY_READER_HIDE_MENU_BLUR, any()) } returns true
		AppSettings(context).isReaderMenuBlurHidden shouldBe true
	}

	@Test
	fun `reader live seek respects existing previews and explicit choices`() {
		val settings = AppSettings(context)
		settings.isReaderLiveSeekEnabled shouldBe true
		settings.isReaderSliderPreviewEnabled shouldBe false

		every { preferences.getBoolean(AppSettings.KEY_READER_SLIDER_PREVIEW, any()) } returns true
		settings.isReaderLiveSeekEnabled shouldBe false
		settings.isReaderSliderPreviewEnabled shouldBe true

		every { preferences.getBoolean(AppSettings.KEY_READER_LIVE_SEEK, any()) } returns true
		settings.isReaderLiveSeekEnabled shouldBe true
		settings.isReaderSliderPreviewEnabled shouldBe false

		every { preferences.getBoolean(AppSettings.KEY_READER_LIVE_SEEK, any()) } returns false
		settings.isReaderSliderPreviewEnabled shouldBe true
		every { preferences.getBoolean(AppSettings.KEY_READER_SLIDER_PREVIEW, any()) } returns false
		settings.isReaderLiveSeekEnabled shouldBe false
	}

	@Test
	fun `feed limit restored as long is read and normalized as int`() {
		// A backup restored the value as a long, so getInt rejects it; getSafeInt then recovers the raw value.
		every { preferences.getInt(AppSettings.KEY_FEED_LIMIT, 200) } throws ClassCastException()
		every { preferences.all } returns mutableMapOf<String, Any?>(AppSettings.KEY_FEED_LIMIT to 75L)

		AppSettings(context).feedLimit shouldBe 75

		verify { editor.putInt(AppSettings.KEY_FEED_LIMIT, 75) }
	}

	@Test
	fun `restore retains floating point and string set values`() {
		val settings = AppSettings(context)

		settings.upsertAll(
			mapOf(
				AppSettings.KEY_PAGE_THUMBNAIL_ASPECT_RATIO to 0.75,
				AppSettings.KEY_EXTENSION_LANGUAGES to JSONArray(listOf("en", "ja")),
			),
		)

		verify { editor.putFloat(AppSettings.KEY_PAGE_THUMBNAIL_ASPECT_RATIO, 0.75f) }
		verify { editor.putStringSet(AppSettings.KEY_EXTENSION_LANGUAGES, setOf("en", "ja")) }
	}

	@Test
	fun `restore never writes source score settings over the local ones`() {
		val local = mapOf<String, Any>(
			AppSettings.KEY_SOURCE_SCORE_DOWNLOAD to true,
			AppSettings.KEY_SOURCE_SCORE_ADULT to true,
			AppSettings.KEY_SOURCE_SCORE_REGION to "EU",
			AppSettings.KEY_SOURCE_SCORE_SYNC_STATE to "local",
		)
		val localPrefs = mockk<SharedPreferences>(relaxed = true)
		every { localPrefs.getBoolean(any(), any()) } answers {
			(local[firstArg()] as? Boolean) ?: secondArg()
		}
		every { localPrefs.getString(any(), any()) } answers {
			(local[firstArg()] as? String) ?: secondArg()
		}
		every { context.getSharedPreferences(AppSettings.PREFS_SOURCE_SCORE_LOCAL, Context.MODE_PRIVATE) } returns localPrefs
		every { preferences.all } returns mutableMapOf()
		val settings = AppSettings(context)

		settings.upsertAll(
			mapOf(
				AppSettings.KEY_SOURCE_SCORE_DOWNLOAD to false,
				AppSettings.KEY_SOURCE_SCORE_ADULT to false,
				AppSettings.KEY_SOURCE_SCORE_REGION to "NA",
				AppSettings.KEY_SOURCE_SCORE_SYNC_STATE to "backup",
				AppSettings.KEY_SOURCE_SCORE_UPLOAD to true,
				AppSettings.KEY_SOURCE_SCORE_UPLOAD_SINCE to 123L,
				AppSettings.KEY_SOURCE_SCORE_UPLOAD_STATE to "backup-upload",
				AppSettings.KEY_THEME to "DARK",
			),
		)

		verify(exactly = 0) { editor.putBoolean(AppSettings.KEY_SOURCE_SCORE_DOWNLOAD, any()) }
		verify(exactly = 0) { editor.putBoolean(AppSettings.KEY_SOURCE_SCORE_ADULT, any()) }
		verify(exactly = 0) { editor.putString(AppSettings.KEY_SOURCE_SCORE_REGION, any()) }
		verify(exactly = 0) { editor.putString(AppSettings.KEY_SOURCE_SCORE_SYNC_STATE, any()) }
		verify(exactly = 0) { editor.putBoolean(AppSettings.KEY_SOURCE_SCORE_UPLOAD, any()) }
		verify(exactly = 0) { editor.putLong(AppSettings.KEY_SOURCE_SCORE_UPLOAD_SINCE, any()) }
		verify(exactly = 0) { editor.putString(AppSettings.KEY_SOURCE_SCORE_UPLOAD_STATE, any()) }
		local.keys.forEach { key ->
			verify(exactly = 0) { editor.remove(key) }
		}
		verify(exactly = 0) { localPrefs.edit() }
		settings.isSourceScoreDownloadEnabled shouldBe true
		settings.isSourceScoreAdultEnabled shouldBe true
		settings.sourceScoreRegion.name shouldBe "EU"
		settings.sourceScoreSyncState shouldBe "local"
	}
}
