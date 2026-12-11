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
}
