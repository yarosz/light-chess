package com.yarosz.chess.correspondence

import com.yarosz.chess.FinishedGames
import com.yarosz.chess.relay.FakeRelay
import com.yarosz.chess.relay.Major
import com.yarosz.chess.relay.Protocol
import com.yarosz.chess.relay.Weather
import com.yarosz.chess.rules.Side
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/**
 * Cancelling a Game before White's first Move (protocol 3.5, PV81), two phones through the fake Relay:
 * it ends for both with no Result, frees the slot and never enters History.
 */
class CancelGameTest {

    private val relay = FakeRelay()
    private val white = Phone(relay, 1, "white")
    private val black = Phone(relay, 2, "black")
    private val offline = Weather(offline = 1.0)
    private val day = Protocol.DAY_MS

    @AfterTest
    fun cleanUp() {
        white.clean()
        black.clean()
    }

    /** A Game [white] created and [black] joined; both have read the start. */
    private suspend fun started(days: Int = 3): String {
        val invite = assertNotNull(done(white.createInvite(Side.WHITE, days)))
        done(black.c.redeemInvite(assertNotNull(invite.invite?.code)))
        white.c.syncAll()
        black.c.syncAll()
        return invite.gameId
    }

    private fun Phone.slots() = Correspondence.slotsUsed(c.games, c.seats, c.ticket)

    private fun Phone.sawCancel(id: String, pendingDropped: Boolean = false) {
        val game = game(id)
        assertEquals(Halt(HaltReason.CANCELLED, pendingDropped = pendingDropped, stoppedAt = c.serverNow()), game.halt)
        assertNull(game.pending)
        assertFalse(game.takesASlot)
        assertEquals(0, slots())
        assertTrue(FinishedGames.merge(emptyList(), c.games).isEmpty(), "never in History")
        assertFalse(c.hasWork, "a cancelled Game is not read again")
    }

    @Test
    fun `either Seat cancels before the first Move, and the other phone sees it cancelled, with no slot and no History`() = runBlocking<Unit> {
        for (canceller in listOf(white, black)) {
            val other = if (canceller == white) black else white
            val id = started()
            assertEquals(1, canceller.slots())
            assertNull(done(canceller.c.cancelGame(id)))
            assertNull(canceller.c.game(id), "the canceller drops it")
            assertEquals(0, canceller.slots())
            assertTrue(relay.cancelled(id))
            other.c.syncAll()
            other.sawCancel(id)
            assertTrue(FinishedGames.merge(emptyList(), other.c.games).none { it.record?.game == other.log(id).game }, "never in History")
            done(other.c.remove(id))
            assertNull(other.c.game(id), "removed at once (PV101)")
        }
    }

    @Test
    fun `the cancel is offered only while the Relay's health says 3_5 or later, read on the usual sync`() = runBlocking<Unit> {
        assertFalse(white.c.cancelServed, "unknown before any answer")
        relay.protocol = "3.4"
        val id = started()
        assertFalse(white.c.cancelServed, "below 3.5")
        for (version in listOf("3.5", "3.10", "4.0")) {
            relay.protocol = version
            white.c.syncAll()
            assertTrue(white.c.cancelServed, version)
        }
        white.weather = offline
        white.c.syncAll()
        assertTrue(white.c.cancelServed, "an unanswered read keeps the last answer")
        white.weather = Weather()
        white.restart()
        assertTrue(white.c.cancelServed, "kept across a restart")
        relay.protocol = "3.4"
        white.c.syncAll()
        assertFalse(white.c.cancelServed, "a rollback hides it again")
        done(white.c.play(id, white.move(id, "e2e4")))
        relay.protocol = "3.5"
        white.c.syncAll()
        assertFalse(white.c.cancelServed, "no Game to cancel, so no read")
    }

