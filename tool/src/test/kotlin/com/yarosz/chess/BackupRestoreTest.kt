package com.yarosz.chess

import com.yarosz.chess.correspondence.Correspondence
import com.yarosz.chess.correspondence.CorrespondenceData
import com.yarosz.chess.correspondence.CorrespondenceGame
import com.yarosz.chess.correspondence.CorrespondenceStore
import com.yarosz.chess.correspondence.OpenTicket
import com.yarosz.chess.correspondence.PendingSeat
import com.yarosz.chess.correspondence.Phone
import com.yarosz.chess.correspondence.Seat
import com.yarosz.chess.correspondence.Stage
import com.yarosz.chess.correspondence.done
import com.yarosz.chess.games.GameData
import com.yarosz.chess.games.GameStore
import com.yarosz.chess.games.SavedGame
import com.yarosz.chess.puzzles.PuzzleData
import com.yarosz.chess.puzzles.PuzzleStore
import com.yarosz.chess.relay.FakeRelay
import com.yarosz.chess.relay.FlakyTransport
import com.yarosz.chess.relay.Major
import com.yarosz.chess.relay.RelayClient
import com.yarosz.chess.rules.Side
import java.io.File
import java.nio.file.Files
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

/**
 * What the stores do with the Backup copy (PV51, PV52): every save writes it, a load takes it back
 * when it holds more, and a phone replaced from a copy carries on a Game with its Seat.
 */
class BackupRestoreTest {

    private val root: File = Files.createTempDirectory("backup-restore").toFile()

    /** A phone's files directory; its `no_backup` sits beside it, as on the phone. */
    private fun phone(name: String) = File(root, "$name/files").also { it.mkdirs() }

    private fun copyIn(filesDir: File, name: String) = File(filesDir, "shared/backup/$name")

    @AfterTest
    fun cleanUp() {
        root.deleteRecursively()
    }

    // ---- Puzzles -----------------------------------------------------------------------------

    private fun puzzles(files: File) = PuzzleStore(files, backup = BackupCopy.of(files))

    @Test
    fun `every Puzzle save writes the copy`() {
        val files = phone("p")
        puzzles(files).save(PuzzleData(rating = 1650.0, seeded = true, finished = listOf("a", "b")))
        assertEquals(1650.0, PuzzleData.decode(copyIn(files, "puzzles.json").readText())!!.rating)
    }

    @Test
    fun `a replaced phone takes its Puzzle progress from the restored copy`() {
        val old = phone("old")
        puzzles(old).save(PuzzleData(rating = 1700.0, seeded = true, finished = listOf("a", "b", "c")))
        val new = phone("new")
        copyIn(new, "puzzles.json").also { it.parentFile.mkdirs() }.writeText(copyIn(old, "puzzles.json").readText())
        val loaded = puzzles(new).load()
        assertEquals(1700.0, loaded!!.rating)
        assertEquals(listOf("a", "b", "c"), loaded.finished)
        assertEquals(loaded, PuzzleStore(new).load(), "the phone's own save has it too, without the copy")
    }

    @Test
    fun `a restored copy with more finished Puzzles replaces the few a reset phone has made, and a tie keeps the phone's`() {
        val files = phone("p")
        PuzzleStore(files).save(PuzzleData(rating = 1500.0, finished = listOf("x")))
        copyIn(files, "puzzles.json").also { it.parentFile.mkdirs() }.writeText(PuzzleData(rating = 1800.0, finished = listOf("a", "b", "c")).encode())
        assertEquals(1800.0, puzzles(files).load()!!.rating)

        val tie = phone("tie")
        PuzzleStore(tie).save(PuzzleData(rating = 1500.0, finished = listOf("x", "y")))
        copyIn(tie, "puzzles.json").also { it.parentFile.mkdirs() }.writeText(PuzzleData(rating = 1800.0, finished = listOf("a", "b")).encode())
        assertEquals(1500.0, puzzles(tie).load()!!.rating)
    }

    @Test
    fun `a phone updated to this version writes its first copy when it loads, with nothing to restore`() {
        val files = phone("updated")
        val data = PuzzleData(rating = 1612.0, finished = listOf("a"))
        PuzzleStore(files).save(data)
        assertFalse(copyIn(files, "puzzles.json").exists())
        assertEquals(data, puzzles(files).load())
        assertEquals(data, PuzzleData.decode(copyIn(files, "puzzles.json").readText()))
    }

