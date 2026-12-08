package com.yarosz.chess.correspondence

import com.yarosz.chess.ActionBarLayout
import com.yarosz.chess.FindLine
import com.yarosz.chess.FindRow
import com.yarosz.chess.FindTap
import com.yarosz.chess.UiCopy
import com.yarosz.chess.WaitingPage
import com.yarosz.chess.relay.FakeRelay
import com.yarosz.chess.relay.Major
import com.yarosz.chess.relay.Protocol
import com.yarosz.chess.relay.RelayClient
import com.yarosz.chess.relay.RelayReply
import com.yarosz.chess.relay.RelayRequest
import com.yarosz.chess.relay.RelayResponse
import com.yarosz.chess.relay.RelayTransport
import com.yarosz.chess.relay.Ticket
import com.yarosz.chess.relay.TicketBody
import com.yarosz.chess.relay.Weather
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking

/**
 * Find an opponent's Switch (protocol 2.1, chessfax/relay ADR 0008, decision log PV61): a waiting
 * answer's `waitingTimeControls`, the one Switch the phone proposes, `POST /v3/match/switch` and its
 * answers. The Ticket that waited first is never asked anything and gets its own Time Control.
 */
class SwitchTest {

    private val relay = FakeRelay()

    /** Every request body the phones send, by path. */
    private val sent = mutableListOf<RelayRequest>()
    private val recording = { inner: RelayTransport -> RelayTransport { request -> sent += request; inner.exchange(request) } }

    private val a = Phone(relay, 1, "a")
    private val b = Phone(relay, 2, "b", wrap = recording)
    private val c = Phone(relay, 3, "c")

    @AfterTest
    fun cleanUp() {
        listOf(a, b, c).forEach { it.clean() }
    }

    // ---- The field ---------------------------------------------------------------------------

    /** A waiting answer as protocol/vectors/match-v2.1.json `waiting_with_others_elsewhere` gives it (offer order: 7 days waited longest). */
    private val withOthers = """{ "status": "waiting", "ticketExpiresAt": 1790604800000,
        "waitingTimeControls": [{ "kind": "correspondence", "days": 7 }, { "kind": "correspondence", "days": 1 }] }"""

    private fun read(body: String): Ticket {
        val client = RelayClient { RelayResponse(200, body) }
        val reply = runBlocking { client.ticket("A".repeat(43)) }
        return assertIs<RelayReply.Ok<Ticket>>(reply, "$reply").value
    }

    @Test
    fun `waitingTimeControls is read when present, and absent reads as none, as from a 2_0 Relay`() {
        assertEquals(Ticket.Waiting(1790604800000, listOf(7, 1)), read(withOthers), "in the Relay's offer order, not sorted")
        val nearerFirst = """{ "status": "waiting", "ticketExpiresAt": 1790604800000,
            "waitingTimeControls": [{ "kind": "correspondence", "days": 1 }, { "kind": "correspondence", "days": 7 }] }"""
        assertEquals(Ticket.Waiting(1790604800000, listOf(1, 7)), read(nearerFirst))
        assertEquals(Ticket.Waiting(1790604800000), read("""{ "status": "waiting", "ticketExpiresAt": 1790604800000 }"""))
        val raw = Protocol.json.decodeFromString(TicketBody.serializer(), """{ "status": "waiting", "ticketExpiresAt": 1 }""")
        assertNull(raw.waitingTimeControls)
    }

    @Test
    fun `an element the phone can't play is dropped, not the answer`() {
        val later = """{ "status": "waiting", "ticketExpiresAt": 5, "waitingTimeControls": [
            { "kind": "live", "base": 300, "increment": 5 }, { "kind": "correspondence", "days": 14 }, "odd", { "kind": "correspondence", "days": 3 } ] }"""
        assertEquals(Ticket.Waiting(5, listOf(3)), read(later))
    }

    // ---- Proposing a Switch -------------------------------------------------------------------

