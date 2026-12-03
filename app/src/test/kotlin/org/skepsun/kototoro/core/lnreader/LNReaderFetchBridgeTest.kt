package org.skepsun.kototoro.core.lnreader

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.json.JSONObject
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.exceptions.CloudFlareProtectedException
import org.skepsun.kototoro.core.model.ContentSource
import org.skepsun.kototoro.parsers.model.ContentSource as ParserContentSource

class LNReaderFetchBridgeTest {

	private lateinit var server: MockWebServer

	@BeforeEach
	fun setUp() {
		server = MockWebServer()
		server.start()
	}

	@AfterEach
	fun tearDown() {
		server.shutdown()
	}

	@Test
	fun `request init referrer is forwarded as referer header`() = runBlocking {
		server.enqueue(MockResponse().setBody("{}"))
		val referrer = "https://example.com/novel/chapter-11"
		val bridge = LNReaderFetchBridge(OkHttpClient(), "TEST_PLUGIN")

		bridge.fetch(
			server.url("chapter").toString(),
			JSONObject()
				.put("method", "POST")
				.put("referrer", referrer)
				.toString(),
		)

		server.takeRequest().let { request ->
			assertEquals(referrer, request.getHeader("Referer"))
			assertEquals("https://example.com", request.getHeader("Origin"))
		}
	}

	@Test
	fun `text fetch carries authoritative source tag`() = runBlocking {
		server.enqueue(MockResponse().setBody("{}"))
		val source = ContentSource("LNREADER_TEST")
		var capturedSource: ParserContentSource? = null
		val client = OkHttpClient.Builder()
			.addInterceptor { chain ->
				capturedSource = chain.request().tag(ParserContentSource::class.java)
				chain.proceed(chain.request())
			}
			.build()

		LNReaderFetchBridge(client, "TEST_PLUGIN", source)
			.fetch(server.url("chapter").toString())

		assertSame(source, capturedSource)
	}

	@Test
	fun `http errors retain status and body for plugin handling`() = runBlocking {
		server.enqueue(MockResponse().setResponseCode(404).setBody("missing chapter"))
		val bridge = LNReaderFetchBridge(OkHttpClient(), "TEST_PLUGIN")
		val response = JSONObject(bridge.fetch(server.url("chapter").toString()))
		assertFalse(response.getBoolean("ok"))
		assertEquals(404, response.getInt("status"))
		assertEquals("missing chapter", response.getString("text"))
	}

	@Test
	fun `cancelled fetch propagates coroutine cancellation`() {
		server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
		val bridge = LNReaderFetchBridge(OkHttpClient(), "TEST_PLUGIN")
		assertThrows(TimeoutCancellationException::class.java) {
			runBlocking {
				withTimeout(500) { bridge.fetch(server.url("chapter").toString()) }
			}
		}
	}

	@Test
	fun `binary fetch preserves cloudflare exception for repository boundary`() {
		val protectedException = CloudFlareProtectedException(
			url = server.url("challenge").toString(),
			source = ContentSource("LNREADER_TEST"),
			headers = okhttp3.Headers.Builder().build(),
		)
		val client = OkHttpClient.Builder()
			.addInterceptor { throw protectedException }
			.build()
		val bridge = LNReaderFetchBridge(client, "TEST_PLUGIN")

		bridge.fetchBinary(
			url = server.url("proto").toString(),
			bodyBase64 = java.util.Base64.getEncoder().encodeToString(byteArrayOf(1, 2, 3)),
		)

		assertSame(protectedException, bridge.pendingFatalException)
	}

	@Test
	fun `response url is the final url after redirects`() = runBlocking {
		server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", server.url("final").toString()))
		server.enqueue(MockResponse().setBody("done"))
		val response = JSONObject(LNReaderFetchBridge(OkHttpClient(), "TEST_PLUGIN").fetch(server.url("start").toString()))
		assertEquals(server.url("final").toString(), response.getString("url"))
		assertTrue(response.getBoolean("redirected"))
		assertEquals("done", response.getString("text"))
	}

	@Test
	fun `repeated response headers are joined instead of overwritten`() = runBlocking {
		server.enqueue(MockResponse().addHeader("Set-Cookie", "a=1").addHeader("Set-Cookie", "b=2").setBody("x"))
		val response = JSONObject(LNReaderFetchBridge(OkHttpClient(), "TEST_PLUGIN").fetch(server.url("c").toString()))
		assertEquals("a=1, b=2", response.getJSONObject("headers").getString("Set-Cookie"))
	}

	@Test
	fun `response charset override decodes legacy encodings`() = runBlocking {
		val gbk = java.nio.charset.Charset.forName("GBK")
		server.enqueue(MockResponse().setBody(okio.Buffer().write("你好，世界".toByteArray(gbk))))
		val init = JSONObject().put("__responseCharset", "GBK").toString()
		val response = JSONObject(LNReaderFetchBridge(OkHttpClient(), "TEST_PLUGIN").fetch(server.url("c").toString(), init))
		assertEquals("你好，世界", response.getString("text"))
	}

	@Test
	fun `binary payloads keep their raw bytes`() = runBlocking {
		val bytes = byteArrayOf(0, -1, 1, -128, 127)
		server.enqueue(MockResponse().setHeader("Content-Type", "application/octet-stream").setBody(okio.Buffer().write(bytes)))
		server.enqueue(MockResponse().setHeader("Content-Type", "text/html; charset=utf-8").setBody("<p>hi</p>"))
		val bridge = LNReaderFetchBridge(OkHttpClient(), "TEST_PLUGIN")
		val binary = JSONObject(bridge.fetch(server.url("bin").toString()))
		assertEquals(
			bytes.toList(),
			java.util.Base64.getDecoder().decode(binary.getString("bodyBase64")).toList(),
		)
		assertFalse(JSONObject(bridge.fetch(server.url("html").toString())).has("bodyBase64"))
	}

	@Test
	fun `cloudflare 403 without a recognizable challenge opens the verification flow`() = runBlocking {
		server.enqueue(MockResponse().setResponseCode(403).setHeader("cf-ray", "abc-FRA").setBody("Forbidden"))
		val bridge = LNReaderFetchBridge(OkHttpClient(), "TEST_PLUGIN", ContentSource("LNREADER_TEST"))
		val response = JSONObject(bridge.fetch(server.url("ajax").toString(), JSONObject().put("method", "POST").toString()))
		assertEquals(403, response.getInt("status"))
		assertTrue(bridge.pendingFatalException is CloudFlareProtectedException)
	}

	@Test
	fun `plain 403 without cloudflare headers is left to the plugin`() = runBlocking {
		server.enqueue(MockResponse().setResponseCode(403).setBody("nope"))
		val bridge = LNReaderFetchBridge(OkHttpClient(), "TEST_PLUGIN")
		val response = JSONObject(bridge.fetch(server.url("c").toString()))
		assertEquals("nope", response.getString("text"))
		assertEquals(null, bridge.pendingFatalException)
	}
}
