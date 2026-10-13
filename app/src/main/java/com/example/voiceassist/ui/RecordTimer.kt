package com.example.voiceassist.ui

import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.TextView
import com.example.voiceassist.R

/** 录音计时：录音期间每 200ms 刷新已录秒数，停止即隐藏（挂 view.tag 管理生命周期，同 MicPulse）。 */
object RecordTimer {
    private const val KEY = "record_timer"

    fun start(view: TextView) {
        stop(view)
        val base = System.currentTimeMillis()
        val handler = Handler(Looper.getMainLooper())
        val tick = object : Runnable {
            override fun run() {
                view.text = format(view, (System.currentTimeMillis() - base) / 1000)
                handler.postDelayed(this, 200)
            }
        }
        view.text = format(view, 0)
        view.visibility = View.VISIBLE
        handler.post(tick)
        view.tag = KEY to (handler to tick)
    }

    fun stop(view: TextView) {
        val tag = view.tag as? Pair<*, *> ?: return
        val inner = tag.second as? Pair<*, *> ?: return
        val handler = inner.first as? Handler ?: return
        val tick = inner.second as? Runnable ?: return
        handler.removeCallbacks(tick)
        view.tag = null
        view.visibility = View.GONE
    }

    private fun format(view: TextView, seconds: Long) = view.context.getString(R.string.record_seconds, seconds)
}
