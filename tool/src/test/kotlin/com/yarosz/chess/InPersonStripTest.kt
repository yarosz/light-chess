package com.yarosz.chess

import com.yarosz.chess.board.StripLayout
import com.yarosz.chess.games.Facing
import com.yarosz.chess.games.GameRecord
import com.yarosz.chess.games.InPersonFlow
import com.yarosz.chess.games.InPersonState
import com.yarosz.chess.games.Pgn
import com.yarosz.chess.games.PgnRecord
import com.yarosz.chess.games.SavedGame
import com.yarosz.chess.rules.Side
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

    @Test
    fun `Review opened from History words an In-person Result by colour, never "you" (PV100)`() {
        fun reviewed(state: InPersonState): String {
            val row = FinishedGames.merge(emptyList(), emptyList(), inPerson = listOfNotNull(PgnRecord.of(SavedGame(Pgn.write(state.game!!)), PgnRecord.IN_PERSON))).single()
            assertTrue(row.inPerson)
            return GameStrip.gamesReview(row.record!!, reviewPly = null, inPerson = row.inPerson).status
        }
        val mated = listOf("f2f3", "e7e5", "g2g4", "d8h4").fold(started()) { s, uci -> InPersonFlow.play(s, s.game!!.game.position.moveFromUci(uci)!!) }
        assertEquals("Black won by checkmate", reviewed(mated))
        assertEquals("White resigned", reviewed(InPersonFlow.resign(InPersonFlow.resign(started()))))
        assertEquals("Draw agreed", reviewed(InPersonFlow.agreeDraw(started())))
        val computer = FinishedGames.merge(listOf(mated.game!!.let { checkNotNull(PgnRecord.of(SavedGame(Pgn.write(GameRecord(it.game, Side.WHITE))))) }), emptyList()).single()
        assertEquals("You lost by checkmate", GameStrip.gamesReview(computer.record!!, null, computer.inPerson).status, "the computer's Review keeps its words")
    }
}
