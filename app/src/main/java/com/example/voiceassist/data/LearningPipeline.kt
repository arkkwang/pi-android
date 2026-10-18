package com.example.voiceassist.data

import android.content.Context
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference

/**
 * 自动学习管线：编辑 diff 学习（网页 sent 消息携带 original 时）投递到这里，
 * 单线程后台执行（分词词典懒加载 + MappingStore 读写），绝不阻塞主线程。
 * 只学映射：整词替换，或超长替换的短句字面条件；不做分词学词。
 */
object LearningPipeline {

    private val io = Executors.newSingleThreadExecutor()
    private val tokenizer = AtomicReference<Tokenizer?>()
    private const val MAX_TEXT_CHARS = 20000

    fun learnEdit(context: Context, oldText: String, newText: String) {
        val app = context.applicationContext
        if (oldText.isBlank() || newText.isBlank() || oldText == newText) return
        if (oldText.length > MAX_TEXT_CHARS || newText.length > MAX_TEXT_CHARS) return
        io.execute {
            VocabMigration.run(app)
            val tk = ensureTokenizer(app) ?: return@execute
            val known = (HotwordStore.load(app) + MappingStore.rights(app)).toSet()
            val learned = Learner.learn(oldText, newText, tk, known)
            if (learned.isNotEmpty()) {
                learned.forEach { (w, right) -> MappingStore.recordAuto(app, w, right) }
                // 新映射自动并入热词，重建识别器生效
                com.example.voiceassist.asr.AsrEngine.get(app).refreshHotwords()
            }
        }
    }

    /** 词典只收录 ≥2 字、含汉字的词条（拉丁 token 不查词典；单字步进即 OOV）。 */
    private fun ensureTokenizer(app: Context): Tokenizer? {
        tokenizer.get()?.let { return it }
        return runCatching {
            val set = HashSet<String>(350_000)
            app.assets.open("dict.txt").bufferedReader().useLines { lines ->
                for (l in lines) {
                    val w = l.substringBefore(' ').trim()
                    if (w.length >= 2 && w[0] in '\u4e00'..'\u9fff') set += w
                }
            }
            Tokenizer(set)
        }.getOrNull()?.also { tokenizer.set(it) }
    }
}
