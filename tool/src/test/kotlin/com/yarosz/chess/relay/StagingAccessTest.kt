package com.yarosz.chess.relay

import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

/** The staging Relay's Access token goes to staging.chessfax.com and nowhere else (PV83). */
class StagingAccessTest {
    private val access = checkNotNull(StagingAccess.of("test-id", "test-secret"))

    private fun stamped(url: String, vararg headers: Pair<String, String>): Request =
        access.stamp(Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) } }.build())

    @Test
    fun `a request to staging carries both headers, HTTPS and the live socket alike`() {
        for (url in listOf("https://staging.chessfax.com/v2/games", "wss://staging.chessfax.com/v2/games/${"a".repeat(64)}/live")) {
            val request = stamped(url)
            assertEquals("test-id", request.header(StagingAccess.CLIENT_ID), url)
            assertEquals("test-secret", request.header(StagingAccess.CLIENT_SECRET), url)
        }
    }

    @Test
    fun `a request to any other host carries neither, and loses them if it had them`() {
        val others = listOf(
            "https://chessfax.com/v2/games", "https://chess-relay.yarosz.com/v2/games", "https://club.chessfax.com/",
            "https://staging.chessfax.com.example.com/", "https://x.staging.chessfax.com/", "http://10.0.2.2:8787/v2/games",
            "http://127.0.0.1:8787/", "https://example.cloudflareaccess.com/cdn-cgi/access/login",
        )
        for (url in others) {
            val request = stamped(url, StagingAccess.CLIENT_ID to "leaked", StagingAccess.CLIENT_SECRET to "leaked")
            assertNull(request.header(StagingAccess.CLIENT_ID), url)
            assertNull(request.header(StagingAccess.CLIENT_SECRET), url)
        }
    }

    @Test
    fun `a token is both halves or none, and its text shows neither`() {
        assertNull(StagingAccess.of("", ""))
        assertNull(StagingAccess.of("test-id", ""))
        assertNull(StagingAccess.of("", "test-secret"))
        assertFalse("test-id" in access.toString() || "test-secret" in access.toString())
    }

    @Test
    fun `the Relay's client stamps staging, follows no redirect to another host, and sends nothing without a token`() {
        val server = HeaderServer()
        try {
            val client = OkHttpTransport.defaultClient(access).newBuilder().dns { listOf(InetAddress.getLoopbackAddress()) }.build()
            server.redirectTo = "http://other.example:${server.port}/landed"
            val status = client.newCall(Request.Builder().url("http://staging.chessfax.com:${server.port}/v2/games").build()).execute().use { it.code }
            assertEquals(302, status, "the redirect reaches the caller")
            assertEquals(listOf("/v2/games"), server.requests.map { it.path }, "and is not followed")
            assertEquals("test-id", server.requests[0].headers[StagingAccess.CLIENT_ID.lowercase()])
            assertEquals("test-secret", server.requests[0].headers[StagingAccess.CLIENT_SECRET.lowercase()])

            server.requests.clear()
            server.redirectTo = null
            client.newCall(Request.Builder().url("http://other.example:${server.port}/v2/games").build()).execute().close()
            assertTrue(server.requests.single().headers.keys.none { it.startsWith("cf-access") }, "another host gets nothing")

            server.requests.clear()
            server.redirectTo = null
            val bare = OkHttpTransport.defaultClient(null).newBuilder().dns { listOf(InetAddress.getLoopbackAddress()) }.build()
            bare.newCall(Request.Builder().url("http://staging.chessfax.com:${server.port}/v2/games").build()).execute().close()
            assertTrue(server.requests.single().headers.keys.none { it.startsWith("cf-access") }, "no token, no headers")
        } finally {
            server.close()
        }
    }

    @Test
    fun `the live socket's upgrade to staging carries the token`() {
        val server = HeaderServer()
        try {
            val client = OkHttpTransport.defaultClient(access).newBuilder().dns { listOf(InetAddress.getLoopbackAddress()) }.build()
            val ended = CountDownLatch(1)
            client.newWebSocket(
                Request.Builder().url("ws://staging.chessfax.com:${server.port}/v2/games/${"a".repeat(64)}/live").build(),
                object : WebSocketListener() {
                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = ended.countDown()
                },
            )
            assertTrue(ended.await(5, TimeUnit.SECONDS), "the server refuses the upgrade")
            assertEquals("test-id", server.requests.single().headers[StagingAccess.CLIENT_ID.lowercase()])
            assertEquals("test-secret", server.requests.single().headers[StagingAccess.CLIENT_SECRET.lowercase()])
        } finally {
            server.close()
        }
    }

    /** A local HTTP server that records each request's path and headers, and answers 404 or a redirect. */
    private class HeaderServer {
        data class Seen(val path: String, val headers: Map<String, String>)

        private val socket = ServerSocket(0)
        val port = socket.localPort
        val requests = CopyOnWriteArrayList<Seen>()

        @Volatile var redirectTo: String? = null

        init {
            thread(isDaemon = true) {
                while (!socket.isClosed) {
                    val connection = runCatching { socket.accept() }.getOrNull() ?: break
                    connection.use {
                        val reader = it.getInputStream().bufferedReader()
                        val path = reader.readLine().orEmpty().split(" ").getOrElse(1) { "" }
                        val headers = generateSequence { reader.readLine()?.takeIf(String::isNotEmpty) }
                            .associate { line -> line.substringBefore(':').lowercase() to line.substringAfter(':').trim() }
                        requests += Seen(path, headers)
                        val location = redirectTo
                        val answer = if (location != null) "HTTP/1.1 302 Found\r\nLocation: $location\r\n" else "HTTP/1.1 404 Not Found\r\n"
                        it.getOutputStream().write("${answer}Content-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                    }
                }
            }
        }

        fun close() = socket.close()
    }
}
