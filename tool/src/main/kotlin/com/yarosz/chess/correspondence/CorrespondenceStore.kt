package com.yarosz.chess.correspondence

import com.yarosz.chess.BackupCopy
import com.yarosz.chess.SaveFile
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * `correspondence.json`: every Correspondence Game this phone holds, seat secrets included. One file,
 * so that a pending entry and the Games it touches (a rematch offer and its new Game) are one atomic
 * save. The compatibility rule is PuzzleData's: a later schema only adds fields.
 */
@Serializable
data class CorrespondenceData(
    val schemaVersion: Int = SCHEMA_VERSION,
    val games: List<CorrespondenceGame> = emptyList(),
    /** The Relay's clock minus this phone's, at the last response: how the phone estimates the Relay's time. */
    val clockOffset: Long = 0,
    /** Seats being taken, sent again until the Relay answers (W9). */
    val seats: List<PendingSeat> = emptyList(),
    /** Find an opponent's Ticket, at most one. */
    val ticket: OpenTicket? = null,
    /** The one-time notice that online Games are public was shown when Play online first opened (PV1). */
    val noticeShown: Boolean = false,
) {
    fun game(gameId: String): CorrespondenceGame? = games.firstOrNull { it.gameId == gameId }

    /** [game] in place of the Game with its id, or added at the end. */
    fun with(game: CorrespondenceGame): CorrespondenceData {
        val i = games.indexOfFirst { it.gameId == game.gameId }
        val next = if (i < 0) games + game else games.toMutableList().also { it[i] = game }
        return copy(games = pruned(next))
    }

    fun without(gameId: String): CorrespondenceData = copy(games = games.filterNot { it.gameId == gameId })

    fun withSeat(seat: PendingSeat): CorrespondenceData = copy(seats = seats.filterNot { it.secret == seat.secret } + seat)

    fun withoutSeat(seat: PendingSeat): CorrespondenceData = copy(seats = seats.filterNot { it.secret == seat.secret })

    /**
     * What the Backup copy keeps (PV51, PV53): the Games with their Seats, the Seats being taken, the
     * Ticket and the notice. Built from the fields named here, so a field added to this class stays out
     * of every backup until it is named, and `BackupCopyTest` fails until a new field is put in
     * [BACKED_UP] or [LEFT_OUT]. The clock offset is this phone's own estimate and is left out.
     */
    fun forBackup(): CorrespondenceData = CorrespondenceData(games = games, seats = seats, ticket = ticket, noticeShown = noticeShown)

    /**
     * This phone's data with a Backup copy's (a restored phone, or one that played before the copy
     * came back): the Games of both, and where both have a Game the one with more entries (this
     * phone's on a tie). A copy's Ticket comes back only on a phone with none and no Game; a Seat being
     * taken comes back unless a Game already holds its secret. The clock offset stays this phone's.
     */
    fun mergedWith(saved: CorrespondenceData): CorrespondenceData {
        var merged = games
        for (theirs in saved.games) {
            val i = merged.indexOfFirst { it.gameId == theirs.gameId }
            merged = when {
                i < 0 -> merged + theirs
                theirs.entries.size > merged[i].entries.size -> merged.toMutableList().also { it[i] = theirs }
                else -> merged
            }
        }
        merged = pruned(merged)
        val held = merged.map { it.seat.secret }.toSet()
        return copy(
            schemaVersion = maxOf(schemaVersion, saved.schemaVersion),
            games = merged,
            seats = (seats + saved.seats).distinctBy { it.secret }.filterNot { it.secret in held },
            ticket = ticket ?: saved.ticket.takeIf { games.isEmpty() && seats.isEmpty() },
            noticeShown = noticeShown || saved.noticeShown,
        )
    }

    fun encode(): String = json.encodeToString(serializer(), this)

    companion object {
        const val SCHEMA_VERSION = 1

        /** The fields [forBackup] keeps, by their names in the file. */
        val BACKED_UP = setOf("schemaVersion", "games", "seats", "ticket", "noticeShown")

        /** The fields it leaves out. Every field of the class is in one of the two sets. */
        val LEFT_OUT = setOf("clockOffset")

        /** Finished Games kept, newest first by when they closed; the Games being played are never dropped. */
        const val OVER_CAP = 50

        private val json = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
            encodeDefaults = true
        }

        fun decode(text: String): CorrespondenceData? = runCatching { json.decodeFromString(serializer(), text) }.getOrNull()

        private fun pruned(games: List<CorrespondenceGame>): List<CorrespondenceGame> {
            val over = games.filter { it.stage == Stage.OVER }
            if (over.size <= OVER_CAP) return games
            val keep = over.sortedByDescending { it.closedAt ?: 0 }.take(OVER_CAP).map { it.gameId }.toSet()
            return games.filter { it.stage != Stage.OVER || it.gameId in keep }
        }
    }
}

/**
 * [CorrespondenceData] saved through [SaveFile] (temp + rename, a `.bak`, a corrupt file set aside)
 * in [dir]. On the phone [dir] is [noBackupDir]: the seat secrets stay out of every backup path
 * (C3, F10), since the generated manifest leaves `allowBackup` at Android's default.
 *
 * Android's own Auto Backup still never copies the file. What LightOS's backups copy is the Backup
 * copy, [CorrespondenceData.forBackup], which holds the Seats (PV53: owner to confirm): with a [backup]
 * every save also writes it, and [load] merges it into what this phone holds.
 */
class CorrespondenceStore(
    dir: File,
    rename: (File, File) -> Boolean = File::renameTo,
    private val backup: BackupCopy? = null,
) {
    private val file = SaveFile(dir.also { it.mkdirs() }, FILE, CorrespondenceData::encode, CorrespondenceData::decode, rename)

    fun load(): CorrespondenceData? {
        val live = file.load()
        val copy = backup?.read(FILE)?.let(CorrespondenceData::decode)
        val chosen = when {
            copy == null -> live
            live == null -> copy
            else -> live.mergedWith(copy)
        }
        if (chosen != null) {
            if (chosen != live) runCatching { file.save(chosen) }
            backup?.write(FILE, chosen.forBackup().encode())
        }
        return chosen
    }

    /** Throws IOException when a write or rename fails; a main file that parsed is then as it was. */
    fun save(data: CorrespondenceData) {
        file.save(data)
        backup?.write(FILE, data.forBackup().encode())
    }

    companion object {
        const val FILE = "correspondence.json"

        /**
         * The app's `no_backup` directory beside [filesDir] (what Android's getNoBackupFilesDir
         * returns): Auto Backup and device-to-device transfer never copy it. The SDK hands a Tool its
         * filesDir only, and `android.content.Context` is a blocked import, so it is reached from there.
         */
        fun noBackupDir(filesDir: File): File = File(filesDir.absoluteFile.parentFile ?: filesDir, "no_backup")
    }
}
