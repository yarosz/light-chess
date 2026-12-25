package com.yarosz.chess.games

import com.yarosz.chess.rules.Side

/**
 * How an In-person Game faces the players (PV99): [PASS], the phone handed over (the default); [ACROSS],
 * the phone slid across the table unturned, so the screen turns instead.
 */
enum class Facing { PASS, ACROSS }

/**
 * How the In-person screens are drawn: [bottom]'s first rank at the bottom of the board, and, when
 * [turned], the whole screen turned 180 degrees, Light's bars included, for the player across the table.
 */
data class FacingView(val bottom: Side, val turned: Boolean = false)

/**
 * The one place a Facing becomes a drawing (PV99). [toMove] is the Side to move in the latest Position,
 * so Review never turns anything; once the Game is [over], ACROSS is upright. White's end of the board
 * stays at the phone's physical bottom throughout ACROSS, so no square moves on the glass.
 */
fun Facing.view(toMove: Side, over: Boolean): FacingView = when (this) {
    Facing.PASS -> FacingView(toMove)
    Facing.ACROSS -> if (over) FacingView(Side.WHITE) else FacingView(toMove, turned = toMove == Side.BLACK)
}
