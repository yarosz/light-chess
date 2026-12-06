package com.yarosz.chess

import com.thelightphone.toolmanager.ClientLeafNode
import com.thelightphone.toolmanager.FileBrowserSpec
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The Backup copy's folder: what LightOS is told about it, how files are written into it, and what a restored file does (PV51). */
class BackupCopyTest {

    private val filesDir: File = Files.createTempDirectory("backup-copy").toFile().resolve("files").also { it.mkdirs() }
    private val folder = File(filesDir, "shared/backup")

    @AfterTest
    fun cleanUp() {
        filesDir.parentFile.deleteRecursively()
    }

    @Test
    fun `the copy is under files-shared-backup, where LightFileShare and LightOS look`() {
        val copy = BackupCopy.of(filesDir)
        assertTrue(copy.write("puzzles.json", "{}"))
        assertEquals("{}", File(folder, "puzzles.json").readText())
        assertEquals("{}", copy.read("puzzles.json"))
        assertNull(copy.read("games.json"))
    }

    @Test
    fun `a write leaves only the file, no temp file a backup could pick up`() {
        val copy = BackupCopy.of(filesDir)
        copy.write("puzzles.json", "one")
        copy.write("puzzles.json", "two")
        assertEquals(listOf("puzzles.json"), folder.list()!!.toList())
        assertEquals("two", File(folder, "puzzles.json").readText())
    }

    @Test
    fun `the same text is not written again, so the file's modified time still says when it changed`() {
        val copy = BackupCopy.of(filesDir)
        copy.write("puzzles.json", "same")
        val file = File(folder, "puzzles.json")
        assertTrue(file.setLastModified(1_000_000L))
        assertTrue(copy.write("puzzles.json", "same"))
        assertEquals(1_000_000L, file.lastModified())
        copy.write("puzzles.json", "different")
        assertTrue(file.lastModified() > 1_000_000L)
    }

    @Test
    fun `a file restored while the Tool runs is left for the next start, not written over`() {
        val copy = BackupCopy.of(filesDir)
        copy.write("puzzles.json", "ours")
        File(folder, "puzzles.json").writeText("restored")
        assertFalse(copy.write("puzzles.json", "ours, later"))
        assertEquals("restored", File(folder, "puzzles.json").readText())
        // The next start reads it, merges it into the store, and then the store's write goes through.
        val next = BackupCopy.of(filesDir)
        assertEquals("restored", next.read("puzzles.json"))
        assertTrue(next.write("puzzles.json", "merged"))
        assertEquals("merged", File(folder, "puzzles.json").readText())
    }

    @Test
    fun `an existing copy is replaced by the first write of a process that has read it`() {
        BackupCopy.of(filesDir).write("games.json", "old")
        val copy = BackupCopy.of(filesDir)
        copy.read("games.json")
        assertTrue(copy.write("games.json", "new"))
        assertEquals("new", File(folder, "games.json").readText())
    }

    @Test
    fun `a write that fails returns false instead of failing the save`() {
        File(filesDir, "shared").writeText("a file where the folder should be")
        assertFalse(BackupCopy.of(filesDir).write("puzzles.json", "{}"))
    }

    @Test
    fun `LightOS is told one folder, flagged for backup and open to the Tool Manager's upload`() {
        val manifest = BackupCopy.manifest()
        assertEquals("Chess", manifest.title)
        val leaf = assertIs<ClientLeafNode>(manifest.roots.single())
        assertTrue(leaf.canBeBackedUp)
        assertFalse(leaf.readOnly)
        assertFalse(leaf.showHiddenFiles, "hidden temp files are never backed up")
        assertEquals("backup", assertIs<FileBrowserSpec>(leaf.spec).path)
    }

    @Test
    fun `Chess declares the Tool Manager capability for it, and only that one`() {
        val line = File("lighttool.toml").readLines().map { it.trim() }.single { it.startsWith("capabilities") }
        assertEquals("capabilities = [\"tool-manager-provider\"]", line)
    }

    @Test
    fun `the Tool has one entry point, and in main it hands LightOS the manifest`() {
        assertEquals(BackupCopy.manifest(), ChessEntryPoint.getToolManagerManifest())
        val entryPoints = File("src/main/kotlin").walkTopDown().filter { it.extension == "kt" }
            .count { file -> file.readLines().any { it.trim() == "@EntryPoint" } }
        assertEquals(1, entryPoints, "the SDK allows exactly one @EntryPoint in a build")
    }
}
