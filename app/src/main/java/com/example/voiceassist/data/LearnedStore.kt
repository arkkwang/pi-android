package com.example.voiceassist.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 自动学习映射存取：filesDir/learned.json，进程内缓存。
 *
 * mappings：用户编辑草稿产生的完整词纠错或短句上下文映射，产生即生效。
 * Learner 仅将同音/近音完整词泛化；其他修改保留原短句作为字面匹配条件。
 * 不再存分词学词：高频词自动参与纠错误纠太多，旧数据里的 words 数组读取时直接忽略。
 *
 * 写入必须走 LearningPipeline 的后台执行器；读走缓存。设置页可删单项或清空。
 */
object LearnedStore {

    data class Mapping(val wrong: String, val right: String, var count: Int)

    const val MAX_MAPPINGS = 200
    private const val MAX_FILE_BYTES = 256 * 1024

    @Volatile private var cache: MutableList<Mapping>? = null

    private fun file(ctx: Context): File = File(ctx.filesDir, "learned.json")

    @Synchronized
    private fun state(ctx: Context): MutableList<Mapping> {
        cache?.let { return it }
        val mappings = ArrayList<Mapping>()
        runCatching {
            val f = file(ctx)
            if (f.exists() && f.length() <= MAX_FILE_BYTES) {
                val j = JSONObject(f.readText())
                j.optJSONArray("mappings")?.let { a ->
                    for (i in 0 until a.length()) {
                        val o = a.optJSONObject(i) ?: continue
                        val w = o.optString("w"); val r = o.optString("r")
                        if (w.isNotEmpty() && r.isNotEmpty() && !w.equals(r, true))
                            mappings += Mapping(w, r, o.optInt("c", 1).coerceAtLeast(1))
                    }
                }
            }
        }
        return mappings.also { cache = it }
    }

    fun mappings(ctx: Context): List<Mapping> = state(ctx).toList()

    /** 同一 误写→词条 已存在则计数加一。 */
    @Synchronized
    fun recordMapping(ctx: Context, wrong: String, right: String) {
        if (wrong.isBlank() || right.isBlank() || wrong.equals(right, true)) return
        val mappings = state(ctx)
        val ex = mappings.firstOrNull { it.wrong == wrong && it.right == right }
        if (ex != null) ex.count++ else mappings.add(Mapping(wrong, right, 1))
        persist(ctx)
    }

    @Synchronized
    fun removeMapping(ctx: Context, wrong: String, right: String) {
        state(ctx).removeAll { it.wrong == wrong && it.right == right }; persist(ctx)
    }

    @Synchronized
    fun clear(ctx: Context) {
        state(ctx).clear(); persist(ctx)
    }

    private fun persist(ctx: Context) {
        val mappings = state(ctx)
        // 超限时丢弃低频项，文件不无限膨胀
        if (mappings.size > MAX_MAPPINGS) { mappings.sortByDescending { it.count }; mappings.subList(MAX_MAPPINGS, mappings.size).clear() }
        val j = JSONObject()
            .put("mappings", JSONArray().apply { mappings.forEach { put(JSONObject().put("w", it.wrong).put("r", it.right).put("c", it.count)) } })
        runCatching { file(ctx).writeText(j.toString()) }
    }
}
