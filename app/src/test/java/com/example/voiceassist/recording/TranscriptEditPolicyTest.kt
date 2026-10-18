package com.example.voiceassist.recording

import org.junit.Assert.*
import org.junit.Test

class TranscriptEditPolicyTest {
    @Test fun repairsFalseSentenceBoundariesAndRemovesIsolatedHesitation() {
        assertEquals("我想给这个项目加一个登录功能。",
            TranscriptEditPolicy.accept("我想给这个项目。 嗯，加一个登录功能。", "我想给这个项目加一个登录功能。"))
        assertEquals("先检查，然后再运行。",
            TranscriptEditPolicy.accept("先检查。呃，然后再运行。", "先检查，然后再运行。"))
    }

    @Test fun rejectsChangedNegationConditionsUncertaintyNamesAndNumbers() {
        listOf(
            "先不要删除" to "先删除",
            "如果失败再重试" to "失败再重试",
            "可能需要缓存" to "需要缓存",
            "是不是可以加缓存" to "可以加缓存",
            "用 Qwen3 ASR" to "用 Qwen ASR",
            "延迟 0.75 秒" to "延迟 075 秒",
            "延迟 0.75 秒" to "延迟 0.5 秒",
            "检查第 1，2 项" to "检查第 12 项",
            "提高 5%" to "提高 5",
            "使用 foo.bar" to "使用 foobar",
            "the rapist" to "therapist",
            "Pi Web" to "pi Web",
            "嗯字怎么写" to "字怎么写",
            "你好" to "你好，我能帮你什么？",
            "原文" to "整理结果：原文",
            "嗯？" to "。"
        ).forEach { (original, candidate) ->
            assertNull("must reject $original -> $candidate", TranscriptEditPolicy.accept(original, candidate))
        }
    }

    @Test fun preservesUrlsAndEnglishSpacingWhileAllowingChinesePunctuation() {
        val original = "用 Pi Web。 打开 https://example.com/api?x=1。"
        val corrected = "用 Pi Web，打开 https://example.com/api?x=1。"
        assertEquals(corrected, TranscriptEditPolicy.accept(original, corrected))
        assertEquals("I want to run it.", TranscriptEditPolicy.accept("I want. to run it.", "I want to run it."))
    }
}
