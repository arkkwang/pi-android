package com.example.voiceassist.asr

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

class ModelInstallerTest {
    @get:Rule val temp = TemporaryFolder()
    private val content = "small model fixture with known bytes".toByteArray()
    private fun spec(path: String = "encoder.onnx", data: ByteArray = content) = ModelFile(
        path, data.size.toLong(), MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }
    )
    private fun store(files: List<ModelFile> = listOf(spec())) = ModelStore(temp.newFolder(), files, "fixture-v1")
    private fun installer(store: ModelStore, vararg urls: String) = ModelInstaller(store, urls.map { url -> { _: ModelFile -> url } })

    private class Fixture(private val respond: (String) -> Pair<String, ByteArray>) : AutoCloseable {
        private val socket = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
        val url = "http://127.0.0.1:${socket.localPort}/model"
        val requests = CopyOnWriteArrayList<String>()
        private val worker = thread(isDaemon = true) {
            while (!socket.isClosed) {
                val client = try { socket.accept() } catch (_: Exception) { break }
                client.use {
                    val reader = it.getInputStream().bufferedReader()
                    val headers = buildString {
                        while (true) { val line = reader.readLine() ?: break; if (line.isEmpty()) break; appendLine(line) }
                    }
                    requests += headers
                    val (statusAndHeaders, body) = respond(headers)
                    runCatching {
                        it.getOutputStream().write("HTTP/1.1 $statusAndHeaders\r\nConnection: close\r\n\r\n".toByteArray())
                        it.getOutputStream().write(body)
                    }
                }
            }
        }
        override fun close() { socket.close(); worker.join(2000) }
    }

    private fun ok(data: ByteArray) = "200 OK\r\nContent-Length: ${data.size}" to data

    @Test fun completeVerifiedSetIsPublishedAndReopeningNeedsNoNetwork() {
        val store = store(listOf(spec(), spec("tokenizer/vocab.json")))
        Fixture { ok(content) }.use { server ->
            installer(store, server.url).install { _, _ -> }
            assertTrue(store.isReady())
            assertArrayEquals(content, File(store.directory, "tokenizer/vocab.json").readBytes())
            assertFalse(store.staging.exists())
            ModelInstaller(ModelStore(store.directory.parentFile!!, store.files, "fixture-v1"), emptyList()).install { _, _ -> }
            assertEquals(3, server.requests.size) // One source probe, two full files.
        }
    }

    @Test fun unavailableSourceFallsBackAutomatically() {
        val store = store()
        Fixture { "503 Unavailable\r\nContent-Length: 0" to byteArrayOf() }.use { unavailable ->
            Fixture { ok(content) }.use { available ->
                installer(store, unavailable.url, available.url).install { _, _ -> }
                assertTrue(store.isReady())
                assertEquals(1, unavailable.requests.size)
                assertEquals(2, available.requests.size)
            }
        }
    }

    @Test fun invalidProbeResponseDoesNotSelectHost() {
        val store = store()
        Fixture { "206 Partial Content\r\nContent-Range: bytes 0-0/999\r\nContent-Length: 1" to byteArrayOf(1) }.use { invalid ->
            Fixture { ok(content) }.use { available ->
                installer(store, invalid.url, available.url).install { _, _ -> }
                assertTrue(store.isReady())
                assertEquals(1, invalid.requests.size)
            }
        }
    }

    @Test fun allSourcesUnavailableLeavesNoModelOrPartialFiles() {
        val store = store()
        Fixture { "503 Unavailable\r\nContent-Length: 0" to byteArrayOf() }.use { server ->
            assertThrows(java.io.IOException::class.java) { installer(store, server.url).install { _, _ -> } }
        }
        assertFalse(store.isReady()); assertFalse(store.staging.exists())
    }

    @Test fun truncatedDownloadIsDiscardedAndNextAttemptStartsFromZero() {
        val store = store()
        Fixture { headers ->
            if (headers.contains("Range:", ignoreCase = true)) ok(content)
            else "200 OK\r\nContent-Length: ${content.size}" to content.copyOfRange(0, 8)
        }.use { server ->
            assertThrows(java.io.IOException::class.java) { installer(store, server.url).install { _, _ -> } }
        }
        assertFalse(store.isReady()); assertFalse(store.staging.exists())
        Fixture { ok(content) }.use { server ->
            installer(store, server.url).install { _, _ -> }
            assertFalse(server.requests.last().contains("Range:", ignoreCase = true))
            assertTrue(store.isReady())
        }
    }

    @Test fun secondFileFailureDiscardsWholeAttempt() {
        val store = store(listOf(spec(), spec("tokenizer/vocab.json")))
        var requests = 0
        Fixture { if (++requests <= 2) ok(content) else "503 Unavailable\r\nContent-Length: 0" to byteArrayOf() }.use { server ->
            assertThrows(java.io.IOException::class.java) { installer(store, server.url).install { _, _ -> } }
        }
        assertFalse(store.isReady()); assertFalse(store.staging.exists())
        Fixture { ok(content) }.use { server ->
            installer(store, server.url).install { _, _ -> }
            assertEquals(3, server.requests.size)
        }
        assertTrue(store.isReady())
    }

    @Test fun checksumMismatchCannotBecomeReadyAndIsDiscarded() {
        val store = store()
        Fixture { ok(ByteArray(content.size) { 65 }) }.use { server ->
            assertThrows(java.io.IOException::class.java) { installer(store, server.url).install { _, _ -> } }
        }
        assertFalse(store.isReady()); assertFalse(store.staging.exists())
    }

    @Test fun cancellationDiscardsAttemptAndNeverPublishes() {
        val data = ByteArray(400_000) { (it % 251).toByte() }
        val store = store(listOf(spec(data = data)))
        Fixture { ok(data) }.use { server ->
            val installer = installer(store, server.url)
            assertThrows(CancellationException::class.java) {
                installer.install { bytes, verifying -> if (bytes > 0 && !verifying) installer.cancel() }
            }
        }
        assertFalse(store.isReady()); assertFalse(store.staging.exists())
    }

    @Test fun cancellationBeforeVerificationDoesNotPublish() {
        val store = store()
        Fixture { ok(content) }.use { server ->
            val installer = installer(store, server.url)
            assertThrows(CancellationException::class.java) {
                installer.install { _, verifying -> if (verifying) installer.cancel() }
            }
        }
        assertFalse(store.isReady()); assertFalse(store.staging.exists())
    }

    @Test fun leftoversFromKilledProcessAreNotReused() {
        val store = store()
        File(store.staging, "encoder.onnx").apply { parentFile!!.mkdirs(); writeBytes(content) }
        File(store.staging, "old-file.part").writeBytes(byteArrayOf(1))
        Fixture { ok(content) }.use { server ->
            installer(store, server.url).install { _, _ -> }
            assertEquals(2, server.requests.size)
            assertFalse(server.requests.last().contains("Range:", ignoreCase = true))
        }
        assertTrue(store.isReady()); assertFalse(File(store.directory, "old-file.part").exists())
    }

    @Test fun missingFileOrMissingReceiptIsNotReady() {
        val store = store()
        Fixture { ok(content) }.use { server -> installer(store, server.url).install { _, _ -> } }
        val installed = File(store.directory, "encoder.onnx")
        installed.writeBytes(byteArrayOf(1))
        assertFalse(store.isReady())
        installed.writeBytes(content)
        File(store.directory, ".verified").delete()
        assertFalse(store.isReady())
    }
}
