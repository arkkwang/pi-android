package com.example.voiceassist.asr

import org.junit.Assert.assertEquals
import org.junit.Test

class PauseSplitterTest {

    private fun feed(s: PauseSplitter, loud: Int, quiet: Int) {
        repeat(loud) { s.feed(0.05f) }
        repeat(quiet) { s.feed(0.001f) }
    }

    @Test fun closesAtSilenceThresholdWithContiguousCoverage() {
        val s = PauseSplitter()
        feed(s, 3, 0)            // #0-2 句 1
        feed(s, 0, 4)            // #3-6 句尾轻声（低于阈值，与静音同）
        feed(s, 0, 3)            // #7-9 静音满 700ms → 闭合
        val closed = s.popClosed()
        // 连续无缝：段从 0 开始（含轻声尾字），上一个结束处就是下一段起点
        assertEquals(listOf(PauseSplitter.Range(0, 3)), closed)
        feed(s, 0, 7)            // #10-16 持续静音，无新语音 → 不闭合新段
        assertEquals(emptyList<PauseSplitter.Range>(), s.popClosed())
        feed(s, 4, 0)            // #17-20 句 2
        feed(s, 0, 7)            // #21-27 静音 → 闭合，起点接上一段结束处
        assertEquals(listOf(PauseSplitter.Range(3, 21)), s.popClosed())
    }

    @Test fun popClosedDrainsQueueAndResetClears() {
        val s = PauseSplitter()
        feed(s, 3, 0); feed(s, 0, 7)
        assertEquals(1, s.popClosed().size)
        assertEquals(emptyList<PauseSplitter.Range>(), s.popClosed())
        s.reset()
        feed(s, 2, 0); feed(s, 0, 7)
        assertEquals(listOf(PauseSplitter.Range(0, 2)), s.popClosed())
    }

    @Test fun joinSegmentsUsesSingleSpaceAndSkipsBlanks() {
        assertEquals("a b", joinSegments(listOf("a", "", " ", "b")))
        assertEquals("只有一段", joinSegments(listOf(" 只有一段 ")))
        assertEquals("", joinSegments(emptyList()))
    }
}
