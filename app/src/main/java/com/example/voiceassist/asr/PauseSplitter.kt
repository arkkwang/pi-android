package com.example.voiceassist.asr

/**
 * 停顿检测（解码调度用）：按 100ms 块 RMS 判静音，静音 ≥ [silenceChunksToSplit] 块
 * 即闭合一段。与旧版显示分句不同，这里区间是**连续无缝**的：每段从上一段结束处开始，
 * 保证每个音频块恰好属于一个派解区间——边录边解时逐段派给后台解码，不丢任何音频。
 *
 * - feed()：按时间顺序喂入每块 RMS（采集线程）
 * - popClosed()：取出新闭合的段（chunk 下标区间 [start, end)）
 * - reset()：清空状态
 */
class PauseSplitter(private val silenceChunksToSplit: Int = 7) {
    data class Range(val start: Int, val end: Int)

    private var openStart = -1
    private var silenceRun = 0
    private var idx = 0
    private var lastEnd = 0
    private val closed = ArrayDeque<Range>()

    fun feed(rms: Float) {
        idx++
        if (rms >= SILENCE_RMS) {
            if (openStart < 0) openStart = idx - 1
            silenceRun = 0
        } else if (openStart >= 0) {
            silenceRun++
            if (silenceRun >= silenceChunksToSplit) close()
        }
    }

    @Synchronized
    fun popClosed(): List<Range> {
        if (closed.isEmpty()) return emptyList()
        val out = closed.toList()
        closed.clear()
        return out
    }

    @Synchronized
    fun reset() {
        closed.clear(); openStart = -1; silenceRun = 0; idx = 0; lastEnd = 0
    }

    private fun close() {
        val end = idx - silenceRun
        if (end > lastEnd) closed.add(Range(lastEnd, end))
        lastEnd = maxOf(lastEnd, end)
        openStart = -1; silenceRun = 0
    }

    companion object {
        private const val SILENCE_RMS = 0.0035f
    }
}

/** 段文本拼接：跳过空白段，单空格分隔，去首尾。 */
internal fun joinSegments(parts: List<String>): String =
    parts.filter { it.isNotBlank() }.joinToString(" ").trim()
