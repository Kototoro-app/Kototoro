package org.skepsun.kototoro.reader.novel.tts

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.skepsun.kototoro.R
import org.skepsun.kototoro.reader.novel.tts.engine.SystemTTSEngine
import org.skepsun.kototoro.reader.novel.tts.model.Token
import org.skepsun.kototoro.reader.novel.tts.model.TokenType
import java.io.File

class SystemTTSEngineTest {
    @TempDir
    lateinit var cacheDir: File

    private val voiceId = "en-us-x-tpc-network"
    private val token = Token(id = 1, text = "Sample", type = TokenType.NARRATION, range = 0..5)
    private val tts = mockk<TextToSpeech>(relaxed = true)
    private val context = mockk<Context> {
        every { cacheDir } answers { this@SystemTTSEngineTest.cacheDir }
        every { getString(any()) } answers { firstArg<Int>().toString() }
    }

    @Test
    fun `a rejected voice never synthesizes the default under the requested ID`() = runTest {
        val voice = networkVoice()
        every { tts.setVoice(voice) } returns TextToSpeech.ERROR
        val engine = SystemTTSEngine(context, voiceId) { ready -> ready(tts) }

        val result = engine.synthesize(token)

        assertEquals(R.string.tts_voice_selection_failed.toString(), result.exceptionOrNull()?.message)
        verify(exactly = 0) { tts.synthesizeToFile(any<CharSequence>(), any<Bundle>(), any<File>(), any()) }
        assertTrue(cacheDir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `a network error for the current utterance is reported and cleans up the file`() = runTest {
        networkVoice()
        val listener = slot<UtteranceProgressListener>()
        every { tts.setOnUtteranceProgressListener(capture(listener)) } returns TextToSpeech.SUCCESS
        every { tts.synthesizeToFile(any<CharSequence>(), any<Bundle>(), any<File>(), any()) } answers {
            listener.captured.onError("canceled-utterance", TextToSpeech.ERROR_OUTPUT)
            listener.captured.onError(arg<String>(3), TextToSpeech.ERROR_NETWORK)
            TextToSpeech.SUCCESS
        }
        val engine = SystemTTSEngine(context, voiceId) { ready -> ready(tts) }

        val result = engine.synthesize(token)

        assertEquals(R.string.tts_voice_network_failed.toString(), result.exceptionOrNull()?.message)
        assertTrue(cacheDir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `a missing synthesis callback times out and stops the engine`() = runTest {
        networkVoice()
        every { tts.synthesizeToFile(any<CharSequence>(), any<Bundle>(), any<File>(), any()) } returns TextToSpeech.SUCCESS
        val engine = SystemTTSEngine(context, voiceId) { ready -> ready(tts) }

        val result = engine.synthesize(token)

        assertEquals(R.string.tts_voice_network_failed.toString(), result.exceptionOrNull()?.message)
        verify(exactly = 1) { tts.stop() }
        assertTrue(cacheDir.listFiles().orEmpty().isEmpty())
    }

    private fun networkVoice(): Voice = mockk<Voice>().also { voice ->
        every { voice.name } returns voiceId
        every { voice.isNetworkConnectionRequired } returns true
        every { tts.voices } returns setOf(voice)
        every { tts.setVoice(voice) } returns TextToSpeech.SUCCESS
    }
}
