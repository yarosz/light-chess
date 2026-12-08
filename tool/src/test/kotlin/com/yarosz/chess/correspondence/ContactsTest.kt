package com.yarosz.chess.correspondence

import com.yarosz.chess.relay.EntryKind
import com.yarosz.chess.relay.FakeRelay
import com.yarosz.chess.relay.LogEntry
import com.yarosz.chess.relay.Protocol
import com.yarosz.chess.relay.FlakyTransport
import com.yarosz.chess.relay.RelayClient
import com.yarosz.chess.relay.RelayResponse
import com.yarosz.chess.relay.RelayTransport
import com.yarosz.chess.relay.Weather
import com.yarosz.chess.rules.Side
import java.io.File
import java.nio.file.Files
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** Contacts on protocol v3.2 (PV70), two phones through the fake Relay. */
class ContactsTest {
    private val relay = FakeRelay()
    private val a = Phone(relay, 1, "a", contactOffers = true)
    private val b = Phone(relay, 2, "b", contactOffers = true)
    private val phones = mutableListOf(a, b)

    @AfterTest
    fun cleanUp() = phones.forEach { it.clean() }

    /** A code's Game, [a] White, started on both phones. */
    private suspend fun coded(x: Phone = a, y: Phone = b): String {
        val invite = assertNotNull(done(x.c.createInvite(Side.WHITE)))
        done(y.c.redeemInvite(assertNotNull(invite.invite?.code)))
        x.c.syncAll()
        return invite.gameId
    }

    /** A Game Find an opponent paired, on both phones. */
    private suspend fun matched(): String {
        assertNull(done(a.c.findOpponent(3)))
        val game = assertNotNull(done(b.c.findOpponent(3)))
        a.c.syncAll()
        assertEquals(Origin.MATCHED, a.game(game.gameId).origin)
        return game.gameId
    }

    private suspend fun syncBoth(times: Int = 2) = repeat(times) { a.c.syncAll(); b.c.syncAll() }

    private fun file(phone: Phone) = File(phone.dir, CorrespondenceStore.FILE).readText()

    private fun offers(id: String) = relay.entries(id).filter { it.entryKind == EntryKind.CONTACT_OFFER }

    @Test
    fun `a code's Game makes one Contact on each phone, the same secret, named by the Opponent Label, with no key left`() = runBlocking<Unit> {
        val id = coded()
        syncBoth()
        val (ca, cb) = listOf(a, b).map { assertNotNull(it.c.contacts.singleOrNull(), it.name) }
        assertEquals(ca.secret, cb.secret)
        assertEquals(64, ca.secret.length)
        assertEquals(a.game(id).label, ca.name)
        assertEquals(1L, ca.n)
        for (p in listOf(a, b)) {
            val x = assertNotNull(p.game(id).exchange)
            assertEquals(OwnOffer.SENT, x.own)
            assertNotNull(x.contactId)
            assertNull(x.keys, "the private key goes in the save that makes the Contact")
            assertNull(x.otherKey)
            assertEquals(PlayAgain.CONTACT_MADE, p.c.playAgain(id))
            assertTrue(p.game(id).entries.all { it.contactKey == null }, "the log keeps no Contact key")
            assertFalse("privateKey" in file(p), "no private key in the file")
        }
        assertEquals(2, offers(id).size)
        syncBoth(1)
        assertTrue(offers(id).all { it.contactForgotten == true }, "both Seats read past them: the Relay forgot both keys")
        assertNull(a.game(id).userPending)
    }

    @Test
    fun `a code Game's rematch offers nothing, and a Game from a Contact Invite never offers and is never rated`() = runBlocking<Unit> {
        val id = coded()
        syncBoth()
        done(a.c.resign(id))
        b.c.syncAll()
        done(a.c.offerRematch(id))
        b.c.syncAll()
        val rematch = assertNotNull(a.game(id).log?.rematch).ref.gameId
        assertIs<Delivery.Done>(b.c.acceptRematch(id))
        syncBoth()
        assertEquals(Origin.CODE, a.game(rematch).origin)
        assertTrue(offers(rematch).isEmpty())
        assertEquals(PlayAgain.NOT_AVAILABLE, a.c.playAgain(rematch))
        assertEquals(1, a.c.contacts.size)
        assertTrue(a.game(rematch).mayBeRated)
    }

