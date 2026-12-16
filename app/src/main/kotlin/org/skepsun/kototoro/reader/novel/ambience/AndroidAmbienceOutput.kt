package org.skepsun.kototoro.reader.novel.ambience

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import androidx.core.content.ContextCompat
import org.skepsun.kototoro.R

internal class ReaderAmbienceStore(context: Context) : AmbienceStore {
    private val prefs = context.getSharedPreferences("novel_ambience", Context.MODE_PRIVATE)

    override var volume: Int
        get() = prefs.getInt("volume", 35)
        set(value) = prefs.edit().putInt("volume", value).apply()

    override fun load(book: Long) = AmbienceMix.decode(prefs.getString("book_$book", null))

    override fun save(book: Long, mix: AmbienceMix?) {
        prefs.edit().putString("book_$book", mix?.encode()).apply()
    }
}

/** Main-thread Android audio adapter. Only non-muted stems own a decoder, and only while reading. */
internal class AndroidAmbienceOutput(private val context: Context) : AmbienceOutput {
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()
    private val players = mutableMapOf<AmbienceTrack, MediaPlayer>()
    private val prepared = mutableSetOf<AmbienceTrack>()
    private val levels = mutableMapOf<AmbienceTrack, Float>()
    private var focus: AudioFocusRequest? = null
    private var onPrepared: (() -> Unit)? = null
    private var onInterrupted: ((Boolean) -> Unit)? = null
    private var listening = false
    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) onInterrupted?.invoke(false)
        }
    }

    override fun play(mix: AmbienceMix, volume: Int, onReady: () -> Unit, onInterrupted: (Boolean) -> Unit) {
        this.onInterrupted = onInterrupted
        onPrepared = onReady
        try {
            if (volume == 0 || mix.levels.none { it > 0 }) {
                stop()
                onReady()
                return
            }
            if (focus == null && !requestFocus()) {
                onInterrupted(true)
                return
            }
            for (track in AmbienceTrack.entries) {
                val level = mix.levels[track.ordinal] * volume / 10_000f
                if (level == 0f) {
                    prepared.remove(track)
                    players.remove(track)?.release()
                    levels.remove(track)
                } else {
                    levels[track] = level
                    val player = players[track] ?: prepare(track)
                    if (track in prepared) player.setVolume(level, level)
                }
            }
            notifyIfReady()
        } catch (_: Exception) {
            onInterrupted(true)
        }
    }

    private fun notifyIfReady() {
        if (prepared.size != players.size) return
        val ready = onPrepared
        onPrepared = null
        ready?.invoke()
    }

    private fun requestFocus(): Boolean {
        lateinit var request: AudioFocusRequest
        request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(attributes)
            .setWillPauseWhenDucked(true)
            .setOnAudioFocusChangeListener { change ->
                // Gains never restart audio; callbacks belonging to an abandoned request are stale.
                if (focus === request && change < 0) onInterrupted?.invoke(false)
            }
            .build()
        if (audio.requestAudioFocus(request) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return false
        focus = request
        ContextCompat.registerReceiver(
            context,
            noisy,
            IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        listening = true
        return true
    }

    private fun prepare(track: AmbienceTrack): MediaPlayer {
        val resource = when (track) {
            AmbienceTrack.RAIN -> R.raw.ambience_rain
            AmbienceTrack.THUNDER -> R.raw.ambience_thunder
            AmbienceTrack.FIRE -> R.raw.ambience_fire
            AmbienceTrack.WAVES -> R.raw.ambience_waves
        }
        val player = MediaPlayer()
        players[track] = player
        player.setAudioAttributes(attributes)
        context.resources.openRawResourceFd(resource).use { descriptor ->
            player.setDataSource(descriptor.fileDescriptor, descriptor.startOffset, descriptor.length)
        }
        player.isLooping = true
        player.setOnErrorListener { failed, _, _ ->
            if (players[track] === failed) onInterrupted?.invoke(true)
            true
        }
        player.setOnPreparedListener { ready ->
            if (players[track] === ready) {
                try {
                    val level = levels.getValue(track)
                    ready.setVolume(level, level)
                    prepared.add(track)
                    ready.start()
                    notifyIfReady()
                } catch (_: IllegalStateException) {
                    onInterrupted?.invoke(true)
                }
            }
        }
        player.prepareAsync()
        return player
    }

    override fun stop() {
        onPrepared = null
        onInterrupted = null
        players.values.forEach(MediaPlayer::release)
        players.clear()
        prepared.clear()
        levels.clear()
        val request = focus
        focus = null
        if (request != null) audio.abandonAudioFocusRequest(request)
        if (listening) {
            context.unregisterReceiver(noisy)
            listening = false
        }
    }
}
