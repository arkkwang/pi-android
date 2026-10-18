package com.example.voiceassist

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.View
import android.widget.*
import com.example.voiceassist.data.RefinementConfig
import com.example.voiceassist.data.RefinementSettings
import com.example.voiceassist.net.TextRefinementClient
import com.example.voiceassist.recording.TranscriptRefinement

class RefinementSettingsActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private val tests = TranscriptRefinement()
    private var pending: TranscriptRefinement.Pending? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val saved = RefinementSettings.load(this)
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(20), dp(20), dp(32))
        }
        setContentView(ScrollView(this).apply { fitsSystemWindows = true; addView(body) })
        fun label(value: String, size: Float = 16f) {
            body.addView(TextView(this).apply { text = value; textSize = size; setPadding(0, dp(12), 0, dp(4)) })
        }
        fun input(title: String, value: String, type: Int = InputType.TYPE_CLASS_TEXT): EditText {
            label(title)
            return EditText(this).apply {
                setText(value); inputType = type; minHeight = dp(48)
                importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            }.also { body.addView(it) }
        }
        fun button(title: String, action: () -> Unit): Button = Button(this).apply {
            text = title; minHeight = dp(48); setOnClickListener { action() }; body.addView(this)
        }
        label("语音文字整理", 22f)
        label("录音中逐段显示识别文字，结束后整理全文的断句和语气词。启用后仅将本次转录文字发送至下面的接口，音频仍留在手机。\n整理期间可使用原文；最多等待 4 秒，失败或超时自动使用原文。")
        val enabled = Switch(this).apply { text = "启用云端文字整理"; isChecked = saved.enabled; minHeight = dp(48); body.addView(this) }
        val url = input("Base URL", saved.baseUrl, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
            .apply { hint = "https://你的服务地址/v1" }
        val model = input("模型名", saved.model).apply { hint = "填写服务商提供的模型 ID" }
        val key = input("API Key（接口不需要时可留空）", saved.apiKey,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD).apply { isSaveEnabled = false }
        label("支持 OpenAI 兼容的 Chat Completions 接口。Base URL 后会自动追加 /chat/completions，也可填写完整接口地址。建议使用 HTTPS 和快速的非推理模型；HTTP 仅用于可信局域网。", 14f)
        fun config() = RefinementConfig(enabled.isChecked, url.text.toString().trim(), model.text.toString().trim(), key.text.toString().trim())
        val testResult = TextView(this).apply { setPadding(0, dp(12), 0, dp(8)); body.addView(this) }
        val test = Button(this).apply { text = "发送示例测试"; minHeight = dp(48); body.addView(this) }
        test.setOnClickListener {
            val chosen = config()
            try { chosen.validate() } catch (error: IllegalArgumentException) { testResult.text = error.message; return@setOnClickListener }
            pending?.cancel()
            test.isEnabled = false
            testResult.text = "正在测试，最多等待 4 秒…"
            val example = "我想给这个项目。 嗯，加一个登录功能。"
            pending = tests.start(example, refine = { cancelled -> TextRefinementClient.refine(chosen, example, cancelled) }) { result ->
                main.post {
                    if (isDestroyed || isFinishing) return@post
                    test.isEnabled = true
                    testResult.text = when (result.outcome) {
                        TranscriptRefinement.Outcome.REFINED -> "接口可用\n原文：$example\n结果：${result.text}"
                        TranscriptRefinement.Outcome.TIMED_OUT -> "测试超时。请检查网络，或换用更快的模型。"
                        else -> "测试未通过。请检查地址、模型名、API Key，以及接口是否返回完整的整理文本。"
                    }
                }
            }
        }
        button("保存") {
            runCatching { RefinementSettings.save(this, config()) }
                .onSuccess { pending?.cancel(); Toast.makeText(this, "已保存，下次录音生效", Toast.LENGTH_SHORT).show(); finish() }
                .onFailure { testResult.text = if (it is IllegalArgumentException) it.message ?: "请检查配置" else "保存失败，请重试" }
        }
        button("取消") { pending?.cancel(); finish() }
    }

    override fun onDestroy() { pending?.cancel(); tests.close(); super.onDestroy() }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}
