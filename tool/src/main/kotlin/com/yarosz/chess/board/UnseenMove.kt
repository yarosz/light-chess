package com.yarosz.chess.board

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.platform.LocalWindowInfo
import com.yarosz.chess.rules.Game
import com.yarosz.chess.rules.Move
import com.yarosz.chess.rules.Side
import kotlinx.coroutines.delay
import kotlin.coroutines.coroutineContext

/**
 * The opponent's Move this phone has not shown moving, played on the board (PV103): Ply [ply]'s
 * [move]. While [holding], the board draws the Position before it for [HOLD_MS], then the Move slides
 * in; a Move that arrives while the board is watched slides at once, with no hold.
 */
data class UnseenMove(val ply: Int, val move: Move, val holding: Boolean, val id: Int) {
    /** What the board slides while the Move is not holding. */
    val motion: Motion? get() = if (holding) null else Motion(move, id)

    /** The Ply the board draws: the one before [ply] while holding. */
    val drawnPly: Int get() = if (holding) ply - 1 else ply

    companion object {
        const val HOLD_MS = 500L

        /**
         * [game]'s last Move, when the opponent of [mine] played it and this phone has shown that
         * Game only up to Ply [shown]. With no [shown] (a Game this build hasn't drawn yet, as after
         * the update that brought this), the Move replays only while its Game has [unseen] news.
         */
        fun missed(game: Game, mine: Side, shown: Int?, unseen: Boolean): Move? {
            val ply = game.ply
            val move = game.moves.lastOrNull() ?: return null
            if (game.positions[ply - 1].sideToMove == mine) return null
            val missed = if (shown == null) unseen else shown < ply
            return move.takeIf { missed }
        }
    }
}

/**
 * Plays [unseenMove]'s hold, then its slide, and calls [slide] and [land] as each ends. The hold counts
 * from when the window has focus, so a return to Chess doesn't spend it while the window comes in. With
 * the phone's animations off (an animator duration scale of 0), there is no hold and no slide: it lands
 * at once.
 */
@Composable
fun UnseenMoveClock(unseenMove: UnseenMove?, slide: () -> Unit, land: () -> Unit) {
    val slides by rememberUpdatedState(slide)
    val lands by rememberUpdatedState(land)
    val focused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(unseenMove, focused) {
        val now = unseenMove ?: return@LaunchedEffect
        if (!focused) return@LaunchedEffect
        val scale = coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
        if (scale == 0f) return@LaunchedEffect lands()
        if (now.holding) {
            delay(UnseenMove.HOLD_MS)
            slides()
        } else {
            delay((Motion.MS * scale).toLong())
            lands()
        }
    }
}
