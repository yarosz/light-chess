package com.yarosz.chess.correspondence

import com.yarosz.chess.relay.FakeRelay
import com.yarosz.chess.relay.Major
import com.yarosz.chess.relay.RelayClient
import com.yarosz.chess.relay.RelayRequest
import com.yarosz.chess.relay.RelayTransport
import com.yarosz.chess.relay.RequestsV3
import com.yarosz.chess.rules.Position
import com.yarosz.chess.rules.Result
import com.yarosz.chess.rules.Side
import com.yarosz.chess.rules.WinReason
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Protocol v3 on the phone (protocol.md "Versions in v3"): every request through `/v3/`, a Game of any
 * pin played on with its own pin, the rematch rows that involve this phone, and an Opponent on Chess
 * 0.7.0 ([OlderChess][com.yarosz.chess.relay.OlderChess]) on the other side of each.
 */
class ProtocolV3Test {

    private val relay = FakeRelay()

    /** What the updated phone [a] sends, with its bodies. */
    private val sent = mutableListOf<RelayRequest>()
    private val recording = { inner: RelayTransport -> RelayTransport { request -> sent += request; inner.exchange(request) } }

    private val a = Phone(relay, 1, "a", wrap = recording)
    private val seven = Phone(relay, 2, "seven", olderChess = Major.V2)
    private val b = Phone(relay, 3, "b")

    @AfterTest
    fun cleanUp() {
        listOf(a, seven, b).forEach { it.clean() }
        assertEquals(emptyList(), relay.violations)
    }

    private suspend fun started(white: Phone, black: Phone): String {
        val invite = assertNotNull(done(white.createInvite(Side.WHITE)))
        done(black.c.redeemInvite(assertNotNull(invite.invite?.code)))
        white.c.syncAll()
        return invite.gameId
    }

    private suspend fun Phone.plays(id: String, vararg uci: String) {
        for (m in uci) {
            c.syncAll()
            done(c.play(id, move(id, m)))
        }
    }

    /** Fool's mate, [white] to [black]: Black wins on its second Move. */
    private suspend fun foolsMate(id: String, white: Phone, black: Phone) {
        white.plays(id, "f2f3")
        black.plays(id, "e7e5")
        white.plays(id, "g2g4")
        black.plays(id, "d8h4")
        white.c.syncAll()
        black.c.syncAll()
        assertEquals(Result.Win(Side.BLACK, WinReason.CHECKMATE), white.log(id).game.result)
        assertEquals(Result.Win(Side.BLACK, WinReason.CHECKMATE), black.log(id).game.result)
    }

    private fun body(request: RelayRequest) = Json.parseToJsonElement(checkNotNull(request.body)).jsonObject

    @Test
    fun `a new Game is played to the end through v3 alone, with the Relay's default pin`() = runBlocking<Unit> {
        val id = started(a, b)
        assertEquals(Major.V2, a.game(id).major)
        foolsMate(id, a, b)
        assertEquals("0-1", relay.entries(id).last().result, "a v2 Game's final Move carries its result")
        assertTrue(relay.requests.all { it in RequestsV3.listed }, "${relay.requests.filter { it !in RequestsV3.listed }}")
        assertTrue(sent.none { it.path.contains(id) || it.path.contains('?') })
        val create = body(sent.first { it.path == "/v3/games" })
        assertEquals("3.0", create.getValue("v").jsonPrimitive.content)
        assertTrue("gameV" !in create, "a new Game asks for no pin: $create")
        assertTrue(sent.filter { it.path == "/v3/events" }.all { body(it).getValue("v").jsonPrimitive.content == "2.0" }, "every append carries the pin")
    }

    @Test
    fun `a v2 Game Chess 0_7_0 started is played on through v3 against it, each phone on its own requests`() = runBlocking<Unit> {
        val id = started(seven, a)
        assertEquals(Major.V2, a.game(id).major)
        foolsMate(id, seven, a)
        assertTrue(relay.entries(id).all { it.v == "2.0" })
        assertTrue(sent.all { it.path.startsWith("/v3/") || it.path == "/health" }, "the updated phone: ${sent.map { it.path }.toSet()}")
        assertTrue(relay.requests.any { it == "POST /v2/games/$id/events" }, "0.7.0 still names the Game in the path")
    }

    @Test
    fun `a v2 Game started before the update goes on through v3 with its pin`() = runBlocking<Unit> {
        val updated = Phone(relay, 4, "updated", createsOn = Major.V2, wrap = recording)
        try {
            val id = started(updated, seven)
            assertTrue(relay.requests.first().startsWith("POST /v2/games"), "created on 0.7.0")
            sent.clear()
            foolsMate(id, updated, seven)
            assertEquals(Major.V2, updated.game(id).major)
            assertTrue(sent.isNotEmpty() && sent.all { it.path.startsWith("/v3/") || it.path == "/health" }, "${sent.map { it.path }.toSet()}")
        } finally {
            updated.clean()
        }
    }

    @Test
    fun `the updated phone's rematch of a v2 Game keeps 2_0, and Chess 0_7_0 joins it through v2`() = runBlocking<Unit> {
        val id = started(seven, a)
        foolsMate(id, seven, a)
        done(a.c.offerRematch(id))
        val create = body(sent.last { it.path == "/v3/games" })
        assertEquals("2.0", create.getValue("gameV").jsonPrimitive.content)
        assertEquals("token", create.getValue("invite").jsonPrimitive.content)
        val rematch = a.log(id).rematch!!.ref.gameId
        assertEquals(Major.V2, a.game(rematch).major)
        seven.c.syncAll()
        val joined = assertNotNull(done(seven.c.acceptRematch(id)))
        assertEquals(Major.V2, joined.major)
        assertEquals("POST /v2/games/$rematch/join", relay.requests.last { it.endsWith("/join") })
        a.plays(rematch, "e2e4")
        seven.c.syncAll()
        assertEquals(1, seven.log(rematch).game.ply, "0.7.0 reads the 2.0 entry the updated phone sent through v3")
    }