    @Test
    fun `a cancel offline is saved, keeps the slot, takes no Move, and syncAll sends it`() = runBlocking<Unit> {
        val id = started()
        white.weather = offline
        assertTrue(queued(white.c.cancelGame(id)).cancelling)
        assertEquals(1, white.slots(), "the slot stays taken until the Relay answers")
        refused(white.c.play(id, white.move(id, "e2e4")), Refusal.NOT_ALLOWED)
        assertFalse(white.game(id).yourMove)
        assertFalse(white.game(id).canCancel(relay.now), "one cancel at a time")
        assertTrue(white.c.hasWork)
        white.restart()
        assertTrue(white.game(id).cancelling, "saved before it was sent (W9)")
        white.weather = Weather()
        white.c.syncAll()
        assertNull(white.c.game(id))
        assertEquals(0, white.slots())
        black.c.syncAll()
        black.sawCancel(id)
    }

    @Test
    fun `a cancel whose answer was lost reads the tombstone as its answer`() = runBlocking<Unit> {
        val id = started()
        white.weather = Weather(lostResponse = 1.0)
        queued(white.c.cancelGame(id))
        assertTrue(relay.cancelled(id))
        white.weather = Weather()
        assertNull(done(white.c.sync(id)))
        assertNull(white.c.game(id))
    }

    @Test
    fun `a cancel after White's Move was stored is refused as move_played, and the Game goes on`() = runBlocking<Unit> {
        val id = started()
        done(white.c.play(id, white.move(id, "e2e4")))
        assertTrue(black.game(id).canCancel(relay.now), "Black hasn't read the Move yet")
        val game = assertNotNull(refused(black.c.cancelGame(id), Refusal.MOVE_PLAYED))
        assertFalse(game.cancelling)
        assertNull(game.halt)
        assertEquals(1, game.log?.game?.ply, "the read brought White's Move")
        assertTrue(game.yourMove)
        assertFalse(game.canCancel(relay.now))
        assertFalse(relay.cancelled(id))
        assertTrue(game.cancelLost, "the screen says so")
        done(black.c.play(id, black.move(id, "e7e5")))
        assertFalse(black.game(id).cancelLost, "the user's next entry clears it")
    }

    @Test
    fun `a saved cancel that syncAll sends after White's Move is told as lost, and the Game goes on`() = runBlocking<Unit> {
        val id = started()
        black.weather = offline
        queued(black.c.cancelGame(id))
        done(white.c.play(id, white.move(id, "e2e4")))
        black.weather = Weather()
        black.c.syncAll()
        val game = black.game(id)
        assertFalse(game.cancelling)
        assertNull(game.halt)
        assertTrue(game.cancelLost)
        assertTrue(game.yourMove)
        assertEquals(1, black.slots())
    }

    @Test
    fun `White's first Move waiting to send when Black cancels is dropped, and the Menu says so`() = runBlocking<Unit> {
        val id = started()
        white.weather = offline
        queued(white.c.play(id, white.move(id, "e2e4")))
        assertNull(done(black.c.cancelGame(id)))
        white.weather = Weather()
        white.c.syncAll()
        white.sawCancel(id, pendingDropped = true)
        assertFalse(relay.exists(id), "the Relay keeps only the tombstone, and never stored the Move")
    }

    @Test
    fun `a Game the creator still holds as an invite, started and cancelled, stops as cancelled and takes no slot`() = runBlocking<Unit> {
        val invite = assertNotNull(done(white.createInvite(Side.BLACK)))
        val id = invite.gameId
        done(black.c.redeemInvite(assertNotNull(invite.invite?.code)))
        assertEquals(Side.WHITE, black.game(id).seat.side)
        assertNull(done(black.c.cancelGame(id)))
        assertEquals(Stage.WAITING, white.game(id).stage)
        white.c.syncAll()
        white.sawCancel(id)
        assertNull(white.game(id).invite)
    }

    @Test
    fun `a Relay older than 3_5 can't cancel, and the Game is kept`() = runBlocking<Unit> {
        val id = started()
        relay.cancels = false
        val game = assertNotNull(refused(black.c.cancelGame(id), Refusal.CANCEL_UNAVAILABLE))
        assertFalse(game.cancelling)
        assertNull(game.halt)
        assertEquals(1, black.slots())
        assertFalse(black.c.hasWork && black.game(id).cancelling)
        relay.cancels = true
        done(white.c.play(id, white.move(id, "e2e4")))
        black.c.syncAll()
        assertEquals(1, black.log(id).game.ply)
    }

