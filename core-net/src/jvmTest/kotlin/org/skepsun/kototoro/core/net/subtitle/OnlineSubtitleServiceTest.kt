package org.skepsun.kototoro.core.net.subtitle

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.test.runTest

class OnlineSubtitleServiceTest {
    private val srt = "1\n00:00:01,000 --> 00:00:02,000\n中文\n"
    private val vtt = "WEBVTT\n\n00:01.000 --> 00:02.000 align:start\nEnglish\n"
    private val query = SubtitleSearchQuery("Show", SubtitleMediaKind.SERIES, season=0, episode=0, languages=listOf("zh-CN", "en-US"))
    private fun provider(
        id: SubtitleProviderId,
        search: suspend (SubtitleSearchQuery) -> List<SubtitleCandidate>,
        download: suspend (SubtitleCandidate) -> SubtitleAsset = { SubtitleAsset("test", srt.encodeToByteArray()) },
    ) = object : SubtitleProvider {
        override val id = id
        override suspend fun search(query: SubtitleSearchQuery) = search(query)
        override suspend fun download(candidate: SubtitleCandidate) = download(candidate)
    }

    @Test fun isolatesFailureAndFiltersMismatchedEpisode() = runTest {
        val successful = provider(SubtitleProviderId.ASSRT, { q ->
            assertEquals(listOf("zh-Hans", "en"), q.languages)
            listOf(
                SubtitleCandidate(SubtitleProviderId.ASSRT, "a", "Show", "zh-CN", season=0, episode=0),
                SubtitleCandidate(SubtitleProviderId.ASSRT, "a", "Show", "zh-CN"),
                SubtitleCandidate(SubtitleProviderId.ASSRT, "b", "Show", "en", season=1, episode=0),
                SubtitleCandidate(SubtitleProviderId.ASSRT, "c", "Show", "zh-TW", season=0, episode=0),
                SubtitleCandidate(SubtitleProviderId.ASSRT, "d", "Show", "zh+en"),
            )
        })
        val fails = provider(SubtitleProviderId.SUBDL, { throw SubtitleProviderException(SubtitleProviderFailure.RATE_LIMIT, 7) })
        val outcomes = mutableListOf<SubtitleProviderResult>()
        val result = OnlineSubtitleService(listOf(successful, fails)).searchAll(query) { outcomes += it }
        assertEquals(listOf("a", "d"), result.map { it.id })
        assertEquals(SubtitleProviderFailure.RATE_LIMIT, outcomes.single { it.provider == SubtitleProviderId.SUBDL }.failure)
        assertEquals(7L, outcomes.single { it.provider == SubtitleProviderId.SUBDL }.retryAfterSeconds)
    }

    @Test fun timeoutIsolatedButParentCancellationPropagates() = runTest {
        val slow = provider(SubtitleProviderId.ASSRT, { delay(500); emptyList() })
        val outcomes = mutableListOf<SubtitleProviderResult>()
        OnlineSubtitleService(listOf(slow), 50).searchAll(query) { outcomes += it }
        assertEquals(SubtitleProviderFailure.NETWORK, outcomes.single().failure)
        assertFailsWith<TimeoutCancellationException> {
            withTimeout(10) { OnlineSubtitleService(listOf(slow), 1000).searchAll(query) }
        }
    }

    @Test fun validatesFormatsAndSafeFilename() {
        val asset = validateOnlineSubtitleAsset(SubtitleAsset("../other\\unsafe?.zip", srt.encodeToByteArray()))
        assertEquals("unsafe_.srt", asset.fileName)
        assertEquals(srt, asset.bytes.decodeToString())
        assertEquals("test.vtt", validateOnlineSubtitleAsset(SubtitleAsset("test.srt", vtt.encodeToByteArray())).fileName)
        assertEquals("test.vtt", validateOnlineSubtitleAsset(SubtitleAsset("test.vtt", vtt.replace("WEBVTT", "WEBVTT\tcaption").encodeToByteArray())).fileName)
        assertEquals(subtitleAssetCacheKey(asset), subtitleAssetCacheKey(asset.copy(fileName="other")))
        assertNotEquals(subtitleAssetCacheKey(asset), subtitleAssetCacheKey(SubtitleAsset("test", vtt.encodeToByteArray())))
    }

    @Test fun rejectsEmptyAndInvalidTimedCues() {
        for (invalid in listOf("WEBVTT\n", "WEBVTT\n\nNOTE\n00:01.000 --> 00:02.000\nComment",
            "1\n00:00:01,000 --> 00:00:02,000\n", "1\n00:99:01,000 --> 00:99:02,000\nText",
            "1\n00:00:02,000 --> 00:00:01,000\nText", "1\n00:00:01,000 --> 00:00:02,000broken\ntext",
            "1\n00:00:01,000 --> 00:00:02,000\n\u0000")) {
            assertFailsWith<SubtitleProviderException>(invalid) { validateOnlineSubtitleAsset(SubtitleAsset("test.srt", invalid.encodeToByteArray())) }
        }
    }

    @Test fun utf16NormalizationBoundAndInvalidSurrogate() {
        fun utf16(text: String): ByteArray = byteArrayOf(-1,-2) + text.toByteArray(Charsets.UTF_16LE)
        assertEquals(srt, validateOnlineSubtitleAsset(SubtitleAsset("test", utf16(srt))).bytes.decodeToString())
        assertEquals(SubtitleProviderFailure.OVERSIZE, assertFailsWith<SubtitleProviderException> {
            validateOnlineSubtitleAsset(SubtitleAsset("test", utf16(srt + "字".repeat(3_000_000))))
        }.reason)
        assertEquals(SubtitleProviderFailure.UNSUPPORTED, assertFailsWith<SubtitleProviderException> {
            validateOnlineSubtitleAsset(SubtitleAsset("test", utf16(srt) + byteArrayOf(0,-40)))
        }.reason)
    }
}

private inline fun <reified T : Throwable> assertFailsWith(message: String = "", block: () -> Unit): T {
    try {
        block()
    } catch (error: Throwable) {
        if (error is T) return error
        throw AssertionError(message, error)
    }
    throw AssertionError("Expected " + T::class.simpleName + ": " + message)
}
