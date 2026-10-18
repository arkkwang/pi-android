package com.example.voiceassist.data

import java.net.URI

/** Pure policy: no Android dependency, tested on the JVM. */
object VoicePolicy {
    fun origin(value: String): String {
        val uri = URI(value)
        require(uri.scheme == "http" || uri.scheme == "https") { "仅支持 http / https" }
        require(!uri.host.isNullOrEmpty() && uri.rawUserInfo == null && uri.fragment == null) { "地址无效" }
        val port = if (uri.port == -1) (if (uri.scheme == "https") 443 else 80) else uri.port
        require(port in 1..65535)
        return "${uri.scheme}://${uri.host.lowercase()}:$port"
    }
    fun validSessionId(value: String) = value.matches(Regex("[A-Za-z0-9._-]{1,128}"))

    /** Preserve unrelated options, but an explicit target replaces both old navigation parameters. */
    fun sessionUrl(base: String, sessionId: String): String {
        require(validSessionId(sessionId)) { "会话 ID 无效" }
        return targetUrl(base, "session", sessionId)
    }

    fun composerUrl(base: String, cwd: String): String {
        require(cwd.isNotBlank()) { "工作目录不能为空" }
        return targetUrl(base, "cwd", cwd)
    }

    private fun targetUrl(base: String, key: String, value: String): String {
        origin(base)
        val uri = URI(base)
        val query = uri.rawQuery.orEmpty().split('&').filter { part ->
            part.isNotEmpty() && java.net.URLDecoder.decode(part.substringBefore('='), "UTF-8") !in setOf("cwd", "session")
        } + (key + "=" + java.net.URLEncoder.encode(value, "UTF-8"))
        return "${uri.scheme}://${uri.rawAuthority}${uri.rawPath.orEmpty().ifEmpty { "/" }}?${query.joinToString("&")}"
    }
}
