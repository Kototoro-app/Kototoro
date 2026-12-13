package org.skepsun.kototoro.settings.sources.unified

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class UnifiedSourceWebsiteTest {
    @Test
    fun canonicalizesDeclaredSiteWithoutLosingPathOrCustomPort() {
        val site = declaredSourceWebsite(" Example ") { " HTTPS://EXAMPLE.org:8443/read%20here " }

        assertEquals("https://example.org:8443/read%20here", site?.url)
        assertEquals("Example\nhttps://example.org:8443/read%20here", site?.label)
    }

    @Test
    fun ignoresAbsentOrNonWebSites() {
        val nonWeb = listOf(
            null,
            "",
            "NONE",
            "//example.org",
            "https://",
            "https://bad host",
            "https://good.example\\@other.example",
            "javascript:alert(1)",
            "file:///etc/hosts",
            "content://provider/document",
            "intent://example.org",
            "https://example.org:99999",
        )
        nonWeb.forEach { address ->
            assertNull(declaredSourceWebsite("Source") { address }, address)
        }
    }

    @Test
    fun doesNotOpenCredentialsOrRequestContextAsAWebsite() {
        val requestUrls = listOf(
            "https://user:password@example.org",
            "https://example.org?token=private",
            "https://example.org#access_token=private",
        )
        requestUrls.forEach { address ->
            assertNull(declaredSourceWebsite("Source") { address })
        }
    }

    @Test
    fun invalidProviderGetterDoesNotBreakOtherSites() {
        val failed = declaredSourceWebsite("Broken Provider") { error("unavailable") }
        val valid = requireNotNull(declaredSourceWebsite("Working Provider") { "http://example.org" })

        assertNull(failed)
        assertEquals(listOf(valid), sourceWebsites(listOfNotNull(failed, valid)))
    }

    @Test
    fun keepsDifferentSitesAndPathsButDeduplicatesIdenticalDestinations() {
        val first = requireNotNull(declaredSourceWebsite("A") { "https://example.org" })
        val alias = requireNotNull(declaredSourceWebsite("Alias") { "HTTPS://EXAMPLE.ORG:443/" })
        val second = requireNotNull(declaredSourceWebsite("B") { "https://example.org/second" })
        val third = requireNotNull(declaredSourceWebsite("C") { "https://other.example" })

        assertEquals(listOf(first, second, third), sourceWebsites(listOf(third, first, alias, second)))
    }

    @Test
    fun previewAcceptsExplicitHttpsOnlyAndDeduplicatesSharedHomepages() {
        val first = requireNotNull(previewWebsite("First", "HTTPS://MANGADEX.ORG:443/"))
        val alias = requireNotNull(previewWebsite("Second", "https://mangadex.org"))
        assertEquals("https://mangadex.org", first.url)
        assertEquals(listOf(first), sourceWebsites(listOf(first, alias)))
    }

    @Test
    fun previewRejectsIpLocalAndRequestUrlsWithoutChangingRuntimeRules() {
        listOf(
            null, "", "http://mangadex.org", "https://mangadex.org:8443",
            "https://mangadex.org?secret", "https://user@mangadex.org",
            "https://127.0.0.1", "https://127.1", "https://0x7f.0x1", "https://[::1]",
            "https://2130706433", "https://localhost", "https://localhost.", "https://foo.local",
            "https://foo.home.arpa", "https://sub.example.org", "https://foo.internal",
            "intent://mangadex.org", "file:///tmp/index.html",
        ).forEach { assertNull(previewWebsite("Site", it), it) }
        assertEquals("http://localhost", declaredSourceWebsite("") { "http://localhost" }?.url)
    }

    @Test
    fun previewAllowsOnlySameOriginNavigation() {
        val site = requireNotNull(previewWebsite("Site", "https://mangadex.org/en"))
        assertEquals(true, site.allowsPreviewRequest("https://MANGADEX.org:443/search?q=x"))
        listOf(
            "https://mangadex.org.other.net", "https://www.mangadex.org", "https://mangadex.org:444",
            "https://user@mangadex.org", "https://mangadex.org@other.net", "http://mangadex.org",
            "javascript:alert(1)", "about:blank", "data:text/plain,hello", "file:///index", "malformed url",
        ).forEach { assertEquals(false, site.allowsPreviewRequest(it), it) }
    }
}
