package com.yarosz.chess

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.yarosz.chess.board.CapturedRowState
import com.yarosz.chess.board.PieceSet
import com.yarosz.chess.board.StripLayout
import com.yarosz.chess.games.GameRecord
import com.yarosz.chess.games.GameState
import com.yarosz.chess.games.Phase
import com.yarosz.chess.rules.CapturedPieces
import com.yarosz.chess.rules.Game
import com.yarosz.chess.rules.Side

/** The game screen's strip buttons. The back arrow and the Menu mark are not among them (N3, N4). */
enum class GameButton(val label: String, val description: String) {
    HINT(UiCopy.HINT, UiCopy.GAME_HINT_DESCRIPTION),
    MOVE_NOW(UiCopy.MOVE_NOW, UiCopy.MOVE_NOW_DESCRIPTION),
    TAKEBACK(UiCopy.TAKEBACK, UiCopy.TAKEBACK_DESCRIPTION),
    NEXT(UiCopy.NEXT, UiCopy.NEW_GAME_DESCRIPTION),
    LATEST(UiCopy.LATEST, UiCopy.LATEST_DESCRIPTION),
}

/**
 * What the game screen's strip shows (contradiction 2: at most three buttons, by context), as pure
 * data so `StripFitTest` checks every case. DESIGN.md "The game screen" holds the table. Every board
 * strip has the back arrow at its left (N3); [menu] is whether the Menu mark sits at its right (N4).
 *
 * Every status but a Result reads on one line on the LP3 (R4.16): Takeback is in the Menu, and in
 * Review the strip holds Latest alone. At a Result the computer's own Move made, Takeback also sits
 * before Next on the action row (X1, the owner's ruling of 2026-10-03).
 */
data class GameStrip(
    val status: String,
    val buttons: List<GameButton>,
    /** The lines [status] may take: one, but a Result is a sentence and may use the strip's second (R4.13). */
    val statusLines: Int = 1,
    val menu: Boolean = true,
) {
    companion object {
        /** The strip for [state], with Review showing Ply [reviewPly] (null: the latest Position). */
        fun of(state: GameState, reviewPly: Int?): GameStrip {
            val record = state.record ?: return GameStrip(UiCopy.NEW_GAME, emptyList(), menu = false)
            val phase = state.phase
            if (reviewPly != null) return review(record, reviewPly, menu = false)
            return when (phase) {
                Phase.OVER -> result(record, resultButtons(state), menu = true)
                Phase.COMPUTER -> GameStrip(UiCopy.THINKING, listOf(GameButton.MOVE_NOW))
                else -> if (state.hintPending) {
                    GameStrip(UiCopy.FINDING_HINT, emptyList())
                } else {
                    GameStrip(UiCopy.YOUR_MOVE, listOf(GameButton.HINT))
                }
            }
        }

        /**
         * The strip of Games Review: a finished Game reviewed from the Games page, showing Ply [reviewPly] (null: its
         * end). The back arrow returns to the Games (N3); the Menu mark shows in Review too (N21), as
         * Games Review's Menu holds only Pieces, which acts on no Game.
         */
        fun gamesReview(record: GameRecord, reviewPly: Int?, inPerson: Boolean = false): GameStrip = when {
            reviewPly != null -> review(record, reviewPly, menu = true)
            // An In-person Game's Result names the Side, never "you" (PV100).
            inPerson -> GameStrip(UiCopy.inPersonResult(record.game.result), emptyList(), StripLayout.STATUS_MAX_LINES, menu = true)
            else -> result(record, emptyList(), menu = true)
        }

        /** The Result's action row: "Takeback · Next" when X1 allows a Takeback, else Next alone. */
        private fun resultButtons(state: GameState): List<GameButton> =
            if (state.canTakeBack) listOf(GameButton.TAKEBACK, GameButton.NEXT) else listOf(GameButton.NEXT)

        private fun result(record: GameRecord, buttons: List<GameButton>, menu: Boolean) =
            GameStrip(UiCopy.gameResult(record.game.result, record.userSide), buttons, StripLayout.STATUS_MAX_LINES, menu)

        /**
         * Review, on the game screen and in Games Review alike: the rest of the strip is back at the latest
         * Position. [menu]: the computer's board hides its mark in Review (N21), since its Menu's
         * actions (Takeback, Resign, Offer draw, ...) act on the live Game, not the Position shown.
         */
        private fun review(record: GameRecord, reviewPly: Int, menu: Boolean) =
            GameStrip(UiCopy.review(reviewPly, record.game.ply), listOf(GameButton.LATEST), menu = menu)
    }
}

/**
 * The captured-pieces row for a Game's board (P3): [game]'s Captured Pieces after [ply] Moves, the Ply
 * on screen, with [bottom] at the bottom of the board, drawn in [pieceSet]. Every board in a Game has
 * it (the game screen, a Correspondence Game and Games Review); a Puzzle's never does.
 */
fun capturedRow(game: Game, ply: Int, bottom: Side, pieceSet: PieceSet): CapturedRowState {
    val captured = CapturedPieces.of(game, ply)
    return CapturedRowState(captured, bottom, pieceSet, UiCopy.capturedPieces(captured, bottom))
}

/** [capturedRow], computed again only when the Game, the Ply shown, the bottom Side or the Piece Set changes. */
@Composable
fun rememberCapturedRow(game: Game, ply: Int, bottom: Side, pieceSet: PieceSet): CapturedRowState =
    remember(game, ply, bottom, pieceSet) { capturedRow(game, ply, bottom, pieceSet) }
