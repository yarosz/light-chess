package com.yarosz.chess

import com.yarosz.chess.board.StripLayout
import com.yarosz.chess.games.Facing
import com.yarosz.chess.games.InPersonFlow
import com.yarosz.chess.games.InPersonState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The In-person board's status and action row (PV100): Sides by name, Takeback from the action row. */
class InPersonStripTest {

    private fun started(): InPersonState = InPersonFlow.start(InPersonFlow.open(null), Facing.PASS, "2026.12.12")

    private fun InPersonState.move(vararg ucis: String): InPersonState = ucis.fold(this) { state, uci ->
        InPersonFlow.play(state, checkNotNull(state.game!!.game.position.moveFromUci(uci)) { uci })
    }

    @Test
    fun `in play the status names the Side to move, and Takeback shows once a Move is on the board`() {
        assertEquals(InPersonStrip("White to move", emptyList()), InPersonStrip.of(started(), null))
        assertEquals(InPersonStrip("Black to move", listOf(GameButton.TAKEBACK)), InPersonStrip.of(started().move("e2e4"), null))
    }

    @Test
    fun `at a Result the status names the Side, with Takeback before Next only where a Move made it (PV100)`() {
        val mated = started().move("f2f3", "e7e5", "g2g4", "d8h4")
        assertEquals(InPersonStrip("Black won by checkmate", listOf(GameButton.TAKEBACK, GameButton.NEXT), StripLayout.STATUS_MAX_LINES), InPersonStrip.of(mated, null))

        val resigning = InPersonFlow.resign(started().move("e2e4"))
        assertTrue(InPersonStrip.of(resigning, null).buttons.contains(GameButton.TAKEBACK), "the first tap only asks")
        assertEquals(InPersonStrip("Black resigned", listOf(GameButton.NEXT), StripLayout.STATUS_MAX_LINES), InPersonStrip.of(InPersonFlow.resign(resigning), null))

        assertEquals(InPersonStrip("Draw agreed", listOf(GameButton.NEXT), StripLayout.STATUS_MAX_LINES), InPersonStrip.of(InPersonFlow.agreeDraw(started()), null))
    }

    @Test
    fun `Review holds Latest alone and hides the Menu mark (N21)`() {
        val strip = InPersonStrip.of(started().move("e2e4", "e7e5"), 1)
        assertEquals(InPersonStrip("Review · 1 of 2", listOf(GameButton.LATEST), menu = false), strip)
    }

    @Test
    fun `no Game at all shows no buttons and no Menu mark`() {
        val strip = InPersonStrip.of(InPersonFlow.open(null), null)
        assertTrue(strip.buttons.isEmpty())
        assertFalse(strip.menu)
    }

    @Test
    fun `every spoken description on the board names no "you", Takeback included (PV100)`() {
        assertEquals("Take back the last Move", InPersonStrip.description(GameButton.TAKEBACK))
        for (button in GameButton.entries) {
            val spoken = InPersonStrip.description(button).lowercase()
            assertFalse(Regex("""\byour?\b""").containsMatchIn(spoken), "$button: \"$spoken\"")
        }
        assertEquals("Take back your last Move", GameButton.TAKEBACK.description, "the computer's board keeps its own")
    }
}
