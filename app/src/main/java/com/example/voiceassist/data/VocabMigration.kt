package com.example.voiceassist.data

import android.content.Context
import java.io.File

/**
 * 一次性迁移：旧 vocab.txt（词条行 + `误写=词条` 行）拆分到新存储——
 * 词条行 → [HotwordStore]（热词），映射行 → [MappingStore]（手动映射）；完成后删除 vocab.txt。
 * 解析逻辑独立成纯函数 [parse]，可单测。幂等：vocab.txt 不存在即无事发生。
 */
object VocabMigration {

    /** 解析旧词库行：返回 热词列表 与 手动映射对（兼容全角＝、# 注释、空行）。 */
    fun parse(lines: List<String>): Pair<List<String>, List<Pair<String, String>>> {
        val words = ArrayList<String>()
        val mappings = ArrayList<Pair<String, String>>()
        for (raw in lines) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            if (line.contains('=') || line.contains('＝')) {
                val w = line.substringBefore('=').substringBefore('＝').trim()
                val r = line.substringAfter('=').substringAfter('＝').trim()
                if (w.isNotEmpty() && r.isNotEmpty()) mappings.add(w to r)
            } else words.add(line)
        }
        return words to mappings
    }

    fun run(ctx: Context) {
        val legacy = File(ctx.filesDir, "vocab.txt")
        if (!legacy.exists()) return
        runCatching {
            val (words, mappings) = parse(legacy.readLines())
            mappings.forEach { (w, r) -> MappingStore.recordManual(ctx, w, r) }
            if (words.isNotEmpty()) {
                val merged = LinkedHashSet(HotwordStore.load(ctx).map { it.trim() }.filter { it.isNotEmpty() })
                words.forEach { merged.add(it) }
                HotwordStore.save(ctx, merged.toList())
            }
            legacy.delete()
        }
    }
}
