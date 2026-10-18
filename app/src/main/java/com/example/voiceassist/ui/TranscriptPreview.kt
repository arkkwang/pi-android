package com.example.voiceassist.ui

import android.widget.TextView
import android.view.ViewTreeObserver

/** Follow newly decoded segments unless the user has scrolled up to read earlier text. */
fun TextView.showTranscript(value: String) {
    val oldBottom = ((layout?.height ?: 0) - height + compoundPaddingTop + compoundPaddingBottom).coerceAtLeast(0)
    val follow = scrollY >= oldBottom - lineHeight
    text = value
    if (follow) {
        val observer = viewTreeObserver
        observer.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                // Attaching the view can replace/merge its observer; remove from the current one.
                viewTreeObserver.removeOnPreDrawListener(this)
                val bottom = ((layout?.height ?: 0) - height + compoundPaddingTop + compoundPaddingBottom).coerceAtLeast(0)
                scrollTo(0, bottom)
                return true
            }
        })
    }
}
