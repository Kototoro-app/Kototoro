package org.skepsun.kototoro.settings.support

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
import org.skepsun.kototoro.core.prefs.AppSettings

class CacheLimitsTest {

    private val context = mockk<Context>()
    private val preferences = mockk<SharedPreferences>()
    private val editor = mockk<SharedPreferences.Editor>(relaxed = true)
    private val stored = mutableMapOf<String, Any?>()

    @BeforeEach
    fun setUp() {
        mockkStatic(PreferenceManager::class)
        every { PreferenceManager.getDefaultSharedPreferences(context) } returns preferences
        every { context.getSystemService(Context.CONNECTIVITY_SERVICE) } returns mockk<ConnectivityManager>()
        every { context.resources } returns mockk<Resources> {
            every { getStringArray(any()) } returns emptyArray()
        }
        every { preferences.contains(any()) } answers { firstArg<String>() in stored }
        every { preferences.all } answers { stored }
        every { preferences.getString(any(), any()) } answers { stored[firstArg()] as String? ?: secondArg() }
        every { preferences.getInt(any(), any()) } answers { stored[firstArg()] as Int? ?: secondArg() }
        every { preferences.getStringSet(any(), any()) } answers {
            (secondArg<Set<String>?>() ?: emptySet()).toMutableSet()
        }
        every { preferences.getBoolean(any(), any()) } answers { secondArg() }
        every { preferences.edit() } returns editor
        every { editor.putString(any(), any()) } answers {
            stored[firstArg()] = secondArg<String>()
            editor
        }
        every { editor.putInt(any(), any()) } answers {
            stored[firstArg()] = secondArg<Int>()
            editor
        }
    }

    @AfterEach
    fun tearDown() {
        unmockkStatic(PreferenceManager::class)
    }

    private fun AppSettings.limits() = CacheLimits(
        thumbnails = thumbsCacheSizeMb,
        chapterThumbnails = chapterThumbsCacheSizeMb,
        favicons = faviconCacheSizeMb,
        pages = pagesCacheSizeMb,
        novels = novelCacheSizeMb,
        speech = ttsCacheSizeMb,
        upscaledPages = readerSuperResolutionCacheLimitMb,
        video = videoCacheSizeMb,
        videoProxy = videoProxyCacheSizeMb,
        torrent = torrentCacheSizeMb,
        danmaku = videoDanmakuCacheSizeMb,
        network = httpCacheSizeMb,
    )

    @Test
    fun `an untouched app is balanced`() {
        CacheLimitsTier.of(AppSettings(context).limits()) shouldBe CacheLimitsTier.BALANCED
    }

    @Test
    fun `every tier fits what may be stored and reads back as itself`() {
        val settings = AppSettings(context)
        CacheLimitsTier.entries.forEach { tier ->
            val limits = tier.limits ?: return@forEach
            limits.saveTo(settings)
            settings.limits() shouldBe limits
            CacheLimitsTier.of(settings.limits()) shouldBe tier
        }
    }

    @Test
    fun `one limit set on its own is custom`() {
        val settings = AppSettings(context)
        settings.faviconCacheSizeMb = 12
        CacheLimitsTier.of(settings.limits()) shouldBe CacheLimitsTier.CUSTOM
    }

    @Test
    fun `no limit for upscaled pages does not shrink the total`() {
        val balanced = CacheLimitsTier.BALANCED.limits!!
        val unlimited = balanced.copy(upscaledPages = -1)
        unlimited.isUnlimited shouldBe true
        unlimited.total shouldBe balanced.total - balanced.upscaledPages
    }
}
