package com.yarosz.chess.board

import com.yarosz.chess.rules.Move
import com.yarosz.chess.rules.Square
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** PV103's state machine on its own: none, holding, sliding, landed; and when a Ply counts as drawn. */
class UnseenMovesTest {
    private val move = Move(assertNotNull(Square.parse("e7")), assertNotNull(Square.parse("e5")))
    private val drawn = mutableListOf<Int>()
    private val unseen = UnseenMoves(liveMs = 200) { drawn += it }

    private fun theirs(ply: Int) = LatestMove(ply, move, theirs = true)
    private fun mine(ply: Int) = LatestMove(ply, move, theirs = false)

    @Test
    fun `found when the board shows, the Move holds, slides, and counts as drawn only once it lands`() {
        unseen.show(mine(1), reviewing = false)
        assertEquals(listOf(1), drawn, "nothing to play: the board drew its latest Position")
        unseen.hide()
        unseen.moved(theirs(2), reviewing = false)
        assertNull(unseen.now, "nothing plays while the board is covered")
        unseen.show(theirs(2), reviewing = false)
        assertTrue(assertNotNull(unseen.now).holding)
        unseen.holdOver()
        assertEquals(Motion(move, unseen.now!!.id, Motion.MS), unseen.now?.motion)
        assertEquals(listOf(1), drawn, "not yet drawn while it slides")
        unseen.landed()
        assertNull(unseen.now)
        assertEquals(listOf(1, 2), drawn)
        unseen.show(theirs(2), reviewing = false)
        assertNull(unseen.now, "once per Move")
    }

    @Test
    fun `arriving on the watched board it slides at once, over the board's live time`() {
        unseen.show(LatestMove(0, null, theirs = false), reviewing = false)
        unseen.moved(theirs(1), reviewing = false)
        val sliding = assertNotNull(unseen.now, "a Game that had no Move yet counts as drawn up to Ply 0")
        assertFalse(sliding.holding)
        assertEquals(200, sliding.motion?.ms)
    }

    @Test
    fun `covered mid-hold, nothing counts as drawn and it holds again on the next show`() {
        unseen.show(mine(1), reviewing = false)
        unseen.hide()
        unseen.show(theirs(2), reviewing = false)
        unseen.hide()
        assertEquals(listOf(1), drawn)
        unseen.show(theirs(2), reviewing = false)
        assertTrue(assertNotNull(unseen.now).holding)
    }

    @Test
    fun `a cut on the visible board lands it and counts it as drawn`() {
        unseen.show(mine(1), reviewing = false)
        unseen.hide()
        unseen.show(theirs(2), reviewing = false)
        assertTrue(unseen.cut())
        assertNull(unseen.now)
        assertFalse(unseen.cut(), "nothing left to cut: the touch goes to the board")
        assertEquals(listOf(1, 2), drawn)
    }

    @Test
    fun `the Game going back under a hold (Takeback) ends it, and the lower Ply is the one drawn`() {
        unseen.show(mine(1), reviewing = false)
        unseen.hide()
        unseen.show(theirs(3), reviewing = false)
        unseen.moved(theirs(1), reviewing = false)
        assertNull(unseen.now)
        assertEquals(listOf(1), drawn)
    }

    @Test
    fun `nothing plays in Review, and leaving Review shows the Move where it landed`() {
        unseen.show(mine(1), reviewing = true)
        unseen.moved(theirs(2), reviewing = true)
        assertNull(unseen.now)
        unseen.moved(theirs(2), reviewing = false)
        assertNull(unseen.now)
        assertEquals(listOf(2), drawn)
    }

    @Test
    fun `never drawn before (after the update), it plays only with Unseen News`() {
        UnseenMoves { drawn += it }.apply {
            show(theirs(2), reviewing = false, known = null, unseenNews = false)
            assertNull(now)
        }
        assertEquals(listOf(2), drawn)
        UnseenMoves().apply {
            show(theirs(2), reviewing = false, known = null, unseenNews = true)
            assertEquals(2, now?.ply)
        }
        UnseenMoves().apply {
            show(theirs(2), reviewing = false, known = 1, unseenNews = false)
            assertEquals(2, now?.ply, "a Ply kept from before decides")
        }
    }
}
