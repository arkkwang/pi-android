package com.example.voiceassist.data

/** Only connection changes invalidate a warm WebView; cwd, vocabulary and drafts do not. */
data class ConnectionConfig(val url: String, val user: String, val password: String, val profileId: String = "") {
    // Prevent accidental credential/host disclosure if a future caller logs this value.
    override fun toString(): String = "ConnectionConfig(redacted)"
}

/** A handoff is delivered once a trusted page has its bridge listener. Reload does not discard it. */
class DraftHandoff {
    private var pending = false
    fun request() { pending = true }
    fun shouldDeliver(resumed: Boolean, bridgeReady: Boolean): Boolean = pending && resumed && bridgeReady
    fun delivered() { pending = false }
}