    @Test
    fun `the rule refuses a cancel after a Move, with an entry waiting, and on a v1 Game`() = runBlocking<Unit> {
        val id = started()
        white.weather = offline
        queued(white.c.play(id, white.move(id, "e2e4")))
        refused(white.c.cancelGame(id), Refusal.NOT_ALLOWED)
        white.weather = Weather()
        white.c.syncAll()
        assertEquals(1, white.log(id).game.ply)
        refused(white.c.cancelGame(id), Refusal.NOT_ALLOWED)
        black.c.syncAll()
        refused(black.c.cancelGame(id), Refusal.NOT_ALLOWED)
        assertFalse(relay.cancelled(id))

        val older = Phone(relay, 3, "older", createsOn = Major.V1)
        val friend = Phone(relay, 4, "friend")
        try {
            val v1 = assertNotNull(done(older.createInvite(Side.WHITE)))
            done(friend.c.redeemInvite(assertNotNull(v1.invite?.code)))
            older.c.syncAll()
            assertEquals(Major.V1, older.game(v1.gameId).major)
            assertNull(older.game(v1.gameId).cancelOpensAt)
            refused(older.c.cancelGame(v1.gameId), Refusal.NOT_ALLOWED)
            refused(friend.c.cancelGame(v1.gameId), Refusal.NOT_ALLOWED)
        } finally {
            older.clean()
            friend.clean()
        }
    }

    @Test
    fun `past the Deadline there is no cancel`() = runBlocking<Unit> {
        val id = started(days = 1)
        relay.now += day
        assertFalse(black.game(id).canCancel(relay.now))
        refused(black.c.cancelGame(id), Refusal.NOT_ALLOWED)
    }

    @Test
    fun `in a rated Game White never cancels, and Black only from min(24 h, half of White's first-move time)`() = runBlocking<Unit> {
        for ((days, wait) in listOf(1 to day / 2, 3 to day, 7 to day)) {
            val id = started(days)
            relay.rate(id)
            white.c.syncAll()
            black.c.syncAll()
            val startedAt = assertNotNull(black.game(id).startedAt)
            assertTrue(white.game(id).rated && black.game(id).rated)
            assertNull(white.game(id).cancelOpensAt, "White never")
            assertEquals(startedAt + wait, black.game(id).cancelOpensAt, "$days days")
            relay.now = startedAt + wait - 1
            assertFalse(black.game(id).canCancel(relay.now), "$days days, 1 ms before")
            refused(black.c.cancelGame(id), Refusal.NOT_ALLOWED)
            relay.now = startedAt + wait
            assertTrue(black.game(id).canCancel(relay.now), "$days days, exactly at the wait")
            assertFalse(white.game(id).canCancel(relay.now))
            assertNull(done(black.c.cancelGame(id)))
            white.c.syncAll()
            white.sawCancel(id)
            done(white.c.remove(id))
            relay.now = FakeRelay.START
        }
    }

    @Test
    fun `a rated Game this phone hasn't read as rated gets the Relay's refusals, and learns it is rated`() = runBlocking<Unit> {
        val id = started()
        relay.rate(id)
        val early = assertNotNull(refused(black.c.cancelGame(id), Refusal.CANCEL_TOO_EARLY))
        assertTrue(early.rated)
        assertFalse(early.cancelling)
        assertEquals(assertNotNull(early.startedAt) + day, early.cancelOpensAt)
        val white = assertNotNull(refused(white.c.cancelGame(id), Refusal.NOT_ALLOWED))
        assertTrue(white.rated)
        assertNull(white.cancelOpensAt)
        assertEquals(1, relay.refusals["cancel_not_allowed"])
        assertFalse(relay.cancelled(id))
    }

    @Test
    fun `a cancelled Game's later requests get game_not_found with cancelled, for 30 days`() = runBlocking<Unit> {
        val id = started()
        assertNull(done(white.c.cancelGame(id)))
        relay.now += FakeRelay.RETENTION - 1
        black.c.syncAll()
        assertEquals(HaltReason.CANCELLED, black.game(id).halt?.reason)
        val id2 = started()
        assertNull(done(black.c.cancelGame(id2)))
        relay.now += FakeRelay.RETENTION
        white.c.syncAll()
        assertEquals(HaltReason.GONE, white.game(id2).halt?.reason, "after 30 days a cancel reads as a deletion")
    }
}
