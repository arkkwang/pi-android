package com.example.voiceassist

import android.app.Activity
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.TextView
import com.example.voiceassist.data.*
import com.example.voiceassist.recording.RecordingController
import com.example.voiceassist.ui.MicPulse
import com.example.voiceassist.ui.RecordTimer
import com.example.voiceassist.ui.TranscriptRecovery

class RecordingActivity : Activity() {
    private lateinit var recorder: RecordingController
    private lateinit var orb: View
    private lateinit var timer: TextView
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.session_voice_input)
        val status = findViewById<TextView>(R.id.status_text)
        val done = findViewById<Button>(R.id.done_button)
        orb = findViewById(R.id.recording_orb)
        timer = findViewById(R.id.time_text)
        val profileId = intent.getStringExtra("profileId") ?: SettingsStore.activeId(this)
        val owner = SettingsStore.profiles(this).firstOrNull { it.id == profileId }?.connection()
        val cwd = intent.getStringExtra("cwd") ?: SettingsStore.cwd(this)
        val sessionId = intent.getStringExtra("sessionId")
        recorder = RecordingController(this, { text, listening -> status.text = text; done.isEnabled = listening;
            setPulse(listening) },
            { findViewById<TextView>(R.id.result_text).text = it }, { text ->
                runCatching {
                    check(owner != null && SettingsStore.profiles(this).any { it.connection() == owner }) { "原 Profile 已删除或连接已修改，请复制文字保存" }
                    DraftStore.completeCapture(this,text,cwd,sessionId,profileId)
                }.onSuccess { setResult(RESULT_OK); finish() }.onFailure {
                    findViewById<Button>(R.id.close_button).text = "关闭"
                    TranscriptRecovery.offerCopy(this, status, findViewById(R.id.result_text), done, text,
                        it.message ?: "草稿保存失败，请复制文字保存")
                }
            })
        done.setOnClickListener { recorder.done() }
        findViewById<Button>(R.id.close_button).setOnClickListener { recorder.cancel(); finish() }
        if (savedInstanceState == null) recorder.start() else status.text = "录音已中断，请重新录音"
    }
    /** 圆球：空闲绿 / 录音红并脉动；计时只在录音期间走。 */
    private fun setPulse(listening: Boolean) {
        orb.setBackgroundResource(if (listening) R.drawable.mic_orb_listening else R.drawable.mic_orb)
        if (listening) { MicPulse.start(orb); RecordTimer.start(timer) } else { MicPulse.stop(orb); RecordTimer.stop(timer) }
    }
    override fun onStop() { recorder.cancel(); super.onStop() }
    override fun onDestroy() { recorder.cancel(); MicPulse.stop(orb); RecordTimer.stop(timer); super.onDestroy() }
}
