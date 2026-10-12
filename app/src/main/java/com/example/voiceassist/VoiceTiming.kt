package com.example.voiceassist

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.SystemClock
import android.util.Log

/** Debug-only timings: never log URLs, credentials, draft IDs or transcript contents. */
object VoiceTiming {
    @Volatile private var enabled = false
    fun configure(context: Context) { enabled = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0 }
    fun now(): Long = SystemClock.elapsedRealtime()
    fun mark(event: String, started: Long? = null) {
        if (enabled) Log.d("VoiceLifecycle", "t=${now()} $event" + (started?.let { " durationMs=${now() - it}" } ?: ""))
    }
}
