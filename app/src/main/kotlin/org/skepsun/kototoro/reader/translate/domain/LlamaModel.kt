package org.skepsun.kototoro.reader.translate.domain

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** A GGUF model on the processor, through llama.cpp. Only one text can be completed at a time. */
internal class LlamaModel private constructor(private val handle: Long) : AutoCloseable {

    /** The most likely continuation of [prompt], up to the first control token. */
    suspend fun complete(prompt: String, maxTokens: Int): String = withContext(Dispatchers.IO) {
        ensureActive()
        nativeSetCancelled(handle, false)
        coroutineScope {
            // The call below blocks, so a cancelled translation has to be stopped from another thread.
            val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    awaitCancellation()
                } finally {
                    nativeSetCancelled(handle, true)
                }
            }
            try {
                nativeComplete(handle, prompt.toByteArray(), maxTokens)?.decodeToString()
                    ?: throw CancellationException("The translation was stopped")
            } finally {
                watcher.cancel()
            }
        }
    }

    override fun close() = nativeClose(handle)

    companion object {
        private const val CONTEXT_TOKENS = 4096
        private const val MAX_THREADS = 6
        private const val DEFAULT_THREADS = 4

        /** @param libraryDir where the native libraries of the app are; the processor library is picked from it. */
        fun open(model: File, libraryDir: String): LlamaModel {
            System.loadLibrary("kototoro_llama")
            return LlamaModel(
                nativeOpen(model.absolutePath.toByteArray(), libraryDir.toByteArray(), CONTEXT_TOKENS, threadCount(maxFrequencies())),
            )
        }

        /** Slow cores hold the fast ones up, since each step waits for all threads. */
        internal fun threadCount(maxFrequencies: List<Long>): Int {
            val fastest = maxFrequencies.maxOrNull() ?: return DEFAULT_THREADS
            return maxFrequencies.count { it * 10 >= fastest * 7 }.coerceIn(2, MAX_THREADS)
        }

        private fun maxFrequencies(): List<Long> = (0 until Runtime.getRuntime().availableProcessors()).mapNotNull {
            runCatching {
                File("/sys/devices/system/cpu/cpu$it/cpufreq/cpuinfo_max_freq").readText().trim().toLong()
            }.getOrNull()
        }

        @JvmStatic
        private external fun nativeOpen(path: ByteArray, libraryDir: ByteArray, contextTokens: Int, threads: Int): Long

        @JvmStatic
        private external fun nativeComplete(handle: Long, prompt: ByteArray, maxTokens: Int): ByteArray?

        @JvmStatic
        private external fun nativeSetCancelled(handle: Long, isCancelled: Boolean)

        @JvmStatic
        private external fun nativeClose(handle: Long)
    }
}
