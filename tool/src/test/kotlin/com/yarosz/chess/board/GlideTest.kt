package com.yarosz.chess.board

import com.yarosz.chess.rules.Move
import com.yarosz.chess.rules.Game
import com.yarosz.chess.rules.Square
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** PV105: which pieces glide on a step of Review, and when a step lands at once instead. */
class GlideTest {
    private fun game(uci: String): Game =
        uci.split(' ').fold(Game.of()) { game, move -> game + assertNotNull(game.position.moveFromUci(move), move) }

    /** Both castle: White kingside at Ply 9, Black queenside at Ply 10, the latest. */
    private val castled = game("e2e4 d7d5 e4d5 d8d5 g1f3 c8g4 f1e2 b8c6 e1g1 e8c8")

    /** White's pawn takes en passant at Ply 5, then takes on b8 and promotes at Ply 9. */
    private val pawn = game("e2e4 a7a6 e4e5 d7d5 e5d6 a6a5 d6c7 a5a4 c7b8q")

    private fun travels(vararg ways: String) = ways.map { way ->
        val (from, to) = way.split('-').map { assertNotNull(Square.parse(it)) }
        Travel(from, to)
    }

    private fun Game.glides(from: Int, to: Int) = glides(moves, positions, from, to)

    @Test
    fun `a quiet Move glides its piece, and a step back runs it the other way`() {
        assertEquals(travels("g1-f3"), castled.glides(4, 5))
        assertEquals(travels("f3-g1"), castled.glides(5, 4))
    }

    @Test
    fun `castling glides the rook with the king, both ways`() {
        assertEquals(travels("e1-g1", "h1-f1"), castled.glides(8, 9), "White, kingside")
        assertEquals(travels("g1-e1", "f1-h1"), castled.glides(9, 8))
        assertEquals(travels("e8-c8", "a8-d8"), castled.glides(9, 10), "Black, queenside")
        assertEquals(travels("c8-e8", "d8-a8"), castled.glides(10, 9))
    }

    @Test
    fun `a king's move of one square brings no rook`() {
        val walked = game("e2e4 e7e5 e1e2")
        assertEquals(travels("e1-e2"), walked.glides(2, 3))
        assertEquals(travels("e2-e1"), walked.glides(3, 2))
    }

    @Test
    fun `another piece's move of two files brings no rook`() {
        val knight = game("b1c3 e7e5 c3e4")
        assertEquals(travels("c3-e4"), knight.glides(2, 3))
    }

    @Test
    fun `a capture, en passant and a promotion glide one piece`() {
        assertEquals(travels("e4-d5"), castled.glides(2, 3), "a capture")
        assertEquals(travels("d5-e4"), castled.glides(3, 2))
        assertEquals(travels("e5-d6"), pawn.glides(4, 5), "en passant")
        assertEquals(travels("d6-e5"), pawn.glides(5, 4))
        assertEquals(travels("c7-b8"), pawn.glides(8, 9), "a promotion")
        assertEquals(travels("b8-c7"), pawn.glides(9, 8))
    }

    @Test
    fun `a jump, or no step, glides nothing`() {
        assertEquals(emptyList(), castled.glides(10, 8))
        assertEquals(emptyList(), castled.glides(0, 10))
        assertEquals(emptyList(), castled.glides(5, 5))
    }

    /** A board in Review over [game], as the screens drive it: the wheel, then the Ply it leaves Review at. */
    private inner class Board(var game: Game, var played: Motion? = null, val turned: Boolean = false, val animated: Boolean = true) {
        private var slides = BoardSlides()
        var review = Review()
        private var now = 10_000L

        init {
            assertEquals(played, draw(), "a board's first Position never glides")
        }

        fun draw(): Slide? {
            slides = slides.next(game.moves, game.positions, review.ply ?: game.ply, played, now, animated)
            return slides.slide
        }

        /** The wheel [key], [after] ms since the last. */
        fun wheel(key: Wheel, after: Long = 1_000): Slide? {
            now += after
            review = assertNotNull(review.wheel(key.turned(turned), game.ply))
            return draw()
        }
    }

