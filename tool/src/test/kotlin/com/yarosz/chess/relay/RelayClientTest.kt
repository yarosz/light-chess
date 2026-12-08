package com.yarosz.chess.relay

import com.yarosz.chess.rules.Position
import com.yarosz.chess.rules.Side
import java.io.IOException
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** [RelayClient] against the fake Relay: each endpoint, CAS and retries, and the error codes as the phone sees them. */
class RelayClientTest {

    private val relay = FakeRelay()
    private val client = V1(RelayClient(relay), RelayClient(OlderChess(Major.V1, relay)))

    private fun <T> ok(reply: RelayReply<T>): T {
        assertIs<RelayReply.Ok<T>>(reply, "$reply")
        return reply.value
    }

    private fun refused(reply: RelayReply<*>, code: ErrorCode): RelayError {
        assertIs<RelayReply.Refused>(reply, "$reply")
        assertEquals(code, reply.error.code, reply.error.detail.message)
        return reply.error
    }

    private val start = Position.START.digest
    private fun after(vararg uci: String): String = uci.fold(Position.START) { p, m -> p.play(checkNotNull(p.moveFromUci(m))) }.digest

    private fun started(): Triple<Created, Redeemed, String> = runBlocking {
        val created = ok(client.create(Side.BLACK, 3, InviteKind.CODE))
        val redeemed = ok(client.redeem(checkNotNull(InviteCodes.normalize(checkNotNull(created.inviteCode)))))
        Triple(created, redeemed, created.gameId)
    }

    @Test
    fun `only the protocol is an answer, a 5xx or Cloudflare's 429 page or another body is ChessFax not answering (PV41)`() {
        assertTrue(RelayClient.answered(RelayResponse(200, """{"status":"ok"}""")))
        assertTrue(RelayClient.answered(RelayResponse(429, """{"error":{"code":"rate_limited","message":"slow down"}}""", "60")))
        assertTrue(RelayClient.answered(RelayResponse(404, """{"error":{"code":"game_not_found"}}""")))
        assertFalse(RelayClient.answered(RelayResponse(429, "<html>error code: 1027</html>")))
        assertFalse(RelayClient.answered(RelayResponse(503, "Service Unavailable")))
        assertFalse(RelayClient.answered(RelayResponse(500, """{"error":{"code":"internal"}}""")))
        assertFalse(RelayClient.answered(RelayResponse(200, "<html>captive portal</html>")))
    }

    @Test
    fun `health lists the majors`() = runBlocking<Unit> {
        assertEquals(Health("ok", "3.0", listOf(1, 2, 3), "fake"), ok(client.health()))
    }

    @Test
    fun `create, redeem, then both Seats read the started Game`() = runBlocking<Unit> {
        val created = ok(client.create(Side.BLACK, 7, InviteKind.CODE))
        assertEquals(Side.BLACK, created.side)
        assertEquals("waiting", ok(client.events(created.gameId, created.seatSecret, 0)).status)
        val redeemed = ok(client.redeem(checkNotNull(InviteCodes.normalize(checkNotNull(created.inviteCode)))))
        assertEquals(Side.WHITE, redeemed.side)
        assertEquals(created.gameId, redeemed.gameId)
        val view = ok(client.events(created.gameId, created.seatSecret, 0))
        assertEquals("active", view.status)
        assertEquals(redeemed.startedAt + 7 * Protocol.DAY_MS, view.deadline)
        assertEquals(Side.WHITE, ok(client.events(created.gameId, redeemed.seatSecret, 0)).side)
    }

