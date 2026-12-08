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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * What's new (PV63, PV69): Home's last row after an update, gone once opened, never on a fresh
 * install; its page collects every release not yet opened, and its lines are the release notes Light's
 * dashboard shows.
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

    /** Releases that test the table's rules, not the real lines: 0.7.5 never shipped, as in the real table. */
    private val table = listOf("0.7.6", "0.7.4", "0.7.3").map { ReleaseNotes(it, listOf("$it's line")) }

    /** A process starting this [version] over [filesDir]. */
    private fun start(version: String): WhatsNewOwner {
        WhatsNewOwner.forget(filesDir)
        return WhatsNewOwner.of(filesDir, version, table)
    }

    /** Home's row texts after [start], as `HomeScreen` builds them. */
    private fun home(version: String): List<String> = rows(start(version))

    /** The versions the page shows after [start], top to bottom. */
    private fun page(version: String): List<String> = start(version).unseen.map { it.version }

    private fun upgraded() = PuzzleStore(filesDir).save(PuzzleData(seeded = true))

    private fun seen(version: String) = File(filesDir, WhatsNewOwner.FILE).writeText(version)

    private fun rows(owner: WhatsNewOwner) = HomeRows.of(unseen = false, whatsNew = owner.shows.value).map { it.text }

    private fun open(version: String) = WhatsNewOwner.of(filesDir, version, table).open()

    @Test
    fun `a fresh install shows no row, and still none after a restart once Chess has saved its files`() {
        assertFalse(UiCopy.WHATS_NEW_ROW in home("0.7.3"))
        PuzzleStore(filesDir).save(PuzzleData(seeded = true))
        assertFalse(UiCopy.WHATS_NEW_ROW in home("0.7.3"), "the files written after the first read are not an upgrade")
    }

    @Test
    fun `a store's owner made before Home still leaves a fresh install with no row`() {
        try {
            ModeOwner.of(filesDir).set(Mode.GAME)
            assertTrue(File(filesDir, "mode.txt").isFile, "the store wrote its file")
            assertFalse(UiCopy.WHATS_NEW_ROW in home(UiCopy.VERSION), "read as a fresh install, before the file")
        } finally {
            ModeOwner.forget(filesDir)
        }
    }

    @Test
    fun `PuzzleOwner made before Home, saving puzzles json at once, still leaves a fresh install with no row`() {
        val owner = PuzzleOwner.of(filesDir, { File("src/test/resources/fixture-pack", it).readBytes() }, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        try {
            GameOwnerTest.waitFor("puzzles.json saved") { File(filesDir, "puzzles.json").isFile }
            assertFalse(UiCopy.WHATS_NEW_ROW in home(UiCopy.VERSION), "read as a fresh install, before the file")
        } finally {
            owner.close()
        }
    }

    @Test
    fun `an empty no_backup directory is not an earlier version`() {
        CorrespondenceStore.noBackupDir(filesDir).mkdirs()
        assertFalse(UiCopy.WHATS_NEW_ROW in home("0.7.3"))
    }

    @Test
    fun `an upgrade from 0_7_2's puzzles json ends Home with Settings, then What's new`() {
        PuzzleStore(filesDir).save(PuzzleData(seeded = true))
        assertEquals(listOf(UiCopy.SETTINGS, "What's new*"), home("0.7.3").takeLast(2))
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
    fun `an upgrade that left only mode txt, or only a backup, shows it too`() {
        File(filesDir, "mode.txt").writeText("GAME")
        assertTrue(UiCopy.WHATS_NEW_ROW in home("0.7.3"), "mode.txt")
        WhatsNewOwner.forget(filesDir)
        File(filesDir, "mode.txt").delete()
        File(filesDir, "puzzles.json.bak").writeText("{}")
        assertTrue(UiCopy.WHATS_NEW_ROW in home("0.7.3"), "puzzles.json.bak")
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
    fun `a skipped release's lines show with the new one's, newest first`() {
        upgraded()
        seen("0.7.3")
        assertEquals(listOf("0.7.6", "0.7.4"), page("0.7.6"), "0.7.4 was installed but never opened")
    }

    @Test
    fun `an upgrade that never opened What's new shows every release in the table`() {
        upgraded()
        assertEquals(listOf("0.7.6", "0.7.4", "0.7.3"), page("0.7.6"))
        assertTrue(UiCopy.WHATS_NEW_ROW in home("0.7.6"))
    }

    @Test
    fun `a first install shows no row, and no older release ever`() {
        assertFalse(UiCopy.WHATS_NEW_ROW in home("0.7.4"))
        upgraded()
        assertEquals(emptyList(), page("0.7.4"), "after a restart too")
        assertEquals(listOf("0.7.6"), page("0.7.6"), "the next update shows only its own")
    }

    @Test
    fun `a record that isn't a version reads as none, not a crash`() {
        upgraded()
        for (bad in listOf("0.7.", "abc", "0.8.0-rc1", "\u0000\u0000")) {
            seen(bad)
            assertEquals(listOf("0.7.6", "0.7.4", "0.7.3"), page("0.7.6"), bad)
        }
    }

    @Test
    fun `an upgrade from 0_7_4 shows what came after the last page opened`() {
        upgraded()
        seen("0.7.4")
        assertEquals(listOf("0.7.6"), page("0.7.6"), "0.7.4's page was opened")
        File(filesDir, WhatsNewOwner.FILE).delete()
        assertEquals(listOf("0.7.6", "0.7.4", "0.7.3"), page("0.7.6"), "0.7.4 with no record: no page was ever opened")
    }

    @Test
    fun `a record of a release not in the table still counts by number`() {
        upgraded()
        seen("0.7.5")
        assertEquals(listOf("0.7.6"), page("0.7.6"))
    }

    @Test
    fun `a release PR's draft lines, ahead of VERSION, do not show`() {
        upgraded()
        seen("0.7.3")
        assertEquals(listOf("0.7.4"), page("0.7.5"))
    }

    @Test
    fun `opening keeps the page's releases while the row goes, and records this version`() {
        upgraded()
        seen("0.7.3")
        val owner = start("0.7.6")
        owner.open()
        assertFalse(UiCopy.WHATS_NEW_ROW in rows(owner), "gone at once")
        assertEquals(listOf("0.7.6", "0.7.4"), owner.unseen.map { it.version }, "the page still has them")
        assertEquals("0.7.6", File(filesDir, WhatsNewOwner.FILE).readText().trim())
        assertFalse(UiCopy.WHATS_NEW_ROW in home("0.7.6"), "after a restart too")
    }

    @Test
    fun `0_7_5, tagged but never submitted, is out of the table, and a phone that opened it sees what came after`() {
        assertFalse(UiCopy.WHATS_NEW.any { it.version == "0.7.5" }, "0.7.6's lines carry 0.7.5's")
        upgraded()
        seen("0.7.5")
        WhatsNewOwner.forget(filesDir)
        val shown = WhatsNewOwner.of(filesDir).unseen.map { it.version }
        assertTrue(UiCopy.VERSION in shown, "this release's lines")
        assertTrue(shown.all { ReleaseVersions.compare(it, "0.7.5") > 0 }, "nothing from 0.7.5 or before: $shown")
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

    /**
     * The lever (RELEASING.md): VERSION has lines (it is not later than the table's newest release),
     * the table runs newest first, and each release's lines are its `docs/release-notes/<version>.md`:
     * one to three lines within the dashboard's 255 characters.
     */
    @Test
    fun `What's new is the releases' notes, as Light's dashboard takes them`() {
        val versions = UiCopy.WHATS_NEW.map { it.version }
        assertTrue(
            ReleaseVersions.compare(UiCopy.VERSION, versions.first()) <= 0,
            "VERSION ${UiCopy.VERSION} has no What's new: add its notes at the top of UiCopy.WHATS_NEW",
        )
        assertEquals(versions.sortedWith(ReleaseVersions.reversed()).distinct(), versions, "newest first, each once")
        for (release in UiCopy.WHATS_NEW) {
            val notes = File("../docs/release-notes/${release.version}.md")
            val lines = notes.readLines().filter(String::isNotBlank)
            assertEquals(lines, release.lines, "UiCopy.WHATS_NEW and $notes")
            assertTrue(lines.size in 1..3, "one to three lines in $notes")
            val dashboard = lines.joinToString(" ")
            assertTrue(dashboard.length <= 255, "$notes is ${dashboard.length} characters; the dashboard takes 255")
        }
    }

    @Test
    fun `versions compare by number`() {
        assertTrue(ReleaseVersions.compare("0.7.10", "0.7.9") > 0)
        assertTrue(ReleaseVersions.compare("1.0.0", "0.9.9") > 0)
        assertEquals(0, ReleaseVersions.compare("0.7.3", "0.7.3"))
        assertTrue(ReleaseVersions.compare("0.7.2", "0.7.3") < 0)
    }
}
