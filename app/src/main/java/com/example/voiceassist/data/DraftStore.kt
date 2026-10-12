package com.example.voiceassist.data

import android.content.Context
import org.json.JSONObject
import java.util.UUID

data class Draft(val id: String, val text: String, val cwd: String, val sessionId: String?, val mode: String, val autoSend: Boolean = false) {
    fun json() = JSONObject().put("id", id).put("text", text).put("cwd", cwd).put("mode", mode).put("autoSend",autoSend).apply {
        sessionId?.let { put("sessionId", it) }
    }
    fun asWebEdit(): Draft = copy(autoSend = false)
    companion object {
        fun field(j: JSONObject, key: String, max: Int, empty: Boolean = false): String {
            val s = j.get(key)
            require(s is String && s.length <= max && (empty || s.isNotBlank()) && !s.contains('\u0000')) { "$key 无效" }
            return s
        }
        fun storedAutoSend(value: Any?): Boolean {
            require(value == null || value is Boolean) { "autoSend 无效" }
            return value == true
        }
        fun parse(j: JSONObject): Draft = parseFields(j, fromWeb = false)
        fun parseWeb(j: JSONObject): Draft = parseFields(j, fromWeb = true).asWebEdit()
        private fun parseFields(j: JSONObject, fromWeb: Boolean) = Draft(field(j,"id",128), field(j,"text",100000,true), field(j,"cwd",4096,true),
            if (j.has("sessionId") && !j.isNull("sessionId")) field(j,"sessionId",1024) else null,
            VoicePolicy.mode(field(j,"mode",16)),
            // Web input is never an authority, even if it supplies true or a malformed value.
            if (fromWeb) false else storedAutoSend(if (j.isNull("autoSend")) null else j.opt("autoSend")))
        fun capture(text: String, cwd: String, sessionId: String?, mode: String) = Draft(UUID.randomUUID().toString(), text, cwd, sessionId, mode)
        fun externalCapture(text: String, cwd: String): Draft = capture(text,cwd,null,"replace").copy(autoSend = true)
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
    @Synchronized fun completeCapture(c: Context, text: String, cwd: String, sessionId: String?, profileId: String = SettingsStore.activeId(c)) {
        // Each completed recording is independent. Prior delivery state is never an entry gate.
        save(c, Draft.capture(text,cwd,sessionId,"replace"),profileId)
    }
}