    @Test
    fun `a matched Game offers only on a tap, and the other phone sees it and answers, in either order`() = runBlocking<Unit> {
        for (aFirst in listOf(true, false)) {
            val id = matched()
            syncBoth()
            assertTrue(offers(id).isEmpty(), "no automatic offer after Find an opponent")
            assertEquals(PlayAgain.CAN_OFFER, a.c.playAgain(id))
            val (first, second) = if (aFirst) a to b else b to a
            assertIs<Delivery.Done>(first.c.offerContact(id))
            assertEquals(PlayAgain.OFFERED, first.c.playAgain(id))
            second.c.syncAll()
            assertEquals(PlayAgain.THEY_OFFERED, second.c.playAgain(id))
            assertNotNull(second.game(id).exchange?.otherKey, "saved on first read, before any tap")
            assertIs<Delivery.Done>(second.c.offerContact(id))
            assertEquals(PlayAgain.CONTACT_MADE, second.c.playAgain(id), "the second phone makes it on its own offer")
            first.c.syncAll()
            assertEquals(PlayAgain.CONTACT_MADE, first.c.playAgain(id))
            val secret = first.c.contacts.last().secret
            assertEquals(secret, second.c.contacts.last().secret)
            assertIs<Delivery.Refused>(first.c.offerContact(id), "one offer per Game")
            done(a.c.resign(id))
            syncBoth()
        }
        assertEquals(2, a.c.contacts.size)
        assertNotEquals(a.c.contacts[0].secret, a.c.contacts[1].secret)
    }

    @Test
    fun `the other Seat's key is saved on first read, so it still makes the Contact after the Relay forgot it`() = runBlocking<Unit> {
        val id = matched()
        done(a.c.offerContact(id))
        syncBoth(3)
        assertEquals(true, offers(id).single().contactForgotten, "both read past it: forgotten")
        assertEquals(PlayAgain.THEY_OFFERED, b.c.playAgain(id))
        done(b.c.offerContact(id))
        a.c.syncAll()
        assertEquals(a.c.contacts.single().secret, b.c.contacts.single().secret)
    }

    @Test
    fun `an offer sent offline waits with its key pair, survives a restart, and the retry sends the same key`() = runBlocking<Unit> {
        val id = matched()
        a.weather = Weather(offline = 1.0)
        assertIs<Delivery.Queued>(a.c.offerContact(id))
        val keys = assertNotNull(a.game(id).exchange?.keys)
        assertEquals(keys.contactKey, a.game(id).pending?.contactKey)
        assertTrue(a.game(id).yourMove == (a.log(id).game.position.sideToMove == a.game(id).seat.side), "an offer waiting never hides Your move")
        a.restart()
        assertEquals(keys, a.game(id).exchange?.keys, "saved before the first send")
        a.weather = Weather(lostResponse = 1.0)
        a.c.syncAll()
        assertEquals(keys.contactKey, offers(id).single().contactKey, "stored, its answer lost")
        a.weather = Weather()
        a.c.syncAll()
        assertEquals(OwnOffer.SENT, a.game(id).exchange?.own)
        assertEquals(1, offers(id).size)
        b.c.syncAll()
        done(b.c.offerContact(id))
        a.c.syncAll()
        assertEquals(a.c.contacts.single().secret, b.c.contacts.single().secret)
    }

    @Test
    fun `a Move played while the offer waits goes first, and the offer after it`() = runBlocking<Unit> {
        val id = matched()
        val white = if (a.game(id).seat.side == Side.WHITE) a else b
        white.weather = Weather(offline = 1.0)
        assertIs<Delivery.Queued>(white.c.offerContact(id))
        white.weather = Weather()
        done(white.c.play(id, white.move(id, "e2e4")))
        val kinds = relay.entries(id).map { it.kind }
        assertEquals(listOf("move", "contactOffer"), kinds)
        assertNull(white.game(id).pending)
    }

    @Test
    fun `contact_already_offered with no key of this phone's makes no Contact from that Game`() = runBlocking<Unit> {
        val c = Phone(relay, 3, "c", contactOffers = true) { inner ->
            RelayTransport { request ->
                if (request.path == "/v3/events" && "contactOffer" in request.body.orEmpty()) {
                    RelayResponse(409, """{"error":{"code":"contact_already_offered","message":"an offer from this Seat is stored"}}""")
                } else inner.exchange(request)
            }
        }
        phones += c
        val id = coded(c, b)
        syncBoth()
        c.c.syncAll()
        val x = assertNotNull(c.game(id).exchange)
        assertEquals(OwnOffer.LOST, x.own)
        assertNull(x.keys)
        assertNull(c.game(id).pending)
        assertTrue(c.c.contacts.isEmpty())
        assertEquals(PlayAgain.NOT_AVAILABLE, c.c.playAgain(id))
    }

