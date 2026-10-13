package com.example.voiceassist.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Button
import android.widget.TextView
import android.widget.Toast

/** A real recovery exit when persistence is unavailable; never copies without a user action. */
object TranscriptRecovery {
    fun offerCopy(context: Context, status: TextView, result: TextView, button: Button, text: String, message: String) {
        status.text = message
        result.text = text
        result.setTextIsSelectable(true)
        button.text = "复制文字"
        button.isEnabled = true
        button.setOnClickListener {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("录音文字", text))
            Toast.makeText(context, "已复制文字", Toast.LENGTH_SHORT).show()
        }
    }
}
