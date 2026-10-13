package com.example.voiceassist.net

import java.io.ByteArrayOutputStream
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.net.ServerSocket
import java.net.InetAddress
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

class CaptureSenderTest {
    @Test fun parseSessionIdRequiresSuccessFlagAndSessionId() {
        assertEquals("s-123", CaptureSender.parseSessionId(JSONObject("""{"success":true,"sessionId":"s-123"}""")))
        try { CaptureSender.parseSessionId(JSONObject("""{"success":true}""")); fail("missing sessionId must throw") } catch (_: Exception) {}
        try { CaptureSender.parseSessionId(JSONObject("""{"success":false,"sessionId":"s-123"}""")); fail("unconfirmed send must throw") } catch (_: Exception) {}
    }

    private data class Request(val line: String, val headers: Map<String, String>, val body: String)

    /** 本地 socket 夹具，模拟 web-auth + agent/new 契约；与 ServerDirectoriesTest 同一模式。 */
    private class Fixture(val status: String = "200 OK", val response: String = """{"success":true,"sessionId":"sess_9"}""", val dropResponse: Boolean = false) : AutoCloseable {
        val socket = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
        val url = "http://127.0.0.1:${socket.localPort}"
        val requests = CopyOnWriteArrayList<Request>()
        val worker = thread(isDaemon = true) {
            while (!socket.isClosed) {
                val client = try { socket.accept() } catch (_: Exception) { break }
                client.use {
                    val input = it.getInputStream()
                    // 全字节读取，避免 BufferedReader 预读吞掉 body 字节的竞态
                    val header = ByteArrayOutputStream()
                    val terminator = byteArrayOf(13, 10, 13, 10)
                    var b = input.read()
                    while (b != -1) {
                        header.write(b)
                        val arr = header.toByteArray()
                        if (arr.size >= 4 && arr.copyOfRange(arr.size - 4, arr.size).contentEquals(terminator)) break
                        b = input.read()
                    }
                    val lines = String(header.toByteArray(), Charsets.ISO_8859_1).split("\r\n")
                    val line = lines.first()
                    val headers = lines.drop(1).filter { it.contains(':') }.associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
                    val len = headers["content-length"]?.toInt() ?: 0
                    val bodyBytes = ByteArray(len)
                    var offset = 0
                    while (offset < len) { val n = input.read(bodyBytes, offset, len - offset); if (n < 0) break; offset += n }
                    requests.add(Request(line, headers, String(bodyBytes, Charsets.UTF_8)))
                    val auth = line.startsWith("POST /api/web-auth ")
                    if (dropResponse && !auth) return@use // Request received, but response lost. Must not replay POST.
                    val payload = (if (auth) "{}" else response).toByteArray()
                    val extra = if (auth) "Set-Cookie: pi_web_session=fixture; Path=/; HttpOnly\r\n" else ""
                    it.getOutputStream().write("HTTP/1.1 $status\r\n${extra}Content-Length: ${payload.size}\r\nConnection: close\r\n\r\n".toByteArray())
                    it.getOutputStream().write(payload)
                }
            }
        }
        override fun close() { socket.close(); worker.join(2000) }
    }

    @Test fun sendsPromptBodyWithCookieAndReturnsSessionId() {
        Fixture().use { fx ->
            val sessionId = CaptureSender.send(fx.url, "pw", "D:/proj", "会议纪要 hello")
            assertEquals("sess_9", sessionId)
            assertEquals(2, fx.requests.size)
            val (auth, newSession) = fx.requests
            assertTrue(auth.line.startsWith("POST /api/web-auth "))
            assertTrue(newSession.line.startsWith("POST /api/agent/new "))
            assertEquals("application/json", newSession.headers["content-type"])
            assertEquals("pi_web_session=fixture", newSession.headers["cookie"])
            val body = JSONObject(newSession.body)
            assertEquals("D:/proj", body.getString("cwd"))
            assertEquals("prompt", body.getString("type"))
            assertEquals("会议纪要 hello", body.getString("message"))
        }
    }

    @Test fun emptyPasswordSkipsAuthPost() {
        Fixture().use { fx ->
            CaptureSender.send(fx.url, "", "D:/proj", "hi")
            assertEquals(1, fx.requests.size)
            assertTrue(fx.requests.single().line.startsWith("POST /api/agent/new "))
        }
    }

    @Test fun ambiguousHttpOrMalformedResponsesAreNotCalledRejections() {
        listOf("502 Bad Gateway" to "<html>proxy error</html>",
            "500 Internal Server Error" to """{"error":"unknown"}""",
            "200 OK" to """{"success":false}""",
            "200 OK" to """{"success":true,"sessionId":""}""",
            "200 OK" to "not json").forEach { (status, response) ->
            Fixture(status, response).use { fx ->
                try { CaptureSender.send(fx.url, "", "/work", "hi"); fail("must be unconfirmed") }
                catch (e: CaptureFailure) { assertTrue(e.outcomeUnknown) }
                assertEquals(1, fx.requests.size)
            }
        }
    }

    @Test fun lostResponseDoesNotRetryAcceptedPost() {
        Fixture(dropResponse = true).use { fx ->
            try { CaptureSender.send(fx.url, "", "/work", "hello"); fail("response lost") }
            catch (e: CaptureFailure) { assertTrue(e.outcomeUnknown) }
            assertEquals("No implicit HTTP POST retry", 1, fx.requests.size)
        }
    }

    @Test fun authFailureNeverDispatchesPrompt() {
        Fixture(status = "401 Unauthorized").use { fx ->
            try { CaptureSender.send(fx.url, "wrong", "/work", "hi"); fail("authentication rejected") }
            catch (e: CaptureFailure) { assertFalse(e.outcomeUnknown) }
            assertEquals(1, fx.requests.size)
            assertTrue(fx.requests.single().line.startsWith("POST /api/web-auth "))
        }
    }

    @Test fun serverErrorSurfacesMessageAndRedirectIsNotFollowed() {
        Fixture(status = "400 Bad Request", response = """{"error":"cwd is required","accepted":false,"code":"prompt_rejected"}""").use { fx ->
            try { CaptureSender.send(fx.url, "", "D:/proj", "hi"); fail("400 must throw") }
            catch (e: CaptureFailure) { assertFalse(e.outcomeUnknown); assertTrue(e.message!!.contains("HTTP 400")) }
        }
        Fixture(status = "302 Found", response = "").use { fx ->
            try { CaptureSender.send(fx.url, "", "D:/proj", "hi"); fail("redirect must throw") }
            catch (e: CaptureFailure) { assertTrue(e.outcomeUnknown); assertTrue(e.message!!.contains("HTTP 302")) }
            assertEquals(1, fx.requests.size)
        }
    }
}
