package org.skepsun.kototoro.reader.novel.tts.engine

import android.content.Context
import android.os.Bundle
import android.speech.tts.Voice
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.net.toUri
import androidx.preference.PreferenceManager
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.skepsun.kototoro.R
import org.skepsun.kototoro.reader.novel.tts.model.AudioData
import org.skepsun.kototoro.reader.novel.tts.model.Token
import org.skepsun.kototoro.reader.novel.tts.model.TokenType
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

private const val SYSTEM_TTS_TIMEOUT_MS = 15_000L

internal class SystemTtsFailure(message: String, cause: Throwable? = null) : Exception(message, cause)

class SystemTTSEngine internal constructor(
    private val context: Context,
    private val voiceId: String,
    private val openTts: ((TextToSpeech?) -> Unit) -> Unit,
) : TTSEngine {

    constructor(context: Context) : this(
        context,
        PreferenceManager.getDefaultSharedPreferences(context).getString("tts_system_voice", "default") ?: "default",
        { onReady -> openSystemTextToSpeech(context, onReady) },
    )

    private val mutex = Mutex() // 防止并发冲突的绝对屏障

    /** The opened engine, or null when no installed engine starts; opened on first use. */
    private val initDeferred = kotlinx.coroutines.CompletableDeferred<TextToSpeech?>()
    private val initStarted = AtomicBoolean(false)

    private suspend fun awaitTts(): TextToSpeech? {
        if (initStarted.compareAndSet(false, true)) {
            openTts { opened -> initDeferred.complete(opened) }
        }
        return initDeferred.await()
    }

    override suspend fun synthesize(token: Token): Result<AudioData> = mutex.withLock {
        if (token.type == TokenType.PAUSE) {
            return@withLock Result.success(createSilenceWav(token.durationHintMs ?: 300))
        }

        val tts = try {
            withTimeoutOrNull(SYSTEM_TTS_TIMEOUT_MS) { awaitTts() }
        } catch (e: RuntimeException) {
            if (e is kotlin.coroutines.cancellation.CancellationException) throw e
            return@withLock Result.failure(SystemTtsFailure(context.getString(R.string.tts_system_voice_unavailable), e))
        } ?: return@withLock failure(R.string.tts_system_voice_unavailable)
        val voice = try {
            selectVoice(tts)
        } catch (e: SystemTtsFailure) {
            return@withLock Result.failure(e)
        } catch (e: RuntimeException) {
            return@withLock Result.failure(SystemTtsFailure(context.getString(R.string.tts_voice_selection_failed), e))
        }

        val file = File.createTempFile("tts_${token.id}_", ".wav", context.cacheDir)
        var keepFile = false
        try {
            val result = withTimeoutOrNull(SYSTEM_TTS_TIMEOUT_MS) {
                synthesizeToFile(tts, token.text, file)
            } ?: failure(if (voice?.isNetworkConnectionRequired == true) {
                R.string.tts_voice_network_failed
            } else {
                R.string.tts_voice_synthesis_timeout
            })
            keepFile = result.isSuccess
            result
        } finally {
            if (!keepFile) {
                try {
                    tts.stop()
                } finally {
                    file.delete()
                }
            }
        }
    }

    private fun selectVoice(tts: TextToSpeech): Voice? {
        if (voiceId == "default") return tts.voice
        val voices = tts.voices.orEmpty()
        val target = voices.firstOrNull { it.name == voiceId }
        if (target != null && tts.setVoice(target) == TextToSpeech.SUCCESS) return target

        // Some OEM engines only report supported locales. Accept a stored locale only if listed.
        if (voices.isEmpty()) {
            val locale = Locale.forLanguageTag(voiceId)
            if (locale in tts.availableLanguages.orEmpty() && tts.setLanguage(locale) >= TextToSpeech.LANG_AVAILABLE) {
                return tts.voice
            }
        }
        throw SystemTtsFailure(context.getString(R.string.tts_voice_selection_failed))
    }

    private suspend fun synthesizeToFile(tts: TextToSpeech, text: String, file: File): Result<AudioData> =
        suspendCancellableCoroutine { continuation ->
            val id = UUID.randomUUID().toString()
            val completed = AtomicBoolean(false)
            fun complete(result: Result<AudioData>) {
                if (completed.compareAndSet(false, true)) continuation.resume(result) { _, _, _ -> Unit }
            }

            val listener = object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = Unit

                override fun onDone(utteranceId: String?) {
                    if (utteranceId != id) return
                    if (file.length() > 0L) {
                        complete(Result.success(AudioData(file.toUri(), null)))
                    } else {
                        complete(failure(R.string.tts_voice_synthesis_failed))
                    }
                }

                @Deprecated("Deprecated by Android")
                override fun onError(utteranceId: String?) {
                    onError(utteranceId, TextToSpeech.ERROR)
                }

                override fun onError(utteranceId: String?, errorCode: Int) {
                    if (utteranceId != id) return
                    val message = when (errorCode) {
                        TextToSpeech.ERROR_NETWORK, TextToSpeech.ERROR_NETWORK_TIMEOUT -> R.string.tts_voice_network_failed
                        else -> R.string.tts_voice_synthesis_failed
                    }
                    complete(failure(message))
                }
            }

            try {
                tts.setOnUtteranceProgressListener(listener)
                if (tts.synthesizeToFile(text, Bundle(), file, id) != TextToSpeech.SUCCESS) {
                    complete(failure(R.string.tts_voice_synthesis_failed))
                }
            } catch (e: RuntimeException) {
                complete(Result.failure(SystemTtsFailure(context.getString(R.string.tts_voice_synthesis_failed), e)))
            }
        }

    private fun failure(message: Int): Result<AudioData> =
        Result.failure(SystemTtsFailure(context.getString(message)))

    private fun createSilenceWav(
        durationMs: Long,
        sampleRate: Int = 22050
    ): AudioData {
        val numSamples = (durationMs * sampleRate / 1000).toInt()
        val data = ShortArray(numSamples) { 0 }

        val file = File.createTempFile("silence_", ".wav", context.cacheDir)

        FileOutputStream(file).use { fos ->
            // Write basic WAV header
            val dataSize = data.size * 2
            val header = ByteBuffer.allocate(44).apply {
                order(ByteOrder.LITTLE_ENDIAN)
                put("RIFF".toByteArray())
                putInt(36 + dataSize)
                put("WAVE".toByteArray())
                put("fmt ".toByteArray())
                putInt(16) // Subchunk1Size
                putShort(1) // AudioFormat (PCM)
                putShort(1) // NumChannels
                putInt(sampleRate) // SampleRate
                putInt(sampleRate * 2) // ByteRate
                putShort(2) // BlockAlign
                putShort(16) // BitsPerSample
                put("data".toByteArray())
                putInt(dataSize)
            }
            fos.write(header.array())

            // Write short array
            val buffer = ByteBuffer.allocate(dataSize)
            buffer.order(ByteOrder.LITTLE_ENDIAN)
            for (sample in data) {
                buffer.putShort(sample)
            }
            fos.write(buffer.array())
        }

        return AudioData(file.toUri(), durationMs)
    }

    override fun release() {
        if (initDeferred.isCompleted) {
            initDeferred.getCompleted()?.shutdown()
        } else {
            // Opened after release: shut it down as soon as it arrives instead of leaking the binding.
            initDeferred.invokeOnCompletion { initDeferred.getCompleted()?.shutdown() }
        }
    }
}
