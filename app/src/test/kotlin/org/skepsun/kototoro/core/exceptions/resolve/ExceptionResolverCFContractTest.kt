package org.skepsun.kototoro.core.exceptions.resolve

import okhttp3.Headers
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.exceptions.CloudFlareProtectedException
import org.skepsun.kototoro.core.model.TestContentSource
import org.skepsun.kototoro.core.network.CommonHeaders
import org.skepsun.kototoro.core.network.webview.CF_CLEARANCE_COOKIE

class ExceptionResolverCFContractTest {

    @Test
    fun `manual cloudflare action preserves document url and provides success cookie watch fields`() {
        val originalUrl = "https://manhwaread.com/?s=&sortby=weekly_top&order=desc"
        val exception = CloudFlareProtectedException(
            url = originalUrl,
            source = TestContentSource,
            headers = Headers.headersOf(CommonHeaders.USER_AGENT, "TestAgent/1.0"),
        )

        val action = ExceptionResolver.buildManualCloudFlareAction(exception)

        assertEquals(originalUrl, action.url)
        assertEquals(originalUrl, action.successCookieUrl)
        assertEquals(CF_CLEARANCE_COOKIE, action.successCookieName)
        assertEquals("TestAgent/1.0", action.userAgent)
    }

    @Test
    fun `manual cloudflare action falls back to site root for asset urls`() {
        val exception = CloudFlareProtectedException(
            url = "https://images.manhwaread.com/uploads/chapter/01.jpg",
            source = TestContentSource,
            headers = Headers.headersOf(CommonHeaders.USER_AGENT, "TestAgent/1.0"),
        )

        val action = ExceptionResolver.buildManualCloudFlareAction(exception)

        assertEquals("https://manhwaread.com/", action.url)
        assertEquals("https://manhwaread.com/", action.successCookieUrl)
        assertEquals(CF_CLEARANCE_COOKIE, action.successCookieName)
    }
}