    @Test
    fun `the first step of a board glides however soon it comes`() {
        assertEquals(travels("c8-e8", "d8-a8"), Board(castled).wheel(Wheel.BACK, after = 1)?.travels)
    }

    @Test
    fun `a step within 120 ms of the last lands at once, and one at 120 ms glides`() {
        val soon = Board(castled)
        assertNotNull(soon.wheel(Wheel.BACK))
        assertNull(soon.wheel(Wheel.BACK, after = 119))
        val later = Board(castled)
        assertNotNull(later.wheel(Wheel.BACK))
        assertEquals(travels("g1-e1", "f1-h1"), later.wheel(Wheel.BACK, after = 120)?.travels)
    }

    @Test
    fun `in a fast run only the first step glides, until the wheel rests`() {
        val board = Board(castled)
        assertNotNull(board.wheel(Wheel.BACK))
        // 80 ms apart: each is measured from the step before, though that one landed at once.
        repeat(4) { assertNull(board.wheel(Wheel.BACK, after = 80)) }
        assertEquals(travels("f3-g1"), board.wheel(Wheel.BACK, after = 120)?.travels)
    }

    @Test
    fun `drawing the same Ply again keeps its Glide, and each step has its own`() {
        val board = Board(castled)
        val back = assertNotNull(board.wheel(Wheel.BACK))
        assertEquals(back, board.draw())
        assertNotNull(board.wheel(Wheel.FORWARD))
        val again = assertNotNull(board.wheel(Wheel.BACK))
        assertEquals(back.travels, again.travels)
        assertNotEquals(back, again, "the same step later is a new Glide, so it plays")
    }

    @Test
    fun `with the phone's animations off every step lands at once`() {
        val board = Board(castled, animated = false)
        assertNull(board.wheel(Wheel.BACK))
        assertNull(board.wheel(Wheel.FORWARD))
    }

    @Test
    fun `the wheel glides back from the latest Ply and forward onto it`() {
        val board = Board(castled)
        assertEquals(travels("c8-e8", "d8-a8"), board.wheel(Wheel.BACK)?.travels)
        assertEquals(travels("e8-c8", "a8-d8"), board.wheel(Wheel.FORWARD)?.travels)
        assertNull(board.review.ply, "Review has ended")
    }

    @Test
    fun `a turn at either end starts no Glide`() {
        val latest = Board(castled)
        assertNull(latest.wheel(Wheel.FORWARD))
        val start = Board(game("e2e4"))
        val last = assertNotNull(start.wheel(Wheel.BACK))
        assertEquals(last, start.wheel(Wheel.BACK), "still the step that reached the start")
    }

    @Test
    fun `a click glides from one Ply back and lands at once from further`() {
        val near = Board(castled)
        near.wheel(Wheel.BACK)
        assertEquals(travels("e8-c8", "a8-d8"), near.wheel(Wheel.CLICK)?.travels)
        val far = Board(castled)
        repeat(2) { far.wheel(Wheel.BACK) }
        assertNull(far.wheel(Wheel.CLICK))
    }

    @Test
    fun `on a turned screen the swapped wheel glides the way Review goes`() {
        val board = Board(castled, turned = true)
        assertEquals(travels("c8-e8", "d8-a8"), board.wheel(Wheel.FORWARD)?.travels)
        assertEquals(travels("e8-c8", "a8-d8"), board.wheel(Wheel.BACK)?.travels)
    }

    @Test
    fun `an Unseen Move's hold, its slide and the turn that lands it are no step, and the next turn is`() {
        for (sliding in listOf(false, true)) {
            val board = Board(castled)
            val unseen = UnseenMoves(known = { castled.ply - 1 })
            unseen.show(LatestMove(castled.ply, castled.moves.last(), theirs = true), reviewing = false)
            assertEquals(castled.ply - 1, assertNotNull(unseen.now).drawnPly, "the board draws the Ply before")
            assertNull(board.draw())
            if (sliding) {
                unseen.holdOver(unseen.now!!.id)
                assertNull(board.draw())
            }
            // The boards give the turn to the Unseen Move first (PV103), so Review never hears it.
            assertTrue(unseen.cut())
            assertNull(board.draw())
            assertEquals(travels("c8-e8", "d8-a8"), board.wheel(Wheel.BACK)?.travels)
        }
    }

