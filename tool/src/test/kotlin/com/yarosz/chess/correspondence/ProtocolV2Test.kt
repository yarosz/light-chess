package com.yarosz.chess.correspondence

import com.yarosz.chess.FriendButton
import com.yarosz.chess.FriendStrip
import com.yarosz.chess.Reach
import com.yarosz.chess.UiCopy
import com.yarosz.chess.relay.Ended
import com.yarosz.chess.relay.ErrorBody
import com.yarosz.chess.relay.ErrorCode
import com.yarosz.chess.relay.FakeRelay
import com.yarosz.chess.relay.GameView
import com.yarosz.chess.relay.InviteCodes
import com.yarosz.chess.relay.Major
import com.yarosz.chess.relay.Protocol
import com.yarosz.chess.relay.RelayClient
import com.yarosz.chess.relay.RelayRequest
import com.yarosz.chess.relay.RelayResponse
import com.yarosz.chess.relay.RelayTransport
import com.yarosz.chess.relay.TimeControl
import com.yarosz.chess.relay.Weather
import com.yarosz.chess.rules.Position
import com.yarosz.chess.rules.Result
import com.yarosz.chess.rules.Side
import com.yarosz.chess.rules.WinReason
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking

/**
 * Protocol v2 on the phone (protocol/protocol.md "v2.0"): the typed Time Control, losing on time from
 * `ended` and `time_up` with no claim, `result` on the final Move, Find an opponent, the one-time
 * notice, and the Games an older Chess created, which keep speaking v1.
 */
class ProtocolV2Test {

    private val relay = FakeRelay()
    private val a = Phone(relay, 1, "a")
    private val b = Phone(relay, 2, "b")
    private val day = Protocol.DAY_MS

    @AfterTest
    fun cleanUp() {
        a.clean()
        b.clean()
    }

