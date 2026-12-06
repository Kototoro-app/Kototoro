package org.skepsun.kototoro.core.network.webview.adblock

import android.content.Context
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebView
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.skepsun.kototoro.browser.BrowserCallback
import org.skepsun.kototoro.browser.BrowserClient
import org.skepsun.kototoro.core.prefs.AppSettings
import java.io.File

class RulesListAdBlockTest {

    @BeforeEach
    @AfterEach
    fun resetAdBlockCache() {
        AdBlock.invalidateRules()
    }

    @Test
    fun `domain and allow rules work across subdomains and paths`() {
        val rules = RulesList().apply {
            add("||doubleclick.net^")
            add("@@||safe.doubleclick.net^")
            add("||ads.example.com/banner.js^")
            add("||example.com/*offer_id=")
        }

        assertNotNull(rules["https://ad.doubleclick.net/pixel.js".toHttpUrl(), null])
        assertNull(rules["https://safe.doubleclick.net/ok.js".toHttpUrl(), null])
        assertNotNull(rules["https://ads.example.com/banner.js?v=1".toHttpUrl(), null])
        assertNotNull(rules["https://ads.example.com/banner.js/sub".toHttpUrl(), null])
        assertNull(rules["https://ads.example.com/banner.json".toHttpUrl(), null])
        assertNull(rules["https://ads.example.com/content.js".toHttpUrl(), null])
        assertNull(rules["https://example.com/manga/chapter-1".toHttpUrl(), null])
    }

    @Test
    fun `blank lines comments and cosmetic rules never match network urls`() {
        val rules = RulesList().apply {
            add("")
            add("   ")
            add("! Comment")
            add("[Adblock Plus 2.0]")
            add("##.adsbox")
            add("manhwaread.com##.popup")
            add("manhwaread.com#@#.popup")
            add("manhwaread.com#?#.popup")
            add("manhwaread.com##div[style\$=\"width\"]")
        }

        assertNull(rules["https://manhwaread.com/manga/chapter-1/image.jpg".toHttpUrl(), null])
        assertNull(rules["https://example.org/app.js".toHttpUrl(), null])
    }

    @Test
    fun `third party modifier respects base url domain and requires known baseUrl`() {
        val rules = RulesList().apply {
            add("||tracker.example.net^\$third-party")
        }

        assertNull(
            rules[
                "https://cdn.tracker.example.net/script.js".toHttpUrl(),
                null,
            ],
        )
        assertNull(
            rules[
                "https://cdn.tracker.example.net/script.js".toHttpUrl(),
                "https://www.tracker.example.net/article".toHttpUrl(),
            ],
        )
        assertNotNull(
            rules[
                "https://cdn.tracker.example.net/script.js".toHttpUrl(),
                "https://manhwaread.com/".toHttpUrl(),
            ],
        )
    }

    @Test
    fun `rules with unsupported modifiers are skipped instead of over-blocking or over-allowing`() {
        val rules = RulesList().apply {
            add("||scoped.example.net^\$domain=onlythis.com")
            add("||images-only.example.net^\$image")
            add("||blocked.example.org^")
            add("@@||blocked.example.org^\$domain=onlythis.com")
        }

        assertNull(rules["https://scoped.example.net/api.json".toHttpUrl(), "https://other.com/".toHttpUrl()])
        assertNull(rules["https://images-only.example.net/index.html".toHttpUrl(), "https://other.com/".toHttpUrl()])
        assertNotNull(rules["https://blocked.example.org/ad.js".toHttpUrl(), "https://other.com/".toHttpUrl()])
    }

    @Test
    fun `large easylist style rule set resolves thousands of lookups fast`() {
        val rules = RulesList()
        repeat(25_000) { idx ->
            rules.add("||ad-domain-$idx.example^")
            rules.add("example-$idx.org##.ad-slot-\$idx")
        }
        repeat(5_000) { idx ->
            rules.add("/adserver/slot-$idx/*")
        }
        rules.add("||blocked-tracker.invalid^")
        rules.add("@@||allowed.blocked-tracker.invalid^")
        rules.trimToSize()

        val missUrl = "https://manhwaread.com/uploads/page-01.webp".toHttpUrl()
        val hitDomain = "https://sub.blocked-tracker.invalid/tag.js".toHttpUrl()
        val allowDomain = "https://allowed.blocked-tracker.invalid/tag.js".toHttpUrl()
        val hitPath = "https://cdn.example.org/adserver/slot-4999/ad.js".toHttpUrl()

        repeat(500) {
            assertNull(rules[missUrl, null])
            assertNotNull(rules[hitDomain, null])
            assertNull(rules[allowDomain, null])
            assertNotNull(rules[hitPath, null])
        }
    }

