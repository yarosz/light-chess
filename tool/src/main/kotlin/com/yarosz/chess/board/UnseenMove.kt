package com.yarosz.chess.board

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.platform.LocalWindowInfo
import com.yarosz.chess.rules.Move
import kotlinx.coroutines.delay
import kotlin.coroutines.coroutineContext

/**
 * The opponent's Move this phone has not shown moving, played on the board (PV103): Ply [ply]'s
 * [move]. While [holding], the board draws the Position before it for [HOLD_MS]; then the Move slides
 * in over [ms].
 */
data class UnseenMove(val ply: Int, val move: Move, val holding: Boolean, val id: Int, val ms: Int = Motion.MS) {
    /** What the board slides while the Move is not holding. */
    val motion: Motion? get() = if (holding) null else Motion(move, id, ms)

    /** The Ply the board draws: the one before [ply] while holding. */
    val drawnPly: Int get() = if (holding) ply - 1 else ply

    companion object {
        const val HOLD_MS = 500L
    }
}

/**
 * A board's latest Ply and its [move], whether the opponent played it and it is stored ([theirs]), and
 * which [game] it belongs to: a new Game has nothing of it drawn yet.
 */
data class LatestMove(val ply: Int, val move: Move?, val theirs: Boolean, val game: Long = 0)

/**
 * One board's Unseen Move (PV103), the only place it lives: none, holding, then sliding, then landed
 * (none again, its Ply drawn). It is derived from the board's latest Move, the Ply the board has drawn,
 * Review and whether the board is visible; the board draws only [now].
 *
 * A Ply counts as drawn (and [drew] is told) only when the board shows it at its latest Position: the
 * slide lands, the user cuts the hold or the slide on the visible board, Review ends on it, or there is
 * nothing to play. A board covered or paused mid-hold has drawn nothing, so the Move plays when it
 * shows again. Found when the board shows, a Move holds first; arriving on a watched board, it slides
 * at once, over [liveMs].
 */
class UnseenMoves(private val liveMs: Int = Motion.MS, private val drew: (Int) -> Unit = {}) {
    /** What the board plays now: null, or the Unseen Move holding or sliding. */
    var now by mutableStateOf<UnseenMove?>(null)
        private set

    private var drawn: Int? = null
    private var latest: LatestMove? = null
    private var reviewing = false
    private var visible = false
    private var ids = 0

    /**
     * The board came on screen with [latest], in Review or not. [known] is the Ply drawn kept beyond this
     * board's life; with none at all (a Game this build hasn't drawn), the Move plays only with [unseenNews].
     */
    fun show(latest: LatestMove, reviewing: Boolean, known: Int? = null, unseenNews: Boolean = false) {
        if (this.latest.let { it != null && it.game != latest.game }) drawn = 0
        drawn = listOfNotNull(drawn, known).maxOrNull() ?: (latest.ply - 1).takeIf { unseenNews && latest.theirs }
        visible = true
        now = null
        update(latest, reviewing, found = true)
    }

    /** The board is covered or paused: nothing plays, and nothing more counts as drawn. */
    fun hide() {
        visible = false
        now = null
    }

    /** The latest Move or Review changed. */
    fun moved(latest: LatestMove, reviewing: Boolean) = update(latest, reviewing, found = false)

    /** The hold is over: the Move slides in. */
    fun holdOver() {
        now = now?.takeIf { it.holding }?.copy(holding = false, ms = Motion.MS)
    }

    /** The slide has landed (or, with animations off, there was none). */
    fun landed() {
        val step = now ?: return
        now = null
        draw(step.ply)
    }

    /** The user touched the visible board: what plays lands. True if something did. */
    fun cut(): Boolean {
        val step = now ?: return false
        now = null
        draw(step.ply)
        return true
    }

    private fun update(latest: LatestMove, reviewing: Boolean, found: Boolean) {
        val ended = this.reviewing && !reviewing
        if (this.latest?.game.let { it != null && it != latest.game }) drawn = 0
        this.latest = latest
        this.reviewing = reviewing
        if (!visible) return
        // Review ending shows the latest Position where its Move landed.
        if (ended) draw(latest.ply)
        val move = latest.move
        val drawn = drawn ?: latest.ply
        if (reviewing || !latest.theirs || move == null || latest.ply <= drawn) {
            now = null
            if (!reviewing) draw(latest.ply)
            return
        }
        if (now?.ply == latest.ply) return
        now = UnseenMove(latest.ply, move, holding = found, id = ++ids, ms = if (found) Motion.MS else liveMs)
    }

    private fun draw(ply: Int) {
        if (drawn == ply) return
        drawn = ply
        drew(ply)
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
            delay((now.ms * scale).toLong())
            lands()
        }
    }
}
