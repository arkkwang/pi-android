package com.example.voiceassist.data

/** Only connection changes invalidate a warm WebView; cwd, vocabulary and drafts do not. */
data class ConnectionConfig(val url: String, val user: String, val password: String, val profileId: String = "") {
    // Prevent accidental credential/host disclosure if a future caller logs this value.
    override fun toString(): String = "ConnectionConfig(redacted)"
}

/** A handoff is delivered once a trusted page has its bridge listener. Reload does not discard it. */
class DraftHandoff {
    private var pending = false
    private var profileId = ""
    fun request(profile: String = "") { pending = true; profileId = profile }
    fun shouldDeliver(resumed: Boolean, bridgeReady: Boolean, activeProfile: String = ""): Boolean =
        pending && resumed && bridgeReady && profileId == activeProfile
    fun delivered() { pending = false }
}
