package com.yarosz.chess

import com.yarosz.chess.correspondence.ContactExchange
import com.yarosz.chess.correspondence.Contacts
import com.yarosz.chess.correspondence.Delivery
import com.yarosz.chess.correspondence.Refusal
import com.yarosz.chess.correspondence.Correspondence
import com.yarosz.chess.correspondence.CorrespondenceData
import com.yarosz.chess.correspondence.CorrespondenceGame
import com.yarosz.chess.correspondence.OwnOffer
import com.yarosz.chess.correspondence.Phone
import com.yarosz.chess.correspondence.PlayAgain
import com.yarosz.chess.correspondence.ExchangeAsk
import com.yarosz.chess.correspondence.done
import com.yarosz.chess.correspondence.queued
import com.yarosz.chess.correspondence.refused
import com.yarosz.chess.relay.Weather
import com.yarosz.chess.relay.FakeRelay
import com.yarosz.chess.relay.EntryKind
import com.yarosz.chess.relay.Protocol
import com.yarosz.chess.relay.RelayTransport
import com.yarosz.chess.rules.Side
import java.time.ZoneOffset
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/**
 * "Exchange fax numbers" and the Fax numbers pages (PV70; owner, 2026-12-08), as the screens show them,
 * between two phones through the fake Relay with no automatic offer.
 */
class FaxNumbersTest {
    private val relay = FakeRelay()

    /** The bodies of every request [a] sends: a `/v3/sync` read names the Games it reads. */
    private val aSent = mutableListOf<String>()
    private val a = Phone(relay, 11, "a", wrap = { inner -> RelayTransport { request -> aSent += request.body.orEmpty(); inner.exchange(request) } })
    private val b = Phone(relay, 12, "b")

    @AfterTest
    fun cleanUp() = listOf(a, b).forEach { it.clean() }

    private suspend fun syncBoth(times: Int = 2) = repeat(times) { a.c.syncAll(); b.c.syncAll() }

    /** A Game Find an opponent paired, over by [a]'s resignation, on both phones. */
    private suspend fun finishedMatch(): String {
        assertNull(done(a.c.findOpponent(3)))
        val id = assertNotNull(done(b.c.findOpponent(3))).gameId
        a.c.syncAll()
        done(a.c.resign(id))
        syncBoth()
        return id
    }

    private fun menu(phone: Phone, id: String) =
        FriendMenu.of(phone.game(id), FriendState(phone.c.games, playAgain = phone.c.playAgain()), confirming = null)

    @Test
    fun `leaving a finished Find-an-opponent board asks once, and never again for that Game`() = runBlocking<Unit> {
        val id = finishedMatch()
        assertTrue(Exchange.asksOnLeaving(a.game(id), a.c.playAgain(id), a.c.exchangeAsked()[id]))
        a.c.exchangeAsked(id, ExchangeAsk.ON_LEAVING)
        a.restart()
        assertFalse(Exchange.asksOnLeaving(a.game(id), a.c.playAgain(id), a.c.exchangeAsked()[id]), "asked once, saved")
        assertEquals(UiCopy.EXCHANGE_FAX_NUMBERS, menu(a, id).first().text, "NO is not now: the Menu still asks")
        assertEquals(FriendMenuEntry.EXCHANGE, menu(a, id).first().entry)
    }

    @Test
    fun `a Game still being played neither asks nor offers the Menu row`() = runBlocking<Unit> {
        assertNull(done(a.c.findOpponent(3)))
        val id = assertNotNull(done(b.c.findOpponent(3))).gameId
        a.c.syncAll()
        assertFalse(Exchange.asksOnLeaving(a.game(id), a.c.playAgain(id), a.c.exchangeAsked()[id]))
        assertTrue(menu(a, id).none { it.text == UiCopy.EXCHANGE_FAX_NUMBERS })
    }

