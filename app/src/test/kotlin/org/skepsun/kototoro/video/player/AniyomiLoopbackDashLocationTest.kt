package org.skepsun.kototoro.video.player

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class AniyomiLoopbackDashLocationTest {
    private val streamId = "543161ad-2757-3cb0-a2eb-df10e9c6c469"

    @Test
    fun `initialization is limited to same stream origin and two known track names`() {
        val origin = "http://127.0.0.1:43137"
        val target = AniyomiLoopbackDashLocation.parse("$origin/$streamId.mpd")!!
        assertEquals("$origin/$streamId/video/init", target.init("video").toString())
        assertEquals("$origin/$streamId/audio/init", target.init("audio").toString())
        assertNull(target.init("../other"))
        assertNull(target.init("subtitle"))
    }

    @Test
    fun `strict parser rejects redirects disguised as authorities and non producer paths`() {
        val urls = listOf(
            "http://127.0.0.1:pass@192.0.2.11:43137/$streamId.mpd",
            "http://user:pass@127.0.0.1:43137/$streamId.mpd",
            "http://192.0.2.11:43137/$streamId.mpd",
            "http://localhost:43137/$streamId.mpd",
            "http://127.1:43137/$streamId.mpd",
            "https://127.0.0.1:43137/$streamId.mpd",
            "http://127.0.0.1:80/$streamId.mpd",
            "http://127.0.0.1:43137/path/$streamId.mpd",
            "http://127.0.0.1:43137/%2e%2e/$streamId.mpd",
            "http://127.0.0.1:43137/$streamId.mpd?session=value",
            "http://127.0.0.1:43137/$streamId.mpd#fragment",
            "http://127.0.0.1:43137/543161ad-2757-4cb0-a2eb-df10e9c6c469.mpd",
        )
        urls.forEach { assertNull(AniyomiLoopbackDashLocation.parse(it), it) }
        assertNotNull(AniyomiLoopbackDashLocation.parse("http://127.0.0.1:43137/$streamId.mpd"))
    }
}
