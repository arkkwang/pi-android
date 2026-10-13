package com.example.voiceassist.data

/**
 * 字符 diff 定位修改，以修改稿的词边界扩展映射；个人词库只辅助分词，不是学习门槛。
 * 同音/近音完整词可通用；其他可信修改只保存所在短句的字面映射，限制适用范围。
 * 不自动收集未修改的词，不产生单字全局规则。纯插入/删除不作为纠错学习。
 */
object Learner {
    // 字符 LCS 的内存/时间为 O(n*m)，必须在分配矩阵前限制原文长度。
    const val MAX_CHARS = 2000
    private const val MAX_CONTEXT_CHARS = 80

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
        val mappings = linkedSetOf<Pair<String, String>>()
        for (e in edits) {
            if (e.oldStart == e.oldEnd || e.start == e.end) continue
            val touched = spans.filter { it.start < e.end && it.end > e.start }
            if (touched.isEmpty()) continue
            val start = minOf(e.start, touched.first().start)
            val end = maxOf(e.end, touched.last().end)
            val (wrong, right) = pair(start, end)
            if (PinyinCorrector.fuzzyHomophone(wrong, right)) {
                mappings += wrong to right
                continue
            }
            // 不确定的词边界、英文新词或非同音编辑：保留完整短句，不泛化为局部替换。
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
