package com.example.voiceassist

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.voice.VoiceInteractionSession
import android.view.*
import android.widget.Button
import android.widget.TextView
import com.example.voiceassist.data.*
import com.example.voiceassist.recording.RecordingController
import com.example.voiceassist.ui.MicPulse

class AssistantSession(context: Context) : VoiceInteractionSession(context) {
    private var recorder: RecordingController? = null
    private var status: TextView? = null
    private var result: TextView? = null
    private var done: Button? = null
    private var dot: View? = null
    private var ptt = false
    override fun onCreateContentView(): View {
        window?.window?.setGravity(Gravity.BOTTOM)
        val v = LayoutInflater.from(context).inflate(R.layout.session_voice_input, null)
        status = v.findViewById(R.id.status_text); result = v.findViewById(R.id.result_text); done = v.findViewById(R.id.done_button)
        dot = v.findViewById(R.id.pulse_dot)
        v.findViewById<Button>(R.id.close_button).setOnClickListener { recorder?.cancel(); finish() }
        done?.setOnClickListener { recorder?.done() }
        return v
    }
    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        VoiceTiming.configure(context); VoiceTiming.mark("assistant.show")
        recorder?.cancel(); active = this; ptt = args?.getBoolean("ptt") == true
        val profile = SettingsStore.active(context)
        val cwd = profile?.let { SettingsStore.targetCwd(context,it) }.orEmpty()
        recorder = RecordingController(context, { text, listening -> status?.text = text; done?.isEnabled = listening; setPulse(listening) },
            { result?.text = it }, { text ->
                runCatching { require(profile != null) { "请先创建 Profile" }; require(SettingsStore.profiles(context).any { it.connection() == profile.connection() }) { "原 Profile 已删除或连接已修改；本次未发送，请保留当前转录文字" }; DraftStore.save(context, Draft.externalCapture(text, cwd).let { if (SettingsStore.active(context)?.connection() == profile.connection()) it else it.asWebEdit() },profile.id) }
                    .onSuccess { if (SettingsStore.active(context)?.connection() == profile?.connection()) openDraft(); else android.widget.Toast.makeText(context,"录音已保存到原 Profile；未向当前服务器发送",android.widget.Toast.LENGTH_LONG).show(); finish() }.onFailure { status?.text = it.message }
            })
        result?.text = ""
        if (ptt && !AssistantService.pttHeld) { status?.text = "按键已松开，未开始录音" } else recorder?.start()
    }
    private fun setPulse(listening: Boolean) {
        dot?.apply { visibility = if (listening) View.VISIBLE else View.GONE
            if (listening) MicPulse.start(this) else MicPulse.stop(this) }
    }
    private fun openDraft() { VoiceTiming.mark("assistant.openDraft"); context.startActivity(MainActivity.draftIntent(context)) }
    fun requestStop() { if (ptt) recorder?.done() }
    override fun onHide() { recorder?.cancel(); if (active === this) active = null; super.onHide() }
    override fun onDestroy() { recorder?.cancel(); if (active === this) active = null; super.onDestroy() }
    companion object { @JvmStatic var active: AssistantSession? = null }
}
