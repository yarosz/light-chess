package com.yarosz.chess.correspondence

import com.yarosz.chess.FriendRows
import com.yarosz.chess.relay.FakeRelay
import com.yarosz.chess.relay.Protocol
import com.yarosz.chess.relay.RelayClient
import com.yarosz.chess.relay.RelayResponse
import com.yarosz.chess.relay.RelayTransport
import com.yarosz.chess.rules.Side
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/**
 * A Game stopped as "Update Chess" (V6) is read again by a Tool of another version, and its Pending
 * Entry sends then; the same version leaves it stopped and sends nothing.
 */
class UpdateChessTest {

    private val relay = FakeRelay()
    private val a = Phone(relay, 1, "a")
    private val b = Phone(relay, 2, "b")

    /** While [later] is set, every request of [a] gets `unsupported_version`: the Relay as a later protocol serves it. */
    private var later = false

    /** Requests [a] made through [open]'s transport, refused or not. */
    private var requests = 0

    private fun open(version: String): Correspondence {
        val transport = RelayTransport { request ->
            requests++
            if (later) RelayResponse(FakeRelay.STATUS.getValue("unsupported_version"), """{"error":{"code":"unsupported_version","message":"a later protocol"}}""")
            else a.transport.exchange(request)
        }
        return Correspondence(RelayClient(transport), a.store, toolVersion = version) { relay.now }
    }

    @AfterTest
    fun cleanUp() {
        a.clean()
        b.clean()
    }

    /** A Game [a] plays White in, stopped as "Update Chess" by Tool [version] with e2e4 as its Pending Entry. */
    private suspend fun stopped(version: String = "1.0.0"): String {
        val invite = assertNotNull(done(a.c.createInvite(Side.WHITE)))
        done(b.c.redeemInvite(assertNotNull(invite.invite?.code)))
        a.c.syncAll()
        val id = invite.gameId
        val old = open(version)
        later = true
        refused(old.play(id, a.move(id, "e2e4")), Refusal.NEEDS_UPDATE)
        later = false
        val game = assertNotNull(old.game(id))
        assertEquals(Halt(HaltReason.NEEDS_UPDATE, "a later protocol", version), game.halt)
        assertEquals("e2e4", game.pending?.uci)
        assertTrue(relay.entries(id).isEmpty())
        return id
    }

    @Test
    fun `another version reads the Game again and sends its Pending Entry`() = runBlocking<Unit> {
        val id = stopped()
        val updated = open("1.1.0")
        assertNull(assertNotNull(updated.game(id)).halt)
        assertTrue(updated.hasWork)
        updated.syncAll()
        assertEquals(listOf("e2e4"), relay.entries(id).map { it.uci })
        val game = assertNotNull(updated.game(id))
        assertNull(game.pending)
        assertNull(game.halt)
        assertEquals(1, game.log?.game?.ply)
        // Saved: a restart of the same version finds the Game going on.
        assertNull(assertNotNull(open("1.1.0").game(id)).halt)
        // The other Seat sees the Move.
        b.c.syncAll()
        assertEquals(1, b.log(id).game.ply)
    }

    @Test
    fun `the same version leaves the Game stopped and sends nothing`() = runBlocking<Unit> {
        val id = stopped()
        val same = open("1.0.0")
        assertEquals(HaltReason.NEEDS_UPDATE, same.game(id)?.halt?.reason)
        assertFalse(same.hasWork)
        val before = requests
        same.syncAll()
        assertEquals(before, requests, "no request")
        assertEquals("e2e4", same.game(id)?.pending?.uci)
        assertTrue(relay.entries(id).isEmpty())
    }

    @Test
    fun `another version that still can't read the Game stops it again, recorded with that version`() = runBlocking<Unit> {
        val id = stopped()
        later = true
        val updated = open("1.1.0")
        assertNull(updated.game(id)?.halt)
        updated.syncAll()
        val game = assertNotNull(updated.game(id))
        assertEquals(Halt(HaltReason.NEEDS_UPDATE, "a later protocol", "1.1.0"), game.halt)
        assertEquals("e2e4", game.pending?.uci, "still kept for the updated Tool")
        assertTrue(relay.entries(id).isEmpty())
        // Saved with the new version: the same version opening again doesn't read it.
        val again = open("1.1.0")
        assertEquals(game.halt, again.game(id)?.halt)
        assertFalse(again.hasWork)
    }