    @Test
    fun `a copy that does not read is ignored, and the phone's own save stands`() {
        val files = phone("p")
        PuzzleStore(files).save(PuzzleData(rating = 1500.0, finished = listOf("x")))
        copyIn(files, "puzzles.json").also { it.parentFile.mkdirs() }.writeText("{\"rating\": 17")
        assertEquals(1500.0, puzzles(files).load()!!.rating)
    }

    @Test
    fun `a store with no copy behaves as before`() {
        val files = phone("p")
        val store = PuzzleStore(files)
        store.save(PuzzleData(finished = listOf("a")))
        assertNotNull(store.load())
        assertFalse(File(files, "shared").exists())
    }

    // ---- Games -------------------------------------------------------------------------------

    private fun games(files: File) = GameStore(files, backup = BackupCopy.of(files))

    @Test
    fun `Games against the computer come back from the copy, the one in progress too`() {
        val old = phone("old")
        val data = GameData(current = SavedGame("1. e4 *", "fen"), finished = listOf(SavedGame("1. d4 1-0")), flipped = true)
        games(old).save(data)
        val new = phone("new")
        copyIn(new, "games.json").also { it.parentFile.mkdirs() }.writeText(copyIn(old, "games.json").readText())
        assertEquals(data, games(new).load())
        assertEquals(data, GameStore(new).load())
    }

    @Test
    fun `the copy with more Games wins, a tie keeps the phone's`() {
        val files = phone("p")
        GameStore(files).save(GameData(finished = listOf(SavedGame("a 1-0"))))
        val richer = GameData(current = SavedGame("b *"), finished = listOf(SavedGame("c 1-0"), SavedGame("d 0-1")))
        copyIn(files, "games.json").also { it.parentFile.mkdirs() }.writeText(richer.encode())
        assertEquals(richer, games(files).load())

        val tie = phone("tie")
        val mine = GameData(finished = listOf(SavedGame("a 1-0"), SavedGame("b 1-0")))
        GameStore(tie).save(mine)
        copyIn(tie, "games.json").also { it.parentFile.mkdirs() }.writeText(GameData(finished = listOf(SavedGame("c 1-0"), SavedGame("d 1-0"))).encode())
        assertEquals(mine, games(tie).load())
    }

    // ---- Online Games and Seats --------------------------------------------------------------

    private fun correspondence(files: File) = CorrespondenceStore(CorrespondenceStore.noBackupDir(files), backup = BackupCopy.of(files))

    private val json = Json

    @Test
    fun `every field of the online file is decided, backed up or left out (PV52)`() {
        val keys = json.parseToJsonElement(CorrespondenceData().encode()).jsonObject.keys
        assertEquals(CorrespondenceData.BACKED_UP + CorrespondenceData.LEFT_OUT, keys, "a new field needs a ruling: name it in BACKED_UP or LEFT_OUT, and forBackup")
        assertTrue(CorrespondenceData.BACKED_UP.intersect(CorrespondenceData.LEFT_OUT).isEmpty())
        val backed = json.parseToJsonElement(populated.forBackup().encode()).jsonObject
        assertEquals(0L, backed["clockOffset"].toString().toLong(), "the clock offset is the phone's own")
        assertTrue(populated.games.single().seat.secret in populated.forBackup().encode())
    }

    private val game = CorrespondenceGame("g1", Seat(Side.WHITE, "secret-1"), "2.0", 3, "Dad", startedAt = 1L)
    private val populated = CorrespondenceData(
        games = listOf(game), clockOffset = 4321, seats = listOf(PendingSeat("secret-2", "Mum", code = "ABCDEFGH")),
        ticket = OpenTicket("secret-3", 3), noticeShown = true,
    )

    @Test
    fun `the copy holds the Seats, the Seats being taken and the Ticket, but not the clock`() {
        val files = phone("p")
        correspondence(files).save(populated)
        val copy = CorrespondenceData.decode(copyIn(files, "correspondence.json").readText())!!
        assertEquals(populated.copy(clockOffset = 0), copy)
        assertEquals(populated, CorrespondenceStore(CorrespondenceStore.noBackupDir(files)).load(), "the phone's own file is whole")
    }

