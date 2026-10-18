package com.example.voiceassist.asr

/**
 * 热词回显清洗（1:1 移植自 Type4Me 的 Qwen3HotwordLeakSanitizer，判定逻辑保持一致）：
 * 短音频或静音输入时，Qwen3-ASR 可能不转写、反而把热词 context 原样回显进结果。
 *
 * [fallbackText] 传另一引擎（SenseVoice）的结果，参与泄漏判定：
 * - 整条结果都是热词串（≥2 个，或带上下文标签 ≥1 个）→ 回显，返回 [fallbackText]
 * - 热词串后跟的“文本”若与 fallback 呈前后缀关系（预览片段）且热词串含中文 → 回显，返回 fallback
 * - 单个热词且无标签：若 fallback 以该热词开头则视为真实说词保留；否则仅当尾部像
 *   fallback 的预览时才判回显
 * - 无回显 → 原样返回（调用方以引用相等区分返回的是否 fallback）
 */
internal object AsrHotwordLeakSanitizer {

    private class PrefixMatch(
        val consumedText: String,
        val remainder: String,
        val wordCount: Int,
        val hadContextLabel: Boolean,
    )

    private const val WHITESPACE = " \t\n\r"
    private const val EXTRA_SEPARATORS = ",，、;；:：|/\\-—_·.。.!！?？\"'“”‘’()（）[]【】<>《》"
    private val SEPARATORS: Set<Char> = (WHITESPACE + EXTRA_SEPARATORS).toSet()

    private val CONTEXT_LABELS = listOf(
        "Vocabulary:", "Vocabulary：", "Vocabulary",
        "Hotwords:", "Hotwords：", "Hotwords",
        "System:", "System", "system:", "system",
        "User:", "User", "user:", "user",
        "Assistant:", "Assistant", "assistant:", "assistant",
        "词汇：", "词汇:", "词汇表：", "词汇表:", "热词：", "热词:", "关键词：", "关键词:",
    )

    fun sanitize(text: String, hotwords: List<String>, fallbackText: String = ""): String {
        val trimmedText = text.trim()
        if (trimmedText.isEmpty()) return ""

        val cleanedHotwords = hotwords.map { it.trim() }.filter { it.isNotEmpty() }
        if (cleanedHotwords.isEmpty()) return trimmedText

        val fallback = fallbackText.trim()
        val (searchText, hadContextLabel) = droppingLeadingContextLabel(trimmedText)
        val match = bestPrefixMatch(searchText, cleanedHotwords, hadContextLabel)
            ?: return trimmedText
        if (!shouldTreatAsLeak(match, fallback)) return trimmedText

        // 极短或静音音频时，Qwen3 可能把整段热词 context 当作转写返回。此时没有
        // remainder，“热词串后跟正常文本”的路径识别不了。带标签确定是 prompt 回显；
        // 无标签的多个连续热词也是强信号；单个精确热词仍允许是真实说出的话。
        if (match.remainder.isEmpty()) {
            if (!(match.hadContextLabel || match.wordCount >= 2)) return trimmedText
            return fallback
        }

        if (fallback.isEmpty()) return match.remainder

        val normalizedRemainder = normalized(match.remainder)
        val normalizedFallback = normalized(fallback)
        if (normalizedRemainder == normalizedFallback
            || normalizedRemainder.endsWith(normalizedFallback)
            || normalizedFallback.endsWith(normalizedRemainder)
        ) {
            return match.remainder
        }

        return fallback
    }

    private fun bestPrefixMatch(text: String, hotwords: List<String>, hadContextLabel: Boolean): PrefixMatch? {
        var best: PrefixMatch? = null
        for (startIndex in hotwords.indices) {
            val candidate = prefixMatch(text, hotwords, startIndex, hadContextLabel) ?: continue
            val current = best
            best = when {
                current == null -> candidate
                candidate.wordCount > current.wordCount
                    || (candidate.wordCount == current.wordCount
                        && candidate.consumedText.length > current.consumedText.length) -> candidate
                else -> current
            }
        }
        return best
    }

    private fun prefixMatch(
        text: String,
        hotwords: List<String>,
        startIndex: Int,
        hadContextLabel: Boolean,
    ): PrefixMatch? {
        var index = 0
        var consumedStart = -1
        var wordCount = 0

        for (hotwordIndex in startIndex until hotwords.size) {
            index = skipSeparators(text, index)
            if (consumedStart < 0) consumedStart = index

            val hotword = hotwords[hotwordIndex]
            if (!matchesAt(text, index, hotword)) break
            index += hotword.length
            wordCount += 1
        }

        if (wordCount <= 0 || consumedStart < 0) return null
        val consumedText = text.substring(consumedStart, index)
        val remainder = trimLeadingSeparators(text.substring(index))
        return PrefixMatch(consumedText, remainder, wordCount, hadContextLabel)
    }

    private fun shouldTreatAsLeak(match: PrefixMatch, fallbackText: String): Boolean {
        if (match.remainder.isEmpty()) {
            return match.hadContextLabel || match.wordCount >= 2
        }
        if (match.hadContextLabel || match.wordCount >= 2) return true

        val normalizedFallback = normalized(fallbackText)
        if (normalizedFallback.isEmpty()) return false

        val normalizedConsumed = normalized(match.consumedText)
        if (normalizedFallback.startsWith(normalizedConsumed)) return false

        val normalizedRemainder = normalized(match.remainder)
        if (normalizedRemainder.isEmpty()) return false

        val tailLooksLikePreview = normalizedRemainder == normalizedFallback
            || normalizedRemainder.endsWith(normalizedFallback)
            || normalizedFallback.endsWith(normalizedRemainder)

        return tailLooksLikePreview && containsCJK(match.consumedText)
    }

    private fun droppingLeadingContextLabel(text: String): Pair<String, Boolean> {
        val trimmed = trimLeadingSeparators(text)
        for (label in CONTEXT_LABELS) {
            if (matchesAt(trimmed, 0, label)) {
                return trimLeadingSeparators(trimmed.substring(label.length)) to true
            }
        }
        return trimmed to false
    }

    private fun matchesAt(text: String, startIndex: Int, word: String): Boolean {
        if (startIndex < 0 || startIndex + word.length > text.length) return false
        return text.regionMatches(startIndex, word, 0, word.length, ignoreCase = true)
    }

    private fun skipSeparators(text: String, start: Int): Int {
        var index = start
        while (index < text.length && isSeparator(text[index])) index++
        return index
    }

    private fun trimLeadingSeparators(text: String): String {
        val start = skipSeparators(text, 0)
        return text.substring(start).trim()
    }

    private fun isSeparator(c: Char): Boolean = c in SEPARATORS

    private fun containsCJK(text: String): Boolean = text.any { it in '\u4E00'..'\u9FFF' }

    private fun normalized(text: String): String =
        text.lowercase().filter { !isSeparator(it) }
}

/** 模板角色词回显（sherpa-onnx 聊天模板泄漏）：单独成句的 system/user/assistant。 */
internal fun isTemplateEcho(text: String): Boolean {
    val t = text.trim().lowercase()
    return t in setOf("system", "user", "assistant") || t.startsWith("<|im_start|>")
}