    @Test
    fun `a stop saved with no version is lifted once`() = runBlocking<Unit> {
        val id = stopped("1.0.0")
        // correspondence.json as a Tool before Halt.toolVersion wrote it.
        val file = File(a.dir, CorrespondenceStore.FILE)
        val old = file.readText().replace(""","toolVersion":"1.0.0"""", "").replace(""","pendingDropped":false""", "").replace(""","stoppedAt":null""", "")
        assertTrue("toolVersion" !in old)
        assertTrue(""""halt":{"reason":"NEEDS_UPDATE","detail":"a later protocol"}""" in old, old)
        file.writeText(old)
        val decoded = assertNotNull(CorrespondenceData.decode(old)).game(id)
        assertEquals(Halt(HaltReason.NEEDS_UPDATE, "a later protocol"), decoded?.halt)
        assertEquals("e2e4", decoded?.pending?.uci)
        // Read again even by the version that stopped it, since the file doesn't say which one did.
        later = true
        val reopened = open("1.0.0")
        assertNull(reopened.game(id)?.halt)
        reopened.syncAll()
        assertEquals("1.0.0", reopened.game(id)?.halt?.toolVersion)
        // Now recorded: the same version leaves it stopped.
        assertFalse(open("1.0.0").hasWork)
        later = false
        val updated = open("1.1.0")
        updated.syncAll()
        assertEquals(listOf("e2e4"), relay.entries(id).map { it.uci })
        assertNull(updated.game(id)?.halt)
    }

    @Test
    fun `every other stop stays`() = runBlocking<Unit> {
        val id = stopped()
        for (reason in HaltReason.entries - HaltReason.NEEDS_UPDATE) {
            val saved = assertNotNull(a.store.load())
            a.store.save(saved.with(assertNotNull(saved.game(id)).copy(halt = Halt(reason, "kept"))))
            val updated = open("1.1.0")
            assertEquals(Halt(reason, "kept", stoppedAt = relay.now), updated.game(id)?.halt, "$reason: counted from when this version first saw it (PV101)")
            assertFalse(updated.hasWork, "$reason")
            val before = requests
            updated.syncAll()
            assertEquals(before, requests, "$reason: no request")
        }
        assertTrue(relay.entries(id).isEmpty())
    }

    @Test
    fun `a Game stopped as Update Chess can't be hidden`() = runBlocking<Unit> {
        val id = stopped()
        val same = open("1.0.0")
        refused(same.hide(id), Refusal.NOT_ALLOWED)
        assertFalse(assertNotNull(same.game(id)).hidden)
        assertFalse(assertNotNull(open("1.0.0").game(id)).hidden, "not saved hidden")
    }

    @Test
    fun `a Game hidden while stopped as Update Chess comes back when an update lifts the stop`() = runBlocking<Unit> {
        val id = stopped()
        // Hidden as Chess before this fix allowed.
        val saved = assertNotNull(a.store.load())
        a.store.save(saved.with(assertNotNull(saved.game(id)).copy(hidden = true)))
        val stale = open("1.0.0")
        assertTrue(FriendRows.of(stale.games, stale.seats, relay.now).none { it.gameId == id }, "off Play online while stopped")
        assertEquals(0, Correspondence.slotsUsed(stale.games, stale.seats, stale.ticket))

        val updated = open("1.1.0")
        val lifted = assertNotNull(updated.game(id))
        assertNull(lifted.halt)
        assertFalse(lifted.hidden)
        updated.syncAll()
        assertEquals(listOf("e2e4"), relay.entries(id).map { it.uci })
        assertEquals(1, Correspondence.slotsUsed(updated.games, updated.seats, updated.ticket), "counted in its slot")

        b.c.syncAll()
        done(b.c.play(id, b.move(id, "e7e5")))
        updated.syncAll()
        val game = assertNotNull(updated.game(id))
        assertEquals(2, game.log?.game?.ply, "the opponent's Move is read")
        assertTrue(game.yourMove)
        val row = FriendRows.of(updated.games, updated.seats, relay.now).single { it.gameId == id }
        assertEquals(id, row.gameId, "listed on Play online, the user's Move")
        // Saved unhidden: a relaunch keeps it listed.
        val again = open("1.1.0")
        assertFalse(assertNotNull(again.game(id)).hidden)
        assertTrue(FriendRows.of(again.games, again.seats, relay.now).any { it.gameId == id })
    }

    @Test
    fun `a Game stopped as Update Chess is never removed, by the user or by time (PV101)`() = runBlocking<Unit> {
        val id = stopped()
        refused(open("1.0.0").remove(id), Refusal.NOT_ALLOWED)
        relay.now += 30 * Protocol.DAY_MS
        val same = open("1.0.0")
        same.syncAll()
        val game = assertNotNull(same.game(id), "still on the phone, past any 48 h")
        assertEquals(HaltReason.NEEDS_UPDATE, game.halt?.reason)
        assertNull(game.halt?.stoppedAt)
        assertNull(game.leavesAt)
        assertEquals("e2e4", game.pending?.uci, "the Move waits for the update")
    }
}
