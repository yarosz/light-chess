package com.yarosz.chess.correspondence

import com.yarosz.chess.FinishedGames
import com.yarosz.chess.relay.FakeRelay
import com.yarosz.chess.relay.Protocol
import com.yarosz.chess.relay.Weather
import com.yarosz.chess.rules.Side
import java.time.ZoneOffset
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** Finished online Games move to `history.json` once nothing more can happen to them (PV97). */
class HistoryCompactionTest {
    private val relay = FakeRelay()
    private val a = Phone(relay, 1, "a")
    private val b = Phone(relay, 2, "b")

    @AfterTest
    fun clean() {
        a.clean(); b.clean()
    }

    private suspend fun started(): String {
        val invite = assertNotNull(done(a.createInvite(Side.WHITE, 3)))
        done(b.c.redeemInvite(invite.invite!!.code!!))
        a.c.syncAll()
        return invite.gameId
    }

    private suspend fun resigned(): String {
        val id = started()
        done(a.c.play(id, a.move(id, "e2e4")))
        b.c.syncAll()
        done(b.c.resign(id))
        a.c.syncAll()
        return id
    }

    /** Past the rematch window and the Contact exchange's grace: the chain is settled. */
    private fun settle() {
        relay.now += Correspondence.REMATCH_WINDOW_MS + Contacts.EXCHANGE_GRACE_MS + Protocol.DAY_MS
    }

    private fun rows(phone: Phone) = FinishedGames.merge(emptyList(), phone.c.games, ZoneOffset.UTC, moved = phone.c.finished)

    private fun file(phone: Phone, name: String) = phone.dir.resolve(name).readText()

    @Test
    fun `a finished Game moves to History once its chain is settled, and keeps its row through a relaunch`() = runBlocking<Unit> {
        val id = resigned()
        val row = rows(a).single().text
        val game = a.log(id).game
        a.c.syncAll()
        assertNotNull(a.c.game(id), "within the rematch window it stays where it can change")
        settle()
        a.c.syncAll()
        assertNull(a.c.game(id))
        assertEquals(listOf(id), a.c.finished.map { it.id })
        assertFalse(id in file(a, CorrespondenceStore.FILE))
        a.restart()
        assertEquals(listOf(row), rows(a).map { it.text })
        assertEquals(game.events, rows(a).single().record!!.game.events, "opening it replays the same Game")
        assertTrue(file(a, HistoryStore.FILE).length < 2_000, "a compact record, not the wire log")
    }

    @Test
    fun `each way a Game ends replays from its record`() = runBlocking<Unit> {
        val resigned = resigned()
        val drawn = started().also { id ->
            done(a.c.play(id, a.move(id, "e2e4")))
            done(a.c.offerDraw(id))
            b.c.syncAll()
            done(b.c.acceptDraw(id))
            a.c.syncAll()
        }
        val before = listOf(resigned, drawn).map { a.game(it) }
        val timed = started().also { id ->
            done(a.c.play(id, a.move(id, "e2e4")))
            relay.now += 4 * Protocol.DAY_MS
            a.c.syncAll()
        }
        for (game in before + a.game(timed)) {
            val id = game.gameId
            assertEquals(Stage.OVER, game.stage, id)
            val record = assertNotNull(HistoryRecord.of(game))
            val decoded = assertNotNull(HistoryData.decode(HistoryData(games = listOf(record)).encode())).games.single()
            assertEquals(game.log!!.game.events, decoded.game().events)
            assertEquals(game.log!!.game.result, decoded.game().result)
        }
        assertNull(HistoryRecord.of(a.game(started())), "a Game still played has no record")
    }

    @Test
    fun `History's rows come from the record, with no replay until a Game is opened`() {
        val broken = HistoryRecord(id = "%064x".format(1), v = "2.0", side = Side.WHITE, label = "ABCD", startedAt = 0, endedAt = 86_400_000L, winner = Side.BLACK, events = "e2e4 zz")
        val row = FinishedGames.merge(emptyList(), emptyList(), ZoneOffset.UTC, moved = listOf(broken)).single()
        assertEquals("1970.01.02 · ABCD · Lost", row.text)
        assertNull(row.record, "a record that no longer reads opens nothing")
    }