    @Test
    fun `an append is compare-and-swap on seq, and a repeat answers 200 with the stored entry`() = runBlocking<Unit> {
        val (_, white, gameId) = started()
        val move = Append(v = "1.0", seq = 1, ply = 1, kind = "move", uci = "e2e4", hash = after("e2e4"))
        val first = client.append(gameId, white.seatSecret, move)
        assertEquals(201, (first as RelayReply.Ok).status)
        relay.now += 5_000
        val again = client.append(gameId, white.seatSecret, move)
        assertEquals(200, (again as RelayReply.Ok).status)
        assertEquals(first.value, again.value, "the original serverTime")
        val other = Append(v = "1.0", seq = 1, ply = 1, kind = "move", uci = "d2d4", hash = after("d2d4"))
        assertEquals(1L, refused(client.append(gameId, white.seatSecret, other), ErrorCode.SEQ_CONFLICT).detail.latestSeq)
        val skip = Append(v = "1.0", seq = 3, ply = 2, kind = "resign", hash = start)
        assertEquals(1L, refused(client.append(gameId, white.seatSecret, skip), ErrorCode.SEQ_CONFLICT).detail.latestSeq)
    }

    @Test
    fun `events since a seq, and a batched sync in request order with one Game's error`() = runBlocking<Unit> {
        val (created, white, gameId) = started()
        ok(client.append(gameId, white.seatSecret, Append(v = "1.0", seq = 1, ply = 1, kind = "move", uci = "e2e4", hash = after("e2e4"))))
        ok(client.append(gameId, created.seatSecret, Append(v = "1.0", seq = 2, ply = 2, kind = "move", uci = "e7e5", hash = after("e2e4", "e7e5"))))
        assertEquals(listOf(2L), ok(client.events(gameId, white.seatSecret, 1)).entries.map { it.seq })
        val missing = "f".repeat(64)
        val results = ok(client.sync(listOf(SyncItem(gameId, white.seatSecret, 0), SyncItem(missing, white.seatSecret, 0), SyncItem(gameId, created.seatSecret, 2))))
        assertEquals(listOf(gameId, missing, gameId), results.map { it.gameId })
        assertEquals(2, results[0].game?.entries?.size)
        assertEquals("game_not_found", results[1].error?.code)
        assertEquals(0, results[2].game?.entries?.size)
    }

    @Test
    fun `cancel wins before a redeem, and loses after one`() = runBlocking<Unit> {
        val a = ok(client.create(Side.WHITE, 3, InviteKind.CODE))
        assertEquals(Cancelled(true, a.gameId), ok(client.cancelInvite(a.gameId, a.seatSecret)))
        refused(client.cancelInvite(a.gameId, a.seatSecret), ErrorCode.GAME_NOT_FOUND)
        refused(client.redeem(checkNotNull(InviteCodes.normalize(a.inviteCode!!))), ErrorCode.INVITE_NOT_FOUND)
        val (b, joined, _) = started()
        refused(client.cancelInvite(b.gameId, b.seatSecret), ErrorCode.INVITE_REDEEMED)
        refused(client.cancelInvite(b.gameId, joined.seatSecret), ErrorCode.BAD_SEAT_SECRET)
        refused(client.redeem(checkNotNull(InviteCodes.normalize(b.inviteCode!!))), ErrorCode.INVITE_USED)
    }

    @Test
    fun `a rematch Game is joined with its token`() = runBlocking<Unit> {
        val created = ok(client.create(Side.WHITE, 1, InviteKind.TOKEN))
        val token = assertNotNull(created.joinToken)
        refused(client.join(created.gameId, "x".repeat(43)), ErrorCode.INVITE_NOT_FOUND)
        val joined = ok(client.join(created.gameId, token))
        assertEquals(Side.BLACK, joined.side)
        refused(client.join(created.gameId, token), ErrorCode.INVITE_USED)
    }

