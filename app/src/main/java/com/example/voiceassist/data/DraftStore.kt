package com.example.voiceassist.data

import android.content.Context
import org.json.JSONObject
import java.util.UUID

// 恢复记录不携带发送授权：恢复只填文字；外部入口的一次性提交由当次捕获操作授权，不从落盘记录重放。
enum class DraftDelivery { UNSENT, UNCONFIRMED }

data class Draft(val id: String, val text: String, val cwd: String, val sessionId: String?, val mode: String,
                 val delivery: DraftDelivery = DraftDelivery.UNSENT) {
    fun json() = JSONObject().put("id", id).put("text", text).put("cwd", cwd).put("mode", mode).apply {
        sessionId?.let { put("sessionId", it) }
        if (delivery == DraftDelivery.UNCONFIRMED) put("delivery", "unconfirmed")
    }
    companion object {
        fun field(j: JSONObject, key: String, max: Int, empty: Boolean = false): String {
            val s = j.get(key)
            require(s is String && s.length <= max && (empty || s.isNotBlank()) && !s.contains('\u0000')) { "$key 无效" }
            return s
        }
        fun parse(j: JSONObject): Draft = Draft(field(j,"id",128), field(j,"text",100000,true), field(j,"cwd",4096,true),
            if (j.has("sessionId") && !j.isNull("sessionId")) field(j,"sessionId",1024) else null,
            VoicePolicy.mode(field(j,"mode",16)),
            when (j.optString("delivery", "unsent")) {
                "unsent" -> DraftDelivery.UNSENT
                "unconfirmed" -> DraftDelivery.UNCONFIRMED
                else -> error("草稿发送状态无效")
            })
        fun capture(text: String, cwd: String, sessionId: String?, mode: String) = Draft(UUID.randomUUID().toString(), text, cwd, sessionId, mode)
    }
}
object DraftStore {
    private fun key(profileId: String): String { require(profileId.isNotBlank()) { "请先创建 Profile" }; return "draft:$profileId" }
    private fun prefs(c: Context) = c.getSharedPreferences("voice_profile_drafts", Context.MODE_PRIVATE)
    @Synchronized fun load(c: Context, profileId: String = SettingsStore.activeId(c)): Draft? = if (profileId.isBlank()) null else prefs(c).getString(key(profileId),null)?.let { Draft.parse(JSONObject(it)) }
    @Synchronized fun save(c: Context, draft: Draft, profileId: String = SettingsStore.activeId(c)) {
        Draft.parse(draft.json()) // apply the same bounded schema to native and web writes
        check(prefs(c).edit().putString(key(profileId), draft.json().toString()).commit()) { "草稿保存失败" }
    }
    @Synchronized fun clear(c: Context, id: String, profileId: String = SettingsStore.activeId(c)): Boolean {
        if (load(c,profileId)?.id != id) return false // Late acknowledgments cannot clear a newer recording.
        check(prefs(c).edit().remove(key(profileId)).commit()) { "草稿删除失败" }
        return true
    }
    @Synchronized fun saveIfEmpty(c: Context, draft: Draft, profileId: String) {
        check(load(c, profileId) == null) { "请先从侧栏处理上一条录音；本次文字可复制保存" }
        save(c, draft, profileId)
    }
    /** Late network results must not recreate a deleted draft or overwrite a newer capture. */
    @Synchronized fun markDelivery(c: Context, id: String, delivery: DraftDelivery, profileId: String): Boolean {
        val draft = load(c, profileId)?.takeIf { it.id == id } ?: return false
        save(c, draft.copy(delivery = delivery), profileId)
        return true
    }
    @Synchronized fun completeCapture(c: Context, text: String, cwd: String, sessionId: String?, profileId: String = SettingsStore.activeId(c)) {
        saveIfEmpty(c, Draft.capture(text,cwd,sessionId,"replace"),profileId)
    }
}
