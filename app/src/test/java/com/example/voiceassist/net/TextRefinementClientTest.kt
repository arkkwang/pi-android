package com.example.voiceassist.net

import com.example.voiceassist.data.RefinementConfig
import com.example.voiceassist.recording.TranscriptRefinement
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

class TextRefinementClientTest {
    private val original = "我想给这个项目。 嗯，加一个登录功能。"
    private val cleaned = "我想给这个项目加一个登录功能。"

    private class Fixture(private val response: String, private val status: String = "200 OK", private val hold: Boolean = false) : AutoCloseable {
        private val server = ServerSocket(0)
        val config = RefinementConfig(true, "http://127.0.0.1:${server.localPort}/compatible/v1", "fast-model", "test-key")
        val received = CountDownLatch(1)
        val release = CountDownLatch(1)
        val requests = AtomicInteger()
        @Volatile var request: String = ""
        @Volatile var body: String = ""
        @Volatile var headers: Map<String, String> = emptyMap()
        @Volatile private var peer: Socket? = null
        private val worker = thread(isDaemon = true) {
            try {
                server.accept().use { socket ->
                    peer = socket
                    socket.soTimeout = 2000
                    val input = socket.getInputStream().buffered()
                    fun line(): String {
                        val bytes = ArrayList<Byte>()
                        while (true) { val b = input.read(); if (b < 0 || b == 10) break; if (b != 13) bytes.add(b.toByte()) }
                        return String(bytes.toByteArray(), Charsets.UTF_8)
                    }
                    request = line()
                    val entries = linkedMapOf<String, String>()
                    while (true) { val l = line(); if (l.isEmpty()) break; entries[l.substringBefore(':').lowercase()] = l.substringAfter(':').trim() }
                    headers = entries
                    val bytes = ByteArray(entries.getValue("content-length").toInt())
                    var offset = 0
                    while (offset < bytes.size) { val n = input.read(bytes, offset, bytes.size - offset); if (n < 0) break; offset += n }
                    body = String(bytes, Charsets.UTF_8)
                    requests.incrementAndGet(); received.countDown()
                    if (hold) release.await(2, TimeUnit.SECONDS)
                    val payload = response.toByteArray(Charsets.UTF_8)
                    socket.getOutputStream().write("HTTP/1.1 $status\r\nContent-Type: application/json\r\nContent-Length: ${payload.size}\r\nLocation: http://127.0.0.1:${server.localPort}/redirect\r\nConnection: close\r\n\r\n".toByteArray())
                    socket.getOutputStream().write(payload)
                }
            } catch (_: Exception) { /* Closing the fixture/cancelling the request terminates the socket. */ }
        }
        override fun close() { release.countDown(); peer?.close(); server.close(); worker.join(2000) }
    }

    private fun response(text: String, reason: String = "stop") = JSONObject().put("choices",
        org.json.JSONArray().put(JSONObject().put("finish_reason", reason).put("message", JSONObject().put("content", text)))).toString()

    @Test fun sendsOnlyCurrentTranscriptWithStandardMessagesAndBearerAuth() {
        Fixture(response(cleaned)).use { fx ->
            assertEquals(cleaned, TextRefinementClient.refine(fx.config, original) { false })
            assertEquals("POST /compatible/v1/chat/completions HTTP/1.1", fx.request)
            assertEquals("Bearer test-key", fx.headers["authorization"])
            val payload = JSONObject(fx.body)
            assertEquals("fast-model", payload.getString("model"))
            assertFalse(payload.getBoolean("stream"))
            val messages = payload.getJSONArray("messages")
            assertEquals(2, messages.length())
            assertEquals("system", messages.getJSONObject(0).getString("role"))
            assertEquals(original, messages.getJSONObject(1).getString("content"))
            assertFalse(payload.has("audio")); assertFalse(fx.headers.containsKey("cookie"))
            assertEquals(1, fx.requests.get())
        }
    }

    @Test fun refusesTruncationRewritingAndInvalidResponses() {
        for (body in listOf(response(cleaned, "length"), response("我想删除登录功能。"), "{}", "not-json")) {
            Fixture(body).use { fx ->
                assertTrue(runCatching { TextRefinementClient.refine(fx.config, original) { false } }.isFailure)
                assertEquals(1, fx.requests.get())
            }
        }
    }

    @Test fun redirectsAndHttpErrorsDoNotRetryOrLeakServerBody() {
        for (status in listOf("302 Found", "401 Unauthorized", "429 Too Many Requests", "500 Internal Server Error")) {
            Fixture("secret-server-error", status).use { fx ->
                val error = runCatching { TextRefinementClient.refine(fx.config, original) { false } }.exceptionOrNull()
                assertNotNull(error)
                assertFalse(error!!.message.orEmpty().contains("secret-server-error"))
                assertEquals(1, fx.requests.get())
            }
        }
    }

    @Test fun deadlineDeliversOriginalOnceEvenIfHttpResponseArrivesLater() {
        Fixture(response(cleaned), hold = true).use { fx ->
            TranscriptRefinement().use { runner ->
                val calls = AtomicInteger()
                val completed = CountDownLatch(1)
                runner.start(original, timeoutMs = 200, refine = { TextRefinementClient.refine(fx.config, original, it) }) {
                    assertEquals(original, it.text)
                    assertEquals(TranscriptRefinement.Outcome.TIMED_OUT, it.outcome)
                    calls.incrementAndGet(); completed.countDown()
                }
                assertTrue(fx.received.await(2, TimeUnit.SECONDS))
                assertTrue(completed.await(2, TimeUnit.SECONDS))
                fx.release.countDown()
                assertEquals(1, calls.get())
                assertEquals(1, fx.requests.get())
            }
        }
    }
}
