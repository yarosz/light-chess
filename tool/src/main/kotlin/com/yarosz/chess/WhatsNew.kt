package com.yarosz.chess

import android.util.Log
import com.yarosz.chess.correspondence.CorrespondenceStore
import java.io.File
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** One release's What's new lines, as `docs/release-notes/<version>.md` holds them (PV63). */
class ReleaseNotes(val version: String, val lines: List<String>)

/** Release versions ("0.7.10" after "0.7.9"), compared number by number. */
object ReleaseVersions : Comparator<String> {
    private val FORM = Regex("""\d+(\.\d+)*""")

    /** [text] if it is a release version: a record that isn't reads as no record, never a crash. */
    fun parse(text: String): String? = text.trim().takeIf(FORM::matches)

    override fun compare(a: String, b: String): Int {
        val x = a.split('.').map(String::toInt)
        val y = b.split('.').map(String::toInt)
        for ((p, q) in x.zip(y)) if (p != q) return p.compareTo(q)
        return x.size.compareTo(y.size)
    }
}

/**
 * Home's "What's new*" row and its page (PV63, PV69), and the last version whose What's new the user
 * has opened, kept through [SaveFile] as `whats_new.txt` in filesDir. Process-wide, like [ModeOwner].
 *
 * The page shows every release in [table] after the last one opened, up to [version], newest first:
 * an update that was never opened keeps its lines until one is.
 *
 * With no record, the first read tells a fresh install from an upgrade, once: a file an earlier
 * version left means an upgrade, so nothing is seen yet and nothing is written; none means a fresh
 * install, which has seen [version]. Any of those files counts, as no one of them is promised:
 * mode.txt waits for a change of mode, the online files for Play online, and puzzles.json, though
 * PuzzleOwner saves it as soon as it loads, is one file's chance. That first save is why every owner
 * of one of those files asks for [of] before it makes its store.
 */
class WhatsNewOwner private constructor(dir: File, private val version: String, table: List<ReleaseNotes>) {
    private val file = SaveFile(dir, FILE, { it }, ReleaseVersions::parse)

    /**
     * The releases the page shows, newest first. Fixed for the process, so the page keeps them once
     * opened; a new process starts at Home, never on this page. With no record from an upgrade,
     * every release in the table is unseen.
     */
    val unseen: List<ReleaseNotes>
    private val showsFlow: MutableStateFlow<Boolean>

    init {
        val seen = file.load() ?: if (earlierFiles(dir).any(File::isFile)) null else version.also(::save)
        unseen = table.filter { ReleaseVersions.compare(it.version, version) <= 0 && (seen == null || ReleaseVersions.compare(it.version, seen) > 0) }
        showsFlow = MutableStateFlow(unseen.isNotEmpty())
    }

    /** The row: some release up to [version] has lines the user hasn't opened. */
    val shows: StateFlow<Boolean> = showsFlow

    /** The page opened: every release up to this version is seen. */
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

        fun of(filesDir: File, version: String = UiCopy.VERSION, table: List<ReleaseNotes> = UiCopy.WHATS_NEW): WhatsNewOwner =
            synchronized(owners) { owners.getOrPut(filesDir.canonicalPath) { WhatsNewOwner(filesDir, version, table) } }

        /** Drops [filesDir]'s owner: for tests, whose temporary directories come and go. */
        internal fun forget(filesDir: File) {
            synchronized(owners) { owners.remove(filesDir.canonicalPath) }
        }
    }
}
