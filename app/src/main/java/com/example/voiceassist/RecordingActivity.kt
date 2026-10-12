package com.example.voiceassist

import android.app.Activity
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.TextView
import com.example.voiceassist.data.*
import com.example.voiceassist.recording.RecordingController
import com.example.voiceassist.ui.MicPulse

class RecordingActivity : Activity() {
    private lateinit var recorder: RecordingController
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.session_voice_input)
        val status = findViewById<TextView>(R.id.status_text)
        val done = findViewById<Button>(R.id.done_button)
        val dot = findViewById<View>(R.id.pulse_dot)
        val profileId = intent.getStringExtra("profileId") ?: SettingsStore.activeId(this)
        val cwd = intent.getStringExtra("cwd") ?: SettingsStore.cwd(this)
        val sessionId = intent.getStringExtra("sessionId")
        recorder = RecordingController(this, { text, listening -> status.text = text; done.isEnabled = listening;
            dot.visibility = if (listening) View.VISIBLE else View.GONE
            if (listening) MicPulse.start(dot) else MicPulse.stop(dot) },
            { findViewById<TextView>(R.id.result_text).text = it }, { text ->
                runCatching {
                    DraftStore.completeCapture(this,text,cwd,sessionId,profileId)
                }.onSuccess { setResult(RESULT_OK); finish() }.onFailure { status.text = it.message }
            })
        done.setOnClickListener { recorder.done() }
        findViewById<Button>(R.id.close_button).setOnClickListener { recorder.cancel(); finish() }
        if (savedInstanceState == null) recorder.start() else status.text = "录音已中断，请重新录音"
    }
    override fun onStop() { recorder.cancel(); super.onStop() }
    override fun onDestroy() { recorder.cancel(); super.onDestroy() }
}
