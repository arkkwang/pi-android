package com.example.voiceassist

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.*
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import android.text.method.ScrollingMovementMethod
import com.example.voiceassist.data.*
import com.example.voiceassist.net.CaptureDelivery
import com.example.voiceassist.recording.RecordingController
import com.example.voiceassist.ui.MicPulse
import com.example.voiceassist.ui.RecordTimer
import com.example.voiceassist.ui.showTranscript

/** Shared external capture card: assistant and AI-key shortcut use the same delivery rules. */
class ExternalCapturePanel(private val context: Context, private val finish: () -> Unit,
                           private val endLabel: String = "完成") {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var recorder: RecordingController? = null
    private var status: TextView? = null
    private var result: TextView? = null
    private var done: Button? = null
    private var close: Button? = null
    private var orb: View? = null
    private var timer: TextView? = null
    private var progress: View? = null
    private var ptt = false
    private var generation = 0
    private var visible = false
    private var waitingForSubmission = false
    private val delivery = CaptureDelivery.shared

    fun bind(view: View) {
        status = view.findViewById(R.id.status_text)
        result = view.findViewById<TextView>(R.id.result_text).apply { movementMethod = ScrollingMovementMethod() }
        progress = view.findViewById(R.id.processing_progress)
        done = view.findViewById(R.id.done_button)
        close = view.findViewById<Button>(R.id.close_button).apply {
            setOnClickListener { recorder?.cancel(); finish() }
        }
        orb = view.findViewById(R.id.recording_orb)
        timer = view.findViewById(R.id.time_text)
    }

    fun show(args: Bundle? = null) {
        VoiceTiming.configure(context)
        VoiceTiming.mark("assistant.show")
        recorder?.cancel()
        setPulse(false)
        val token = ++generation
        visible = true
        waitingForSubmission = false
        ptt = args?.getBoolean("ptt") == true
        result?.text = ""
        progress?.visibility = View.GONE
        done?.apply { text = endLabel; isEnabled = false; setOnClickListener { recorder?.done() } }
        close?.text = "取消"
        if (delivery.isSending) {
            waitingForSubmission = true
            status?.text = "上一条仍在提交，请稍后再录音。关闭窗口不会撤销已提交的请求。"
            close?.text = "关闭"
            return
        }
        val profile = SettingsStore.active(context)
        if (profile == null) {
            status?.text = "请先创建 Profile，再开始录音"
            done?.apply {
                text = "打开设置"; isEnabled = true
                setOnClickListener { context.startActivity(Intent(context, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); finish() }
            }
            return
        }
        val cwd = SettingsStore.targetCwd(context, profile).ifBlank { profile.cwd }
        recorder = RecordingController(context,
            { text, listening ->
                val refining = text == RecordingController.REFINING
                status?.text = text
                done?.apply {
                    isEnabled = listening || refining
                    this.text = if (refining) "使用原文并发送" else endLabel
                    setOnClickListener { if (refining) recorder?.useOriginal() else recorder?.done() }
                }
                progress?.visibility = if (refining || text == RecordingController.TRANSCRIBING) View.VISIBLE else View.GONE
                setPulse(listening)
            },
            { result?.showTranscript(it) },
            { text -> completeCapture(profile, cwd, text, token) })
        if (ptt && !AssistantService.pttHeld) status?.text = "按键已松开，未开始录音" else recorder?.start()
    }

    private fun completeCapture(profile: ServerProfile, cwd: String, text: String, token: Int) {
        result?.showTranscript(text)
        close?.text = "关闭"
        val attempt = runCatching { delivery.prepare(profile, text, cwd) }.getOrElse {
            showCompleted(it.message ?: "本次未提交")
            return
        }
        status?.text = "正在新建对话…关闭窗口不会撤销提交"
        done?.isEnabled = false
        val app = context.applicationContext
        Thread {
            val outcome = delivery.deliver(app, attempt)
            mainHandler.post {
                val currentCard = visible && token == generation
                val currentProfile = SettingsStore.active(context)?.connection() == profile.connection()
                when (outcome) {
                    is CaptureDelivery.Result.Sent -> {
                        val notice = "已发送到 ${profile.name}"
                        Toast.makeText(app, notice, Toast.LENGTH_LONG).show()
                        if (currentCard && currentProfile) {
                            openSession(outcome.sessionId, profile)
                            finish()
                        } else if (visible && (currentCard || waitingForSubmission)) {
                            showCompleted(notice + "，可从原 Profile 的会话列表查看")
                        }
                    }
                    is CaptureDelivery.Result.Failed -> {
                        Toast.makeText(app, outcome.message, Toast.LENGTH_LONG).show()
                        if (currentCard || (visible && waitingForSubmission)) showCompleted(outcome.message)
                    }
                }
            }
        }.apply { name = "voice-submit" }.start()
    }

    private fun showCompleted(message: String) {
        progress?.visibility = View.GONE
        waitingForSubmission = false
        status?.text = message
        done?.apply { text = "关闭"; isEnabled = true; setOnClickListener { finish() } }
    }
    private fun setPulse(listening: Boolean) {
        orb?.apply {
            setBackgroundResource(if (listening) R.drawable.mic_orb_listening else R.drawable.mic_orb)
            if (listening) MicPulse.start(this) else MicPulse.stop(this)
        }
        timer?.let { if (listening) RecordTimer.start(it) else RecordTimer.stop(it) }
    }
    private fun openSession(sessionId: String, profile: ServerProfile) {
        VoiceTiming.mark("assistant.openSession id=" + sessionId.take(8))
        context.startActivity(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(MainActivity.EXTRA_TARGET_SESSION, sessionId)
            .putExtra(MainActivity.EXTRA_TARGET_PROFILE, profile.id))
    }
    fun requestStop() { if (ptt) recorder?.done() }
    fun hide() { visible = false; generation++; recorder?.cancel(); setPulse(false) }
}
