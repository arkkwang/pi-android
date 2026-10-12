package com.example.voiceassist.data

import android.content.Context
import java.io.File

/**
 * 词库存取：filesDir/vocab.txt，一行一个词条，# 开头为注释。
 * 进程内缓存，保存时刷新；转录收尾处调用 [correct] 自动纠错。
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

    fun correct(ctx: Context, text: String): PinyinCorrector.Corrected =
        PinyinCorrector.correct(text, load(ctx))
}
