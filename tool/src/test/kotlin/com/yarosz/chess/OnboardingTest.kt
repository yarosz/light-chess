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

    private val mated = Onboarding().tap("d1", "d8").introElapsed()

    /** Back three, forward one: the click is asked for. */
    private val atClick = mated.turn(Wheel.BACK, 3).turn(Wheel.FORWARD)

    /** Clicked, then back one: Latest ripples. */
    private val atLatest = atClick.wheel(Wheel.CLICK)!!.turn(Wheel.BACK)

    @Test
    fun `the Opera Game is 33 Plies and ends in mate by Rd8`() {
        val game = OperaGame.game
        assertEquals(33, game.ply)
        assertEquals("d1d8", game.moves.last().uci)
        assertTrue(game.position.isCheckmate)
        assertEquals(Result.Win(Side.WHITE, WinReason.CHECKMATE), game.result)
        assertEquals(32, OperaGame.START_PLY)
        assertEquals(Side.WHITE, game.positions[OperaGame.START_PLY].sideToMove)
    }

    @Test
    fun `the whole run, step by step, as the mock`() {
        var o = Onboarding()
        assertEquals(OnboardingStep.MATE, o.step)
        assertEquals("Your move", o.title)
        assertEquals("Tap a piece, then a square", o.hint)
        assertEquals(OnboardingPulse.ROOK, o.pulse)
        assertEquals(32, o.shownPly)
        assertNull(o.wheelTab)

        o = o.tap("d1")
        assertEquals(sq("d1"), o.selected)
        assertNull(o.pulse, "a selected rook asks for nothing more")
        assertNull(o.swellTarget)

        o = o.tap("d8")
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
        assertEquals(OnboardingStep.LATEST, o.step)
        assertEquals("Checkmate", o.title, "the click went to the latest Position")
        assertEquals("Turn the wheel back", o.hint)
        assertEquals(Wheel.BACK, o.wheelTab)
        assertNull(o.pulse)

        o = o.turn(Wheel.BACK)
        assertEquals(OnboardingStep.LATEST, o.step)
        assertEquals("Review · 32 of 33", o.title)
        assertNull(o.hint, "the pulse is the instruction")
        assertEquals(OnboardingPulse.LATEST, o.pulse)
        assertNull(o.swellTarget)
        assertTrue(o.latestShows)
        assertNull(o.wheelTab, "the tab steps aside while Latest ripples")
        assertFalse(o.checkRingShows, "Latest is the one thing pointing")

        o = o.latest()
        assertEquals(OnboardingStep.ARROW, o.step)
        assertEquals("Checkmate", o.title)
        assertNull(o.hint)
        assertEquals(OnboardingPulse.ARROW, o.pulse)
        assertNull(o.wheelTab)

        o = o.arrow()
        assertEquals(OnboardingStep.DONE, o.step)
    }

    @Test
    fun `a wrong target keeps the rook selected and pulses d8`() {
        var o = Onboarding().tap("d1", "d5")
        assertEquals(OnboardingStep.MATE, o.step)
        assertEquals(sq("d1"), o.selected)
        assertEquals(OnboardingPulse.MATE_SQUARE, o.pulse)
        assertEquals(sq("d8"), o.swellTarget, "d8's target dot swells, no ring (PV87)")
        o = o.tap("a2", "e8")
        assertEquals(sq("d1"), o.selected, "another piece, or a square no rook reaches, changes nothing")
        assertEquals(OperaGame.START_PLY, o.shownPly)
        assertEquals(OnboardingStep.INTRO, o.tap("d8").step)
    }

    @Test
    fun `only the rook can be selected, and tapping it again lets go`() {
        assertNull(Onboarding().tap("c1").selected)
        assertNull(Onboarding().tap("b8").selected)
        val dropped = Onboarding().tap("d1", "d5", "d1")
        assertNull(dropped.selected)
        assertEquals(OnboardingPulse.ROOK, dropped.pulse)
    }

    @Test
    fun `the rook dragged to d8 mates, dragged elsewhere stays selected`() {
        val d1 = sq("d1")
        assertEquals(OnboardingStep.INTRO, Onboarding().touch(Touch.Lift(d1)).touch(Touch.Release(d1, sq("d8"))).step)
        val elsewhere = Onboarding().touch(Touch.Release(d1, sq("d4")))
        assertEquals(d1, elsewhere.selected)
        assertEquals(OnboardingPulse.MATE_SQUARE, elsewhere.pulse)
        assertEquals(d1, Onboarding().touch(Touch.Release(d1, null)).selected)
    }

    @Test
    fun `before mate the board takes turns and does nothing, and leaves the click to LightOS`() {
        val o = Onboarding()
        assertEquals(o, o.wheel(Wheel.BACK))
        assertEquals(o, o.wheel(Wheel.FORWARD))
        assertNull(o.wheel(Wheel.CLICK))
        val intro = o.tap("d1", "d8")
        assertEquals(intro, intro.wheel(Wheel.BACK))
    }

    @Test
    fun `reaching the end before Latest asks to turn back, until in Review again`() {
        var o = atLatest
        assertEquals(OnboardingStep.LATEST, o.step)
        o = o.turn(Wheel.FORWARD)
        assertFalse(o.review.active)
        assertEquals("Turn the wheel back", o.hint)
        assertNull(o.pulse)
        assertFalse(o.latestShows)
        assertEquals(Wheel.BACK, o.wheelTab)
        o = o.turn(Wheel.FORWARD)
        assertEquals(OnboardingStep.LATEST, o.step, "a turn past the end is taken and changes nothing")
        o = o.turn(Wheel.BACK)
        assertNull(o.hint)
        assertEquals(OnboardingPulse.LATEST, o.pulse)
        assertEquals(OnboardingStep.ARROW, o.latest().step)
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
        assertEquals(OnboardingStep.LATEST, atClick.wheel(Wheel.CLICK)!!.step)
        assertEquals(OnboardingStep.CLICK, atClick.latest().step, "Latest is hidden then, and would not count")
        val turned = atClick.turn(Wheel.BACK, 2).turn(Wheel.FORWARD)
        assertEquals(OnboardingStep.CLICK, turned.step, "turns move the board and ask again")
        assertEquals(Wheel.CLICK, turned.wheelTab)
        assertEquals(OnboardingStep.LATEST, turned.wheel(Wheel.CLICK)!!.step)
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
    fun `the wheel's click is Latest`() {
        assertEquals(OnboardingStep.ARROW, atLatest.wheel(Wheel.CLICK)!!.step)
        assertNull(atLatest.latest().wheel(Wheel.CLICK), "outside Review the click is LightOS's")
    }

    @Test
    fun `hints never return after the arrow pulses`() {
        var o = atLatest.latest()
        for (key in listOf(Wheel.BACK, Wheel.BACK, Wheel.FORWARD, Wheel.BACK)) {
            o = o.wheel(key)!!
            assertEquals(OnboardingStep.ARROW, o.step)
            assertNull(o.hint)
            assertNull(o.wheelTab)
        }
        assertTrue(o.latestShows)
        assertEquals(OnboardingStep.ARROW, o.latest().step)
    }

    @Test
    fun `the arrow skips the rest from every step`() {
        val steps = listOf(
            Onboarding(),
            Onboarding().tap("d1", "d5"),
            Onboarding().tap("d1", "d8"),
            mated,
            mated.turn(Wheel.BACK, 3),
            atClick,
            atLatest,
            atLatest.latest(),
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
        assertEquals(mated, mated.tap("d8", "e1"))
    }

    @Test
    fun `no copy has a colon`() {
        val copy = listOf(
            UiCopy.ONBOARDING_TAP, UiCopy.ONBOARDING_BACK, UiCopy.ONBOARDING_FORWARD, UiCopy.ONBOARDING_BACK_AGAIN,
            UiCopy.ONBOARDING_CLICK,
            UiCopy.ONBOARDING_CAPTION, UiCopy.CHECKMATE, UiCopy.HOW_TO_PLAY,
        )
        for (line in copy) assertFalse(':' in line, line)
    }

    @Test
    fun `no one is offered How to play at launch`() {
        assertFalse(Onboarding.offeredAtLaunch())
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
