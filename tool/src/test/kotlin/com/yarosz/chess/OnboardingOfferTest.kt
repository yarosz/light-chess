package com.yarosz.chess

import com.yarosz.chess.correspondence.CorrespondenceStore
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * PV92: How to play opens at launch on a fresh install only, once. Each case is the files an install
 * holds before a launch of this version; the process starts again between launches ([relaunch]).
 */
class OnboardingOfferTest {

    private val dirs = mutableListOf<File>()

    /** A filesDir with its own `no_backup` beside it, as on the phone. */
    private fun filesDir(vararg saved: String): File {
        val root = Files.createTempDirectory("offer").toFile().also { dirs += it }
        val files = File(root, "files").apply { mkdirs() }
        for (path in saved) File(root, path).apply { parentFile.mkdirs() }.writeText("{}")
        return files
    }

    private fun relaunch(dir: File) {
        OnboardingOffer.forget(dir)
        WhatsNewOwner.forget(dir)
    }

    private fun offered(dir: File): Boolean = OnboardingOffer.of(dir).takeAtLaunch()

    @AfterTest
    fun forget() {
        for (root in dirs) {
            relaunch(File(root, "files"))
            root.deleteRecursively()
        }
    }

    @Test
    fun `installed and never opened, the first launch opens How to play, once`() {
        val dir = filesDir()
        assertTrue(offered(dir))
        assertFalse(offered(dir), "a second activity in the same process")
        relaunch(dir)
        assertFalse(offered(dir), "the next launch")
    }

    @Test
    fun `the offer is recorded as How to play opens, so a kill midway never offers it twice`() {
        val dir = filesDir()
        assertTrue(offered(dir))
        assertTrue(File(dir, OnboardingOffer.FILE).isFile)
        File(dir, WhatsNewOwner.FILE).delete()
        relaunch(dir)
        assertFalse(offered(dir), "the record alone holds it back")
    }

    @Test
    fun `a fresh install meets no What's new for releases it never had`() {
        val dir = filesDir()
        assertTrue(offered(dir))
        assertFalse(WhatsNewOwner.of(dir).shows.value)
        relaunch(dir)
        assertFalse(WhatsNewOwner.of(dir).shows.value, "the offer's record changes nothing else on the next launch")
    }

    @Test
    fun `0_7_3 or later opened once and left on Home is not new`() {
        assertFalse(offered(filesDir("files/whats_new.txt", "files/puzzles.json")))
        assertFalse(offered(filesDir("files/whats_new.txt")), "the record alone, any version since 0.7.3, even one that doesn't read")
    }

    @Test
    fun `a Puzzle solved is not new`() {
        assertFalse(offered(filesDir("files/puzzles.json", "files/puzzles.json.bak", "files/mode.txt")))
        assertFalse(offered(filesDir("files/puzzles.json.bak")))
    }

    @Test
    fun `a Game against the computer or an online Game is not new`() {
        assertFalse(offered(filesDir("files/games.json")))
        assertFalse(offered(filesDir("no_backup/correspondence.json")))
        assertFalse(offered(filesDir("no_backup/notifications.json")))
    }

    @Test
    fun `0_7_2 or older, opened once, is not new`() {
        assertFalse(offered(filesDir("files/mode.txt")))
        assertFalse(offered(filesDir("files/puzzles.json")))
    }

    @Test
    fun `files this launch or Light's SDK write do not count, only an earlier version's`() {
        val dir = filesDir("files/beta.txt", "files/pieces.txt", "databases/x.db", "shared_prefs/x.xml")
        assertTrue(offered(dir))
        assertEquals(dir.parentFile.resolve("no_backup"), CorrespondenceStore.noBackupDir(dir))
    }
}
