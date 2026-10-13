package com.example.voiceassist.asr

/**
 * 停顿切分：按 100ms 块的 RMS 把连续语音切成段，静音 ≥ [silenceChunksToSplit] 块即切段。
 * 纯逻辑，无 Android 依赖，可单测。
 *
 * - feed()：按时间顺序喂入每块的 RMS；块序号从 0 递增
 * - closed / openRange()：已完成段与进行中段（chunk 下标区间 [start, end)），区间不含尾部静音
 * - finish()：收尾（录音结束）时关闭进行中的段，返回全部段
 * - 语音块数 < [minSpeechChunks] 的段视为噪声丢弃
 *
 * 阈值取向保守（宁可少切）：全程未切出段时，调用方退回整段解码，行为等同旧版。
 */
class PauseSplitter(
    private val silenceChunksToSplit: Int = 7, // 700ms 静音切段
    private val minSpeechChunks: Int = 2,      // 段内语音 <200ms 视为噪声
    private val silenceRms: Float = 0.0035f,
) {
    data class Range(val start: Int, val end: Int)

    private val closedRanges = ArrayList<Range>()
    private var openStart = -1
    private var silenceRun = 0
    private var speechChunks = 0
    private var idx = 0

    @Synchronized fun closed(): List<Range> = closedRanges.toList()

    @Synchronized fun openRange(): Range? =
        if (openStart < 0) null else Range(openStart, idx - silenceRun)

    @Synchronized
    fun feed(rms: Float) {
        idx++
        if (rms >= silenceRms) {
            if (openStart < 0) { openStart = idx - 1; speechChunks = 1 } else speechChunks++
            silenceRun = 0
        } else if (openStart >= 0) {
            silenceRun++
            if (silenceRun >= silenceChunksToSplit) {
                closeOpen()
            }
        }
    }

    /** 关闭进行中的段，返回全部段（含历史）。 */
    @Synchronized
    fun finish(): List<Range> {
        closeOpen()
        return closedRanges.toList()
    }

    @Synchronized
    fun reset() {
        closedRanges.clear(); openStart = -1; silenceRun = 0; speechChunks = 0; idx = 0
    }

    private fun closeOpen() {
        if (openStart < 0) return
        val end = idx - silenceRun
        if (speechChunks >= minSpeechChunks) closedRanges += Range(openStart, end)
        openStart = -1; silenceRun = 0; speechChunks = 0
    }
}

/** 段文本拼接：跳过空白段，单空格分隔，去首尾。 */
internal fun joinSegments(parts: List<String>): String =
    parts.filter { it.isNotBlank() }.joinToString(" ").trim()
