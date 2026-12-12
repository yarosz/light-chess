package com.yarosz.chess

import com.yarosz.chess.board.Touch
import com.yarosz.chess.board.Wheel
import com.yarosz.chess.rules.Result
import com.yarosz.chess.rules.Side
import com.yarosz.chess.rules.Square
import com.yarosz.chess.rules.WinReason
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** How to play's steps (PV82), driven as the player would, on the pure [Onboarding]. */
class OnboardingTest {

    private fun sq(name: String) = Square.parse(name)!!

    private fun Onboarding.tap(vararg squares: String) = squares.fold(this) { o, s -> o.touch(Touch.Tap(sq(s))) }

    private fun Onboarding.turn(key: Wheel, times: Int = 1): Onboarding = (1..times).fold(this) { o, _ -> o.wheel(key)!! }

    /** Once Chess has played 12...Rd8: the first Move asked for. */
    private val start = Onboarding().reply()

    /** The guided Move played by tap-tap, or Chess's reply. */
    private fun Onboarding.next(): Onboarding = when {
        menuAsked -> menuOpened()
        else -> guide?.let { tap(it.move.from.toString(), it.move.to.toString()) } ?: reply()
    }

    private val mated = generateSequence(Onboarding()) { o -> o.takeIf { it.step == OnboardingStep.PLAY }?.next() }
        .last().introElapsed()

    /** Back three, forward one: the click is asked for. */
    private val atClick = mated.turn(Wheel.BACK, 3).turn(Wheel.FORWARD)

    /** Clicked: the arrow is asked for. */
    private val atArrow = atClick.wheel(Wheel.CLICK)!!

    @Test
    fun `the Opera Game is 33 Plies and ends in mate by Rd8`() {
        val game = OperaGame.game
        assertEquals(33, game.ply)
        assertEquals("d1d8", game.moves.last().uci)
        assertTrue(game.position.isCheckmate)
        assertEquals(Result.Win(Side.WHITE, WinReason.CHECKMATE), game.result)
    }

    @Test
    fun `How to play opens before 12 Rd8 and walks the player through White's five Moves (PV90, PV93)`() {
        assertEquals(23, OperaGame.START_PLY)
        assertEquals("a8d8", OperaGame.game.moves[OperaGame.START_PLY].uci, "Chess plays 12...Rd8 first")
        assertEquals(
            listOf(24 to "d1d7", 26 to "h1d1", 28 to "b5d7", 30 to "b3b8", 32 to "d1d8"),
            OperaGame.guides.entries.map { it.key to it.value.move.uci },
        )
    }

    @Test
    fun `every Move points at its piece, then at once at its target, one pointer at a time (PV90)`() {
        val lines = listOf(
            "Tap your rook" to "Tap the knight to take it",
            "Tap your other rook" to "Tap the dot to move there",
            "Tap your bishop" to "Tap the rook to take it",
            "Tap your queen" to "Tap the dot to move there",
            "Tap your rook" to "Tap the dot for checkmate",
        )
        val replies = listOf("d8d7", "e7e6", "f6d7", "d7b8")
        var o = start
        for ((i, line) in lines.withIndex()) {
            if (o.menuAsked) o = o.menuOpened()
            val move = o.guide!!.move
            assertEquals("Your move", o.title)
            assertEquals(line.first, o.hint)
            assertEquals(OnboardingPulse.PIECE, o.pulse)
            assertEquals(move.from, o.markedPiece)
            assertNull(o.swellTarget, "the target waits for the piece")
            assertFalse(o.checkRingShows)
            assertNull(o.wheelTab)

            o = o.touch(Touch.Tap(move.from))
            assertEquals(move.from, o.selected)
            assertEquals(line.second, o.hint)
            assertEquals(OnboardingPulse.TARGET, o.pulse)
            assertEquals(move.to, o.swellTarget, "the target, as soon as the piece is selected")
            assertNull(o.markedPiece, "the marker leaves: one pointer at a time")

            val ply = o.shownPly
            o = o.touch(Touch.Tap(move.to))
            if (i == lines.lastIndex) break
            assertEquals(ply + 1, o.shownPly)
            assertTrue(o.replying)
            assertEquals("Thinking", o.title)
            assertNull(o.hint)
            assertNull(o.pulse, "nothing points while Chess replies")
            assertEquals(o, o.touch(Touch.Tap(move.to)), "touches wait for Chess")

            o = o.reply()
            assertEquals(replies[i], OperaGame.game.moves[o.shownPly - 1].uci)
            assertFalse(o.replying)
        }
        assertEquals(OnboardingStep.INTRO, o.step)
        assertEquals(33, o.shownPly)
        assertEquals("Checkmate", o.title)
    }