    @Test
    fun `Chess 0_7_0's rematch is joined through v3`() = runBlocking<Unit> {
        val id = started(seven, a)
        foolsMate(id, seven, a)
        done(seven.c.offerRematch(id))
        val rematch = seven.log(id).rematch!!.ref.gameId
        a.c.syncAll()
        val joined = assertNotNull(done(a.c.acceptRematch(id)))
        assertEquals(rematch, joined.gameId)
        assertEquals(Major.V2, joined.major)
        assertEquals("POST /v3/games/join", relay.requests.last { it.endsWith("/join") })
        assertEquals(rematch, body(sent.last { it.path == "/v3/games/join" }).getValue("gameId").jsonPrimitive.content)
    }

    @Test
    fun `after the flip a new Game is 3_0 and keeps it in a rematch, and a 2_0 Game's rematch stays 2_0`() = runBlocking<Unit> {
        val old = started(a, b)
        relay.majors = listOf(1, 3)
        foolsMate(old, a, b)
        done(a.c.offerRematch(old))
        assertEquals(Major.V2, a.game(a.log(old).rematch!!.ref.gameId).major, "PV32: a rematch never moves a pair to a new pin")

        val id = started(a, b)
        assertEquals(Major.V3, a.game(id).major)
        foolsMate(id, a, b)
        assertTrue(relay.entries(id).all { it.v == "3.0" })
        assertEquals("0-1", relay.entries(id).last().result, "a 3.0 Game has v2's rules")
        done(b.c.offerRematch(id))
        val rematch = b.log(id).rematch!!.ref.gameId
        assertEquals(Major.V3, b.game(rematch).major)
        a.c.syncAll()
        assertEquals(Major.V3, assertNotNull(done(a.c.acceptRematch(id))).major)
    }

    @Test
    fun `Find an opponent pairs the updated phone with Chess 0_7_0 in a 2_0 Game both play`() = runBlocking<Unit> {
        assertEquals(null, done(seven.c.findOpponent(3)), "0.7.0's Ticket waits, opened through v2")
        val game = assertNotNull(done(a.c.findOpponent(3)), "the updated phone's Ticket, opened through v3, pairs with it")
        assertEquals(Major.V2, game.major)
        seven.c.syncAll()
        assertEquals(game.seat.side.opponent, seven.game(game.gameId).seat.side)
        val white = if (game.seat.side == Side.WHITE) a else seven
        white.plays(game.gameId, "e2e4")
        val black = if (white === a) seven else a
        black.c.syncAll()
        assertEquals(1, black.log(game.gameId).game.ply)
        assertEquals(listOf("POST /v2/match", "POST /v3/match"), relay.requests.filter { it.endsWith("/match") && it.startsWith("POST") })
    }

    /** correspondence.json as Chess 0.7.0 wrote it: White's Seat of [id], started, with e2e4 saved and not yet sent. */
    private fun v070(id: String, pin: String, secret: String, startedAt: Long): String {
        val after = Position.START.play(checkNotNull(Position.START.moveFromUci("e2e4"))).digest
        return """{"schemaVersion":1,"games":[{"gameId":"$id","seat":{"side":"white","secret":"$secret"},"v":"$pin","daysPerMove":3,
            "label":"ABCD-EFGH","invite":null,"startedAt":$startedAt,"entries":[],
            "pending":{"v":"$pin","seq":1,"ply":1,"kind":"move","uci":"e2e4","end":null,"hash":"$after","rematch":null,"result":null},
            "rolledBack":null,"halt":null,"serverTime":$startedAt,"closedAt":null,"rematchOf":null,"drawOfferHeld":false,"relayDeadline":null}],
            "clockOffset":0,"seats":[],"ticket":null,"noticeShown":true}"""
    }

    @Test
    fun `a Pending Entry in a file Chess 0_7_0 wrote goes through v3 with its Game's pin`() = runBlocking<Unit> {
        val six = Phone(relay, 5, "six", olderChess = Major.V1)
        val dir = Files.createTempDirectory("v070").toFile()
        try {
            for ((white, pin) in listOf(seven to "2.0", six to "1.0")) {
                val id = started(white, b)
                val game = white.game(id)
                assertEquals(pin, game.v)
                File(dir, CorrespondenceStore.FILE).writeText(v070(id, pin, game.seat.secret, checkNotNull(game.startedAt)))
                sent.clear()
                val updated = Correspondence(RelayClient(recording(relay)), CorrespondenceStore(dir)) { relay.now }
                assertEquals("e2e4", updated.game(id)?.pending?.uci, "the file reads, its Pending Entry kept")
                updated.syncAll()
                val append = body(sent.single { it.path == "/v3/events" })
                assertEquals(pin, append.getValue("v").jsonPrimitive.content, "the append carries the Game's pin")
                assertEquals(id, append.getValue("gameId").jsonPrimitive.content)
                assertEquals(listOf("e2e4" to pin), relay.entries(id).map { it.uci to it.v })
                assertEquals(null, updated.game(id)?.pending)
            }
        } finally {
            six.clean()
            dir.deleteRecursively()
        }
    }
}
