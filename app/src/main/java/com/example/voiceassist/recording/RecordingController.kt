package com.example.voiceassist.recording

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.example.voiceassist.asr.AsrEngine
import com.example.voiceassist.data.HotwordStore
import com.example.voiceassist.data.MappingStore
import com.example.voiceassist.data.PinyinCorrector
import com.example.voiceassist.VoiceTiming

/** All lifecycle and generation changes run on main; late model/decode callbacks cannot restart capture. */
class RecordingController(context: Context, private val status: (String, Boolean) -> Unit,
                          private val partial: (String) -> Unit, private val final: (String) -> Unit) {
    private val ctx = context.applicationContext
    private val engine = AsrEngine.get(ctx)
    private val main = Handler(Looper.getMainLooper())
    private var generation = 0
    private var owns = false
    private var listening = false
    private var preparing = false
    fun start() {
        VoiceTiming.configure(ctx); VoiceTiming.mark("recording.prepare")
        active?.cancel()
        if (engine.isListening) { status("麦克风正被其他录音使用", false); return }
        active = this; owns = true; preparing = true
        val token = ++generation
        status(PREPARING, false)
        engine.ensureRecognizer({ main.post {
            if (token != generation || !owns) return@post
            preparing = false
            engine.startListening(
                { if (token == generation) { listening = true; VoiceTiming.mark("recording.started"); status(LISTENING, true) } },
                { text -> main.post { if (token == generation) partial(text) } },
                { msg -> main.post { if (token == generation) fail(msg) } })
        } }, { msg -> main.post { if (token == generation) fail(msg) } })
    }
    fun done() {
        if (preparing) { cancel(); status("录音尚未开始，请重新录音", false); return }
        if (!owns || !listening) return
        listening = false
        val token = generation
        status(TRANSCRIBING, false)
        val started = VoiceTiming.now(); VoiceTiming.mark("recording.transcribing")
        engine.stopListening({ raw ->
            // Final decode callback runs on the engine worker: keep pinyin/lexicon work off the UI thread.
            val correctionStarted = VoiceTiming.now()
            val corrected = runCatching { PinyinCorrector.correct(raw, HotwordStore.load(ctx), MappingStore.pairs(ctx)).text }
            VoiceTiming.mark("recording.corrected",correctionStarted)
            // Qwen3 输出自带标点，词库纠错后直接交付。仍在 engine worker。
            main.post {
                if (token != generation || !owns) return@post
                VoiceTiming.mark("recording.final",started)
                corrected.fold(onSuccess = { text ->
                    release()
                    if (text.isBlank()) status("没有听到内容，请取消后重试", false) else final(text)
                }, onFailure = { fail("词库纠错失败") })
            }
        }, { msg -> main.post { if (token == generation) fail(msg) } })
    }
    fun cancel() {
        if (owns) VoiceTiming.mark("recording.cancel")
        generation++
        if (owns) engine.cancelListening()
        release()
    }
    private fun release() { owns = false; preparing = false; listening = false; if (active === this) active = null }
    private fun fail(msg: String) { if (owns) engine.cancelListening(); release(); status("录音失败：$msg", false) }
    companion object {
        const val PREPARING = "准备中"
        const val LISTENING = "正在听"
        const val TRANSCRIBING = "识别中"
        private var active: RecordingController? = null
    }
}