    @Test
    fun `the whole run, step by step, as the mock`() {
        var o = Onboarding()
        assertEquals(OnboardingStep.PLAY, o.step)
        assertEquals(23, o.shownPly)
        assertNull(o.wheelTab)

        o = generateSequence(o) { it.takeIf { x -> x.step == OnboardingStep.PLAY }?.next() }.last()
        assertEquals(OnboardingStep.INTRO, o.step)
        assertEquals("Checkmate", o.title)
        assertEquals(33, o.shownPly)
        assertNull(o.hint)
        assertNull(o.wheelTab, "the tab waits for the intro")

        o = o.introElapsed()
        assertEquals(OnboardingStep.BACK, o.step)
        assertEquals("Turn the wheel back to see the game", o.hint)
        assertEquals(Wheel.BACK, o.wheelTab)

        o = o.turn(Wheel.BACK, 2)
        assertEquals(OnboardingStep.BACK, o.step)
        assertEquals("Review · 31 of 33", o.title)
        assertEquals("Turn the wheel back to see the game", o.hint)
        assertFalse(o.latestShows, "the hint holds the line under the caption")

        o = o.turn(Wheel.BACK)
        assertEquals(OnboardingStep.FORWARD, o.step)
        assertEquals("Review · 30 of 33", o.title)
        assertEquals("Now turn it forward", o.hint)
        assertEquals(Wheel.FORWARD, o.wheelTab)

        o = o.turn(Wheel.FORWARD)
        assertEquals(OnboardingStep.CLICK, o.step)
        assertEquals("Review · 31 of 33", o.title)
        assertEquals("Click the wheel for the latest move", o.hint)
        assertEquals(Wheel.CLICK, o.wheelTab, "the tab's arrow points at the wheel")
        assertNull(o.pulse, "the tab is the one thing pointing")
        assertFalse(o.latestShows)

        o = o.wheel(Wheel.CLICK)!!
        assertEquals(OnboardingStep.ARROW, o.step, "the click is the last wheel step (PV91)")
        assertEquals("Checkmate", o.title, "the click went to the latest Position")
        assertEquals("Tap the back arrow to finish", o.hint)
        assertEquals(OnboardingPulse.ARROW, o.pulse)
        assertNull(o.wheelTab)
        assertFalse(o.latestShows)
        assertFalse(o.checkRingShows, "the arrow is the one thing pointing")

        o = o.arrow()
        assertEquals(OnboardingStep.DONE, o.step)
    }

    @Test
    fun `a wrong tap leaves the pointer on what to tap`() {
        var o = start.tap("d1", "d5")
        assertEquals(sq("d1"), o.selected, "a square that is not the target keeps the piece selected")
        assertEquals(sq("d7"), o.swellTarget)
        o = o.tap("a2", "h1", "e8")
        assertEquals(sq("d1"), o.selected, "another piece, or a square no rook reaches, changes nothing")
        assertEquals(24, o.shownPly)
        assertEquals(25, o.tap("d7").shownPly)
    }

    @Test
    fun `only the guided piece can be selected, and tapping it again lets go`() {
        assertNull(start.tap("h1").selected, "the other rook is not the one asked for")
        assertNull(start.tap("b8").selected)
        assertNull(start.tap("d7").selected, "the target means nothing before the piece")
        val dropped = start.tap("d1", "d5", "d1")
        assertNull(dropped.selected)
        assertEquals(OnboardingPulse.PIECE, dropped.pulse)
        assertEquals(sq("d1"), dropped.markedPiece)
    }

    @Test
    fun `the guided piece dragged to its target plays, dragged elsewhere stays selected`() {
        val d1 = sq("d1")
        assertEquals(25, start.touch(Touch.Lift(d1)).touch(Touch.Release(d1, sq("d7"))).shownPly)
        val elsewhere = start.touch(Touch.Release(d1, sq("d4")))
        assertEquals(d1, elsewhere.selected)
        assertEquals(OnboardingPulse.TARGET, elsewhere.pulse)
        assertEquals(d1, start.touch(Touch.Release(d1, null)).selected)
        assertNull(start.touch(Touch.Release(sq("h1"), sq("d7"))).selected, "another piece dragged is a tap where it started")
    }

    @Test
    fun `while playing the board takes turns and does nothing, and leaves the click to LightOS`() {
        for (o in listOf(start, start.tap("d1", "d7"))) {
            assertEquals(o, o.wheel(Wheel.BACK))
            assertEquals(o, o.wheel(Wheel.FORWARD))
            assertNull(o.wheel(Wheel.CLICK))
        }
        val intro = generateSequence(Onboarding()) { it.takeIf { o -> o.step == OnboardingStep.PLAY }?.next() }.last()
        assertEquals(intro, intro.wheel(Wheel.BACK))
    }