    @Test
    fun `adblock never blocks cloudflare challenge infrastructure`(@TempDir tempDir: File) {
        val settings = mockk<AppSettings>(relaxed = true) {
            every { isAdBlockEnabled } returns true
        }
        val context = mockk<Context>(relaxed = true) {
            every { externalCacheDir } returns tempDir
            every { cacheDir } returns tempDir
        }
        val adBlock = AdBlock(context, settings)
        val populatedRules = RulesList().apply {
            add("||challenges.cloudflare.com^")
            add("||manhwaread.com^")
            add("/cdn-cgi/challenge-platform/*")
        }
        AdBlock.setRulesForTest(context, populatedRules)

        assertTrue(
            adBlock.shouldLoadUrl(
                "https://challenges.cloudflare.com/turnstile/v0/api.js",
                "https://manhwaread.com/",
            ),
        )
        assertTrue(
            adBlock.shouldLoadUrl(
                "https://manhwaread.com/cdn-cgi/challenge-platform/h/b/orchestrate/chl_page/v1",
                "https://manhwaread.com/",
            ),
        )
        assertFalse(
            adBlock.shouldLoadUrl(
                "https://manhwaread.com/banner.jpg",
                "https://manhwaread.com/",
            ),
        )
    }

    @Test
    fun `adblock handles missing list file cleanly and picks up rules after invalidation`(@TempDir tempDir: File) {
        val settings = mockk<AppSettings>(relaxed = true) {
            every { isAdBlockEnabled } returns true
        }
        val context = mockk<Context>(relaxed = true) {
            every { externalCacheDir } returns tempDir
            every { cacheDir } returns tempDir
        }
        val adBlock = AdBlock(context, settings)

        assertTrue(adBlock.shouldLoadUrl("https://ads.example.com/banner.js", "https://reader.example.org/"))

        val listFile = AdBlock.listFile(context)
        listFile.writeText("||ads.example.com^\n")
        // Cached empty sentinel stays active until updater invalidates it
        assertTrue(adBlock.shouldLoadUrl("https://ads.example.com/banner.js", "https://reader.example.org/"))

        AdBlock.invalidateRules()
        assertFalse(adBlock.shouldLoadUrl("https://ads.example.com/banner.js", "https://reader.example.org/"))
    }

    @Test
    fun `browser client bypasses adblock when disabled or configured to skip challenges`(@TempDir tempDir: File) {
        val callback = mockk<BrowserCallback>(relaxed = true)
        val disabledAdBlock = mockk<AdBlock>(relaxed = true) {
            every { isEnabled } returns false
        }
        val uri = mockk<Uri>()
        val request = mockk<WebResourceRequest> {
            every { url } returns uri
        }
        val webView = mockk<WebView>(relaxed = true)

        val clientDisabled = BrowserClient(callback, disabledAdBlock)
        assertNull(clientDisabled.shouldInterceptRequest(webView, request))
        verify(exactly = 0) { disabledAdBlock.shouldLoadUrl(any<String>(), any()) }
        verify(exactly = 0) { uri.toString() }

        val enabledAdBlock = mockk<AdBlock>(relaxed = true) {
            every { isEnabled } returns true
        }
        val clientBypass = BrowserClient(callback, enabledAdBlock, bypassAdBlock = true)
        assertNull(clientBypass.shouldInterceptRequest(webView, request))
        verify(exactly = 0) { enabledAdBlock.shouldLoadUrl(any<String>(), any()) }

        // Main frame skips adblock and seeds currentPageUrl for subsequent third-party subresource requests
        val settings = mockk<AppSettings>(relaxed = true) {
            every { isAdBlockEnabled } returns true
        }
        val context = mockk<Context>(relaxed = true) {
            every { externalCacheDir } returns tempDir
            every { cacheDir } returns tempDir
        }
        val realAdBlock = AdBlock(context, settings)
        AdBlock.setRulesForTest(
            context,
            RulesList().apply {
                add("||example.org/app.js^\$third-party")
                add("||ads.example.com^")
            },
        )
        val mainFrameUri = mockk<Uri> {
            every { this@mockk.toString() } returns "https://example.org/reader"
        }
        val mainFrameRequest = mockk<WebResourceRequest> {
            every { isForMainFrame } returns true
            every { url } returns mainFrameUri
        }
        val firstPartySubUri = mockk<Uri> {
            every { this@mockk.toString() } returns "https://example.org/app.js"
        }
        val firstPartySubRequest = mockk<WebResourceRequest> {
            every { isForMainFrame } returns false
            every { url } returns firstPartySubUri
        }
        val adSubUri = mockk<Uri> {
            every { this@mockk.toString() } returns "https://cdn.ads.example.com/pixel.js"
        }
        val adSubRequest = mockk<WebResourceRequest> {
            every { isForMainFrame } returns false
            every { url } returns adSubUri
        }

        val activeClient = BrowserClient(callback, realAdBlock)
        assertNull(activeClient.shouldInterceptRequest(webView, mainFrameRequest))
        assertNull(activeClient.shouldInterceptRequest(webView, firstPartySubRequest))
        assertNotNull(activeClient.shouldInterceptRequest(webView, adSubRequest))

        assertEquals(true, enabledAdBlock.isEnabled)
    }
}
