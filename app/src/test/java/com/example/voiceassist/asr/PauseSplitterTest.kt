package com.example.voiceassist.asr

import org.junit.Assert.assertEquals
import org.junit.Test

class PauseSplitterTest {

    @Test fun silenceBeyondThresholdSplitsSegment() {
        val s = PauseSplitter()
        repeat(3) { s.feed(0.05f) }   // 语音 3 块
        repeat(7) { s.feed(0.001f) }  // 静音 7 块 → 切段
        repeat(4) { s.feed(0.04f) }   // 语音 4 块 → 进行中段
        assertEquals(listOf(PauseSplitter.Range(0, 3)), s.closed())
        assertEquals(PauseSplitter.Range(10, 14), s.openRange())
        assertEquals(
            listOf(PauseSplitter.Range(0, 3), PauseSplitter.Range(10, 14)),
            s.finish(),
        )
    }

    @Test fun shortSpeechRunIsDroppedAsNoise() {
        val s = PauseSplitter()
        s.feed(0.05f)                 // 1 块语音 <200ms
        repeat(7) { s.feed(0.001f) }
        assertEquals(0, s.closed().size)
    }

    @Test fun openRangeExcludesTrailingSilence() {
        val s = PauseSplitter()
        repeat(3) { s.feed(0.05f) }
        repeat(2) { s.feed(0.001f) }  // 未达切分阈值
        assertEquals(PauseSplitter.Range(0, 3), s.openRange())
    }

    @Test fun resetClearsAllState() {
        val s = PauseSplitter()
        repeat(3) { s.feed(0.05f) }
        repeat(7) { s.feed(0.001f) }
        s.reset()
        assertEquals(0, s.closed().size)
        assertEquals(null, s.openRange())
    }

    @Test fun joinSegmentsUsesSingleSpaceAndSkipsBlanks() {
        assertEquals("a b", joinSegments(listOf("a", "b")))
        assertEquals("a b", joinSegments(listOf("a", "", " ", "b")))
        assertEquals("只有一段", joinSegments(listOf(" 只有一段 ")))
        assertEquals("", joinSegments(emptyList()))
        assertEquals("", joinSegments(listOf("", " ")))
    }
}
