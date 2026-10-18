package com.example.voiceassist.ime

import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import com.example.voiceassist.ACTION_PTT_DOWN
import com.example.voiceassist.ACTION_PTT_UP
import com.example.voiceassist.R
import com.example.voiceassist.asr.AsrEngine
import com.example.voiceassist.ui.MicPulse
import com.example.voiceassist.ui.showTranscript
import android.text.method.ScrollingMovementMethod
import com.example.voiceassist.recording.RecordingController

/**
 * 语音输入法：无键盘，只有一条语音输入栏（麦克风圆球 + 实时文本）。
 *
 * - 识别中实时显示部分结果，停止后把最终文本直接 commit 进当前焦点输入框
 * - 侧键 PTT：按住说话、松开出字（本服务在显示时优先于助手会话接管侧键）
 * - 没有焦点输入框时兜底复制到剪贴板并提示
 *
 * 用户需在系统设置里启用并切换到本输入法（可用 adb: ime enable / ime set）。
 */
class VoiceInputService : InputMethodService() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var statusText: TextView? = null
    private var partialText: TextView? = null
    private var orb: View? = null
    private var progress: View? = null
    private var useOriginal: View? = null
    private var recorder: RecordingController? = null
    private var recording = false
    private var preparing = false
    private var transcribing = false
    private val engine by lazy { AsrEngine.get(applicationContext) }

    override fun onCreate() {
        super.onCreate()
        // 预热：输入法被系统创建时即后台加载模型
        engine.ensureRecognizer({}, {})
        val filter = IntentFilter().apply {
            addAction(ACTION_PTT_DOWN)
            addAction(ACTION_PTT_UP)
        }
        val flag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
            Context.RECEIVER_EXPORTED else 0
        registerReceiver(pttReceiver, filter, flag)
    }

    override fun onDestroy() {
        recorder?.cancel()
        runCatching { unregisterReceiver(pttReceiver) }
        super.onDestroy()
    }

    override fun onCreateInputView(): View {
        val view = LayoutInflater.from(this).inflate(R.layout.ime_bar, null)
        statusText = view.findViewById(R.id.ime_status)
        partialText = view.findViewById<TextView>(R.id.ime_text).apply { movementMethod = ScrollingMovementMethod() }
        progress = view.findViewById(R.id.ime_processing_progress)
        useOriginal = view.findViewById<View>(R.id.ime_use_original).also {
            it.setOnClickListener { recorder?.useOriginal() }
        }
        orb = view.findViewById<FrameLayout>(R.id.ime_orb).also {
            it.setOnClickListener { if (recording || preparing || transcribing) stopAndCommit() else startVoice() }
        }
        return view
    }

    override fun onStartInputView(info: android.view.inputmethod.EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        imeInputViewShown = true
        statusText?.setText(R.string.ime_idle)
        setIdleOrb()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        imeInputViewShown = false
        // 输入框失去焦点时若还在录音，静默收尾
        recorder?.cancel(); recording = false; preparing = false; transcribing = false
        progress?.visibility = View.GONE
        useOriginal?.visibility = View.GONE
    }

    private fun setIdleOrb() {
        orb?.apply {
            setBackgroundResource(R.drawable.mic_orb)
            MicPulse.stop(this)
        }
    }

    private fun setListeningOrb() {
        orb?.apply {
            setBackgroundResource(R.drawable.mic_orb_listening)
            MicPulse.start(this)
        }
    }

    private fun startVoice() {
        if (recording || preparing || transcribing) return
        partialText?.text = ""
        preparing = true
        recorder = RecordingController(this, { text, listening ->
            statusText?.text = text
            recording = listening
            preparing = text == RecordingController.PREPARING
            val refining = text == RecordingController.REFINING
            transcribing = text == RecordingController.TRANSCRIBING || refining
            progress?.visibility = if (transcribing) View.VISIBLE else View.GONE
            useOriginal?.visibility = if (refining) View.VISIBLE else View.GONE
            if (listening) setListeningOrb() else setIdleOrb()
        }, { partialText?.showTranscript(it) }, { text ->
            transcribing = false
            progress?.visibility = View.GONE
            useOriginal?.visibility = View.GONE
            deliver(text)
        })
        recorder?.start()
    }

    private fun stopAndCommit() { recorder?.done() }

    /** 文本直达焦点输入框；没有输入框就复制到剪贴板兜底。 */
    private fun deliver(text: String) {
        // RecordingController already performed lexicon correction and optional refinement once.
        when {
            text.isEmpty() -> statusText?.setText(R.string.no_speech)
            else -> {
                val ic = currentInputConnection
                if (ic != null) {
                    ic.commitText(text, 1)
                    statusText?.setText(R.string.ime_done)
                } else {
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("voice", text))
                    statusText?.setText(R.string.ime_copied)
                }
            }
        }
    }

    private val pttReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!imeInputViewShown) return // 无输入框时让给助手会话
            when (intent.action) {
                ACTION_PTT_DOWN -> startVoice()
                ACTION_PTT_UP -> if (recording || preparing) stopAndCommit()
            }
        }
    }

    companion object {
        /** 是否正在显示（有焦点输入框）。AssistantService 用来决定侧键让给谁。 */
        @JvmStatic
        var imeInputViewShown = false
    }
}
