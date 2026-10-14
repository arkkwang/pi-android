package com.example.voiceassist.net

import com.example.voiceassist.data.VoicePolicy
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Password only reaches the explicitly configured original server. Never follow redirects. */
object WebAuthentication {
    fun cookies(url: String, password: String): List<String> {
        val origin = VoicePolicy.origin(url)
        if (password.isEmpty()) return emptyList()
        val connection = URL("$origin/api/web-auth").openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 3000; connection.readTimeout = 8000
            connection.requestMethod = "POST"; connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("Origin", origin)
            connection.outputStream.use { it.write(JSONObject().put("password",password).toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            require(code in 200..299) { "PiWeb 登录失败（HTTP $code），请检查连接设置" }
            return connection.headerFields.filterKeys { it?.equals("Set-Cookie",true) == true }.values.flatten()
                .filter { it.startsWith("pi_web_session=") }
        } finally { connection.disconnect() }
    }
}