    @Test
    fun `a code Game exchanges fax numbers by itself, never asks, and its rematch offers nothing (PV79)`() = runBlocking<Unit> {
        val c = Phone(relay, 13, "c", contactOffers = true)
        val d = Phone(relay, 14, "d", contactOffers = true)
        try {
            val invite = assertNotNull(done(c.c.createInvite(Side.WHITE)))
            done(d.c.redeemInvite(assertNotNull(invite.invite?.code)))
            val id = invite.gameId
            repeat(3) { c.c.syncAll(); d.c.syncAll() }
            assertEquals(c.c.contacts.single().secret, d.c.contacts.single().secret, "adding them is the code's purpose")
            done(c.c.resign(id))
            repeat(2) { c.c.syncAll(); d.c.syncAll() }
            assertFalse(Exchange.asksOnLeaving(c.game(id), c.c.playAgain(id), c.c.exchangeAsked()[id]))
            assertNull(Exchange.menuItem(c.game(id), c.c.playAgain(id)), "exchanged: no Menu row")
            done(c.c.offerRematch(id))
            d.c.syncAll()
            done(d.c.acceptRematch(id))
            c.c.syncAll()
            val rematch = c.c.games.single { it.rematchOf == id }
            done(c.c.resign(rematch.gameId))
            repeat(2) { c.c.syncAll(); d.c.syncAll() }
            assertNull(Exchange.menuItem(c.game(rematch.gameId), c.c.playAgain(rematch.gameId)))
            assertEquals(1, c.c.contacts.size)
        } finally {
            c.clean()
            d.clean()
        }
    }

    @Test
    fun `YES shows the wait in the Menu, the other phone is told, asked on opening once, and both get the Contact`() = runBlocking<Unit> {
        val id = finishedMatch()
        val label = a.game(id).label
        done(a.c.offerContact(id))
        a.c.nameExchange(id, "Anna")
        assertEquals(UiCopy.waitingToSayYes("Anna"), menu(a, id).first().text)
        assertTrue(menu(a, id).first().lighten)
        assertNull(menu(a, id).first().entry)

        val beforeB = b.c.games
        b.c.syncAll()
        assertEquals(PlayAgain.THEY_OFFERED, b.c.playAgain(id))
        val news = NotificationRules.news(beforeB, null, b.c.games).getValue(id)
        assertEquals(NotificationKind.EXCHANGE_ASKED, news.kind)
        assertTrue(Exchange.asksOnOpening(b.game(id), b.c.playAgain(id), b.c.exchangeAsked()[id]))
        val page = Exchange.page(b.game(id).label, Exchange.question(b.c.playAgain(id)))
        assertEquals(UiCopy.exchangeAnswerNote(b.game(id).label), page.notes.first())
        assertEquals(FriendMenuEntry.EXCHANGE, menu(b, id).first().entry)
        b.c.exchangeAsked(id, ExchangeAsk.THEY_ASKED)
        assertFalse(Exchange.asksOnOpening(b.game(id), b.c.playAgain(id), b.c.exchangeAsked()[id]), "opening answers once")

        val bBefore = b.c.games
        done(b.c.offerContact(id))
        assertTrue(NotificationRules.news(bBefore, null, b.c.games).values.none { it.kind == NotificationKind.EXCHANGE_MADE }, "its own yes is no news")
        val aBefore = a.c.games
        syncBoth()
        assertEquals(UiCopy.saidYes("Anna"), NotificationRules.news(aBefore, null, a.c.games).getValue(id).text)
        val ca = assertNotNull(a.c.contacts.singleOrNull())
        val cb = assertNotNull(b.c.contacts.singleOrNull())
        assertEquals(ca.secret, cb.secret)
        assertEquals("Anna", ca.name, "Name them, typed before the Contact was made")
        assertEquals(label.length, cb.name.length, "back on Name them keeps the Opponent Label")
        assertNull(Exchange.menuItem(a.game(id), a.c.playAgain(id)), "exchanged: the row goes")
    }

