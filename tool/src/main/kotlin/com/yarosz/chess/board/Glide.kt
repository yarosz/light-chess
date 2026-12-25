package com.yarosz.chess.board

import android.os.SystemClock
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.Easing
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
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
 * What one board slides (PV105): the owner's played [Motion] or a step of Review's [Glide]. The only
 * place that chooses between them, so a Motion the board has moved on from never plays again. An
 * Unseen Move is not here: [UnseenMoves] has it (PV103).
 *
 * Immutable: [next] is what the board draws from now, and only a frame that is drawn keeps it.
 */
data class BoardSlides(
    val slide: Slide? = null,
    private val moves: List<Move>? = null,
    private val start: Position? = null,
    private val ply: Int = 0,
    private val steppedAt: Long? = null,
    /** The last Motion the board moved on from, by a step or by other Moves: its owner may still hold it. */
    private val spent: Motion? = null,
    private val glides: Int = 0,
) {
    /**
     * The board shows [ply] of [moves] at [nowMs]: Review's Ply, or the latest outside it, never the
     * one an Unseen Move's hold draws. [played] is its owner's Motion. Another Ply of the same Moves is a step of
     * Review; it lands at once within a glide of the last step, or when not [animated]. Other Moves (one
     * played, a Takeback, another Game or Puzzle) are no step.
     */
    fun next(moves: List<Move>, positions: List<Position>, ply: Int, played: Motion?, nowMs: Long, animated: Boolean): BoardSlides {
        val start = positions.first()
        val sameMoves = moves == this.moves && start == this.start
        if (sameMoves && ply != this.ply) {
            val quick = steppedAt != null && nowMs - steppedAt < Glide.MS
            val travels = if (quick || !animated) emptyList() else glides(moves, positions, this.ply, ply)
            val glide = if (travels.isEmpty()) null else Glide(travels, glides + 1)
            return copy(slide = glide, ply = ply, steppedAt = nowMs, spent = played ?: spent, glides = glides + 1)
        }
        val spent = if (sameMoves) spent else slide as? Motion ?: spent
        val fresh = played?.takeIf { it != spent && ply == moves.size && it.isOn(moves) }
        return copy(
            slide = fresh ?: slide?.takeIf { sameMoves && it is Glide },
            moves = moves, start = start, ply = ply,
            steppedAt = steppedAt.takeIf { sameMoves }, spent = spent,
        )
    }
}

/** Whether [moves] have come as far as this Motion: its Move is their last, or the one it takes back is gone. */
private fun Motion.isOn(moves: List<Move>): Boolean {
    val last = moves.lastOrNull()
    return if (takesBack) last?.from != move.to || last.to != move.from else last == move
}

/** What this board slides now, by [BoardSlides.next]. */
@Composable
fun rememberSlide(moves: List<Move>, positions: List<Position>, ply: Int, played: Motion?): Slide? {
    val drawn = remember { arrayOf(BoardSlides()) }
    // Read here, not left to the animation: with animations off, its first frame would still draw the old square.
    val animated = rememberCoroutineScope().coroutineContext[MotionDurationScale]?.scaleFactor != 0f
    val next = drawn[0].next(moves, positions, ply, played, SystemClock.uptimeMillis(), animated)
    SideEffect { drawn[0] = next }
    return next.slide
}
