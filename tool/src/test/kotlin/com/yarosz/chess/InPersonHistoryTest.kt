package com.yarosz.chess

import com.yarosz.chess.GameOwnerTest.Companion.waitFor
import com.yarosz.chess.games.Facing
import com.yarosz.chess.games.InPersonData
import com.yarosz.chess.games.InPersonGame
import com.yarosz.chess.games.InPersonStore
import com.yarosz.chess.games.PgnHistoryStore
import com.yarosz.chess.games.PgnRecord
import com.yarosz.chess.rules.DrawAcceptance
import com.yarosz.chess.rules.DrawOffer
import com.yarosz.chess.rules.Game
import com.yarosz.chess.rules.Position
import com.yarosz.chess.rules.Resignation
import com.yarosz.chess.rules.Side
import java.io.File
import java.nio.file.Files
import java.time.ZoneOffset
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Finished In-person Games move to `history-in-person.json`, all but the newest (PV97, PV100). */
class InPersonHistoryTest {
    private val dir: File = Files.createTempDirectory("in-person-history").toFile()

    @AfterTest
    fun cleanUp() {
        dir.deleteRecursively()
    }

    private fun play(vararg uci: String, from: Game = Game.of()) = uci.fold(from) { g, text -> g + checkNotNull(g.position.moveFromUci(text)) { text } }

    private fun finished(n: Int) = InPersonGame(play("e2e4") + Resignation(if (n % 2 == 0) Side.BLACK else Side.WHITE), takebacks = n, date = "2026.12.%02d".format(n))

