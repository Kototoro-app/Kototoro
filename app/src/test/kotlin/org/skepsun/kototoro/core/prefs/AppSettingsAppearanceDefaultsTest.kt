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

class AppSettingsAppearanceDefaultsTest {

	private val context = mockk<Context>()
	private val preferences = mockk<SharedPreferences>()
	private val editor = mockk<SharedPreferences.Editor>(relaxed = true)

	@BeforeEach
	fun setUp() {
		mockkStatic(PreferenceManager::class)
		every { PreferenceManager.getDefaultSharedPreferences(context) } returns preferences
		every { context.getSystemService(Context.CONNECTIVITY_SERVICE) } returns mockk<ConnectivityManager>()
		every { context.resources } returns mockk<Resources> {
			every { getStringArray(any()) } returns emptyArray()
		}
		every { preferences.edit() } returns editor
		every { preferences.contains(any()) } returns false
		every { preferences.getBoolean(any(), any()) } answers { secondArg() }
		every { preferences.getInt(any(), any()) } answers { secondArg() }
		every { preferences.getString(any(), any()) } answers { secondArg() }
		every { preferences.getStringSet(any(), any()) } answers { (secondArg<Set<String>?>() ?: emptySet()).toMutableSet() }
	}

	@AfterEach
	fun tearDown() {
		unmockkStatic(PreferenceManager::class)
	}

	@Test
	fun `modern details dock is enabled by default`() {
		val settings = AppSettings(context)

		settings.isModernDetailsDockEnabled shouldBe true
	}

	@Test
	fun `manga details header defaults to compact`() {
		AppSettings(context).detailsHeaderLayout shouldBe DetailsHeaderLayout.COMPACT
	}

	@Test
	fun `manga details header persists centered selection`() {
		val settings = AppSettings(context)
		settings.detailsHeaderLayout = DetailsHeaderLayout.CENTERED
		verify { editor.putString(AppSettings.KEY_DETAILS_HEADER_LAYOUT, "CENTERED") }
		every { preferences.getString(AppSettings.KEY_DETAILS_HEADER_LAYOUT, any()) } returns "CENTERED"
		AppSettings(context).detailsHeaderLayout shouldBe DetailsHeaderLayout.CENTERED
	}

	@Test
	fun `unknown manga details header setting falls back to compact`() {
		every { preferences.getString(AppSettings.KEY_DETAILS_HEADER_LAYOUT, any()) } returns "unsupported"
		AppSettings(context).detailsHeaderLayout shouldBe DetailsHeaderLayout.COMPACT
	}

	@Test
	fun `panorama transition range is full by default`() {
		val settings = AppSettings(context)

		settings.panoramaTransitionRange shouldBe 100
	}

	@Test
	fun `panorama top opacity defaults to preset value`() {
		val settings = AppSettings(context)

		settings.panoramaTopOpacity shouldBe 90
	}

	@Test
	fun `interface font presets default to Inter`() {
		val settings = AppSettings(context)

		settings.appFontPreset shouldBe AppFontPreset.INTER
		settings.expressiveAppFontPreset shouldBe AppFontPreset.INTER
	}

	@Test
	fun `navigation indicator defaults to labels below with full width off`() {
		val settings = AppSettings(context)

		settings.navIndicatorStyle shouldBe NavIndicatorStyle.LABELS_BELOW
		settings.isNavFullWidth shouldBe false
	}

	@Test
	fun `navigation capsule background is enabled by default`() {
		val settings = AppSettings(context)

		settings.isNavCapsuleEnabled shouldBe true
	}

	@Test
	fun `navigation labels are always visible by default`() {
		val settings = AppSettings(context)

		settings.isNavLabelsAlwaysVisible shouldBe true
	}

	@Test
	fun `default main navigation buttons are home history favourites browse and feed`() {
		val settings = AppSettings(context)

		settings.mainNavItems shouldBe listOf(
			NavItem.HOME,
			NavItem.HISTORY,
			NavItem.FAVORITES,
			NavItem.EXPLORE,
			NavItem.FEED,
		)
	}

	@Test
	fun `2_0_1 forced three item nav default is re-expanded back to five`() {
		every { preferences.getString(AppSettings.KEY_NAV_MAIN, null) } returns "HOME,FAVORITES,EXPLORE"

		val settings = AppSettings(context)

		settings.mainNavItems shouldBe listOf(
			NavItem.HOME,
			NavItem.HISTORY,
			NavItem.FAVORITES,
			NavItem.EXPLORE,
			NavItem.FEED,
		)
	}

	@Test
	fun `user can save home favourites and explore as a custom three item navigation`() {
		var storedNavigation: String? = null
		var legacyMigrationCompleted = false
		every { preferences.getString(AppSettings.KEY_NAV_MAIN, null) } answers { storedNavigation }
		every {
			preferences.getBoolean(AppSettings.KEY_NAV_MAIN_LEGACY_THREE_MIGRATED, false)
		} answers { legacyMigrationCompleted }
		every { editor.putString(AppSettings.KEY_NAV_MAIN, any()) } answers {
			storedNavigation = secondArg()
			editor
		}
		every { editor.putBoolean(AppSettings.KEY_NAV_MAIN_LEGACY_THREE_MIGRATED, any()) } answers {
			legacyMigrationCompleted = secondArg()
			editor
		}
		val settings = AppSettings(context)

		settings.mainNavItems = listOf(
			NavItem.HOME,
			NavItem.FAVORITES,
			NavItem.EXPLORE,
		)

		settings.mainNavItems shouldBe listOf(
			NavItem.HOME,
			NavItem.FAVORITES,
			NavItem.EXPLORE,
		)
	}

	@Test
	fun `legacy surface choices normalize to the standard background`() {
		BackgroundStyle.DYNAMIC_TONAL_GLASS.normalized() shouldBe BackgroundStyle.DEFAULT
		BackgroundStyle.SYSTEM_DYNAMIC_TINT.normalized() shouldBe BackgroundStyle.DEFAULT
		BackgroundStyle.ELEVATED_CONTAINERS.normalized() shouldBe BackgroundStyle.DEFAULT
		BackgroundStyle.DYNAMIC_ARTWORK_BLUR.normalized() shouldBe BackgroundStyle.DYNAMIC_ARTWORK_BLUR
		BackgroundStyle.DYNAMIC_ARTWORK_GALLERY.normalized() shouldBe BackgroundStyle.DYNAMIC_ARTWORK_GALLERY
	}

	@Test
	fun `only semantic page backgrounds are selectable`() {
		BackgroundStyle.selectableEntries shouldBe listOf(
			BackgroundStyle.DEFAULT,
			BackgroundStyle.DYNAMIC_ARTWORK_BLUR,
			BackgroundStyle.DYNAMIC_ARTWORK_GALLERY,
		)
	}

	@Test
	fun `legacy layered background is recognized as a navigation surface`() {
		BackgroundStyle.ELEVATED_CONTAINERS.usesLayeredNavigationSurface shouldBe true
		BackgroundStyle.DEFAULT.usesLayeredNavigationSurface shouldBe false
		BackgroundStyle.DYNAMIC_ARTWORK_BLUR.usesLayeredNavigationSurface shouldBe false
	}

	@Test
	fun `artwork backdrop styles are recognized across both presets`() {
		BackgroundStyle.DYNAMIC_ARTWORK_BLUR.usesArtworkBackdrop shouldBe true
		BackgroundStyle.DYNAMIC_ARTWORK_GALLERY.usesArtworkBackdrop shouldBe true
		BackgroundStyle.DEFAULT.usesArtworkBackdrop shouldBe false
	}
}
