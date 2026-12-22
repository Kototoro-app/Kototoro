package org.skepsun.kototoro.lnreader

import platform.Foundation.NSHTTPCookieStorage
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A browser's clearance lands in the system cookie storage and goes out with requests to the site and its subdomains. */
class SystemCookieJarTest {
    private val jar = SystemLNReaderCookieJar(NSHTTPCookieStorage.sharedHTTPCookieStorage)

    @AfterTest
    fun clean() {
        jar.clear("https://www.challenge.example/")
        jar.clear("https://challenge.example/")
    }

    @Test
    fun importedClearanceIsSentToTheSite() {
        val taken = jar.import("https://challenge.example/", listOf(
            "cf_clearance=passed; Domain=.challenge.example; Path=/; Expires=Wed, 01 Jan 2031 00:00:00 GMT; Secure; HttpOnly",
            "theme=dark; Path=/",
        ))
        assertEquals(2, taken)
        val header = jar.cookieHeader("https://www.challenge.example/novels?page=1")!!
        assertTrue("cf_clearance=passed" in header, header)
        assertTrue("theme=dark" in jar.cookieHeader("https://challenge.example/")!!)
        assertNull(jar.cookieHeader("https://other.example/"))
    }
}