    /** [castled]'s last Move as its owner slides it in, still held by the owner after it has landed. */
    private val reply = Motion(castled.moves.last(), id = 1, ms = Motion.ENGINE_MS)

    @Test
    fun `a fast step back onto the latest Ply lands there, and the last Move doesn't slide again`() {
        val board = Board(castled, reply)
        assertNotNull(board.wheel(Wheel.BACK))
        assertNull(board.wheel(Wheel.FORWARD, after = 80))
        assertNull(board.draw())
    }

    @Test
    fun `a jump back to the latest Ply lands there, and the last Move doesn't slide again`() {
        val board = Board(castled, reply)
        repeat(3) { board.wheel(Wheel.BACK) }
        assertNull(board.wheel(Wheel.CLICK))
        assertNull(board.draw())
    }

    @Test
    fun `a Move that arrived during Review doesn't slide on the way back to it`() {
        val board = Board(game("e2e4 e7e5"))
        board.wheel(Wheel.BACK)
        board.game = game("e2e4 e7e5 g1f3")
        board.played = Motion(board.game.moves.last(), id = 2)
        assertNull(board.draw(), "Review stays where it is")
        assertNull(board.wheel(Wheel.CLICK))
    }

    @Test
    fun `the next Move played after Review slides`() {
        val board = Board(game("e2e4 e7e5"), Motion(game("e2e4 e7e5").moves.last(), id = 1))
        board.wheel(Wheel.BACK)
        board.wheel(Wheel.FORWARD, after = 80)
        board.game = game("e2e4 e7e5 g1f3")
        board.played = Motion(board.game.moves.last(), id = 2)
        assertEquals<Slide?>(board.played, board.draw())
        assertEquals<Slide?>(board.played, board.draw(), "and keeps sliding when drawn again")
        board.played = null
        assertNull(board.draw(), "its owner is done with it")
    }

    @Test
    fun `a Motion its owner still holds doesn't slide under the Move after it`() {
        val board = Board(game("e2e4"), Motion(game("e2e4").moves.last(), id = 1))
        board.game = game("e2e4 e7e5")
        assertNull(board.draw())
        assertNull(board.draw())
    }

    @Test
    fun `another Game with the same Moves is no step`() {
        val moves = castled.moves
        val first = BoardSlides().next(moves, castled.positions, moves.size - 1, null, 0, animated = true)
        val other = List(castled.positions.size) { castled.positions[(it + 1) % castled.positions.size] }
        assertNull(first.next(moves, other, moves.size, null, 5_000, animated = true).slide)
    }

    @Test
    fun `a Motion drawn before its Moves waits for them, then slides`() {
        val board = Board(game("e2e4 d7d5"))
        board.played = Motion(assertNotNull(game("e2e4 d7d5 e4d5").moves.lastOrNull()), id = 1)
        assertNull(board.draw(), "the pawn still on d5 is Black's: nothing slides to it")
        board.game = game("e2e4 d7d5 e4d5")
        assertEquals<Slide?>(board.played, board.draw())
    }

    @Test
    fun `a wrong Move taken back slides home once it is off the board, a capture too`() {
        for (wrong in listOf("g1f3", "e4d5")) {
            val ready = game("e2e4 d7d5")
            val shown = game("e2e4 d7d5 $wrong")
            val move = shown.moves.last()
            val board = Board(shown, Motion(move, id = 1))
            board.played = Motion(Move(move.to, move.from), id = 2, takesBack = true)
            assertNull(board.draw(), "$wrong is still on the board")
            board.game = ready
            assertEquals<Slide?>(board.played, board.draw(), wrong)
        }
    }
}