    @Test
    fun `the opponent moves first, 12 Rd8, and nothing points until it has played (PV93)`() {
        val o = Onboarding()
        assertTrue(o.replying)
        assertEquals("Thinking", o.title)
        assertNull(o.guide)
        assertNull(o.hint)
        assertNull(o.pulse)
        assertNull(o.markedPiece)
        assertNull(o.swellTarget)
        assertNull(o.wheelTab)
        assertEquals(o, o.tap("d1", "d7"), "touches wait for Chess's Move")
        val played = o.reply()
        assertEquals(24, played.shownPly)
        assertEquals("a8d8", OperaGame.game.moves[played.shownPly - 1].uci)
        assertEquals("Your move", played.title)
        assertEquals(OnboardingPulse.PIECE, played.pulse)
        assertEquals(sq("d1"), played.markedPiece, "then the first pointer, Rxd7's rook")
    }

    @Test
    fun `before the queen's Move the Menu swells, alone, and the Move waits until it has been opened (PV94)`() {
        var o = start
        while (!o.menuAsked) {
            assertFalse(o.menuShows || o.pulse == OnboardingPulse.MENU, "no Menu mark before its step, at ${o.shownPly}")
            o = o.next()
        }
        assertEquals(30, o.shownPly)
        assertEquals("b3b8", o.guide!!.move.uci, "the queen's Move, 16.Qb8+, waits")
        assertEquals("Your move", o.title)
        assertEquals("Tap the Menu to resign or draw", o.hint)
        assertEquals(OnboardingPulse.MENU, o.pulse)
        assertTrue(o.menuShows)
        assertNull(o.markedPiece, "one pointer: the Menu")
        assertNull(o.swellTarget)
        assertFalse(o.checkRingShows)
        assertEquals(o, o.tap("b3", "b8"), "the board waits for the Menu")
        assertEquals(o, o.reply())

        val opened = o.menuOpened()
        assertEquals("Tap your queen", opened.hint)
        assertEquals(OnboardingPulse.PIECE, opened.pulse)
        assertEquals(sq("b3"), opened.markedPiece)
        assertTrue(opened.menuShows, "the mark stays, and opens the Menu again")
        assertEquals(opened, opened.menuOpened())

        val mate = generateSequence(opened) { it.takeIf { x -> x.step == OnboardingStep.PLAY }?.next() }.last()
        assertEquals(OnboardingStep.INTRO, mate.step)
        assertTrue(mate.menuShows)
        assertFalse(start.menuOpened().menuSeen, "no Menu to open before its step")
    }

    @Test
    fun `reply does nothing while the player is asked to move`() {
        assertEquals(start, start.reply())
        assertEquals(mated, mated.reply())
    }

    @Test
    fun `Latest asked to turn forward but left at the end asks to turn back first`() {
        val o = mated.turn(Wheel.BACK, 3).latest()
        assertEquals(OnboardingStep.FORWARD, o.step)
        assertEquals("Turn the wheel back", o.hint)
        assertEquals(Wheel.BACK, o.wheelTab)
        val back = o.turn(Wheel.BACK)
        assertEquals("Now turn it forward", back.hint)
        assertEquals(OnboardingStep.CLICK, back.turn(Wheel.FORWARD).step)
    }

    @Test
    fun `only the wheel's click completes the click step`() {
        assertEquals(OnboardingStep.ARROW, atClick.wheel(Wheel.CLICK)!!.step)
        assertEquals(OnboardingStep.CLICK, atClick.latest().step, "Latest is hidden then, and would not count")
        val turned = atClick.turn(Wheel.BACK, 2).turn(Wheel.FORWARD)
        assertEquals(OnboardingStep.CLICK, turned.step, "turns move the board and ask again")
        assertEquals(Wheel.CLICK, turned.wheelTab)
        assertEquals(OnboardingStep.ARROW, turned.wheel(Wheel.CLICK)!!.step)
    }

    @Test
    fun `turning to the end instead of clicking asks to turn back, then for the click again`() {
        val end = atClick.turn(Wheel.FORWARD, 2)
        assertFalse(end.review.active)
        assertEquals(OnboardingStep.CLICK, end.step)
        assertEquals("Turn the wheel back", end.hint)
        assertEquals(Wheel.BACK, end.wheelTab)
        assertNull(end.wheel(Wheel.CLICK), "outside Review the click is LightOS's")
        val back = end.turn(Wheel.BACK)
        assertEquals("Click the wheel for the latest move", back.hint)
        assertEquals(Wheel.CLICK, back.wheelTab)
    }

