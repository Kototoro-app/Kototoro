package org.skepsun.kototoro.core.source

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class SourceHostSettingsTest {
    private val values = HashMap<String, String>()
    private val settings = SourceHostSettings(values::get) { key, value ->
        if (value == null) values.remove(key) else values[key] = value
        true
    }

    @Test
    fun `only the site's own host moves and comes back`() {
        val site = requireNotNull(SourceSite.of("http://Old.example/en", "new.example:8443"))
        assertEquals("https://new.example:8443", site.address)
        assertEquals("https://new.example:8443/a?b=http://old.example/c", site.toSiteUrl("http://old.example/a?b=http://old.example/c"))
        assertEquals("https://cdn.old.example/a", site.toSiteUrl("https://cdn.old.example/a"))
        val page = """<a href="http://old.example/1"> //old.example/2 http:\/\/old.example\/3 u=http%3A%2F%2Fold.example%2F4 """ +
            "http://cdn.old.example/5 http://old.example.net/6 http://old.example:81/7 my-old.example Visit old.example."
        val moved = site.toSite(page)
        assertEquals("""<a href="https://new.example:8443/1"> //new.example:8443/2 https:\/\/new.example:8443\/3 u=http%3A%2F%2Fnew.example:8443%2F4 """ +
            "http://cdn.old.example/5 http://old.example.net/6 http://old.example:81/7 my-old.example Visit new.example:8443.", moved)
        assertEquals(page, site.toOriginal(moved))
        assertEquals("nothing here", site.toSite("nothing here"))
        assertEquals("https://new.example:8443/a\n{\"b\"}\r\n", site.toSiteUrl("http://old.example/a\n{\"b\"}\r\n"))
    }

    @Test
    fun `an address must be an https host and an original must be a web address`() {
        for (invalid in listOf("http://new.example", "https://new.example/path", "https://a@new.example", "not a host",
            "nodots", "https://new.example:0", "https://new.example?x")) {
            assertNull(SourceSite.of("https://old.example", invalid), invalid)
        }
        assertNull(SourceSite.of("某书源", "new.example"))
        // Book sources tag their address to tell variants apart.
        assertEquals("https://old.example", SourceSite.origin("https://old.example#🎃"))
        assertNotNull(SourceSite.of("https://old.example#tag", "https://new.example/"))
    }

    @Test
    fun `rows keep, reset and clear what the user chose`() {
        fun update(node: String, text: String) =
            settings.update("S", "https://old.example/", node, SourcePreferenceValue.Text(text))
        assertEquals(SourcePreferenceUpdateStatus.REJECTED, update("host:user_agent", "中文"))
        assertEquals(SourcePreferenceUpdateStatus.REJECTED, update("host:domain", "http://new.example"))
        assertEquals(SourcePreferenceUpdateStatus.ACCEPTED, update("host:user_agent", " Agent/1 "))
        assertEquals(SourcePreferenceUpdateStatus.ACCEPTED, update("host:domain", "new.example"))
        val rows = settings.nodes("S", "https://old.example/")
        assertEquals(listOf("Agent/1", "https://new.example"), rows.map { (it.value as SourcePreferenceValue.Text).value })
        assertEquals("https://new.example", settings.site("S", "https://old.example/")?.address)
        assertNull(settings.site("other", "https://old.example/"))
        // Saving the default address is no override.
        update("host:domain", "https://old.example")
        assertNull(settings.site("S", "https://old.example/"))
        settings.clear("S")
        assertEquals(emptyMap<String, String>(), values)
        assertFalse(settings.nodes("S", "某书源").last().enabled)
    }
}
