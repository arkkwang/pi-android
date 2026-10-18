package com.example.voiceassist.data

import android.content.Context
import java.io.File

/**
 * 热词存取：filesDir/hotwords.txt，每行一词。
 * 双生效：Qwen3 识别 context 偏置（[asrHotwords]）+ 同音/近音纠错词（[load] 供 [PinyinCorrector]）。
 * 映射的正确侧词（[MappingStore.rights]）会自动并入热词串。
 */
object HotwordStore {

    private fun file(ctx: Context): File = File(ctx.filesDir, "hotwords.txt")

    fun load(ctx: Context): List<String> {
        val f = file(ctx)
        return if (f.exists()) f.readLines().map { it.trim() }.filter { it.isNotEmpty() } else emptyList()
    }

    fun save(ctx: Context, lines: List<String>) {
        file(ctx).writeText(lines.map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n"))
    }

    /** 删除单个热词。 */
    @Synchronized
    fun remove(ctx: Context, word: String) {
        val w = word.trim()
        save(ctx, load(ctx).filterNot { it == w })
    }

    /** ASR 热词串（Qwen3 约定逗号连接）：热词 + 全部映射的正确侧词，去重截断。 */
    fun asrHotwords(ctx: Context, cap: Int = 200): String =
        joinHotwords(load(ctx), MappingStore.rights(ctx), cap)

    internal fun joinHotwords(hotwords: List<String>, mappingRights: List<String>, cap: Int): String {
        val seen = LinkedHashSet<String>()
        (hotwords + mappingRights).forEach { seen.add(it.trim()) }
        return seen.filter { isUsableHotword(it) }.take(cap).joinToString(",")
    }

    /** 热词必须是词：整句长度的串或含句读的串会污染解码 context，不进热词。 */
    internal fun isUsableHotword(s: String): Boolean {
        if (s.isEmpty() || s.length > 24) return false
        return s.none { it in "，。？！；、,.?!;:" }
    }
}
