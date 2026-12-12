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
 * What's new under Settings (PV63, PV69, PV75), and the last version whose What's new the user has
 * opened, kept through [SaveFile] as `whats_new.txt` in filesDir. Process-wide, like [ModeOwner].
 *
 * The page shows every release in [table] up to [version], newest first ([releases]). Those after
 * the last one opened are [unseen]: they put the asterisk on Home's Settings row and Settings' What's
 * new row, and read as new on the page's next view.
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

    /** The whole changelog the page shows: every release up to [version], newest first. */
    val releases: List<ReleaseNotes> = table.filter { ReleaseVersions.compare(it.version, version) <= 0 }

    /** The releases after the last one opened, newest first; with no record from an upgrade, all of them. */
    var unseen: List<ReleaseNotes>
        private set
    private val showsFlow: MutableStateFlow<Boolean>

    /**
     * This process found no record and no earlier version's file: Chess had never been opened on this
     * phone before (PV92). Every version since 0.7.3 writes the record the first time it opens, so a
     * player who opened any earlier release is never fresh.
     */
    val freshInstall: Boolean

    init {
        val recorded = file.load()
        // The record's file counts even when it doesn't decode: someone opened Chess before.
        freshInstall = recorded == null && (earlierFiles(dir) + File(dir, FILE) + File(dir, "$FILE.bak")).none(File::isFile)
        val seen = recorded ?: if (freshInstall) version.also(::save) else null
        unseen = releases.filter { seen == null || ReleaseVersions.compare(it.version, seen) > 0 }
        showsFlow = MutableStateFlow(unseen.isNotEmpty())
    }

    /** The asterisk: some release up to [version] has lines the user hasn't opened. */
    val shows: StateFlow<Boolean> = showsFlow

    /** The page opens: returns the versions new on this view, and every release up to this version is seen. */
    fun open(): Set<String> {
        val fresh = unseen.mapTo(HashSet()) { it.version }
        if (fresh.isEmpty()) return fresh
        unseen = emptyList()
        showsFlow.value = false
        save(version)
        return fresh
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
