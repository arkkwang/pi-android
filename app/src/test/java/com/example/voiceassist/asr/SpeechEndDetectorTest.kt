package com.example.voiceassist.asr

import org.junit.Assert.*
import org.junit.Test

class SpeechEndDetectorTest {
    @Test fun shortPauseSplitsButDoesNotEndAndTwoSecondsEndsOnce() {
        val end = SpeechEndDetector()
        val splitter = PauseSplitter()
        repeat(3) { splitter.feed(.05f); assertFalse(end.feed(.05f, 1600)) }
        repeat(7) { splitter.feed(.001f); assertFalse(end.feed(.001f, 1600)) }
        assertEquals(1, splitter.popClosed().size)
        repeat(12) { assertFalse(end.feed(.001f, 1600)) }
        assertTrue(end.feed(.001f, 1600))
        repeat(30) { assertFalse(end.feed(.001f, 1600)) }
    }
    @Test fun initialSilenceAndShortNoiseCannotEndRecording() {
        val end = SpeechEndDetector()
        repeat(100) { assertFalse(end.feed(.001f, 1600)) }
        assertFalse(end.feed(.05f, 1600))
        repeat(100) { assertFalse(end.feed(.001f, 1600)) }
    }
    @Test fun resumingSpeechRestartsEndTimer() {
        val end = SpeechEndDetector()
        repeat(3) { end.feed(.05f, 1600) }
        repeat(19) { assertFalse(end.feed(.001f, 1600)) }
        assertFalse(end.feed(.05f, 1600))
        repeat(19) { assertFalse(end.feed(.001f, 1600)) }
        assertTrue(end.feed(.001f, 1600))
    }
    @Test fun partialAudioReadsUseSamplesInsteadOfChunkCount() {
        val end = SpeechEndDetector()
        repeat(4) { end.feed(.05f, 800) }
        repeat(39) { assertFalse(end.feed(.001f, 800)) }
        assertTrue(end.feed(.001f, 800))
    }
}
