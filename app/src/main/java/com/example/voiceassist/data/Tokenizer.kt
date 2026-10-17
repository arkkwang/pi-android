package com.example.voiceassist.data

/**
 * 前向最大匹配（FMM）分词。纯 Kotlin，无 Android 依赖。
 *
 * - [dict] 为词表（assets/dict.txt 即 jieba 词表第一列，仅收录 ≥2 字的含汉字词条）
 * - [tokens] 把文本切成：词典词 / 连续单字步进串（视为词典外，OOV）/ 英文数字串
 * - [Span.inDict] 标记该 token 是词典词（含 personal words）；OOV run 与英文数字串为 false
 *
 * 仅供编辑 diff 学习做 token 对齐用，不做专有名词候选提取。
 */
class Tokenizer(dict: Set<String>) {

    private val dict: Set<String> = dict
    private val maxLen = minOf(8, dict.maxOfOrNull { it.length } ?: 1)

    fun tokens(text: String): List<String> {
        val out = ArrayList<String>()
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                isHanzi(c) -> {
                    var j = i
                    while (j < text.length && isHanzi(text[j])) j++
                    out += hanziTokens(text.substring(i, j))
                    i = j
                }
                isLatinTokenChar(c) -> {
                    var j = i
                    while (j < text.length) {
                        while (j < text.length && isLatinTokenChar(text[j])) j++
                        // 合并 "AI agent" 式：单个空格后仍是 latin 串则继续
                        if (j + 1 < text.length && text[j] == ' ' && isLatinTokenChar(text[j + 1])) j++
                        else break
                    }
                    out += text.substring(i, j)
                    i = j
                }
                else -> i++
            }
        }
        return out
    }

    /** 保留原文坐标，避免 diff 扩词时丢失标点、空白与重复词的位置。 */
    data class Span(val start: Int, val end: Int, val text: String, val inDict: Boolean)

    fun spans(text: String, extraWords: Set<String> = emptySet()): List<Span> {
        val tokenizer = if (extraWords.isEmpty()) this else Tokenizer(dict + extraWords)
        var offset = 0
        return tokenizer.tokens(text).map { token ->
            val start = text.indexOf(token, offset)
            check(start >= offset)
            offset = start + token.length
            Span(start, offset, token, token in tokenizer.dict)
        }
    }

    /** 汉字串 FMM：词典命中的多字词单独出 token；连续单字步进合并为一个 OOV run。 */
    private fun hanziTokens(run: String): List<String> {
        val out = ArrayList<String>()
        val oov = StringBuilder()
        var i = 0
        while (i < run.length) {
            var len = minOf(maxLen, run.length - i)
            while (len > 1 && run.substring(i, i + len) !in dict) len--
            if (len > 1) {
                if (oov.isNotEmpty()) { out += oov.toString(); oov.clear() }
                out += run.substring(i, i + len)
                i += len
            } else {
                oov.append(run[i]); i++
            }
        }
        if (oov.isNotEmpty()) out += oov.toString()
        return out
    }

    private fun isHanzi(c: Char) = c in '\u4e00'..'\u9fff'
    private fun isLatinTokenChar(c: Char) =
        c.isAsciiLetter() || c.isDigit() || c in "+#._-/"

    private fun Char.isAsciiLetter() = this in 'a'..'z' || this in 'A'..'Z'
}
