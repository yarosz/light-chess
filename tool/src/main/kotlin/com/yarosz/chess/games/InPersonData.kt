package com.yarosz.chess.games

import com.yarosz.chess.SaveFile
import com.yarosz.chess.rules.FenException
import com.yarosz.chess.rules.Game
import com.yarosz.chess.rules.Position
import java.io.File
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * `in-person.json`, the In-person Games' own save file (PV98; D6: one file per mode): the Game in
 * progress and the finished ones, each as PGN ([Pgn]), and the board's [facing] and Fixed's [flipped]
 * (PV99). [GameData]'s invariants hold here too: [current] is never over, and [finished] is newest
 * first and at most [FINISHED_CAP] long. A later schema only adds fields.
 */
@Serializable
data class InPersonData(
    val schemaVersion: Int = SCHEMA_VERSION,
    val current: SavedGame? = null,
    val finished: List<SavedGame> = emptyList(),
    /** The new-game page's choice, remembered (PV99). */
    val facing: Facing = Facing.PASS,
    /** Fixed's Flip board: Black at the bottom. Not [GameData.flipped], which is the computer's (D10). */
    val flipped: Boolean = false,
) {
    /** [inPerson] saved: in progress it is [current], with a FEN checkpoint; over, it goes to the front of [finished]. */
    fun save(inPerson: InPersonGame): InPersonData =
        if (inPerson.game.isOver) copy(current = null, finished = (listOf(SavedGame(Pgn.write(inPerson))) + finished).take(FINISHED_CAP))
        else copy(current = SavedGame(Pgn.write(inPerson), inPerson.game.position.fen))

    /** A new Game in place of [current], which goes to [finished] unfinished, Result "*" (LD4). */
    fun startNew(inPerson: InPersonGame): InPersonData {
        val archived = current?.let { copy(current = null, finished = (listOf(SavedGame(it.pgn)) + finished).take(FINISHED_CAP)) } ?: this
        return archived.save(inPerson)
    }

    /** The Game in progress as saved, else from its FEN checkpoint; null when there is none or neither reads. */
    fun resume(): InPersonGame? {
        val saved = current ?: return null
        runCatching { Pgn.readInPerson(saved.pgn) }.getOrNull()?.takeIf { !it.game.isOver }?.let { return it }
        val position = try {
            Position.fromFen(saved.fen ?: return null)
        } catch (e: FenException) {
            return null
        }
        return InPersonGame(Game.of(position)).takeIf { !it.game.isOver }
    }

    /** [inPerson], over, is the newest of [finished], with no Game in progress since. */
    fun endedLast(inPerson: InPersonGame): Boolean = current == null && finished.firstOrNull()?.pgn == Pgn.write(inPerson)

    /** A Takeback at the Result (PV100, as X1): [inPerson] comes off [finished] and [back] is in progress again, in one save. */
    fun reopen(inPerson: InPersonGame, back: InPersonGame): InPersonData {
        require(endedLast(inPerson)) { "only the Game that ended last can be reopened" }
        require(!back.game.isOver) { "a Takeback is in play" }
        return copy(finished = finished.drop(1)).save(back)
    }

    /** The finished Games that read, newest first. */
    fun history(): List<InPersonGame> = finished.mapNotNull { runCatching { Pgn.readInPerson(it.pgn) }.getOrNull() }

    fun encode(): String = json.encodeToString(serializer(), this)

    companion object {
        const val SCHEMA_VERSION = 1
        const val FINISHED_CAP = GameData.FINISHED_CAP

        private val json = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
            encodeDefaults = true
        }

        /** Leniently: unknown fields, an unknown Facing and a newer schemaVersion are fine. Null when it doesn't parse. */
        fun decode(text: String): InPersonData? = runCatching { json.decodeFromString(serializer(), text) }.getOrNull()
    }
}

/** `in-person.json` in [dir], saved through [SaveFile] as `games.json` is. */
class InPersonStore(dir: File, rename: (File, File) -> Boolean = File::renameTo) {
    private val file = SaveFile(dir, FILE, InPersonData::encode, InPersonData::decode, rename)

    fun load(): InPersonData? = file.load()

    fun save(data: InPersonData) = file.save(data)

    companion object {
        const val FILE = "in-person.json"
    }
}
