package com.example.voiceassist.asr

import org.junit.Assert.assertEquals
import org.junit.Test

/** 用例移植自 Type4Me 的 Qwen3HotwordLeakSanitizerTests，锁定移植后的判定行为。 */
class AsrHotwordLeakSanitizerTest {

    @Test fun stripsSingleChineseHotwordLeakWhenPreviewMatchesTail() {
        val text = AsrHotwordLeakSanitizer.sanitize(
            "一二三四三字",
            hotwords = listOf("一二三四"),
            fallbackText = "三字",
        )
        assertEquals("三字", text)
    }

    @Test fun keepsFullHotwordUtterance() {
        val text = AsrHotwordLeakSanitizer.sanitize(
            "一二三四",
            hotwords = listOf("一二三四"),
            fallbackText = "一二三四",
        )
        assertEquals("一二三四", text)
    }

    @Test fun stripsPureHotwordDumpWithoutContextLabel() {
        val text = AsrHotwordLeakSanitizer.sanitize(
            "Type4Me Qwen Deepgram",
            hotwords = listOf("Type4Me", "Qwen", "Deepgram"),
        )
        assertEquals("", text)
    }

    @Test fun stripsPureLabeledHotwordDump() {
        val text = AsrHotwordLeakSanitizer.sanitize(
            "Vocabulary: Type4Me, Qwen, Deepgram",
            hotwords = listOf("Type4Me", "Qwen", "Deepgram"),
        )
        assertEquals("", text)
    }

    @Test fun usesFallbackForPureHotwordDump() {
        val text = AsrHotwordLeakSanitizer.sanitize(
            "Type4Me Qwen",
            hotwords = listOf("Type4Me", "Qwen"),
            fallbackText = "真实内容",
        )
        assertEquals("真实内容", text)
    }

    @Test fun keepsSingleHotwordUtteranceWithoutFallback() {
        val text = AsrHotwordLeakSanitizer.sanitize(
            "Qwen",
            hotwords = listOf("Qwen"),
        )
        assertEquals("Qwen", text)
    }

    @Test fun keepsHotwordCorrectionWhenPreviewAlreadyStartsWithHotword() {
        val text = AsrHotwordLeakSanitizer.sanitize(
            "张三今天开会",
            hotwords = listOf("张三"),
            fallbackText = "张三今天开会",
        )
        assertEquals("张三今天开会", text)
    }

    @Test fun stripsLabeledHotwordDumpWithoutFallback() {
        val text = AsrHotwordLeakSanitizer.sanitize(
            "Vocabulary: OpenAI, Qwen, hello world",
            hotwords = listOf("OpenAI", "Qwen"),
        )
        assertEquals("hello world", text)
    }

    @Test fun fallsBackWhenDumpTailDoesNotMatchPreview() {
        val text = AsrHotwordLeakSanitizer.sanitize(
            "Claude, OpenAI, unrelated",
            hotwords = listOf("Claude", "OpenAI"),
            fallbackText = "真实内容",
        )
        assertEquals("真实内容", text)
    }

    @Test fun keepsSingleHotwordPrefixWithoutFallback() {
        val text = AsrHotwordLeakSanitizer.sanitize(
            "一二三四三字",
            hotwords = listOf("一二三四"),
        )
        assertEquals("一二三四三字", text)
    }

    @Test fun stripsSystemPrefixedHotwordDump() {
        // 真机案例：sherpa-onnx 聊天模板泄漏，回显以角色词 system 开头
        val text = AsrHotwordLeakSanitizer.sanitize(
            "system PI AGENT SESSION",
            hotwords = listOf("PI AGENT", "SESSION"),
        )
        assertEquals("", text)
    }

    @Test fun templateRoleWordsAloneAreEcho() {
        assertEquals(true, isTemplateEcho("system"))
        assertEquals(true, isTemplateEcho("Assistant"))
        assertEquals(false, isTemplateEcho("可以了"))
    }
}
