package com.yarosz.chess.games

import com.yarosz.chess.rules.Side

/**
 * How an In-person Game's board faces the players (PV99): [PASS], the phone handed over (the default);
 * [ACROSS], the phone on the table between them; [FIXED], the board stays where Flip board puts it.
 */
enum class Facing { PASS, ACROSS, FIXED }

/**
 * How the board is drawn: [bottom]'s first rank at the bottom, and the whole drawing, pieces included,
 * turned 180 degrees when [turned], for the player across the table.
 */
data class FacingView(val bottom: Side, val turned: Boolean = false)

/**
 * The one place a Facing becomes a drawing (PV99). [toMove] is the Side to move in the latest Position,
 * so Review keeps the board where the Game is. [flipped] is Fixed's Flip board.
 */
fun Facing.view(toMove: Side, flipped: Boolean): FacingView = when (this) {
    Facing.PASS -> FacingView(toMove)
    Facing.ACROSS -> FacingView(Side.WHITE, turned = toMove == Side.BLACK)
    Facing.FIXED -> FacingView(if (flipped) Side.BLACK else Side.WHITE)
}
