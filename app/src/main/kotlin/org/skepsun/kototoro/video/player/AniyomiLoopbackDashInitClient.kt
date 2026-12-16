package org.skepsun.kototoro.video.player

import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.io.InterruptedIOException
import java.net.Proxy
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The plugin may still be fetching initialization from its upstream on the first local request.
 * Only the two initialization endpoints advertised by the validated loopback stream are eligible.
 */
internal class AniyomiLoopbackDashInitClient(
    private val location: AniyomiLoopbackDashLocation,
    private val perCallTimeoutMs: Long = 10_000,
) {
    private val client = OkHttpClient.Builder()
        .proxy(Proxy.NO_PROXY)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .build()

    fun load(url: HttpUrl, deadlineNanos: Long): ByteArray? {
        if (url != location.init("video") && url != location.init("audio")) return null
        val remainingNanos = deadlineNanos - System.nanoTime()
        val timeoutNanos = minOf(remainingNanos, TimeUnit.MILLISECONDS.toNanos(perCallTimeoutMs))
        if (timeoutNanos <= 0) {

            return null
        }
        val call = client.newCall(
            Request.Builder().url(url)
                .header("Accept", "video/mp4, audio/mp4, application/octet-stream")
                .header("Accept-Encoding", "identity")
                .build(),
        )
        call.timeout().timeout(timeoutNanos, TimeUnit.NANOSECONDS)
        val completion = CountDownLatch(1)
        var result: ByteArray? = null
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {

                completion.countDown()
            }

            override fun onResponse(call: Call, response: Response) {
                try {
                    result = response.use {

                        if (it.code != 200 || it.body.contentLength() > MAX_INIT_BYTES) return@use null
                        val bytes = it.body.source()
                        if (bytes.request(MAX_INIT_BYTES.toLong() + 1)) null else bytes.readByteArray()
                    }
                } catch (e: IOException) {

                } finally {
                    completion.countDown()
                }
            }
        })
        // Media3 cancels its manifest loader by interrupting this thread. An interruptible wait
        // lets us cancel the underlying HTTP call immediately rather than wait out the I/O timeout.
        return try {
            if (completion.await(timeoutNanos, TimeUnit.NANOSECONDS)) result else {
                call.cancel()

                null
            }
        } catch (e: InterruptedException) {
            call.cancel()
            Thread.currentThread().interrupt()
            throw InterruptedIOException("Local DASH initialization interrupted").apply { initCause(e) }
        }
    }

    companion object {
        const val MAX_INIT_BYTES = 512 * 1024
        const val TOTAL_BUDGET_MS = 18_000L
    }
}
