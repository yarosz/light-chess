package com.yarosz.chess

import com.yarosz.chess.GameOwnerTest.Companion.waitFor
import com.yarosz.chess.engine.EngineHost
import com.yarosz.chess.games.GameData
import com.yarosz.chess.games.GameRecord
import com.yarosz.chess.games.GameStore
import com.yarosz.chess.games.Pgn
import com.yarosz.chess.games.PgnHistoryData
import com.yarosz.chess.games.PgnHistoryStore
import com.yarosz.chess.games.PgnRecord
import com.yarosz.chess.games.SavedGame
import com.yarosz.chess.rules.DrawAcceptance
import com.yarosz.chess.rules.DrawOffer
import com.yarosz.chess.rules.Game
import com.yarosz.chess.rules.LostOnTime
import com.yarosz.chess.rules.Position
import com.yarosz.chess.rules.Resignation
import com.yarosz.chess.rules.Side
import java.io.File
import java.nio.file.Files
import java.time.ZoneOffset
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Finished Games against the computer move to `history-computer.json`, all but the newest (PV97). */
class ComputerHistoryTest {
    private val dir: File = Files.createTempDirectory("computer-history").toFile()
    private val host = EngineHost.shared

    @AfterTest
    fun cleanUp() {
        ModeOwner.forget(dir)
        dir.deleteRecursively()
    }

    private fun finished(n: Int) = GameRecord(Game.of() + Resignation(if (n % 2 == 0) Side.BLACK else Side.WHITE), Side.WHITE, level = 1 + n % 8, date = "2026.%02d.%02d".format(1 + (n - 1) / 28, 1 + (n - 1) % 28), takebacks = n)

