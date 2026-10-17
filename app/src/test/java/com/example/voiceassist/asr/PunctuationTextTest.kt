package com.example.voiceassist.asr

import org.junit.Assert.assertEquals
import org.junit.Test

class PunctuationTextTest {
    @Test fun addsSentenceBoundaries() {
        assertEquals("你好，今天怎么样？", punctuationOnly("你好今天怎么样", "你好，今天怎么样？"))
    }

    @Test fun preservesPauseSpacesWithoutAddingTokenSpaces() {
        assertEquals("你好， 今天怎么样？", punctuationOnly("你好 今天怎么样", "你 好，今 天 怎么样？"))
    }

    @Test fun preservesMixedEnglishCaseNumbersAndSpacing() {
        assertEquals("用 Pi Web，运行 AI agent 2.0。",
            punctuationOnly("用 Pi Web运行 AI agent 2.0", "用 Pi Web，运行 AI agent 2.0。"))
    }

    @Test fun doesNotDeleteExistingPunctuation() {
        val original = "你好！今天怎么样"
        assertEquals(original, punctuationOnly(original, "你好，今天怎么样？"))
        assertEquals("你好！今天怎么样？", punctuationOnly(original, "你好！今天怎么样？"))
    }

    @Test fun acceptsExistingPunctuationAfterWhitespace() {
        assertEquals("你好 ，今天怎么样？", punctuationOnly("你好 ，今天怎么样", "你好，今天怎么样？"))
    }

    @Test fun rejectsRewritesDeletionsAndExtraWords() {
        val original = "你好今天怎么样"
        for (predicted in listOf("您好，今天怎么样？", "你好，今天？", "你好啊，今天怎么样？")) {
            assertEquals(original, punctuationOnly(original, predicted))
        }
        assertEquals("Pi Web", punctuationOnly("Pi Web", "pi web."))
    }

    @Test fun preservesCodeSymbolsEmojiAndWhitespace() {
        val original = "  使用 foo_bar /api/agent/new 😊\n"
        assertEquals("  使用 foo_bar /api/agent/new 😊。\n",
            punctuationOnly(original, "使用 foo_bar /api/agent/new 😊。"))
    }

    @Test fun predictionFailureKeepsTranscriptAndReportsFailure() {
        val failure = IllegalStateException("model unavailable")
        var reported: Throwable? = null
        assertEquals("你好", punctuateOrOriginal("你好", { throw failure }, { reported = it }))
        assertEquals(failure, reported)
    }

    @Test fun blankInputDoesNotLoadOrRunModel() {
        assertEquals(" \n", punctuateOrOriginal(" \n", { error("must not run") }))
    }

    @Test fun successfulPredictionUsesInsertionOnlyPolicy() {
        assertEquals("你好。", punctuateOrOriginal("你好", { "$it。" }))
        assertEquals("你好", punctuateOrOriginal("你好", { "您好。" }))
    }

    @Test fun blankOrTruncatedPredictionFallsBack() {
        assertEquals("你好", punctuationOnly("你好", ""))
        assertEquals("你好", punctuationOnly("你好", "你。"))
        assertEquals("", punctuationOnly("", "。"))
        assertEquals(" \n", punctuationOnly(" \n", "。"))
    }
}
