package org.skepsun.kototoro.reader.novel.ambience

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.skepsun.kototoro.reader.novel.tts.TtsState

internal enum class AmbienceTrack { RAIN, THUNDER, FIRE, WAVES }

internal enum class AmbienceScene(val preset: List<Int>) {
    RAIN(listOf(72, 18, 0, 0)),
    FIREPLACE(listOf(20, 0, 74, 0)),
    SEASIDE(listOf(0, 0, 0, 72)),
}

internal data class AmbienceMix(val scene: AmbienceScene, val levels: List<Int> = scene.preset) {
    fun encode() = scene.name + ":" + levels.joinToString(",")

    companion object {
        fun decode(value: String?): AmbienceMix? {
            val scene = AmbienceScene.entries.find { it.name == value?.substringBefore(':') } ?: return null
            val levels = value.orEmpty().substringAfter(':').split(',').map {
                it.toIntOrNull()?.takeIf { level -> level in 0..100 } ?: return null
            }
            return if (levels.size == AmbienceTrack.entries.size) AmbienceMix(scene, levels) else null
        }
    }
}

internal enum class AmbienceStatus { STOPPED, PLAYING, PAUSED, FAILED }

internal data class AmbienceState(
    val volume: Int = 35,
    val mix: AmbienceMix? = null,
    val saved: AmbienceMix? = null,
    val canRemember: Boolean = false,
    val mixReady: Boolean = false,
    val speechActive: Boolean = false,
    val status: AmbienceStatus = AmbienceStatus.STOPPED,
)

internal interface AmbienceStore {
    var volume: Int
    fun load(book: Long): AmbienceMix?
    fun save(book: Long, mix: AmbienceMix?)
}

internal interface AmbienceOutput {
    fun play(mix: AmbienceMix, volume: Int, onReady: () -> Unit, onInterrupted: (failed: Boolean) -> Unit)
    fun stop()
}

/** One foreground reader session. Neither sheet navigation nor chapter selection owns playback. */
internal class NovelAmbienceSession(
    private val store: AmbienceStore,
    private val output: AmbienceOutput,
    private val book: Long?,
) {
    private val current = MutableStateFlow(
        AmbienceState(
            volume = store.volume.coerceIn(0, 100),
            saved = book?.let(store::load),
            canRemember = book != null,
        ),
    )
    val state = current.asStateFlow()
    private var released = false

    fun choose(scene: AmbienceScene) {
        if (released || current.value.speechActive) return
        val mix = (current.value.mix ?: current.value.saved)?.takeIf { it.scene == scene } ?: AmbienceMix(scene)
        current.value = current.value.copy(mix = mix, mixReady = false)
        resume()
    }

    fun resume() {
        val old = current.value
        if (released || old.speechActive) return
        val mix = old.mix ?: old.saved ?: return
        current.value = old.copy(mix = mix, mixReady = false, status = AmbienceStatus.PLAYING)
        render()
    }

    fun stop() = silence(AmbienceStatus.STOPPED)

    fun interrupt() {
        if (current.value.status == AmbienceStatus.PLAYING) silence(AmbienceStatus.PAUSED)
    }

    fun release() {
        released = true
        stop()
    }

    fun speechChanged(state: TtsState) {
        val active = state == TtsState.PLAYING || state == TtsState.BUFFERING || state == TtsState.SEEKING
        if (active) interrupt()
        current.value = current.value.copy(speechActive = active)
    }

    fun remember(enabled: Boolean) {
        if (released || book == null || (enabled && !current.value.mixReady)) return
        val saved = if (enabled) current.value.mix ?: return else null
        store.save(book, saved)
        current.value = current.value.copy(saved = saved)
    }

    fun setVolume(value: Int) {
        if (released) return
        val volume = value.coerceIn(0, 100)
        if (current.value.volume == volume) return
        current.value = current.value.copy(volume = volume)
        if (book != null) store.volume = volume
        render()
    }

    fun setLevel(track: AmbienceTrack, value: Int) {
        if (released) return
        val mix = current.value.mix ?: return
        val levels = mix.levels.toMutableList()
        levels[track.ordinal] = value.coerceIn(0, 100)
        if (levels == mix.levels) return
        val changed = mix.copy(levels = levels)
        val old = current.value
        current.value = old.copy(mix = changed, mixReady = old.mixReady && old.status != AmbienceStatus.PLAYING)
        if (current.value.mixReady) persistIfRemembered(changed)
        render()
    }

    private fun persistIfRemembered(mix: AmbienceMix) {
        val previous = current.value.saved ?: return
        if (book == null || previous == mix) return
        store.save(book, mix)
        current.value = current.value.copy(saved = mix)
    }

    private fun silence(status: AmbienceStatus) {
        current.value = current.value.copy(status = status)
        output.stop()
    }

    private fun render() {
        val snapshot = current.value
        if (snapshot.status != AmbienceStatus.PLAYING) return
        val mix = snapshot.mix ?: return
        // Commit a remembered scene only after every audible stem started successfully.
        output.play(mix, snapshot.volume, onReady = {
            if (current.value.status == AmbienceStatus.PLAYING && current.value.mix == mix) {
                current.value = current.value.copy(mixReady = true)
                persistIfRemembered(mix)
            }
        }) { failed ->
            if (failed) silence(AmbienceStatus.FAILED) else interrupt()
        }
    }
}
