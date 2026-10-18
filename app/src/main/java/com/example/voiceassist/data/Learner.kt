package com.example.voiceassist.data

/**
 * 字符 diff 定位修改，以修改稿的词边界扩展映射；个人词库只辅助分词，不是学习门槛。
 * 整词替换（两侧 2..[MAX_WORD_CHARS] 字）一律学为词级映射：ASR 对专有名词的误识别
 * （尤其拉丁词，如 拍GENT→Pi AGENT、嘴巴分刺→jieba）与正确写法常无音对应，同音门槛
 * 会让词级学习永远落空。防误学靠词元边界、OOV 裁边与长度护栏；若措辞改稿也被学成
 * 映射，设置页可删。不自动收集未修改的词，不产生单字全局规则。纯插入/删除不作为纠错学习。
 *
 * OOV 连续单字 run 会把改动扩成“伪词”（run 内未改动字两侧同音，同音判定必然通过），
 * 学出的 run 级映射离开原句就匹配不上。因此先向内裁掉两侧与原文相同、
 * 且落在 OOV run 里的边缘字（词典词边界保留，两侧保底 ≥2 字），
 * 让映射落在真正改动的字上，如“上部署→上布暑”裁成“部署→布暑”。
 */
object Learner {
    // 字符 LCS 的内存/时间为 O(n*m)，必须在分配矩阵前限制原文长度。
    const val MAX_CHARS = 2000
    private const val MAX_CONTEXT_CHARS = 80
    private const val MAX_WORD_CHARS = 24

    private data class Edit(val oldStart: Int, val oldEnd: Int, val start: Int, val end: Int)

    fun learn(
        oldText: String,
        newText: String,
        tokenizer: Tokenizer,
        knownWords: Set<String> = emptySet(),
    ): List<Pair<String, String>> {
        if (oldText == newText || oldText.length > MAX_CHARS || newText.length > MAX_CHARS) return emptyList()
        val edits = ArrayList<Edit>()
        var oldPos = 0
        var newPos = 0
        for (op in diff(oldText.map { it.toString() }, newText.map { it.toString() })) {
            when (op.kind) {
                OpKind.KEEP -> { oldPos++; newPos++ }
                OpKind.DELETE -> { edits += Edit(oldPos, oldPos + 1, newPos, newPos); oldPos++ }
                OpKind.INSERT -> { edits += Edit(oldPos, oldPos, newPos, newPos + 1); newPos++ }
                OpKind.REPLACE -> {
                    edits += Edit(oldPos, oldPos + op.old.size, newPos, newPos + op.new.size)
                    oldPos += op.old.size; newPos += op.new.size
                }
            }
        }
        // 修改稿边界投影回原文。落在替换内部时向外扩展，不按字符数硬截旧词。
        fun oldBoundary(pos: Int, start: Boolean): Int {
            var delta = 0
            for (e in edits) {
                if (pos < e.start) break
                if (pos == e.start) return e.oldStart
                if (pos < e.end) return if (start) e.oldStart else e.oldEnd
                delta = e.oldEnd - e.end
            }
            return pos + delta
        }
        fun pair(start: Int, end: Int): Pair<String, String> =
            oldText.substring(oldBoundary(start, true), oldBoundary(end, false)) to newText.substring(start, end)

        val spans = tokenizer.spans(newText, knownWords)
        fun spanAt(pos: Int): Tokenizer.Span? = spans.firstOrNull { pos >= it.start && pos < it.end }
        fun isHanzi(c: Char) = c in '\u4e00'..'\u9fff'
        // 先裁到真正差异的核心（只裁 OOV run 里的相同边缘字；词典词边界、标点/拉丁不裁），
        // 核心不足 2 字时优先向左补一个字：中文词错音多在词尾，词头更稳（张炜→张伟，而不是 炜说→伟说）。
        fun trimOovEdges(from: Int, to: Int): Pair<Int, Int> {
            var s = from; var e = to
            fun oldLen() = oldBoundary(e, false) - oldBoundary(s, true)
            while (e - s > 1 && oldLen() > 1 &&
                oldText[oldBoundary(s, true)] == newText[s] &&
                isHanzi(newText[s]) && spanAt(s)?.inDict == false) s++
            while (e - s > 1 && oldLen() > 1 &&
                oldText[oldBoundary(e, false) - 1] == newText[e - 1] &&
                isHanzi(newText[e - 1]) && spanAt(e - 1)?.inDict == false) e--
            if (e - s < 2) {
                if (s > from) s-- else if (e < to) e++
            }
            return s to e
        }
        val mappings = linkedSetOf<Pair<String, String>>()
        for (e in edits) {
            if (e.oldStart == e.oldEnd || e.start == e.end) continue
            val touched = spans.filter { it.start < e.end && it.end > e.start }
            if (touched.isEmpty()) continue
            var start = minOf(e.start, touched.first().start)
            var end = maxOf(e.end, touched.last().end)
            // 相邻插入会与纠错合并进同一替换区（diff 合并相邻删改）：新侧词元数多于旧侧时，
            // 完全落在替换区内的某端词元视为插入内容排除（纯插入本就不作为纠错学习）；
            // 单词元替换不受此门影响（如 拍GENT→Pi AGENT、嘴巴分刺→jieba）。
            if (touched.size > 1 &&
                tokenizer.spans(oldText.substring(e.oldStart, e.oldEnd), knownWords).size <= touched.size - 1
            ) {
                val last = touched.last()
                val first = touched.first()
                if (last.start >= e.start && last.end <= e.end) end = last.start
                else if (first.start >= e.start && first.end <= e.end) start = first.end
            }
            val (wrongStart, wrongEnd) = trimOovEdges(start, end)
            val (wrong, right) = pair(wrongStart, wrongEnd)
            // 整词替换即学词级；同音曾作门槛，但拉丁新词（Pi AGENT/jieba）与误识别串无音对应，
            // 永远过不了，专有名词因此永远学不到。
            if (wrong.length in 2..MAX_WORD_CHARS && right.length in 2..MAX_WORD_CHARS) {
                mappings += wrong to right
                continue
            }
            // 超长替换不是词级修正：保留完整短句，不泛化为局部替换。
            var contextStart = start
            var contextEnd = end
            while (contextStart > 0 && !isBoundary(newText[contextStart - 1])) contextStart--
            while (contextEnd < newText.length && !isBoundary(newText[contextEnd])) contextEnd++
            if (contextEnd - contextStart > MAX_CONTEXT_CHARS) continue
            val context = pair(contextStart, contextEnd)
            // 必须有至少两个未改变的文字字符作上下文；标点/空白不算证据。
            val unchanged = (contextStart until contextEnd).count { p ->
                newText[p].isLetterOrDigit() && edits.none { p >= it.start && p < it.end }
            }
            if (unchanged >= 2 && context.first.length in 2..MAX_CONTEXT_CHARS &&
                context.first != context.second) mappings += context
        }
        return mappings.toList()
    }

