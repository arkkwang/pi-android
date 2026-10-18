package com.example.voiceassist

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.service.voice.VoiceInteractionSession
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View

class AssistantSession(context: Context) : VoiceInteractionSession(context) {
    private val panel = ExternalCapturePanel(context, { finish() })
    override fun onCreateContentView(): View {
        window?.window?.setGravity(Gravity.BOTTOM)
        window?.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        return LayoutInflater.from(context).inflate(R.layout.session_voice_input, null).also { panel.bind(it) }
    }
    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        active = this
        panel.show(args)
    }
    fun requestStop() = panel.requestStop()
    override fun onHide() {
        panel.hide()
        if (active === this) active = null
        super.onHide()
    }
    override fun onDestroy() {
        panel.hide()
        if (active === this) active = null
        super.onDestroy()
    }
    companion object { @JvmStatic var active: AssistantSession? = null }
}
