package com.example.voiceassist

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.*
import android.widget.Toast
import com.example.voiceassist.data.*
import com.example.voiceassist.net.CaptureDelivery
import com.example.voiceassist.recording.CaptureReview
import com.example.voiceassist.ui.RecordingPanel

/** Shared external capture card: assistant and AI-key shortcut use the same delivery rules. */
class ExternalCapturePanel(private val context: Context, private val finish: () -> Unit) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var panel: RecordingPanel
    private var ptt = false
    private var generation = 0
    private var visible = false
    private var waitingForSubmission = false
    private var profile: ServerProfile? = null
    private var cwd = ""
    private val delivery = CaptureDelivery.shared

    fun bind(view: View) {
        panel = RecordingPanel(context, view, finish) { text, action ->
            val bound = profile ?: return@RecordingPanel
            if (action == CaptureReview.Action.SEND) completeCapture(bound, cwd, text, generation)
            else fillComposer(bound, cwd, text)
        }
    }
    fun show(args: Bundle? = null) {
        panel.hide()
        generation++
        visible = true
        waitingForSubmission = false
        ptt = args?.getBoolean("ptt") == true
        if (delivery.isSending) {
            waitingForSubmission = true
            panel.showMessage("上一条仍在提交，请稍后再录音。关闭窗口不会撤销已提交的请求。")
            return
        }
        val bound = SettingsStore.active(context)
        profile = bound
        if (bound == null) {
            panel.showMessage("请先打开 App 设置连接，再开始录音")
            return
        }
        cwd = SettingsStore.targetCwd(context, bound).ifBlank { bound.cwd }
        if (cwd.isBlank()) {
            panel.showMessage("请先在 App 选择项目，再开始录音")
            return
        }
        if (ptt && !AssistantService.pttHeld) panel.showMessage("按键已松开，未开始录音")
        else panel.start("${bound.name} · 新会话\n$cwd")
    }
    private fun fillComposer(profile: ServerProfile, cwd: String, text: String) {
        if (SettingsStore.active(context)?.connection() != profile.connection()) {
            panel.showMessage("连接已改变，本次未填入，请重新录音")
            return
        }
        val token = runCatching { ComposerHandoff.offer(profile.connection(), cwd, text) }.getOrElse {
            panel.showMessage("文字过长，无法填入，请缩短后重新录音")
            return
        }
        runCatching {
            context.startActivity(Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_COMPOSER_HANDOFF, token))
        }.onSuccess { finish() }.onFailure {
            ComposerHandoff.take(token, profile.connection())
            panel.showMessage("无法打开输入框，请重新录音")
        }
    }

    private fun completeCapture(profile: ServerProfile, cwd: String, text: String, token: Int) {
        val attempt = runCatching { delivery.prepare(profile, text, cwd) }.getOrElse {
            showCompleted(it.message ?: "本次未提交")
            return
        }
        panel.showMessage("正在新建对话…关闭窗口不会撤销提交", busy = true)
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
        waitingForSubmission = false
        panel.showMessage(message)
    }
    private fun openSession(sessionId: String, profile: ServerProfile) {
        VoiceTiming.mark("assistant.openSession id=" + sessionId.take(8))
        context.startActivity(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(MainActivity.EXTRA_TARGET_SESSION, sessionId)
            .putExtra(MainActivity.EXTRA_TARGET_PROFILE, profile.id))
    }
    fun requestStop() { if (ptt && ::panel.isInitialized) panel.end() }
    fun showMessage(message: String) = panel.showMessage(message)
    fun hide() { visible = false; generation++; if (::panel.isInitialized) panel.hide() }
}
