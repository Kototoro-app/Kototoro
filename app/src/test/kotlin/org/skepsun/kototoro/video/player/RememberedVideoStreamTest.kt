package org.skepsun.kototoro.video.player

import eu.kanade.tachiyomi.animesource.model.Video
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class RememberedVideoStreamTest {

	private fun video(title: String, resolution: Int? = null) = Video(
		videoUrl = "https://example.org/$title",
		videoTitle = title,
		resolution = resolution,
	)

	private val episode = listOf(
		video("AniDUB (720p)", 720),
		video("OnWave (1080p)", 1080),
		video("Flarrow Films (1080p)", 1080),
	)

	@Test
	fun `reselects the remembered dub on the next episode`() {
		val remembered = RememberedVideoStream.of(video("OnWave (1080p)", 1080))
		assertEquals(1, episode.indexOfRemembered(remembered))
	}

	@Test
	fun `matches the dub name when the resolution differs`() {
		val remembered = RememberedVideoStream.of(video("Flarrow Films (1080p)", 1080))
		val next = listOf(video("AniDUB (720p)", 720), video("Flarrow Films (720p)", 720))
		assertEquals(1, next.indexOfRemembered(remembered))
	}

	@Test
	fun `prefers the same resolution among streams with the same name`() {
		val remembered = RememberedVideoStream.of(video("OnWave (720p)", 720))
		val next = listOf(video("OnWave (1080p)", 1080), video("OnWave (720p)", 720))
		assertEquals(1, next.indexOfRemembered(remembered))
	}

	@Test
	fun `falls back to a unique resolution when streams were renamed`() {
		val remembered = RememberedVideoStream.of(video("Old name", 480))
		val next = listOf(video("A", 720), video("B", 480))
		assertEquals(1, next.indexOfRemembered(remembered))
	}

	@Test
	fun `ambiguous resolution or nothing remembered keeps the default`() {
		val remembered = RememberedVideoStream.of(video("Gone (1080p)", 1080))
		assertNull(episode.indexOfRemembered(remembered))
		assertNull(episode.indexOfRemembered(null))
	}

	@Test
	fun `round trips through its stored form`() {
		val remembered = RememberedVideoStream("OnWave (1080p)", 1080)
		assertEquals(remembered, RememberedVideoStream.decode(remembered.encode()))
		assertNull(RememberedVideoStream.decode(null))
	}
}
