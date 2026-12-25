package org.skepsun.kototoro.pure

import android.net.Uri
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.settings.sources.unified.UnifiedAddRepoDeepLinkParser
import org.skepsun.kototoro.settings.sources.unified.UnifiedAddRepoDeepLinkResolution
import org.skepsun.kototoro.settings.sources.unified.UnifiedSourceKind

class UnifiedAddRepoDeepLinkPureTest {

    private fun mockUri(
        scheme: String,
        kind: String? = null,
        url: String? = null,
    ): Uri = mockk {
        every { this@mockk.scheme } returns scheme
        every { getQueryParameter(UnifiedAddRepoDeepLinkParser.PARAM_KIND) } returns kind
        every { getQueryParameter(UnifiedAddRepoDeepLinkParser.PARAM_URL) } returns url
    }

    @Test
    fun `pure accepts kototoro jar and mihon deep links`() {
        val jarResolution = UnifiedAddRepoDeepLinkParser.resolve(
            uri = mockUri("kototoro", kind = "jar", url = "https://example.com/jar/index.min.json"),
            isPure = true,
        )
        val jarAccepted = assertInstanceOf(UnifiedAddRepoDeepLinkResolution.Accepted::class.java, jarResolution)
        assertEquals(UnifiedSourceKind.JAR, jarAccepted.kind)
        assertEquals("https://example.com/jar/index.min.json", jarAccepted.url)

        val mihonResolution = UnifiedAddRepoDeepLinkParser.resolve(
            uri = mockUri("kototoro", kind = "MIHON", url = "https://example.com/mihon/index.min.json"),
            isPure = true,
        )
        val mihonAccepted = assertInstanceOf(UnifiedAddRepoDeepLinkResolution.Accepted::class.java, mihonResolution)
        assertEquals(UnifiedSourceKind.MIHON, mihonAccepted.kind)
        assertEquals("https://example.com/mihon/index.min.json", mihonAccepted.url)
    }

    @Test
    fun `pure accepts tachiyomi scheme as mihon and kind-less kototoro links`() {
        val tachiyomiResolution = UnifiedAddRepoDeepLinkParser.resolve(
            uri = mockUri("tachiyomi", url = "https://example.com/tachiyomi/index.min.json"),
            isPure = true,
        )
        val tachiyomiAccepted = assertInstanceOf(
            UnifiedAddRepoDeepLinkResolution.Accepted::class.java,
            tachiyomiResolution,
        )
        assertEquals(UnifiedSourceKind.MIHON, tachiyomiAccepted.kind)
        assertEquals("https://example.com/tachiyomi/index.min.json", tachiyomiAccepted.url)

        val autoResolution = UnifiedAddRepoDeepLinkParser.resolve(
            uri = mockUri("kototoro", url = "https://example.com/index.min.json"),
            isPure = true,
        )
        val autoAccepted = assertInstanceOf(UnifiedAddRepoDeepLinkResolution.Accepted::class.java, autoResolution)
        assertEquals(null, autoAccepted.kind)
        assertEquals("https://example.com/index.min.json", autoAccepted.url)
    }

    @Test
    fun `pure rejects aniyomi and anikku schemes even with mihon kind override`() {
        for (scheme in listOf("aniyomi", "anikku", "ANIYOMI")) {
            val plain = UnifiedAddRepoDeepLinkParser.resolve(
                uri = mockUri(scheme, url = "https://example.com/index.min.json"),
                isPure = true,
            )
            assertInstanceOf(UnifiedAddRepoDeepLinkResolution.Rejected::class.java, plain)

            val overridden = UnifiedAddRepoDeepLinkParser.resolve(
                uri = mockUri(scheme, kind = "mihon", url = "https://example.com/index.min.json"),
                isPure = true,
            )
            assertInstanceOf(UnifiedAddRepoDeepLinkResolution.Rejected::class.java, overridden)
        }
    }

    @Test
    fun `pure rejects all non-jar non-mihon repository kinds`() {
        val disallowedKinds = UnifiedSourceKind.entries - setOf(UnifiedSourceKind.JAR, UnifiedSourceKind.MIHON)
        assertTrue(disallowedKinds.isNotEmpty())

        for (kind in disallowedKinds) {
            assertFalse(UnifiedAddRepoDeepLinkParser.isKindAllowed(kind, isPure = true))
            val uriResolution = UnifiedAddRepoDeepLinkParser.resolve(
                uri = mockUri("kototoro", kind = kind.name, url = "https://example.com/repo.json"),
                isPure = true,
            )
            val rejected = assertInstanceOf(UnifiedAddRepoDeepLinkResolution.Rejected::class.java, uriResolution)
            assertEquals(kind, rejected.kind)

            val extraResolution = UnifiedAddRepoDeepLinkParser.resolve(
                uri = null,
                extraKind = kind,
                extraUrl = "https://example.com/repo.json",
                isPure = true,
            )
            assertInstanceOf(UnifiedAddRepoDeepLinkResolution.Rejected::class.java, extraResolution)
        }
    }

    @Test
    fun `standard accepts aniyomi scheme and all repository kinds`() {
        val aniyomiResolution = UnifiedAddRepoDeepLinkParser.resolve(
            uri = mockUri("aniyomi", url = "https://example.com/anime/index.min.json"),
            isPure = false,
        )
        val accepted = assertInstanceOf(UnifiedAddRepoDeepLinkResolution.Accepted::class.java, aniyomiResolution)
        assertEquals(UnifiedSourceKind.ANIYOMI, accepted.kind)

        for (kind in UnifiedSourceKind.entries) {
            assertTrue(UnifiedAddRepoDeepLinkParser.isKindAllowed(kind, isPure = false))
        }
    }
}
