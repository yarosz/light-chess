package com.yarosz.chess

import com.yarosz.chess.engine.EngineHost
import com.yarosz.chess.games.Facing
import com.yarosz.chess.games.GameData
import com.yarosz.chess.games.GameRecord
import com.yarosz.chess.games.GameState
import com.yarosz.chess.games.GameStore
import com.yarosz.chess.games.InPersonData
import com.yarosz.chess.games.InPersonGame
import com.yarosz.chess.games.InPersonState
import com.yarosz.chess.games.InPersonStore
import com.yarosz.chess.games.PgnHistoryStore
import com.yarosz.chess.games.SavedGame
import com.yarosz.chess.rules.Game
import com.yarosz.chess.rules.Resignation
import com.yarosz.chess.rules.Side
import java.io.File
import java.nio.file.Files
import kotlin.coroutines.CoroutineContext
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * The move to History runs on the owner's writer and drops the moved Games from the state. An action
 * on the main thread reads the state, builds the next one and writes it. When the move lands between
 * that read and that write, the write must not put the moved Games back (PV97). The writer here holds
 * its work, and the owner's `writing` hook runs the move inside that window.
 */
class OwnerWriteRaceTest {
    private val dir: File = Files.createTempDirectory("owner-race").toFile()

    @AfterTest
    fun cleanUp() {
        ModeOwner.forget(dir)
        dir.deleteRecursively()
    }

    /** A writer that runs its work only when told to, on the calling thread. */
    private class Held : CoroutineDispatcher() {
        private val queue = ArrayDeque<Runnable>()

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            synchronized(queue) { queue.addLast(block) }
        }

        fun runAll() {
            while (true) (synchronized(queue) { queue.removeFirstOrNull() } ?: return).run()
        }
    }

    private fun ended(n: Int) = Game.of().let { it + checkNotNull(it.position.moveFromUci("e2e4")) } + Resignation(if (n % 2 == 0) Side.BLACK else Side.WHITE)

    /** The hook: the first write's read still holds every finished Game; the move runs to its end before the write. */
    private fun <S> window(writer: Held, finished: (S) -> Int): Pair<(S?) -> Unit, IntArray> {
        val seen = intArrayOf(-1)
        return Pair({ read: S? ->
            if (seen[0] < 0 && read != null) {
                seen[0] = finished(read)
                writer.runAll()
            }
        }, seen)
    }

    @Test
    fun `an In-person action written across a move to History keeps the move's removal`() {
        InPersonStore(dir).save((1..5).fold(InPersonData()) { d, n -> d.save(InPersonGame(ended(n), takebacks = n, date = "2026.12.01")) })
        val writer = Held()
        val owner = InPersonOwner(dir, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), writer)
        GameOwnerTest.waitFor("in-person.json read") { owner.state.value != null }
        val (hook, seen) = window<InPersonState>(writer) { it.data.finished.size }
        owner.writing = hook
        owner.setFacing(Facing.ACROSS)
        owner.writing = null
        assertEquals(5, seen[0], "the action read the state before the move")
        assertTrue(File(dir, PgnHistoryStore.IN_PERSON_FILE).exists(), "the move ran inside the window")
        assertEquals(1, owner.state.value!!.data.finished.size, "the moved Games stay out of the state")
        writer.runAll()
        assertEquals(1, InPersonStore(dir).load()!!.finished.size, "and out of in-person.json")
    }

    @Test
    fun `a computer Game's action written across a move to History keeps the move's removal`() {
        val saved = (1..5).fold(GameData()) { d, n -> d.save(GameRecord(ended(n), Side.WHITE, level = 1, date = "2026.12.01", takebacks = n)) }
        // A Game whose PGN doesn't read has no record to move: it stays in games.json through the move and the write.
        val unreadable = SavedGame("not a PGN")
        GameStore(dir).save(saved.copy(finished = saved.finished.take(1) + unreadable + saved.finished.drop(1)))
        val writer = Held()
        val owner = GameOwner(dir, { error("no asset $it") }, EngineHost.shared, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), writer)
        GameOwnerTest.waitFor("games.json read") { owner.state.value != null }
        val (hook, seen) = window<GameState>(writer) { it.data.finished.size }
        owner.writing = hook
        owner.flip()
        owner.writing = null
        assertEquals(6, seen[0], "the action read the state before the move")
        assertTrue(File(dir, PgnHistoryStore.COMPUTER_FILE).exists(), "the move ran inside the window")
        val kept = listOf(saved.finished.first(), unreadable)
        assertEquals(kept, owner.state.value!!.data.finished, "the moved Games stay out of the state, the unreadable one stays in")
        writer.runAll()
        assertEquals(kept, GameStore(dir).load()!!.finished, "and so in games.json")
    }

    @Test
    fun `nothing in the app assigns the owners' test-only writing hook`() {
        val main = File("src/main/kotlin")
        val sources = main.walkTopDown().filter { it.extension == "kt" }.toList()
        val declared = sources.filter { f -> f.readLines().any { DECLARED.containsMatchIn(it) } }.map { it.name }.sorted()
        assertEquals(listOf("GameOwner.kt", "InPersonOwner.kt"), declared, "the scan sees both hooks")
        val assigned = sources.flatMap { f ->
            f.readLines().withIndex().filter { (_, line) -> ASSIGNED.containsMatchIn(line.substringBefore("//")) }.map { (i, line) -> "${f.name}:${i + 1}: ${line.trim()}" }
        }
        assertEquals(emptyList(), assigned, "only tests may set `writing`")
    }

    private companion object {
        val DECLARED = Regex("""\bvar writing: """)
        val ASSIGNED = Regex("""\bwriting\s*(=[^=]|\?\.?=)""")
    }
}