    private fun owner(): InPersonOwner {
        val owner = InPersonOwner(dir, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        waitFor("in-person.json read") { owner.state.value != null }
        return owner
    }

    private fun rows(owner: InPersonOwner) = FinishedGames.merge(emptyList(), emptyList(), ZoneOffset.UTC, inPerson = owner.history.value)

    private fun stored(games: List<InPersonGame>): InPersonData = games.fold(InPersonData()) { data, game -> data.save(game) }

    @Test
    fun `in-person json moves all but its newest finished Game at the first start, and History lists the same rows and Reviews`() {
        val data = stored((1..5).map(::finished))
        InPersonStore(dir).save(data)
        val before = data.history().map { UiCopy.inPersonGamesRow(it.date, it.game.result) }
        val owner = owner()
        waitFor("moved") { InPersonStore(dir).load()!!.finished.size == 1 }
        assertEquals(data.finished.take(1), InPersonStore(dir).load()!!.finished, "the newest stays, for PV100's Takeback at the Result")
        assertEquals(4, PgnHistoryStore(dir, PgnHistoryStore.IN_PERSON_FILE).load()!!.games.size)
        waitFor("History refreshed") { owner.history.value.size == 5 }
        val rows = rows(owner)
        assertEquals(before, rows.map { it.text })
        assertTrue(rows.all { it.inPerson })
        val oldest = rows.last().record!!
        assertEquals(Side.WHITE, oldest.userSide, "White at the bottom")
        assertEquals(finished(1).game, oldest.game)
        assertEquals(1, oldest.takebacks)
        assertEquals("White resigned", GameStrip.gamesReview(oldest, null, inPerson = true).status, "its Review names the Side")
    }

    @Test
    fun `each row reads as it did before History had its own file, for every way an In-person Game ends`() {
        val endings = listOf(
            play("f2f3", "e7e5", "g2g4", "d8h4"),
            play("e2e4", "e7e5", "f1c4", "b8c6", "d1h5", "g8f6", "h5f7"),
            play("e2e4") + Resignation(Side.BLACK),
            play("e2e4") + Resignation(Side.WHITE),
            play("e2e4") + DrawOffer(Side.BLACK) + DrawAcceptance(Side.WHITE),
            Game.of(Position.fromFen("7k/5Q2/6K1/8/8/8/8/8 b - - 0 1")),
        ).mapIndexed { i, game -> InPersonGame(game, date = "2026.12.%02d".format(i + 1)) }
        var data = stored(endings)
        data = data.startNew(InPersonGame(play("d2d4"), date = "2026.12.07")).startNew(InPersonGame(Game.of(), date = "2026.12.08"))
        assertEquals(endings.size + 1, data.finished.size, "and one left Unfinished by a new Game")
        InPersonStore(dir).save(data)
        val before = data.history().map { UiCopy.inPersonGamesRow(it.date, it.game.result) }
        assertTrue(before.any { it.endsWith(UiCopy.UNFINISHED) } && before.any { it.endsWith("Draw") } && before.any { it.endsWith("White won") } && before.any { it.endsWith("Black won") })
        val owner = owner()
        waitFor("moved") { InPersonStore(dir).load()!!.finished.size == 1 }
        waitFor("History refreshed") { owner.history.value.size == before.size }
        assertEquals(before, rows(owner).map { it.text })
        assertEquals(data.history().map { it.game }, rows(owner).map { it.record!!.game }, "each opens on its own Game")
    }

    @Test
    fun `a History file that doesn't read is kept as it is, and in-person json keeps its finished Games`() {
        val data = stored((1..3).map(::finished))
        InPersonStore(dir).save(data)
        val file = File(dir, PgnHistoryStore.IN_PERSON_FILE).apply { writeText("not History") }
        val owner = owner()
        waitFor("History listed") { owner.history.value.size == 3 }
        owner.pause()
        assertEquals("not History", file.readText(), "never written over")
        assertEquals(data.finished, InPersonStore(dir).load()!!.finished, "nothing moved")
    }

    @Test
    fun `the Game that ended last can still be taken back at its Result while the older ones are in History`() {
        InPersonStore(dir).save(stored((1..3).map(::finished)))
        val owner = owner()
        waitFor("moved") { InPersonStore(dir).load()!!.finished.size == 1 }
        assertTrue(owner.start(Facing.PASS))
        for (uci in listOf("f2f3", "e7e5", "g2g4", "d8h4")) owner.play(checkNotNull(owner.state.value!!.game!!.game.position.moveFromUci(uci)))
        assertTrue(owner.state.value!!.over)
        val mate = owner.state.value!!.data.finished.first()
        // Wait for the mate's own save: in-person.json held one finished Game already, from the move at start.
        waitFor("the mate saved, the older ones moved") {
            InPersonStore(dir).load()!!.finished == listOf(mate) && PgnHistoryStore(dir, PgnHistoryStore.IN_PERSON_FILE).load()!!.games.size == 3
        }
        owner.takeback()
        assertFalse(owner.state.value!!.over, "the mate is taken back")
        waitFor("History without it") { owner.history.value.size == 3 }
        assertEquals(3, PgnHistoryStore(dir, PgnHistoryStore.IN_PERSON_FILE).load()!!.games.size)
        owner.play(checkNotNull(owner.state.value!!.game!!.game.position.moveFromUci("d8h4")))
        waitFor("mated again") { owner.history.value.size == 4 }
        assertEquals(4, owner.history.value.map { it.id }.toSet().size, "each Game listed once")
    }

    @Test
    fun `a Takeback at the Result before the older Game's move runs lists every Game once and moves nothing twice`() {
        InPersonStore(dir).save(stored((1..3).map(::finished)))
        val owner = owner()
        waitFor("moved") { InPersonStore(dir).load()!!.finished.size == 1 }
        assertTrue(owner.start(Facing.PASS))
        // No wait between the mate and its Takeback: whichever state the background move reads, Game 3 is kept and listed once.
        for (uci in listOf("f2f3", "e7e5", "g2g4", "d8h4")) owner.play(checkNotNull(owner.state.value!!.game!!.game.position.moveFromUci(uci)))
        owner.takeback()
        waitFor("History without the mate") { owner.history.value.size == 3 }
        fun onDisk(): List<String> =
            PgnHistoryStore(dir, PgnHistoryStore.IN_PERSON_FILE).load()!!.games.map { it.id } +
                InPersonStore(dir).load()!!.finished.mapNotNull { PgnRecord.of(it, PgnRecord.IN_PERSON)?.id }
        // History's file is written first, so Game 3 may be in both for a moment; it is never in neither.
        waitFor("the older Games kept") { onDisk().toSet().size == 3 }
        assertEquals(3, owner.history.value.map { it.id }.toSet().size, "each listed once")
        owner.play(checkNotNull(owner.state.value!!.game!!.game.position.moveFromUci("d8h4")))
        waitFor("mated again") { owner.history.value.size == 4 }
        assertEquals(4, owner.history.value.map { it.id }.toSet().size, "each Game listed once")
    }
}
