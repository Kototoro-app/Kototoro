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

/** Runs the detector bundled with the Standard edition. Pure has no ONNX runtime and keeps the plain lens. */
@Singleton
class SmartZoomTextModel @Inject constructor(
    @ApplicationContext private val context: Context,
) : SmartZoomModel {

    private val lock = Mutex()
    private var session: OrtSession? = null

    override suspend fun prepare() {
        if (EditionProfile.isPure) return
        withContext(Dispatchers.Default) { lock.withLock { load() } }
    }

    override suspend fun run(input: FloatArray, width: Int, height: Int): SmartZoomGrid? {
        if (EditionProfile.isPure) return null
        return withContext(Dispatchers.Default) {
            lock.withLock {
                val session = load() ?: return@withLock null
                try {
                    session.detect(input, width, height)
                } catch (e: Exception) {
                    Log.w(LOG_TAG, "Cannot find lettering for smart zoom", e)
                    null
                }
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
            val model = context.assets.open(MODEL_ASSET).use { it.readBytes() }
            OrtSession.SessionOptions().use { options ->
                // One run takes milliseconds: more threads and a memory arena would only cost battery and memory.
                options.setIntraOpNumThreads(2)
                options.setCPUArenaAllocator(false)
                OrtEnvironment.getEnvironment().createSession(model, options)
            }.also { session = it }
        } catch (e: Exception) {
            Log.w(LOG_TAG, "Cannot load the smart zoom model", e)
            null
        } catch (e: LinkageError) {
            Log.w(LOG_TAG, "Cannot load the ONNX runtime", e)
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
        const val LOG_TAG = "SmartZoom"
        const val MODEL_ASSET = "models/smart_zoom.onnx"
    }
}
