package com.yarosz.chess.puzzles

import com.yarosz.chess.BackupCopy
import com.yarosz.chess.SaveFile
import java.io.File

/**
 * `puzzles.json` in [dir] (the Tool's filesDir), saved through [SaveFile]: temp + rename, a `.bak`
 * of the last good file, a corrupt file set aside. The process has one
 * ([com.yarosz.chess.PuzzleOwner]). [rename] exists so a test can make it fail.
 *
 * With a [backup] (PV51) every save also writes the Backup copy, and [load] reads it back: the copy
 * with more finished Puzzles wins (this phone's on a tie), so a restored copy replaces the few
 * Attempts a freshly reset phone has made, and a phone that was just updated keeps what it has and
 * writes its first copy at once.
 */
class PuzzleStore(
    dir: File,
    rename: (File, File) -> Boolean = File::renameTo,
    private val backup: BackupCopy? = null,
) {
    private val file = SaveFile(dir, FILE, PuzzleData::encode, PuzzleData::decode, rename)

    /** The main file, else the backup, else null (a first launch); the Backup copy if it has more progress. Never throws. */
    fun load(): PuzzleData? {
        val live = file.load()
        val copy = backup?.read(FILE)?.let(PuzzleData::decode)
        val chosen = if (copy != null && (live == null || copy.finished.size > live.finished.size)) copy else live
        if (chosen != null) {
            if (chosen !== live) runCatching { file.save(chosen) }
            backup?.write(FILE, chosen.encode())
        }
        return chosen
    }

    /** Throws IOException when a write or rename fails; a main file that parsed is then as it was. */
    fun save(data: PuzzleData) {
        file.save(data)
        backup?.write(FILE, data.encode())
    }

    companion object {
        const val FILE = "puzzles.json"
    }
}
