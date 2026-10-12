package com.example.voiceassist

import android.content.Intent
import android.speech.RecognitionService

/**
 * Android 助手元数据使用的 RecognitionService 占位入口。
 * 助手、App 和 IME 的实际识别由应用内 AsrEngine / VoiceEngine 执行，
 * 使用 APK 自带的 sherpa-onnx 与 SenseVoice 模型；不调用系统 SpeechRecognizer 或外部 ASR。
 */
class AssistRecognitionService : RecognitionService() {
    override fun onStartListening(intent: Intent?, callback: Callback?) {
        // 占位：不提供独立识别通道
    }

    override fun onStopListening(callback: Callback?) = Unit

    override fun onCancel(callback: Callback?) = Unit
}
