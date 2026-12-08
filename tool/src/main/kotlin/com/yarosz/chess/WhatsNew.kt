package com.yarosz.chess

import android.util.Log
import com.yarosz.chess.correspondence.CorrespondenceStore
import java.io.File
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Home's "What's new*" row (PV63), and the last version whose What's new the user has opened, kept
 * through [SaveFile] as `whats_new.txt` in filesDir. Process-wide, like [ModeOwner].
 *
 * With no record, the first read tells a fresh install from an upgrade, once: a file an earlier
 * version left means an upgrade, so nothing is seen yet and nothing is written; none means a fresh
 * install, which has seen [version]. Any of those files counts, as no one of them is promised:
 * mode.txt waits for a change of mode, the online files for Play online, and puzzles.json, though
 * PuzzleOwner saves it as soon as it loads, is one file's chance. That first save is why every owner
 * of one of those files asks for [of] before it makes its store.
 */
class WhatsNewOwner private constructor(dir: File, private val version: String, linesVersion: String) {
    private val file = SaveFile(dir, FILE, { it }, { it.trim().ifEmpty { null } })
    private val showsFlow: MutableStateFlow<Boolean>

    init {
        val seen = file.load() ?: if (earlierFiles(dir).any(File::isFile)) null else version.also(::save)
        showsFlow = MutableStateFlow(linesVersion == version && seen != version)
    }

    /** The row: [version] has its own lines (an older release's never show) and they haven't been opened. */
    val shows: StateFlow<Boolean> = showsFlow

    /** The page opened: this version's What's new is seen. */
    fun open() {
        if (!showsFlow.value) return
        showsFlow.value = false
        save(version)
    }

    private fun save(seen: String) {
        try {
            file.save(seen)
        } catch (e: IOException) {
            Log.w("Chess", "$FILE save failed", e)
        }
    }

    companion object {
        const val FILE = "whats_new.txt"
        private val owners = HashMap<String, WhatsNewOwner>()

        /**
         * What 0.7.2 and older left, a fixed history rather than the stores' names, so a file a later
         * version adds never reads as an earlier version's: puzzles.json, games.json and mode.txt in
         * filesDir, correspondence.json and notifications.json in `no_backup`, with SaveFile's `.bak`s.
         */
        private fun earlierFiles(filesDir: File): List<File> {
            val noBackup = CorrespondenceStore.noBackupDir(filesDir)
            val saved = listOf(File(filesDir, "puzzles.json"), File(filesDir, "games.json"), File(noBackup, "correspondence.json"), File(noBackup, "notifications.json"))
            return saved.flatMap { listOf(it, File(it.path + ".bak")) } + File(filesDir, "mode.txt")
        }

        fun of(filesDir: File, version: String = UiCopy.VERSION, linesVersion: String = UiCopy.WHATS_NEW_VERSION): WhatsNewOwner =
            synchronized(owners) { owners.getOrPut(filesDir.canonicalPath) { WhatsNewOwner(filesDir, version, linesVersion) } }

        /** Drops [filesDir]'s owner: for tests, whose temporary directories come and go. */
        internal fun forget(filesDir: File) {
            synchronized(owners) { owners.remove(filesDir.canonicalPath) }
        }
    }
}
