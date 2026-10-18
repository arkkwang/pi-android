package com.example.voiceassist

import com.example.voiceassist.data.VoicePolicy

/** Navigation is one-shot, waits for authentication, and belongs to its original profile. */
internal class SessionNavigation {
    var pendingSession: String? = null
        private set
    private var profileId = ""
    var authenticated = false
        private set

    fun request(value: String?, profile: String = "") {
        if (value != null && VoicePolicy.validSessionId(value)) {
            pendingSession = value
            profileId = profile
        }
    }

    fun beginAuthentication() { authenticated = false }
    fun authenticationSucceeded() { authenticated = true }

    fun takeReadySession(activeProfile: String = ""): String? {
        if (!authenticated) return null
        val target = pendingSession
        pendingSession = null
        return target.takeIf { profileId == activeProfile }
    }
}
