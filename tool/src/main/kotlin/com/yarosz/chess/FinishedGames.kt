package com.yarosz.chess

import com.yarosz.chess.correspondence.CorrespondenceGame
import com.yarosz.chess.correspondence.LogCodes
import com.yarosz.chess.correspondence.Stage
import com.yarosz.chess.games.GameRecord
import com.yarosz.chess.games.InPersonGame
import com.yarosz.chess.rules.Side
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** One row of the Games page (W5), the record its Review opens, and a finished v2 online Game's Log code (PV39). */
data class FinishedRow(val text: String, val record: GameRecord, val logCode: String? = null, val inPerson: Boolean = false)

/**
 * The Games page's list (W5): the finished Games against the computer (`games.json`, newest first),
 * the finished In-person Games (`in-person.json`, PV100) and the finished Correspondence Games
 * (`correspondence.json`), merged newest first. Each kind keeps its own cap of 50 in its own file. A
 * Correspondence Game's row has its Opponent Label where the Level goes: "2026.09.28 · ABCD · Won";
 * an In-person Game's has "In person": "2026.12.12 · In person · White won".
 *
 * Games against the computer and In-person Games have only a date, so the merge goes by date, and on
 * the same date the Games against the computer come first, then the In-person Games (their files
 * have no finer time). An In-person Game's Review opens with White at the bottom.
 */
object FinishedGames {
    fun merge(
        computer: List<GameRecord>,
        friends: List<CorrespondenceGame>,
        zone: ZoneId = ZoneId.systemDefault(),
        codes: LogCodes? = null,
        inPerson: List<InPersonGame> = emptyList(),
    ): List<FinishedRow> {
        val mine = computer.map { FinishedRow(UiCopy.gamesRow(it.date, it.level, it.game.result, it.userSide), it) }
        val across = inPerson.map {
            FinishedRow(UiCopy.inPersonGamesRow(it.date, it.game.result), GameRecord(it.game, Side.WHITE, takebacks = it.takebacks, date = it.date), inPerson = true)
        }
        val theirs = friends.filter { it.stage == Stage.OVER && it.log != null }
            .sortedByDescending { it.closedAt ?: 0 }
            .map { game ->
                val date = DATE.format(Instant.ofEpochMilli(game.closedAt ?: game.serverTime).atZone(zone))
                val record = GameRecord(checkNotNull(game.log).game, game.seat.side, date = date)
                FinishedRow(UiCopy.friendGamesRow(date, game.label, record.game.result, game.seat.side), record, codes?.of(game))
            }
        return byDate(byDate(mine, across), theirs)
    }

    /** Two lists, each newest first, merged newest first; on the same date [first]'s rows come first. */
    private fun byDate(first: List<FinishedRow>, second: List<FinishedRow>): List<FinishedRow> {
        val rows = ArrayList<FinishedRow>(first.size + second.size)
        var i = 0
        var j = 0
        while (i < first.size || j < second.size) {
            val takeFirst = j >= second.size || (i < first.size && first[i].record.date >= second[j].record.date)
            rows += if (takeFirst) first[i++] else second[j++]
        }
        return rows
    }

    private val DATE = DateTimeFormatter.ofPattern("yyyy.MM.dd")
}
