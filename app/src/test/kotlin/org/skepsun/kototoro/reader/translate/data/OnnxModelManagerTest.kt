package org.skepsun.kototoro.reader.translate.data

import android.content.Context
import io.mockk.every
import io.mockk.mockk
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.skepsun.kototoro.core.prefs.AppSettings

class OnnxModelManagerTest {

    @Test
    fun `an installed model is ready while another one is being downloaded`(@TempDir root: File) = runBlocking {
        val requested = CountDownLatch(1)
        val release = CountDownLatch(1)
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.path == "/slow.onnx") {
                    requested.countDown()
                    release.await(30, TimeUnit.SECONDS)
                }
                return if (request.method == "HEAD") {
                    MockResponse().setHeader("Content-Length", "model".length)
                } else {
                    MockResponse().setBody("model")
                }
            }
        }
        server.start()
        try {
            val context = mockk<Context> { every { getExternalFilesDir(null) } returns root }
            val settings = mockk<AppSettings>(relaxed = true) {
                every { onnxModelSource } returns OnnxModelSource.HUGGING_FACE
            }
            val manager = OnnxModelManager(context, OkHttpClient(), settings)
            fun model(id: String) = OnnxOfficialModel(
                id = id,
                title = id,
                version = "1",
                files = listOf(OnnxModelFile("$id.onnx", server.url("/$id.onnx").toString())),
                description = "",
            )
            val installedDir = manager.ensureModelReady(model("installed"))
            val download = launch(Dispatchers.IO) { manager.ensureModelReady(model("slow")) }
            assertTrue(requested.await(10, TimeUnit.SECONDS))

            assertEquals(installedDir, withTimeout(5_000) { manager.ensureModelReady(model("installed")) })
            assertTrue(download.isActive)

            release.countDown()
            download.join()
            assertTrue(manager.isModelDownloaded("slow"))
        } finally {
            release.countDown()
            server.shutdown()
        }
    }
}
