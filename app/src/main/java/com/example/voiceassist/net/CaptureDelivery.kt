package com.example.voiceassist.net

import android.content.Context
import com.example.voiceassist.data.*
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** Owns the local recovery record independently of the assistant card's lifetime. No queue or retry. */
internal class CaptureDelivery(
    private val submit: (ServerProfile, Draft) -> String = { profile, draft ->
        CaptureSender.send(profile.url, profile.password, draft.cwd, draft.text)
    }
) {
    class Attempt(val profile: ServerProfile, val draft: Draft) {
        internal val claimed = AtomicBoolean(false)
    }
    sealed class Result {
        data class Sent(val sessionId: String, val localDraftCleared: Boolean) : Result()
        data class Retained(val unknown: Boolean, val message: String) : Result()
    }
    private val active = AtomicReference<Attempt?>()
    val isSending: Boolean get() = active.get() != null
    fun isSending(profileId: String) = active.get()?.profile?.id == profileId

    /** Called on main before dispatch; a failed local save must never be followed by a POST. */
    fun prepare(context: Context, profile: ServerProfile, text: String, cwd: String): Attempt {
        require(cwd.isNotBlank()) { "请先选择工作目录" }
        val attempt = Attempt(profile, Draft.capture(text, cwd, null, "replace"))
        check(active.compareAndSet(null, attempt)) { "上一条仍在提交，请稍后再录音" }
        try {
            check(ownerExists(context, profile)) { "原 Profile 已删除或连接已修改，请复制文字保存" }
            DraftStore.saveIfEmpty(context, attempt.draft, profile.id)
            return attempt
        } catch (e: Exception) {
            active.compareAndSet(attempt, null)
            throw e
        }
    }

    /** Worker thread. Persist uncertainty before the POST, then conditionally settle only this draft. */
    fun deliver(context: Context, attempt: Attempt): Result {
        check(active.get() === attempt && attempt.claimed.compareAndSet(false, true)) { "提交已处理" }
        val profile = attempt.profile
        val draft = attempt.draft
        var dispatched = false
        try {
            check(ownerExists(context, profile)) { "原 Profile 已删除或连接已修改，本次未提交" }
            check(DraftStore.markDelivery(context, draft.id, DraftDelivery.UNCONFIRMED, profile.id)) { "录音记录已移除，本次未提交" }
            dispatched = true
            val sessionId = submit(profile, draft)
            val cleared = runCatching {
                DraftStore.clear(context, draft.id, profile.id)
                DraftStore.load(context, profile.id)?.id != draft.id
            }.getOrDefault(false)
            return Result.Sent(sessionId, cleared)
        } catch (e: Exception) {
            val unknown = if (e is CaptureFailure) e.outcomeUnknown else dispatched
            if (!unknown) runCatching { DraftStore.markDelivery(context, draft.id, DraftDelivery.UNSENT, profile.id) }
            val retained = runCatching { DraftStore.load(context, profile.id)?.id == draft.id }.getOrDefault(false)
            val recovery = if (retained) "文字已保留，可从原 Profile 侧栏恢复" else "本地录音记录已删除或无法读取"
            return Result.Retained(unknown, if (unknown) "发送结果未确认，请先检查会话列表；$recovery，不会自动重发"
                else "本次未提交；$recovery")
        } finally {
            active.compareAndSet(attempt, null)
        }
    }

    private fun ownerExists(context: Context, profile: ServerProfile) =
        SettingsStore.profiles(context).any { it.connection() == profile.connection() }

    companion object { val shared = CaptureDelivery() }
}
