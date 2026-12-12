package com.yarosz.chess.games

import com.yarosz.chess.rules.DrawAcceptance
import com.yarosz.chess.rules.DrawOffer
import com.yarosz.chess.rules.Game
import com.yarosz.chess.rules.Move
import com.yarosz.chess.rules.Resignation
import com.yarosz.chess.rules.Side

/**
 * What an In-person Game's board shows and saves (PV98-PV100). [data] is `in-person.json`; [game] is
 * the Game on screen, in progress or the last finished one, or null when none was ever played.
 */
data class InPersonState(
    val data: InPersonData = InPersonData(),
    val game: InPersonGame? = null,
    val confirming: Confirm? = null,
) {
    val over: Boolean get() = game?.game?.isOver == true

    /** How the board is drawn now (PV99), from the latest Position whatever Review shows. */
    val view: FacingView get() = data.facing.view(game?.game?.position?.sideToMove ?: Side.WHITE, data.flipped)

    /** A Takeback is possible: a Move while the Game goes on, or the Move that ended the Game that ended last (PV100). */
    val canTakeBack: Boolean
        get() {
            val game = game ?: return false
            return game.canTakeBack && (!over || data.endedLast(game))
        }

    /** Agree to a draw and Resign: while the Game goes on. */
    val inPlay: Boolean get() = game != null && !over
}

/** The In-person Game's rules over an [InPersonState]. Pure; a call that isn't allowed returns the state unchanged. */
object InPersonFlow {

    fun open(saved: InPersonData?): InPersonState {
        val data = saved ?: InPersonData()
        val game = data.resume() ?: data.finished.firstOrNull()?.let { runCatching { Pgn.readInPerson(it.pgn) }.getOrNull() }
        return InPersonState(data, game)
    }

    /** A new Game, White first, with [facing] remembered; a Game in progress is filed unfinished with one tap (LD4). */
    fun start(state: InPersonState, facing: Facing, date: String): InPersonState {
        val game = InPersonGame(Game.of(), date = date)
        return InPersonState(state.data.copy(facing = facing).startNew(game), game)
    }

    /** A legal [move] for whichever Side is to move. */
    fun play(state: InPersonState, move: Move): InPersonState {
        val game = state.game ?: return state
        if (!state.inPlay || move !in game.game.position.legalMoves) return state
        return saved(state, game.copy(game = game.game + move))
    }

    /** One Move back, with no asking (PV100); at a Result the Game comes off History and is in play again. */
    fun takeback(state: InPersonState): InPersonState {
        val game = state.game ?: return state
        if (!state.canTakeBack) return state
        val back = game.takeback()
        val data = if (state.over) state.data.reopen(game, back) else state.data.save(back)
        return state.copy(data = data, game = back, confirming = null)
    }

    /** Agree to a draw: one tap ends the Game, the Side to move offering and the other accepting (PV100). */
    fun agreeDraw(state: InPersonState): InPersonState {
        val game = state.game ?: return state
        if (!state.inPlay) return state
        val toMove = game.game.position.sideToMove
        return saved(state, game.copy(game = game.game + DrawOffer(toMove) + DrawAcceptance(toMove.opponent)))
    }

    /** Resign for the Side to move: the first tap asks for the second (B5, PV100). */
    fun resign(state: InPersonState): InPersonState {
        val game = state.game ?: return state
        if (!state.inPlay) return state
        if (state.confirming != Confirm.RESIGN) return state.copy(confirming = Confirm.RESIGN)
        return saved(state, game.copy(game = game.game + Resignation(game.game.position.sideToMove)))
    }

    fun cancelConfirm(state: InPersonState): InPersonState = if (state.confirming == null) state else state.copy(confirming = null)

    /** The Menu's Pass or Fixed (PV99). Going to Fixed keeps the board where it is drawn now. */
    fun setFacing(state: InPersonState, facing: Facing): InPersonState {
        if (facing == state.data.facing) return state
        val flipped = if (facing == Facing.FIXED) state.view.let { (it.bottom == Side.BLACK) != it.turned } else state.data.flipped
        return state.copy(data = state.data.copy(facing = facing, flipped = flipped), confirming = null)
    }

    /** Fixed's Flip board; Pass has none. */
    fun flip(state: InPersonState): InPersonState =
        if (state.data.facing != Facing.FIXED) state else state.copy(data = state.data.copy(flipped = !state.data.flipped))

    private fun saved(state: InPersonState, game: InPersonGame): InPersonState =
        state.copy(data = state.data.save(game), game = game, confirming = null)
}
