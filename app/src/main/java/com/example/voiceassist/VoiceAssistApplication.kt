package com.example.voiceassist

import android.app.Application

class VoiceAssistApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        // Retire recordings persisted by older versions; no capture data is stored now.
        deleteSharedPreferences("voice_profile_drafts")
    }
}
