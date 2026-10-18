package com.example.voiceassist.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 映射存取：filesDir/learned.json，进程内缓存。映射 = 误写→词条 的字面替换规则，
 * 两个来源：手动添加（用户在映射菜单录入）与自动学习（编辑 diff 产出，[LearningPipeline]）。
 * 产生即生效：映射词条同时并入 Qwen3 热词偏置（[HotwordStore.asrHotwords]）。
 * 不存分词学词：高频词自动参与纠错误纠太多，旧数据里的 words 数组读取时直接忽略。
 *
 * 写入必须走 [LearningPipeline] 的后台执行器或设置页主线程；读走缓存。设置页可删单项。
 */
object MappingStore {

    /** source：manual（用户手动添加）/ auto（编辑 diff 自动学习）。 */
    data class Mapping(val wrong: String, var right: String, var count: Int, var source: String)

    const val SOURCE_MANUAL = "manual"
    const val SOURCE_AUTO = "auto"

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
                            mappings += Mapping(w, r, o.optInt("c", 1).coerceAtLeast(1),
                                o.optString("s", SOURCE_AUTO))
                    }
                }
            }
        }
        return mappings.also { cache = it }
    }

    fun all(ctx: Context): List<Mapping> = state(ctx).toList()

    /** 纠错用：全部映射对（手动 + 自动）。 */
    fun pairs(ctx: Context): List<Pair<String, String>> = state(ctx).map { it.wrong to it.right }

    /** 热词并入用：全部映射的正确侧词。 */
    fun rights(ctx: Context): List<String> = state(ctx).map { it.right }

    /** 自动学习：同误写→词条已存在则计数加一，否则新增（source=auto）。 */
    @Synchronized
    fun recordAuto(ctx: Context, wrong: String, right: String) {
        upsert(ctx, wrong, right, SOURCE_AUTO, bumpCount = true)
    }

    /** 手动添加/更新：同误写已存在（无论来源）则更新词条并标记手动。 */
    @Synchronized
    fun recordManual(ctx: Context, wrong: String, right: String) {
        upsert(ctx, wrong, right, SOURCE_MANUAL, bumpCount = false)
    }

    @Synchronized
    fun remove(ctx: Context, wrong: String, right: String) {
        state(ctx).removeAll { it.wrong == wrong && it.right == right }; persist(ctx)
    }

    /** 界面编辑保存：同错写同词条已存在则无事；更新保留原来源，新条目记为手动。 */
    @Synchronized
    fun put(ctx: Context, wrong: String, right: String) {
        val mappings = state(ctx)
        if (mappings.any { it.wrong == wrong && it.right == right }) return
        val ex = mappings.firstOrNull { it.wrong == wrong }
        upsertMapping(mappings, wrong, right, ex?.source ?: SOURCE_MANUAL, bumpCount = false)
        persist(ctx)
    }

    /** 清空自动学习条目（手动映射保留）；自动学习条目内容不在界面展示。 */
    @Synchronized
    fun clearAuto(ctx: Context) {
        state(ctx).removeAll { it.source == SOURCE_AUTO }; persist(ctx)
    }

    /** 纯逻辑：同误写 upsert（manual 覆盖来源，auto 重复只加计数）。可单测。 */
    internal fun upsertMapping(
        mappings: MutableList<Mapping>,
        wrong: String,
        right: String,
        source: String,
        bumpCount: Boolean,
    ) {
        if (wrong.isBlank() || right.isBlank() || wrong.equals(right, true)) return
        val ex = mappings.firstOrNull { it.wrong == wrong }
        if (ex != null) {
            if (source == SOURCE_MANUAL) { ex.right = right; ex.source = source }
            else if (ex.right == right) ex.count++
            return
        }
        mappings.add(Mapping(wrong, right, 1, source))
    }

    @Synchronized
    private fun upsert(ctx: Context, wrong: String, right: String, source: String, bumpCount: Boolean) {
        val mappings = state(ctx)
        val before = mappings.size
        upsertMapping(mappings, wrong, right, source, bumpCount)
        if (mappings.size != before || mappings.any { it.wrong == wrong && it.right == right })
            persist(ctx)
    }

    private fun persist(ctx: Context) {
        val mappings = state(ctx)
        // 超限时丢弃低频项，文件不无限膨胀
        if (mappings.size > MAX_MAPPINGS) { mappings.sortByDescending { it.count }; mappings.subList(MAX_MAPPINGS, mappings.size).clear() }
        val j = JSONObject()
            .put("mappings", JSONArray().apply {
                mappings.forEach { put(JSONObject().put("w", it.wrong).put("r", it.right).put("c", it.count).put("s", it.source)) }
            })
        runCatching { file(ctx).writeText(j.toString()) }
    }
}
