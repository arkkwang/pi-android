package com.example.voiceassist.data

import android.content.Context
import java.io.File

/**
 * 词库存取：filesDir/vocab.txt。
 * 每行一个词条；`误写=词条` 为显式映射（字面替换）；# 开头为注释。
 * 进程内缓存，保存时刷新；转录收尾处调用 [correct] 自动纠错
 * （合并 LearnedStore 的自动学习映射）。
 */
object VocabStore {

    @Volatile
    private var cache: List<String>? = null

    private fun file(ctx: Context): File = File(ctx.filesDir, "vocab.txt")

    fun load(ctx: Context): List<String> {
        cache?.let { return it }
        val f = file(ctx)
        val lines = if (f.exists()) f.readLines() else emptyList()
        cache = lines
        return lines
    }

    fun save(ctx: Context, lines: List<String>) {
        file(ctx).writeText(lines.joinToString("\n"))
        cache = lines
    }

    fun correct(ctx: Context, text: String): PinyinCorrector.Corrected {
        val lines = load(ctx)
        return PinyinCorrector.correct(
            text,
            vocabLines = lines,
            learnedMappings = LearnedStore.mappings(ctx).map { it.wrong to it.right },
        )
    }

    /** 词条行：非空、非注释、不含映射分隔符。 */
    fun words(lines: List<String>): List<String> =
        lines.map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") && !it.contains('=') && !it.contains('＝') }

    /** 显式映射行：`误写=词条`（兼容全角＝，取第一个分隔符）。 */
    fun explicitMappings(lines: List<String>): List<Pair<String, String>> =
        lines.asSequence()
            .map { it.replace('＝', '=').trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") && it.contains('=') }
            .map { val i = it.indexOf('='); it.substring(0, i).trim() to it.substring(i + 1).trim() }
            .filter { (w, r) -> w.isNotEmpty() && r.isNotEmpty() }
            .toList()
}
