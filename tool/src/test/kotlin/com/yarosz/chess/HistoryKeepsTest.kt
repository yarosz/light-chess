package com.yarosz.chess

import com.yarosz.chess.correspondence.CorrespondenceData
import com.yarosz.chess.correspondence.CorrespondenceStore
import com.yarosz.chess.correspondence.HaltReason
import com.yarosz.chess.correspondence.Phone
import com.yarosz.chess.correspondence.Stage
import com.yarosz.chess.correspondence.done
import com.yarosz.chess.relay.FakeRelay
import com.yarosz.chess.rules.Side
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/**
 * History keeps every finished online Game (PV96, PV97):
 * Hide game only takes one off Play online.
 */
class HistoryKeepsTest {
    private val relay = FakeRelay()
    private val a = Phone(relay, 1, "a")
    private val b = Phone(relay, 2, "b")

    @AfterTest
    fun clean() {
        a.clean(); b.clean()
    }

    private suspend fun finished(): String {
        val invite = assertNotNull(done(a.createInvite(Side.WHITE, 3)))
        done(b.c.redeemInvite(invite.invite!!.code!!))
        a.c.syncAll()
        val id = invite.gameId
        done(a.c.play(id, a.move(id, "e2e4")))
        b.c.syncAll()
        done(b.c.resign(id))
        a.c.syncAll()
        return id
    }

    private fun history(phone: Phone) = FinishedGames.merge(emptyList(), phone.c.games, moved = phone.c.finished)

    private fun rows(phone: Phone) = FriendRows.of(phone.c.games, phone.c.seats, relay.now)

    @Test
    fun `a hidden finished Game stays in History through a relaunch, and is off Play online`() = runBlocking<Unit> {
        val id = finished()
        assertEquals(1, rows(a).size)
        val inHistory = history(a).single().text
        done(a.c.hide(id))
        assertTrue(rows(a).isEmpty())
        a.restart()
        assertEquals(true, a.game(id).hidden)
        assertEquals(listOf(inHistory), history(a).map { it.text })
        assertTrue(rows(a).isEmpty(), "still off Play online after the relaunch")
        a.c.syncAll()
        a.restart()
        assertEquals(listOf(inHistory), history(a).map { it.text })
    }

    @Test
    fun `a hidden Game is read for no rematch, so a late offer doesn't bring it back`() = runBlocking<Unit> {
        val id = finished()
        done(a.c.hide(id))
        done(b.c.offerRematch(id))
        a.c.syncAll()
        assertEquals(null, a.log(id).rematch)
        assertTrue(rows(a).isEmpty())
        assertEquals(1, history(a).size)
    }

    @Test
    fun `a finished Game the Relay deletes stays in History, stopped as deleted`() = runBlocking<Unit> {
        val id = finished()
        relay.delete(id)
        for (phone in listOf(a, b)) {
            phone.c.syncAll()
            phone.restart()
            assertEquals(HaltReason.GONE, phone.game(id).halt?.reason, phone.name)
            assertEquals(Stage.OVER, phone.game(id).stage)
            assertEquals(1, history(phone).size, phone.name)
        }
        relay.now += 49 * 3_600_000L
        a.c.syncAll()
        assertEquals(1, history(a).size, "and after the rematch window")
    }

    @Test
    fun `correspondence json drops no finished Game, hidden or not, however many (PV97 lifts PV96's cap)`() = runBlocking<Unit> {
        val over = a.game(finished())
        fun numbered(n: Int) = "%064x".format(n).let { id -> over.copy(gameId = id, entries = over.entries.map { it.copy(gameId = id) }, closedAt = n.toLong(), hidden = n % 2 == 0) }
        var data = CorrespondenceData()
        for (n in 1..60) data = data.with(numbered(n))
        data = data.without("%064x".format(7))
        assertEquals((1..60).map { "%064x".format(it) }.toSet(), data.games.map { it.gameId }.toSet(), "only the move to History takes a finished Game out")
        val dir = Files.createTempDirectory("history-keeps").toFile()
        try {
            CorrespondenceStore(dir).save(data)
            val loaded = assertNotNull(CorrespondenceStore(dir).load())
            assertEquals(60, FinishedGames.merge(emptyList(), loaded.games).size)
        } finally {
            dir.deleteRecursively()
        }
    }
}
