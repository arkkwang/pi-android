package com.example.voiceassist.data

import net.sourceforge.pinyin4j.PinyinHelper
import net.sourceforge.pinyin4j.format.HanyuPinyinCaseType
import net.sourceforge.pinyin4j.format.HanyuPinyinOutputFormat
import net.sourceforge.pinyin4j.format.HanyuPinyinToneType
import net.sourceforge.pinyin4j.format.HanyuPinyinVCharType

/**
 * 个人词库纠错：转录结果中与词库词条同音/近音的片段替换为词条；显式映射与自动学习映射按字面替换。
 *
 * 规则（映射优先，按顺序应用）：
 * - 映射 `误写=词条`（词库行含 = ，兼容全角＝）：忽略 ASCII 大小写字面替换，报"误写→词条"
 * - 词条已是结果的子串 → 跳过
 * - 纯汉字词条：窗口拼音精确匹配（同音，忽略声调）即替换
 * - 2..3 字词放宽到模糊音节：声母混淆（z/zh、c/ch、s/sh、n/l、f/h、l/r）或韵母混淆
 *   （in/ing、an/ang、en/eng、uan/uang、ian/iang），整词最多 1 个音节模糊
 * - ≥4 字词放宽到拼音编辑距离 ≤1（近音）
 * - 含英文词条：忽略大小写的子串归一（如 gopeed → Gopeed）
 *
 * 多音字取 pinyin4j 首个读音；生僻读音漏纠时用映射兜底。
 */
object PinyinCorrector {

    data class Corrected(val text: String, val appliedWords: List<String>)

    private val fmt = HanyuPinyinOutputFormat().apply {
        caseType = HanyuPinyinCaseType.LOWERCASE
        toneType = HanyuPinyinToneType.WITHOUT_TONE
        vCharType = HanyuPinyinVCharType.WITH_V
    }

    /** words：词库词条（不含映射行）；mappings：误写→词条。 */
    fun correct(
        text: String,
        vocabLines: List<String>,
        learnedMappings: List<Pair<String, String>> = emptyList(),
    ): Corrected {
        var out = text
        val applied = ArrayList<String>()
        // 一次匹配原文，避免前一条规则的输出又被后一条改写。
        // 手写映射优先；自动映射长上下文优先于其包含的短词。
        val mappings = (VocabStore.explicitMappings(vocabLines) +
            learnedMappings.sortedByDescending { it.first.length })
            .filter { (wrong, right) -> wrong.isNotEmpty() && wrong != right }
        if (mappings.isNotEmpty()) {
            val rx = Regex(mappings.joinToString("|") { Regex.escape(it.first) }, RegexOption.IGNORE_CASE)
            out = rx.replace(out) { match ->
                val (wrong, right) = mappings.first { it.first.equals(match.value, ignoreCase = true) }
                applied += "$wrong→$right"
                right
            }
        }
        for (raw in VocabStore.words(vocabLines)) {
            val w = raw.trim()
            if (w.isEmpty() || w.startsWith("#") || w in out) continue
            val before = out
            out = tryReplaceByPinyin(out, w)
            if (out == before) out = tryReplaceLatinCase(before, w)
            if (out != before) applied.add(w)
        }
        return Corrected(out, applied)
    }

    /** 兼容旧调用：直接传词条列表。 */
    fun correct(text: String, vocab: List<String>): Corrected = correct(text, vocabLines = vocab)