    @Test
    fun `turning forward while asked to turn back does not count`() {
        val o = mated.turn(Wheel.BACK, 2).turn(Wheel.FORWARD)
        assertEquals(OnboardingStep.BACK, o.step)
        assertEquals(32, o.shownPly)
    }

    @Test
    fun `once the arrow is asked for, Review shows Latest in the line and the arrow keeps pulsing`() {
        var o = atArrow
        for (key in listOf(Wheel.BACK, Wheel.BACK, Wheel.FORWARD)) {
            o = o.wheel(key)!!
            assertEquals(OnboardingStep.ARROW, o.step)
            assertNull(o.hint, "Latest takes the line in Review")
            assertTrue(o.latestShows)
            assertEquals(OnboardingPulse.ARROW, o.pulse)
            assertNull(o.wheelTab)
        }
        val latest = o.latest()
        assertEquals(OnboardingStep.ARROW, latest.step)
        assertEquals("Tap the back arrow to finish", latest.hint)
        assertEquals(OnboardingStep.ARROW, o.wheel(Wheel.CLICK)!!.step, "the click is Latest")
        assertNull(latest.wheel(Wheel.CLICK), "outside Review the click is LightOS's")
    }

    @Test
    fun `the arrow skips the rest from every step`() {
        val steps = listOf(
            Onboarding(),
            start,
            start.tap("d1", "d5"),
            start.tap("d1", "d7"),
            generateSequence(Onboarding()) { it.takeIf { o -> o.step == OnboardingStep.PLAY }?.next() }.last(),
            mated,
            mated.turn(Wheel.BACK, 3),
            atClick,
            atArrow,
        )
        assertEquals(OnboardingStep.entries - OnboardingStep.DONE, steps.map { it.step }.distinct())
        for (o in steps) {
            val done = o.arrow()
            assertEquals(OnboardingStep.DONE, done.step, "from ${o.step}")
            assertNull(done.hint)
            assertNull(done.pulse)
            assertNull(done.wheelTab)
        }
    }

    @Test
    fun `the tab's ridges roll up on a turn back, CCW, as the owner saw the rim move on the LP3 (PV89)`() {
        fun phase(ply: Int) = OnboardingLayout.ridgePhase(ply, backTurnsDown = false)
        for (ply in 1..OperaGame.game.ply) {
            val step = phase(ply) - phase(ply - 1)
            assertEquals(1f / 3, if (step < 0) step + 1 else step, 1e-6f, "a Ply later moves them a third of a pitch down, at $ply")
        }
        for (ply in 0..6) assertEquals(phase(ply), OnboardingLayout.ridgePhase(-ply, backTurnsDown = true), "flipped, they roll the other way")
    }

    @Test
    fun `touches after mate change nothing`() {
        assertEquals(mated, mated.tap("d1", "d8", "e1"))
    }

    @Test
    fun `no copy has a colon`() {
        val copy = listOf(
            UiCopy.ONBOARDING_TAP_ROOK, UiCopy.ONBOARDING_TAKE_KNIGHT, UiCopy.ONBOARDING_TAP_OTHER_ROOK,
            UiCopy.ONBOARDING_TAP_DOT, UiCopy.ONBOARDING_TAP_BISHOP, UiCopy.ONBOARDING_TAKE_ROOK,
            UiCopy.ONBOARDING_TAP_QUEEN, UiCopy.ONBOARDING_TAP_MATE, UiCopy.ONBOARDING_BACK, UiCopy.ONBOARDING_FORWARD, UiCopy.ONBOARDING_BACK_AGAIN,
            UiCopy.ONBOARDING_CLICK, UiCopy.ONBOARDING_ARROW, UiCopy.ONBOARDING_MENU, *OnboardingMenu.ROWS.toTypedArray(),
            UiCopy.ONBOARDING_CAPTION, UiCopy.CHECKMATE, UiCopy.HOW_TO_PLAY,
        )
        for (line in copy) assertFalse(':' in line, line)
    }

    @Test
    fun `a phone that saved beta on lists How to play no longer among its beta features (PV88)`() {
        val dir = Files.createTempDirectory("onboarding").toFile().also { dirs += it }
        dir.resolve(BetaOwner.FILE).writeText("on")
        assertEquals(listOf(BetaFeature.FAX_NUMBERS), BetaOwner.of(dir).features())
        assertNull(BetaFeature.ofWire("onboarding"))
    }

    private val dirs = mutableListOf<java.io.File>()

    @AfterTest
    fun forget() {
        for (dir in dirs) {
            BetaOwner.forget(dir)
            dir.deleteRecursively()
        }
    }
}
