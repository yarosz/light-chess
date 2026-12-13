package com.yarosz.chess

import com.yarosz.chess.correspondence.CorrespondenceGame
import com.yarosz.chess.correspondence.HistoryRecord
import com.yarosz.chess.correspondence.LogCodes
import com.yarosz.chess.correspondence.Stage
import com.yarosz.chess.games.GameRecord
import com.yarosz.chess.games.InPersonGame
import com.yarosz.chess.games.PgnRecord
import com.yarosz.chess.rules.Side
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * One row of the Games page (W5), the record its Review opens, and a finished v2 online Game's Log code
 * (PV39). The record is built when it is first read: a Game in History replays only when opened (PV97).
 */
class FinishedRow(val text: String, internal val date: String, code: () -> String? = { null }, val inPerson: Boolean = false, open: () -> GameRecord) {
    /** The Game's Log code (PV39), worked out on first use: History lists thousands of rows and opens one. */
    val logCode: String? by lazy(code)

    /**
     * The Game, read from its record on first use (PV97); null when it no longer reads (a record
     * written by a newer Chess, say): its row stays, and a tap on it opens nothing.
     */
    val record: GameRecord? by lazy { runCatching(open).getOrNull() }
}

/**
 * The Games page's list (W5): the finished Games against the computer ([PgnRecord]s from
 * `history-computer.json` and the newest in `games.json`, newest first, unread until opened), the
 * finished In-person Games (`in-person.json`, PV100) and the finished Correspondence Games, merged
 * newest first: the newer ones still in `correspondence.json`, and those moved to `history.json`
 * ([HistoryRecord], PV97), whose rows come from their stored fields with no replay. Each kind keeps
 * its own cap of 50 until the gate in PV96's follow-up passes. A Correspondence Game's row has its
 * Opponent Label where the Level goes: "2026.09.28 · ABCD · Won"; an In-person Game's has "In person":
 * "2026.12.12 · In person · White won".
 *
 * Games against the computer and In-person Games have only a date, so the merge goes by date, and on
 * the same date the Games against the computer come first, then the In-person Games (their files
 * have no finer time). An In-person Game's Review opens with White at the bottom.
 */
object FinishedGames {
    fun merge(
        computer: List<PgnRecord>,
        friends: List<CorrespondenceGame>,
        zone: ZoneId = ZoneId.systemDefault(),
        codes: LogCodes? = null,
        inPerson: List<InPersonGame> = emptyList(),
        moved: List<HistoryRecord> = emptyList(),
    ): List<FinishedRow> {
        // The page opens again and again on the same History: the last merge is kept while its inputs
        // are the same lists (History's big ones by identity, the few live Games by value).
        last?.let { m -> if (m.computer === computer && m.inPerson === inPerson && m.moved === moved && m.friends == friends && m.zone == zone && m.codes === codes) return m.rows }
        return build(computer, friends, zone, codes, inPerson, moved).also { last = Merged(computer, friends, zone, codes, inPerson, moved, it) }
    }

    private class Merged(
        val computer: List<PgnRecord>,
        val friends: List<CorrespondenceGame>,
        val zone: ZoneId,
        val codes: LogCodes?,
        val inPerson: List<InPersonGame>,
        val moved: List<HistoryRecord>,
        val rows: List<FinishedRow>,
    )

    @Volatile
    private var last: Merged? = null

    private fun build(
        computer: List<PgnRecord>,
        friends: List<CorrespondenceGame>,
        zone: ZoneId,
        codes: LogCodes?,
        inPerson: List<InPersonGame>,
        moved: List<HistoryRecord>,
    ): List<FinishedRow> {
        val mine = computer.map { r -> FinishedRow(UiCopy.gamesRow(r.date, r.level, r.winner, r.unfinished, checkNotNull(r.side)), r.date) { r.record() } }
        val across = inPerson.map {
            val record = GameRecord(it.game, Side.WHITE, takebacks = it.takebacks, date = it.date)
            FinishedRow(UiCopy.inPersonGamesRow(it.date, it.game.result), it.date, inPerson = true) { record }
        }
        val live = friends.filter { it.stage == Stage.OVER && it.log != null }
        val liveIds = live.mapTo(HashSet()) { it.gameId }
        val theirs = (
            live.map { game ->
                val date = day(game.closedAt ?: game.serverTime, zone)
                val record = GameRecord(checkNotNull(game.log).game, game.seat.side, date = date)
                (game.closedAt ?: 0) to FinishedRow(UiCopy.friendGamesRow(date, game.label, record.game.result, game.seat.side), date, { codes?.of(game) }) { record }
            } + moved.filter { it.id !in liveIds }.map { r ->
                val date = day(r.endedAt, zone)
                r.endedAt to FinishedRow(UiCopy.friendGamesRow(date, r.label, r.winner, r.side), date, { codes?.of(r) }) { GameRecord(r.game(), r.side, date = date) }
            }
            ).sortedByDescending { it.first }.map { it.second }
        return byDate(byDate(mine, across), theirs)
    }

    /** Two lists, each newest first, merged newest first; on the same date [first]'s rows come first. */
    private fun byDate(first: List<FinishedRow>, second: List<FinishedRow>): List<FinishedRow> {
        val rows = ArrayList<FinishedRow>(first.size + second.size)
        var i = 0
        var j = 0
        while (i < first.size || j < second.size) {
            val takeFirst = j >= second.size || (i < first.size && first[i].date >= second[j].date)
            rows += if (takeFirst) first[i++] else second[j++]
        }
        return rows
    }

    private fun day(millis: Long, zone: ZoneId): String = DATE.format(Instant.ofEpochMilli(millis).atZone(zone))

    private val DATE = DateTimeFormatter.ofPattern("yyyy.MM.dd")
}
