package com.example.voiceassist.asr

import java.io.File

/** Stored under Context.noBackupFilesDir: persistent across upgrades, never cloud backed up. */
class ModelStore(
    root: File,
    val files: List<ModelFile> = ModelCatalog.files,
    id: String = ModelCatalog.ID,
) {
    val directory = File(root, id)
    val staging = File(root, "$id.partial")
    val totalBytes = files.sumOf { it.size }
    private val receipt = files.joinToString("\n") { "${it.path}:${it.size}:${it.sha256}" }

    fun isReady(): Boolean = runCatching {
        File(directory, ".verified").readText() == receipt &&
            files.all { File(directory, it.path).let { f -> f.isFile && f.length() == it.size } }
    }.getOrDefault(false)

    internal fun publish() {
        check(files.all { File(staging, it.path).length() == it.size }) { "模型文件不完整" }
        File(staging, ".verified").outputStream().use { out ->
            out.write(receipt.toByteArray()); out.fd.sync()
        }
        // Only the installer writes here; never replace a valid installed model.
        check(!directory.exists() || directory.deleteRecursively()) { "无法清理旧模型，请检查存储空间" }
        check(staging.renameTo(directory)) { "无法保存模型，请检查存储空间" }
    }
}
