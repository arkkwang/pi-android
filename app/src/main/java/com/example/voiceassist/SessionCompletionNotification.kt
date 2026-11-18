package com.example.voiceassist

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import com.example.voiceassist.data.VoicePolicy

/** Local notification only; no push subscription or background service. */
object SessionCompletionNotification {
    private const val CHANNEL = "session-complete"

    fun show(context: Context, profileId: String, sessionId: String) {
        if (!VoicePolicy.validSessionId(sessionId)) return
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "对话完成", NotificationManager.IMPORTANCE_DEFAULT))
        val target = Uri.Builder().scheme("piandroid").authority(CHANNEL)
            .appendPath(profileId).appendPath(sessionId).build()
        val open = Intent(context, MainActivity::class.java)
            .setData(target) // PendingIntent identity does not include extras.
            .putExtra(MainActivity.EXTRA_TARGET_SESSION, sessionId)
            .putExtra(MainActivity.EXTRA_TARGET_PROFILE, profileId)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pending = PendingIntent.getActivity(context, 0, open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        manager.notify(target.toString(), 0, Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle("Pi 对话已完成")
            .setContentText("点击返回会话")
            .setContentIntent(pending)
            .setAutoCancel(true)
            .build())
    }
}
