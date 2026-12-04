package com.yarosz.chess.correspondence

import com.yarosz.chess.relay.Major
import java.io.File
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * The Log code (decision log PV39, docs/protocol.md "Log code"): three words of the EFF short word
 * list 1 from the first 40 bits of a Log Entry's `game`. The vectors are the ones the public page
 * passes too.
 */
class LogCodeTest {
    private val bytes = File("src/main/assets/${LogCodes.ASSET}").readBytes()
    private val codes = checkNotNull(LogCodes.parse(bytes)) { "the committed word list" }

    @Test
    fun `the committed word list is the EFF short word list 1, byte for byte`() {
        val sha = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        assertEquals("8f5ca830b8bffb6fe39c9736c024a00a6a6411adb3f83a9be8bfeeb6e067ae69", sha)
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
        assertEquals("3aef130f1bc12b823d883aea278bcd4561e0aff4cfa062f3d14f150da672a43b", LogCodes.game("Vq3kR8wLx2NfT6yHc0PzaJ"))
        val game = "3aef130f1bc12b823d883aea278bcd4561e0aff4cfa062f3d14f150da672a43b"
        assertEquals(253_119_106_843L, LogCodes.n40(game))
        assertEquals(612_355_867L, LogCodes.n(game))
        assertEquals(listOf(364, 752, 1051), LogCodes.indices(game))
        assertEquals("ebay paper spout", codes.of("Vq3kR8wLx2NfT6yHc0PzaJ"))

        val other = "e6c07409a91eae9529c85d1961a3d90880d9f084369ea892d132b5f977595d72"
        assertEquals(other, LogCodes.game("Vq3kR8wLx2NfT6yHc0PzaK"))
        assertEquals(listOf(378, 347, 761), LogCodes.indices(other))
        assertEquals("elves duct penny", codes.of("Vq3kR8wLx2NfT6yHc0PzaK"))
    }

    @Test
    fun `the edge vectors, at 0, at 1296 cubed less one, and wrapping at 1296 cubed`() {
        fun hex(n40: Long) = n40.toString(16).padStart(10, '0') + "0".repeat(54)
        val cube = 1296L * 1296 * 1296
        assertEquals(2_176_782_336L, cube)
        assertEquals(listOf(0, 0, 0), LogCodes.indices(hex(0)))
        assertEquals("acid acid acid", codes.forGame(hex(0)))
        assertEquals(listOf(1295, 1295, 1295), LogCodes.indices(hex(cube - 1)))
        assertEquals("zoom zoom zoom", codes.forGame(hex(cube - 1)))
        assertEquals(listOf(0, 0, 0), LogCodes.indices(hex(cube)))
        assertEquals("acid acid acid", codes.forGame(hex(cube)))
        // The largest 40-bit value, and only the first 10 hex characters count.
        assertEquals(LogCodes.n("ffffffffff" + "0".repeat(54)), LogCodes.n("ffffffffff" + "f".repeat(54)))
        assertEquals((1L shl 40) - 1 - cube * 505, LogCodes.n("ffffffffff" + "0".repeat(54)))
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
            assertNull(codes.of(scenes.finished(major = Major.V1)), "a v1 Game is never published (PV5)")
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

        private fun phone(major: Major) = Phone(relay, ++seed, "logcode$seed", major = major).also(phones::add)

        private fun started(major: Major): Triple<Phone, Phone, String> = kotlinx.coroutines.runBlocking {
            val a = phone(major)
            val b = phone(major)
            val invite = checkNotNull((a.c.createInvite(com.yarosz.chess.rules.Side.WHITE, 3) as Delivery.Done).game)
            b.c.redeemInvite(checkNotNull(invite.invite?.code))
            a.c.syncAll()
            Triple(a, b, invite.gameId)
        }

        /** White's view once it played [moves] Moves (e4, then Nf3) and resigned. */
        fun finished(major: Major = Major.CURRENT, moves: Int = 1): CorrespondenceGame = kotlinx.coroutines.runBlocking {
            val (a, _, id) = started(major)
            if (moves >= 1) a.c.play(id, a.move(id, "e2e4"))
            a.c.resign(id)
            a.game(id)
        }

        fun playing(): CorrespondenceGame = kotlinx.coroutines.runBlocking {
            val (a, _, id) = started(Major.CURRENT)
            a.c.play(id, a.move(id, "e2e4"))
            a.game(id)
        }

        fun waiting(): CorrespondenceGame = kotlinx.coroutines.runBlocking {
            checkNotNull((phone(Major.CURRENT).c.createInvite(com.yarosz.chess.rules.Side.BLACK, 7) as Delivery.Done).game)
        }
    }
}