    /** 纯汉字词：在连续汉字串内做同音/近音窗口匹配替换。 */
    private fun tryReplaceByPinyin(text: String, word: String): String {
        if (word.isEmpty() || word.any { !isHanziChar(it) }) return text
        val target = word.map { pinyinOfChar(it) ?: return text }
        val n = word.length
        val sb = StringBuilder()
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (!isHanziChar(c)) {
                sb.append(c)
                i++
                continue
            }
            var j = i
            while (j < text.length && isHanziChar(text[j])) j++
            sb.append(correctRun(text.substring(i, j), n, target, word))
            i = j
        }
        return sb.toString()
    }

    private fun correctRun(run: String, n: Int, targetSylls: List<String>, word: String): String {
        if (run.length < n) return run
        val py = Array(run.length) { pinyinOfChar(run[it]) ?: "" }
        for (start in 0..run.length - n) {
            val cand = (start until start + n).map { py[it] }
            val hit = when {
                cand == targetSylls -> true
                n in 2..3 -> fuzzyMatch(cand, targetSylls)
                n >= 4 -> editDistanceAtMost1(cand.joinToString(""), targetSylls.joinToString(""))
                else -> false
            }
            if (hit) {
                return run.substring(0, start) + word + run.substring(start + n)
            }
        }
        return run
    }

    /** 2..3 字词的模糊匹配：全部音节相等或模糊相等，模糊音节 ≤1。 */
    private fun fuzzyMatch(a: List<String>, b: List<String>): Boolean {
        var fuzzy = 0
        for (i in a.indices) {
            if (a[i] == b[i]) continue
            if (!fuzzySyllableEq(a[i], b[i]) || ++fuzzy > 1) return false
        }
        return true
    }

    /**
     * 两个纯汉字串是否同音/近音（供编辑 diff 学习判定"改对的是同一个词"）：
     * 等长 2..6 字，逐音节相等或模糊相等，模糊音节 ≤ 半数。
     */
    fun fuzzyHomophone(a: String, b: String): Boolean {
        if (a == b || a.length != b.length || a.length !in 2..6) return false
        if (a.any { !isHanziChar(it) } || b.any { !isHanziChar(it) }) return false
        val sa = a.map { pinyinOfChar(it) ?: return false }
        val sb = b.map { pinyinOfChar(it) ?: return false }
        var fuzzy = 0
        val limit = a.length / 2
        for (i in a.indices) {
            if (sa[i] == sb[i]) continue
            if (!fuzzySyllableEq(sa[i], sb[i]) || ++fuzzy > limit) return false
        }
        return true
    }

    private val INITIAL_SINGLES = "bpmfdtnlgkhjqxrzcswy"
    private val INITIAL_FUZZY = setOf("z-zh", "c-ch", "s-sh", "n-l", "f-h", "l-r")
    private val FINAL_FUZZY = setOf("in-ing", "an-ang", "en-eng", "uan-uang", "ian-iang")

    private fun splitSyllable(py: String): Pair<String, String> {
        val initial = when {
            py.length >= 2 && py.startsWith("zh") -> "zh"
            py.length >= 2 && py.startsWith("ch") -> "ch"
            py.length >= 2 && py.startsWith("sh") -> "sh"
            py.isNotEmpty() && py[0] in INITIAL_SINGLES -> py.take(1)
            else -> ""
        }
        return initial to py.substring(initial.length)
    }

    private fun fuzzySyllableEq(a: String, b: String): Boolean {
        if (a.isEmpty() || b.isEmpty()) return false
        val (ia, fa) = splitSyllable(a)
        val (ib, fb) = splitSyllable(b)
        if (fa == fb && pairFuzzy(ia, ib, INITIAL_FUZZY)) return true
        if (ia == ib && pairFuzzy(fa, fb, FINAL_FUZZY)) return true
        return false
    }

    private fun pairFuzzy(x: String, y: String, set: Set<String>): Boolean =
        "$x-$y" in set || "$y-$x" in set

    /** 含英文的词条：忽略大小写做归一替换。 */
    private fun tryReplaceLatinCase(text: String, word: String): String {
        if (word.none { it.isAsciiLetter() }) return text
        val rx = Regex(Regex.escape(word), RegexOption.IGNORE_CASE)
        return rx.replace(text, Regex.escapeReplacement(word))
    }

    fun isHanziChar(c: Char): Boolean = PinyinHelper.toHanyuPinyinStringArray(c) != null

    private fun Char.isAsciiLetter() = this in 'a'..'z' || this in 'A'..'Z'

    /** 汉字的无声调拼音（多音字取第一个），非汉字返回 null。 */
    private fun pinyinOfChar(c: Char): String? =
        PinyinHelper.toHanyuPinyinStringArray(c, fmt)?.firstOrNull()

    /** 两串长度相等时是否编辑距离 ≤1（最多一个位置不同）。 */
    private fun editDistanceAtMost1(a: String, b: String): Boolean {
        if (a.length != b.length) return false
        var diff = 0
        for (i in a.indices) if (a[i] != b[i] && ++diff > 1) return false
        return true
    }
}