    @Test
    fun `a key that fails the phone's check is dropped, and this Seat's private key goes at once`() = runBlocking<Unit> {
        val id = matched()
        done(a.c.offerContact(id))
        assertNotNull(a.game(id).exchange?.keys)
        val offCurve = "BAE5LPAW-iedBQPDMFoGUVj8OpboKekkXB4AUq0WA-QkfsN4hBiJAL1eYlmdepDbivGwgY1TxRXfI2GTr3UNHOY"
        val bSide = b.game(id).seat.side
        val log = a.log(id)
        relay.tamper(id) { seq, g, now -> LogEntry(a.game(id).v, g, seq, log.game.ply, bSide, "contactOffer", hash = log.game.position.digest, serverTime = now, contactKey = offCurve) }
        a.c.syncAll()
        val x = assertNotNull(a.game(id).exchange)
        assertEquals(OtherOffer.REFUSED, x.other)
        assertNull(x.keys)
        assertNull(x.otherKey)
        assertNull(a.game(id).halt, "nothing said beyond the Contact not appearing")
        assertTrue(a.c.contacts.isEmpty())
        assertEquals(PlayAgain.NOT_AVAILABLE, a.c.playAgain(id))
    }

    @Test
    fun `an offer lapses when the Relay deletes its Game or the phone drops it`() = runBlocking<Unit> {
        val id = matched()
        done(a.c.offerContact(id))
        assertTrue(a.game(id).exchange!!.awaitingKey)
        relay.now += FakeRelay.RETENTION + Protocol.DAY_MS
        a.c.syncAll()
        assertEquals(HaltReason.GONE, a.game(id).halt?.reason)
        assertNull(a.game(id).exchange?.keys, "the key pair goes with the Game")
        done(a.c.forget(id))
        assertNull(a.c.game(id))
        assertFalse("privateKey" in file(a))
    }

    @Test
    fun `one offer per chain, so a matched Game's rematch can't offer again`() = runBlocking<Unit> {
        val id = matched()
        done(a.c.offerContact(id))
        done(a.c.resign(id))
        b.c.syncAll()
        done(a.c.offerRematch(id))
        b.c.syncAll()
        val rematch = assertNotNull(a.game(id).log?.rematch).ref.gameId
        assertIs<Delivery.Done>(b.c.acceptRematch(id))
        syncBoth()
        assertEquals(Origin.MATCHED, a.game(rematch).origin)
        assertEquals(PlayAgain.NOT_AVAILABLE, a.c.playAgain(rematch), "this phone offered in the chain")
        assertEquals(PlayAgain.THEY_OFFERED, b.c.playAgain(id), "the other phone can still answer in the first Game")
        assertEquals(PlayAgain.THEY_OFFERED, b.c.playAgain(rematch), "or in the rematch")
        done(a.c.forget(id))
        assertEquals(PlayAgain.NOT_AVAILABLE, a.c.playAgain(rematch), "still, after the Game that offered is dropped")
    }

    @Test
    fun `a Relay before 3_2 refuses the key, so the offer is not sent, the key pair goes, and the player may offer again`() = runBlocking<Unit> {
        val id = matched()
        relay.contactKeys = false
        refused(a.c.offerContact(id), Refusal.OFFER_NOT_SENT)
        val x = assertNotNull(a.game(id).exchange)
        assertEquals(OwnOffer.NOT_SENT, x.own)
        assertNull(x.keys)
        assertNull(a.game(id).pending)
        assertEquals(PlayAgain.CAN_OFFER, a.c.playAgain(id))
        relay.contactKeys = true
        done(a.c.offerContact(id))
        assertEquals(1, offers(id).size)
    }