    @Test
    fun `the Seat secrets are not in filesDir outside the Backup copy`() {
        val files = phone("p")
        correspondence(files).save(populated)
        val outside = files.walkTopDown().filter { it.isFile && !it.path.contains("/shared/") }.toList()
        assertTrue(outside.isEmpty(), "filesDir (Android's Auto Backup) holds none of it: $outside")
        assertTrue(File(CorrespondenceStore.noBackupDir(files), "correspondence.json").isFile)
    }

    @Test
    fun `a replaced phone gets the Games and Seats from the copy`() {
        val old = phone("old")
        correspondence(old).save(populated)
        val new = phone("new")
        copyIn(new, "correspondence.json").also { it.parentFile.mkdirs() }.writeText(copyIn(old, "correspondence.json").readText())
        val loaded = correspondence(new).load()!!
        assertEquals(populated.copy(clockOffset = 0), loaded)
        assertEquals(loaded, CorrespondenceStore(CorrespondenceStore.noBackupDir(new)).load())
    }

    @Test
    fun `a phone that played before the copy came back keeps its Games and gains the restored ones`() {
        val files = phone("p")
        val mine = CorrespondenceGame("g2", Seat(Side.BLACK, "secret-new"), "2.0", 1, "Sam", startedAt = 2L)
        CorrespondenceStore(CorrespondenceStore.noBackupDir(files)).save(CorrespondenceData(games = listOf(mine), clockOffset = 99, noticeShown = false))
        copyIn(files, "correspondence.json").also { it.parentFile.mkdirs() }.writeText(populated.forBackup().encode())
        val loaded = correspondence(files).load()!!
        assertEquals(listOf("g2", "g1"), loaded.games.map { it.gameId })
        assertEquals(99L, loaded.clockOffset)
        assertTrue(loaded.noticeShown)
        assertNull(loaded.ticket, "a Ticket comes back only to a phone with no Game and no Seat in the making")
        assertEquals(listOf("secret-2"), loaded.seats.map { it.secret })
    }

    @Test
    fun `a Seat being taken is dropped when a Game already holds its secret, and a tie keeps this phone's Game`() {
        val mine = game.copy(serverTime = 5)
        val taken = CorrespondenceData(games = listOf(game), seats = listOf(PendingSeat("secret-1", "Dad", code = "ABCDEFGH")))
        val merged = CorrespondenceData(games = listOf(mine)).mergedWith(taken)
        assertTrue(merged.seats.isEmpty())
        assertEquals(5L, merged.games.single().serverTime, "a tie keeps this phone's Game")
    }

    @Test
    fun `a phone carries on a Game from the copy with its Seat, against the Relay (PV52)`() = runBlocking<Unit> {
        val relay = FakeRelay()
        val a = Phone(relay, 1, "a")
        val b = Phone(relay, 2, "b")
        try {
            val invite = assertNotNull(done(a.c.createInvite(Side.WHITE, 3)))
            done(b.c.redeemInvite(assertNotNull(invite.invite?.code)))
            a.c.syncAll()
            val id = invite.gameId
            assertEquals(Stage.ACTIVE, a.game(id).stage)
            done(a.c.play(id, a.move(id, "e2e4")))

            // a's phone is lost; its backups ran; the new phone is restored from them.
            val backedUp = checkNotNull(a.store.load()).forBackup().encode()
            val new = phone("new")
            copyIn(new, "correspondence.json").also { it.parentFile.mkdirs() }.writeText(backedUp)
            val replaced = Correspondence(RelayClient(FlakyTransport(relay, Random(9))), correspondence(new), Major.CURRENT, clock = { relay.now })

            b.c.syncAll()
            done(b.c.play(id, b.move(id, "e7e5")))
            replaced.syncAll()
            assertEquals(relay.entries(id), checkNotNull(replaced.game(id)).entries, "the restored Game reads what happened while the phone was gone")
            val log = checkNotNull(replaced.game(id)?.log)
            done(replaced.play(id, checkNotNull(log.game.position.moveFromUci("d2d4"))))
            assertEquals(3, relay.entries(id).size, "the Relay accepted the Move from the restored Seat")
        } finally {
            a.clean()
            b.clean()
        }
    }
}
