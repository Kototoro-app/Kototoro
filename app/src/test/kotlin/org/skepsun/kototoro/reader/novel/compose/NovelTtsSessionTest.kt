package org.skepsun.kototoro.reader.novel.compose

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.reader.novel.tts.TtsState

class NovelTtsSessionTest {
    @Test
    fun panelDismissalDoesNotEndSpeechOrChangeItsAnchor() {
        val model = NovelComposeReaderViewModel()
        model.beginTtsSession()
        model.publishTtsState(TtsState.PAUSED)
        model.publishTtsHighlight(17..28, 5L)
        model.showTtsControls()
        model.dismissControlPanels()
        val state = model.uiState.value
        assertFalse(state.ttsControlsVisible)
        assertTrue(state.hasTtsSession)
        assertEquals(TtsState.PAUSED, state.ttsState)
        assertEquals(17..28, state.ttsHighlightRange)
        assertEquals(5L, state.ttsHighlightChapterId)
    }

    @Test
    fun jumpingToSpeechIsAViewRequestRatherThanAPlaybackChange() {
        val model = NovelComposeReaderViewModel()
        model.beginTtsSession()
        model.publishTtsState(TtsState.PLAYING)
        model.publishTtsHighlight(12..26, 2L)
        model.showTtsControls()
        val target = NovelMarkingTarget(chapterId = 2L, startOffset = 12, endOffset = 27)
        model.jumpToTts(target)
        assertEquals(target, model.uiState.value.ttsJump)
        assertFalse(model.uiState.value.ttsControlsVisible)
        assertEquals(TtsState.PLAYING, model.uiState.value.ttsState)
        model.consumeTtsJump(target)
        assertNull(model.uiState.value.ttsJump)
        assertEquals(12..26, model.uiState.value.ttsHighlightRange)
    }

    @Test
    fun stopClearsBothPresentationsAndPendingJump() {
        val model = NovelComposeReaderViewModel()
        model.beginTtsSession()
        model.publishTtsHighlight(0..4, 9L)
        model.jumpToTts(NovelMarkingTarget(chapterId = 9L))
        model.showTtsControls()
        model.endTtsSession()
        val state = model.uiState.value
        assertFalse(state.hasTtsSession)
        assertFalse(state.ttsControlsVisible)
        assertEquals(TtsState.IDLE, state.ttsState)
        assertNull(state.ttsHighlightRange)
        assertNull(state.ttsJump)
    }

    @Test
    fun continuationOnlyUsesTheSpokenChaptersSuccessor() {
        val chapters = listOf(40L, 20L, 60L, 5L)
        assertEquals(60L, nextSpokenChapter(chapters, 20L) { it })
        assertNull(nextSpokenChapter(chapters, 5L) { it })
        assertNull(nextSpokenChapter(chapters, 99L) { it })
    }
}