    private suspend fun started(white: Phone = a, black: Phone = b, days: Int = 3): String {
        val invite = assertNotNull(done(white.c.createInvite(Side.WHITE, days)))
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

    // ---- The wire ------------------------------------------------------------------------------

    @Test
    fun `v2 bodies read, and a Time Control of an unknown kind reads as Unknown`() {
        val view = Protocol.json.decodeFromString(
            GameView.serializer(),
            """{ "v": "2.0", "gameId": "g", "status": "closed", "side": "white",
              "timeControl": { "kind": "correspondence", "days": 3 },
              "createdAt": 1, "startedAt": 1, "inviteExpiresAt": null, "latestSeq": 1, "latestPly": 1,
              "openDrawBy": null, "deadline": null, "ended": { "reason": "time", "side": "black" },
              "rematch": null, "serverTime": 2, "entries": [] }""",
        )
        assertEquals(TimeControl.Correspondence(3), view.control)
        assertEquals(Ended("time", Side.BLACK), view.ended)
        assertEquals(Side.BLACK, view.ended?.ranOut)
        assertNull(Ended("resignation", Side.BLACK).ranOut)
        val live = Protocol.json.decodeFromString(TimeControl.serializer(), """{ "kind": "live", "base": 300, "increment": 5 }""")
        assertEquals(TimeControl.Unknown("live"), live)
        assertEquals(TimeControl.Unknown("correspondence"), Protocol.json.decodeFromString(TimeControl.serializer(), """{ "kind": "correspondence", "days": 2 }"""))
        assertEquals("""{"kind":"correspondence","days":7}""", Protocol.json.encodeToString(TimeControl.serializer(), TimeControl.Correspondence(7)))
        val timeUp = Protocol.json.decodeFromString(ErrorBody.serializer(), """{ "error": { "code": "time_up", "message": "", "deadline": 9, "side": "white" } }""").error
        assertEquals(ErrorCode.TIME_UP, ErrorCode.of(timeUp.code))
        assertEquals(Side.WHITE, timeUp.side)
        assertEquals("1-0", Protocol.resultText(Result.Win(Side.WHITE, WinReason.CHECKMATE)))
        assertEquals("1/2-1/2", Protocol.resultText(Result.Draw(com.yarosz.chess.rules.DrawReason.STALEMATE)))
    }

    @Test
    fun `a Game whose Time Control the phone doesn't know stops as Update Chess`() = runBlocking<Unit> {
        // The Relay as a later Chess would see it: every Time Control it answers is live.
        val later = { inner: RelayTransport ->
            RelayTransport { request ->
                val response = inner.exchange(request)
                RelayResponse(response.status, response.body.replace(""""kind":"correspondence","days":3""", """"kind":"live","base":300,"increment":5"""), response.retryAfter)
            }
        }
        val c = Phone(relay, 3, "c", wrap = later)
        try {
            val invite = assertNotNull(done(a.c.createInvite(Side.WHITE)))
            refused(c.c.redeemInvite(invite.invite!!.code!!), Refusal.NEEDS_UPDATE)
            // The Relay gave the Seat: the redeem is kept, holds its slot, and the job doesn't retry it.
            val kept = c.c.seats.single()
            assertTrue(kept.needsUpdate)
            assertFalse(c.c.syncAll().retry)
            assertEquals(UiCopy.friendRow(InviteCodes.display(invite.invite!!.code!!), UiCopy.UPDATE_CHESS), com.yarosz.chess.FriendRows.of(c.c.games, c.c.seats, relay.now).single().text)
            // An updated Chess over the same file sends the same redeem and gets the same Seat.
            val updated = Correspondence(RelayClient(c.transport), c.store) { relay.now }
            val seated = assertNotNull(done(updated.redeemInvite(invite.invite!!.code!!)))
            assertEquals(kept.secret, seated.seat.secret)
            assertTrue(updated.seats.isEmpty())
            val id = started()
            val d = Phone(relay, 4, "d", wrap = later)
            d.store.save(b.c.let { CorrespondenceData(games = it.games) })
            d.restart()
            d.c.syncAll()
            assertEquals(HaltReason.NEEDS_UPDATE, d.game(id).halt?.reason)
            assertEquals(UiCopy.UPDATE_CHESS, FriendStrip.of(d.game(id), relay.now).status)
            d.clean()
        } finally {
            c.clean()
        }
    }

    // ---- Every new Game is v2; an old one keeps its major ---------------------------------------

    @Test
    fun `a new Game, a code and a rematch are v2, and the final Move carries its result`() = runBlocking<Unit> {
        val id = started()
        assertEquals(Major.V2, a.game(id).major, "the Relay's default pin while it serves major 2")
        assertTrue(relay.requests.any { it.startsWith("POST /v3/games") })
        assertTrue(relay.requests.none { it.contains("/v1/") || it.contains("/v2/") })
        a.plays(id, "f2f3")
        b.plays(id, "e7e5")
        a.plays(id, "g2g4")
        b.plays(id, "d8h4")
        a.c.syncAll()
        val last = relay.entries(id).last()
        assertEquals(true, last.end)
        assertEquals("0-1", last.result)
        assertEquals(Result.Win(Side.BLACK, WinReason.CHECKMATE), a.log(id).game.result)
        done(a.c.offerRematch(id))
        assertEquals(Major.V2, a.game(a.log(id).rematch!!.ref.gameId).major, "a rematch of a v2 Game stays v2")
    }

    @Test
    fun `a final Move whose result disagrees with the rules core is Out of sync`() = runBlocking<Unit> {
        val id = started()
        a.plays(id, "f2f3")
        b.plays(id, "e7e5")
        a.plays(id, "g2g4")
        b.plays(id, "d8h4")
        relay.rewrite(id, 4) { it.copy(result = "1/2-1/2") }
        a.c.syncAll()
        assertEquals(HaltReason.OUT_OF_SYNC, a.game(id).halt?.reason)
    }

    @Test
    fun `a v1 Game Chess 0_6_x created is redeemed and played through v3, and still claims, with late Moves accepted`() = runBlocking<Unit> {
        val old = Phone(relay, 5, "old", olderChess = Major.V1)
        try {
            val id = started(white = old, black = b, days = 1)
            assertEquals(Major.V1, b.game(id).major, "the code of a v1 Game seats it at once, with its own pin")
            assertEquals(listOf("POST /v3/invites/redeem"), relay.requests.filter { "redeem" in it }, "one redeem, no retry on another major")
            old.plays(id, "e2e4")
            relay.now += day + 1
            // R3: a late Move is still accepted on v1, and nothing ends the Game but a claim.
            b.plays(id, "e7e5")
            relay.now += day + 1
            b.c.syncAll()
            assertEquals(Stage.ACTIVE, b.game(id).stage)
            done(b.c.claimTimeout(id))
            assertEquals(Result.Win(Side.BLACK, WinReason.TIME), b.log(id).game.result)
            assertTrue(relay.entries(id).all { it.v == "1.0" }, "every entry carries the Game's pin, whoever sent it")
            old.c.syncAll()
            assertEquals(b.log(id).game.result, old.log(id).game.result, "Chess 0.6.x reads the Game the updated phone ended")
        } finally {
            old.clean()
        }
    }

    @Test
    fun `a rematch of a v1 Game is pinned 2_0, which Chess 0_6_x can't join, and its own rematch is v1, joined through v3`() = runBlocking<Unit> {
        val old = Phone(relay, 5, "old", olderChess = Major.V1)
        try {
            val id = started(white = old, black = b)
            old.plays(id, "e2e4")
            b.c.syncAll()
            done(b.c.resign(id))
            old.c.syncAll()
            done(b.c.offerRematch(id))
            val offered = b.game(b.log(id).rematch!!.ref.gameId)
            assertEquals(Major.V2, offered.major, "a v3 client cannot create a v1 Game: the rematch gets the default pin")
            old.c.syncAll()
            refused(old.c.acceptRematch(id), Refusal.NEEDS_UPDATE)
            assertEquals("Update Chess", UiCopy.refusal(Refusal.NEEDS_UPDATE), "what Chess 0.6.x shows")

            // The other way: Chess 0.6.x offers, and the updated phone joins its v1 Game through /v3/ at once.
            val second = started(white = old, black = b)
            done(old.c.resign(second))
            b.c.syncAll()
            done(old.c.offerRematch(second))
            val rematch = old.game(old.log(second).rematch!!.ref.gameId)
            assertEquals(Major.V1, rematch.major)
            b.c.syncAll()
            val joined = assertNotNull(done(b.c.acceptRematch(second)))
            assertEquals(Major.V1, joined.major)
            assertEquals(
                listOf("POST /v1/games/${offered.gameId}/join", "POST /v3/games/join"),
                relay.requests.filter { it.endsWith("/join") },
                "0.6.x's refused join, then the updated phone's one join, with no retry on another major",
            )
        } finally {
            old.clean()
        }
    }

    @Test
    fun `a Game that ends keeps its end time when a contactOffer arrives after it`() = runBlocking<Unit> {
        val id = started()
        a.plays(id, "e2e4")
        b.c.syncAll()
        done(b.c.resign(id))
        val ended = relay.entries(id).last().serverTime
        relay.now += 3_600_000
        val after = a.log(id).game.position.digest
        relay.tamper(id) { seq, gameId, now -> com.yarosz.chess.relay.LogEntry("2.0", gameId, seq, 1, Side.WHITE, "contactOffer", hash = after, serverTime = now) }
        a.c.syncAll()
        b.c.syncAll()
        assertNull(a.game(id).halt)
        assertEquals(ended, a.game(id).closedAt)
        assertEquals(ended, b.game(id).closedAt)
    }

    // ---- Losing on time (option B) -------------------------------------------------------------

    @Test
    fun `a v2 Game ends on time from ended, lost by the side that ran out, with no claim`() = runBlocking<Unit> {
        val id = started(days = 1)
        a.plays(id, "e2e4")
        relay.now += day + 1
        assertEquals(UiCopy.TIME_IS_UP, FriendStrip.of(a.game(id), relay.now).status)
        assertTrue(FriendStrip.of(a.game(id), relay.now).buttons.isEmpty(), "no claim on v2")
        refused(a.c.claimTimeout(id), Refusal.NOT_ALLOWED)
        a.c.syncAll()
        b.c.syncAll()
        val lost = Result.Win(Side.WHITE, WinReason.TIME)
        assertEquals(lost, a.log(id).game.result)
        assertEquals(lost, b.log(id).game.result)
        assertNull(a.game(id).halt)
        assertNull(b.game(id).halt)
        assertEquals("You lost on time", FriendStrip.of(b.game(id), relay.now).status)
        assertEquals(Stage.OVER, a.game(id).stage)
        // PV36: the first phone to read the close reports the Result; the other reads it and agrees.
        assertEquals(listOf(Side.WHITE), timeResults(id).map { it.side })
        assertEquals("1-0", relay.timeResult(id))
        assertNull(b.game(id).pending)
        // A rematch offer after a close by time replays with the time loss before it.
        done(a.c.offerRematch(id))
        b.c.syncAll()
        b.restart()
        assertEquals(lost, b.log(id).game.result)
        assertEquals(Side.WHITE, b.log(id).rematch?.offeredBy)
    }

    @Test
    fun `a Move sent after the Deadline gets time_up and the Game is lost on time`() = runBlocking<Unit> {
        val id = started(days = 1)
        a.plays(id, "e2e4")
        b.c.syncAll()
        relay.now += day + 1
        refused(b.c.play(id, b.move(id, "e7e5")), Refusal.TIME_UP)
        assertNull(b.game(id).pending)
        assertEquals(Result.Win(Side.WHITE, WinReason.TIME), b.log(id).game.result)
        // The late Move was never stored; the phone's report of the time loss was, right after.
        assertEquals(listOf("move", "timeResult"), relay.entries(id).map { it.kind })
        assertEquals("1-0", relay.timeResult(id))
    }

    private fun timeResults(id: String) = relay.entries(id).filter { it.kind == "timeResult" }

    /** A transport that drops the next [offline] appends unsent and loses the next [lost] appends' answers. */
    private class AppendFaults(var offline: Int = 0, var lost: Int = 0) {
        var appends = 0
            private set

        fun wrap(inner: RelayTransport) = RelayTransport { request ->
            val append = request.method == "POST" && request.path.endsWith("/events")
            if (append && offline > 0) {
                offline--
                throw java.io.IOException("offline")
            }
            val response = inner.exchange(request)
            if (append) appends++
            if (append && lost > 0) {
                lost--
                throw java.io.IOException("the response was lost")
            }
            response
        }
    }

    /**
     * UCI Moves from the start after which Black has only its king and White, with more, is to move:
     * found by a seeded search (White captures when it can, Black avoids capturing), so no line is
     * typed by hand.
     */
    private fun loneBlackKing(): List<String> {
        for (seed in 1..500) {
            val random = kotlin.random.Random(seed)
            var game = com.yarosz.chess.rules.Game.of()
            while (!game.isOver && game.ply < 600) {
                val position = game.position
                val bare = position.pieces.all { (_, piece) -> piece.side == Side.WHITE || piece.type == com.yarosz.chess.rules.PieceType.KING }
                if (bare && position.sideToMove == Side.WHITE) return game.moves.map { it.uci }
                val legal = position.legalMoves
                val captures = legal.filter { position.pieceAt(it.to) != null }
                val pick = if (position.sideToMove == Side.WHITE) captures.ifEmpty { legal } else (legal - captures.toSet()).ifEmpty { legal }
                game += pick.random(random)
            }
        }
        error("no seed reached a lone Black king")
    }

    @Test
    fun `White running out against Black's lone king is a draw, reported and shown as one (PV36, V4)`() = runBlocking<Unit> {
        val id = started(days = 1)
        for ((i, uci) in loneBlackKing().withIndex()) {
            val phone = if (i % 2 == 0) a else b
            phone.c.syncAll()
            done(phone.c.play(id, phone.move(id, uci)))
        }
        b.c.syncAll()
        relay.now += day + 1
        b.c.syncAll()
        a.c.syncAll()
        val drawn = Result.Draw(com.yarosz.chess.rules.DrawReason.INSUFFICIENT_MATERIAL)
        assertEquals(drawn, a.log(id).game.result)
        assertEquals(drawn, b.log(id).game.result)
        assertEquals("1/2-1/2", relay.timeResult(id))
        assertEquals(listOf(Side.BLACK), timeResults(id).map { it.side })
        assertNull(a.game(id).halt)
        // The copy a v1 Timeout Claim with a lone king already shows.
        assertEquals(UiCopy.friendResult(drawn, Side.WHITE), FriendStrip.of(a.game(id), relay.now).status)
        assertEquals("Draw: dead position", FriendStrip.of(b.game(id), relay.now).status)
    }

    @Test
    fun `the phone sends one timeResult, kept until the Relay has it through a lost answer`() = runBlocking<Unit> {
        val faults = AppendFaults()
        val w = Phone(relay, 5, "w", wrap = faults::wrap)
        try {
            val id = started(white = w)
            w.plays(id, "e2e4")
            faults.offline = 1
            faults.lost = 1
            relay.now += 3 * day + 1
            assertTrue(w.c.syncAll().retry)
            val waiting = assertNotNull(w.game(id).pending)
            assertEquals("timeResult", waiting.kind)
            assertEquals("1-0", waiting.result)
            // The user never made it: the screen shows the Result, not "Not sent".
            assertEquals("You won on time", FriendStrip.of(w.game(id), relay.now).status)
            w.restart()
            assertEquals(waiting, w.game(id).pending, "saved before it was sent")
            w.c.syncAll()
            w.c.syncAll()
            assertNull(w.game(id).pending)
            assertEquals(1, timeResults(id).size)
            assertEquals("1-0", relay.timeResult(id))
            // The closed Game is still read (the 48 hours run from the close), and the read finds it stored.
            assertEquals(2, faults.appends, "the Move and the timeResult whose answer was lost, with no retry")
            b.c.syncAll()
            assertNull(b.game(id).halt)
            assertNull(b.game(id).pending)
            assertEquals(1, timeResults(id).size)
        } finally {
            w.clean()
        }
    }

    @Test
    fun `a rematch tapped while the phone's timeResult waits sends it first, and with no answer says so (PV41)`() = runBlocking<Unit> {
        val faults = AppendFaults()
        val w = Phone(relay, 5, "w", wrap = faults::wrap)
        try {
            val id = started(white = w)
            w.plays(id, "e2e4")
            relay.now += 3 * day + 1
            faults.offline = 2
            w.c.syncAll()
            assertEquals("timeResult", w.game(id).pending?.kind)
            assertEquals(1, faults.offline, "one try in the sync")
            val refused = w.c.offerRematch(id)
            assertEquals(Delivery.Refused(Refusal.OFFLINE, w.game(id)), refused)
            assertEquals(0, faults.offline, "the rematch sent the timeResult first: an unanswered request, not one never made")
            assertTrue(w.c.offerRematch(id) is Delivery.Done)
            assertEquals(listOf("move", "timeResult", "rematchOffer"), relay.entries(id).map { it.kind })
        } finally {
            w.clean()
        }
    }

    @Test
    fun `a phone whose timeResult comes second gets game_closed, reads the other's and agrees`() = runBlocking<Unit> {
        val faults = AppendFaults()
        val w = Phone(relay, 5, "w", wrap = faults::wrap)
        try {
            val id = started(white = w)
            w.plays(id, "e2e4")
            relay.now += 3 * day + 1
            faults.offline = 1
            w.c.syncAll()
            assertEquals("timeResult", w.game(id).pending?.kind)
            b.c.syncAll()
            assertEquals(listOf(Side.BLACK), timeResults(id).map { it.side })
            w.c.syncAll()
            assertEquals(1, relay.refusals["game_closed"])
            assertNull(w.game(id).pending)
            assertNull(w.game(id).rolledBack)
            assertNull(w.game(id).halt)
            assertEquals(1, timeResults(id).size)
            assertEquals(Result.Win(Side.WHITE, WinReason.TIME), w.log(id).game.result)
        } finally {
            w.clean()
        }
    }

    @Test
    fun `a Game closed by time is read for 48 hours from the close, so a rematch offer then is seen`() = runBlocking<Unit> {
        val id = started(days = 1)
        a.plays(id, "e2e4")
        relay.now += day + 1
        a.c.syncAll()
        assertEquals("1-0", relay.timeResult(id))
        // Past 48 hours from the last Move, within 48 hours of the close.
        relay.now += 30 * 3_600_000L
        b.c.syncAll()
        done(b.c.offerRematch(id))
        a.c.syncAll()
        assertEquals(Side.BLACK, a.log(id).rematch?.offeredBy)
        assertEquals(UiCopy.REMATCH_OFFERED, FriendStrip.of(a.game(id), relay.now).status)
    }

    @Test
    fun `a phone that reads the close by time and can't send its report reads the other's within 48 hours of the close`() = runBlocking<Unit> {
        val faults = AppendFaults()
        val w = Phone(relay, 5, "w", wrap = faults::wrap)
        try {
            val id = started(white = w, days = 1)
            w.plays(id, "e2e4")
            relay.now += day + 1
            faults.offline = Int.MAX_VALUE
            w.c.syncAll()
            assertEquals("timeResult", w.game(id).pending?.kind)
            relay.now += 30 * 3_600_000L
            b.c.syncAll()
            assertEquals(listOf(Side.BLACK), timeResults(id).map { it.side })
            w.c.syncAll()
            assertNull(w.game(id).pending)
            assertNull(w.game(id).halt)
            assertEquals("1-0", w.log(id).timeResult)
            assertEquals(Result.Win(Side.WHITE, WinReason.TIME), w.log(id).game.result)
        } finally {
            w.clean()
        }
    }

    @Test
    fun `Rematch sends the phone's pending report of a time loss first, and says Offline only while it can't`() = runBlocking<Unit> {
        val faults = AppendFaults()
        val w = Phone(relay, 5, "w", wrap = faults::wrap)
        try {
            val id = started(white = w)
            w.plays(id, "e2e4")
            relay.now += 3 * day + 1
            faults.offline = Int.MAX_VALUE
            w.c.syncAll()
            assertEquals("timeResult", w.game(id).pending?.kind)
            assertTrue(FriendButton.REMATCH in FriendStrip.of(w.game(id), relay.now).buttons)
            refused(w.c.offerRematch(id), Refusal.OFFLINE)
            assertEquals("timeResult", w.game(id).pending?.kind)
            assertEquals(listOf("move"), relay.entries(id).map { it.kind })
            faults.offline = 0
            done(w.c.offerRematch(id))
            assertEquals(listOf("move", "timeResult", "rematchOffer"), relay.entries(id).map { it.kind })
            assertEquals("1-0", relay.timeResult(id))
        } finally {
            w.clean()
        }
    }

    @Test
    fun `Accept sends the phone's pending report of a time loss first, and says Offline only while it can't`() = runBlocking<Unit> {
        val faults = AppendFaults()
        val w = Phone(relay, 5, "w", wrap = faults::wrap)
        try {
            val id = started(white = w)
            w.plays(id, "e2e4")
            relay.now += 3 * day + 1
            faults.offline = Int.MAX_VALUE
            w.c.syncAll()
            // Black offers a rematch before either report is stored.
            val client = RelayClient(relay)
            val fresh = (client.create(Side.WHITE, TimeControl.Correspondence(3), com.yarosz.chess.relay.InviteKind.TOKEN) as com.yarosz.chess.relay.RelayReply.Ok).value
            val offer = com.yarosz.chess.relay.Append(
                "2.0", seq = 2, ply = 1, kind = "rematchOffer", hash = w.log(id).game.position.digest,
                rematch = com.yarosz.chess.relay.RematchRef(fresh.gameId, assertNotNull(fresh.joinToken)),
            )
            assertTrue(client.append(id, b.game(id).seat.secret, offer) is com.yarosz.chess.relay.RelayReply.Ok)
            w.c.syncAll()
            assertEquals(Side.BLACK, w.log(id).rematch?.offeredBy)
            assertEquals("timeResult", w.game(id).pending?.kind)
            refused(w.c.acceptRematch(id), Refusal.OFFLINE)
            assertEquals("timeResult", w.game(id).pending?.kind)
            faults.offline = 0
            done(w.c.acceptRematch(id))
            assertEquals(listOf("move", "rematchOffer", "timeResult", "rematchAccept"), relay.entries(id).map { it.kind })
            assertEquals("1-0", relay.timeResult(id))
        } finally {
            w.clean()
        }
    }

    @Test
    fun `a reported Result that differs from the phone's own stops the Game as Out of sync`() = runBlocking<Unit> {
        val faults = AppendFaults()
        val w = Phone(relay, 5, "w", wrap = faults::wrap)
        try {
            val id = started(white = w)
            w.plays(id, "e2e4")
            relay.now += 3 * day + 1
            faults.offline = 2
            w.c.syncAll()
            val digest = w.log(id).game.position.digest
            relay.tamper(id) { seq, gameId, now -> com.yarosz.chess.relay.LogEntry("2.0", gameId, seq, 1, Side.BLACK, "timeResult", hash = digest, serverTime = now, result = "1/2-1/2") }
            w.c.syncAll()
            b.c.syncAll()
            assertEquals(HaltReason.OUT_OF_SYNC, w.game(id).halt?.reason)
            assertEquals(HaltReason.OUT_OF_SYNC, b.game(id).halt?.reason)
            assertEquals(UiCopy.OUT_OF_SYNC, FriendStrip.of(b.game(id), relay.now).status)
        } finally {
            w.clean()
        }
    }

    @Test
    fun `a Relay Deadline earlier than the phone's stops the Game as Out of sync`() = runBlocking<Unit> {
        val id = started(days = 1)
        a.plays(id, "e2e4")
        relay.extension = -3_600_000
        relay.now += 60_000
        b.c.syncAll()
        assertEquals(HaltReason.OUT_OF_SYNC, b.game(id).halt?.reason)
        assertEquals(UiCopy.OUT_OF_SYNC, FriendStrip.of(b.game(id), relay.now).status)
    }

    @Test
    fun `Outage Grace moves the Deadline later and nothing disagrees`() = runBlocking<Unit> {
        val id = started(days = 1)
        a.plays(id, "e2e4")
        relay.extension = 3_600_000
        relay.now += day + 60_000
        b.c.syncAll()
        assertEquals(Stage.ACTIVE, b.game(id).stage)
        assertNull(b.game(id).halt)
        assertEquals(b.log(id).deadline!! + 3_600_000, b.game(id).deadline)
        b.plays(id, "e7e5")
        assertEquals(2, relay.entries(id).size)
    }

    @Test
    fun `a phone that can't reach the Relay past the Deadline shows that, never a loss`() = runBlocking<Unit> {
        val id = started(days = 1)
        a.plays(id, "e2e4")
        relay.now += day + 1
        b.weather = Weather(offline = 1.0)
        b.c.syncAll()
        assertEquals(Stage.ACTIVE, b.game(id).stage)
        assertNull(b.log(id).game.result)
        assertEquals("ChessFax can't be reached", FriendStrip.of(b.game(id), relay.now, reach = Reach.NOT_ANSWERING).status)
        assertEquals("No connection", FriendStrip.of(b.game(id), relay.now, reach = Reach.NO_NETWORK).status)
    }

    // ---- Find an opponent ----------------------------------------------------------------------

    @Test
    fun `two Tickets of the same days are paired into a Game, waiting then matched`() = runBlocking<Unit> {
        assertNull(done(a.c.findOpponent(3)))
        val ticket = assertNotNull(a.c.ticket)
        assertTrue(ticket.open)
        assertNotNull(ticket.expiresAt)
        assertTrue(a.c.syncAll().waitingOnOpponent, "the hourly job reads the Ticket")
        assertNull(done(b.c.findOpponent(1)), "another Time Control waits apart")
        assertNull(done(b.c.cancelFind()))
        assertNull(b.c.ticket)
        val game = assertNotNull(done(b.c.findOpponent(3)))
        assertEquals(Major.V2, game.major)
        assertEquals(Stage.ACTIVE, game.stage)
        assertEquals(Correspondence.matchedLabel(game.gameId), game.label)
        a.c.syncAll()
        val mine = a.game(game.gameId)
        assertEquals(game.seat.side.opponent, mine.seat.side)
        assertNull(a.c.ticket, "the Game row replaces a matched Ticket")
        assertEquals(ticket.secret, mine.seat.secret, "the Ticket's secret is the Seat's")
        val white = if (mine.seat.side == Side.WHITE) a else b
        white.plays(game.gameId, "e2e4")
        a.c.syncAll()
        b.c.syncAll()
        assertEquals(1, a.log(game.gameId).game.ply)
        assertEquals(1, b.log(game.gameId).game.ply)
        assertNull(done(a.c.cancelFind()), "with no Ticket, a cancel does nothing")
    }

    @Test
    fun `a cancel and the 15-second read, in either order or at once, never leave an open Ticket`() = runBlocking<Unit> {
        done(a.c.findOpponent(3))
        done(a.c.cancelFind())
        assertNull(done(a.c.readTicket()), "a read after the cancel sends nothing")
        assertNull(a.c.ticket)
        val afterCancel = relay.requests.drop(relay.requests.indexOfLast { it == "DELETE /v2/match" } + 1)
        assertTrue(afterCancel.none { it.startsWith("POST /v2/match") }, "$afterCancel")
        repeat(40) {
            done(a.c.findOpponent(3))
            coroutineScope {
                val read = async(Dispatchers.Default) { a.c.readTicket() }
                val cancel = async(Dispatchers.Default) { a.c.cancelFind() }
                read.await()
                cancel.await()
            }
            assertNull(a.c.ticket, "round $it")
            assertEquals(0, relay.waitingTickets(), "round $it")
        }
    }

    @Test
    fun `while a cancel waits to send, the 15-second read sends the cancel`() = runBlocking<Unit> {
        done(a.c.findOpponent(3))
        a.weather = Weather(offline = 1.0)
        refused(a.c.cancelFind(), Refusal.OFFLINE)
        assertTrue(a.c.ticket!!.cancelling)
        a.weather = Weather()
        assertNull(done(a.c.readTicket()))
        assertNull(a.c.ticket)
        assertEquals(0, relay.waitingTickets())
        assertEquals("POST /v3/match/cancel", relay.requests.last())
    }

    @Test
    fun `a Ticket paired in the background leaves no marker, just the Game with the Ticket's secret`() = runBlocking<Unit> {
        done(a.c.findOpponent(3))
        val secret = a.c.ticket!!.secret
        val game = assertNotNull(done(b.c.findOpponent(3)))
        a.c.syncAll()
        a.restart()
        assertNull(a.c.ticket)
        assertEquals(secret, a.game(game.gameId).seat.secret)
        assertNull(done(a.c.readTicket()))
    }

    @Test
    fun `a cancel that comes after the match turns the Ticket into the Game`() = runBlocking<Unit> {
        done(a.c.findOpponent(7))
        val game = assertNotNull(done(b.c.findOpponent(7)))
        val mine = assertNotNull(refused(a.c.cancelFind(), Refusal.ALREADY_MATCHED))
        assertEquals(game.gameId, mine.gameId)
        assertEquals(Stage.ACTIVE, a.game(game.gameId).stage)
    }

    @Test
    fun `a Ticket nobody answers expires after 7 days, and a new one can start`() = runBlocking<Unit> {
        done(a.c.findOpponent(3))
        relay.now += 7 * day
        a.c.syncAll()
        val expired = assertNotNull(a.c.ticket)
        assertTrue(expired.expired)
        assertFalse(a.c.hasWork)
        assertFalse(a.c.syncAll().waitingOnOpponent)
        done(a.c.findOpponent(3))
        assertTrue(a.c.ticket!!.open)
        assertEquals(1, relay.waitingTickets())
    }

    @Test
    fun `a Ticket whose answer was lost is sent again with the same secret (W9)`() = runBlocking<Unit> {
        a.weather = Weather(lostResponse = 1.0)
        refused(a.c.findOpponent(3), Refusal.OFFLINE)
        assertTrue(a.c.ticket!!.unsent)
        assertTrue(a.c.syncAll().retry)
        a.weather = Weather()
        val game = assertNotNull(done(b.c.findOpponent(3)), "the lost request had opened the Ticket")
        a.c.syncAll()
        assertEquals(game.seat.side.opponent, a.game(game.gameId).seat.side)
    }

    @Test
    fun `an open Ticket counts toward the five Games`() = runBlocking<Unit> {
        repeat(Correspondence.MAX_GAMES - 1) { done(a.c.createInvite(Side.WHITE)) }
        done(a.c.findOpponent(3))
        refused(a.c.createInvite(Side.WHITE), Refusal.CAP_REACHED)
        done(b.c.findOpponent(1))
        repeat(Correspondence.MAX_GAMES - 1) { done(b.c.createInvite(Side.WHITE)) }
        done(b.c.cancelFind())
        done(b.c.createInvite(Side.WHITE))
        refused(b.c.findOpponent(3), Refusal.CAP_REACHED)
    }

    // ---- The one-time notice and the saved file -------------------------------------------------

    @Test
    fun `the notice that online Games are public shows once`() = runBlocking<Unit> {
        assertFalse(a.c.noticeShown)
        done(a.c.noticeSeen())
        a.restart()
        assertTrue(a.c.noticeShown)
    }

    @Test
    fun `a phone that saw the 0_7_0 notice sees the changed notice once`() = runBlocking<Unit> {
        val dir = Files.createTempDirectory("v070").toFile()
        try {
            val file = java.io.File(CorrespondenceStore.noBackupDir(dir).also { it.mkdirs() }, CorrespondenceStore.FILE)
            file.writeText("""{"schemaVersion":1,"games":[],"clockOffset":0,"seats":[],"noticeShown":true}""")
            val data = assertNotNull(CorrespondenceStore(CorrespondenceStore.noBackupDir(dir)).load())
            assertTrue(data.noticeShown)
            assertTrue(data.noticeVersion < NOTICE_VERSION, "0.7.0's notice was version 1 or unrecorded")
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `a phone that saw the 0_7_1 notice sees the protocol v3 notice once`() = runBlocking<Unit> {
        val dir = Files.createTempDirectory("v071").toFile()
        try {
            val file = java.io.File(CorrespondenceStore.noBackupDir(dir).also { it.mkdirs() }, CorrespondenceStore.FILE)
            file.writeText("""{"schemaVersion":1,"games":[],"clockOffset":0,"seats":[],"noticeShown":true,"noticeVersion":2}""")
            val c = Correspondence(RelayClient(FakeRelay()), CorrespondenceStore(CorrespondenceStore.noBackupDir(dir)))
            assertFalse(c.noticeShown, "0.7.1's notice does not say the server scrambles the address or that Chess's requests name no Game")
            done(c.noticeSeen())
            val again = Correspondence(RelayClient(FakeRelay()), CorrespondenceStore(CorrespondenceStore.noBackupDir(dir)))
            assertTrue(again.noticeShown)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `a file Chess 0_6_2 wrote still reads, its Games on v1`() = runBlocking<Unit> {
        val id = "c".repeat(64)
        val after = Position.START.play(Position.START.moveFromUci("e2e4")!!).digest
        val secret = "s".repeat(43)
        // correspondence.json as 0.6.2 wrote it: daysPerMove, no Time Control, ticket, notice or time fields.
        val v062 = """{"schemaVersion":1,"games":[{"gameId":"$id","seat":{"side":"black","secret":"$secret"},"v":"1.0","daysPerMove":3,
            "label":"ABCD","invite":null,"startedAt":1790000000000,"entries":[{"v":"1.0","gameId":"$id","seq":1,"ply":1,"side":"white",
            "kind":"move","uci":"e2e4","hash":"$after","serverTime":1790000100000}],"pending":null,"rolledBack":null,"halt":null,
            "serverTime":1790000100000,"closedAt":null,"rematchOf":null,"drawOfferHeld":false}],"clockOffset":12,"seats":[]}"""
        val dir = Files.createTempDirectory("v062").toFile()
        try {
            java.io.File(CorrespondenceStore.noBackupDir(dir).also { it.mkdirs() }, CorrespondenceStore.FILE).writeText(v062)
            val data = assertNotNull(CorrespondenceStore(CorrespondenceStore.noBackupDir(dir)).load())
            val game = data.games.single()
            assertEquals(Major.V1, game.major)
            assertEquals(3, game.daysPerMove)
            assertEquals(1, game.log?.game?.ply)
            assertTrue(game.yourMove)
            assertNull(game.ranOut)
            assertNull(data.ticket)
            assertFalse(data.noticeShown)
            assertEquals(game.log!!.deadline, game.deadline)
        } finally {
            dir.deleteRecursively()
        }
    }
}
