package com.example.voiceassist.recording

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.example.voiceassist.asr.AsrEngine
import com.example.voiceassist.data.HotwordStore
import com.example.voiceassist.data.MappingStore
import com.example.voiceassist.data.PinyinCorrector
import com.example.voiceassist.data.RefinementConfig
import com.example.voiceassist.data.RefinementSettings
import com.example.voiceassist.net.TextRefinementClient
import com.example.voiceassist.VoiceTiming
import android.widget.Toast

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
    private var refinement: TranscriptRefinement.Pending? = null
    private var refining = false
    private var refinementConfig: RefinementConfig? = null
    private var firstPartialShown = false
    private var originalTranscript = ""
    private var transcriptionStarted = 0L
    fun start() {
        VoiceTiming.configure(ctx); VoiceTiming.mark("recording.prepare")
        active?.cancel()
        if (engine.isListening) { status("麦克风正被其他录音使用", false); return }
        active = this; owns = true; preparing = true
        // Bind the chosen API to this recording; settings changes cannot reroute an in-flight transcript.
        refinementConfig = RefinementSettings.load(ctx).takeIf { it.enabled }
        firstPartialShown = false
        val token = ++generation
        status(PREPARING, false)
        engine.ensureRecognizer({ main.post {
            if (token != generation || !owns) return@post
            preparing = false
            engine.startListening(
                { if (token == generation) { listening = true; VoiceTiming.mark("recording.started"); status(LISTENING, true) } },
                { text -> main.post {
                    if (token == generation && owns && !refining) {
                        if (!firstPartialShown) { firstPartialShown = true; VoiceTiming.mark("recording.partial.first") }
                        partial(text)
                    }
                } },
                { msg -> main.post { if (token == generation && owns) fail(msg) } },
                { main.post { if (token == generation && owns && listening) done() } })
        } }, { msg -> main.post { if (token == generation && owns) fail(msg) } })
    }
    fun done() {
        if (preparing) { cancel(); status("录音尚未开始，请重新录音", false); return }
        if (!owns || !listening) return
        listening = false
        val token = generation
        status(TRANSCRIBING, false)
        val started = VoiceTiming.now(); VoiceTiming.mark("recording.transcribing")
        transcriptionStarted = started
        engine.stopListening({ raw ->
            // Final decode callback runs on the engine worker: keep pinyin/lexicon work off the UI thread.
            val correctionStarted = VoiceTiming.now()
            val corrected = runCatching { PinyinCorrector.correct(raw, HotwordStore.load(ctx), MappingStore.pairs(ctx)).text }
            VoiceTiming.mark("recording.corrected",correctionStarted)
            main.post {
                if (token != generation || !owns) return@post
                corrected.fold(onSuccess = { text ->
                    if (text.isBlank()) {
                        release()
                        status("没有听到内容，请取消后重试", false)
                    } else {
                        // Always show the complete corrected transcript before optional model work starts.
                        partial(text)
                        originalTranscript = text
                        VoiceTiming.mark("recording.preview", started)
                        val config = refinementConfig
                        if (config == null) deliver(text, started) else {
                            refining = true
                            status(REFINING, false)
                            val refinementStarted = VoiceTiming.now()
                            refinement = refinements.start(text, refine = { cancelled -> TextRefinementClient.refine(config, text, cancelled) }) { result ->
                                main.post refined@{
                                    if (token != generation || !owns || !refining) return@refined
                                    VoiceTiming.mark("recording.refined.${result.outcome.name.lowercase()}", refinementStarted)
                                    when (result.outcome) {
                                        TranscriptRefinement.Outcome.TIMED_OUT -> Toast.makeText(ctx, "整理超时，已使用原文", Toast.LENGTH_SHORT).show()
                                        TranscriptRefinement.Outcome.UNAVAILABLE -> Toast.makeText(ctx, "整理未完成，已使用原文", Toast.LENGTH_SHORT).show()
                                        else -> Unit
                                    }
                                    partial(result.text)
                                    deliver(result.text, started)
                                }
                            }
                        }
                    }
                }, onFailure = { fail("词库纠错失败") })
            }
        }, { msg -> main.post { if (token == generation && owns) fail(msg) } })
    }
    fun cancel() {
        if (owns) VoiceTiming.mark("recording.cancel")
        generation++
        refinement?.cancel()
        if (owns) engine.cancelListening()
        release()
    }
    /** Explicit UI action only; duplicate PTT-up events must not bypass refinement. */
    fun useOriginal() {
        if (!owns || !refining) return
        // Honor the click even if a model result is already queued on the main thread.
        val text = originalTranscript
        refinement?.cancel()
        partial(text)
        VoiceTiming.mark("recording.refined.skipped")
        deliver(text, transcriptionStarted)
    }
    private fun deliver(text: String, started: Long) {
        release()
        VoiceTiming.mark("recording.final", started)
        final(text)
    }
    private fun release() {
        refinement = null; refining = false
        refinementConfig = null
        originalTranscript = ""
        owns = false; preparing = false; listening = false
        if (active === this) active = null
    }
    private fun fail(msg: String) { refinement?.cancel(); if (owns) engine.cancelListening(); release(); status("录音失败：$msg", false) }
    companion object {
        const val PREPARING = "准备中"
        const val LISTENING = "正在听"
        const val TRANSCRIBING = "识别中"
        const val REFINING = "正在整理，原文已显示"
        private val refinements = TranscriptRefinement()
        private var active: RecordingController? = null
    }
}
