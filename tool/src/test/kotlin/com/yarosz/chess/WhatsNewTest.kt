package com.yarosz.chess

import com.yarosz.chess.correspondence.CorrespondenceStore
import com.yarosz.chess.games.GameData
import com.yarosz.chess.games.GameStore
import com.yarosz.chess.puzzles.PuzzleData
import com.yarosz.chess.puzzles.PuzzleStore
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * What's new (PV63): Home's last row after an update, gone once opened, never on a fresh install,
 * and its lines are the release notes Light's dashboard shows.
 */
class WhatsNewTest {

    /** filesDir under a root of its own, so `no_backup` beside it stays inside the test's directory. */
    private val root: File = Files.createTempDirectory("whats-new").toFile()
    private val filesDir = File(root, "files").apply { mkdirs() }

    @AfterTest
    fun cleanUp() {
        WhatsNewOwner.forget(filesDir)
        root.deleteRecursively()
    }

    /** A process starting this [version] over [filesDir]: Home's row texts, as `HomeScreen` builds them. */
    private fun home(version: String, linesVersion: String = version): List<String> {
        WhatsNewOwner.forget(filesDir)
        val seen = WhatsNewOwner.of(filesDir, version).seen.value
        return HomeRows.of(unseen = false, whatsNew = WhatsNewOwner.shows(seen, version, linesVersion)).map { it.text }
    }

    private fun open(version: String) = WhatsNewOwner.of(filesDir, version).open()

    @Test
    fun `a fresh install shows no row, and still none after a restart once Chess has saved its files`() {
        assertFalse(UiCopy.WHATS_NEW_ROW in home("0.7.3"))
        PuzzleStore(filesDir).save(PuzzleData(seeded = true))
        assertFalse(UiCopy.WHATS_NEW_ROW in home("0.7.3"), "the files written after the first read are not an upgrade")
    }

    @Test
    fun `an empty no_backup directory is not an earlier version`() {
        CorrespondenceStore.noBackupDir(filesDir).mkdirs()
        assertFalse(UiCopy.WHATS_NEW_ROW in home("0.7.3"))
    }

    @Test
    fun `an upgrade from 0_7_2's puzzles json ends Home with About, then What's new`() {
        PuzzleStore(filesDir).save(PuzzleData(seeded = true))
        assertEquals(listOf(UiCopy.ABOUT, "What's new*"), home("0.7.3").takeLast(2))
    }

    @Test
    fun `an upgrade that left only games json or Play online's files shows it too`() {
        GameStore(filesDir).save(GameData())
        assertTrue(UiCopy.WHATS_NEW_ROW in home("0.7.3"), "games.json")
        WhatsNewOwner.forget(filesDir)
        File(filesDir, GameStore.FILE).delete()
        NotificationStore(CorrespondenceStore.noBackupDir(filesDir)).save(NotificationData())
        assertTrue(UiCopy.WHATS_NEW_ROW in home("0.7.3"), "notifications.json in no_backup")
    }

    @Test
    fun `an upgrade that never opens it keeps the row on every restart`() {
        PuzzleStore(filesDir).save(PuzzleData(seeded = true))
        repeat(3) { assertTrue(UiCopy.WHATS_NEW_ROW in home("0.7.3")) }
    }

    @Test
    fun `opening it clears the row for good, and the next version's lines bring it back`() {
        PuzzleStore(filesDir).save(PuzzleData(seeded = true))
        home("0.7.3")
        open("0.7.3")
        assertFalse(UiCopy.WHATS_NEW_ROW in home("0.7.3"), "after a restart too")
        assertTrue(UiCopy.WHATS_NEW_ROW in home("0.7.4"), "0.7.4 with its own lines")
    }

    @Test
    fun `a fresh install's next update shows it`() {
        home("0.7.3")
        PuzzleStore(filesDir).save(PuzzleData(seeded = true))
        assertTrue(UiCopy.WHATS_NEW_ROW in home("0.7.4"))
    }

    @Test
    fun `an older release's lines never show`() {
        PuzzleStore(filesDir).save(PuzzleData(seeded = true))
        assertFalse(UiCopy.WHATS_NEW_ROW in home("0.7.4", linesVersion = "0.7.3"), "never opened, but the lines are 0.7.3's")
        assertFalse(WhatsNewOwner.shows(seen = "0.7.3", version = "0.7.4", linesVersion = "0.7.3"))
    }

    @Test
    fun `the row shows exactly while this version's lines are unopened`() {
        assertTrue(WhatsNewOwner.shows(seen = null, version = "0.7.3", linesVersion = "0.7.3"))
        assertTrue(WhatsNewOwner.shows(seen = "0.7.2", version = "0.7.3", linesVersion = "0.7.3"))
        assertFalse(WhatsNewOwner.shows(seen = "0.7.3", version = "0.7.3", linesVersion = "0.7.3"))
        assertFalse(WhatsNewOwner.shows(seen = null, version = "0.7.2", linesVersion = "0.7.3"))
    }

    @Test
    fun `the row has its spoken label, and opening it writes no mode`() {
        val row = HomeRows.of(unseen = null, whatsNew = true).last()
        assertEquals(HomeEntry.WHATS_NEW, row.entry)
        assertEquals("What's new in this update", row.description)
        val place = Navigation.open(HomeEntry.WHATS_NEW, gameInProgress = true)
        assertEquals(Place.WHATS_NEW, place)
        val modes = mutableListOf<Mode>()
        val pushed = mutableListOf<Place>()
        HomeNavigator({ modes += it }) { p, onDone ->
            pushed += p
            assertEquals(null, onDone, "back only returns to Home")
        }.open(place)
        assertEquals(listOf(Place.WHATS_NEW), pushed)
        assertEquals(emptyList(), modes, "mode.txt is unchanged")
    }

    private fun parts(version: String) = version.split('.').map(String::toInt)

    private fun later(a: String, b: String): Boolean {
        for ((x, y) in parts(a).zip(parts(b))) if (x != y) return x > y
        return parts(a).size > parts(b).size
    }

    private val notes = File("../docs/release-notes/${UiCopy.WHATS_NEW_VERSION}.md")

    /** The lever: a release can't ship with no lines, older lines, or lines that differ from its notes (RELEASING.md). */
    @Test
    fun `What's new is this release's notes, as Light's dashboard takes them`() {
        assertFalse(
            later(UiCopy.VERSION, UiCopy.WHATS_NEW_VERSION),
            "VERSION ${UiCopy.VERSION} has no What's new: set UiCopy.WHATS_NEW_VERSION and WHATS_NEW to its notes",
        )
        if (UiCopy.WHATS_NEW_VERSION == UiCopy.VERSION) assertTrue(notes.isFile, "$notes is missing")
        if (notes.isFile) {
            val lines = notes.readLines().filter(String::isNotBlank)
            assertEquals(lines, UiCopy.WHATS_NEW, "UiCopy.WHATS_NEW and $notes")
            val dashboard = lines.joinToString(" ")
            assertTrue(dashboard.length <= 255, "the notes are ${dashboard.length} characters; the dashboard takes 255")
        }
        assertTrue(UiCopy.WHATS_NEW.size in 1..3, "two or three short lines")
    }

    @Test
    fun `versions compare by number`() {
        assertTrue(later("0.7.10", "0.7.9"))
        assertTrue(later("1.0.0", "0.9.9"))
        assertFalse(later("0.7.3", "0.7.3"))
        assertFalse(later("0.7.2", "0.7.3"))
    }
}
