package com.yarosz.chess.relay

import java.io.File
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** The real connector against a local server: one that never answers the upgrade (U5), and one that reads it and refuses it. */
class OkHttpLiveConnectorTest {
    private val server = ServerSocket(0)
    private val accepted = CountDownLatch(1)

    init {
        thread(isDaemon = true) {
            runCatching {
                // Hold the connection open, read nothing back: the upgrade hangs.
                server.accept()
                accepted.countDown()
            }
        }
    }

    @AfterTest
    fun cleanUp() = server.close()

    @Test
    fun `closing a socket that never opened cancels its call and frees its Dispatcher slot`() {
        val client = OkHttpTransport.defaultClient()
        var failure: Int? = -1
        val ended = CountDownLatch(1)
        val listener = object : LiveListener {
            override fun onOpen() {}

            override fun onMessage(text: String) {}

            override fun onClosed(code: Int) {}

            override fun onFailure(status: Int?) {
                failure = status
                ended.countDown()
            }
        }
        val socket = OkHttpLiveConnector("http://127.0.0.1:${server.localPort}", client).open("x".repeat(133) + "A", listener)
        assertTrue(accepted.await(5, TimeUnit.SECONDS), "the upgrade reached the server")
        assertEquals(1, client.dispatcher.runningCallsCount(), "the upgrade waits for its 101")

        socket.close()
        assertTrue(ended.await(5, TimeUnit.SECONDS), "the call ends at once, not when the upgrade would")
        assertNull(failure, "no HTTP answer came")
        val deadline = System.currentTimeMillis() + 5_000
        while (client.dispatcher.runningCallsCount() > 0 && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertEquals(0, client.dispatcher.runningCallsCount(), "its Dispatcher slot is free")
    }

    @Test
    fun `the upgrade goes to GET v3 live, offering exactly the protocol and the ticket, with no Authorization`() {
        val refusing = ServerSocket(0)
        val head = mutableListOf<String>()
        thread(isDaemon = true) {
            runCatching {
                refusing.accept().use { s ->
                    val reader = s.getInputStream().bufferedReader()
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                        synchronized(head) { head += line }
                    }
                    val body = """{"error":{"code":"bad_live_ticket","message":"no"}}"""
                    s.getOutputStream().write("HTTP/1.1 401 Unauthorized\r\nContent-Type: application/json\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body".toByteArray())
                    s.getOutputStream().flush()
                }
            }
        }
        try {
            var failure: Int? = -1
            val ended = CountDownLatch(1)
            val listener = object : LiveListener {
                override fun onOpen() {}

                override fun onMessage(text: String) {}

                override fun onClosed(code: Int) {}

                override fun onFailure(status: Int?) {
                    failure = status
                    ended.countDown()
                }
            }
            val ticket = "x-q5".padEnd(133, 'z') + "A"
            OkHttpLiveConnector("http://127.0.0.1:${refusing.localPort}", OkHttpTransport.defaultClient()).open(ticket, listener)
            assertTrue(ended.await(5, TimeUnit.SECONDS), "the refusal came back")
            assertEquals(401, failure, "a refused open, with the Relay's status")
            val lines = synchronized(head) { head.toList() }
            assertEquals("GET /v3/live HTTP/1.1", lines.first())
            val headers = lines.drop(1).map { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
            assertEquals(listOf("chessfax.v3, ticket.$ticket"), headers.filter { it.first == "sec-websocket-protocol" }.map { it.second })
            assertTrue(headers.none { it.first == "authorization" || it.first == "cookie" }, "$lines")
        } finally {
            refusing.close()
        }
    }

    @Test
    fun `the offered list is a valid one of the vectors, and no ticket makes an invalid one`() {
        val live = Json.parseToJsonElement(File("../protocol/vectors/requests-v3.json").readText()).jsonObject.getValue("live").jsonObject
        fun cases(key: String) = live.getValue(key).jsonArray.map { it.jsonObject }
        val valid = cases("valid").map { it.getValue("header").jsonPrimitive.content }.toSet()
        for (case in cases("valid")) {
            val ticket = case.getValue("ticket").jsonPrimitive.content
            assertTrue(OkHttpLiveConnector.subprotocols(ticket) in valid, ticket)
        }
        val invalid = cases("invalid").map { it.getValue("header").jsonPrimitive.content }
        val tickets = invalid.flatMap { header -> header.split(',').map(String::trim).filter { it.startsWith("ticket.") }.map { it.removePrefix("ticket.") } }
        assertTrue(tickets.isNotEmpty())
        for (ticket in tickets) {
            val offered = runCatching { OkHttpLiveConnector.subprotocols(ticket) }.getOrNull()
            assertTrue(offered == null || offered !in invalid, "'$ticket' offered as $offered")
        }
    }

    @Test
    fun `the live socket keeps the HTTPS client's timeouts, which bound the upgrade`() {
        val client = OkHttpTransport.defaultClient()
        assertTrue(client.readTimeoutMillis in 1..20_000, "a hung TLS handshake or 101 times out")
        assertTrue(client.connectTimeoutMillis in 1..15_000)
    }
}
