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
    private val unseen = UnseenMoves(liveMs = 200, drew = { _, ply -> drawn += ply })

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
        unseen.holdOver(unseen.now!!.id)
        assertEquals(Motion(move, unseen.now!!.id, Motion.MS), unseen.now?.motion)
        assertEquals(listOf(1), drawn, "not yet drawn while it slides")
        unseen.landed(unseen.now!!.id)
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
    fun `nothing plays in Review, and a Move that arrives during it counts as seen at once`() {
        unseen.show(mine(1), reviewing = true)
        unseen.moved(theirs(2), reviewing = true)
        assertNull(unseen.now)
        assertEquals(listOf(1, 2), drawn, "seen as it arrives, whether Review ends on the board or not")
        unseen.moved(theirs(2), reviewing = false)
        assertNull(unseen.now, "leaving Review shows it where it landed")
    }

    @Test
    fun `never drawn before (after the update), it plays only while its Unseen News is that Move`() {
        UnseenMoves(drew = { _, ply -> drawn += ply }).apply {
            show(theirs(2), reviewing = false)
            assertNull(now)
        }
        assertEquals(listOf(2), drawn)
        UnseenMoves(moveUnseen = { true }).apply {
            show(theirs(2), reviewing = false)
            assertEquals(2, now?.ply)
        }
        UnseenMoves(known = { 1 }).apply {
            show(theirs(2), reviewing = false)
            assertEquals(2, now?.ply, "the owner's Ply decides")
        }
    }

    @Test
    fun `before the board's state loads nothing is drawn, and the first loaded state seeds it without playing`() {
        unseen.show(null, reviewing = false)
        assertNull(unseen.now)
        assertEquals(emptyList(), drawn, "unknown, never Ply 0")
        unseen.moved(theirs(30), reviewing = false)
        assertNull(unseen.now, "an old Move from the file doesn't slide in")
        assertEquals(listOf(30), drawn)
    }

    @Test
    fun `a new Game in the same board has drawn nothing of it, and what the owner knows wins`() {
        unseen.show(LatestMove(4, move, theirs = false, game = 1), reviewing = false)
        unseen.hide()
        unseen.show(LatestMove(1, move, theirs = true, game = 2), reviewing = false)
        assertTrue(assertNotNull(unseen.now).holding, "the new Game's first Move, made under the Menu, holds")
        val knows = UnseenMoves(known = { game -> 5.takeIf { game == 2L } })
        knows.show(LatestMove(4, move, theirs = false, game = 1), reviewing = false)
        knows.show(LatestMove(5, move, theirs = true, game = 2), reviewing = false)
        assertNull(knows.now, "Ply 5 of Game 2 was drawn already")
    }

    @Test
    fun `a late callback from an earlier hold or slide leaves the current one alone`() {
        unseen.show(mine(1), reviewing = false)
        unseen.hide()
        unseen.show(theirs(2), reviewing = false)
        val first = unseen.now!!.id
        unseen.holdOver(first)
        unseen.hide()
        unseen.show(theirs(2), reviewing = false)
        unseen.landed(first)
        assertTrue(assertNotNull(unseen.now, "the old slide's timer doesn't land the new hold").holding)
        unseen.holdOver(first)
        assertTrue(unseen.now!!.holding, "nor ends its hold")
        unseen.holdOver(unseen.now!!.id)
        assertFalse(assertNotNull(unseen.now).holding)
        assertEquals(listOf(1), drawn, "nothing counted as drawn by the late callback")
    }
}
