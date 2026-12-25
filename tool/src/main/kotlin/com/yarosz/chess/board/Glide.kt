package com.yarosz.chess.board

import android.os.SystemClock
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.Easing
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.MotionDurationScale
import com.yarosz.chess.rules.Move
import com.yarosz.chess.rules.PieceType
import com.yarosz.chess.rules.Position
import com.yarosz.chess.rules.Square
import kotlin.math.abs

/** One piece's way across the Position drawn: the piece standing on [to] comes from [from]. */
data class Travel(val from: Square, val to: Square)

/** What [PositionView] animates: a Move as it is played ([Motion]) or a step of Review ([Glide]), never both. */
sealed interface Slide {
    val travels: List<Travel>
    val ms: Int
    val easing: Easing
}

/**
 * A one-Ply step of Review (PV105): the pieces of the Move stepped over glide to the Position now
 * drawn. A new [id] starts it again. [MS] and the curve are the Relay page's.
 */
data class Glide(override val travels: List<Travel>, val id: Int) : Slide {
    override val ms: Int get() = MS
    override val easing: Easing get() = EaseOut

    companion object {
        const val MS = 120
    }
}

/**
 * The pieces that travel when Review steps from [fromPly] to [toPly] (PV105), as the Relay page's
 * `glides()`: the piece moved, and the rook too when the king castles; backwards, each the other way.
 * None on a jump of more than one Ply. A captured piece needs no case, nor does a promoted one: the
 * Position stepped to already has the right pieces.
 */
fun glides(moves: List<Move>, positions: List<Position>, fromPly: Int, toPly: Int): List<Travel> {
    if (abs(toPly - fromPly) != 1) return emptyList()
    val before = minOf(fromPly, toPly)
    val move = moves[before]
    val travels = buildList {
        add(Travel(move.from, move.to))
        val files = move.to.file - move.from.file
        if (positions[before].pieceAt(move.from)?.type == PieceType.KING && abs(files) == 2) {
            val rank = move.from.rank
            add(if (files > 0) Travel(Square.of(7, rank), Square.of(5, rank)) else Travel(Square.of(0, rank), Square.of(3, rank)))
        }
    }
    return if (toPly > fromPly) travels else travels.map { Travel(it.to, it.from) }
}

/**
 * The steps of Review over one list of Moves (PV105): what glides now. A step that comes within a
 * glide of the last change lands at once, so a fast scrub never waits for one.
 */
class ReviewSteps {
    private var ply: Int? = null
    private var changedAt: Long? = null
    private var glide: Glide? = null
    private var ids = 0

    /**
     * The board draws [ply] at [nowMs]. The same Ply again returns the same Glide, so a recomposition
     * never restarts or drops one. Not [animated], every step lands at once.
     */
    fun at(ply: Int, nowMs: Long, animated: Boolean, moves: List<Move>, positions: List<Position>): Glide? {
        val was = this.ply
        if (ply == was) return glide
        this.ply = ply
        if (was == null) return null
        val quick = changedAt?.let { nowMs - it < Glide.MS } ?: false
        changedAt = nowMs
        glide = if (quick || !animated) null else glides(moves, positions, was, ply).ifEmpty { null }?.let { Glide(it, ++ids) }
        return glide
    }
}

/**
 * The Glide of the board's latest step of Review, or null (PV105). [ply] is Review's, or the latest
 * outside it: never the Ply an Unseen Move's hold draws, which is no step. Other [moves] (a Move
 * played, a Takeback, another Game or Puzzle) start afresh, so only Review glides.
 */
@Composable
fun rememberGlide(moves: List<Move>, positions: List<Position>, ply: Int): Glide? {
    val steps = remember(moves) { ReviewSteps() }
    // Read here, not left to the animation: with animations off, its first frame would still draw the old square.
    val animated = rememberCoroutineScope().coroutineContext[MotionDurationScale]?.scaleFactor != 0f
    return steps.at(ply, SystemClock.uptimeMillis(), animated, moves, positions)
}
