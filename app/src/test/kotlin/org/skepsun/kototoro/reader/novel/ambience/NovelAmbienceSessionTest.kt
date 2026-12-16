package org.skepsun.kototoro.reader.novel.ambience

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.reader.novel.tts.TtsState

class NovelAmbienceSessionTest {
    private val store = TestStore()
    private val output = TestOutput()
    private fun reader(id: Long? = 42L) = NovelAmbienceSession(store, output, id)

    @Test
    fun `defaults silent and all three presets use the expected gains`() {
        val reader = reader()
        assertEquals(35, reader.state.value.volume)
        assertNull(output.mix)
        reader.resume()
        assertNull(output.mix)
        reader.choose(AmbienceScene.RAIN)
        assertEquals(listOf(72, 18, 0, 0), output.mix?.levels)
        reader.choose(AmbienceScene.FIREPLACE)
        assertEquals(listOf(20, 0, 74, 0), output.mix?.levels)
        reader.choose(AmbienceScene.SEASIDE)
        assertEquals(listOf(0, 0, 0, 72), output.mix?.levels)
        assertTrue(store.saved.isEmpty())
    }

    @Test
    fun `remembered mix is offered silently for its own book and volume is global`() {
        val first = reader()
        first.choose(AmbienceScene.RAIN)
        first.remember(true)
        first.setLevel(AmbienceTrack.FIRE, 28)
        first.setVolume(47)
        first.stop()
        assertNull(output.mix)
        assertEquals(28, store.load(42)?.levels?.get(AmbienceTrack.FIRE.ordinal))
        first.release()
        val other = reader(43)
        assertEquals(47, other.state.value.volume)
        assertNull(other.state.value.saved)
        other.resume()
        assertNull(output.mix)
        val reopened = reader()
        assertNull(reopened.state.value.mix)
        assertEquals(AmbienceStatus.STOPPED, reopened.state.value.status)
        assertEquals(AmbienceScene.RAIN, reopened.state.value.saved?.scene)
        assertNull(output.mix)
        reopened.resume()
        assertEquals(listOf(72, 18, 28, 0), output.mix?.levels)
        assertEquals(47, output.volume)
        reopened.remember(false)
        assertTrue(store.saved.isEmpty())
        assertEquals(AmbienceStatus.PLAYING, reopened.state.value.status)
        reopened.release()
        reopened.choose(AmbienceScene.FIREPLACE)
        assertNull(output.mix)
    }

    @Test
    fun `choosing a remembered scene directly does not overwrite the edited mix with defaults`() {
        val edited = AmbienceMix(AmbienceScene.RAIN, listOf(30, 15, 5, 0))
        store.save(42, edited)
        val reader = reader()
        reader.choose(AmbienceScene.RAIN)
        assertEquals(edited, output.mix)
        reader.stop()
        assertEquals(edited, store.load(42))
    }

    @Test
    fun `incognito reader never loads or alters a remembered mix`() {
        store.save(42, AmbienceMix(AmbienceScene.RAIN))
        val reader = reader(null)
        assertFalse(reader.state.value.canRemember)
        assertNull(reader.state.value.saved)
        reader.choose(AmbienceScene.FIREPLACE)
        reader.setVolume(70)
        assertEquals(35, store.volume)
        reader.remember(true)
        reader.setLevel(AmbienceTrack.RAIN, 49)
        assertEquals(mapOf(42L to AmbienceMix(AmbienceScene.RAIN)), store.saved)
        assertNull(reader.state.value.saved)
    }

    @Test
    fun `a denied or interrupted start does not replace a working remembered scene`() {
        val good = AmbienceMix(AmbienceScene.RAIN)
        store.save(42, good)
        val reader = reader()
        output.autoPrepare = false
        reader.choose(AmbienceScene.FIREPLACE)
        reader.setLevel(AmbienceTrack.FIRE, 48)
        assertEquals(good, store.load(42))
        output.interrupt(true)
        assertEquals(good, store.load(42))
        reader.resume()
        val late = output.prepared
        reader.interrupt()
        late()
        assertEquals(good, store.load(42))
        reader.resume()
        output.prepared()
        assertEquals(AmbienceScene.FIREPLACE, store.load(42)?.scene)
        assertEquals(48, store.load(42)?.levels?.get(AmbienceTrack.FIRE.ordinal))
    }

    @Test
    fun `speech interruption or loss of focus requires an explicit resume`() {
        val reader = reader()
        reader.choose(AmbienceScene.RAIN)
        reader.speechChanged(TtsState.BUFFERING)
        assertNull(output.mix)
        reader.speechChanged(TtsState.PLAYING)
        reader.resume()
        reader.choose(AmbienceScene.FIREPLACE)
        assertNull(output.mix)
        reader.speechChanged(TtsState.COMPLETED)
        reader.setLevel(AmbienceTrack.RAIN, 12)
        reader.setVolume(80)
        assertNull(output.mix)
        assertEquals(AmbienceStatus.PAUSED, reader.state.value.status)
        reader.resume()
        assertEquals(AmbienceScene.RAIN, output.mix?.scene)
        output.interrupt(false)
        assertNull(output.mix)
        assertEquals(AmbienceStatus.PAUSED, reader.state.value.status)
        reader.resume()
        reader.interrupt()
        assertNull(output.mix)
        reader.resume()
        output.interrupt(true)
        assertNull(output.mix)
        assertEquals(AmbienceStatus.FAILED, reader.state.value.status)
    }

    @Test
    fun `invalid saved settings fail closed and editing never exceeds the gain range`() {
        for (bad in listOf(null, "", "UNKNOWN:1,2,3,4", "RAIN:-1,0,0,0", "RAIN:1,2", "FIREPLACE:0,0,101,0")) {
            assertNull(AmbienceMix.decode(bad))
        }
        val mix = AmbienceMix(AmbienceScene.SEASIDE, listOf(44, 33, 22, 11))
        assertEquals(mix, AmbienceMix.decode(mix.encode()))
        val reader = reader()
        reader.choose(AmbienceScene.SEASIDE)
        reader.setLevel(AmbienceTrack.FIRE, 150)
        reader.setVolume(-8)
        assertEquals(listOf(0, 0, 100, 72), output.mix?.levels)
        assertEquals(0, output.volume)
    }

    private class TestStore : AmbienceStore {
        override var volume = 35
        val saved = mutableMapOf<Long, AmbienceMix>()
        override fun load(book: Long) = saved[book]
        override fun save(book: Long, mix: AmbienceMix?) {
            if (mix == null) saved.remove(book) else saved[book] = mix
        }
    }

    private class TestOutput : AmbienceOutput {
        var mix: AmbienceMix? = null
        var volume = -1
        var interrupt: (Boolean) -> Unit = {}
        var autoPrepare = true
        var prepared: () -> Unit = {}
        override fun play(mix: AmbienceMix, volume: Int, onReady: () -> Unit, onInterrupted: (Boolean) -> Unit) {
            this.mix = mix
            this.volume = volume
            interrupt = onInterrupted
            prepared = onReady
            if (autoPrepare) onReady()
        }
        override fun stop() {
            mix = null
            interrupt = {}
        }
    }
}
