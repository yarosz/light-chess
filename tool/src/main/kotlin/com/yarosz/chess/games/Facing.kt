package com.yarosz.chess.games

import com.yarosz.chess.rules.Side

/** How an In-person Game's board faces the players (PV99): it follows the Side to move, or stays. */
enum class Facing { PASS, FIXED }

/** Where Pass shows the Side to move (PV99, open with the owner): the phone handed over, or flat on the table. */
enum class PassLayout { HANDED_OVER, ON_TABLE }

/**
 * How the board is drawn: [bottom]'s first rank at the bottom, and the whole drawing, pieces included,
 * turned 180 degrees when [turned], for a player across the table.
 */
data class FacingView(val bottom: Side, val turned: Boolean = false)

/**
 * The one place a Facing becomes a drawing (PV99). [toMove] is the Side to move in the latest Position,
 * so Review keeps the board where the Game is. [flipped] is Fixed's Flip board.
 */
fun Facing.view(toMove: Side, flipped: Boolean, pass: PassLayout = PASS_LAYOUT): FacingView = when (this) {
    Facing.FIXED -> FacingView(if (flipped) Side.BLACK else Side.WHITE)
    Facing.PASS -> when (pass) {
        PassLayout.HANDED_OVER -> FacingView(toMove)
        PassLayout.ON_TABLE -> FacingView(Side.WHITE, turned = toMove == Side.BLACK)
    }
}

/** The owner's answer to PV99's open question: switch this one line. */
val PASS_LAYOUT = PassLayout.HANDED_OVER