    @Test
    fun `only the later Ticket hears of the other, and a Switch is proposed only while it waits with one listed`() = runBlocking<Unit> {
        assertNull(done(a.c.findOpponent(1)))
        assertNull(a.c.ticket!!.switchDays, "nothing else waits")
        assertNull(done(b.c.findOpponent(3)))
        val later = b.c.ticket!!
        assertEquals(listOf(1), later.waitingDays)
        assertEquals(1, later.switchDays)
        assertNull(done(a.c.readTicket()))
        assertEquals(emptyList(), a.c.ticket!!.waitingDays, "the Ticket that waited first is never told")
        assertNull(a.c.ticket!!.switchDays)
    }

    @Test
    fun `a 2_0 Relay lists nothing, so nothing is proposed`() = runBlocking<Unit> {
        relay.switches = false
        done(a.c.findOpponent(1))
        done(b.c.findOpponent(3))
        assertEquals(emptyList(), b.c.ticket!!.waitingDays)
        assertNull(b.c.ticket!!.switchDays)
    }

    @Test
    fun `a Ticket not yet answered proposes nothing`() {
        val unsent = OpenTicket("s", 3, expiresAt = null, waitingDays = listOf(1))
        assertNull(unsent.switchDays)
        assertNull(unsent.copy(expiresAt = 9, cancelling = true).switchDays)
        assertNull(unsent.copy(expiresAt = 9, expired = true).switchDays)
        assertEquals(1, unsent.copy(expiresAt = 9).switchDays)
    }

    @Test
    fun `one Switch at a time, in the Relay's order, the next once the first has gone`() = runBlocking<Unit> {
        // The phone offers the list as the Relay orders it (owner, 2026-12-08), not the nearest days.
        assertEquals(7, OpenTicket("s", 3, 9, waitingDays = listOf(7, 1)).switchDays)
        assertEquals(1, OpenTicket("s", 3, 9, waitingDays = listOf(1, 7)).switchDays)
        assertEquals(1, OpenTicket("s", 7, 9, waitingDays = listOf(1, 3)).switchDays)
        done(a.c.findOpponent(7))
        relay.now += 2 * 3_600_000
        done(c.c.findOpponent(1))
        done(b.c.findOpponent(3))
        assertEquals(listOf(7, 1), b.c.ticket!!.waitingDays, "the Relay's order: 7 days has waited two hours longest")
        assertEquals(7, b.c.ticket!!.switchDays, "first listed, though 1 day is nearer")
        done(a.c.cancelFind())
        done(b.c.readTicket())
        assertEquals(1, b.c.ticket!!.switchDays, "then the next, once the first is gone")
        assertTrue(sent.none { it.path.endsWith("/match/switch") })
        assertEquals(3, b.c.ticket!!.daysPerMove, "and the Ticket keeps waiting at its own days")
    }

    // ---- Switching ----------------------------------------------------------------------------

