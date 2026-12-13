package com.yarosz.chess.relay

import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A test server on 127.0.0.1, at a port free there. The tests dial 127.0.0.1: a wildcard
 * `ServerSocket(0)` binds with SO_REUSEADDR, so on macOS it can share its port with another
 * process's 127.0.0.1 listener, which then takes every connection (and answers it, a 404).
 */
fun loopbackServer(): ServerSocket = ServerSocket(0, 50, InetAddress.getLoopbackAddress())

class LoopbackServerTest {
    @Test
    fun `every test server binds 127_0_0_1, not every address`() {
        val sources = File("src/test/kotlin").walkTopDown().filter { it.extension == "kt" && it.name != "LoopbackServer.kt" }.toList()
        val wildcard = sources.flatMap { f ->
            f.readLines().withIndex().filter { (_, line) -> WILDCARD.containsMatchIn(line) }.map { (i, line) -> "${f.name}:${i + 1}: ${line.trim()}" }
        }
        assertEquals(emptyList(), wildcard, "use loopbackServer()")
    }

    @Test
    fun `the server is on loopback`() = loopbackServer().use { assertEquals(InetAddress.getLoopbackAddress(), it.inetAddress) }

    private companion object {
        val WILDCARD = Regex("""\bServerSocket\(\s*0\s*\)""")
    }
}