    @Test
    fun `an invite is found on the other phone's sync, starts a Game only on yes, and n moves in the same save`() = runBlocking<Unit> {
        coded()
        syncBoth()
        val contactA = a.c.contacts.single()
        val contactB = b.c.contacts.single()
        val opened = assertNotNull(done(a.c.inviteContact(contactA.id, Side.BLACK, 7)))
        assertEquals(Stage.WAITING, opened.stage)
        assertEquals(Origin.CONTACT, opened.origin)
        assertEquals(contactA.inviteId, opened.contactInvite)
        b.c.syncAll()
        b.c.syncAll()
        val incoming = assertNotNull(b.c.contacts.single().incoming)
        assertEquals(Side.WHITE, incoming.side)
        assertEquals(7, incoming.daysPerMove)
        assertTrue(b.c.contacts.single().news)
        assertTrue(b.c.games.none { it.gameId == opened.gameId }, "never redeemed by itself")
        done(b.c.contactInviteShown(contactB.id))
        assertFalse(b.c.contacts.single().news)

        b.weather = Weather(lostResponse = 1.0)
        refused(b.c.acceptContactInvite(contactB.id), Refusal.OFFLINE)
        assertEquals(1L, b.c.contacts.single().n, "no Game saved, n stays")
        b.restart()
        b.weather = Weather()
        b.c.syncAll()
        val game = b.game(opened.gameId)
        assertEquals(Origin.CONTACT, game.origin)
        assertFalse(game.mayBeRated)
        assertEquals(contactB.name, game.label)
        val saved = assertNotNull(CorrespondenceData.decode(file(b)))
        assertEquals(2L, saved.contacts.single().n, "n moved in the save that holds the Game")
        assertNotNull(saved.game(opened.gameId))
        assertNull(saved.contacts.single().incoming)

        a.c.syncAll()
        assertEquals(Stage.ACTIVE, a.game(opened.gameId).stage)
        assertEquals(2L, a.c.contacts.single().n)
        assertEquals(a.c.contacts.single().inviteId, b.c.contacts.single().inviteId)
        assertEquals(PlayAgain.NOT_AVAILABLE, a.c.playAgain(opened.gameId))
        syncBoth()
        assertTrue(offers(opened.gameId).isEmpty())
    }

    @Test
    fun `an open sent offline is sent again with the same seat secret, and both phones inviting meet at one invite`() = runBlocking<Unit> {
        coded()
        syncBoth()
        a.weather = Weather(lostResponse = 1.0)
        refused(a.c.inviteContact(a.c.contacts.single().id, Side.WHITE, 3), Refusal.OFFLINE)
        assertNotNull(a.c.contacts.single().opening)
        a.weather = Weather()
        refused(b.c.inviteContact(b.c.contacts.single().id, Side.WHITE, 3), Refusal.INVITE_USED)
        assertNotNull(b.c.contacts.single().incoming, "the other phone invited first: its invite shows")
        a.c.syncAll()
        assertNull(a.c.contacts.single().opening)
        assertEquals(1, a.c.games.count { it.stage == Stage.WAITING && it.contactInvite != null }, "the open's retry got the same Game")
    }

    @Test
    fun `deleting a Contact cancels its open invite and tells the other phone nothing`() = runBlocking<Unit> {
        coded()
        syncBoth()
        val opened = assertNotNull(done(a.c.inviteContact(a.c.contacts.single().id, Side.WHITE, 3)))
        done(a.c.deleteContact(a.c.contacts.single().id))
        assertTrue(a.c.contacts.isEmpty())
        assertFalse(relay.exists(opened.gameId), "cancelled on the Relay")
        assertNull(a.c.game(opened.gameId))
        b.c.syncAll()
        assertNull(b.c.contacts.single().incoming)
        done(b.c.inviteContact(b.c.contacts.single().id, Side.BLACK, 3))
        a.c.syncAll()
        assertTrue(a.c.games.none { it.contactInvite != null }, "nothing for a Contact this phone deleted")
    }

    @Test
    fun `a cancelled invite leaves n, and its id can be opened again`() = runBlocking<Unit> {
        coded()
        syncBoth()
        val contact = a.c.contacts.single()
        done(a.c.inviteContact(contact.id, Side.WHITE, 3))
        assertIs<Delivery.Done>(a.c.cancelContactInvite(contact.id))
        assertEquals(1L, a.c.contacts.single().n)
        val again = assertNotNull(done(a.c.inviteContact(contact.id, Side.WHITE, 1)))
        assertEquals(contact.inviteId, again.contactInvite)
    }

