package com.example.voiceassist.asr

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import com.example.voiceassist.R
import com.example.voiceassist.SettingsActivity
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

class ModelDownloadService : Service() {
    data class Status(val active: Boolean = false, val bytes: Long = 0, val message: String = "", val stopping: Boolean = false)
    private val main = Handler(Looper.getMainLooper())
    private var installer: ModelInstaller? = null
    private var stopped = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "语音模型下载", NotificationManager.IMPORTANCE_LOW)
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == CANCEL) { cancelDownload(); return START_NOT_STICKY }
        startForeground(NOTIFICATION_ID, notification(Status(active = true, message = "正在准备下载")))
        if (installer != null) return START_NOT_STICKY
        // A destroyed service may still be closing its network stream. Do not start a second writer.
        if (!busy.compareAndSet(false, true)) { stopSelf(); return START_NOT_STICKY }
        val store = store(this)
        val job = ModelInstaller(store)
        installer = job
        status = Status(active = true, message = "正在连接下载服务")
        thread(name = "model-download") {
            var lastUpdate = 0L
            var lastVerifying = false
            var result = "下载未完成，请重新下载"
            try {
                job.install { bytes, verifying ->
                    val now = System.nanoTime()
                    if (now - lastUpdate > 500_000_000L || verifying != lastVerifying || bytes == store.totalBytes) {
                        lastUpdate = now; lastVerifying = verifying
                        val next = Status(true, bytes, if (verifying) "正在校验模型文件" else "正在下载")
                        main.post {
                            if (!stopped && !status.stopping) {
                                status = next
                                getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(next))
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                val detail = when (e) {
                    is ModelDownloadException, is IllegalStateException -> e.message
                    else -> "请检查网络和存储空间后重新下载"
                }
                result = if (status.stopping) "下载已取消，可重新下载" else "下载失败：$detail"
            } finally {
                val message = result
                main.post {
                    status = Status(bytes = if (store.isReady()) store.totalBytes else 0, message = if (store.isReady()) "下载完成，可离线识别" else message)
                    installer = null
                    busy.set(false)
                    if (!stopped) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() }
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun cancelDownload() {
        if (installer == null) { stopSelf(); return }
        status = status.copy(stopping = true, message = "正在取消下载")
        // disconnect can block on some platform implementations; keep it off the main thread.
        val job = installer
        thread(name = "cancel-model-download") { job?.cancel() }
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        cancelDownload()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        stopped = true
        if (installer != null) cancelDownload()
        super.onDestroy()
    }

    private fun notification(state: Status): Notification {
        // Open a model-only screen so a notification cannot bypass connection-switch restrictions.
        val open = PendingIntent.getActivity(this, 41,
            Intent(this, SettingsActivity::class.java).putExtra("modelOnly", true),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val cancel = PendingIntent.getService(this, 42, Intent(this, ModelDownloadService::class.java).setAction(CANCEL),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle("语音模型 · Qwen3-ASR")
            .setContentText(state.message)
            .setContentIntent(open)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setProgress(100, (state.bytes * 100 / ModelCatalog.totalBytes).toInt(), state.message.contains("校验"))
            .addAction(Notification.Action.Builder(null, "取消下载", cancel).build())
            .build()
    }

    companion object {
        private const val CHANNEL = "model-download"
        private const val NOTIFICATION_ID = 41
        private const val CANCEL = "com.example.voiceassist.CANCEL_MODEL_DOWNLOAD"
        private val busy = AtomicBoolean(false)
        @Volatile var status = Status()
            private set

        fun store(context: Context) = ModelStore(File(context.noBackupFilesDir, "models"))
        fun start(context: Context) {
            context.startForegroundService(Intent(context, ModelDownloadService::class.java))
        }
        fun cancel(context: Context) {
            context.startService(Intent(context, ModelDownloadService::class.java).setAction(CANCEL))
        }
    }
}