    @Test
    fun `a claim before the deadline is refused with the deadline`() = runBlocking<Unit> {
        val (created, white, gameId) = started()
        ok(client.append(gameId, white.seatSecret, Append(v = "1.0", seq = 1, ply = 1, kind = "move", uci = "e2e4", hash = after("e2e4"))))
        val claim = Append(v = "1.0", seq = 2, ply = 1, kind = "claim", hash = after("e2e4"))
        val error = refused(client.append(gameId, white.seatSecret, claim), ErrorCode.CLAIM_TOO_EARLY)
        assertEquals(relay.now + 3 * Protocol.DAY_MS, error.detail.deadline)
        refused(client.append(gameId, created.seatSecret, claim), ErrorCode.NOT_YOUR_TURN)
        relay.now += 3 * Protocol.DAY_MS
        ok(client.append(gameId, white.seatSecret, claim))
        assertEquals("closed", ok(client.events(gameId, created.seatSecret, 0)).status)
    }

    @Test
    fun `a Relay that retired major 1 still serves a v1 Game through v3, with its pin`() = runBlocking<Unit> {
        val (created, white, gameId) = started()
        relay.majors = listOf(2, 3)
        val entry = ok(client.append(gameId, white.seatSecret, Append(v = "1.0", seq = 1, ply = 1, kind = "move", uci = "e2e4", hash = after("e2e4"))))
        assertEquals("1.0", entry.v)
        val read = ok(client.events(gameId, created.seatSecret, 0))
        assertEquals(listOf("1.0"), read.entries.map { it.v })
        assertEquals("1.0", read.v)
        assertEquals("2.0", ok(client.c.create(Side.WHITE, TimeControl.Correspondence(3), InviteKind.CODE)).v, "a new Game gets the default pin")
    }

    @Test
    fun `a Relay before v3 answers unsupported_version on every request`() = runBlocking<Unit> {
        val (created, white, gameId) = started()
        relay.majors = listOf(1, 2)
        val replies = listOf(
            client.c.create(Side.WHITE, TimeControl.Correspondence(3), InviteKind.CODE),
            client.redeem("ABCDEFGH"),
            client.join(gameId, "x".repeat(43)),
            client.cancelInvite(gameId, created.seatSecret),
            client.events(gameId, white.seatSecret, 0),
            client.append(gameId, white.seatSecret, Append(v = "1.0", seq = 1, ply = 1, kind = "move", uci = "e2e4", hash = after("e2e4"))),
            client.sync(listOf(SyncItem(gameId, white.seatSecret, 0))),
        )
        for (reply in replies) {
            val error = refused(reply, ErrorCode.UNSUPPORTED_VERSION)
            assertTrue(error.needsUpdate)
            assertEquals(listOf(1, 2), error.detail.majors)
        }
    }

    @Test
    fun `an append of another pin than the Game's gets version_mismatch`() = runBlocking<Unit> {
        val created = ok(client.c.create(Side.WHITE, TimeControl.Correspondence(3), InviteKind.CODE))
        ok(client.redeem(checkNotNull(InviteCodes.normalize(checkNotNull(created.inviteCode)))))
        val error = refused(client.append(created.gameId, created.seatSecret, Append(v = "1.0", seq = 1, ply = 1, kind = "move", uci = "e2e4", hash = after("e2e4"))), ErrorCode.VERSION_MISMATCH)
        assertEquals("2.0", error.detail.gameV)
        assertTrue(error.needsUpdate)
    }

    @Test
    fun `no response, a restart and a garbled body are all unreachable`() = runBlocking<Unit> {
        val down = RelayClient { throw IOException("offline") }
        assertIs<RelayReply.Unreachable>(down.health())
        val restarting = V1(RelayClient(FlakyTransport(relay, Random(1), Weather(restart = 1.0))))
        assertIs<RelayReply.Unreachable>(restarting.create(Side.WHITE, 3, InviteKind.CODE))
        assertEquals(0, relay.gameIds().size, "a 503 means the Relay didn't act")
        val garbled = V1(RelayClient { RelayResponse(201, """{"v":"1.0","gameId":"not-an-id","side":"white","daysPerMove":3,"seatSecret":"s","inviteCode":"ABCD-EFGH","inviteExpiresAt":1,"serverTime":1}""") })
        assertIs<RelayReply.Unreachable>(garbled.create(Side.WHITE, 3, InviteKind.CODE))
    }

