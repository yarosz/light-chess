package com.yarosz.chess.games

import com.yarosz.chess.BackupCopy
import com.yarosz.chess.SaveFile
import java.io.File

/**
 * `games.json` in [dir] (the Tool's filesDir), saved through [SaveFile]: temp + rename, a `.bak` of
 * the last good file, a corrupt file set aside. [rename] exists so a test can make it fail.
 *
 * With a [backup] (PV51) every save also writes the Backup copy, and [load] reads it back: the copy
 * with more Games (finished ones and the one in progress) wins, this phone's on a tie.
 */
class GameStore(
    dir: File,
    rename: (File, File) -> Boolean = File::renameTo,
    private val backup: BackupCopy? = null,
) {
    private val file = SaveFile(dir, FILE, GameData::encode, GameData::decode, rename)

    /** The main file, else the backup, else null (no Game yet); the Backup copy if it has more Games. Never throws. */
    fun load(): GameData? {
        val live = file.load()
        val copy = backup?.read(FILE)?.let(GameData::decode)
        val chosen = if (copy != null && (live == null || copy.played > live.played)) copy else live
        if (chosen != null) {
            if (chosen !== live) runCatching { file.save(chosen) }
            backup?.write(FILE, chosen.encode())
        }
        return chosen
    }

    /** Throws IOException when a write or rename fails; a main file that parsed is then as it was. */
    fun save(data: GameData) {
        file.save(data)
        backup?.write(FILE, data.encode())
    }

    companion object {
        const val FILE = "games.json"
    }
}
