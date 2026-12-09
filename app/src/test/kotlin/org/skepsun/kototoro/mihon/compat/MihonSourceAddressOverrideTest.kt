package org.skepsun.kototoro.mihon.compat

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.network.SourceHostRewrites

/**
 * Contract test for [MihonSourceAddressOverride].
 *
 * - [MihonSourceAddressOverride.normalize] accepts a bare host (optionally with a port)
 * and the equivalent `https://` form, and rejects anything else (http scheme, paths,
 * user info, whitespace, query strings, blank input);
 * - [MihonSourceAddressOverride.resolve] swaps the authority of an `https` base URL while
 * keeping its path/query, and refuses invalid overrides.
 */
internal class MihonSourceAddressOverrideTest {

    @Test
    fun `normalize accepts bare host`() {
        assertNotNull(MihonSourceAddressOverride.normalize("example.org"))
    }

    @Test
    fun `normalize accepts https url with trailing slash`() {
        assertNotNull(MihonSourceAddressOverride.normalize("https://example.org/"))
    }

    @Test
    fun `normalize accepts host with port`() {
        assertNotNull(MihonSourceAddressOverride.normalize("example.org:8443"))
    }

    @Test
    fun `normalize rejects http scheme`() {
        assertNull(MihonSourceAddressOverride.normalize("http://example.org"))
    }

    @Test
    fun `normalize rejects url with path`() {
        assertNull(MihonSourceAddressOverride.normalize("https://example.org/path"))
    }

    @Test
    fun `normalize rejects url with user info`() {
        assertNull(MihonSourceAddressOverride.normalize("https://u@example.org"))
    }

    @Test
    fun `normalize rejects whitespace`() {
        assertNull(MihonSourceAddressOverride.normalize("a b"))
    }

    @Test
    fun `normalize rejects query string`() {
        assertNull(MihonSourceAddressOverride.normalize("example.org?x=1"))
    }

    @Test
    fun `normalize rejects blank input`() {
        assertNull(MihonSourceAddressOverride.normalize(""))
    }

    @Test
    fun `resolve keeps path of original url`() {
        assertEquals(
            "https://new.org/api",
            MihonSourceAddressOverride.resolve("https://old.org/api", "new.org"),
        )
    }

    @Test
    fun `resolve keeps trailing slash of original url`() {
        assertEquals(
            "https://new.org/",
            MihonSourceAddressOverride.resolve("https://old.org/", "new.org"),
        )
    }

    @Test
    fun `resolve rewrites url without path`() {
        assertEquals(
            "https://new.org",
            MihonSourceAddressOverride.resolve("https://old.org", "new.org"),
        )
    }

    @Test
    fun `resolve rejects invalid address`() {
        assertNull(MihonSourceAddressOverride.resolve("https://old.org/api", "http://new.org"))
    }

    @Test
    fun `a rewrite applies only to the source that set it`() {
        SourceHostRewrites.set("MIHON_1", "old.org", "https://new.org")
        try {
            val url = "https://old.org/a?b=1".toHttpUrl()
            assertEquals("https://new.org/a?b=1", SourceHostRewrites.rewrite(url, "MIHON_1").toString())
            assertNull(SourceHostRewrites.rewrite(url, "MIHON_2"))
            assertNull(SourceHostRewrites.rewrite(url, null))
        } finally {
            SourceHostRewrites.clear("MIHON_1")
        }
    }
}
