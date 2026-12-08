package com.yarosz.chess.relay

import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking

/**
 * The real transport against a local server that answers each request with keep-alive, then drops the
 * connection, as a Relay or a network does with an idle one the phone still holds in its pool.
 */
class OkHttpTransportTest {
    private val server = ServerSocket(0)
    private val connections = AtomicInteger()

    init {
        thread(isDaemon = true) {
            runCatching {
                while (true) {
                    server.accept().use { socket ->
                        connections.incrementAndGet()
                        val input = socket.getInputStream().bufferedReader()
                        var length = 0
                        while (true) {
                            val line = input.readLine().orEmpty()
                            if (line.isEmpty()) break
                            if (line.startsWith("Content-Length:", ignoreCase = true)) length = line.substringAfter(':').trim().toInt()
                        }
                        repeat(length) { input.read() }
                        val body = """{"status":"ok"}"""
                        socket.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.length}\r\n\r\n$body".toByteArray())
                        socket.getOutputStream().flush()
                    }
                }
            }
        }
    }

    @AfterTest
    fun cleanUp() = server.close()

    @Test
    fun `a read on a pooled connection the server dropped is answered on a new one`() = runBlocking {
        val transport = OkHttpTransport("http://127.0.0.1:${server.localPort}")
        assertEquals(200, transport.exchange(RelayRequest("GET", "/health")).status)
        Thread.sleep(200)
        assertEquals(200, transport.exchange(RelayRequest("GET", "/health")).status, "the dropped connection is not the answer")
        assertEquals(2, connections.get())
    }

    @Test
    fun `a v3 sync, a POST with a body, on a pooled connection the server dropped is answered on a new one`() = runBlocking {
        val transport = OkHttpTransport("http://127.0.0.1:${server.localPort}")
        val sync = RelayRequest(Route.SYNC.method, Route.SYNC.path, body = """{"v":"3.0","games":[]}""")
        assertEquals(200, transport.exchange(sync).status)
        Thread.sleep(200)
        assertEquals(200, transport.exchange(sync).status, "the dropped connection is not the answer")
        assertEquals(2, connections.get())
    }
}
