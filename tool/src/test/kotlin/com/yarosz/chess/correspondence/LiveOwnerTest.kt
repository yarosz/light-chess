package com.yarosz.chess.correspondence

import com.yarosz.chess.relay.FakeRelay
import com.yarosz.chess.relay.LiveConnector
import com.yarosz.chess.relay.LiveListener
import com.yarosz.chess.relay.LiveSocket
import com.yarosz.chess.relay.LiveTicket
import com.yarosz.chess.relay.OkHttpLiveConnector
import com.yarosz.chess.relay.RelayReply
import com.yarosz.chess.relay.RelayResponse
import com.yarosz.chess.relay.RelayTransport
import com.yarosz.chess.relay.Route
import com.yarosz.chess.rules.Side
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking

/**
 * Two phones with live sockets on the fake Relay (G3, W7, decision log U1-U6), under virtual time:
 * the Relay's clock is both phones' clock, and the test ticks each phone's LiveOwner itself.
 */
class LiveOwnerTest {
    private val relay = FakeRelay()
    private val a = Phone(relay, 1, "a")

    /** While set, B's `POST /v3/live/ticket` gets this answer, or throws what it gives. */
    private var ticketAnswer: (() -> RelayResponse)? = null
    private val b = Phone(relay, 2, "b", wrap = { inner ->
        RelayTransport { request -> ticketAnswer?.takeIf { request.path == Route.LIVE_TICKET.path }?.invoke() ?: inner.exchange(request) }
    })

