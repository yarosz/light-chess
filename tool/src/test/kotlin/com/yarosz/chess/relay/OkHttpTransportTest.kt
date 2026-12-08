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
                        while (input.readLine().orEmpty().isNotEmpty()) Unit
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
}
