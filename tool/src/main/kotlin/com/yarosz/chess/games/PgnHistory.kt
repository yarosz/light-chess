package com.yarosz.chess.games

import com.yarosz.chess.SaveFile
import com.yarosz.chess.relay.WireSide
import com.yarosz.chess.rules.Result
import com.yarosz.chess.rules.Side
import com.yarosz.chess.rules.sha256Hex
import java.io.File
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * A finished Game kept as PGN in History (PV97): against the computer ([COMPUTER]) or in person ([IN_PERSON], PV98).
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
    /**
     * The Game, read from its PGN; only opening it needs this. An In-person Game's Review opens with
     * White at the bottom (PV100).
     */
    fun record(): GameRecord =
        if (kind == IN_PERSON) Pgn.readInPerson(pgn).let { GameRecord(it.game, Side.WHITE, takebacks = it.takebacks, date = it.date) }
        else Pgn.read(pgn)

    companion object {
        const val COMPUTER = "computer"
        const val IN_PERSON = "inPerson"

        /** [saved] as History keeps it, or null if its PGN doesn't read (left out, as before). */
        fun of(saved: SavedGame, kind: String = COMPUTER): PgnRecord? {
            val inPerson = kind == IN_PERSON
            val record = runCatching { if (inPerson) Pgn.readInPerson(saved.pgn).let { GameRecord(it.game, Side.WHITE, date = it.date) } else Pgn.read(saved.pgn) }.getOrNull() ?: return null
            val result = record.game.result
            return PgnRecord(
                kind = kind,
                id = sha256Hex(saved.pgn),
                date = record.date,
                side = record.userSide.takeUnless { inPerson },
                winner = (result as? Result.Win)?.winner,
                unfinished = result == null,
                level = record.level,
                pgn = saved.pgn,
            )
        }
    }
}

/** A History file of [PgnRecord]s, newest first: `history-computer.json` and `history-in-person.json`. */
@Serializable
data class PgnHistoryData(
    val schemaVersion: Int = SCHEMA_VERSION,
    val games: List<PgnRecord> = emptyList(),
) {
    val ids: Set<String> by lazy { games.mapTo(HashSet()) { it.id } }

    /** [records], newest first, ahead of these (one already here is skipped); all kept (PV97). */
    fun with(records: List<PgnRecord>): PgnHistoryData {
        val added = records.filter { it.id !in ids }
        if (added.isEmpty()) return this
        return copy(games = added + games)
    }

    fun encode(): String = json.encodeToString(serializer(), this)

    companion object {
        const val SCHEMA_VERSION = 1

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

    /** As [com.yarosz.chess.correspondence.HistoryStore.load]: empty when there is none, null when one is there but doesn't read. */
    fun load(): PgnHistoryData? = file.load() ?: PgnHistoryData().takeUnless { file.exists() }

    fun save(data: PgnHistoryData) = file.save(data)

    companion object {
        const val COMPUTER_FILE = "history-computer.json"
        const val IN_PERSON_FILE = "history-in-person.json"
    }
}

/**
 * One PGN source's History file (PV97), for its owner: the computer's Games and the In-person Games.
 * Every finished Game but the newest moves there (a Takeback at the Result can reopen the newest: X1,
 * PV100), History's file first, so a stop in between leaves a Game in both, which the next move
 * resolves. A Game whose PGN doesn't read has no record and stays where it is. A History file that
 * is there but doesn't read is kept as it is, and nothing moves until it reads.
 */
class PgnHistory(dir: File, name: String, private val kind: String) {
    private val store = PgnHistoryStore(dir, name)

    /** The file as read; null while it is there but doesn't read. */
    @Volatile
    private var known: PgnHistoryData? = PgnHistoryData()

    /** Reads the file; the owner calls it once, off the main thread, before the first [rows]. */
    fun load() {
        known = store.load()
    }

    /** History's rows: [finished]'s that read and are not moved yet, then the moved ones, newest first. */
    fun rows(finished: List<SavedGame>): List<PgnRecord> {
        val moved = known ?: PgnHistoryData()
        return finished.mapNotNull { PgnRecord.of(it, kind) }.filter { it.id !in moved.ids } + moved.games
    }

    /**
     * [finished] without the Games this file holds, but the newest, which a Takeback can reopen. The
     * owner applies it on every write of its state, inside the state's atomic update, so a write built
     * from a state read before a move can't put a moved Game back (PV97).
     */
    fun unmoved(finished: List<SavedGame>): List<SavedGame> {
        val moved = known ?: return finished
        if (finished.size < 2 || moved.games.isEmpty()) return finished
        val rest = finished.drop(1).filterNot { sha256Hex(it.pgn) in moved.ids }
        return if (rest.size == finished.size - 1) finished else finished.take(1) + rest
    }

    /** Writes every finished Game but the newest to the file; returns the ones its source can now drop. Throws IOException when the write fails. */
    fun move(finished: List<SavedGame>): Set<SavedGame> {
        val leaving = finished.drop(1).mapNotNull { saved -> PgnRecord.of(saved, kind)?.let { saved to it } }
        if (leaving.isEmpty()) return emptySet()
        val before = known ?: store.load() ?: return emptySet()
        known = before
        val next = before.with(leaving.map { it.second })
        if (next != before) store.save(next)
        known = next
        return leaving.mapTo(HashSet()) { it.first }
    }
}
