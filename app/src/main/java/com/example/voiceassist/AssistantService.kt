package com.example.voiceassist

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.service.voice.VoiceInteractionService
import com.example.voiceassist.asr.AsrEngine

/**
 * 数字助手入口服务。系统按 AndroidManifest 中的 meta-data 发现它，并常驻绑定——
 * 所以在这里后台预热识别模型，用户触发时引擎基本总是热的（消灭冷加载等待）。
 *
 * 额外接入本机可编程侧键（对讲键/PTT 模式）：按下/抬起广播 [ACTION_PTT_DOWN] / [ACTION_PTT_UP]。
 * 若语音输入法正在显示（有焦点输入框），让给 IME 处理（文字直达输入框）；
 * 否则弹出助手会话卡片。
 */
class AssistantService : VoiceInteractionService() {

    private val pttReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                ACTION_PTT_DOWN -> {
                    // 输入法在显示时由它接管（文字直接进输入框）
                    if (com.example.voiceassist.ime.VoiceInputService.imeInputViewShown) return
                    pttHeld = true
                    runCatching { showSession(Bundle().apply { putBoolean("ptt", true) }, 0) }
                }
                ACTION_PTT_UP -> { pttHeld = false; AssistantSession.active?.requestStop() }
            }
        }
    }

    companion object { var pttHeld = false }

    override fun onCreate() {
        super.onCreate()
        // 常驻绑定 ⇒ 这里预热一次，进程存活期间模型保持热态
        AsrEngine.get(this).ensureRecognizer({}, {})
        val filter = IntentFilter().apply {
            addAction(ACTION_PTT_DOWN)
            addAction(ACTION_PTT_UP)
        }
        // 厂商按键服务（其他应用）发出的广播，必须显式声明可接收外部广播
        val flag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
            Context.RECEIVER_EXPORTED else 0
        registerReceiver(pttReceiver, filter, flag)
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(pttReceiver) }
        super.onDestroy()
    }
}

const val ACTION_PTT_DOWN = "android.intent.action.PTT.down"
const val ACTION_PTT_UP = "android.intent.action.PTT.up"
