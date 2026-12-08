package com.yarosz.chess.correspondence

import com.yarosz.chess.relay.Major
import java.io.File
import java.security.MessageDigest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * The Log code (decision log PV39, protocol/protocol.md "Log code"): three words of the EFF short word
 * list 1 from the first 40 bits of a Log Entry's `game`. The vectors and the word list are protocol/'s,
 * which the public page passes too.
 */
class LogCodeTest {
    private val bytes = File("src/main/assets/${LogCodes.ASSET}").readBytes()
    private val codes = checkNotNull(LogCodes.parse(bytes)) { "the committed word list" }

    /** protocol/vectors/log-code.json, the vectors the public page passes too (PV42). */
    private val vectors = Json.parseToJsonElement(File("../protocol/vectors/log-code.json").readText()).jsonObject

    private fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.content
    private fun JsonObject.long(key: String) = getValue(key).jsonPrimitive.long
    private fun JsonObject.ints(key: String) = getValue(key).jsonArray.map { it.jsonPrimitive.int }

    @Test
    fun `the phone's word list is protocol's, byte for byte, and that is the EFF short word list 1`() {
        assertContentEquals(File("../protocol/${vectors.text("wordList")}").readBytes(), bytes, "tool/src/main/assets/${LogCodes.ASSET} differs from protocol/")
        val sha = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        assertEquals("8f5ca830b8bffb6fe39c9736c024a00a6a6411adb3f83a9be8bfeeb6e067ae69", sha)
        assertEquals(vectors.text("wordListSha256"), sha)
        assertEquals(LogCodes.SHA256, sha)
        val lines = bytes.decodeToString().split('\n')
        assertEquals(LogCodes.SIZE + 1, lines.size, "1,296 lines, each ending in LF")
        assertEquals("", lines.last())
        assertEquals("1111\tacid", lines.first())
        assertEquals("6666\tzoom", lines[LogCodes.SIZE - 1])
    }

    @Test
    fun `a list that is not the pinned one gives no codes`() {
        assertNull(LogCodes.parse(bytes.copyOf(bytes.size - 1)))
        assertNull(LogCodes.parse(bytes.decodeToString().replace("acid", "acia").encodeToByteArray()))
    }

    @Test
    fun `the vectors`() {
        val cases = vectors.getValue("cases").jsonArray.map { it.jsonObject }
        assertEquals(2, cases.size)
        for (case in cases) {
            val game = case.text("game")
            assertEquals(game, LogCodes.game(case.text("gameId")))
            assertEquals(case.long("n40"), LogCodes.n40(game))
            assertEquals(case.long("n"), LogCodes.n(game))
            assertEquals(case.ints("indices"), LogCodes.indices(game))
            assertEquals(case.text("code"), codes.of(case.text("gameId")))
        }
        assertEquals("ebay paper spout", codes.of("Vq3kR8wLx2NfT6yHc0PzaJ"))
    }

    @Test
    fun `the edge vectors, at 0, at 1296 cubed less one, wrapping at 1296 cubed, and the largest 40-bit value`() {
        assertEquals(2_176_782_336L, 1296L * 1296 * 1296)
        val edges = vectors.getValue("edges").jsonArray.map { it.jsonObject }
        assertEquals(4, edges.size)
        for (edge in edges) {
            val game = edge.text("game")
            assertEquals(edge.long("n40"), LogCodes.n40(game), edge.text("name"))
            assertEquals(edge.long("n"), LogCodes.n(game), edge.text("name"))
            assertEquals(edge.ints("indices"), LogCodes.indices(game), edge.text("name"))
            assertEquals(edge.text("code"), codes.forGame(game), edge.text("name"))
        }
        // Only the first 10 hex characters count.
        assertEquals(LogCodes.n("ffffffffff" + "0".repeat(54)), LogCodes.n("ffffffffff" + "f".repeat(54)))
    }

    @Test
    fun `a code is three lowercase words of the list, separated by single spaces`() {
        val words = bytes.decodeToString().lines().filter { it.isNotEmpty() }.map { it.substringAfter('\t') }.toSet()
        for (i in 0 until 200) {
            val code = codes.of("game-$i")
            val parts = code.split(' ')
            assertEquals(3, parts.size, code)
            for (p in parts) assertEquals(true, p in words && p == p.lowercase(), code)
        }
    }

    /** PV5, PV6: only a finished v2 Game with at least one Move is in the Public Log, so only it has a code. */
    @Test
    fun `only a finished v2 Game with at least one Move has a code`() {
        val scenes = Scenes()
        try {
            val finished = scenes.finished()
            assertEquals(Stage.OVER, finished.stage)
            assertEquals(codes.of(finished.gameId), codes.of(finished))
            assertNull(codes.of(scenes.finished(createsOn = Major.V1)), "a v1 Game is never published (PV5)")
            assertNull(codes.of(scenes.finished(moves = 0)), "a Game that ends before White's first Move is not (PV6)")
            assertNull(codes.of(scenes.playing()), "a Game still being played")
            assertNull(codes.of(scenes.waiting()), "an invite")
        } finally {
            scenes.clean()
        }
    }

    private class Scenes {
        val relay = com.yarosz.chess.relay.FakeRelay()
        private val phones = mutableListOf<Phone>()
        private var seed = 700

        fun clean() = phones.forEach(Phone::clean)

        private fun phone(createsOn: Major? = null) = Phone(relay, ++seed, "logcode$seed", createsOn = createsOn).also(phones::add)

        private fun started(createsOn: Major?): Triple<Phone, Phone, String> = kotlinx.coroutines.runBlocking {
            val a = phone(createsOn)
            val b = phone()
            val invite = checkNotNull((a.createInvite(com.yarosz.chess.rules.Side.WHITE, 3) as Delivery.Done).game)
            b.c.redeemInvite(checkNotNull(invite.invite?.code))
            a.c.syncAll()
            Triple(a, b, invite.gameId)
        }

        /** White's view once it played [moves] Moves (e4, then Nf3) and resigned. */
        fun finished(createsOn: Major? = null, moves: Int = 1): CorrespondenceGame = kotlinx.coroutines.runBlocking {
            val (a, _, id) = started(createsOn)
            if (moves >= 1) a.c.play(id, a.move(id, "e2e4"))
            a.c.resign(id)
            a.game(id)
        }

        fun playing(): CorrespondenceGame = kotlinx.coroutines.runBlocking {
            val (a, _, id) = started(null)
            a.c.play(id, a.move(id, "e2e4"))
            a.game(id)
        }

        fun waiting(): CorrespondenceGame = kotlinx.coroutines.runBlocking {
            checkNotNull((phone().c.createInvite(com.yarosz.chess.rules.Side.BLACK, 7) as Delivery.Done).game)
        }
    }
}