    @Test
    fun `FAX #'s asterisk, the list, an invite sent and received, a no, a lapse and Forget`() = runBlocking<Unit> {
        val id = finishedMatch()
        assertFalse(FaxNumbers.listUnseen(a.c.contacts), "no asterisk before the first Contact")
        done(a.c.offerContact(id))
        syncBoth()
        done(b.c.offerContact(id))
        syncBoth()
        val ca = a.c.contacts.single()
        assertTrue(FaxNumbers.listUnseen(a.c.contacts))
        a.c.contactShown(ca.id)
        assertFalse(FaxNumbers.listUnseen(a.c.contacts))
        assertEquals(listOf(ca.name), FaxNumbers.list(a.c.contacts, a.c.games, relay.now).map { it.text })

        val page = FaxNumbers.contactPage(ca, a.c.games, relay.now, confirmingForget = false, zone = ZoneOffset.UTC)
        assertEquals(
            listOf(UiCopy.INVITE_TO_GAME, UiCopy.RENAME, UiCopy.forgetContact(ca.name)),
            page.filter { it.entry != null }.map { it.text },
        )
        assertTrue(page.last().text.matches(Regex("""First played \d{4}\.\d{2}\.\d{2}""")), page.last().text)
        val forget = FaxNumbers.contactPage(ca, a.c.games, relay.now, confirmingForget = true)
        assertTrue(forget.any { it.text == UiCopy.FORGET_CONFIRM && it.entry == ContactEntry.FORGET })
        assertTrue(forget.any { it.text == UiCopy.forgetNote(ca.name) && it.entry == null })

        done(a.c.inviteContact(ca.id, Side.WHITE, 3))
        val sentRow = FaxNumbers.list(a.c.contacts, a.c.games, relay.now).single()
        assertEquals("${ca.name} · Expires in 48h", sentRow.text)
        assertEquals(listOf(UiCopy.waitingFor(ca.name), "Expires in 48h"), FaxNumbers.sent(a.c.contacts.single(), a.c.games, relay.now).lines)
        val onPlayOnline = FriendRows.of(a.c.games, a.c.seats, relay.now).single { it.gameId == FaxNumbers.invitation(a.c.contacts.single(), a.c.games)?.gameId }
        assertEquals("Invite to ${ca.name} · Expires in 48h", onPlayOnline.text, "a row on Play online, like an unused code")

        b.c.syncAll()
        val cb = b.c.contacts.single()
        val row = FaxNumbers.incomingRows(b.c.contacts, relay.now).single()
        assertEquals("${cb.name}* · Invites you · 48h", row.text)
        assertTrue(FriendRows.anyUnseen(b.c.games, b.c.seats, null, relay.now, emptySet(), b.c.contacts))
        assertEquals("Play ${cb.name} at 3 days per move?", UiCopy.playAt(cb.name, cb.incoming?.daysPerMove))
        assertEquals("You play Black. Expires in 48h.", UiCopy.youPlay(assertNotNull(cb.incoming).side, cb.incoming!!.expiresAt - relay.now))
        b.c.contactInviteShown(cb.id)
        assertEquals("${cb.name} · Invites you · 48h", FaxNumbers.incomingRows(b.c.contacts, relay.now).single().text)
        b.c.declineContactInvite(cb.id)
        assertTrue(FaxNumbers.incomingRows(b.c.contacts, relay.now).isEmpty(), "NO: the invite shows no more")

        relay.now += 49 * 3_600_000L
        syncBoth()
        val lapsed = a.c.contacts.single()
        assertTrue(lapsed.unanswered)
        assertEquals(listOf(UiCopy.didntAnswer(ca.name)), FaxNumbers.sent(lapsed, a.c.games, relay.now).lines)
        assertEquals(UiCopy.didntAnswer(ca.name), FaxNumbers.contactPage(lapsed, a.c.games, relay.now, false).first().text)
        assertTrue(FaxNumbers.listUnseen(a.c.contacts))
        a.c.contactShown(ca.id)
        assertFalse(a.c.contacts.single().unanswered)
        assertEquals(UiCopy.INVITE_TO_GAME, FaxNumbers.contactPage(a.c.contacts.single(), a.c.games, relay.now, false).first().text)
    }

    @Test
    fun `beta off hides the Contacts and stops their reads, and on again shows them (PV79)`() = runBlocking<Unit> {
        val id = finishedMatch()
        done(a.c.offerContact(id))
        syncBoth()
        done(b.c.offerContact(id))
        syncBoth()
        val made = a.c.contacts.single()
        done(b.c.inviteContact(b.c.contacts.single().id, Side.WHITE, 3))

        a.faxNumbers = false
        val before = relay.requests.size
        a.c.syncAll()
        assertTrue(a.c.contacts.isEmpty(), "hidden")
        assertTrue(a.c.playAgain().isEmpty())
        assertTrue(relay.requests.drop(before).none { "contact-invites" in it }, "${relay.requests.drop(before)}")
        refused(a.c.inviteContact(made.id, Side.WHITE, 3), Refusal.NOT_ALLOWED)

        a.faxNumbers = true
        a.c.syncAll()
        assertEquals(made.secret, a.c.contacts.single().secret, "kept on the phone")
        assertNotNull(a.c.contacts.single().invitesYou, "reads again")
    }

