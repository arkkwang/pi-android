package com.example.voiceassist

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.TextView

/** User-initiated foreground recording; no assistant role or background microphone service. */
class ShortcutCaptureActivity : Activity() {
    private lateinit var panel: ExternalCapturePanel
    private var started = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.session_voice_input)
        window.setGravity(Gravity.BOTTOM)
        panel = ExternalCapturePanel(this, { finish() }, "结束")
        panel.bind(findViewById(android.R.id.content))
        if (savedInstanceState != null) {
            // Never restart capture/submission implicitly after recreation.
            findViewById<TextView>(R.id.status_text).text = "录音窗口已重建，请关闭后重新触发；已提交的结果请从会话列表核对"
            findViewById<Button>(R.id.close_button).text = "关闭"
        } else if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            startCapture()
        } else {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_AUDIO)
        }
    }

    private fun startCapture() {
        if (started || isFinishing) return
        started = true
        panel.show()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQUEST_AUDIO) return
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) startCapture()
        else findViewById<TextView>(R.id.status_text).text = "需要麦克风权限才能录音，请关闭后重新触发并允许权限"
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Repeated AI-key presses only bring this card forward, never start another recording.
    }

    override fun onStop() {
        panel.hide()
        // Leaving the foreground cancels capture. A submitted request still completes in delivery.
        if (started && !isChangingConfigurations) finish()
        super.onStop()
    }
    override fun onDestroy() { panel.hide(); super.onDestroy() }

    companion object { private const val REQUEST_AUDIO = 1 }
}
