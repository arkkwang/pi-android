package com.example.voiceassist.data

import com.example.voiceassist.net.ServerDirectories
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.net.ServerSocket
import java.net.InetAddress
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

class ServerDirectoriesTest {
    @Test fun browseParsesWindowsDrivesAndParentDirectories() {
        val root = ServerDirectories.parsePage(JSONObject("""{"path":"","parentPath":null,"directories":[],"drives":[{"name":"C:","path":"C:/"}]}"""))
        assertEquals("",root.path); assertNull(root.parent); assertEquals("C:/",root.entries.single().path)
        val page = ServerDirectories.parsePage(JSONObject("""{"path":"/home/me","parentPath":"/home","directories":[{"name":"项目","path":"/home/me/项目"}]}"""))
        assertEquals("/home",page.parent); assertEquals("项目",page.entries.single().name)
    }
    @Test fun recentsRequireStringCwdAndDeduplicate() {
        assertEquals(listOf("/a","/b"),ServerDirectories.parseRecent(JSONObject("""{"sessions":[{"cwd":"/a"},{"cwd":"/a"},{"cwd":null},{"cwd":13},{},{"cwd":""},{"cwd":"/b"}]}""")))
    }
    private data class Request(val line: String,val headers: Map<String,String>,val body: String)
    /** Local socket fixture keeps Android's unit-test compilation independent of JDK HTTP modules. */
    private class Fixture(val redirect: Boolean = false) : AutoCloseable {
        val socket=ServerSocket(0,10,InetAddress.getByName("127.0.0.1"))
        val url="http://127.0.0.1:${socket.localPort}"
        val requests=CopyOnWriteArrayList<Request>()
        val worker=thread(isDaemon=true) {
            while(!socket.isClosed) {
                val client=try { socket.accept() } catch(_: Exception) { break }
                client.use {
                    val reader=it.getInputStream().bufferedReader()
                    val line=reader.readLine()
                    val headers=mutableMapOf<String,String>()
                    while(true) { val next=reader.readLine(); if(next.isNullOrEmpty()) break; headers[next.substringBefore(':').lowercase()]=next.substringAfter(':').trim() }
                    val body=CharArray(headers["content-length"]?.toInt() ?: 0)
                    var offset=0
                    while(offset<body.size) { val n=reader.read(body,offset,body.size-offset); if(n<0) break; offset+=n }
                    requests.add(Request(line,headers,String(body)))
                    val auth=line.startsWith("POST /api/web-auth ")
                    val response=(if(auth) "{}" else """{"path":"/项目 a","parentPath":"/","directories":[]}""").toByteArray()
                    val status=if(redirect) "302 Found" else "200 OK"
                    val extra=if(redirect) "Location: /unexpected\r\n" else if(auth) "Set-Cookie: pi_web_session=fixture; Path=/; HttpOnly\r\n" else ""
                    it.getOutputStream().write("HTTP/1.1 $status\r\n${extra}Content-Length: ${response.size}\r\nConnection: close\r\n\r\n".toByteArray())
                    it.getOutputStream().write(response)
                }
            }
        }
        override fun close() { socket.close(); worker.join(2000) }
    }
    @Test fun readOnlyBrowsingAuthenticatesLocallyAndEncodesPath() {
        Fixture().use { fixture ->
            val client=ServerDirectories(fixture.url,"test-secret")
            assertEquals("/项目 a",client.browse("/项目 a").path); client.browse("/")
            val requests=fixture.requests
            assertEquals(3,requests.size)
            assertEquals("test-secret",JSONObject(requests[0].body).getString("password"))
            assertTrue(requests[0].line.startsWith("POST /api/web-auth "))
            assertTrue(requests[1].line.startsWith("GET /api/cwd/browse?path=%2F"))
            assertEquals("pi_web_session=fixture",requests[1].headers["cookie"])
            assertEquals("pi_web_session=fixture",requests[2].headers["cookie"])
            assertFalse(requests.any { it.line.contains("validate") })
        }
    }
    @Test fun directoryRedirectsAreNotFollowed() {
        Fixture(redirect=true).use { fixture ->
            assertTrue(runCatching { ServerDirectories(fixture.url,"").browse() }.isFailure)
            assertEquals(1,fixture.requests.size)
        }
    }
}
