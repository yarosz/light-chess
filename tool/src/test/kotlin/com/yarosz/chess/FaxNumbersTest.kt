package com.yarosz.chess

import com.yarosz.chess.correspondence.ContactExchange
import com.yarosz.chess.correspondence.Correspondence
import com.yarosz.chess.correspondence.CorrespondenceGame
import com.yarosz.chess.correspondence.OwnOffer
import com.yarosz.chess.correspondence.Phone
import com.yarosz.chess.correspondence.PlayAgain
import com.yarosz.chess.correspondence.SwapAsk
import com.yarosz.chess.correspondence.done
import com.yarosz.chess.relay.FakeRelay
import com.yarosz.chess.relay.Protocol
import com.yarosz.chess.rules.Side
import java.time.ZoneOffset
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/**
 * "Swap fax numbers" and the Fax numbers pages (PV70; owner, 2026-12-08), as the screens show them,
 * between two phones through the fake Relay with no automatic offer.
 */
class FaxNumbersTest {
    private val relay = FakeRelay()
    private val a = Phone(relay, 11, "a")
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
        assertTrue(Swap.asksOnLeaving(a.game(id), a.c.playAgain(id), a.c.swapAsked()[id]))
        a.c.swapAsked(id, SwapAsk.ON_LEAVING)
        a.restart()
        assertFalse(Swap.asksOnLeaving(a.game(id), a.c.playAgain(id), a.c.swapAsked()[id]), "asked once, saved")
        assertEquals(UiCopy.SWAP_FAX_NUMBERS, menu(a, id).first().text, "NO is not now: the Menu still asks")
        assertEquals(FriendMenuEntry.SWAP, menu(a, id).first().entry)
    }

    @Test
    fun `a Game still being played neither asks nor offers the Menu row`() = runBlocking<Unit> {
        assertNull(done(a.c.findOpponent(3)))
        val id = assertNotNull(done(b.c.findOpponent(3))).gameId
        a.c.syncAll()
        assertFalse(Swap.asksOnLeaving(a.game(id), a.c.playAgain(id), a.c.swapAsked()[id]))
        assertTrue(menu(a, id).none { it.text == UiCopy.SWAP_FAX_NUMBERS })
    }

    @Test
    fun `a code Game never asks on leaving but its Menu offers the swap, while its rematch doesn't`() = runBlocking<Unit> {
        val invite = assertNotNull(done(a.c.createInvite(Side.WHITE)))
        done(b.c.redeemInvite(assertNotNull(invite.invite?.code)))
        a.c.syncAll()
        val id = invite.gameId
        done(a.c.play(id, a.move(id, "e2e4")))
        b.c.syncAll()
        done(a.c.resign(id))
        syncBoth()
        assertFalse(Swap.asksOnLeaving(a.game(id), a.c.playAgain(id), a.c.swapAsked()[id]), "no automatic swap after a code Game (PV70.3 open)")
        assertNull(a.game(id).exchange?.keys, "nothing offered by itself")
        assertEquals(FriendMenuEntry.SWAP, menu(a, id).first().entry)
        done(a.c.offerRematch(id))
        b.c.syncAll()
        done(b.c.acceptRematch(id))
        a.c.syncAll()
        val rematch = a.c.games.single { it.rematchOf == id }
        done(a.c.resign(rematch.gameId))
        syncBoth()
        assertNull(Swap.menuItem(a.game(rematch.gameId), a.c.playAgain(rematch.gameId)))
    }

    @Test
    fun `YES shows the wait in the Menu, the other phone is told, asked on opening once, and both get the Contact`() = runBlocking<Unit> {
        val id = finishedMatch()
        val label = a.game(id).label
        done(a.c.offerContact(id))
        a.c.nameSwap(id, "Anna")
        assertEquals(UiCopy.waitingToSayYes("Anna"), menu(a, id).first().text)
        assertTrue(menu(a, id).first().lighten)
        assertNull(menu(a, id).first().entry)

        val beforeB = b.c.games
        b.c.syncAll()
        assertEquals(PlayAgain.THEY_OFFERED, b.c.playAgain(id))
        val news = NotificationRules.news(beforeB, null, b.c.games).getValue(id)
        assertEquals(NotificationKind.SWAP_ASKED, news.kind)
        assertTrue(Swap.asksOnOpening(b.game(id), b.c.playAgain(id), b.c.swapAsked()[id]))
        val page = Swap.page(b.game(id).label, Swap.question(b.c.playAgain(id)))
        assertEquals(UiCopy.swapAnswerNote(b.game(id).label), page.notes.first())
        assertEquals(FriendMenuEntry.SWAP, menu(b, id).first().entry)
        b.c.swapAsked(id, SwapAsk.THEY_ASKED)
        assertFalse(Swap.asksOnOpening(b.game(id), b.c.playAgain(id), b.c.swapAsked()[id]), "opening answers once")

        val bBefore = b.c.games
        done(b.c.offerContact(id))
        assertTrue(NotificationRules.news(bBefore, null, b.c.games).values.none { it.kind == NotificationKind.SWAP_MADE }, "its own yes is no news")
        val aBefore = a.c.games
        syncBoth()
        assertEquals(UiCopy.saidYes("Anna"), NotificationRules.news(aBefore, null, a.c.games).getValue(id).text)
        val ca = assertNotNull(a.c.contacts.singleOrNull())
        val cb = assertNotNull(b.c.contacts.singleOrNull())
        assertEquals(ca.secret, cb.secret)
        assertEquals("Anna", ca.name, "Name them, typed before the Contact was made")
        assertEquals(label.length, cb.name.length, "back on Name them keeps the Opponent Label")
        assertNull(Swap.menuItem(a.game(id), a.c.playAgain(id)), "swapped: the row goes")
    }

    @Test
    fun `the Fax numbers row, the list, an invite sent and received, a no, a lapse and Forget`() = runBlocking<Unit> {
        val id = finishedMatch()
        assertNull(FaxNumbers.listRow(a.c.contacts), "no row before the first Contact")
        done(a.c.offerContact(id))
        syncBoth()
        done(b.c.offerContact(id))
        syncBoth()
        val ca = a.c.contacts.single()
        assertEquals(UiCopy.faxNumbersRow(true), FaxNumbers.listRow(a.c.contacts)?.text)
        a.c.contactShown(ca.id)
        assertEquals(UiCopy.FAX_NUMBERS, FaxNumbers.listRow(a.c.contacts)?.text)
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
        assertTrue(FriendRows.of(a.c.games, a.c.seats, relay.now).none { it.gameId == FaxNumbers.invitation(a.c.contacts.single(), a.c.games)?.gameId }, "not on Play online")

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
        assertEquals(UiCopy.faxNumbersRow(true), FaxNumbers.listRow(a.c.contacts)?.text)
        a.c.contactShown(ca.id)
        assertFalse(a.c.contacts.single().unanswered)
        assertEquals(UiCopy.INVITE_TO_GAME, FaxNumbers.contactPage(a.c.contacts.single(), a.c.games, relay.now, false).first().text)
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
        a.c.swapAsked(id, SwapAsk.ON_LEAVING)
        done(a.c.offerRematch(id))
        b.c.syncAll()
        done(b.c.acceptRematch(id))
        a.c.syncAll()
        val rematch = a.c.games.single { it.rematchOf == id }.gameId
        done(a.c.resign(rematch))
        syncBoth()
        assertEquals(PlayAgain.CAN_OFFER, a.c.playAgain(rematch))
        assertFalse(Swap.asksOnLeaving(a.game(rematch), a.c.playAgain(rematch), a.c.swapAsked()[rematch]), "the chain asked already")

        done(a.c.offerContact(rematch))
        syncBoth()
        assertTrue(Swap.asksOnOpening(b.game(id), b.c.playAgain(id), b.c.swapAsked()[id]))
        b.c.swapAsked(id, SwapAsk.THEY_ASKED)
        assertFalse(Swap.asksOnOpening(b.game(rematch), b.c.playAgain(rematch), b.c.swapAsked()[rematch]), "answered in one Game of the chain")
        assertFalse(Swap.asksOnLeaving(b.game(rematch), b.c.playAgain(rematch), b.c.swapAsked()[rematch]))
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
        relay.now += Correspondence.REMATCH_WINDOW_MS + Protocol.DAY_MS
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

        assertEquals(NotificationKind.SWAP_ASKED, news(with(OwnOffer.NONE), with(OwnOffer.NONE, otherKey = "k")))
        assertEquals(NotificationKind.SWAP_MADE, news(with(OwnOffer.SAVED), with(OwnOffer.SAVED, otherKey = "k")), "said yes, not yet sent: their key is their yes")
        assertEquals(NotificationKind.SWAP_MADE, news(with(OwnOffer.SENT), with(OwnOffer.SENT, contactId = "c")))
        assertNull(news(with(OwnOffer.SAVED, otherKey = "k"), with(OwnOffer.SENT, contactId = "c")), "told once")
        assertNull(news(with(OwnOffer.NONE, otherKey = "k"), with(OwnOffer.SENT, contactId = "c")), "the player's own yes to their ask")
    }
}