    @Test
    fun `an offer saved offline is held back while beta is off, and sent once it is on (PV79)`() = runBlocking<Unit> {
        val id = finishedMatch()
        b.weather = Weather(offline = 1.0)
        queued(b.c.offerContact(id))
        b.weather = Weather()
        b.faxNumbers = false
        val before = relay.requests.size
        b.c.syncAll()
        assertTrue(relay.requests.drop(before).none { it.startsWith("POST /v3/events") }, "${relay.requests.drop(before)}")
        assertNull(b.game(id).pending, "no Pending Entry while off")
        assertEquals(OwnOffer.SAVED, b.game(id).exchange?.own)
        refused(b.c.offerContact(id), Refusal.NOT_ALLOWED)

        b.faxNumbers = true
        b.c.syncAll()
        assertEquals(OwnOffer.SENT, b.game(id).exchange?.own)
    }

    private suspend fun exchanged(): String {
        val id = finishedMatch()
        done(a.c.offerContact(id))
        syncBoth()
        done(b.c.offerContact(id))
        syncBoth()
        return id
    }

    private fun contactRequestsSince(before: Int) = relay.requests.drop(before).filter { "contact-invites" in it }

    @Test
    fun `a yes to an invite saved offline is not redeemed while beta is off, and is once it is on (PV79)`() = runBlocking<Unit> {
        exchanged()
        done(b.c.inviteContact(b.c.contacts.single().id, Side.WHITE, 3))
        a.c.syncAll()
        val contact = a.c.contacts.single().id
        a.weather = Weather(offline = 1.0)
        refused(a.c.acceptContactInvite(contact), Refusal.OFFLINE)
        a.weather = Weather()
        a.faxNumbers = false
        assertTrue(a.c.seats.isEmpty(), "the yes is hidden with its Contact")
        val before = relay.requests.size
        a.c.syncAll()
        assertEquals(emptyList(), contactRequestsSince(before))
        a.faxNumbers = true
        assertEquals(1, a.c.seats.size)
        a.c.syncAll()
        assertTrue("POST /v3/contact-invites/redeem" in contactRequestsSince(before))
        assertTrue(a.c.games.any { it.contactId == contact && it.startedAt != null })
    }

    @Test
    fun `beta off hides this phone's invite to a Contact and frees its slot, and on again shows it (PV79)`() = runBlocking<Unit> {
        exchanged()
        val invite = assertNotNull(done(a.c.inviteContact(a.c.contacts.single().id, Side.WHITE, 3)))
        fun slots() = Correspondence.slotsUsed(a.c.games, a.c.seats, a.c.ticket, a.c.contacts)
        val on = slots()
        a.faxNumbers = false
        assertNull(a.c.games.firstOrNull { it.gameId == invite.gameId })
        assertEquals(on - 1, slots())
        a.faxNumbers = true
        assertNotNull(a.c.games.firstOrNull { it.gameId == invite.gameId })
        assertEquals(on, slots())
    }

    @Test
    fun `a cancel saved offline is not sent while beta is off, nor can the Game be cancelled, until it is on (PV79)`() = runBlocking<Unit> {
        exchanged()
        val contact = a.c.contacts.single().id
        val invite = assertNotNull(done(a.c.inviteContact(contact, Side.WHITE, 3)))
        a.weather = Weather(offline = 1.0)
        queued(a.c.cancelContactInvite(contact))
        a.weather = Weather()
        a.faxNumbers = false
        val before = relay.requests.size
        a.c.syncAll()
        refused(a.c.cancelInvite(invite.gameId), Refusal.NOT_ALLOWED)
        assertTrue(relay.requests.drop(before).none { "contact-invites" in it || invite.gameId in it }, "${relay.requests.drop(before)}")
        a.faxNumbers = true
        a.c.syncAll()
        assertTrue("POST /v3/contact-invites/cancel" in contactRequestsSince(before))
        assertNull(a.c.game(invite.gameId))
    }