    @Test
    fun `a live ticket is 134 base64url characters with a canonical last, or no answer`() = runBlocking<Unit> {
        val good = "x-q5".padEnd(133, '_')
        for (last in "AQgw") {
            val ticket = good + last
            val client = RelayClient { RelayResponse(200, """{"ticket":"$ticket","expiresAt":1}""") }
            assertEquals(ticket, ok(client.liveTicket("5f0c".padEnd(64, '1'), "s".repeat(43))).ticket)
        }
        val malformed = listOf("", good, good + "AA", good + "B", good.drop(1) + ",A", good.drop(1) + " A", good.drop(1) + "+A", good.drop(1) + "=A")
        for (ticket in malformed) {
            val client = RelayClient { RelayResponse(200, """{"ticket":"$ticket","expiresAt":1}""") }
            assertIs<RelayReply.Unreachable>(client.liveTicket("5f0c".padEnd(64, '1'), "s".repeat(43)), "'$ticket'")
        }
    }

    @Test
    fun `redemptions by code are rate limited`() = runBlocking<Unit> {
        repeat(FakeRelay.REDEEM_LIMIT) { refused(client.redeem("ABCDEFGH"), ErrorCode.INVITE_NOT_FOUND) }
        val limited = refused(client.redeem("ABCDEFGH"), ErrorCode.RATE_LIMITED)
        assertEquals(60L, limited.retryAfterSeconds)
        relay.now += 60_000
        refused(client.redeem("ABCDEFGH"), ErrorCode.INVITE_NOT_FOUND)
    }

    @Test
    fun `the requests carry the seat secret only as the bearer`() = runBlocking<Unit> {
        val seen = mutableListOf<RelayRequest>()
        val spy = V1(RelayClient { request -> seen += request; relay.handle(request) })
        val created = ok(spy.create(Side.WHITE, 3, InviteKind.CODE))
        ok(spy.events(created.gameId, created.seatSecret, 0))
        val read = seen.last()
        assertEquals("POST /v3/sync", "${read.method} ${read.path}")
        assertEquals(null, read.bearer, "a sync carries each Seat's secret in its body")
        assertTrue(created.seatSecret !in read.toString())
        assertTrue(created.seatSecret !in read.path)
        ok(spy.cancelInvite(created.gameId, created.seatSecret))
        val cancel = seen.last()
        assertEquals(created.seatSecret, cancel.bearer)
        assertTrue(created.seatSecret !in cancel.toString())
        assertTrue(created.seatSecret !in cancel.body!!)
        assertTrue(created.gameId in cancel.body!!, "the Game id is in the body, not the path")
    }
}

/**
 * [RelayClient] on v1 Games, with the signatures of the 0.6.x client this test was written for: a Game
 * here is created through [older] (as 0.6.x created it, by default), then redeemed, read and played
 * through `/v3/`.
 */
private class V1(val c: RelayClient, private val older: RelayClient = c) {
    suspend fun health() = c.health()
    suspend fun create(side: Side, days: Int, invite: InviteKind) = older.create(side, TimeControl.Correspondence(days), invite)
    suspend fun redeem(code: String, seatSecret: String = SeatSecrets.fresh()) = c.redeem(code, seatSecret)
    suspend fun join(gameId: String, joinToken: String, seatSecret: String = SeatSecrets.fresh()) = c.join(gameId, joinToken, seatSecret)
    suspend fun cancelInvite(gameId: String, seatSecret: String) = c.cancelInvite(gameId, seatSecret)
    suspend fun events(gameId: String, seatSecret: String, since: Long) = c.events(gameId, seatSecret, since)
    suspend fun append(gameId: String, seatSecret: String, append: Append) = c.append(gameId, seatSecret, append)
    suspend fun sync(items: List<SyncItem>) = c.sync(items)
}
