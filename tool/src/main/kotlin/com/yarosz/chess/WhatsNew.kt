package com.yarosz.chess

import android.util.Log
import com.yarosz.chess.correspondence.CorrespondenceStore
import com.yarosz.chess.games.GameStore
import com.yarosz.chess.puzzles.PuzzleStore
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The last version whose What's new the user has opened (PV63), kept in `whats_new.txt` in filesDir,
 * one version. Process-wide, like [ModeOwner].
 *
 * With no record, the first read tells a fresh install from an upgrade, once: a file an earlier
 * version left means an upgrade, so nothing is seen yet and nothing is written; none means a fresh
 * install, which has seen [version]. Any of those files counts, as no one of them is promised:
 * mode.txt waits for a change of mode, the online files for Play online, and puzzles.json, though
 * PuzzleOwner saves it as soon as it loads, is one file's chance. PuzzleOwner's first save is also
 * why [of] must run before any store in a fresh process: Home makes it with the screen.
 */
class WhatsNewOwner private constructor(dir: File, private val version: String) {
    private val file = File(dir, FILE)
    private val temp = File(dir, "$FILE.tmp")
    private val seenFlow = MutableStateFlow(read() ?: if (earlierFiles(dir).any(File::isFile)) null else version.also(::write))

    /** The last version whose What's new was opened; null after an upgrade from 0.7.2 or older until it is. */
    val seen: StateFlow<String?> = seenFlow

    /** The page opened: this version's What's new is seen. */
    fun open() {
        if (seenFlow.value == version) return
        seenFlow.value = version
        write(version)
    }

    private fun read(): String? = runCatching { file.takeIf { it.exists() }?.readText()?.trim()?.ifEmpty { null } }.getOrNull()

    private fun write(seen: String) {
        runCatching {
            temp.writeText(seen)
            if (!temp.renameTo(file)) error("rename failed")
        }.onFailure { Log.w("Chess", "$FILE save failed", it) }
    }

    companion object {
        const val FILE = "whats_new.txt"
        private val owners = HashMap<String, WhatsNewOwner>()

        /**
         * Home's "What's new*" row: [version] has its own lines (an older release's never show) and
         * they haven't been opened.
         */
        fun shows(seen: String?, version: String = UiCopy.VERSION, linesVersion: String = UiCopy.WHATS_NEW_VERSION): Boolean =
            linesVersion == version && seen != version

        /** What every earlier version may have left, main files and backups, in filesDir and `no_backup`. */
        private fun earlierFiles(filesDir: File): List<File> {
            val noBackup = CorrespondenceStore.noBackupDir(filesDir)
            val saved = listOf(filesDir to PuzzleStore.FILE, filesDir to GameStore.FILE, noBackup to CorrespondenceStore.FILE, noBackup to NotificationStore.FILE)
            return saved.flatMap { (dir, name) -> listOf(File(dir, name), File(dir, "$name.bak")) } + File(filesDir, ModeOwner.FILE)
        }

        fun of(filesDir: File, version: String = UiCopy.VERSION): WhatsNewOwner =
            synchronized(owners) { owners.getOrPut(filesDir.canonicalPath) { WhatsNewOwner(filesDir, version) } }

        /** Drops [filesDir]'s owner: for tests, whose temporary directories come and go. */
        internal fun forget(filesDir: File) {
            synchronized(owners) { owners.remove(filesDir.canonicalPath) }
        }
    }
}