    @Test
    fun `YES to an invite received starts the Game`() = runBlocking<Unit> {
        val id = finishedMatch()
        done(a.c.offerContact(id))
        syncBoth()
        done(b.c.offerContact(id))
        syncBoth()
        done(a.c.inviteContact(a.c.contacts.single().id, Side.WHITE, 3))
        b.c.syncAll()
        val game = assertNotNull(done(b.c.acceptContactInvite(b.c.contacts.single().id)))
        assertEquals(Side.BLACK, game.seat.side)
        assertTrue(FaxNumbers.incomingRows(b.c.contacts, relay.now).isEmpty())
        a.c.syncAll()
        assertNull(FaxNumbers.invitation(a.c.contacts.single(), a.c.games), "the Game started")
        assertTrue(a.c.games.any { it.gameId == game.gameId && it.startedAt != null })
    }

    @Test
    fun `after NO to their invite, the Contact's page says when it ends instead of offering a dead invite, then invites`() = runBlocking<Unit> {
        val id = finishedMatch()
        done(a.c.offerContact(id))
        syncBoth()
        done(b.c.offerContact(id))
        syncBoth()
        done(a.c.inviteContact(a.c.contacts.single().id, Side.WHITE, 3))
        b.c.syncAll()
        val mira = b.c.contacts.single()
        b.c.declineContactInvite(mira.id)
        val page = FaxNumbers.contactPage(b.c.contacts.single(), b.c.games, relay.now, false)
        assertEquals(UiCopy.inviteEnds(mira.name, 48 * 3_600_000L), page.first().text)
        assertEquals("${mira.name}'s invite ends in 48h", page.first().text)
        assertTrue(page.first().lighten)
        assertTrue(page.none { it.entry == ContactEntry.INVITE }, "no invite can go while theirs is open")

        relay.now += 49 * 3_600_000L
        val ended = FaxNumbers.contactPage(b.c.contacts.single(), b.c.games, relay.now, false)
        assertEquals(ContactEntry.INVITE, ended.first().entry, "ended, though no read has dropped it yet")
        assertNotNull(done(b.c.inviteContact(mira.id, Side.WHITE, 3)), "INVITE reads the ended invite away first")
    }

    @Test
    fun `a chain asks once on leaving and once on opening, across its rematches`() = runBlocking<Unit> {
        val id = finishedMatch()
        a.c.exchangeAsked(id, ExchangeAsk.ON_LEAVING)
        done(a.c.offerRematch(id))
        b.c.syncAll()
        done(b.c.acceptRematch(id))
        a.c.syncAll()
        val rematch = a.c.games.single { it.rematchOf == id }.gameId
        done(a.c.resign(rematch))
        syncBoth()
        assertEquals(PlayAgain.CAN_OFFER, a.c.playAgain(rematch))
        assertFalse(Exchange.asksOnLeaving(a.game(rematch), a.c.playAgain(rematch), a.c.exchangeAsked()[rematch]), "the chain asked already")

        done(a.c.offerContact(rematch))
        syncBoth()
        assertTrue(Exchange.asksOnOpening(b.game(id), b.c.playAgain(id), b.c.exchangeAsked()[id]))
        b.c.exchangeAsked(id, ExchangeAsk.THEY_ASKED)
        assertFalse(Exchange.asksOnOpening(b.game(rematch), b.c.playAgain(rematch), b.c.exchangeAsked()[rematch]), "answered in one Game of the chain")
        assertFalse(Exchange.asksOnLeaving(b.game(rematch), b.c.playAgain(rematch), b.c.exchangeAsked()[rematch]))
    }

