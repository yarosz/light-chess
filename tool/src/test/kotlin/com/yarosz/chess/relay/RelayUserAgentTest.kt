package com.yarosz.chess.relay

import com.yarosz.chess.BuildConfig
import java.io.File
import java.net.ServerSocket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** What the Relay reads from every request's `User-Agent` to count it by version (PV64, chessfax/relay PV62). */
class RelayUserAgentTest {
    private val server = ServerSocket(0)
    private val userAgents = LinkedBlockingQueue<String>()

    init {
        thread(isDaemon = true) {
            runCatching {
                while (true) {
                    server.accept().use { socket ->
                        val input = socket.getInputStream().bufferedReader()
                        val headers = generateSequence { input.readLine()?.takeIf { it.isNotEmpty() } }.toList()
                        userAgents.put(headers.firstOrNull { it.startsWith("User-Agent:", ignoreCase = true) }?.substringAfter(':')?.trim().orEmpty())
                        val body = """{"status":"ok"}"""
                        socket.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body".toByteArray())
                        socket.getOutputStream().flush()
                    }
                }
            }
        }
    }

    @AfterTest
    fun cleanUp() = server.close()

    private val root get() = "http://127.0.0.1:${server.localPort}"

    private val versionName = File("lighttool.toml").readLines().map { it.trim() }
        .first { it.startsWith("versionName") }.substringAfter('=').trim().trim('"')

    private fun assertChess(received: String?) {
        val userAgent = assertNotNull(received, "the request reached the server")
        assertEquals("Chess/$versionName", userAgent, "the version Light builds, from lighttool.toml")
        assertEquals("Chess/${BuildConfig.VERSION_NAME}", userAgent)
        assertTrue(Regex("""^Chess/(\d{1,3})\.(\d{1,3})\.(\d{1,3})(?: |$)""").containsMatchIn(userAgent), "the Relay parses $userAgent")
    }

    @Test
    fun `a request to the Relay says Chess and its version`() = runBlocking {
        OkHttpTransport(root).exchange(RelayRequest("GET", "/health"))
        assertChess(userAgents.poll(5, TimeUnit.SECONDS))
    }

    @Test
    fun `the live socket's upgrade says Chess and its version`() {
        val listener = object : LiveListener {
            override fun onOpen() {}

            override fun onMessage(text: String) {}

            override fun onClosed(code: Int) {}

            override fun onFailure(status: Int?) {}
        }
        val socket = OkHttpLiveConnector(root, OkHttpTransport.defaultClient()).open("a".repeat(64), "secret", Major.V2, listener)
        val userAgent = userAgents.poll(5, TimeUnit.SECONDS)
        socket.close()
        assertChess(userAgent)
    }
}