    /** What escaped a coroutine of the owners: on the phone, FriendOwner's scope would crash the Tool with it. */
    private val uncaught = mutableListOf<Throwable>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined + CoroutineExceptionHandler { _, e -> uncaught += e })

    private fun liveOwner(phone: Phone) = LiveOwner(phone.c, relay.live(), scope, clock = { relay.now }, tickMs = null)

    private val liveA by lazy { liveOwner(a) }
    private val liveB by lazy { liveOwner(b) }

    @AfterTest
    fun cleanUp() {
        a.clean()
        b.clean()
        assertEquals(emptyList(), uncaught, "nothing escaped the owners' coroutines")
        assertEquals(emptyList(), relay.violations, "every request the Tool sent, on the live owner's threads too, is a v3 request")
    }

    /** A socket of [phone]'s Seat that the test holds, opened with a ticket of its own, as another Chess of the same Seat would. */
    private suspend fun another(phone: Phone, id: String) {
        val quiet = object : LiveListener {
            override fun onOpen() {}
            override fun onMessage(text: String) {}
            override fun onClosed(code: Int) {}
            override fun onFailure(status: Int?) {}
        }
        val ticket = assertIs<RelayReply.Ok<LiveTicket>>(phone.c.liveTicket(id)).value.ticket
        relay.live().open(ticket, quiet)
    }

    private val ticketRequests: Int get() = relay.requests.count { it == "POST /v3/live/ticket" }

    /** A Game A created as White and B joined; both phones know it has started. */
    private fun started(): String = runBlocking {
        val invite = assertNotNull(done(a.c.createInvite(Side.WHITE, 3)))
        done(b.c.redeemInvite(assertNotNull(invite.invite?.code)))
        a.c.syncAll()
        invite.gameId
    }

    /** [ms] of virtual time, ticking both owners each second. */
    private fun pass(ms: Long, vararg owners: LiveOwner = arrayOf(liveA, liveB)) {
        val end = relay.now + ms
        while (relay.now < end) {
            relay.now = minOf(end, relay.now + 1_000)
            for (owner in owners) owner.tick()
        }
    }

    @Test
    fun `A moves and B's board has the Move at once, with no poll`() = runBlocking<Unit> {
        val id = started()
        liveA.watch(id)
        liveB.watch(id)
        assertEquals(2, relay.liveSockets(id))
        assertTrue(liveA.view.live && liveB.view.live, "both Seats here: Live (G3)")
        val reads = relay.requests.size
        done(a.c.play(id, a.move(id, "e2e4")))
        assertEquals(1, b.log(id).game.ply, "the pushed entry made B read the Game")
        val after = relay.requests.drop(reads)
        // The push reaches both sockets: B reads the Move, A reads its own once more, and nothing polls.
        assertEquals(listOf("POST /v3/events", "POST /v3/sync", "POST /v3/sync"), after.sorted(), "one read per phone: $after")
        done(b.c.play(id, b.move(id, "e7e5")))
        assertEquals(2, a.log(id).game.ply)
    }

    @Test
    fun `Live once both are here, gone 10 seconds after the opponent goes quiet`() = runBlocking<Unit> {
        val id = started()
        liveA.watch(id)
        assertTrue(liveA.view.open)
        assertFalse(liveA.view.live, "alone on the Game")
        liveB.watch(id)
        assertTrue(liveA.view.live)
        pass(30_000)
        assertTrue(liveA.view.live && liveB.view.live, "the pings keep both here")
        // B's network dies without a close: the Relay stops hearing B, and tells A at A's next ping after 10 s.
        relay.silence(id, Side.BLACK)
        pass(9_000, liveA)
        assertTrue(liveA.view.live, "under 10 s, B still counts as here")
        pass(6_000, liveA)
        assertFalse(liveA.view.live, "B gone for 10 s or more")
        assertTrue(liveA.view.open)
    }

    @Test
    fun `a silent socket is dropped after 12 seconds, read for what it missed, and opened again with a new ticket`() = runBlocking<Unit> {
        val id = started()
        liveB.watch(id)
        relay.silence(id, Side.BLACK)
        // While B's socket hears nothing, A moves: no push reaches B.
        done(a.c.play(id, a.move(id, "d2d4")))
        pass(11_000, liveB)
        assertTrue(liveB.view.open)
        assertEquals(0, b.log(id).game.ply)
        val tickets = ticketRequests
        pass(1_000, liveB)
        assertEquals(1, b.log(id).game.ply, "12 s without a message: the read caught the Move")
        assertEquals(tickets + 1, ticketRequests, "then a new ticket at once")
        assertTrue(liveB.view.open)
        assertEquals(1, relay.liveSockets(id))
    }

    @Test
    fun `an ordinary close reads the Game, then opens again with a new ticket at once`() = runBlocking<Unit> {
        val id = started()
        liveB.watch(id)
        pass(LiveConnection.PING_MS, liveB)
        done(a.c.play(id, a.move(id, "e2e4")))
        val before = relay.requests.size
        relay.breakLive(id, Side.BLACK)
        assertEquals(listOf("POST /v3/sync", "POST /v3/live/ticket", "GET /v3/live", "POST /v3/sync"), relay.requests.drop(before), "the read, the ticket, the socket, and the read on open")
        assertTrue(liveB.view.open)
        assertEquals(1, relay.liveSockets(id))
    }

    @Test
    fun `a refused open gets one new ticket at once, then reads and waits 5 seconds, doubling to 60, until a socket opens`() = runBlocking<Unit> {
        val id = started()
        relay.refuseUpgrades = true
        liveB.watch(id)
        assertEquals(2, ticketRequests, "the refused open's ticket, and one new one at once")
        val waits = mutableListOf<Long>()
        var reads = relay.requests.count { it == "POST /v3/sync" }
        repeat(7) {
            val state = assertIs<LiveState.Backoff>(liveB.state)
            waits += state.until - relay.now
            assertFalse(liveB.view.open, "no socket: the board polls")
            pass(state.until - relay.now, liveB)
            assertEquals(++reads, relay.requests.count { it == "POST /v3/sync" }, "a read for each failed retry")
        }
        assertEquals(listOf(5_000L, 10_000, 20_000, 40_000, 60_000, 60_000, 60_000), waits)
        relay.refuseUpgrades = false
        pass(assertIs<LiveState.Backoff>(liveB.state).until - relay.now, liveB)
        assertTrue(liveB.view.open, "a socket opens at the next try")
        pass(LiveConnection.PING_MS, liveB)
        relay.breakLive(id, Side.BLACK)
        assertTrue(liveB.view.open, "the wait started over: the next socket opens at once")
    }

    @Test
    fun `a ticket made under a key the Relay since replaced fails to open, and one new ticket opens at once`() = runBlocking<Unit> {
        val id = started()
        var evicted = false
        val evicting = LiveConnector { ticket, listener ->
            if (!evicted) relay.evictTicketKey().also { evicted = true }
            relay.live().open(ticket, listener)
        }
        val owner = LiveOwner(b.c, evicting, scope, clock = { relay.now }, tickMs = null)
        owner.watch(id)
        assertTrue(owner.view.open)
        assertEquals(2, ticketRequests)
        assertEquals(2, relay.liveOpens, "the refused open and the one that took")
    }

    /** The upgrade as OkHttp makes it: the offered list first, which refuses a ticket that can't be one. */
    private val offering = LiveConnector { ticket, listener ->
        OkHttpLiveConnector.subprotocols(ticket)
        relay.live().open(ticket, listener)
    }

    @Test
    fun `a malformed ticket is a failed open, and nothing throws`() = runBlocking<Unit> {
        val id = started()
        for (ticket in listOf("", "x y", "x-q5".padEnd(134, 'z'), "x-q5".padEnd(133, 'z') + "B", "x-q5".padEnd(135, 'A'))) {
            ticketAnswer = { RelayResponse(200, """{"ticket":"$ticket","expiresAt":${relay.now + 60_000}}""") }
            val owner = LiveOwner(b.c, offering, scope, clock = { relay.now }, tickMs = null)
            owner.watch(id)
            assertEquals(LiveState.Backoff(2, relay.now + 5_000), owner.state, "'$ticket': two failed opens, the second waits")
            owner.pause()
        }
        assertEquals(0, relay.liveOpens, "no upgrade with a ticket that can't be one")
        ticketAnswer = null
        liveB.watch(id)
        assertTrue(liveB.view.open)
    }

    @Test
    fun `a ticket request that throws is a failed open, and a connector that throws too`() = runBlocking<Unit> {
        val id = started()
        ticketAnswer = { throw IllegalStateException("a bug below the client") }
        liveB.watch(id)
        assertEquals(LiveState.Backoff(2, relay.now + 5_000), liveB.state)
        liveB.pause()
        ticketAnswer = null
        val throwing = LiveConnector { _, _ -> throw IllegalStateException("a bug in the connector") }
        val owner = LiveOwner(b.c, throwing, scope, clock = { relay.now }, tickMs = null)
        owner.watch(id)
        assertEquals(LiveState.Backoff(2, relay.now + 5_000), owner.state)
    }

    @Test
    fun `only a ticket refused for the Game, the Seat or the version stops the socket, and any other refusal is a failed open`() = runBlocking<Unit> {
        val id = started()
        val stops = listOf(404 to "game_not_found", 401 to "bad_seat_secret", 409 to "game_not_started", 400 to "unsupported_version", 409 to "version_mismatch")
        val retries = listOf(400 to "bad_request", 404 to "not_found", 405 to "method_not_allowed", 413 to "body_too_large", 429 to "rate_limited", 401 to "bad_live_ticket", 418 to "a_later_code")
        for ((status, code) in stops + retries) {
            ticketAnswer = { RelayResponse(status, """{"error":{"code":"$code","message":"injected"}}""") }
            val owner = LiveOwner(b.c, relay.live(), scope, clock = { relay.now }, tickMs = null)
            owner.watch(id)
            if ((status to code) in stops) assertEquals(LiveState.Stopped(LiveStop.REFUSED), owner.state, code)
            else assertEquals(LiveState.Backoff(2, relay.now + 5_000), owner.state, "$code: one new ticket at once, then the wait")
            owner.pause()
        }
        assertEquals(null, b.game(id).halt, "the read after each says the Game is fine")
    }

    @Test
    fun `the phone's clock never judges a ticket`() = runBlocking<Unit> {
        val id = started()
        // Two minutes ahead of the Relay: by this clock every ticket the Relay makes has already expired.
        val owner = LiveOwner(b.c, relay.live(), scope, clock = { relay.now + 120_000 }, tickMs = null)
        owner.watch(id)
        assertTrue(owner.view.open)
        assertEquals(1, ticketRequests)
    }

    @Test
    fun `on pause the socket closes at once, and the other phone loses Live`() = runBlocking<Unit> {
        val id = started()
        liveA.watch(id)
        liveB.watch(id)
        liveB.unwatch(id, now = true)
        assertEquals(1, relay.liveSockets(id))
        assertFalse(liveB.view.open)
        assertFalse(liveA.view.live, "the Relay tells A when B's socket closes")
    }

    @Test
    fun `under another screen the socket stays 10 seconds, and a return in time keeps it`() = runBlocking<Unit> {
        val id = started()
        liveA.watch(id)
        liveB.watch(id)
        val opens = relay.liveOpens
        liveB.unwatch(id, now = false)
        pass(9_000)
        assertTrue(liveB.view.open && liveA.view.live, "the board's Menu doesn't drop Live")
        liveB.watch(id)
        pass(30_000)
        assertTrue(liveB.view.open, "the return cancelled the close")
        assertEquals(opens, relay.liveOpens, "the same socket throughout")
        liveB.unwatch(id, now = false)
        pass(10_000)
        assertFalse(liveB.view.open, "closed 10 s after the board left")
        assertEquals(1, relay.liveSockets(id))
        assertFalse(liveA.view.live)
    }

    @Test
    fun `a deleted Game closes with 4004, and one read stops it as Game deleted`() = runBlocking<Unit> {
        val id = started()
        liveB.watch(id)
        relay.delete(id)
        assertEquals(LiveState.Stopped(LiveStop.REFUSED), liveB.state)
        assertEquals(HaltReason.GONE, b.game(id).halt?.reason)
        pass(60_000, liveB)
        assertEquals(LiveState.Stopped(LiveStop.REFUSED), liveB.state, "never reconnects")
    }

    @Test
    fun `a ticket the Relay refuses for the Game stops after one read`() = runBlocking<Unit> {
        val id = started()
        relay.delete(id)
        val opens = relay.liveOpens
        liveB.watch(id)
        assertEquals(1, ticketRequests)
        assertEquals(opens, relay.liveOpens, "no upgrade without a ticket")
        assertEquals(HaltReason.GONE, b.game(id).halt?.reason, "the 404 read stopped the Game")
        pass(60_000, liveB)
        assertEquals(1, ticketRequests, "no retry")
        // A fresh show doesn't reopen a Stopped Game's socket either.
        liveB.unwatch(id, now = true)
        liveB.watch(id)
        assertEquals(1, ticketRequests)
        assertEquals(opens, relay.liveOpens)
    }

    @Test
    fun `4001 stops a socket another of the Seat replaced, until the player opens the Game again`() = runBlocking<Unit> {
        val id = started()
        liveB.watch(id)
        another(b, id)
        assertEquals(LiveState.Stopped(LiveStop.REPLACED), liveB.state)
        val opens = relay.liveOpens
        val tickets = ticketRequests
        pass(60_000, liveB)
        assertEquals(opens, relay.liveOpens, "the two don't replace each other forever")
        assertEquals(tickets, ticketRequests, "no ticket either")
        liveB.watch(id)
        assertTrue(liveB.view.open, "the player opened the Game again")
    }

    @Test
    fun `only a started Game that isn't Stopped gets a socket`() = runBlocking<Unit> {
        val invite = assertNotNull(done(a.c.createInvite(Side.WHITE, 3)))
        liveA.watch(invite.gameId)
        liveA.watch("0".repeat(64))
        assertEquals(0, relay.liveOpens, "no socket for an invite or an unknown Game")
        done(b.c.redeemInvite(assertNotNull(invite.invite?.code)))
        a.c.syncAll()
        liveA.watch(invite.gameId)
        liveA.reconcile()
        assertEquals(1, relay.liveOpens, "the started Game")
        // The other phone resigns; the Game is over, and its socket stays for a rematch offer.
        done(b.c.resign(invite.gameId))
        assertEquals(Stage.OVER, a.game(invite.gameId).stage)
        assertTrue(liveA.view.open)
    }

    @Test
    fun `watching another Game closes the first`() = runBlocking<Unit> {
        val first = started()
        val second = started()
        liveA.watch(first)
        liveA.watch(second)
        assertEquals(0, relay.liveSockets(first))
        assertEquals(1, relay.liveSockets(second))
        assertEquals(second, liveA.view.gameId)
        liveA.unwatch(first, now = true)
        assertTrue(liveA.view.open, "unwatching a Game no longer watched changes nothing")
    }

    @Test
    fun `a socket stuck opening is cancelled after 15 seconds and tried again`() = runBlocking<Unit> {
        val id = started()
        val hung = mutableListOf<Boolean>()
        // A Relay that takes the connection and never answers the upgrade: no callback ever comes.
        val connector = LiveConnector { _, _ ->
            val index = hung.size
            hung += false
            object : LiveSocket {
                override fun send(text: String) {}
                override fun close() {
                    hung[index] = true
                }
            }
        }
        val owner = LiveOwner(b.c, connector, scope, clock = { relay.now }, tickMs = null)
        owner.watch(id)
        assertIs<LiveState.Connecting>(owner.state)
        pass(LiveConnection.CONNECT_TIMEOUT_MS - 1_000, owner)
        assertEquals(listOf(false), hung, "still opening")
        pass(1_000, owner)
        assertEquals(listOf(true, false), hung, "abandoned: the stuck call is closed, and a new ticket opens another at once")
        pass(LiveConnection.CONNECT_TIMEOUT_MS, owner)
        assertEquals(listOf(true, true), hung)
        assertEquals(LiveState.Backoff(2, relay.now + 5_000), owner.state, "the second in a row waits")
        pass(5_000, owner)
        assertEquals(listOf(true, true, false), hung, "a new socket after the wait")
        owner.unwatch(id, now = true)
        assertEquals(listOf(true, true, true), hung)
    }

    @Test
    fun `a pause closes the socket at once, even while the board waits out its grace`() = runBlocking<Unit> {
        val id = started()
        liveA.watch(id)
        liveB.watch(id)
        liveB.unwatch(id, now = false)
        assertTrue(liveB.view.open, "the Menu over the board: the grace runs")
        liveB.pause()
        assertFalse(liveB.view.open, "the Menu heard the pause, not the board")
        assertEquals(1, relay.liveSockets(id))
        assertFalse(liveA.view.live)
        val opens = relay.liveOpens
        pass(30_000, liveB)
        assertEquals(opens, relay.liveOpens, "nothing reopens until the board shows again")
        liveB.watch(id)
        assertTrue(liveB.view.open)
    }

    @Test
    fun `the ticker sleeps while the connection is Stopped and wakes on watch`() = runBlocking<Unit> {
        val id = started()
        val owner = LiveOwner(b.c, relay.live(), scope, clock = { relay.now }, tickMs = 3_600_000)
        assertFalse(owner.ticking)
        owner.watch(id)
        assertTrue(owner.ticking)
        another(b, id)
        assertEquals(LiveState.Stopped(LiveStop.REPLACED), owner.state)
        assertFalse(owner.ticking, "a Stopped connection has nothing to time")
        owner.watch(id)
        assertTrue(owner.ticking, "a fresh show restarts it")
        owner.unwatch(id, now = false)
        assertTrue(owner.ticking, "the grace is timed")
        owner.pause()
        assertFalse(owner.ticking)
    }

    @Test
    fun `a pushed rematch acceptance reads every Game, so the new Game starts here at once`() = runBlocking<Unit> {
        val id = started()
        done(b.c.resign(id))
        a.c.sync(id)
        liveA.watch(id)
        assertTrue(liveA.view.open, "a Game that is over keeps its socket for a rematch")
        done(a.c.offerRematch(id))
        val fresh = assertNotNull(a.log(id).rematch).ref.gameId
        assertEquals(Stage.WAITING, a.game(fresh).stage)
        b.c.syncAll()
        done(b.c.acceptRematch(id))
        assertEquals(Stage.ACTIVE, a.game(fresh).stage, "read on the push, with no poll and no list")
        assertEquals(true, a.log(id).rematch?.accepted)
    }
}
