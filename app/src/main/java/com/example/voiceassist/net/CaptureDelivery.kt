package com.example.voiceassist.net

import android.content.Context
import com.example.voiceassist.data.ServerProfile
import com.example.voiceassist.data.SettingsStore
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** One in-flight external submission. Results are reported once; nothing is saved or retried. */
internal class CaptureDelivery(
    private val submit: (ServerProfile, String, String) -> String = { profile, cwd, text ->
        CaptureSender.send(profile.url, profile.password, cwd, text)
    }
) {
    class Attempt(val profile: ServerProfile, val text: String, val cwd: String) {
        internal val claimed = AtomicBoolean(false)
    }
    sealed class Result {
        data class Sent(val sessionId: String) : Result()
        data class Failed(val unknown: Boolean, val message: String) : Result()
    }
    private val active = AtomicReference<Attempt?>()
    val isSending: Boolean get() = active.get() != null
    fun isSending(profileId: String) = active.get()?.profile?.id == profileId

    fun prepare(profile: ServerProfile, text: String, cwd: String): Attempt {
        require(cwd.isNotBlank()) { "未设置工作目录，本次未发送" }
        require(text.isNotBlank()) { "没有识别到文字，本次未发送" }
        val attempt = Attempt(profile, text, cwd)
        check(active.compareAndSet(null, attempt)) { "上一条仍在提交，请稍后再录音" }
        return attempt
    }

    /** Closing the recording card does not undo a dispatched request. */
    fun deliver(context: Context, attempt: Attempt): Result {
        check(active.get() === attempt && attempt.claimed.compareAndSet(false, true)) { "提交已处理" }
        var dispatched = false
        try {
            check(SettingsStore.profiles(context).any { it.connection() == attempt.profile.connection() }) {
                "原 Profile 已删除或连接已修改，本次未提交"
            }
            dispatched = true
            return Result.Sent(submit(attempt.profile, attempt.cwd, attempt.text))
        } catch (e: Exception) {
            val unknown = if (e is CaptureFailure) e.outcomeUnknown else dispatched
            return Result.Failed(unknown, if (unknown)
                "发送结果未确认，请检查「${attempt.profile.name}」的会话列表，不会自动重发"
                else "本次未提交：${e.message ?: "发送失败"}")
        } finally {
            active.compareAndSet(attempt, null)
        }
    }

    companion object { val shared = CaptureDelivery() }
}
