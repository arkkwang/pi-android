package com.example.voiceassist.net

import com.example.voiceassist.data.VoicePolicy
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class DirectoryEntry(val name: String, val path: String)
data class DirectoryPage(val path: String, val parent: String?, val entries: List<DirectoryEntry>)

/** Read-only Pi Web 0.11.1 API. Cookies stay in this client, never in the WebView jar. */
class ServerDirectories(url: String, private val password: String) {
    private val origin = VoicePolicy.origin(url)
    private var cookies: List<String>? = null
    private fun get(path: String): JSONObject {
        val session = cookies ?: WebAuthentication.cookies(origin,password).also { cookies = it }
        val connection = URL(origin + path).openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 8000; connection.readTimeout = 8000
            connection.setRequestProperty("Accept","application/json")
            if (session.isNotEmpty()) connection.setRequestProperty("Cookie",session.joinToString("; ") { it.substringBefore(';') })
            require(connection.responseCode in 200..299) { "目录读取失败（HTTP ${connection.responseCode}），可重试或粘贴路径" }
            return JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
        } finally { connection.disconnect() }
    }
    fun browse(path: String? = null): DirectoryPage = parsePage(get("/api/cwd/browse" + (path?.let { "?path=" + URLEncoder.encode(it,"UTF-8") } ?: "")))
    fun recent(): List<String> = parseRecent(get("/api/sessions?summary=1"))
    companion object {
        fun parseRecent(json: JSONObject): List<String> {
            val sessions = json.getJSONArray("sessions")
            return (0 until sessions.length()).mapNotNull { i ->
                (sessions.getJSONObject(i).opt("cwd") as? String)?.takeIf { it.isNotBlank() }
            }.distinct()
        }
        fun parsePage(json: JSONObject): DirectoryPage {
            fun entries(key: String): List<DirectoryEntry> {
                val array = json.optJSONArray(key) ?: return emptyList()
                return (0 until array.length()).map { i -> array.getJSONObject(i).let { DirectoryEntry(it.getString("name"),it.getString("path")) } }
            }
            return DirectoryPage(json.getString("path"),json.opt("parentPath") as? String,entries("drives") + entries("directories"))
        }
    }
}
