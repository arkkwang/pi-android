package com.example.voiceassist.ui

import android.content.Context
import android.annotation.SuppressLint
import android.text.method.ScrollingMovementMethod
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.ImageButton
import android.widget.TextView
import com.example.voiceassist.R
import com.example.voiceassist.recording.CaptureReview
import com.example.voiceassist.recording.RecordingController

/** Shared capture/review UI for in-app recording, assistant and external shortcut. */
class RecordingPanel(private val context: Context, view: View, private val close: () -> Unit,
                     private val chosen: (String, CaptureReview.Action) -> Unit) {
    private val status = view.findViewById<TextView>(R.id.status_text)
    private val hint = view.findViewById<TextView>(R.id.capture_hint)
    private val target = view.findViewById<TextView>(R.id.capture_target)
    private val result = view.findViewById<TextView>(R.id.result_text).apply { movementMethod = ScrollingMovementMethod() }
    private val end = view.findViewById<Button>(R.id.done_button)
    private val cancel = view.findViewById<ImageButton>(R.id.close_button)
    private val send = view.findViewById<Button>(R.id.send_button)
    private val fill = view.findViewById<Button>(R.id.fill_button)
    private val original = view.findViewById<Button>(R.id.use_original_button)
    private val reviewActions = view.findViewById<View>(R.id.capture_review_actions)
    private val progress = view.findViewById<View>(R.id.processing_progress)
    private val orb = view.findViewById<View>(R.id.recording_orb)
    private val timer = view.findViewById<TextView>(R.id.time_text)
    private var review = CaptureReview()
    private var recorder: RecordingController? = null

    init {
        allowTranscriptScrolling()
        cancel.setOnClickListener { hide(); close() }
        end.setOnClickListener { end() }
        original.setOnClickListener { recorder?.useOriginal() }
        send.setOnClickListener { choose(CaptureReview.Action.SEND) }
        fill.setOnClickListener { choose(CaptureReview.Action.FILL) }
    }
    // The text keeps its own scroll range; the card can also scroll on short screens / large fonts.
    // This listener only coordinates interception and leaves gestures and accessibility to TextView.
    @SuppressLint("ClickableViewAccessibility")
    private fun allowTranscriptScrolling() {
        var previousY = 0f
        result.setOnTouchListener { view, event ->
            val keepGesture = when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> view.canScrollVertically(-1) || view.canScrollVertically(1)
                MotionEvent.ACTION_MOVE -> view.canScrollVertically(if (event.y < previousY) 1 else -1)
                else -> false
            }
            view.parent.requestDisallowInterceptTouchEvent(keepGesture)
            previousY = event.y
            false
        }
    }
    fun start(destination: String) {
        hide()
        review = CaptureReview()
        target.text = destination
        target.visibility = if (destination.isBlank()) View.GONE else View.VISIBLE
        recorder = RecordingController(context, ::showStatus, { result.showTranscript(it) }, ::showResult)
        recorder?.start()
    }
    /** Show only actions that make sense for this stage, including during async callbacks. */
    internal fun showStatus(text: String, listening: Boolean) {
        hideActions()
        result.visibility = View.VISIBLE
        pulse(listening)
        when {
            listening -> {
                status.text = "听写中"
                showHint("停顿 2 秒自动结束")
                cancel.contentDescription = "关闭"
                end.visibility = View.VISIBLE
                end.isEnabled = true
            }
            text == RecordingController.PREPARING -> {
                status.text = "准备中"
                showHint("")
                cancel.contentDescription = "关闭"
                progress.visibility = View.VISIBLE
            }
            text == RecordingController.TRANSCRIBING -> {
                status.text = "识别中"
                showHint("")
                result.hint = null
                cancel.contentDescription = "关闭"
                progress.visibility = View.VISIBLE
            }
            text == RecordingController.REFINING -> {
                status.text = "整理中"
                showHint("")
                cancel.contentDescription = "关闭"
                original.visibility = View.VISIBLE
                progress.visibility = View.VISIBLE
            }
            else -> showMessage(text)
        }
    }
    internal fun showResult(text: String) {
        review.complete(text)
        if (review.text == null) return
        hideActions()
        result.showTranscript(text)
        result.visibility = View.VISIBLE
        status.text = "识别完成"
        showHint("填入后可修改")
        cancel.contentDescription = "关闭"
        reviewActions.visibility = View.VISIBLE
        send.isEnabled = true
        fill.isEnabled = true
        pulse(false)
    }
    fun end() { recorder?.done() }
    private fun choose(action: CaptureReview.Action) {
        val text = review.choose() ?: return
        hideActions()
        chosen(text, action)
    }
    fun showMessage(message: String, busy: Boolean = false) {
        hideActions()
        status.text = if (busy) "发送中" else "提示"
        showHint(message)
        result.visibility = if (result.text.isBlank()) View.GONE else View.VISIBLE
        progress.visibility = if (busy) View.VISIBLE else View.GONE
        cancel.contentDescription = "关闭"
        pulse(false)
    }
    fun hide() {
        review.cancel(); recorder?.cancel(); recorder = null
        result.text = ""; result.hint = "说出你想说的…"; target.text = ""; target.visibility = View.GONE
        cancel.contentDescription = "关闭"
        hideActions()
        pulse(false)
    }
    private fun showHint(text: String) {
        hint.text = text
        hint.visibility = if (text.isBlank()) View.GONE else View.VISIBLE
    }
    private fun hideActions() {
        end.isEnabled = false; send.isEnabled = false; fill.isEnabled = false
        end.visibility = View.GONE; reviewActions.visibility = View.GONE
        original.visibility = View.GONE; progress.visibility = View.GONE
    }
    private fun pulse(listening: Boolean) {
        orb.setBackgroundResource(if (listening) R.drawable.mic_orb_listening else R.drawable.mic_orb)
        if (listening) { MicPulse.start(orb); RecordTimer.start(timer) }
        else { MicPulse.stop(orb); RecordTimer.stop(timer) }
    }
}