    @Test
    fun `a Switch pairs with the Ticket that waited, and both get the Game at that Ticket's days`() = runBlocking<Unit> {
        done(a.c.findOpponent(7))
        val secret = run { done(b.c.findOpponent(3)); b.c.ticket!!.secret }
        val game = assertNotNull(done(b.c.switchTicket(7)))
        assertEquals(7, game.daysPerMove)
        assertEquals(Stage.ACTIVE, game.stage)
        assertEquals(secret, game.seat.secret, "the Ticket's secret is the Seat's")
        assertNull(b.c.ticket)
        val request = sent.last()
        assertEquals("POST", request.method)
        assertEquals("/v3/match/switch", request.path)
        assertEquals(secret, request.bearer)
        assertEquals("""{"v":"3.0","timeControl":{"kind":"correspondence","days":7}}""", request.body)
        a.c.syncAll()
        val theirs = a.game(game.gameId)
        assertEquals(7, theirs.daysPerMove, "the waiting player gets exactly the days they chose")
        assertEquals(game.seat.side.opponent, theirs.seat.side)
        assertNull(a.c.ticket)
        val opening = sent.filter { it.path == "/v3/match" && it.method == "POST" }.single().body!!
        assertTrue(""""v":"3.0"""" in opening, "a Ticket is opened on 3.0: $opening")
        assertEquals(Major.V2, game.major, "the matched answer's v is the pin: the Relay's default, 2.0")
    }

    @Test
    fun `no_ticket_waiting keeps the Ticket waiting at its own days, and says so`() = runBlocking<Unit> {
        done(a.c.findOpponent(1))
        done(b.c.findOpponent(3))
        val before = b.c.ticket!!
        done(a.c.cancelFind())
        refused(b.c.switchTicket(1), Refusal.NO_TICKET_WAITING)
        val after = assertNotNull(b.c.ticket)
        assertTrue(after.open)
        assertEquals(3, after.daysPerMove)
        assertEquals(before.secret, after.secret)
        assertEquals(before.expiresAt, after.expiresAt)
        assertNull(after.switchingTo)
        assertNull(after.switchDays)
        assertEquals("No one is waiting there now", UiCopy.refusal(Refusal.NO_TICKET_WAITING))
        assertEquals(1, relay.waitingTickets())
        val game = assertNotNull(done(c.c.findOpponent(3)), "it still pairs at its own days")
        assertEquals(3, game.daysPerMove)
    }

    @Test
    fun `two Switches toward one Ticket, one wins and the other keeps waiting`() = runBlocking<Unit> {
        done(a.c.findOpponent(7))
        done(b.c.findOpponent(3))
        done(c.c.findOpponent(1))
        val (first, second) = coroutineScope {
            val one = async(Dispatchers.Default) { b.c.switchTicket(7) }
            val two = async(Dispatchers.Default) { c.c.switchTicket(7) }
            one.await() to two.await()
        }
        val outcomes = listOf(first, second)
        assertEquals(1, outcomes.count { it is Delivery.Done && it.game != null })
        assertEquals(1, outcomes.count { it is Delivery.Refused && it.reason == Refusal.NO_TICKET_WAITING })
        val loser = if (first is Delivery.Done) c else b
        assertTrue(loser.c.ticket!!.open)
        assertEquals(1, relay.waitingTickets())
    }

    @Test
    fun `a Switch whose answer was lost is sent again, and its Game is taken at the switched days`() = runBlocking<Unit> {
        done(a.c.findOpponent(1))
        done(b.c.findOpponent(3))
        b.weather = Weather(lostResponse = 1.0)
        refused(b.c.switchTicket(1), Refusal.OFFLINE)
        val saved = b.c.ticket!!
        assertEquals(1, saved.switchingTo)
        assertTrue(saved.unsent)
        assertNull(saved.switchDays)
        b.restart()
        b.weather = Weather()
        val game = assertNotNull(done(b.c.readTicket()), "ticket_matched, then the Game read")
        assertEquals(1, game.daysPerMove)
        a.c.syncAll()
        assertEquals(game.gameId, a.c.games.single().gameId)
    }

    @Test
    fun `a Switch that may have paired still takes its Game after a refusal the phone can't name`() = runBlocking<Unit> {
        var refuseSwitch = false
        val refusing = { inner: RelayTransport ->
            RelayTransport { request ->
                if (refuseSwitch && request.path.endsWith("/match/switch")) RelayResponse(429, """{"error":{"code":"rate_limited","message":"Slow down"}}""")
                else inner.exchange(request)
            }
        }
        val d = Phone(relay, 4, "d", wrap = refusing)
        try {
            done(a.c.findOpponent(1))
            done(d.c.findOpponent(3))
            d.weather = Weather(lostResponse = 1.0)
            refused(d.c.switchTicket(1), Refusal.OFFLINE)
            d.weather = Weather()
            refuseSwitch = true
            refused(d.c.readTicket(), Refusal.RATE_LIMITED)
            val game = assertNotNull(done(d.c.readTicket()), "the Relay paired the Switch: its Game, not Update Chess")
            assertEquals(1, game.daysPerMove)
            assertNull(d.c.ticket)
            a.c.syncAll()
            assertEquals(game.gameId, a.c.games.single().gameId)
        } finally {
            d.clean()
        }
    }

    @Test
    fun `a Ticket saved before 2_1 loads, matched only at its own days`() {
        val saved = CorrespondenceData.decode("""{"schemaVersion":1,"ticket":{"secret":"s","daysPerMove":3,"expiresAt":9}}""")
        val ticket = assertNotNull(saved?.ticket)
        assertEquals(listOf(3), ticket.matchDays)
        assertNull(ticket.switchingTo)
        assertTrue(!ticket.unsent)
    }

    @Test
    fun `a Ticket saved with a declined speed from round 2 loads, and that speed is offered again`() {
        val saved = CorrespondenceData.decode("""{"schemaVersion":1,"ticket":{"secret":"s","daysPerMove":3,"expiresAt":9,"waitingDays":[1],"declinedDays":[1]}}""")
        assertEquals(1, assertNotNull(saved?.ticket).switchDays)
    }

    @Test
    fun `a Switch saved with no record of being asked is still matched at its days`() {
        val saved = CorrespondenceData.decode("""{"schemaVersion":1,"ticket":{"secret":"s","daysPerMove":3,"expiresAt":9,"switchingTo":1}}""")
        assertEquals(setOf(3, 1), assertNotNull(saved?.ticket).matchDays.toSet())
    }

    @Test
    fun `a cancel while a Switch waits to send still takes the Game the Switch made`() = runBlocking<Unit> {
        done(a.c.findOpponent(7))
        done(b.c.findOpponent(3))
        b.weather = Weather(lostResponse = 1.0)
        refused(b.c.switchTicket(7), Refusal.OFFLINE)
        b.weather = Weather()
        val game = assertNotNull(refused(b.c.cancelFind(), Refusal.ALREADY_MATCHED))
        assertEquals(7, game.daysPerMove)
    }

    @Test
    fun `a match at any other Time Control is still refused`() = runBlocking<Unit> {
        // A Relay that pairs the Switch, then says the Game is at 3 days: neither the Ticket's 1 nor the 7 switched to.
        val wrong = { inner: RelayTransport ->
            RelayTransport { request ->
                val response = inner.exchange(request)
                RelayResponse(response.status, response.body.replace(""""kind":"correspondence","days":7""", """"kind":"correspondence","days":3"""), response.retryAfter)
            }
        }
        val d = Phone(relay, 4, "d", wrap = wrong)
        try {
            done(a.c.findOpponent(7))
            done(d.c.findOpponent(1))
            refused(d.c.switchTicket(7), Refusal.NEEDS_UPDATE)
            assertNull(d.c.ticket)
            assertTrue(d.c.games.isEmpty())
        } finally {
            d.clean()
        }
        // And with no Switch asked for, a match at other days than the Ticket's is refused as before 2.1.
        val e = Phone(relay, 5, "e", wrap = wrong)
        try {
            done(e.c.findOpponent(7))
            assertNotNull(done(c.c.findOpponent(7)))
            refused(e.c.readTicket(), Refusal.NEEDS_UPDATE)
            assertTrue(e.c.games.isEmpty())
        } finally {
            e.clean()
        }
    }

    @Test
    fun `a Switch is refused on the phone with no waiting Ticket, to its own days, or twice`() = runBlocking<Unit> {
        refused(b.c.switchTicket(1), Refusal.NOT_ALLOWED)
        done(b.c.findOpponent(3))
        refused(b.c.switchTicket(3), Refusal.NOT_ALLOWED)
        assertTrue(sent.none { it.path.endsWith("/match/switch") })
    }

    // ---- The page (owner, 2026-12-08: a yes/no question, and after NO or Back a row that asks it again)

    private fun of(ticket: OpenTicket, error: String? = null, asking: Boolean = false) =
        WaitingPage.of(ticket, now = ticket.expiresAt!! - 7 * Protocol.DAY_MS, error = error, asking = asking)

    private fun page(ticket: OpenTicket, error: String? = null) =
        assertIs<WaitingPage.Waiting>(of(ticket, error)).lines.map {
            when (it) {
                is FindLine -> (if (it.lighten) "~" else "") + it.text
                is FindRow -> ">" + it.text
            }
        }

    private fun question(ticket: OpenTicket) = assertIs<WaitingPage.Question>(of(ticket, asking = true)).let { listOf(it.text, it.note) }

    private fun bar(ticket: OpenTicket, asking: Boolean = false) = of(ticket, asking = asking).buttons.map { ActionBarLayout.label(it.label) }

    private fun spoken(ticket: OpenTicket) = of(ticket, asking = true).buttons.map { it.description }

    @Test
    fun `the question is only the question, with YES and NO in the bar, and YES switches`() = runBlocking<Unit> {
        done(a.c.findOpponent(1))
        done(b.c.findOpponent(3))
        val offered = b.c.ticket!!
        assertEquals(listOf("Play someone waiting at 1 day per move?", "You are waiting at 3 days."), question(offered))
        assertEquals(listOf("YES", "NO"), bar(offered, asking = true), "no CANCEL")
        assertEquals(listOf("Yes, play at 1 day per move", "No, keep waiting at 3 days per move"), spoken(offered))
        assertEquals(listOf(FindTap.YES, FindTap.NO), of(offered, asking = true).buttons.map { it.action })
        assertEquals(1, assertIs<WaitingPage.Question>(of(offered, asking = true)).days, "YES plays at the days it shows")

        assertNotNull(done(b.c.switchTicket(1)), "YES plays at 1 day")
        assertNull(b.c.ticket)
    }

    @Test
    fun `not asking, the waiting page holds a row for the offer, and CANCEL, and the row goes with the offer`() = runBlocking<Unit> {
        val alone = OpenTicket("s", 3, 9)
        assertEquals(listOf("Waiting for an opponent", "~Days per move · 3", "~Expires in 7d"), page(alone))
        assertEquals(listOf("CANCEL"), bar(alone))

        done(a.c.findOpponent(1))
        done(b.c.findOpponent(3))
        val offered = b.c.ticket!!
        assertEquals(listOf("Waiting for an opponent", "~Days per move · 3", "~Expires in 7d", ">Someone is waiting at 1 day ›"), page(offered))
        assertEquals(FindRow(1, "Someone is waiting at 1 day ›", "Someone is waiting at 1 day per move, open"), assertIs<WaitingPage.Waiting>(of(offered)).lines.last())
        assertEquals(listOf("CANCEL"), bar(offered))

        done(a.c.cancelFind())
        done(b.c.readTicket())
        assertEquals(listOf("Waiting for an opponent", "~Days per move · 3", "~Expires in 7d"), page(b.c.ticket!!))
        assertIs<WaitingPage.Waiting>(of(b.c.ticket!!, asking = true), "no question with no offer")
    }

    @Test
    fun `the question and row speak every speed, and the late answer and a Switch waiting to send read as before`() = runBlocking<Unit> {
        assertEquals(listOf("Play someone waiting at 3 days per move?", "You are waiting at 1 day."), question(OpenTicket("s", 1, 9, waitingDays = listOf(3))))
        assertEquals(listOf("Yes, play at 3 days per move", "No, keep waiting at 1 day per move"), spoken(OpenTicket("s", 1, 9, waitingDays = listOf(3))))
        assertEquals(listOf("Yes, play at 7 days per move", "No, keep waiting at 3 days per move"), spoken(OpenTicket("s", 3, 9, waitingDays = listOf(7))))
        assertEquals(">Someone is waiting at 7 days ›", page(OpenTicket("s", 3, 9, waitingDays = listOf(7))).last())

        done(a.c.findOpponent(1))
        done(b.c.findOpponent(3))
        done(a.c.cancelFind())
        refused(b.c.switchTicket(1), Refusal.NO_TICKET_WAITING)
        val late = b.c.ticket!!
        assertEquals("~No one is waiting there now", page(late, UiCopy.refusal(Refusal.NO_TICKET_WAITING)).last())
        assertEquals(listOf("CANCEL"), bar(late))

        val pending = late.copy(switchingTo = 7, waitingDays = listOf(7))
        assertEquals(listOf("Saved · will send", "~Switching to 7 days per move", "~Expires in 7d"), page(pending), "no row while a Switch waits to send")
        assertEquals(listOf("RETRY", "CANCEL"), bar(pending))
    }
}
