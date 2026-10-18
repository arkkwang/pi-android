package com.example.voiceassist.data

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption

data class RefinementConfig(val enabled: Boolean = false, val baseUrl: String = "",
                            val model: String = "", val apiKey: String = "") {
    fun endpoint(): String {
        val uri = runCatching { URI(baseUrl.trim()) }.getOrNull()
        require(uri != null && uri.scheme in listOf("https", "http") && !uri.host.isNullOrBlank() &&
            uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null) {
            "请输入有效的 Base URL，不含账号、查询参数或 # 片段"
        }
        val base = baseUrl.trim().trimEnd('/')
        return if (base.endsWith("/chat/completions")) base else "$base/chat/completions"
    }
    fun validate() {
        endpoint()
        require(model.isNotBlank()) { "请输入模型名" }
        require(!apiKey.contains('\r') && !apiKey.contains('\n')) { "API Key 不能包含换行" }
    }
    override fun toString() = "RefinementConfig(redacted)"
}

/** API credentials are app-private and excluded from Android backup. No transcript is stored here. */
object RefinementSettings {
    @Synchronized fun load(context: Context): RefinementConfig = read(File(context.noBackupFilesDir, "text-refinement.json"))
    @Synchronized fun save(context: Context, config: RefinementConfig) = write(File(context.noBackupFilesDir, "text-refinement.json"), config)

    internal fun read(file: File): RefinementConfig = runCatching {
        val json = JSONObject(file.readText())
        RefinementConfig(json.optBoolean("enabled"), json.optString("baseUrl"), json.optString("model"), json.optString("apiKey"))
            .also { if (it.enabled) it.validate() }
    }.getOrDefault(RefinementConfig())

    internal fun write(file: File, config: RefinementConfig) {
        if (config.enabled) config.validate()
        val json = JSONObject().put("enabled", config.enabled).put("baseUrl", config.baseUrl.trim())
            .put("model", config.model.trim()).put("apiKey", config.apiKey.trim())
        val temporary = File(file.parentFile, "${file.name}.tmp")
        file.parentFile?.mkdirs()
        try {
            temporary.outputStream().use { it.write(json.toString().toByteArray(Charsets.UTF_8)); it.fd.sync() }
            Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally { temporary.delete() }
    }
}
