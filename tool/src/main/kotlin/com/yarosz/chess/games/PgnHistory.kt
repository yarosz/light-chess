package com.yarosz.chess.games

import com.yarosz.chess.SaveFile
import com.yarosz.chess.relay.WireSide
import com.yarosz.chess.rules.Result
import com.yarosz.chess.rules.Side
import com.yarosz.chess.rules.sha256Hex
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * A finished Game kept as PGN in History (PV97): against the computer now, in person with item 19.
 * The row's fields are stored beside the PGN, so History lists it without reading the PGN; only
 * opening the Game does. [id] is the PGN's SHA-256, which tells a Game moved here from the copy
 * still in its source file after a stop between the two saves.
 *
 * [side] is the user's (null when both sides are at the phone). [winner] is null for a draw, or for a
 * Game left [unfinished] by F7's "Play from here".
 */
@Serializable
data class PgnRecord(
    val kind: String = COMPUTER,
    val id: String,
    val date: String,
    @Serializable(with = WireSide::class) val side: Side? = null,
    @Serializable(with = WireSide::class) val winner: Side? = null,
    val unfinished: Boolean = false,
    val level: Int? = null,
    val pgn: String,
) {
    /** The Game, read from its PGN; only opening it needs this. */
    fun record(): GameRecord = Pgn.read(pgn)

    companion object {
        const val COMPUTER = "computer"

        /** [saved] as History keeps it, or null if its PGN doesn't read (left out, as before). */
        fun of(saved: SavedGame, kind: String = COMPUTER): PgnRecord? {
            val record = runCatching { Pgn.read(saved.pgn) }.getOrNull() ?: return null
            val result = record.game.result
            return PgnRecord(
                kind = kind,
                id = sha256Hex(saved.pgn),
                date = record.date,
                side = record.userSide,
                winner = (result as? Result.Win)?.winner,
                unfinished = result == null,
                level = record.level,
                pgn = saved.pgn,
            )
        }
    }
}

/** A History file of [PgnRecord]s, newest first: `history-computer.json`, and item 19's in person. */
@Serializable
data class PgnHistoryData(
    val schemaVersion: Int = SCHEMA_VERSION,
    val games: List<PgnRecord> = emptyList(),
) {
    val ids: Set<String> by lazy { games.mapTo(HashSet()) { it.id } }

    /** [records], newest first, ahead of these (one already here is skipped), at most [CAP]. */
    fun with(records: List<PgnRecord>): PgnHistoryData {
        val added = records.filter { it.id !in ids }
        if (added.isEmpty()) return this
        return copy(games = (added + games).take(CAP))
    }

    fun encode(): String = json.encodeToString(serializer(), this)

    companion object {
        const val SCHEMA_VERSION = 1

        /** B7's cap of 50 holds here too until the gate in PV96's follow-up passes. */
        const val CAP = GameData.FINISHED_CAP

        private val json = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
            encodeDefaults = true
        }

        fun decode(text: String): PgnHistoryData? = runCatching { json.decodeFromString(serializer(), text) }.getOrNull()
    }
}

/** [PgnHistoryData] in [dir] as [name], through [SaveFile]. */
class PgnHistoryStore(dir: File, name: String = COMPUTER_FILE) {
    private val file = SaveFile(dir.also { it.mkdirs() }, name, PgnHistoryData::encode, PgnHistoryData::decode)

    fun load(): PgnHistoryData? = file.load()

    fun save(data: PgnHistoryData) = file.save(data)

    companion object {
        const val COMPUTER_FILE = "history-computer.json"
    }
}
