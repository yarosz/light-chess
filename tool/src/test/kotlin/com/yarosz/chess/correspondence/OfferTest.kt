package com.yarosz.chess.correspondence

import com.yarosz.chess.UiCopy
import com.yarosz.chess.relay.FakeRelay
import com.yarosz.chess.relay.Major
import com.yarosz.chess.relay.Protocol
import com.yarosz.chess.relay.Weather
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/**
 * Find an opponent's Offer on the phone (protocol 2.1, PV51): a Ticket that finds no one at its own
 * days per Move is told of someone waiting at other days, and the user may play there instead. The
 * waiting phone is never asked; two phones accepting the same Ticket get one Game and one "No one is
 * waiting there now", and the loser keeps waiting at its own days.
 */
class OfferTest {

    private val relay = FakeRelay()
    private val a = Phone(relay, 1, "a")
    private val b = Phone(relay, 2, "b")
    private val c = Phone(relay, 3, "c")

    @AfterTest
    fun cleanUp() {
        a.clean()
        b.clean()
        c.clean()
    }

    @Test
    fun `an Offer reaches only the arriving phone, and accepting it plays at the waiting phone's days`() = runBlocking<Unit> {
        assertNull(done(a.c.findOpponent(3)))
        assertNull(a.c.ticket!!.offer, "no one else waits")
        assertNull(done(b.c.findOpponent(1)))
        val ticket = assertNotNull(b.c.ticket)
        assertEquals(3, ticket.offer)
        assertEquals(3, ticket.shownOffer)
        a.c.syncAll()
        assertNull(a.c.ticket!!.offer, "the waiting phone is never asked")

        val game = assertNotNull(done(b.c.acceptOffer()))
        assertEquals(3, game.daysPerMove)
        assertEquals(Major.V2, game.major)
        assertEquals(ticket.secret, game.seat.secret, "the Ticket's secret is the Seat's")
        assertNull(b.c.ticket)
        assertTrue(relay.requests.contains("POST /v2/match/accept"))

        a.c.syncAll()
        assertNull(a.c.ticket)
        val mine = a.game(game.gameId)
        assertEquals(3, mine.daysPerMove, "the waiting phone gets the Game it asked for")
        assertEquals(game.seat.side.opponent, mine.seat.side)
        assertEquals(0, relay.waitingTickets(), "the 1-day Ticket went with the accept")
    }

    @Test
    fun `declining keeps waiting at the Ticket's own days, and a read never brings the Offer back`() = runBlocking<Unit> {
        done(a.c.findOpponent(3))
        done(b.c.findOpponent(1))
        assertEquals(3, b.c.ticket!!.offer)
        done(b.c.declineOffer())
        assertNull(b.c.ticket!!.offer)
        assertNull(done(b.c.readTicket()))
        assertNull(b.c.ticket!!.offer, "GET carries no Offer")
        assertEquals(2, relay.waitingTickets())
        val game = assertNotNull(done(c.c.findOpponent(1)), "a later 1-day Ticket pairs with the declined one")
        b.c.syncAll()
        assertEquals(1, b.game(game.gameId).daysPerMove)
    }

    @Test
    fun `two phones accept the same Ticket, one gets the Game and the other keeps waiting`() = runBlocking<Unit> {
        done(a.c.findOpponent(3))
        done(b.c.findOpponent(1))
        done(c.c.findOpponent(7))
        assertEquals(3, b.c.ticket!!.offer)
        assertEquals(3, c.c.ticket!!.offer)
        val game = assertNotNull(done(b.c.acceptOffer()))
        refused(c.c.acceptOffer(), Refusal.OFFER_GONE)
        val still = assertNotNull(c.c.ticket)
        assertTrue(still.open)
        assertNull(still.accepting)
        assertNull(still.offer)
        assertEquals(7, still.daysPerMove)
        assertEquals(UiCopy.OFFER_GONE, UiCopy.refusal(Refusal.OFFER_GONE))
        a.c.syncAll()
        assertEquals(game.gameId, a.c.games.single().gameId)
        assertEquals(1, relay.waitingTickets(), "only the 7-day Ticket waits")
    }

    @Test
    fun `an accept whose answer was lost is sent again and gets the same Game (W9)`() = runBlocking<Unit> {
        done(a.c.findOpponent(3))
        done(b.c.findOpponent(7))
        b.weather = Weather(lostResponse = 1.0)
        refused(b.c.acceptOffer(), Refusal.OFFLINE)
        val saved = assertNotNull(b.c.ticket)
        assertEquals(3, saved.accepting)
        assertTrue(saved.unsent)
        assertNull(saved.shownOffer)
        b.restart()
        b.weather = Weather()
        b.c.syncAll()
        assertNull(b.c.ticket)
        val game = b.c.games.single()
        assertEquals(3, game.daysPerMove)
        a.c.syncAll()
        assertEquals(game.gameId, a.c.games.single().gameId)
    }

    @Test
    fun `an accept that finds the Ticket paired at its own days first opens that Game`() = runBlocking<Unit> {
        done(a.c.findOpponent(3))
        done(b.c.findOpponent(1))
        assertEquals(3, b.c.ticket!!.offer)
        val paired = assertNotNull(done(c.c.findOpponent(1)))
        val game = assertNotNull(done(b.c.acceptOffer()))
        assertEquals(paired.gameId, game.gameId)
        assertEquals(1, game.daysPerMove)
    }

    @Test
    fun `a cancel while an accept waits to send still turns a stored accept into the Game`() = runBlocking<Unit> {
        done(a.c.findOpponent(3))
        done(b.c.findOpponent(1))
        b.weather = Weather(lostResponse = 1.0)
        refused(b.c.acceptOffer(), Refusal.OFFLINE)
        b.weather = Weather()
        val game = assertNotNull(refused(b.c.cancelFind(), Refusal.ALREADY_MATCHED))
        assertEquals(3, game.daysPerMove)
    }

    @Test
    fun `a 2_0 Relay sends no Offer, and the phone waits as before`() = runBlocking<Unit> {
        relay.offers = false
        done(a.c.findOpponent(3))
        done(b.c.findOpponent(1))
        assertNull(b.c.ticket!!.offer)
        refused(b.c.acceptOffer(), Refusal.NOT_ALLOWED)
        assertTrue(relay.requests.none { it.contains("/match/accept") })
    }

    @Test
    fun `the Offer's words`() {
        assertEquals("No one else is waiting at 1 day per move. Someone is waiting at 3 days.", UiCopy.offer(1, 3))
        assertEquals("Play at 3 days per move", UiCopy.playAt(3))
        assertEquals("Keep waiting at 1 day", UiCopy.keepWaitingAt(1))
        assertEquals("2.1", Protocol.OFFER_VERSION)
    }
}
