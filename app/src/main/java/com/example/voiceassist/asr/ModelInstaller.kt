package com.example.voiceassist.asr

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicBoolean

class ModelDownloadException(message: String) : IOException(message)

/** Download a fresh, verified set. Only the service writes here; ASR sees completed sets only. */
class ModelInstaller(
    private val store: ModelStore,
    private val sources: List<(ModelFile) -> String> = ModelCatalog.Source.entries.map { it::url },
) {
    private val cancelled = AtomicBoolean(false)
    @Volatile private var connection: HttpURLConnection? = null

    fun cancel() { cancelled.set(true); connection?.disconnect() }
    private fun checkCancelled() { if (cancelled.get()) throw CancellationException("下载已取消") }

    fun install(progress: (bytes: Long, verifying: Boolean) -> Unit) {
        if (store.isReady()) return
        // A previous process may have exited while downloading. Every attempt starts from zero.
        check(!store.staging.exists() || store.staging.deleteRecursively()) { "无法清理临时文件" }
        check(store.staging.mkdirs()) { "无法创建模型目录" }
        try {
            check(store.staging.usableSpace >= store.totalBytes + 32L * 1024 * 1024) {
                "存储空间不足，请腾出约 1.1 GB 后重新下载"
            }
            val url = selectSource()
            var completed = 0L
            for (spec in store.files) {
                checkCancelled()
                val target = File(store.staging, spec.path)
                target.parentFile!!.mkdirs()
                download(url(spec), spec, target) { progress(completed + it, false) }
                checkCancelled()
                progress(completed + spec.size, true)
                if (!verify(target, spec)) throw ModelDownloadException("模型文件校验失败，请重新下载")
                completed += spec.size
            }
            checkCancelled()
            store.publish()
            progress(store.totalBytes, false)
        } finally {
            // No partial-progress state or resume protocol. Successful publish has already moved it.
            store.staging.deleteRecursively()
        }
    }

    /** Probe an actual model-file endpoint, including its CDN redirect, before choosing a host. */
    private fun selectSource(): (ModelFile) -> String {
        val spec = store.files.first()
        for (source in sources) {
            checkCancelled()
            val conn = connect(source(spec), 5_000)
            try {
                conn.setRequestProperty("Range", "bytes=0-0")
                val valid = when (conn.responseCode) {
                    HttpURLConnection.HTTP_PARTIAL -> conn.getHeaderField("Content-Range") == "bytes 0-0/${spec.size}"
                    HttpURLConnection.HTTP_OK -> conn.contentLengthLong == spec.size
                    else -> false
                }
                if (valid && conn.inputStream.use { it.read() } >= 0) return source
            } catch (_: IOException) {
                // Try the next known host; users do not need to choose infrastructure.
            } finally {
                connection = null
                conn.disconnect()
            }
        }
        checkCancelled()
        throw ModelDownloadException("无法连接下载服务，请检查网络后重新下载")
    }

    private fun connect(url: String, timeout: Int = 20_000) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = timeout
        readTimeout = timeout
        setRequestProperty("Accept-Encoding", "identity")
        connection = this
    }

    private fun verify(file: File, spec: ModelFile): Boolean {
        if (file.length() != spec.size) return false
        val hash = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(128 * 1024)
            while (true) {
                checkCancelled()
                val n = input.read(buffer)
                if (n < 0) break
                hash.update(buffer, 0, n)
            }
        }
        return hash.digest().joinToString("") { "%02x".format(it) } == spec.sha256
    }

    private fun download(url: String, spec: ModelFile, target: File, progress: (Long) -> Unit) {
        val conn = connect(url)
        try {
            checkCancelled()
            if (conn.responseCode != HttpURLConnection.HTTP_OK) throw ModelDownloadException("下载服务暂不可用，请稍后重新下载")
            val encoding = conn.getHeaderField("Content-Encoding")
            if (encoding != null && !encoding.equals("identity", true)) throw ModelDownloadException("下载内容异常，请重新下载")
            if (conn.contentLengthLong >= 0 && conn.contentLengthLong != spec.size) {
                throw ModelDownloadException("模型文件大小不匹配，请重新下载")
            }
            conn.inputStream.use { input ->
                FileOutputStream(target).use { output ->
                    var bytes = 0L
                    val buffer = ByteArray(128 * 1024)
                    while (true) {
                        checkCancelled()
                        val n = input.read(buffer)
                        if (n < 0) break
                        checkCancelled()
                        if (bytes + n > spec.size) throw ModelDownloadException("模型文件大小不匹配，请重新下载")
                        output.write(buffer, 0, n)
                        bytes += n
                        progress(bytes)
                    }
                    output.fd.sync()
                    if (bytes != spec.size) throw ModelDownloadException("下载未完成，请重新下载")
                }
            }
        } finally {
            connection = null
            conn.disconnect()
        }
    }
}
