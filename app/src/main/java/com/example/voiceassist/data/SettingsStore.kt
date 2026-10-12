package com.example.voiceassist.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Independent identities even when two profiles point at the same server. No legacy migration. */
data class ServerProfile(val id: String, val name: String, val url: String, val password: String, val cwd: String = "") {
    fun connection() = ConnectionConfig(url, "pi", password, id)
    override fun toString() = "ServerProfile(redacted)"
}
object SettingsStore {
    private fun prefs(c: Context) = c.getSharedPreferences("voice_profiles", Context.MODE_PRIVATE)
    fun profiles(c: Context): List<ServerProfile> {
        val values = JSONArray(prefs(c).getString("profiles", "[]"))
        return (0 until values.length()).map { i -> values.getJSONObject(i).let {
            ServerProfile(it.getString("id"), it.getString("name"), it.getString("url"), it.getString("password"), it.optString("cwd"))
        } }
    }
    fun active(c: Context): ServerProfile? = profiles(c).firstOrNull { it.id == prefs(c).getString("active", null) }
    fun activeId(c: Context) = active(c)?.id.orEmpty()
    fun cwd(c: Context) = active(c)?.cwd.orEmpty()
    @Synchronized fun save(c: Context, profile: ServerProfile): ServerProfile {
        require(profile.id.isNotBlank() && profile.name.isNotBlank()) { "请输入 Profile 名称" }
        VoicePolicy.origin(profile.url)
        val all = profiles(c).toMutableList(); val index = all.indexOfFirst { it.id == profile.id }
        val previous = all.getOrNull(index)
        val changed = previous != null && previous.connection() != profile.connection()
        require(!changed || DraftStore.load(c,profile.id) == null) { "当前 Profile 有录音草稿，请先恢复并处理，再修改连接" }
        // A changed endpoint/credential is a new security scope, including same-origin browser storage.
        val saved = if(changed) profile.copy(id = newId()) else profile
        if (index < 0) all.add(saved) else all[index] = saved
        val array = JSONArray()
        all.forEach { array.put(JSONObject().put("id",it.id).put("name",it.name).put("url",it.url).put("password",it.password).put("cwd",it.cwd)) }
        val edit = prefs(c).edit().putString("profiles",array.toString())
        if (active(c) == null || (changed && activeId(c) == profile.id)) edit.putString("active", saved.id)
        if(changed) edit.remove("target:${profile.id}")
        check(edit.commit()) { "Profile 保存失败" }
        return saved
    }
    @Synchronized fun activate(c: Context, id: String) {
        require(profiles(c).any { it.id == id }) { "Profile 不存在" }
        check(prefs(c).edit().putString("active",id).commit()) { "切换失败" }
    }
    fun targetCwd(c: Context, profile: ServerProfile): String = prefs(c).getString("target:${profile.id}",null) ?: profile.cwd
    fun rememberTarget(c: Context, cwd: String) { active(c)?.let { prefs(c).edit().putString("target:${it.id}",cwd).apply() } }
    fun newId() = UUID.randomUUID().toString()
    @Synchronized fun delete(c: Context, id: String) {
        val remaining = profiles(c).filterNot { it.id == id }
        val array = JSONArray()
        remaining.forEach { array.put(JSONObject().put("id",it.id).put("name",it.name).put("url",it.url).put("password",it.password).put("cwd",it.cwd)) }
        val edit=prefs(c).edit().putString("profiles",array.toString()).remove("target:$id")
        if(activeId(c) == id) edit.putString("active",remaining.firstOrNull()?.id.orEmpty())
        check(edit.commit()) { "删除失败" }
        DraftStore.load(c,id)?.let { DraftStore.clear(c,it.id,id) }
    }
}
