package com.yarosz.chess

import com.thelightphone.toolmanager.ClientLeafNode
import com.thelightphone.toolmanager.ClientToolManifest
import com.thelightphone.toolmanager.FileBrowserSpec
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * The Backup copy (CONTEXT.md, decision log PV51): the files in the Tool's `files/shared/backup`
 * folder that LightOS backs up to the user's own cloud storage. The Tool's own saves stay where they
 * are (`puzzles.json`, `games.json` in filesDir, `correspondence.json` in `no_backup`); each store
 * writes a copy here after every save, and reads it back when it loads (see the stores' `load`).
 * Chess itself sends nothing anywhere: LightOS runs the backup, on the user's schedule, once they
 * switch Chess on in Settings > Backups > Sources (light-sdk docs/backups).
 *
 * Why a copy and not the saves moved here: LightOS reads `files/shared` through a provider only the
 * system can use, and lists whatever is in it in the Tool Manager's browser page. A copy keeps the
 * live saves in the folder they were in, so an update changes nothing for a phone that never turns
 * backups on, and a store with no copy behaves exactly as before.
 *
 * The folder is flat, and the file names are the saves' own: light-sdk's cloud layout keeps no
 * sub-folders. A file is written through a hidden temp file and renamed (hidden files are never
 * backed up), so a backup never reads half a file, and it is left alone when its text is already
 * the same, so the backup's "changed since" stays true to what changed.
 *
 * LightOS (or the user, through the Tool Manager's upload) may put a restored file here while the
 * Tool runs. A write that finds the file changed since this process last read or wrote it stands
 * aside and returns false, leaving the restored file for the next [read] (the next start) to be
 * merged by the store, rather than writing over it with what the process holds.
 */
class BackupCopy(private val dir: File) {
    private val last = HashMap<String, String>()

    /** The copy named [name], or null when there is none. Remembers it as the text this process has seen. */
    @Synchronized
    fun read(name: String): String? = readText(File(dir, name))?.also { last[name] = it }

    /**
     * Writes [text] as the copy named [name]. False, and nothing written, when a restored file is there
     * to be read first (see above) or the write failed; never throws, since a save must not fail for a copy.
     */
    @Synchronized
    fun write(name: String, text: String): Boolean {
        val target = File(dir, name)
        val current = readText(target)
        if (current == text) {
            last[name] = text
            return true
        }
        val seen = last[name]
        if (current != null && seen != null && current != seen) return false
        return try {
            dir.mkdirs()
            val temp = File(dir, ".$name.tmp")
            try {
                FileOutputStream(temp).use { out ->
                    out.write(text.toByteArray(Charsets.UTF_8))
                    out.flush()
                    out.fd.sync()
                }
                Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } finally {
                temp.delete()
            }
            last[name] = text
            true
        } catch (e: IOException) {
            false
        }
    }

    private fun readText(file: File): String? = runCatching { file.takeIf { it.isFile }?.readText(Charsets.UTF_8) }.getOrNull()

    companion object {
        /** The leaf's path under `files/shared`, and so the folder's name. */
        const val PATH = "backup"

        /** `files/shared`, which light-sdk's LightFileShare and LightOS's provider are rooted at. */
        private const val SHARED = "shared"

        /** The Backup copy of the Tool whose filesDir is [filesDir]. Reached from filesDir, as `no_backup` is. */
        fun of(filesDir: File): BackupCopy = BackupCopy(File(File(filesDir.absoluteFile, SHARED), PATH))

        /**
         * What LightOS is told about Chess's files (the Tool Manager's manifest): one folder, flagged
         * for backup. Not read-only, so the Tool Manager's upload can put a downloaded copy back.
         */
        fun manifest(): ClientToolManifest = ClientToolManifest(
            title = "Chess",
            roots = listOf(
                ClientLeafNode(
                    FileBrowserSpec(
                        label = "Chess backup",
                        path = PATH,
                        headerText = "A copy of your Puzzle progress, Games and online Games. Chess sends it nowhere: LightOS backs it up to your own cloud storage once Chess is switched on in Settings > Backups > Sources.",
                    ),
                    canBeBackedUp = true,
                ),
            ),
        )
    }
}
