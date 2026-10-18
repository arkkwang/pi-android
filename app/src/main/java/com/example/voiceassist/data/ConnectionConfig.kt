package com.example.voiceassist.data

/** Only connection changes invalidate a warm WebView; cwd and vocabulary do not. */
data class ConnectionConfig(val url: String, val user: String, val password: String, val profileId: String = "") {
    // Prevent accidental credential/host disclosure if a future caller logs this value.
    override fun toString(): String = "ConnectionConfig(redacted)"
}
