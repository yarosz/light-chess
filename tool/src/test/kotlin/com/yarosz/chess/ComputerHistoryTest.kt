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
import com.yarosz.chess.rules.Game
import com.yarosz.chess.rules.Resignation
import com.yarosz.chess.rules.Side
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File
import java.nio.file.Files
import java.time.ZoneOffset
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Finished Games against the computer move to `history-computer.json`, all but the newest (PV97). */
class ComputerHistoryTest {
    private val dir: File = Files.createTempDirectory("computer-history").toFile()
    private val host = EngineHost.shared

    @AfterTest
    fun cleanUp() {
        ModeOwner.forget(dir)
        dir.deleteRecursively()
    }

    private fun finished(n: Int) = GameRecord(Game.of() + Resignation(if (n % 2 == 0) Side.BLACK else Side.WHITE), Side.WHITE, level = 1 + n % 8, date = "2026.01.%02d".format(n), takebacks = n)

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
        val before = FinishedGames.merge(data.finished.map { checkNotNull(PgnRecord.of(it)) }, emptyList(), ZoneOffset.UTC).map { it.text }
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
    fun `History's rows come from the stored fields, with no PGN read until a Game is opened`() {
        val broken = PgnRecord(id = "x", date = "2026.01.02", side = Side.WHITE, winner = Side.BLACK, level = 3, pgn = "not a PGN")
        val row = FinishedGames.merge(listOf(broken), emptyList(), ZoneOffset.UTC).single()
        assertEquals("2026.01.02 · Level 3 · Lost", row.text)
        assertTrue(runCatching { row.record }.isFailure)
        assertEquals("2026.01.02 · Unfinished", FinishedGames.merge(listOf(broken.copy(winner = null, unfinished = true, level = null)), emptyList()).single().text)
    }

    @Test
    fun `History keeps 50 moved Games until the gate lifts the cap`() {
        val records = (1..PgnHistoryData.CAP + 5).map { checkNotNull(PgnRecord.of(SavedGame(Pgn.write(finished(it))))) }
        val data = records.fold(PgnHistoryData()) { d, r -> d.with(listOf(r)) }
        assertEquals(records.reversed().take(PgnHistoryData.CAP).map { it.id }, data.games.map { it.id })
    }
}