    @Test
    fun `renaming a Contact changes only this phone`() = runBlocking<Unit> {
        coded()
        syncBoth()
        val id = a.c.contacts.single().id
        done(a.c.renameContact(id, "  Ana   B  "))
        assertEquals("Ana B", a.c.contacts.single().name)
        refused(a.c.renameContact(id, "  "), Refusal.NOT_ALLOWED)
        assertNotEquals("Ana B", b.c.contacts.single().name)
    }

    @Test
    fun `an old client's half or a key forgotten before it was read makes no Contact`() = runBlocking<Unit> {
        val id = matched()
        val bSide = b.game(id).seat.side
        val log = a.log(id)
        relay.tamper(id) { seq, g, now -> LogEntry(a.game(id).v, g, seq, log.game.ply, bSide, "contactOffer", hash = log.game.position.digest, serverTime = now, contact = "GSMcksf4_j8i3ZEiW_sE09ArXtoA_RhbMqfczAAvLGw") }
        a.c.syncAll()
        assertEquals(OtherOffer.MISSED, a.game(id).exchange?.other)
        assertEquals(PlayAgain.NOT_AVAILABLE, a.c.playAgain(id))
        assertNull(a.game(id).halt)
    }

    @Test
    fun `a file saved before Contacts reads with no origin, no exchange and no Contacts, and may offer on a tap`() {
        val id = "a".repeat(64)
        val old = """{"schemaVersion":1,"games":[{"gameId":"$id","seat":{"side":"white","secret":"${"s".repeat(43)}"},"v":"2.0","daysPerMove":3,""" +
            """"label":"ABCD","startedAt":1790000000000}],"clockOffset":0,"seats":[],"noticeShown":true,"noticeVersion":2}"""
        val data = assertNotNull(CorrespondenceData.decode(old))
        val game = assertNotNull(data.game(id))
        assertEquals(Origin.UNKNOWN, game.origin)
        assertNull(game.exchange)
        assertNull(game.chain)
        assertTrue(data.contacts.isEmpty())
        assertTrue(game.mayBeRated)
        assertEquals(PlayAgain.CAN_OFFER, Contacts.playAgain(data, game, relay.now), "never by itself, on a tap as after Find an opponent")
        val settled = Contacts.settle(data, { error("no automatic offer for an unknown origin") }, { "id" }, now = relay.now)
        assertEquals(data, settled)
    }

    @Test
    fun `Contacts, exchanges and chains survive a save and a load`() = runBlocking<Unit> {
        val id = matched()
        done(a.c.offerContact(id))
        coded()
        syncBoth()
        val saved = assertNotNull(CorrespondenceData.decode(file(a)))
        assertEquals(a.c.contacts, saved.contacts)
        assertEquals(a.c.games, saved.games)
        assertEquals(saved, CorrespondenceData.decode(saved.encode()))
        assertTrue(saved.offeredChains.isNotEmpty())
        assertNotNull(saved.game(id)?.exchange?.keys, "the key pair waits in the file, out of every backup")
        assertEquals(CorrespondenceStore.noBackupDir(File("/x/files")), File("/x/no_backup"))
    }

    /** [id] over by [a]'s resignation, read by [b]. */
    private suspend fun resigned(id: String) {
        done(a.c.resign(id))
        b.c.syncAll()
    }

    /** [id]'s rematch, offered by [by] and accepted by the other phone; its id. */
    private suspend fun rematched(id: String, by: Phone = a): String {
        val other = if (by === a) b else a
        done(by.c.offerRematch(id))
        other.c.syncAll()
        val rematch = assertNotNull(by.game(id).log?.rematch).ref.gameId
        assertIs<Delivery.Done>(other.c.acceptRematch(id))
        syncBoth()
        return rematch
    }

    /** A `contactOffer` of [side]'s appended to [id] on the Relay, with [key] or, if null, an old client's half. */
    private fun tamperOffer(id: String, side: Side, key: String?) {
        val log = a.log(id)
        relay.tamper(id) { seq, g, now ->
            LogEntry(
                a.game(id).v, g, seq, log.game.ply, side, "contactOffer", hash = log.game.position.digest, serverTime = now,
                contactKey = key, contact = if (key == null) "GSMcksf4_j8i3ZEiW_sE09ArXtoA_RhbMqfczAAvLGw" else null,
            )
        }
    }

