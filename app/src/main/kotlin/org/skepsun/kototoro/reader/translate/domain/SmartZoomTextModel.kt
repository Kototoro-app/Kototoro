package org.skepsun.kototoro.reader.translate.domain

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.reader.ui.compose.SmartZoomGrid
import org.skepsun.kototoro.reader.ui.compose.SmartZoomModel
import java.nio.FloatBuffer
import javax.inject.Inject
import javax.inject.Singleton

/** Runs the bundled detector: with the ONNX runtime in Standard, with the engine of its own in Pure. */
@Singleton
class SmartZoomTextModel @Inject constructor(
    @ApplicationContext private val context: Context,
) : SmartZoomModel {

    private val lock = Mutex()
    private var detector: Detector? = null

    override suspend fun prepare() {
        withContext(Dispatchers.Default) { lock.withLock { load() } }
    }

    override suspend fun run(input: FloatArray, width: Int, height: Int): SmartZoomGrid? =
        withContext(Dispatchers.Default) {
            lock.withLock {
                val detector = load() ?: return@withLock null
                try {
                    detector.detect(input, width, height)
                } catch (e: Exception) {
                    Log.w(LOG_TAG, "Cannot find lettering for smart zoom", e)
                    null
                }
            }
        }

    override suspend fun release() = lock.withLock {
        detector?.close()
        detector = null
    }

    private fun load(): Detector? {
        detector?.let { return it }
        return try {
            (if (EditionProfile.isPure) NativeDetector(read(WEIGHTS_ASSET)) else OnnxDetector(read(MODEL_ASSET)))
                .also { detector = it }
        } catch (e: Exception) {
            Log.w(LOG_TAG, "Cannot load the smart zoom model", e)
            null
        } catch (e: LinkageError) {
            Log.w(LOG_TAG, "Cannot load the library for the smart zoom model", e)
            null
        }
    }

    private fun read(asset: String) = context.assets.open(asset).use { it.readBytes() }

    private interface Detector : AutoCloseable {
        fun detect(input: FloatArray, width: Int, height: Int): SmartZoomGrid
    }

    private class NativeDetector(weights: ByteArray) : Detector {
        private val handle = SmartZoomNative.load(weights).also { check(it != 0L) { "Unknown weights" } }

        override fun detect(input: FloatArray, width: Int, height: Int): SmartZoomGrid {
            val cells = input.size / 64
            val grid = SmartZoomGrid(scores = FloatArray(2 * cells), edges = FloatArray(8 * cells))
            check(SmartZoomNative.run(handle, input, width, height, grid.scores, grid.edges)) { "Detector failed" }
            return grid
        }

        override fun close() = SmartZoomNative.free(handle)
    }

    private class OnnxDetector(model: ByteArray) : Detector {
        private val session = OrtSession.SessionOptions().use { options ->
            // One run takes milliseconds: more threads and a memory arena would only cost battery and memory.
            options.setIntraOpNumThreads(2)
            options.setCPUArenaAllocator(false)
            OrtEnvironment.getEnvironment().createSession(model, options)
        }

        override fun detect(input: FloatArray, width: Int, height: Int): SmartZoomGrid {
            val shape = longArrayOf(1, 1, height.toLong(), width.toLong())
            return OnnxTensor.createTensor(OrtEnvironment.getEnvironment(), FloatBuffer.wrap(input), shape).use { image ->
                session.run(mapOf("image" to image)).use { result ->
                    fun output(name: String) = (result.get(name).orElseThrow() as OnnxTensor).floatBuffer
                        .let { values -> FloatArray(values.remaining()).also(values::get) }
                    SmartZoomGrid(scores = output("scores"), edges = output("edges"))
                }
            }
        }

        override fun close() = session.close()
    }

    private companion object {
        const val LOG_TAG = "SmartZoom"
        const val MODEL_ASSET = "models/smart_zoom.onnx"
        const val WEIGHTS_ASSET = "models/smart_zoom.weights"
    }
}
