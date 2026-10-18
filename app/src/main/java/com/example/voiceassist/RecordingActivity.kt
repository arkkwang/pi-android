package com.example.voiceassist

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.TextView
import android.text.method.ScrollingMovementMethod
import com.example.voiceassist.recording.RecordingController
import com.example.voiceassist.ui.MicPulse
import com.example.voiceassist.ui.RecordTimer
import com.example.voiceassist.ui.showTranscript

class RecordingActivity : Activity() {
    private lateinit var recorder: RecordingController
    private lateinit var orb: View
    private lateinit var timer: TextView
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.session_voice_input)
        val status = findViewById<TextView>(R.id.status_text)
        val done = findViewById<Button>(R.id.done_button)
        val result = findViewById<TextView>(R.id.result_text).apply { movementMethod = ScrollingMovementMethod() }
        val progress = findViewById<View>(R.id.processing_progress)
        orb = findViewById(R.id.recording_orb)
        timer = findViewById(R.id.time_text)
        recorder = RecordingController(this, { text, listening ->
            val refining = text == RecordingController.REFINING
            status.text = text
            done.isEnabled = listening || refining
            done.text = if (refining) "使用原文" else "完成"
            done.setOnClickListener { if (refining) recorder.useOriginal() else recorder.done() }
            progress.visibility = if (refining || text == RecordingController.TRANSCRIBING) View.VISIBLE else View.GONE
            setPulse(listening)
        }, { result.showTranscript(it) }, { text ->
                setResult(RESULT_OK, Intent().putExtra(EXTRA_TRANSCRIPT, text))
                finish()
            })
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
    companion object { const val EXTRA_TRANSCRIPT = "transcript" }
}
