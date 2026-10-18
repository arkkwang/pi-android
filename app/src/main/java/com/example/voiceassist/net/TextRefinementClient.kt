package com.example.voiceassist.net

import com.example.voiceassist.data.RefinementConfig
import com.example.voiceassist.recording.TranscriptEditPolicy
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CancellationException

/** OpenAI-compatible Chat Completions. Text only, one request, no redirects or implicit POST replay. */
object TextRefinementClient {
    fun refine(config: RefinementConfig, original: String, cancelled: () -> Boolean): String {
        config.validate()
        require(original.isNotBlank() && original.length <= 20_000) { "本次文字过长，使用原文" }
        fun checkActive() { if (cancelled()) throw CancellationException() }
        checkActive()
        val messages = JSONArray().put(JSONObject().put("role", "system").put("content", TranscriptEditPolicy.INSTRUCTION))
            .put(JSONObject().put("role", "user").put("content", original))
        val payload = JSONObject().put("model", config.model.trim()).put("messages", messages)
            .put("stream", false).toString().toByteArray(Charsets.UTF_8)
        val connection = URL(config.endpoint()).openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 3000
            connection.readTimeout = 4000
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.setFixedLengthStreamingMode(payload.size)
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.setRequestProperty("Accept", "application/json")
            if (config.apiKey.isNotBlank()) connection.setRequestProperty("Authorization", "Bearer ${config.apiKey.trim()}")
            checkActive()
            connection.outputStream.use { checkActive(); it.write(payload) }
            val code = connection.responseCode
            checkActive()
            check(code in 200..299) { "整理接口返回 HTTP $code，请检查地址、模型名和 API Key" }
            val response = connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                val body = StringBuilder()
                val buffer = CharArray(2048)
                while (true) {
                    checkActive()
                    val count = reader.read(buffer)
                    if (count < 0) break
                    check(body.length + count <= 128_000) { "整理接口响应过长" }
                    body.append(buffer, 0, count)
                }
                body.toString()
            }
            checkActive()
            val choice = runCatching { JSONObject(response).getJSONArray("choices").getJSONObject(0) }
                .getOrElse { throw IllegalStateException("整理接口响应格式不兼容") }
            check(choice.optString("finish_reason") == "stop") { "整理结果未完整返回，使用原文" }
            val content = choice.optJSONObject("message")?.opt("content") as? String
                ?: throw IllegalStateException("整理接口未返回文字")
            return TranscriptEditPolicy.accept(original, content)
                ?: throw IllegalStateException("整理结果超出允许的改动范围，使用原文")
        } finally { connection.disconnect() }
    }
}
