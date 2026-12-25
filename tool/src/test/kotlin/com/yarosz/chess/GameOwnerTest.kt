package com.yarosz.chess

import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.cancel
import com.yarosz.chess.board.Motion
import com.yarosz.chess.engine.Engine
import com.yarosz.chess.engine.EngineHost
import com.yarosz.chess.engine.SearchProgress
import com.yarosz.chess.engine.SearchRequest
import com.yarosz.chess.engine.SearchResult
import com.yarosz.chess.engine.StopHandle
import com.yarosz.chess.games.GameChoices
import com.yarosz.chess.games.GameData
import com.yarosz.chess.games.GameRecord
import com.yarosz.chess.games.GameState
import com.yarosz.chess.games.GameStore
import com.yarosz.chess.games.Phase
import com.yarosz.chess.games.SideChoice
import com.yarosz.chess.rules.Move
import com.yarosz.chess.rules.Square
import com.yarosz.chess.rules.Game
import com.yarosz.chess.rules.Side
import java.io.File
import java.nio.file.Files
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * The game owner on the JVM, with an engine that searches until it is stopped: what leaving the board
 * (B6, N2) does to a Game Hint being found, and when a page lets the computer think (contradiction 3).
 */
class GameOwnerTest {

    /** An engine whose every search runs until it is stopped (or 10 s); [searches] counts them as they start. */
    class HeldEngine : Engine {
        val searches = Semaphore(0)

        /** The Move every search answers. */
        @Volatile var best = "e2e4"

        override fun search(request: SearchRequest, handle: StopHandle, progress: (SearchProgress) -> Unit): SearchResult {
            searches.release()
            val deadline = System.currentTimeMillis() + 10_000
            while (!handle.stopped && System.currentTimeMillis() < deadline) Thread.sleep(2)
            return SearchResult(best, 0, 1, 1, 0, fallback = false)
        }

        override fun stop(handle: StopHandle) {
            handle.stopped = true
        }

        override fun newGame() {}
    }

