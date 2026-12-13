package com.yarosz.chess

import android.view.KeyEvent
import com.yarosz.chess.GameOwnerTest.Companion.waitFor
import com.yarosz.chess.board.Motion
import com.yarosz.chess.board.Touch
import com.yarosz.chess.engine.EngineHost
import com.yarosz.chess.puzzles.AttemptState
import com.yarosz.chess.puzzles.MissedEntry
import com.yarosz.chess.puzzles.PuzzleData
import com.yarosz.chess.puzzles.PuzzleDifficulty
import com.yarosz.chess.puzzles.PuzzleStore
import com.yarosz.chess.puzzles.Stage
import com.yarosz.chess.puzzles.TestPacks
import com.yarosz.chess.rules.Move
import java.io.File
import java.nio.file.Files
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * The puzzle owner on the JVM with an in-memory Pack: a Missed row whose Puzzle the Pack lost (N13),
 * and a tap on Missed that never reads a Band file on the calling (main) thread.
 */
class PuzzleOwnerMissedTest {
    private val dir: File = Files.createTempDirectory("puzzle-owner").toFile()
    private val inPerson by lazy { InPersonOwner(dir, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)) }
    private val host = EngineHost { GameOwnerTest.HeldEngine() }
    private val owners = mutableListOf<PuzzleOwner>()
    private var game: GameOwner? = null

    @AfterTest
    fun cleanUp() {
        host.stop()
        host.shutdown()
        for (owner in owners) owner.close()
        ModeOwner.forget(dir)
        dir.deleteRecursively()
    }

    /** "far" sits in a Band no Puzzle window reaches, so the check reads its file, which [hold] can hold. */
    private val lines = (1300..1700 step 50).map { TestPacks.line("p$it", it) } + TestPacks.line("far", 2500)
    private val assets = TestPacks.assets("A", lines)

    /** Every Band file read, with the thread that read it. */
    private val reads = Collections.synchronizedList(mutableListOf<Pair<String, Thread>>())

    /** While set, a read of "far"'s Band waits for it: the Missed check is still running. */
    @Volatile
    private var hold: CountDownLatch? = null

    private val missed = listOf(MissedEntry("p1500", 1500, AttemptState.FAILED), MissedEntry("lost", 1500, AttemptState.HINTED))

    /** An owner on a save file with [missed] in the same Pack, so no carry-over drops "lost" (F1). */
    private fun owner(missed: List<MissedEntry> = this.missed): PuzzleOwner {
        PuzzleStore(dir).save(PuzzleData(seeded = true, packSha256 = "A", finished = missed.map { it.id }, missed = missed))
        val owner = PuzzleOwner(dir, { path ->
            if (path.endsWith(".txt")) {
                reads += path to Thread.currentThread()
                if (path.endsWith("2500.txt")) hold?.await(5, TimeUnit.SECONDS)
            }
            assets(path)
        }, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        owners += owner
        waitFor("puzzles.json read") { owner.session.value != null }
        return owner
    }

    private fun missedPage(owner: PuzzleOwner, modes: ModeOwner, page: MenuPage = MenuPage.MISSED): MenuViewModel {
        val game = game ?: GameOwner(dir, { error("no asset $it") }, host, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
            .also { game = it }
        waitFor("games.json read") { game.state.value != null }
        return MenuViewModel(owner, game, modes, page, overGame = false, BetaOwner.of(dir), inPerson)
    }

    @Test
    fun `a wrong Move shows, then the clock takes it back and it slides home (PD1)`() {
        val owner = owner()
        waitFor("the user's Move") { owner.session.value?.attempt?.stage == Stage.PLAY }
        val ready = owner.session.value!!.attempt!!
        val wrong = ready.position.legalMoves.first { it != ready.puzzle.solution[0] && !ready.position.play(it).isCheckmate }
        owner.play(wrong, slide = true)
        val shown = owner.session.value!!
        assertEquals(Stage.WRONG, shown.attempt!!.stage)
        assertEquals(wrong, owner.motion.value?.move, "it slides in")
        assertTrue(shown.data.rating < 1500, "scored at once")
        waitFor("the take-back") { owner.session.value?.attempt?.stage == Stage.PLAY }
        val back = owner.session.value!!
        assertEquals(ready.positions, back.attempt!!.positions)
        assertEquals(Move(wrong.to, wrong.from), owner.motion.value?.move, "it slides home")
        assertEquals(shown.data, back.data, "the take-back changes nothing kept")

        owner.play(wrong, slide = true)
        assertEquals(Stage.WRONG, owner.session.value!!.attempt!!.stage, "a second wrong Move shows again")
        assertEquals(2, owner.session.value!!.attempt!!.wrongMoves)
        assertEquals(shown.data.rating, owner.session.value!!.data.rating, "and isn't scored")
        waitFor("the second take-back") { owner.session.value?.attempt?.stage == Stage.PLAY }
    }

    @Test
    fun `a wrong Move stands through its slide, then rests before it goes back (PD1)`() {
        val owner = owner()
        waitFor("the user's Move") { owner.session.value?.attempt?.stage == Stage.PLAY }
        val ready = owner.session.value!!.attempt!!
        val wrong = ready.position.legalMoves.first { it != ready.puzzle.solution[0] && !ready.position.play(it).isCheckmate }
        val played = System.nanoTime()
        owner.play(wrong, slide = true)
        Thread.sleep(Motion.MS.toLong())
        assertEquals(ready.position.play(wrong), owner.session.value!!.attempt!!.position, "still on the board as its slide ends")
        waitFor("the take-back") { owner.session.value?.attempt?.stage == Stage.PLAY }
        val stoodMs = (System.nanoTime() - played) / 1_000_000
        assertTrue(stoodMs >= Motion.MS + 300, "then 300 ms at rest, as Lichess: stood $stoodMs ms")
        assertEquals(ready.position, owner.session.value!!.attempt!!.position)
    }

    @Test
    fun `Review entered while a wrong Move stands ends with the take-back, and the next Move doesn't bring it back (PD1)`() {
        val owner = owner()
        val board = PuzzleViewModel(owner)
        waitFor("the user's Move") { owner.session.value?.attempt?.stage == Stage.PLAY }
        val ready = owner.session.value!!.attempt!!
        val wrong = ready.position.legalMoves.first { it != ready.puzzle.solution[0] && !ready.position.play(it).isCheckmate }
        owner.play(wrong)
        assertTrue(board.onKeyDown(317, KeyEvent(KeyEvent.ACTION_DOWN, 317)), "the wheel steps back")
        assertTrue(board.review(owner.session.value!!.attempt!!).active)
        waitFor("the take-back") { owner.session.value?.attempt?.stage == Stage.PLAY }

        val right = ready.puzzle.solution[0]
        board.touch(Touch.Tap(right.from))
        board.touch(Touch.Tap(right.to))
        val after = owner.session.value!!.attempt!!
        assertEquals(ready.moves + right, after.moves.take(ready.moves.size + 1), "the correct Move is played")
        assertNull(board.review(after).ply, "the board shows the latest Position")
    }

    @Test
    fun `a new Puzzle Difficulty reads its window ahead off the main thread, and leaves the Puzzle on screen (PD2, N23)`() {
        val owner = owner()
        val before = owner.session.value!!.attempt
        val tapper = Thread.currentThread()
        repeat(3) { owner.nextDifficulty() }
        assertEquals(PuzzleDifficulty.HARDEST, owner.session.value!!.data.difficulty)
        assertEquals(before?.puzzle, owner.session.value!!.attempt?.puzzle)
        // Hardest at 1500 looks around 2100: the window widens until it reaches the 1700 Band.
        waitFor("the read ahead") { reads.any { it.first.endsWith("1700.txt") } }
        assertTrue(reads.filter { it.first.endsWith("1700.txt") }.none { it.second == tapper })
    }

    @Test
    fun `a Missed row the Pack lost is marked gone, and its tap starts nothing and the page stays (N13)`() {
        val owner = owner()
        val modes = ModeOwner.of(dir)
        modes.set(Mode.GAME)
        val page = missedPage(owner, modes)
        waitFor("the Missed check") { "lost" in owner.missedGone.value }
        assertEquals(setOf("lost"), owner.missedGone.value)
        assertEquals(listOf("Missed · 1"), listOf(PuzzlesRows.of(owner.session.value, owner.missedGone.value)[1].text))

        assertFalse(page.replay("lost"), "the page stays: no result to go back with")
        assertNull(owner.session.value!!.replay, "no replay started")
        assertEquals(Mode.GAME, modes.mode.value, "and no mode written")

        assertTrue(page.replay("p1500"))
        assertEquals("p1500", owner.session.value!!.replay!!.puzzle.id)
        assertEquals(Mode.PUZZLES, modes.mode.value)
    }

    @Test
    fun `a tap while the Missed check runs reads no Band file on its thread, and works once the check ends`() {
        val owner = owner()
        val modes = ModeOwner.of(dir)
        val gate = CountDownLatch(1)
        hold = gate
        val page = missedPage(owner, modes)
        val tapper = Thread.currentThread()
        reads.clear()
        // Mid-check a tap replays a Puzzle already read ahead, or waits for the check (false, the
        // page stays); which one depends on how far the check got. Either way it reads no file.
        assertFalse(page.replay("lost"))
        page.replay("p1500")
        assertTrue(synchronized(reads) { reads.none { it.second == tapper } }, "no Band file read on the tapping thread: $reads")
        gate.countDown()
        hold = null
        waitFor("the Missed check") { "lost" in owner.missedGone.value }
        assertTrue(page.replay("p1500"))
        assertTrue(synchronized(reads) { reads.none { it.second == tapper } }, "the replay itself reads nothing on the tapping thread")
        assertEquals("p1500", owner.session.value!!.replay!!.puzzle.id)
    }

    private val farMissed = listOf(MissedEntry("far", 2500, AttemptState.FAILED), MissedEntry("lost", 1500, AttemptState.HINTED))

    @Test
    fun `a tap the Missed check hasn't reached replays when the check lands (N23)`() {
        val owner = owner(farMissed)
        val modes = ModeOwner.of(dir)
        modes.set(Mode.GAME)
        val gate = CountDownLatch(1)
        hold = gate
        val page = missedPage(owner, modes)
        val tapper = Thread.currentThread()
        reads.clear()
        assertFalse(page.replay("far"), "not read yet: the page stays")
        assertNull(owner.session.value!!.replay)
        assertFalse(page.replayed)
        gate.countDown()
        waitFor("the kept tap to land") { page.replayed }
        assertEquals("far", owner.session.value!!.replay!!.puzzle.id)
        assertEquals(Mode.PUZZLES, modes.mode.value)
        assertTrue(synchronized(reads) { reads.none { it.second == tapper } }, "no Band file read on the tapping thread: $reads")
    }

    @Test
    fun `a tap kept for a page that is then left replays nothing`() {
        val owner = owner(farMissed)
        val modes = ModeOwner.of(dir)
        modes.set(Mode.GAME)
        val gate = CountDownLatch(1)
        hold = gate
        val page = missedPage(owner, modes)
        assertFalse(page.replay("far"))
        page.hidden()
        gate.countDown()
        waitFor("the Missed check") { !owner.missedChecking }
        assertNull(owner.session.value!!.replay, "no replay started")
        assertFalse(page.replayed)
        assertEquals(Mode.GAME, modes.mode.value)
    }

    @Test
    fun `a tap kept for a Puzzle the check finds gone replays nothing, and the row lightens`() {
        val owner = owner(farMissed)
        val modes = ModeOwner.of(dir)
        modes.set(Mode.GAME)
        val gate = CountDownLatch(1)
        hold = gate
        val page = missedPage(owner, modes)
        assertFalse(page.replay("lost"))
        gate.countDown()
        waitFor("the Missed check") { !owner.missedChecking }
        assertEquals(setOf("lost"), owner.missedGone.value)
        assertNull(owner.session.value!!.replay)
        assertFalse(page.replayed)
        assertEquals(Mode.GAME, modes.mode.value)
    }

    @Test
    fun `a Missed list changed while a check runs is checked again when Missed opens`() {
        val owner = owner(farMissed)
        val modes = ModeOwner.of(dir)
        val gate = CountDownLatch(1)
        hold = gate
        missedPage(owner, modes, MenuPage.PUZZLES)
        assertTrue(owner.missedChecking, "the Puzzles page's check holds on far's Band")
        // The rated Puzzle is failed on the board: it joins Missed while that check still runs.
        waitFor("the rated Puzzle's first Move") { owner.session.value!!.attempt?.stage == Stage.PLAY }
        owner.showSolution()
        waitFor("the failed Puzzle in Missed") { owner.session.value!!.data.missed.size == 3 }
        val failed = owner.session.value!!.data.missed.first().id
        val page = missedPage(owner, modes)
        gate.countDown()
        waitFor("the Missed check") { !owner.missedChecking }
        assertTrue(page.replay(failed), "the check ran again on the new list, so the failed Puzzle is read ahead")
        assertEquals(failed, owner.session.value!!.replay!!.puzzle.id)
    }
}
