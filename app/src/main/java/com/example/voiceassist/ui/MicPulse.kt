package com.example.voiceassist.ui

import android.animation.ValueAnimator
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.view.View

/** 麦克风圆球录音脉动动画（挂到 view.tag 上管理生命周期）。 */
object MicPulse {
    private const val KEY = "mic_pulse_animator"

    fun start(v: View) {
        stop(v)
        if (!ValueAnimator.areAnimatorsEnabled()) return
        val sx = PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.12f)
        val sy = PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.12f)
        ObjectAnimator.ofPropertyValuesHolder(v, sx, sy).apply {
            duration = 550
            repeatCount = ObjectAnimator.INFINITE
            repeatMode = ObjectAnimator.REVERSE
            v.tag = KEY to this
            start()
        }
    }

    fun stop(v: View) {
        (v.tag as? Pair<*, *>?)?.let { pair ->
            (pair.second as? ObjectAnimator)?.cancel()
        }
        v.tag = null
        v.scaleX = 1f
        v.scaleY = 1f
    }
}