    @Test
    fun `an ask after a rematch is still read by the other phone, and both make the Contact`() = runBlocking<Unit> {
        val id = finishedMatch()
        done(a.c.offerRematch(id))
        b.c.syncAll()
        done(b.c.acceptRematch(id))
        syncBoth()
        val rematch = b.c.games.single { it.rematchOf == id }.gameId
        // The old rule stopped reading a finished Game once its rematch was answered: b never saw the ask.
        done(a.c.offerContact(id))
        syncBoth()
        assertEquals(PlayAgain.THEY_OFFERED, b.c.playAgain(id))
        assertEquals(PlayAgain.THEY_OFFERED, b.c.playAgain(rematch))

        // b answers from the rematch, which a reads; b reads a's key in the old Game, past the window too.
        done(b.c.resign(rematch))
        syncBoth()
        done(b.c.offerContact(rematch))
        relay.now += Correspondence.REMATCH_WINDOW_MS + Contacts.EXCHANGE_GRACE_MS / 2
        syncBoth()
        val ca = assertNotNull(a.c.contacts.singleOrNull(), "a made the Contact")
        val cb = assertNotNull(b.c.contacts.singleOrNull(), "b made it too: never one side only")
        assertEquals(ca.secret, cb.secret)
    }

    @Test
    fun `the ask is news only before this phone's own yes, and their yes after it is news however it lands`() = runBlocking<Unit> {
        val game = a.game(finishedMatch())
        fun with(own: OwnOffer, otherKey: String? = null, contactId: String? = null) =
            game.copy(exchange = ContactExchange(own = own, otherKey = otherKey, contactId = contactId))
        fun news(before: CorrespondenceGame, after: CorrespondenceGame) = NotificationRules.news(listOf(before), null, listOf(after))[game.gameId]?.kind

        assertEquals(NotificationKind.EXCHANGE_ASKED, news(with(OwnOffer.NONE), with(OwnOffer.NONE, otherKey = "k")))
        assertEquals(NotificationKind.EXCHANGE_MADE, news(with(OwnOffer.SAVED), with(OwnOffer.SAVED, otherKey = "k")), "said yes, not yet sent: their key is their yes")
        assertEquals(NotificationKind.EXCHANGE_MADE, news(with(OwnOffer.SENT), with(OwnOffer.SENT, contactId = "c")))
        assertNull(news(with(OwnOffer.SAVED, otherKey = "k"), with(OwnOffer.SENT, contactId = "c")), "told once")
        assertNull(news(with(OwnOffer.NONE, otherKey = "k"), with(OwnOffer.SENT, contactId = "c")), "the player's own yes to their ask")
    }

    /** [id]'s chain's exchange deadline on [phone]: the rematch window of its latest finished Game. */
    private fun deadline(phone: Phone, id: String) = phone.game(id).let { assertNotNull(it.closedAt) + Correspondence.REMATCH_WINDOW_MS }

    private fun readsOf(id: String) = aSent.count { it.contains(id) }

    @Test
    fun `an ask made late and never read lapses after the grace, with no wait, keys, reads or row`() = runBlocking<Unit> {
        val id = finishedMatch()
        val end = deadline(a, id)
        relay.now = end - 3_600_000L
        done(a.c.offerContact(id))
        assertEquals(UiCopy.waitingToSayYes(a.game(id).label), menu(a, id).first().text)

        relay.now = end + Contacts.EXCHANGE_GRACE_MS / 2
        val before = readsOf(id)
        a.c.syncAll()
        assertTrue(readsOf(id) > before, "read through the grace for an answer sent just before the deadline")
        assertEquals(PlayAgain.OFFERED, a.c.playAgain(id))

        relay.now = end + Contacts.EXCHANGE_GRACE_MS
        assertNull(Exchange.menuItem(a.game(id), a.c.playAgain(id)), "the waiting line goes at the lapse, before any save")
        a.c.syncAll()
        assertNull(a.game(id).exchange?.keys, "the private key is deleted")
        assertNull(a.game(id).exchange?.otherKey)
        assertEquals(PlayAgain.NOT_AVAILABLE, a.c.playAgain(id))
        assertNull(Exchange.menuItem(a.game(id), a.c.playAgain(id)), "nothing to do: one offer per chain (409)")
        val lapsed = readsOf(id)
        repeat(3) { a.c.syncAll() }
        assertEquals(lapsed, readsOf(id), "no more reads for that Game")
        assertTrue(a.c.contacts.isEmpty())

        b.c.syncAll()
        assertEquals(PlayAgain.NOT_AVAILABLE, b.c.playAgain(id), "the other phone, past its window, never read the ask")
        assertTrue(b.c.contacts.isEmpty())
    }