    private fun owner(): GameOwner {
        val owner = GameOwner(dir, { error("no asset $it") }, host, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        waitFor("games.json read") { owner.state.value != null }
        return owner
    }

    private fun rows(owner: GameOwner) = FinishedGames.merge(owner.history.value, emptyList(), ZoneOffset.UTC).map { it.text }

    @Test
    fun `today's games json moves all but its newest finished Game at the first start, and History lists the same rows`() {
        var data = GameData()
        for (n in 1..5) data = data.save(finished(n))
        GameStore(dir).save(data)
        val before = data.history().map { UiCopy.gamesRow(it.date, it.level, it.game.result, it.userSide) }
        val owner = owner()
        waitFor("moved") { GameStore(dir).load()!!.finished.size == 1 }
        assertEquals(data.finished.take(1), GameStore(dir).load()!!.finished, "the newest stays, for X1's Takeback")
        assertEquals(4, PgnHistoryStore(dir).load()!!.games.size)
        waitFor("History refreshed") { owner.history.value.size == 5 }
        assertEquals(before, rows(owner))
        assertEquals(finished(1), owner.history.value.last().record(), "opening one reads its PGN")
    }

    @Test
    fun `a Game in both files after a stop between the saves is listed once`() {
        var data = GameData()
        for (n in 1..3) data = data.save(finished(n))
        GameStore(dir).save(data)
        PgnHistoryStore(dir).save(PgnHistoryData().with(listOfNotNull(PgnRecord.of(data.finished.last()))))
        val owner = owner()
        waitFor("moved") { GameStore(dir).load()!!.finished.size == 1 }
        waitFor("History refreshed") { owner.history.value.size == 3 }
        assertEquals(3, owner.history.value.map { it.id }.toSet().size)
    }

    @Test
    fun `a History file that doesn't read is kept as it is, and games json keeps its finished Games`() {
        var data = GameData()
        for (n in 1..3) data = data.save(finished(n))
        GameStore(dir).save(data)
        val file = File(dir, PgnHistoryStore.COMPUTER_FILE).apply { writeText("not History") }
        val owner = owner()
        waitFor("History listed") { owner.history.value.size == 3 }
        owner.pause()
        assertEquals("not History", file.readText(), "never written over")
        assertEquals(data.finished, GameStore(dir).load()!!.finished, "nothing moved")
    }

    @Test
    fun `a finished Game whose PGN doesn't read stays in games json`() {
        var data = GameData()
        for (n in 1..3) data = data.save(finished(n))
        val unreadable = SavedGame("not a PGN")
        data = data.copy(finished = data.finished.take(1) + unreadable + data.finished.drop(1))
        GameStore(dir).save(data)
        owner()
        waitFor("moved") { PgnHistoryStore(dir).load()?.games?.size == 2 }
        // History's file is written first; games.json follows in the same job on the writer.
        waitFor("games.json saved after the move") { GameStore(dir).load()!!.finished != data.finished }
        assertEquals(data.finished.take(2), GameStore(dir).load()!!.finished, "the newest, and the one with no record to move")
    }

    @Test
    fun `each row reads as it did before History had its own file, for every way a Game ends`() {
        fun play(vararg uci: String) = uci.fold(Game.of()) { g, text -> g + checkNotNull(g.position.moveFromUci(text)) { text } }
        val stalemate = Game.of(Position.fromFen("7k/5Q2/6K1/8/8/8/8/8 b - - 0 1"))
        val endings = listOf(
            "resigned" to (Game.of() + Resignation(Side.BLACK)),
            "mated" to play("f2f3", "e7e5", "g2g4", "d8h4"),
            "stalemate" to stalemate,
            "draw agreed" to (play("e2e4") + DrawOffer(Side.WHITE) + DrawAcceptance(Side.BLACK)),
            "on time" to (play("e2e4") + LostOnTime(Side.BLACK)),
        )
        var data = GameData()
        for ((i, ending) in endings.withIndex()) {
            for (side in Side.entries) {
                val game = ending.second
                assertTrue(game.isOver, ending.first)
                data = data.save(GameRecord(game, side, level = 1 + i, date = "2026.03.%02d".format(1 + i)))
            }
        }
        // F7's "Play from here": the Game in progress goes to History unfinished.
        data = data.save(GameRecord(play("e2e4"), Side.WHITE, level = 2, date = "2026.03.20"))
        data = data.startNew(GameRecord(play("d2d4"), Side.BLACK, level = 3, date = "2026.03.21"))
        val before = data.finished.map { Pgn.read(it.pgn) }.map { UiCopy.gamesRow(it.date, it.level, it.game.result, it.userSide) }
        val after = FinishedGames.merge(data.finished.map { checkNotNull(PgnRecord.of(it)) }, emptyList(), ZoneOffset.UTC).map { it.text }
        assertEquals(before, after)
        assertEquals(endings.size * 2 + 1, after.size)
        assertTrue(after.any { it.endsWith(UiCopy.UNFINISHED) } && after.any { it.endsWith("Draw") } && after.any { it.endsWith("Won") } && after.any { it.endsWith("Lost") }, after.toString())
    }

    @Test
    fun `the Games page's merge is kept while its inputs are the same lists, and made again when one changes`() {
        val records = (1..3).map { checkNotNull(PgnRecord.of(SavedGame(Pgn.write(finished(it))))) }
        val first = FinishedGames.merge(records, emptyList(), ZoneOffset.UTC)
        assertSame(first, FinishedGames.merge(records, emptyList(), ZoneOffset.UTC), "the same History opens on the same rows")
        val more = records + checkNotNull(PgnRecord.of(SavedGame(Pgn.write(finished(4)))))
        assertEquals(4, FinishedGames.merge(more, emptyList(), ZoneOffset.UTC).size, "a new History is merged again")
    }

    @Test
    fun `History's rows come from the stored fields, with no PGN read until a Game is opened`() {
        val broken = PgnRecord(id = "x", date = "2026.01.02", side = Side.WHITE, winner = Side.BLACK, level = 3, pgn = "not a PGN")
        val row = FinishedGames.merge(listOf(broken), emptyList(), ZoneOffset.UTC).single()
        assertEquals("2026.01.02 · Level 3 · Lost", row.text)
        assertNull(row.record, "a PGN that no longer reads opens nothing")
        assertEquals("2026.01.02 · Unfinished", FinishedGames.merge(listOf(broken.copy(winner = null, unfinished = true, level = null)), emptyList()).single().text)
    }

    @Test
    fun `History keeps every moved Game, newest first`() {
        val records = (1..120).map { checkNotNull(PgnRecord.of(SavedGame(Pgn.write(finished(it))))) }
        val data = records.fold(PgnHistoryData()) { d, r -> d.with(listOf(r)) }
        assertEquals(records.reversed().map { it.id }, data.games.map { it.id })
    }
}
