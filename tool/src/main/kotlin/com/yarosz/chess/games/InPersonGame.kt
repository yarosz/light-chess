package com.yarosz.chess.games

import com.yarosz.chess.rules.Game
import com.yarosz.chess.rules.Move

/**
 * An In-person Game (PV98): two people, one phone. Only the [game], how many Takebacks were taken and
 * the [date] (PGN's form) are recorded. There is no user Side, Level, seed or eval, because neither
 * player is the phone's.
 */
data class InPersonGame(
    val game: Game,
    val takebacks: Int = 0,
    val date: String = GameRecord.UNKNOWN_DATE,
) {
    init {
        require(takebacks >= 0) { "takebacks can't be negative" }
        require(DATE.matches(date)) { "date must be YYYY.MM.DD with ? for unknown digits, got $date" }
    }

    /**
     * The index in [Game.events] of the last Move, or null when there is none or when a resignation
     * or an agreed draw ended the Game (PV100: only a Result a Move made can be taken back, as X1).
     */
    private val takebackIndex: Int?
        get() {
            val index = game.events.indexOfLast { it is Move }
            if (index < 0) return null
            return index.takeIf { !game.isOver || index == game.events.lastIndex }
        }

    val canTakeBack: Boolean get() = takebackIndex != null

    /** The last Move taken back, whichever Side played it (PV100), and counted. Throws when [canTakeBack] is false. */
    fun takeback(): InPersonGame {
        val index = checkNotNull(takebackIndex) { "no Move to take back" }
        return copy(game = Game.of(game.start, game.events.subList(0, index)), takebacks = takebacks + 1)
    }

    private companion object {
        val DATE = Regex("""[0-9?]{4}\.[0-9?]{2}\.[0-9?]{2}""")
    }
}
