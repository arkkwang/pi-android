package com.example.voiceassist.net

import com.example.voiceassist.data.VoicePolicy
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Failure before dispatch or an explicit rejection is different from losing the response. */
class CaptureFailure(val outcomeUnknown: Boolean, message: String, cause: Throwable? = null) :
    IllegalArgumentException(message, cause)

/** External voice entry: create a session and submit its first prompt. Never retry a POST. */
object CaptureSender {
    fun send(url: String, password: String, cwd: String, message: String): String {
        val origin: String
        val cookies: List<String>
        val body: ByteArray
        try {
            origin = VoicePolicy.origin(url)
            require(cwd.isNotBlank() && message.isNotBlank()) { "工作目录和内容不能为空" }
            cookies = WebAuthentication.cookies(origin, password)
            body = JSONObject().put("cwd", cwd).put("type", "prompt").put("message", message)
                .toString().toByteArray(Charsets.UTF_8)
        } catch (e: Exception) {
            throw CaptureFailure(false, "连接或登录未完成，本次未提交", e)
        }
        val connection = URL("$origin/api/agent/new").openConnection() as HttpURLConnection
        var dispatched = false
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 8000
            connection.readTimeout = 30000
            connection.requestMethod = "POST"
            connection.doOutput = true
            // Streaming prevents HttpURLConnection from replaying a buffered POST after a lost response.
            connection.setFixedLengthStreamingMode(body.size)
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("Origin", origin)
            if (cookies.isNotEmpty()) connection.setRequestProperty("Cookie", cookies.joinToString("; ") { it.substringBefore(';') })
            connection.outputStream.use {
                dispatched = true
                it.write(body)
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val json = runCatching { JSONObject(stream?.bufferedReader()?.use { it.readText() }.orEmpty()) }.getOrNull()
            if (json?.opt("accepted") == false && json.optString("code") == "prompt_rejected") {
                throw CaptureFailure(false, "服务器明确拒绝本次提交（HTTP $code）")
            }
            if (code !in 200..299) throw CaptureFailure(true, "未取得提交确认（HTTP $code）")
            return parseSessionId(json ?: throw CaptureFailure(true, "服务器响应无法确认发送结果"))
        } catch (e: CaptureFailure) {
            throw e
        } catch (e: Exception) {
            throw CaptureFailure(dispatched, if (dispatched) "发送结果未确认，请先检查会话列表" else "连接失败，本次未提交", e)
        } finally {
            connection.disconnect()
        }
    }

    fun parseSessionId(json: JSONObject): String {
        require(json.opt("success") == true) { "服务端未确认发送" }
        val id = json.opt("sessionId")
        require(id is String && VoicePolicy.validSessionId(id)) { "服务端未返回有效会话 ID" }
        return id
    }
}
