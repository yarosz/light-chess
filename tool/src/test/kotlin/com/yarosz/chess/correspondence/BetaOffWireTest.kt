package com.yarosz.chess.correspondence

import com.yarosz.chess.relay.FakeRelay
import com.yarosz.chess.relay.RelayClient
import com.yarosz.chess.relay.RelayTransport
import com.yarosz.chess.rules.Side
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/**
 * With beta off, fax numbers send nothing (PV79): two phones play code Games, a Find an opponent Game
 * and rematches through the fake Relay, syncing across the rematch window, and every request they send
 * (method, path, bearer and body, secrets numbered by first use) equals what the Chess before fax
 * numbers sent. `beta-off-wire.txt` was recorded from that Chess (feat/beta 6bb367d) with this test.
 */
class BetaOffWireTest {
    private val relay = FakeRelay()
    private val sent = mutableListOf<String>()
    private val dirs = mutableListOf<File>()

    private val stores = HashMap<String, CorrespondenceStore>()

    private fun phone(name: String, fax: () -> Boolean = { false }, offline: () -> Boolean = { false }): Correspondence {
        val dir = Files.createTempDirectory("wire-$name").toFile().also { dirs += it }
        stores[name] = CorrespondenceStore(dir)
        val transport = RelayTransport { request ->
            if (offline()) throw java.io.IOException("offline")
            sent += listOf(name, request.method, request.path, request.bearer.orEmpty(), request.body.orEmpty()).joinToString(" | ")
            relay.handle(request)
        }
        return Correspondence(RelayClient(transport), CorrespondenceStore(dir), faxNumbers = fax) { relay.now }
    }

    private val a = phone("a")
    private val b = phone("b")

    @AfterTest
    fun cleanUp() = dirs.forEach { it.deleteRecursively() }

    private suspend fun syncBoth() = repeat(2) { a.syncAll(); b.syncAll() }

    private suspend fun throughTheWindow() {
        for (hours in listOf(1L, 24, 46, 2, 1, 24)) {
            relay.now += hours * HOUR
            syncBoth()
        }
    }

    private fun move(phone: Correspondence, id: String, uci: String) =
        checkNotNull(checkNotNull(phone.game(id)?.log).game.position.moveFromUci(uci))

    private suspend fun codeGame(): String {
        val invite = assertNotNull(done(a.createInvite(Side.WHITE)))
        done(b.redeemInvite(assertNotNull(invite.invite?.code)))
        a.syncAll()
        val id = invite.gameId
        done(a.play(id, move(a, id, "e2e4")))
        b.syncAll()
        done(b.play(id, move(b, id, "e7e5")))
        a.syncAll()
        return id
    }

    @Test
    fun `with beta off the phones send exactly what Chess sent before fax numbers`() = runBlocking<Unit> {
        val first = codeGame()
        done(a.resign(first))
        throughTheWindow()

        val declined = codeGame()
        done(b.resign(declined))
        syncBoth()
        done(a.offerRematch(declined))
        b.syncAll()
        done(b.declineRematch(declined))
        throughTheWindow()

        assertEquals(null, done(a.findOpponent(3)))
        val matched = assertNotNull(done(b.findOpponent(3))).gameId
        a.syncAll()
        done(a.resign(matched))
        syncBoth()
        done(b.offerRematch(matched))
        a.syncAll()
        done(a.acceptRematch(matched))
        b.syncAll()
        val rematch = checkNotNull(a.games.firstOrNull { it.rematchOf == matched }).gameId
        done(b.resign(rematch))
        throughTheWindow()

        val actual = numbered(sent).joinToString("\n", postfix = "\n")
        File("build/beta-off-wire.txt").writeText(actual)
        val golden = checkNotNull(javaClass.getResource("/beta-off-wire.txt")) { "no golden: see build/beta-off-wire.txt" }.readText()
        assertEquals(golden, actual)
    }

    @Test
    fun `a phone turned off after fax numbers sends only the cancel and read that withdraw them, and no other fax-number request`() = runBlocking<Unit> {
        var cOn = true
        var cOffline = false
        val c = phone("c", fax = { cOn }, offline = { cOffline })
        val d = phone("d", fax = { true })
        val e = phone("e", fax = { true })
        suspend fun exchange(other: Correspondence) {
            val invite = assertNotNull(done(c.createInvite(Side.WHITE)))
            done(other.redeemInvite(assertNotNull(invite.invite?.code)))
            repeat(2) { c.syncAll(); other.syncAll() }
            done(c.resign(invite.gameId))
            repeat(2) { c.syncAll(); other.syncAll() }
        }
        exchange(d)
        exchange(e)
        assertEquals(2, c.contacts.size)
        val toD = c.contacts.first { d.contacts.single().secret == it.secret }
        val toE = c.contacts.first { it.id != toD.id }
        assertNotNull(done(c.inviteContact(toD.id, Side.WHITE, 3)), "an open invite")
        done(e.inviteContact(e.contacts.single().id, Side.WHITE, 3))
        c.syncAll()
        cOffline = true
        assertEquals(Refusal.OFFLINE, (c.acceptContactInvite(toE.id) as Delivery.Refused).reason, "a deferred yes")
        cOffline = false

        val before = sent.size
        cOn = false
        c.withdrawFaxNumbers()
        c.syncAll()
        val code = assertNotNull(done(c.createInvite(Side.BLACK)))
        done(b.redeemInvite(assertNotNull(code.invite?.code)))
        repeat(3) { c.syncAll(); b.syncAll() }
        val fromC = sent.drop(before).filter { it.startsWith("c | ") }
        val contactRequests = fromC.filter { "contact" in it }
        assertEquals(listOf("POST /v3/contact-invites/read", "POST /v3/contact-invites/cancel"), contactRequests.map { it.split(" | ").let { p -> "${p[1]} ${p[2]}" } })
        assertTrue(toE.inviteId in contactRequests[0], "the read is of the yes's id(n)")
        assertTrue(fromC.none { "contactKey" in it || "contactOffer" in it }, fromC.joinToString("\n"))
        val saved = assertNotNull(stores.getValue("c").load())
        assertTrue(saved.seats.isEmpty(), "the yes that never landed is gone")
        assertTrue(saved.games.none { it.contactInvite != null && it.stage == Stage.WAITING }, "the invite is cancelled")
        assertEquals(2, saved.contacts.size, "the Contacts stay, hidden")
    }

    /** Every secret, token and code replaced by its order of first use, since each run draws fresh ones. */
    private fun numbered(lines: List<String>): List<String> {
        val names = LinkedHashMap<String, String>()
        fun name(value: String) = names.getOrPut(value) { "<${names.size + 1}>" }
        val field = Regex("\"(\\w*(?:[Ss]ecret|[Tt]oken|[Cc]ode))\":\"([^\"]+)\"")
        return lines.map { line ->
            val parts = line.split(" | ").toMutableList()
            if (parts[3].isNotEmpty()) parts[3] = name(parts[3])
            parts[4] = field.replace(parts[4]) { m -> "\"${m.groupValues[1]}\":\"${name(m.groupValues[2])}\"" }
            parts.joinToString(" | ")
        }
    }

    private companion object {
        const val HOUR = 3_600_000L
    }
}
