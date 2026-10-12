package com.example.voiceassist.data

import net.sourceforge.pinyin4j.PinyinHelper
import net.sourceforge.pinyin4j.format.HanyuPinyinCaseType
import net.sourceforge.pinyin4j.format.HanyuPinyinOutputFormat
import net.sourceforge.pinyin4j.format.HanyuPinyinToneType
import net.sourceforge.pinyin4j.format.HanyuPinyinVCharType

/**
 * 个人词库纠错：转录结果中与词库词条同音/近音的片段，替换为词条本身。
 *
 * 规则（按用户词库顺序逐词应用）：
 * - 词条已是结果的子串 → 跳过
 * - 纯汉字词条：窗口拼音精确匹配（同音，忽略声调）即替换；≥4 字词放宽到拼音编辑距离 ≤1（近音）
 * - 含英文词条：忽略大小写的子串归一（如 gopeed → Gopeed）
 *
 * 多音字取 pinyin4j 首个读音；生僻读音可能漏纠，后续可加"词条→误写"显式映射表。
 */
object PinyinCorrector {

    data class Corrected(val text: String, val appliedWords: List<String>)

    private val fmt = HanyuPinyinOutputFormat().apply {
        caseType = HanyuPinyinCaseType.LOWERCASE
        toneType = HanyuPinyinToneType.WITHOUT_TONE
        vCharType = HanyuPinyinVCharType.WITH_V
    }

    fun correct(text: String, vocab: List<String>): Corrected {
        var out = text
        val applied = ArrayList<String>()
        for (raw in vocab) {
            val w = raw.trim()
            if (w.isEmpty() || w.startsWith("#") || w in out) continue
            val before = out
            out = tryReplaceByPinyin(out, w)
            if (out == before) out = tryReplaceLatinCase(before, w)
            if (out != before) applied.add(w)
        }
        return Corrected(out, applied)
    }

    /** 纯汉字词：在连续汉字串内做同音/近音窗口匹配替换。 */
    private fun tryReplaceByPinyin(text: String, word: String): String {
        if (word.isEmpty() || word.any { !isHanzi(it) }) return text
        val target = pinyinOf(word) ?: return text
        val n = word.length
        val sb = StringBuilder()
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (!isHanzi(c)) {
                sb.append(c)
                i++
                continue
            }
            var j = i
            while (j < text.length && isHanzi(text[j])) j++
            sb.append(correctRun(text.substring(i, j), n, target, word))
            i = j
        }
        return sb.toString()
    }

    private fun correctRun(run: String, n: Int, targetPinyin: String, word: String): String {
        if (run.length < n) return run
        val py = Array(run.length) { pinyinOfChar(run[it]) ?: "" }
        for (start in 0..run.length - n) {
            val cand = (start until start + n).joinToString("") { py[it] }
            val hit = cand == targetPinyin || (n >= 4 && editDistanceAtMost1(cand, targetPinyin))
            if (hit) {
                return run.substring(0, start) + word + run.substring(start + n)
            }
        }
        return run
    }

    /** 含英文的词条：忽略大小写做归一替换。 */
    private fun tryReplaceLatinCase(text: String, word: String): String {
        if (word.none { it.isLetter() && it.code < 128 }) return text
        val rx = Regex(Regex.escape(word), RegexOption.IGNORE_CASE)
        return rx.replace(text, word)
    }

    private fun isHanzi(c: Char): Boolean = PinyinHelper.toHanyuPinyinStringArray(c) != null

    /** 汉字的无声调拼音（多音字取第一个），非汉字返回 null。 */
    private fun pinyinOfChar(c: Char): String? =
        PinyinHelper.toHanyuPinyinStringArray(c, fmt)?.firstOrNull()

    private fun pinyinOf(word: String): String? {
        val sb = StringBuilder()
        for (c in word) {
            val p = pinyinOfChar(c) ?: return null
            sb.append(p)
        }
        return if (sb.isEmpty()) null else sb.toString()
    }

    /** 两串长度相等时是否编辑距离 ≤1（最多一个位置不同）。 */
    private fun editDistanceAtMost1(a: String, b: String): Boolean {
        if (a.length != b.length) return false
        var diff = 0
        for (i in a.indices) if (a[i] != b[i] && ++diff > 1) return false
        return true
    }
}
