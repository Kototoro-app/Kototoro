package org.skepsun.kototoro.reader.novel.tts.engine

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import android.util.Log
import org.skepsun.kototoro.R

private const val TAG = "SystemTextToSpeech"

/** The platform engine owns the inventory, including voices that require an internet connection. */
internal fun List<Voice>.sortedSystemVoices(): List<Voice> = sortedWith(
    compareBy<Voice>({ it.locale.displayName }, { !it.isNetworkConnectionRequired }, { it.name }),
)

internal fun Voice.systemVoiceLabel(context: Context): String {
    val transport = if (isNetworkConnectionRequired) R.string.tts_voice_network else R.string.tts_voice_on_device
    return context.getString(R.string.tts_voice_catalog_label, locale.displayName, name, context.getString(transport))
}

/**
 * Opens the system text-to-speech engine and hands it to [onReady] once initialized, or null when no installed engine
 * starts.
 *
 * `TextToSpeech(context, listener)` binds the user's default engine (`tts_default_synth`); with no default chosen it
 * only falls back to engines that are system apps, and fails otherwise. Phones whose engine ships as an ordinary app
 * (Xiaomi's speech engine, with no default ever picked in the system settings) therefore reported `ERROR` on every
 * start and the reader stayed silent. When the default fails, each installed engine is tried by package, in the
 * order the system lists them.
 *
 * [onReady] runs on whichever thread the engine reports initialization on; it may also run before this returns.
 */
fun openSystemTextToSpeech(context: Context, onReady: (TextToSpeech?) -> Unit) {
    val appContext = context.applicationContext
    TtsAttempt(appContext, enginePackage = null) { defaultTts, ok ->
        if (ok) {
            onReady(defaultTts)
            return@TtsAttempt
        }
        val engines = runCatching { defaultTts.engines.map { it.name } }.getOrDefault(emptyList())
        defaultTts.shutdown()
        Log.w(TAG, "Default text-to-speech engine failed to start; trying installed engines $engines")
        tryEngines(appContext, engines, 0, onReady)
    }.start()
}

private fun tryEngines(context: Context, engines: List<String>, index: Int, onReady: (TextToSpeech?) -> Unit) {
    val engine = engines.getOrNull(index)
    if (engine == null) {
        onReady(null)
        return
    }
    TtsAttempt(context, engine) { tts, ok ->
        if (ok) {
            onReady(tts)
        } else {
            Log.w(TAG, "Text-to-speech engine $engine failed to start")
            tts.shutdown()
            tryEngines(context, engines, index + 1, onReady)
        }
    }.start()
}

/**
 * One `TextToSpeech` construction. The init listener can fire inside the constructor, before the instance is
 * assigned, so its status is parked until [start] has the instance.
 */
private class TtsAttempt(
    private val context: Context,
    private val enginePackage: String?,
    private val onResult: (TextToSpeech, Boolean) -> Unit,
) {
    private val lock = Any()
    private var tts: TextToSpeech? = null
    private var pendingStatus: Int? = null

    fun start() {
        val created = TextToSpeech(context, { status -> onInit(status) }, enginePackage)
        val status = synchronized(lock) {
            tts = created
            pendingStatus
        }
        if (status != null) onResult(created, status == TextToSpeech.SUCCESS)
    }

    private fun onInit(status: Int) {
        val created = synchronized(lock) {
            tts ?: run {
                pendingStatus = status
                null
            }
        } ?: return
        onResult(created, status == TextToSpeech.SUCCESS)
    }
}
