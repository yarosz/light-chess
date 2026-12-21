package com.yarosz.chess.games

import com.yarosz.chess.rules.Side

/**
 * How an In-person Game's board faces the players (PV99): [PASS], the phone handed over (the default);
 * [ACROSS], the phone on the table between them, never turned; [FIXED], the board stays where Flip board puts it.
 */
enum class Facing { PASS, ACROSS, FIXED }

/**
 * How the board is drawn: [bottom]'s first rank at the bottom, and, when [upsideDown], every piece turned
 * 180 degrees on its square, to face the player across the table.
 */
data class FacingView(val bottom: Side, val upsideDown: Boolean = false)

/**
 * The one place a Facing becomes a drawing (PV99). [toMove] is the Side to move in the latest Position,
 * so Review keeps the board and its pieces as the Game has them. [flipped] is Fixed's Flip board.
 */
fun Facing.view(toMove: Side, flipped: Boolean): FacingView = when (this) {
    Facing.PASS -> FacingView(toMove)
    Facing.ACROSS -> FacingView(Side.WHITE, upsideDown = toMove == Side.BLACK)
    Facing.FIXED -> FacingView(if (flipped) Side.BLACK else Side.WHITE)
}