    private val dir: File = Files.createTempDirectory("game-owner").toFile()
    private val engine = HeldEngine()
    private val host = EngineHost { engine }
    private val inPerson by lazy { InPersonOwner(dir, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)) }

    /** The owners a test made, stopped before [dir] goes: a late save would write into a deleted directory. */
    private val puzzleOwners = mutableListOf<PuzzleOwner>()

    @AfterTest
    fun cleanUp() {
        host.stop()
        host.shutdown()
        for (owner in puzzleOwners) owner.close()
        ModeOwner.forget(dir)
        dir.deleteRecursively()
    }

    private fun puzzleOwner(): PuzzleOwner =
        PuzzleOwner(dir, { File("src/test/resources/fixture-pack", it).readBytes() }, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
            .also { puzzleOwners += it }

    private fun owner(): GameOwner {
        val owner = GameOwner(dir, { error("no asset $it") }, host, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        waitFor("games.json read") { owner.state.value != null }
        return owner
    }

    private fun GameOwner.now(): GameState = assertNotNull(state.value)

    private fun GameRecord.play(vararg uci: String): GameRecord =
        uci.fold(this) { r, text -> r + checkNotNull(r.game.position.moveFromUci(text)) { text } }

    @Test
    fun `the wheel goes to LightOS on every page and only a board in view takes it (PV80)`() {
        val game = owner()
        val puzzles = puzzleOwner()
        val modes = ModeOwner.of(dir)
        waitFor("puzzles.json read") { puzzles.session.value != null }
        val pages = MenuPage.entries.flatMap { page ->
            listOf(false, true).map { over -> "$page${if (over) " over the board" else ""}" to MenuViewModel(puzzles, game, modes, page, over, BetaOwner.of(dir), inPerson) }
        }
        val center = NotificationCenter(null, object : Notifier {
            override fun granted() = true
            override fun post(lines: NotificationText) {}
            override fun cancel() {}
        }, emptyList(), null)
        for ((name, vm) in pages + listOf("Home" to HomeViewModel(puzzles, game) { null }, "Notifications" to NotificationsViewModel(center))) {
            for (key in WHEEL) assertFalse(vm.press(key), "$name leaves wheel key $key with LightOS")
        }

        val puzzle = PuzzleViewModel(puzzles)
        assertTrue(puzzles.session.value!!.seedScreen)
        for (key in WHEEL) assertFalse(puzzle.press(key), "the seed screen draws no board: wheel key $key goes to LightOS")
        puzzles.seed(1500.0)
        waitFor("a Puzzle on the board") { puzzles.session.value?.attempt != null }
        assertTrue(puzzle.press(317), "the Puzzle board takes the wheel")
        assertTrue(game.start(GameChoices(level = 1, side = SideChoice.WHITE)))
        assertTrue(GameViewModel(game).press(317), "the computer's board takes the wheel")
        assertTrue(GameReviewViewModel(game, game.now().record!!).press(317), "a Game's Review takes the wheel")
    }

    @Test
    fun `a Game Hint being found when the board leaves is dropped, so the strip offers Hint on return (B6)`() {
        val game = owner()
        game.resume()
        assertTrue(game.start(GameChoices(level = 1, side = SideChoice.WHITE)))
        assertEquals(listOf(GameButton.HINT), GameStrip.of(game.now(), null).buttons)

        game.hint()
        assertTrue(game.now().hintPending)
        assertEquals(UiCopy.FINDING_HINT, GameStrip.of(game.now(), null).status)
        assertTrue(engine.searches.tryAcquire(5, TimeUnit.SECONDS), "the hint's search started")

        // The board leaves for Home (GameScreen's onScreenDestroy) and shows again.
        game.pause()
        game.resume()
        assertFalse(game.now().hintPending, "no Game Hint is pending once the board is back")
        assertEquals(listOf(GameButton.HINT), GameStrip.of(game.now(), null).buttons, "Hint is offered again")

        game.hint()
        assertTrue(game.now().hintPending, "and a tap on it asks again")
        assertTrue(engine.searches.tryAcquire(5, TimeUnit.SECONDS), "with a search of its own")
        game.pause()
    }

    @Test
    fun `New game opened from Home starts no search behind it, and over the board it lets the computer think (contradiction 3, N2)`() {
        val game = owner()
        // The user plays Black: the computer is to move as soon as something resumes the Game.
        assertTrue(game.start(GameChoices(level = 1, side = SideChoice.BLACK)))
        val puzzles = puzzleOwner()
        val modes = ModeOwner.of(dir)

        // Home's Play the computer before games.json is read, or with no Game in progress, opens New game.
        MenuViewModel(puzzles, game, modes, MenuPage.NEW_GAME, overGame = false, BetaOwner.of(dir), inPerson).shown()
        assertFalse(engine.searches.tryAcquire(300, TimeUnit.MILLISECONDS), "no search behind a page opened from Home")

        // The same page opened from the board's Result (Next) or its Menu sits over the board.
        MenuViewModel(puzzles, game, modes, MenuPage.NEW_GAME, overGame = true, BetaOwner.of(dir), inPerson).shown()
        assertTrue(engine.searches.tryAcquire(5, TimeUnit.SECONDS), "the computer thinks behind a page over its board")
        game.pause()
    }

    @Test
    fun `the computer's Move slides in once on the board, so a board back from its Menu doesn't replay it`() {
        val game = owner()
        val vm = GameViewModel(game)
        vm.arrived()
        game.resume()
        // The user plays Black: the computer moves first, and Move now ends its search at once.
        assertTrue(game.start(GameChoices(level = 1, side = SideChoice.BLACK)))
        assertTrue(engine.searches.tryAcquire(5, TimeUnit.SECONDS), "the computer is thinking")
        game.moveNow()
        waitFor("the computer's Move on the board") { game.now().record?.game?.ply == 1 }
        vm.moved()
        val sliding = assertNotNull(vm.unseenMove, "the board slides it in")
        assertFalse(sliding.holding, "live, with no hold")
        assertEquals(Motion.ENGINE_MS, sliding.motion?.ms, "over the computer's 200 ms (F11)")
        assertEquals(game.now().record?.game?.moves?.lastOrNull(), sliding.move)
        assertNull(game.motion.value, "the owner slides only the user's Moves")
        vm.land()
        vm.covered()
        vm.arrived()
        assertNull(vm.unseenMove, "back from its Menu, the Move is where it landed")
        game.pause()
    }

    @Test
    fun `the user's slide is published after its Move`() {
        val game = owner()
        game.resume()
        assertTrue(game.start(GameChoices(level = 1, side = SideChoice.WHITE)))
        val plies = mutableListOf<Int>()
        val watcher = CoroutineScope(Dispatchers.Unconfined)
        watcher.launch { game.motion.filterNotNull().collect { plies += game.now().record!!.game.ply } }
        game.play(Move(sq("e2"), sq("e4")), slide = true)
        watcher.cancel()
        assertEquals(listOf(1), plies)
    }

    @Test
    fun `the user's Move made by tap-tap slides in, then is gone (Z1)`() {
        val game = owner()
        game.resume()
        assertTrue(game.start(GameChoices(level = 1, side = SideChoice.BLACK)))
        assertTrue(engine.searches.tryAcquire(5, TimeUnit.SECONDS), "the computer is thinking")
        game.moveNow()
        waitFor("the computer's Move on the board") { game.now().record?.game?.moves?.size == 1 }

        val e7e5 = Move(sq("e7"), sq("e5"))
        game.play(e7e5, slide = true)
        val own = assertNotNull(game.motion.value, "the user's slide")
        assertEquals(e7e5, own.move)
        assertEquals(Motion.ENGINE_MS, own.ms)
        assertTrue(Motion.ENGINE_MS < GameOwner.REPLY_MS, "the computer's reply never cuts this slide short")
        assertEquals(e7e5, game.now().record?.game?.moves?.lastOrNull())
        // Once it has played, it is gone: a board back from its Menu doesn't slide it again.
        waitFor("the user's slide to end") { game.motion.value == null }
        game.pause()
    }

    @Test
    fun `the user's dropped Move lands at once, with no slide (Z1)`() {
        val game = owner()
        game.resume()
        assertTrue(game.start(GameChoices(level = 1, side = SideChoice.WHITE)))
        game.play(Move(sq("e2"), sq("e4")), slide = false)
        assertEquals(1, game.now().record?.game?.moves?.size)
        assertNull(game.motion.value)
        game.pause()
    }

    private fun sq(name: String): Square = assertNotNull(Square.parse(name))

    @Test
    fun `a Takeback at a Result the computer's Move made takes the Game off the Games page and plays on (X1)`() {
        val playing = GameRecord(Game.of(), Side.WHITE, level = 1, date = "2026.10.03", seed = 7L).play("f2f3", "e7e5", "g2g4")
        val mated = playing.play("d8h4")
        GameStore(dir).save(GameData().save(playing).save(mated))
        val game = owner()
        game.resume()
        waitFor("the Games page") { game.history.value.size == 1 }
        assertEquals(Phase.OVER, game.now().phase)
        assertTrue(GameMenu.of(game.now()).any { it.entry == GameMenuEntry.TAKEBACK })

        game.takeback()
        assertEquals(Phase.USER, game.now().phase)
        assertEquals(listOf("f2f3", "e7e5"), game.now().record!!.game.moves.map { it.uci })
        assertEquals(1, game.now().record!!.takebacks)
        waitFor("the Games page without it") { game.history.value.isEmpty() }
        assertFalse(engine.searches.tryAcquire(200, TimeUnit.MILLISECONDS), "the user is to move: no search")
        game.pause()
        val saved = GameStore(dir).load()!!
        assertEquals(game.now().record, saved.resume())
        assertTrue(saved.finished.isEmpty())
    }

    /** The user plays Black, so the computer moves first; [shown] says whether the board is on screen when its reply lands. */
    private fun replyLanding(game: GameOwner, vm: GameViewModel, shown: Boolean) {
        vm.arrived()
        game.resume()
        assertTrue(game.start(GameChoices(level = 1, side = SideChoice.BLACK)))
        assertTrue(engine.searches.tryAcquire(5, TimeUnit.SECONDS), "the computer is thinking")
        if (!shown) vm.covered()
        game.moveNow()
        waitFor("the computer's reply") { game.now().record?.game?.ply == 1 }
        if (shown) {
            vm.moved()
            assertFalse(assertNotNull(vm.unseenMove, "the watched board slides it in").holding)
            vm.land()
        }
    }

    @Test
    fun `the computer's reply that lands under its Menu replays when the board shows again, once (PV103)`() {
        val game = owner()
        val vm = GameViewModel(game)
        replyLanding(game, vm, shown = false)
        vm.arrived()
        val unseenMove = assertNotNull(vm.unseenMove)
        assertTrue(unseenMove.holding, "the Position before it first")
        assertEquals(0, unseenMove.drawnPly)
        assertEquals("e2e4", unseenMove.move.uci)
        vm.slide()
        assertEquals("e2e4", vm.unseenMove?.motion?.move?.uci)
        vm.land()
        vm.arrived()
        assertNull(vm.unseenMove, "once")
        game.pause()
    }

    @Test
    fun `a reply the board watched land, or one whose Game was replaced, doesn't replay, and the wheel cancels a replay (PV103)`() {
        val watched = owner()
        val board = GameViewModel(watched)
        replyLanding(watched, board, shown = true)
        board.arrived()
        assertNull(board.unseenMove, "the board slid it in live")
        watched.pause()

        val hidden = owner()
        val vm = GameViewModel(hidden)
        replyLanding(hidden, vm, shown = false)
        vm.arrived()
        assertNotNull(vm.unseenMove)
        assertTrue(vm.press(317), "the board takes the wheel")
        assertNull(vm.unseenMove, "and lands the Move at the latest Position")
        assertEquals(1, hidden.now().record?.game?.ply, "without entering Review")
        hidden.pause()

        val replaced = owner()
        val again = GameViewModel(replaced)
        replyLanding(replaced, again, shown = false)
        assertTrue(replaced.start(GameChoices(level = 1, side = SideChoice.WHITE)))
        again.arrived()
        assertNull(again.unseenMove, "a new Game from the Menu replaces the Game the reply was in")
        replaced.pause()
    }

    @Test
    fun `a reply that lands under the Menu slides nothing there, so it can't slide again when the board shows (PV103)`() {
        val game = owner()
        val vm = GameViewModel(game)
        replyLanding(game, vm, shown = false)
        assertNull(game.motion.value, "no slide played under the Menu")
        vm.arrived()
        vm.land()
        assertNull(game.motion.value, "landing early leaves no slide behind it")
        game.pause()
    }

    @Test
    fun `a reply that lands under the Menu while Review shows doesn't replay, and the wheel still steps Review (PV103)`() {
        val game = owner()
        val vm = GameViewModel(game)
        replyLanding(game, vm, shown = true)
        game.play(Move(sq("e7"), sq("e5")), slide = false)
        assertTrue(engine.searches.tryAcquire(5, TimeUnit.SECONDS), "the computer is thinking")
        assertTrue(vm.press(317))
        assertEquals(1, vm.review(game.now()).ply, "Review shows the Position before Black's Move")
        vm.covered()
        engine.best = "g1f3"
        game.moveNow()
        waitFor("the computer's reply") { game.now().record?.game?.ply == 3 }
        vm.arrived()
        assertNull(vm.unseenMove, "Review shows an earlier Position: nothing replays")
        assertTrue(vm.press(317))
        assertEquals(0, vm.review(game.now()).ply, "the wheel steps Review back")
        game.pause()
    }

    @Test
    fun `Takeback during the hold ends it, so the next wheel press reaches Review (PV103)`() {
        val game = owner()
        val vm = GameViewModel(game)
        replyLanding(game, vm, shown = true)
        game.play(Move(sq("e7"), sq("e5")), slide = false)
        assertTrue(engine.searches.tryAcquire(5, TimeUnit.SECONDS), "the computer is thinking")
        vm.covered()
        engine.best = "g1f3"
        game.moveNow()
        waitFor("the computer's reply") { game.now().record?.game?.ply == 3 }
        vm.arrived()
        assertTrue(assertNotNull(vm.unseenMove).holding)
        game.takeback()
        assertEquals(1, game.now().record?.game?.ply)
        assertTrue(vm.press(317))
        assertEquals(0, vm.review(game.now()).ply, "the wheel enters Review")
        game.pause()
    }

    @Test
    fun `a cold open onto the board before games_json loads doesn't slide an old Move in (PV103)`() {
        val first = owner()
        first.resume()
        assertTrue(first.start(GameChoices(level = 1, side = SideChoice.BLACK)))
        assertTrue(engine.searches.tryAcquire(5, TimeUnit.SECONDS), "the computer is thinking")
        first.moveNow()
        waitFor("the computer's Move") { first.now().record?.game?.ply == 1 }
        first.pause()

        val loading = kotlinx.coroutines.test.StandardTestDispatcher()
        val game = GameOwner(dir, { error("no asset $it") }, host, CoroutineScope(SupervisorJob() + loading))
        val vm = GameViewModel(game)
        vm.arrived()
        assertNull(game.state.value, "the board shows before the file is read")
        waitFor("games.json read") {
            loading.scheduler.advanceUntilIdle()
            game.state.value != null
        }
        vm.moved()
        assertNull(vm.unseenMove, "the computer's Move from the last session was seen then")
    }

    @Test
    fun `a hold whose Ply the Game no longer has isn't drawn, before anything tells the board (PV103)`() {
        val game = owner()
        val vm = GameViewModel(game)
        replyLanding(game, vm, shown = true)
        game.play(Move(sq("e7"), sq("e5")), slide = false)
        assertTrue(engine.searches.tryAcquire(5, TimeUnit.SECONDS), "the computer is thinking")
        vm.covered()
        engine.best = "g1f3"
        game.moveNow()
        waitFor("the computer's reply") { game.now().record?.game?.ply == 3 }
        vm.arrived()
        assertTrue(assertNotNull(vm.unseenMove).holding)
        game.takeback()
        assertNull(vm.unseenMove, "Ply 3 is gone: the board draws its latest Position, Ply 1")
        game.pause()
    }

    @Test
    fun `the shared engine thread can't be shut down`() {
        assertFailsWith<IllegalStateException> { EngineHost.shared.shutdown(0) }
    }

    companion object {
        fun waitFor(what: String, condition: () -> Boolean) {
            val deadline = System.currentTimeMillis() + 5_000
            while (!condition()) {
                check(System.currentTimeMillis() < deadline) { "timed out waiting for $what" }
                Thread.sleep(5)
            }
        }
    }
}

/** The wheel's key codes (Wheel.of): back, forward, click. */
internal val WHEEL = listOf(317, 318, 319)

/** One wheel press as LightActivity asks the screen: true if the screen takes it from LightOS. */
internal fun com.thelightphone.sdk.LightViewModel<*>.press(key: Int): Boolean =
    onKeyDown(key, android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, key)).also {
        onKeyUp(key, android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, key))
    }

/** The board's clock, as UnseenMoveClock calls it for the Unseen Move playing now. */
private fun GameViewModel.slide() = unseenMove?.let { slide(it.id) }

private fun GameViewModel.land() = unseenMove?.let { land(it.id) }
