package com.example.voiceassist

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import com.example.voiceassist.ui.RecordingPanel

class RecordingActivity : Activity() {
    private lateinit var panel: RecordingPanel
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.session_voice_input)
        window.setGravity(Gravity.BOTTOM)
        panel = RecordingPanel(this, findViewById(android.R.id.content), { finish() }) { text, action ->
            setResult(RESULT_OK, Intent().putExtra(EXTRA_TRANSCRIPT, text).putExtra(EXTRA_ACTION, action.name))
            finish()
        }
        if (savedInstanceState == null) panel.start("当前会话 · 发送会包含输入框已有内容")
        else panel.showMessage("录音已中断，请关闭后重新录音")
    }
    override fun onStop() { panel.hide(); if (!isFinishing) finish(); super.onStop() }
    override fun onDestroy() { panel.hide(); super.onDestroy() }
    companion object {
        const val EXTRA_TRANSCRIPT = "transcript"
        const val EXTRA_ACTION = "transcript_action"
    }
}