    @Test
    fun `a yes just before the deadline, read by the asker within the grace, makes the same Contact on both phones`() = runBlocking<Unit> {
        val id = finishedMatch()
        done(a.c.offerContact(id))
        syncBoth()
        relay.now = deadline(b, id) - 60_000L
        assertEquals(PlayAgain.THEY_OFFERED, b.c.playAgain(id))
        done(b.c.offerContact(id))
        relay.now = deadline(a, id) + Contacts.EXCHANGE_GRACE_MS - 3_600_000L
        a.c.syncAll()
        val ca = assertNotNull(a.c.contacts.singleOrNull())
        val cb = assertNotNull(b.c.contacts.singleOrNull())
        assertEquals(ca.secret, cb.secret)
    }

    @Test
    fun `a yes after the deadline is refused, sends nothing, and makes no Contact on either phone`() = runBlocking<Unit> {
        val id = finishedMatch()
        done(a.c.offerContact(id))
        syncBoth()
        relay.now = deadline(b, id)
        assertEquals(PlayAgain.NOT_AVAILABLE, b.c.playAgain(id))
        val refused = assertIs<Delivery.Refused>(b.c.offerContact(id))
        assertEquals(Refusal.NOT_ALLOWED, refused.reason)
        assertNull(b.game(id).exchange?.keys, "no key pair made")
        relay.now += 3_600_000L
        syncBoth()
        assertEquals(1, a.game(id).entries.count { it.entryKind == EntryKind.CONTACT_OFFER }, "only the ask is on the Relay")
        assertTrue(a.c.contacts.isEmpty())
        assertTrue(b.c.contacts.isEmpty())
    }

    @Test
    fun `the other phone's unanswered ask goes at the deadline, its asterisk and saved key with it`() = runBlocking<Unit> {
        val id = finishedMatch()
        val center = NotificationCenter(null, object : Notifier {
            override fun granted() = false
            override fun post(lines: NotificationText) = Unit
            override fun cancel() = Unit
        }, b.c.games, null)
        done(a.c.offerContact(id))
        b.c.syncAll()
        center.record(b.c.games, null, relay.now, faxNumbers = true)
        assertTrue(id in center.data.value.unseenGames, "the ask's asterisk")
        assertEquals(FriendMenuEntry.EXCHANGE, menu(b, id).first().entry)
        assertNotNull(b.game(id).exchange?.otherKey)

        relay.now = deadline(b, id)
        assertFalse(Exchange.asksOnOpening(b.game(id), b.c.playAgain(id), b.c.exchangeAsked()[id]), "the question goes")
        assertTrue(menu(b, id).none { it.entry == FriendMenuEntry.EXCHANGE }, "so does the Menu row")
        b.c.syncAll()
        assertNull(b.game(id).exchange?.otherKey, "the saved key is deleted")
        center.record(b.c.games, null, relay.now, faxNumbers = true)
        assertFalse(id in center.data.value.unseenGames, "and the asterisk")
    }

    @Test
    fun `a rematch started before the deadline moves it`() = runBlocking<Unit> {
        val id = finishedMatch()
        val first = deadline(a, id)
        relay.now = first - 3_600_000L
        done(a.c.offerRematch(id))
        b.c.syncAll()
        done(b.c.acceptRematch(id))
        a.c.syncAll()
        val rematch = a.c.games.single { it.rematchOf == id }.gameId
        done(a.c.resign(rematch))
        syncBoth()
        relay.now = first + Contacts.EXCHANGE_GRACE_MS
        assertEquals(deadline(a, rematch), Contacts.deadline(CorrespondenceData(games = a.c.games), Contacts.chainOf(a.game(id))))
        assertEquals(PlayAgain.CAN_OFFER, a.c.playAgain(rematch), "past the first Game's window, inside the rematch's")
        done(a.c.offerContact(rematch))
        syncBoth()
        assertEquals(PlayAgain.THEY_OFFERED, b.c.playAgain(id), "in every Game of the chain")
        done(b.c.offerContact(id))
        syncBoth()
        assertEquals(a.c.contacts.single().secret, b.c.contacts.single().secret)
    }
}
