package com.example.voiceassist.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TokenizerTest {

    private val tk = Tokenizer(setOf("我们", "调试", "这个"))

    @Test fun dictWordsSplitFromOovRuns() {
        assertEquals(listOf("我们", "调试", "小屏"), tk.tokens("我们调试小屏"))
    }

    @Test fun latinRunsMergeSpaceGroups() {
        assertEquals(listOf("GitHub GLM-4"), tk.tokens("GitHub GLM-4"))
        assertEquals(listOf("我们", "AI agent"), tk.tokens("我们AI agent"))
    }
    @Test fun spansPreserveOffsetsAcrossPunctuationAndRepeatedWords() {
        val text = "我们，调试 我们"
        assertEquals(listOf(Tokenizer.Span(0, 2, "我们", true), Tokenizer.Span(3, 5, "调试", true),
            Tokenizer.Span(6, 8, "我们", true)), tk.spans(text))
    }

    @Test fun oovRunsAndLatinAreNotDictWords() {
        val spans = Tokenizer(setOf("调试")).spans("我们调试GLM")
        assertEquals(listOf(false, true, false), spans.map { it.inDict })
    }

    @Test fun personalWordsOnlyAssistSegmentation() {
        val tokenizer = Tokenizer(setOf("星河"))
        assertEquals(listOf("星河引擎"), tokenizer.spans("星河引擎", setOf("星河引擎")).map { it.text })
        assertEquals(listOf("星河", "引擎"), tokenizer.tokens("星河引擎"))
    }
}
