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
    fun mode(value: String): String = value.also { require(it == "append" || it == "replace") { "草稿模式无效" } }
}