    @Test
    fun `today's file moves its settled Games to History at the first start, with no sync`() = runBlocking<Unit> {
        val id = resigned()
        settle()
        val before = Correspondence(com.yarosz.chess.relay.RelayClient(a.transport), a.store) { relay.now }
        assertEquals(id, before.games.single { it.stage == Stage.OVER }.gameId, "an older Chess keeps it in its file")
        val calls = a.transport.delivered
        a.restart()
        assertEquals(calls, a.transport.delivered, "nothing asked of the Relay")
        assertNull(a.c.game(id))
        assertEquals(listOf(id), a.c.finished.map { it.id })
    }

    @Test
    fun `a History file that doesn't read is kept as it is, and its Games stay where they are until it reads`() = runBlocking<Unit> {
        val id = resigned()
        settle()
        val file = a.dir.resolve(HistoryStore.FILE)
        file.writeText("not History")
        a.restart()
        a.c.syncAll()
        assertEquals("not History", file.readText(), "never written over")
        assertNotNull(a.c.game(id), "still in correspondence.json, so still in History")
        assertEquals(1, rows(a).size)
        file.writeText(HistoryData().encode())
        a.c.moveSettled()
        assertNull(a.c.game(id))
        assertEquals(listOf(id), a.c.finished.map { it.id })
    }

    @Test
    fun `a History write that fails at start throws nothing and moves nothing, and the next start moves it`() = runBlocking<Unit> {
        val id = resigned()
        settle()
        // A directory where the temp file goes: the write fails as on a full disk.
        val blocker = a.dir.resolve(HistoryStore.FILE + ".tmp").apply { mkdirs() }
        a.restart()
        assertNotNull(a.c.game(id))
        assertEquals(emptyList(), a.c.finished)
        blocker.delete()
        a.restart()
        assertNull(a.c.game(id))
        assertEquals(listOf(id), a.c.finished.map { it.id })
    }

    @Test
    fun `a Game in both files after a stop between the two saves is History's`() = runBlocking<Unit> {
        val id = resigned()
        val live = a.game(id)
        a.history.save(HistoryData(games = listOf(checkNotNull(HistoryRecord.of(live)))))
        a.restart()
        assertNull(a.c.game(id))
        assertEquals(1, rows(a).size)
    }

    @Test
    fun `a chain still waiting on something stays, an own rematch offer or a Seat being taken`() = runBlocking<Unit> {
        val offered = resigned()
        done(a.c.offerRematch(offered))
        settle()
        a.c.syncAll()
        assertNotNull(a.c.game(offered), "its own offer is still read for an answer")

        val accepting = resigned()
        done(a.c.offerRematch(accepting))
        b.c.syncAll()
        b.weather = Weather(offline = 1.0)
        refused(b.c.acceptRematch(accepting), Refusal.OFFLINE)
        settle()
        b.c.syncAll()
        assertNotNull(b.c.game(accepting), "the rematch's Seat is still being taken")
        b.weather = Weather()
    }

    @Test
    fun `a hidden finished Game moves too, and History keeps it`() = runBlocking<Unit> {
        val id = resigned()
        done(a.c.hide(id))
        settle()
        a.c.syncAll()
        assertEquals(listOf(id), a.c.finished.map { it.id })
        assertEquals(1, rows(a).size)
    }

    @Test
    fun `once moved, the Relay's deletion asks nothing of the phone and History keeps the Game`() = runBlocking<Unit> {
        val id = resigned()
        settle()
        a.c.syncAll()
        relay.delete(id)
        val calls = a.transport.delivered
        repeat(3) { a.c.syncAll() }
        assertEquals(calls, a.transport.delivered)
        assertEquals(listOf(id), a.c.finished.map { it.id })
    }

    @Test
    fun `History keeps 50 moved Games, newest first, until the gate lifts the cap`() {
        val record = HistoryRecord(id = "", v = "2.0", side = Side.WHITE, label = "ABCD", startedAt = 0, endedAt = 0, events = "e2e4 resign:black")
        val data = HistoryData().with((1..HistoryData.CAP + 5).map { record.copy(id = "%064x".format(it), endedAt = it.toLong()) })
        assertEquals((HistoryData.CAP + 5 downTo 6).map { it.toLong() }, data.games.map { it.endedAt })
        assertEquals(data, data.with(data.games.take(3)), "a record already there is not added twice")
    }
}
