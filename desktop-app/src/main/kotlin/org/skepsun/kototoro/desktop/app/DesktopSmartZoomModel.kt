package org.skepsun.kototoro.desktop.app

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.skepsun.kototoro.reader.ui.compose.SmartZoomGrid
import org.skepsun.kototoro.reader.ui.compose.SmartZoomModel
import java.nio.FloatBuffer

/** Runs the detector that Android's Standard edition bundles; the build copies its asset into the resources. */
internal class DesktopSmartZoomModel : SmartZoomModel {
    private val lock = Mutex()
    private var session: OrtSession? = null

    override suspend fun prepare() {
        withContext(Dispatchers.Default) { lock.withLock { load() } }
    }

    override suspend fun run(input: FloatArray, width: Int, height: Int): SmartZoomGrid? =
        withContext(Dispatchers.Default) {
            lock.withLock {
                val session = load() ?: return@withLock null
                try {
                    session.detect(input, width, height)
                } catch (error: Exception) {
                    System.err.println("Smart zoom model: ${error.message}")
                    null
                }
            }
        }

    override suspend fun release() = lock.withLock {
        session?.close()
        session = null
    }

    private fun load(): OrtSession? {
        session?.let { return it }
        return try {
            val model = checkNotNull(javaClass.getResourceAsStream(MODEL_RESOURCE)) { "missing $MODEL_RESOURCE" }
                .use { it.readBytes() }
            OrtSession.SessionOptions().use { options ->
                options.setIntraOpNumThreads(2)
                options.setCPUArenaAllocator(false)
                OrtEnvironment.getEnvironment().createSession(model, options)
            }.also { session = it }
        } catch (error: Exception) {
            System.err.println("Smart zoom model: ${error.message}")
            null
        } catch (error: LinkageError) {
            System.err.println("ONNX runtime: ${error.message}")
            null
        }
    }

    private fun OrtSession.detect(input: FloatArray, width: Int, height: Int): SmartZoomGrid {
        val shape = longArrayOf(1, 1, height.toLong(), width.toLong())
        return OnnxTensor.createTensor(OrtEnvironment.getEnvironment(), FloatBuffer.wrap(input), shape).use { image ->
            run(mapOf("image" to image)).use { result ->
                fun output(name: String) = (result.get(name).orElseThrow() as OnnxTensor).floatBuffer
                    .let { values -> FloatArray(values.remaining()).also(values::get) }
                SmartZoomGrid(scores = output("scores"), edges = output("edges"))
            }
        }
    }

    private companion object {
        const val MODEL_RESOURCE = "/models/smart_zoom.onnx"
    }
}
