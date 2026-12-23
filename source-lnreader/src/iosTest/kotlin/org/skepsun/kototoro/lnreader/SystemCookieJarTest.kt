package org.skepsun.kototoro.lnreader

import kotlinx.coroutines.runBlocking
import platform.Foundation.NSDate
import platform.Foundation.NSUUID
import platform.Foundation.NSUserDefaults
import platform.Foundation.timeIntervalSince1970
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Each plugin's cookies in their own persistent store: a browser's clearance goes out with that plugin's requests to the
 * site and its subdomains, and never with another plugin's.
 */
class SystemCookieJarTest {
    private val suite = "lnreader.cookies.test." + NSUUID().UUIDString
    private val defaults = NSUserDefaults(suiteName = suite)
    private val root = SystemLNReaderCookieJar(defaults)
    private val jar = root.forPlugin("JSON_LNREADER_a")

    @AfterTest
    fun clean() {
        NSUserDefaults.standardUserDefaults.removePersistentDomainForName(suite)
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
        // `theme` is host-only: the bare host gets it, a subdomain does not.
        assertFalse("theme=dark" in header, header)
        assertTrue("theme=dark" in jar.cookieHeader("https://challenge.example/")!!)
        assertNull(jar.cookieHeader("https://other.example/"))
        // Secure cookies stay off plain HTTP.
        assertEquals("theme=dark", jar.cookieHeader("http://challenge.example/"))
    }

    @Test
    fun pluginsDoNotShareCookies() {
        jar.import("https://shared.example/", listOf("login=a; Path=/; Expires=Wed, 01 Jan 2031 00:00:00 GMT"))
        val other = root.forPlugin("JSON_LNREADER_b")
        assertNull(other.cookieHeader("https://shared.example/"))
        assertTrue(other.export("https://shared.example/").isEmpty())
        other.import("https://shared.example/", listOf("login=b; Path=/"))
        assertEquals("login=a", jar.cookieHeader("https://shared.example/"))
        assertEquals("login=b", other.cookieHeader("https://shared.example/"))

        other.clearAll()
        assertNull(other.cookieHeader("https://shared.example/"))
        assertEquals("login=a", jar.cookieHeader("https://shared.example/"))
    }

    @Test
    fun aSiteCannotSetCookiesForAnotherSite() {
        assertEquals(0, jar.import("https://evil.example/", listOf("token=stolen; Domain=.victim.example; Path=/")))
        assertNull(jar.cookieHeader("https://victim.example/"))
    }

    @Test
    fun persistentCookiesOutliveTheProcessAndSessionCookiesDoNot() {
        jar.import("https://keep.example/", listOf(
            "cf_clearance=kept; Path=/; Expires=Wed, 01 Jan 2031 00:00:00 GMT",
            "session=gone; Path=/",
        ))
        assertEquals(setOf("cf_clearance=kept", "session=gone"), jar.cookieHeader("https://keep.example/")!!.split("; ").toSet())
        // A later launch: a new jar over the same store, started after the cookies were saved.
        val relaunched = SystemLNReaderCookieJar(defaults, "", NSDate().timeIntervalSince1970 + 1).forPlugin("JSON_LNREADER_a")
        assertEquals("cf_clearance=kept", relaunched.cookieHeader("https://keep.example/"))
    }

    @Test
    fun exportedLinesKeepTheCookieScope() {
        jar.import("https://scope.example/", listOf(
            "wide=1; Domain=.scope.example; Path=/",
            "narrow=2; Path=/books",
            "gone=3; Path=/; Max-Age=0",
        ))
        assertEquals(listOf("wide=1; Domain=.scope.example; Path=/"), jar.export("https://scope.example/"))
        val books = jar.export("https://scope.example/books/1")
        assertEquals(listOf("narrow=2; Path=/books", "wide=1; Domain=.scope.example; Path=/"), books)
        assertEquals("wide=1", jar.cookieHeader("https://scope.example/bookshelf"))
    }

    @Test
    fun aJarFromBeforeAnUninstallNeitherWritesNorReads() {
        jar.import("https://late.example/", listOf("old=1; Path=/; Expires=Wed, 01 Jan 2031 00:00:00 GMT"))
        // Uninstalled while a call holding [jar] was still out.
        root.forPlugin("JSON_LNREADER_a").clearAll()
        assertFalse(jar.isCurrent)
        // Reinstalled: the new install's jar.
        val reinstalled = root.forPlugin("JSON_LNREADER_a")
        assertTrue(reinstalled.isCurrent)
        reinstalled.import("https://late.example/", listOf("fresh=1; Path=/; Expires=Wed, 01 Jan 2031 00:00:00 GMT"))
        // The old call's late response and its later reads go nowhere.
        assertEquals(0, jar.import("https://late.example/", listOf("late=1; Path=/; Expires=Wed, 01 Jan 2031 00:00:00 GMT")))
        jar.store("https://late.example/", listOf("late2=1; Path=/"))
        assertNull(jar.cookieHeader("https://late.example/"))
        assertTrue(jar.export("https://late.example/").isEmpty())
        assertEquals("fresh=1", reinstalled.cookieHeader("https://late.example/"))
        // A new root over the same store (a relaunch) sees the current generation.
        assertEquals("fresh=1", SystemLNReaderCookieJar(defaults).forPlugin("JSON_LNREADER_a").cookieHeader("https://late.example/"))
    }

    @Test
    fun aBrowserVerificationFromBeforeAReinstallIsDiscarded() = runBlocking {
        val runtime = LNReaderSourceRuntime(
            engines = { error("no plugin code runs") },
            http = object : LNReaderHttp {
                override val userAgent = "UA"
                override suspend fun execute(request: LNReaderHttpRequest): LNReaderHttpResponse = error("no HTTP expected")
                override fun decode(bytes: ByteArray, charset: String): String? = null
            },
            storage = InMemoryLNReaderStorage(),
            plugins = { emptyList() },
            cookies = root,
        )
        val site = "https://verify.example/"
        jar.import(site, listOf("old=1; Path=/; Expires=Wed, 01 Jan 2031 00:00:00 GMT"))
        val stale = runtime.beginBrowserVerification("JSON_LNREADER_a", site)
        assertEquals(listOf("old=1"), stale.cookies.map { it.substringBefore(';') })
        // Uninstalled and reinstalled while the browser was open.
        root.forPlugin("JSON_LNREADER_a").clearAll()
        val current = runtime.beginBrowserVerification("JSON_LNREADER_a", site)
        assertEquals(stale.generation + 1, current.generation)
        assertTrue(current.cookies.isEmpty(), current.cookies.toString())
        // The old browser's clearance never reaches the reinstalled plugin.
        assertEquals(0, runtime.importCookies(stale, site, listOf("cf_clearance=stale; Path=/")))
        assertNull(root.forPlugin("JSON_LNREADER_a").cookieHeader(site))
        assertEquals(1, runtime.importCookies(current, site, listOf("cf_clearance=ok; Path=/")))
        assertEquals("cf_clearance=ok", root.forPlugin("JSON_LNREADER_a").cookieHeader(site))
    }
}