    @Test
    fun `a finished Game is read once more after its Contact is made, so the Relay forgets both keys`() = runBlocking<Unit> {
        val id = matched()
        resigned(id)
        done(a.c.offerContact(id))
        done(b.c.offerContact(id))
        relay.now += Correspondence.REMATCH_WINDOW_MS + Contacts.SWAP_GRACE_MS / 2
        a.c.syncAll()
        assertEquals(a.c.contacts.single().secret, b.c.contacts.single().secret)
        syncBoth()
        assertEquals(listOf(true, true), offers(id).map { it.contactForgotten }, "both Seats read past both offers")
    }

    @Test
    fun `an offer in a chain's first Game pairs with the other Seat's offer in its rematch`() = runBlocking<Unit> {
        val id = matched()
        done(a.c.offerContact(id))
        resigned(id)
        val rematch = rematched(id)
        assertEquals(PlayAgain.THEY_OFFERED, b.c.playAgain(rematch))
        done(b.c.offerContact(rematch))
        syncBoth()
        assertEquals(a.c.contacts.single().secret, b.c.contacts.single().secret)
        assertEquals(PlayAgain.CONTACT_MADE, a.c.playAgain(id))
        assertEquals(PlayAgain.CONTACT_MADE, b.c.playAgain(rematch))
        for (p in listOf(a, b)) assertTrue(p.c.games.all { it.exchange?.keys == null && it.exchange?.otherKey == null }, "${p.name} holds no key")
        assertEquals(listOf(true), offers(rematch).map { it.contactForgotten })
    }

