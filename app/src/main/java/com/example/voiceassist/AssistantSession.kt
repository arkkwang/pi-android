package com.example.voiceassist

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.service.voice.VoiceInteractionSession
import android.view.*
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import com.example.voiceassist.data.*
import com.example.voiceassist.net.CaptureDelivery
import com.example.voiceassist.recording.RecordingController
import com.example.voiceassist.ui.MicPulse
import com.example.voiceassist.ui.RecordTimer
import com.example.voiceassist.ui.TranscriptRecovery

class AssistantSession(context: Context) : VoiceInteractionSession(context) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var recorder: RecordingController? = null
    private var status: TextView? = null
    private var result: TextView? = null
    private var done: Button? = null
    private var close: Button? = null
    private var orb: View? = null
    private var timer: TextView? = null
    private var ptt = false
    private var generation = 0
    private var visible = false
    private var waitingForSubmission = false
    private val delivery = CaptureDelivery.shared

    override fun onCreateContentView(): View {
        window?.window?.setGravity(Gravity.BOTTOM)
        val view = LayoutInflater.from(context).inflate(R.layout.session_voice_input, null)
        status = view.findViewById(R.id.status_text)
        result = view.findViewById(R.id.result_text)
        done = view.findViewById(R.id.done_button)
        close = view.findViewById<Button>(R.id.close_button).apply {
            setOnClickListener { recorder?.cancel(); finish() }
        }
        orb = view.findViewById(R.id.recording_orb)
        timer = view.findViewById(R.id.time_text)
        return view
    }

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        VoiceTiming.configure(context)
        VoiceTiming.mark("assistant.show")
        recorder?.cancel()
        setPulse(false)
        val token = ++generation
        visible = true
        waitingForSubmission = false
        active = this
        ptt = args?.getBoolean("ptt") == true
        result?.text = ""
        done?.apply { text = "完成"; isEnabled = false; setOnClickListener { recorder?.done() } }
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
        // This app intentionally has one recovery slot per profile, not a background send queue.
        // Recover it before starting another capture rather than silently overwriting speech.
        if (DraftStore.load(context, profile.id) != null) {
            status?.text = "此 Profile 有待处理的录音，请先从侧栏恢复或核对发送结果"
            done?.apply { text = "查看录音"; isEnabled = true; setOnClickListener { openDraft(profile); finish() } }
            close?.text = "关闭"
            return
        }
        val cwd = SettingsStore.targetCwd(context, profile).ifBlank { profile.cwd }
        recorder = RecordingController(context,
            { text, listening -> status?.text = text; done?.isEnabled = listening; setPulse(listening) },
            { result?.text = it },
            { text -> completeCapture(profile, cwd, text, token) })
        if (ptt && !AssistantService.pttHeld) status?.text = "按键已松开，未开始录音" else recorder?.start()
    }

    private fun completeCapture(profile: ServerProfile, cwd: String, text: String, token: Int) {
        result?.text = text
        close?.text = "关闭"
        if (SettingsStore.profiles(context).none { it.connection() == profile.connection() }) {
            offerCopy(text, "原 Profile 已删除或连接已修改，本次未发送；请复制文字保存")
            return
        }
        if (cwd.isBlank()) {
            runCatching { DraftStore.completeCapture(context, text, cwd, null, profile.id) }
                .onSuccess { offerCopy(text, "未设置工作目录，本次未发送；已存草稿，选择项目后可从侧栏恢复") }
                .onFailure { offerCopy(text, it.message ?: "草稿保存失败，请复制文字保存") }
            return
        }
        val attempt = runCatching { delivery.prepare(context, profile, text, cwd) }.getOrElse {
            offerCopy(text, it.message ?: "草稿保存失败，本次未提交；请复制文字保存")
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
                        val notice = if (outcome.localDraftCleared) "已发送到 ${profile.name}"
                            else "已发送到 ${profile.name}，本地草稿清理失败，请勿重复发送"
                        Toast.makeText(app, notice, Toast.LENGTH_LONG).show()
                        if (currentCard && currentProfile) {
                            openSession(outcome.sessionId, profile)
                            finish()
                        } else if (visible && (currentCard || waitingForSubmission)) {
                            showCompleted(notice + "，可从原 Profile 的会话列表查看")
                        }
                    }
                    is CaptureDelivery.Result.Retained -> {
                        Toast.makeText(app, outcome.message, Toast.LENGTH_LONG).show()
                        if (currentCard) offerCopy(text, outcome.message)
                        else if (visible && waitingForSubmission) showCompleted(outcome.message)
                        // Unknown outcomes are never pushed into a composer as a retry suggestion.
                        if (currentCard && currentProfile && !outcome.unknown && DraftStore.load(context, profile.id) != null) {
                            openDraft(profile)
                            finish()
                        }
                    }
                }
            }
        }.apply { name = "voice-submit" }.start()
    }

    private fun showCompleted(message: String) {
        waitingForSubmission = false
        status?.text = message
        done?.apply { text = "关闭"; isEnabled = true; setOnClickListener { finish() } }
    }
    private fun offerCopy(text: String, message: String) {
        val statusView = status ?: return
        val resultView = result ?: return
        val button = done ?: return
        TranscriptRecovery.offerCopy(context, statusView, resultView, button, text, message)
    }
    private fun setPulse(listening: Boolean) {
        orb?.apply {
            setBackgroundResource(if (listening) R.drawable.mic_orb_listening else R.drawable.mic_orb)
            if (listening) MicPulse.start(this) else MicPulse.stop(this)
        }
        timer?.let { if (listening) RecordTimer.start(it) else RecordTimer.stop(it) }
    }
    private fun openDraft(profile: ServerProfile) {
        if (SettingsStore.active(context)?.connection() != profile.connection()) return
        context.startActivity(MainActivity.draftIntent(context).putExtra(MainActivity.EXTRA_TARGET_PROFILE, profile.id))
    }
    private fun openSession(sessionId: String, profile: ServerProfile) {
        VoiceTiming.mark("assistant.openSession id=" + sessionId.take(8))
        context.startActivity(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(MainActivity.EXTRA_TARGET_SESSION, sessionId)
            .putExtra(MainActivity.EXTRA_TARGET_PROFILE, profile.id))
    }
    fun requestStop() { if (ptt) recorder?.done() }
    override fun onHide() { visible = false; generation++; recorder?.cancel(); setPulse(false); if (active === this) active = null; super.onHide() }
    override fun onDestroy() { visible = false; generation++; recorder?.cancel(); setPulse(false); if (active === this) active = null; super.onDestroy() }
    companion object { @JvmStatic var active: AssistantSession? = null }
}
