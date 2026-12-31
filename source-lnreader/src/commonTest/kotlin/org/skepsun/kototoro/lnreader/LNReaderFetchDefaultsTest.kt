package org.skepsun.kototoro.lnreader

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Requests through LNReader's library helpers, not JavaScript's raw fetch. */
class LNReaderFetchDefaultsTest {
    private class RecordingHttp : LNReaderHttp {
        val requests = mutableListOf<LNReaderHttpRequest>()
        override val userAgent = "ConfiguredAgent/1.0"

        override suspend fun execute(request: LNReaderHttpRequest): LNReaderHttpResponse {
            requests += request
            val isProto = request.url.endsWith("/proto")
            return LNReaderHttpResponse(200, "OK", request.url,
                listOf("Content-Type" to if (isProto) "application/octet-stream" else "text/plain"),
                if (isProto) ByteArray(5) else "body".encodeToByteArray())
        }

        override fun decode(bytes: ByteArray, charset: String): String? = null
    }

    private suspend fun requests(script: String): List<LNReaderHttpRequest> {
        val http = RecordingHttp()
        val context = LNReaderPluginContext.load(
            createTestEngine(), "", "header-contract", http, InMemoryLNReaderStorage(),
        )
        try {
            context.runScript(script)
        } finally {
            context.close()
        }
        return http.requests
    }

    private fun LNReaderHttpRequest.values(name: String): List<String> =
        headers.filter { it.first.equals(name, ignoreCase = true) }.map { it.second }

    @Test
    fun helperDefaultsApplyWithoutChangingRawFetchOrTransportHeaders() = runBlockingTest {
        val calls = requests("""
            const f = require('@libs/fetch');
            await f.fetchApi('https://example.test/api');
            await f.fetchText('https://example.test/text');
            await f.fetchProto({
                proto: 'message Req {} message Resp {}',
                requestType: 'Req', responseType: 'Resp', requestData: {}
            }, 'https://example.test/proto');
            await fetch('https://example.test/raw');
            return 'ok';
        """.trimIndent())
        assertEquals(4, calls.size)
        for (call in calls.take(3)) {
            assertEquals(listOf("*/*"), call.values("Accept"))
            assertEquals(listOf("*"), call.values("Accept-Language"))
            assertEquals(listOf("max-age=0"), call.values("Cache-Control"))
            assertEquals(listOf("ConfiguredAgent/1.0"), call.values("User-Agent"))
            assertTrue(call.values("Connection").isEmpty())
            assertTrue(call.values("Accept-Encoding").isEmpty())
            assertTrue(call.values("Sec-Fetch-Mode").isEmpty())
        }
        assertEquals("POST", calls[2].method)
        assertTrue(calls[2].body?.isNotEmpty() == true)
        assertTrue(calls[3].values("Accept").isEmpty())
        assertTrue(calls[3].values("Accept-Language").isEmpty())
        assertTrue(calls[3].values("Cache-Control").isEmpty())
    }

    @Test
    fun plainRecordOverridesCaseInsensitivelyWithoutDuplicatesOrMutation() = runBlockingTest {
        val calls = requests("""
            const f = require('@libs/fetch');
            const init = { headers: {
                'acCEpt': 'application/json',
                'ACCEPT-language': 'en-GB',
                'cache-CONTROL': 'no-cache',
                'user-agent': 'PluginAgent/2.0'
            } };
            await f.fetchApi('https://example.test/override', init);
            if (Object.keys(init.headers).length !== 4) throw Error('mutated caller headers');
            const partial = { headers: {'Accept': 'text/html', 'X-Test': '1'} };
            await f.fetchText('https://example.test/partial', partial);
            if (Object.keys(partial.headers).length !== 2) throw Error('mutated caller headers');
            return 'ok';
        """.trimIndent())
        assertEquals(listOf("application/json"), calls[0].values("Accept"))
        assertEquals(listOf("en-GB"), calls[0].values("Accept-Language"))
        assertEquals(listOf("no-cache"), calls[0].values("Cache-Control"))
        assertEquals(listOf("PluginAgent/2.0"), calls[0].values("User-Agent"))
        assertEquals(listOf("text/html"), calls[1].values("Accept"))
        assertEquals(listOf("*"), calls[1].values("Accept-Language"))
        assertEquals(listOf("max-age=0"), calls[1].values("Cache-Control"))
        assertEquals(listOf("1"), calls[1].values("X-Test"))
    }

    @Test
    fun explicitHeadersInstanceKeepsItsChosenFieldsAndConfiguredUserAgent() = runBlockingTest {
        val calls = requests("""
            const f = require('@libs/fetch');
            const headers = new Headers({'Accept': 'application/json'});
            await f.fetchApi('https://example.test/headers', {headers: headers});
            await f.fetchText('https://example.test/headers-text', {headers: headers}, 'utf-8');
            if (headers.has('Cache-Control')) throw Error('mutated Headers');
            return 'ok';
        """.trimIndent())
        for (call in calls) {
            assertEquals(listOf("application/json"), call.values("Accept"))
            assertTrue(call.values("Accept-Language").isEmpty())
            assertTrue(call.values("Cache-Control").isEmpty())
            assertEquals(listOf("ConfiguredAgent/1.0"), call.values("User-Agent"))
        }
    }
}