    @Test
    fun `the phone as it ships makes no Contact offer and reads no Contact Invite`() = runBlocking<Unit> {
        val paths = mutableListOf<String>()
        val inner = FlakyTransport(relay, Random(9))
        val dir = Files.createTempDirectory("correspondence-shipped").toFile()
        try {
            // FriendOwner.of's construction.
            val shipped = Correspondence(RelayClient(RelayTransport { request -> paths += request.path; inner.exchange(request) }), CorrespondenceStore(dir)) { relay.now }
            val invite = assertNotNull(done(shipped.createInvite(Side.WHITE)))
            done(b.c.redeemInvite(assertNotNull(invite.invite?.code)))
            repeat(3) { shipped.syncAll(); b.c.syncAll() }
            val side = assertNotNull(shipped.game(invite.gameId)).seat.side
            assertEquals(listOf(side.opponent), offers(invite.gameId).map { it.side }, "only the other phone offered")
            assertTrue(shipped.contacts.isEmpty())
            assertTrue(paths.none { "contact-invites" in it }, "$paths")
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `turning the automatic offer on later never offers in a Game already started`() = runBlocking<Unit> {
        val c = Phone(relay, 3, "c").also { phones += it }
        val id = coded(c, b)
        syncBoth()
        c.c.syncAll()
        val on = Correspondence(RelayClient(c.transport), c.store, autoOffer = true) { relay.now }
        on.syncAll()
        b.c.syncAll()
        on.syncAll()
        assertEquals(listOf(b.game(id).seat.side), offers(id).map { it.side })
        assertTrue(on.contacts.isEmpty())
    }

    @Test
    fun `an offer of this Seat's that isn't this phone's drops the other Seat's saved key`() = runBlocking<Unit> {
        val id = matched()
        done(b.c.offerContact(id))
        a.c.syncAll()
        assertNotNull(a.game(id).exchange?.otherKey)
        tamperOffer(id, a.game(id).seat.side, ContactCrypto.newKeyPair().contactKey)
        a.c.syncAll()
        val x = assertNotNull(a.game(id).exchange)
        assertEquals(OwnOffer.LOST, x.own)
        assertNull(x.otherKey)
    }

    @Test
    fun `the other Seat's key is dropped when no Game of its chain can offer any more`() = runBlocking<Unit> {
        val id = matched()
        done(a.c.offerContact(id))
        resigned(id)
        val rematch = rematched(id)
        done(a.c.forget(id))
        done(b.c.offerContact(rematch))
        a.c.syncAll()
        assertNull(a.game(rematch).exchange?.otherKey, "the chain offered, from a Game since dropped: no Contact can come")
        assertTrue(a.c.contacts.isEmpty())
        assertEquals(PlayAgain.NOT_AVAILABLE, a.c.playAgain(rematch))
    }

    @Test
    fun `an offer forgotten before this phone read it deletes this Seat's key pair, and an unsent offer is not sent`() = runBlocking<Unit> {
        val sent = matched()
        done(a.c.offerContact(sent))
        tamperOffer(sent, b.game(sent).seat.side, null)
        a.c.syncAll()
        assertEquals(OtherOffer.MISSED, a.game(sent).exchange?.other)
        assertNull(a.game(sent).exchange?.keys)
        done(a.c.resign(sent))
        syncBoth()

        val saved = matched()
        a.weather = Weather(offline = 1.0)
        queued(a.c.offerContact(saved))
        a.weather = Weather()
        tamperOffer(saved, b.game(saved).seat.side, null)
        a.c.syncAll()
        val x = assertNotNull(a.game(saved).exchange)
        assertEquals(OtherOffer.MISSED, x.other)
        assertEquals(OwnOffer.NOT_SENT, x.own)
        assertNull(x.keys)
        assertNull(a.game(saved).pending)
        assertEquals(listOf(b.game(saved).seat.side), offers(saved).map { it.side }, "this Seat's offer was not sent")
    }

    @Test
    fun `a stopped Contact Invite is cancelled, so its Contact can invite again`() = runBlocking<Unit> {
        coded()
        syncBoth()
        val contact = a.c.contacts.single()
        val opened = assertNotNull(done(a.c.inviteContact(contact.id, Side.WHITE, 3)))
        stop(a, opened.gameId)
        a.c.syncAll()
        assertNull(a.c.game(opened.gameId))
        assertFalse(relay.exists(opened.gameId), "cancelled on the Relay")
        assertNotNull(done(a.c.inviteContact(contact.id, Side.WHITE, 3)))
    }

    @Test
    fun `a stopped Contact Invite the other phone took moves n on both phones`() = runBlocking<Unit> {
        coded()
        syncBoth()
        val opened = assertNotNull(done(a.c.inviteContact(a.c.contacts.single().id, Side.WHITE, 3)))
        stop(a, opened.gameId)
        b.c.syncAll()
        done(b.c.acceptContactInvite(b.c.contacts.single().id))
        assertEquals(2L, b.c.contacts.single().n)
        a.c.syncAll()
        assertEquals(2L, a.c.contacts.single().n)
        assertEquals(a.c.contacts.single().inviteId, b.c.contacts.single().inviteId)
    }

    /** [id] stopped Out of Sync in [phone]'s file. */
    private fun stop(phone: Phone, id: String) {
        val saved = assertNotNull(CorrespondenceData.decode(file(phone)))
        phone.store.save(saved.with(phone.game(id).copy(halt = Halt(HaltReason.OUT_OF_SYNC, "test"))))
        phone.restart()
    }

    @Test
    fun `a rematch whose old Game was forgotten before its Seat was taken keeps the chain`() = runBlocking<Unit> {
        val id = matched()
        done(a.c.offerContact(id))
        done(b.c.resign(id))
        a.c.syncAll()
        done(b.c.offerRematch(id))
        a.c.syncAll()
        a.weather = Weather(offline = 1.0)
        refused(a.c.acceptRematch(id), Refusal.OFFLINE)
        a.weather = Weather()
        done(a.c.forget(id))
        a.c.syncAll()
        val rematch = a.c.games.single()
        assertEquals(Origin.MATCHED, rematch.origin)
        assertEquals(id, rematch.chain)
        assertEquals(PlayAgain.NOT_AVAILABLE, a.c.playAgain(rematch.gameId), "this phone offered in the chain")
    }

    @Test
    fun `an offer read just before an entry this Chess doesn't know still makes the Contact`() = runBlocking<Unit> {
        val id = matched()
        done(a.c.offerContact(id))
        tamperOffer(id, b.game(id).seat.side, ContactCrypto.newKeyPair().contactKey)
        val log = a.log(id)
        relay.tamper(id) { seq, g, now -> LogEntry(a.game(id).v, g, seq, log.game.ply, b.game(id).seat.side, "somethingNew", hash = log.game.position.digest, serverTime = now) }
        a.c.syncAll()
        assertEquals(HaltReason.NEEDS_UPDATE, a.game(id).halt?.reason)
        assertEquals(1, a.c.contacts.size)
        assertNull(a.game(id).exchange?.keys)
    }
}
