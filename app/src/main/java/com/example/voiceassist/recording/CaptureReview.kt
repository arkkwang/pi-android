package com.example.voiceassist.recording

/** Recognition only prepares a result; an explicit choice consumes it once. */
class CaptureReview {
    enum class Action { SEND, FILL }
    private var closed = false
    var text: String? = null
        private set

    fun complete(value: String) {
        if (!closed && text == null && value.isNotBlank()) text = value
    }
    fun choose(): String? {
        if (closed) return null
        val value = text ?: return null
        closed = true
        text = null
        return value
    }
    fun cancel() { closed = true; text = null }
}
