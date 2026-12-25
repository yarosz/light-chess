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
 * The Ply drawn is unknown until the board's first loaded state, which seeds it without playing:
 * from its owner's [known] Ply, else (a Game this build hasn't drawn) one short of the latest only
 * while its Unseen News is that Move itself ([moveUnseen]), else the latest. A new Game in the same board has drawn nothing (Ply 0).
 * It then counts as drawn (and the owner is told at once, through [drew]) only when the board shows
 * it at its latest Position: the slide lands, the user cuts the hold or the slide on the visible
 * board, Review ends on it, or there is nothing to play. A board covered or paused mid-hold has drawn
 * nothing, so the Move plays when it shows again. Found when the board shows, a Move holds first;
 * arriving on a watched board, it slides at once, over [liveMs].
 */
class UnseenMoves(
    private val liveMs: Int = Motion.MS,
    private val known: (game: Long) -> Int? = { null },
    private val moveUnseen: () -> Boolean = { false },
    private val drew: (game: Long, ply: Int) -> Unit = { _, _ -> },
) {
    /** What the board plays now: null, or the Unseen Move holding or sliding. */
    var now by mutableStateOf<UnseenMove?>(null)
        private set

    private var drawn: Int? = null

    /** Whether [drew] has heard [drawn]: a Ply seeded from the latest is told once the board draws it. */
    private var told = false
    private var latest: LatestMove? = null
    private var reviewing = false
    private var visible = false
    private var ids = 0

    /** The board came on screen, with its latest Move once its state has loaded (null before). */
    fun show(latest: LatestMove?, reviewing: Boolean) {
        visible = true
        now = null
        update(latest, reviewing, found = true)
    }

    /** The board is covered or paused: nothing plays, and nothing more counts as drawn. */
    fun hide() {
        visible = false
        now = null
    }

    /** The latest Move (null until loaded) or Review changed. */
    fun moved(latest: LatestMove?, reviewing: Boolean) = update(latest, reviewing, found = false)

    /** The hold of the Unseen Move [id] is over: it slides in. A late call for an earlier one does nothing. */
    fun holdOver(id: Int) {
        now = now?.takeIf { it.id == id && it.holding }?.copy(holding = false, ms = Motion.MS) ?: now
    }

    /** The Unseen Move [id] has landed (or, with animations off, there was no slide). A late call for an earlier one does nothing. */
    fun landed(id: Int) {
        val step = now?.takeIf { it.id == id } ?: return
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

    private fun update(next: LatestMove?, reviewing: Boolean, found: Boolean) {
        this.reviewing = reviewing
        if (next == null) {
            now = null
            return
        }
        val before = latest
        latest = next
        val holds = found || before == null
        if (before == null || before.game != next.game) {
            val owned = known(next.game)
            told = owned != null
            drawn = owned ?: when {
                before != null -> 0
                moveUnseen() && next.theirs -> next.ply - 1
                else -> next.ply
            }
            now = null
        }
        // A Move that arrives during Review counts as seen: Review ends on it where it landed.
        if (reviewing) {
            now = null
            draw(next.ply)
            return
        }
        if (!visible) return
        val move = next.move
        if (!next.theirs || move == null || next.ply <= checkNotNull(drawn)) {
            now = null
            draw(next.ply)
            return
        }
        if (now?.ply == next.ply) return
        now = UnseenMove(next.ply, move, holding = holds, id = ++ids, ms = if (holds) Motion.MS else liveMs)
    }

    private fun draw(ply: Int) {
        val game = latest?.game ?: return
        if (drawn == ply && told) return
        drawn = ply
        told = true
        drew(game, ply)
    }
}

/**
 * Plays [unseenMove]'s hold, then its slide, and calls [slide] and [land] as each ends. The hold counts
 * from when the window has focus, so a return to Chess doesn't spend it while the window comes in; a
 * slide lands on time, focus or not (the notification shade over the board). With
 * the phone's animations off (an animator duration scale of 0), there is no hold and no slide: it lands
 * at once.
 */
@Composable
fun UnseenMoveClock(unseenMove: UnseenMove?, slide: (id: Int) -> Unit, land: (id: Int) -> Unit) {
    val slides by rememberUpdatedState(slide)
    val lands by rememberUpdatedState(land)
    val focused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(unseenMove, focused) {
        val now = unseenMove ?: return@LaunchedEffect
        if (!focused && now.holding) return@LaunchedEffect
        val scale = coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
        if (scale == 0f) return@LaunchedEffect lands(now.id)
        if (now.holding) {
            delay(UnseenMove.HOLD_MS)
            slides(now.id)
        } else {
            delay((now.ms * scale).toLong())
            lands(now.id)
        }
    }
}
