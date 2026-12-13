package com.yarosz.chess

import com.yarosz.chess.correspondence.Correspondence
import com.yarosz.chess.correspondence.Halt
import com.yarosz.chess.correspondence.HaltReason
import com.yarosz.chess.correspondence.Phone
import com.yarosz.chess.correspondence.Refusal
import com.yarosz.chess.correspondence.done
import com.yarosz.chess.correspondence.refused
import com.yarosz.chess.relay.FakeRelay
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
 * A Game stopped before its end (PV101): Remove game deletes it at once, and it is deleted by itself 48 h
 * after it stopped. It is never in History.
 */
class StoppedGamesTest {
    private val relay = FakeRelay()
    private val a = Phone(relay, 1, "a")
    private val b = Phone(relay, 2, "b")
    private val hour = 3_600_000L

    @AfterTest
    fun clean() {
        a.clean(); b.clean()
    }

    /** A Game being played, White's Move made, that the Relay then deletes: stopped on [a] as GONE. */
    private suspend fun deleted(): String {
        val invite = assertNotNull(done(a.createInvite(Side.WHITE, 3)))
        done(b.c.redeemInvite(invite.invite!!.code!!))
        a.c.syncAll()
        val id = invite.gameId
        done(a.c.play(id, a.move(id, "e2e4")))
        relay.delete(id)
        a.c.syncAll()
        assertEquals(HaltReason.GONE, a.game(id).halt?.reason)
        return id
    }

    private fun history() = FinishedGames.merge(emptyList(), a.c.games)

    private fun rows() = FriendRows.of(a.c.games, a.c.seats, relay.now)

    private fun menu(id: String) = FriendMenu.of(a.game(id), FriendState(games = a.c.games), null, now = relay.now).map { it.text }

    @Test
    fun `Remove game deletes a stopped Game at once, and it was never in History`() = runBlocking<Unit> {
        val id = deleted()
        assertEquals(relay.now, a.game(id).halt?.stoppedAt)
        assertTrue(history().isEmpty())
        assertEquals(id, rows().single().gameId)
        done(a.c.remove(id))
        assertNull(a.c.game(id))
        assertTrue(rows().isEmpty())
        a.restart()
        assertNull(a.c.game(id), "gone from the file")
        assertTrue(history().isEmpty())
    }

    @Test
    fun `Remove game is only for a stopped Game, never one being played or finished`() = runBlocking<Unit> {
        val invite = assertNotNull(done(a.createInvite(Side.WHITE, 3)))
        done(b.c.redeemInvite(invite.invite!!.code!!))
        a.c.syncAll()
        val id = invite.gameId
        refused(a.c.remove(id), Refusal.NOT_ALLOWED)
        done(a.c.resign(id))
        refused(a.c.remove(id), Refusal.NOT_ALLOWED)
        assertEquals(1, history().size)
    }

    @Test
    fun `a stopped Game is deleted by itself 48 h after it stopped, counting across a relaunch`() = runBlocking<Unit> {
        val id = deleted()
        relay.now += 17 * hour
        a.restart()
        assertTrue("Removed in 31h." in menu(id), "${menu(id)}")
        relay.now += 31 * hour - 1
        a.restart()
        a.c.syncAll()
        assertNotNull(a.c.game(id), "still there 1 ms before")
        relay.now += 1
        assertTrue(a.c.games.none { it.gameId == id }, "off the phone's list at 48 h, before any sync")
        assertTrue(rows().isEmpty())
        a.c.syncAll()
        assertNull(a.store.load()?.game(id), "deleted from the file by the sync")
        assertTrue(history().isEmpty())
    }

    @Test
    fun `a relaunch past the 48 h deletes the Game before anything reads it`() = runBlocking<Unit> {
        val id = deleted()
        relay.now += 48 * hour
        a.restart()
        assertNull(a.c.game(id))
        assertNull(a.store.load()?.game(id), "and from the file")
    }

