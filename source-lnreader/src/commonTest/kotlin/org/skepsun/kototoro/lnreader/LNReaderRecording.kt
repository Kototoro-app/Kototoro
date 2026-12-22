package org.skepsun.kototoro.lnreader

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * A real plugin's traffic, recorded by the JVM online probe and replayed on other engines (JavaScriptCore in the
 * simulator), so the same plugin and the same pages run everywhere without the simulator needing network access.
 */
@Serializable
data class LNReaderRecording(
    val sourceId: String,
    val name: String,
    val code: String,
    val exchanges: Map<String, RecordedResponse>,
    val expectedWorks: List<String>,
    val expectedChapters: Int,
    val expectedTextLength: Int,
)

@Serializable
data class RecordedResponse(val status: Int, val finalUrl: String, val headers: List<List<String>>, val bodyBase64: String)

val recordingJson = Json { ignoreUnknownKeys = true }

fun recordingKey(request: LNReaderHttpRequest): String =
    request.method + " " + request.url + (request.body?.let { " " + it.decodeToString() } ?: "")

@OptIn(ExperimentalEncodingApi::class)
class ReplayHttp(private val recording: LNReaderRecording) : LNReaderHttp {
    override suspend fun execute(request: LNReaderHttpRequest): LNReaderHttpResponse {
        val recorded = recording.exchanges[recordingKey(request)] ?: error("Not recorded: ${recordingKey(request)}")
        return LNReaderHttpResponse(recorded.status, "", recorded.finalUrl, recorded.headers.map { it[0] to it[1] },
            Base64.decode(recorded.bodyBase64))
    }

    override fun decode(bytes: ByteArray, charset: String): String? = null
}