    private fun isBoundary(c: Char): Boolean = c in "，。！？；、,.!?;" || c.code == 10 || c.code == 13
}

internal enum class OpKind { KEEP, DELETE, INSERT, REPLACE }

internal data class DiffOp(
    val kind: OpKind,
    val token: String = "",
    val old: List<String> = emptyList(),
    val new: List<String> = emptyList(),
)

/** LCS 对齐；相邻 Delete/Insert 合并为 Replace，保持真实旧 token 以便配对。 */
internal fun diff(a: List<String>, b: List<String>): List<DiffOp> {
    val n = a.size; val m = b.size
    val dp = Array(n + 1) { IntArray(m + 1) }
    for (i in n - 1 downTo 0) for (j in m - 1 downTo 0)
        dp[i][j] = if (a[i] == b[j]) dp[i + 1][j + 1] + 1 else maxOf(dp[i + 1][j], dp[i][j + 1])
    val out = ArrayList<DiffOp>()
    val del = ArrayList<String>(); val ins = ArrayList<String>()
    fun flush() {
        when {
            del.isNotEmpty() && ins.isNotEmpty() -> out += DiffOp(OpKind.REPLACE, old = ArrayList(del), new = ArrayList(ins))
            del.isNotEmpty() -> repeat(del.size) { out += DiffOp(OpKind.DELETE) }
            ins.isNotEmpty() -> ins.forEach { out += DiffOp(OpKind.INSERT, token = it) }
        }
        del.clear(); ins.clear()
    }
    var i = 0; var j = 0
    while (i < n && j < m) when {
        a[i] == b[j] -> { flush(); out += DiffOp(OpKind.KEEP); i++; j++ }
        dp[i + 1][j] >= dp[i][j + 1] -> { del += a[i]; i++ }
        else -> { ins += b[j]; j++ }
    }
    while (i < n) { del += a[i]; i++ }
    while (j < m) { ins += b[j]; j++ }
    flush()
    return out
}