    /** [id]'s stop as a Chess before PV101 saved it: no stoppedAt, and hidden as #144's Hide game left it when [hidden]. */
    private fun savedBeforeStoppedAt(id: String, hidden: Boolean) {
        val saved = assertNotNull(a.store.load())
        val game = saved.games.single { it.gameId == id }
        a.store.save(saved.with(game.copy(halt = game.halt?.copy(stoppedAt = null), hidden = hidden)))
    }

    private suspend fun countsFromFirstSeen(hidden: Boolean) {
        val id = deleted()
        savedBeforeStoppedAt(id, hidden)
        relay.now += 5 * hour
        val firstSeen = relay.now
        a.restart()
        assertEquals(firstSeen, a.game(id).halt?.stoppedAt)
        assertEquals(firstSeen, a.store.load()?.game(id)?.halt?.stoppedAt, "saved at once")
        relay.now += 47 * hour
        a.restart()
        assertEquals(firstSeen, a.game(id).halt?.stoppedAt, "a relaunch never restarts the clock")
        assertEquals(hidden, a.game(id).hidden)
        relay.now += hour
        a.restart()
        assertNull(a.c.game(id), "deleted 48 h after this version first saw it")
        assertTrue(history().isEmpty())
    }

    @Test
    fun `a stop saved before stoppedAt counts from when this version first sees it, recorded once`() = runBlocking<Unit> {
        countsFromFirstSeen(hidden = false)
    }

    @Test
    fun `a stopped Game that Hide game hid before PV101 stays hidden, then leaves 48 h after first seen`() = runBlocking<Unit> {
        countsFromFirstSeen(hidden = true)
    }

    /** [a] White in five started Games, each stopped for its [reasons] entry, written as the store keeps them. */
    private suspend fun fiveStopped(reasons: List<HaltReason>): List<String> {
        val ids = reasons.map {
            val invite = assertNotNull(done(a.createInvite(Side.WHITE, 3)))
            relay.now += 61_000
            done(b.c.redeemInvite(invite.invite!!.code!!))
            invite.gameId
        }
        a.c.syncAll()
        val saved = assertNotNull(a.store.load())
        a.store.save(ids.zip(reasons).fold(saved) { data, (id, reason) ->
            data.with(assertNotNull(data.game(id)).copy(halt = Halt(reason, toolVersion = UiCopy.VERSION.takeIf { reason == HaltReason.NEEDS_UPDATE }, stoppedAt = relay.now.takeIf { reason != HaltReason.NEEDS_UPDATE })))
        })
        a.restart()
        return ids
    }

    @Test
    fun `a Game that can never continue holds no slot, so five of them don't block a new Game (PV101)`() = runBlocking<Unit> {
        val final = listOf(HaltReason.OUT_OF_SYNC, HaltReason.SEAT_LOST, HaltReason.GONE, HaltReason.CANCELLED, HaltReason.OUT_OF_SYNC)
        assertEquals((HaltReason.entries - HaltReason.NEEDS_UPDATE).toSet(), final.toSet())
        val ids = fiveStopped(final)
        for (id in ids) assertFalse(a.game(id).takesASlot, "${a.game(id).halt?.reason}")
        assertEquals(0, Correspondence.slotsUsed(a.c.games, a.c.seats, a.c.ticket))
        assertEquals(5, rows().size, "all still listed for their 48 h")
        assertNotNull(done(a.createInvite(Side.WHITE, 3)), "a new Game starts")
    }

    @Test
    fun `a Game stopped as Update Chess holds its slot, since an update lets it go on (PV101)`() = runBlocking<Unit> {
        val ids = fiveStopped(List(5) { HaltReason.NEEDS_UPDATE })
        for (id in ids) assertTrue(a.game(id).takesASlot)
        assertEquals(5, Correspondence.slotsUsed(a.c.games, a.c.seats, a.c.ticket))
        refused(a.createInvite(Side.WHITE, 3), Refusal.CAP_REACHED)
    }
}
