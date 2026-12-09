package com.yarosz.chess

import com.yarosz.chess.correspondence.Correspondence
import com.yarosz.chess.correspondence.Phone
import com.yarosz.chess.correspondence.PlayAgain
import com.yarosz.chess.correspondence.ExchangeAsk
import com.yarosz.chess.correspondence.done
import com.yarosz.chess.relay.FakeRelay
import com.yarosz.chess.relay.RelayRequest
import com.yarosz.chess.relay.RelayResponse
import com.yarosz.chess.relay.RelayTransport
import com.yarosz.chess.rules.Side
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking

/**
 * The fax numbers pages' view model over the owner (PV70), [a]'s screens against phone [b] through the
 * fake Relay: what each page sends, reads and clears when it shows.
 */
class FaxPagesTest {
    private val relay = FakeRelay()

    /** Every request [a] sent, with its body. */
    private val sent = mutableListOf<RelayRequest>()

    private val a = Phone(relay, 21, "a", wrap = { inner ->
        object : RelayTransport {
            override suspend fun exchange(request: RelayRequest): RelayResponse = inner.exchange(request.also { sent += it })
        }
    })
    private val b = Phone(relay, 22, "b")

    @AfterTest
    fun cleanUp() = listOf(a, b).forEach { it.clean() }

    private val jobs = object : SyncJobs {
        override fun periodic(every: Duration?) {}
        override fun soon() {}
    }

    private fun owner() = FriendOwner(a.c, jobs, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), Dispatchers.Unconfined)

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

    /** Both said yes after [finishedMatch]: the Contact on each phone. */
    private suspend fun exchanged(): String {
        val id = finishedMatch()
        done(a.c.offerContact(id))
        syncBoth()
        done(b.c.offerContact(id))
        syncBoth()
        return a.c.contacts.single().id
    }

    @Test
    fun `the Sent page reads its invite alone, every 15 s only on screen and awake, and stops once it is taken`() = runBlocking<Unit> {
        val contact = exchanged()
        val owner = owner()
        var now = 0L
        val page = FaxViewModel(owner, FaxPage.INVITE, null, contact) { now }
        assertFalse(page.pollsInvite, "not on screen, nor the Sent page")
        page.shown()
        page.invite()
        assertEquals(FaxPage.SENT, page.page)
        assertTrue(page.pollsInvite)
        val waiting = assertNotNull(owner.state.value.invitation(contact)).gameId
        sent.clear()
        page.pollOnce()
        assertEquals(1, sent.size, "one request: ${sent.map { it.toString() }}")
        assertTrue(sent.single().body.orEmpty().contains(waiting), "the invite's own read")

        now += PuzzleOwner.AWAKE_MS
        assertFalse(page.pollsInvite, "5 minutes without a touch: the screen may be off (contradiction 4)")
        page.touched()
        assertTrue(page.pollsInvite)
        page.onAppPause()
        assertFalse(page.pollsInvite, "the poll stops on pause")
        page.shown()
        assertTrue(page.pollsInvite)
        page.hidden()
        assertFalse(page.pollsInvite, "nor under another screen")
        page.shown()

        b.c.syncAll()
        done(b.c.acceptContactInvite(b.c.contacts.single().id))
        page.pollOnce()
        val started = assertNotNull(owner.state.value.game(waiting))
        assertNotNull(started.startedAt, "the read found the yes: the page opens the board")
        assertEquals(listOf(UiCopy.waitingFor(owner.state.value.contacts.single().name)), FaxNumbers.sent(owner.state.value.contacts.single(), owner.state.value.games, relay.now).lines, "never a flash of \"didn't answer\"")
        assertFalse(page.pollsInvite, "taken: nothing left to read")
    }

    @Test
    fun `a Contact's page clears only its own news, and keeps saying the invite lapsed while it shows (PV62)`() = runBlocking<Unit> {
        val contact = exchanged()
        done(a.c.inviteContact(contact, Side.WHITE, 3))
        relay.now += 49 * 3_600_000L
        a.c.syncAll()
        val owner = owner()
        assertTrue(owner.state.value.contact(contact)?.unanswered == true)
        assertFalse(owner.state.value.contact(contact)?.listed == true)

        FaxViewModel(owner, FaxPage.LIST, null, null).shown()
        assertTrue(FaxNumbers.listUnseen(owner.state.value.contacts), "the list alone clears no asterisk")
        assertFalse(owner.state.value.contact(contact)?.listed == true)

        val page = FaxViewModel(owner, FaxPage.CONTACT, null, contact)
        page.shown()
        val shown = assertNotNull(owner.state.value.contact(contact))
        assertFalse(shown.unanswered, "shown: no longer news")
        assertTrue(shown.listed)
        assertEquals(false, FaxNumbers.listUnseen(owner.state.value.contacts))
        val lines = FaxNumbers.contactPage(shown, owner.state.value.games, relay.now, false, unanswered = page.unanswered)
        assertEquals(UiCopy.didntAnswer(shown.name), lines.first().text, "the page still says it while it shows")
        page.shown()
        assertTrue(page.unanswered, "a page shown again keeps what it said")
    }

    @Test
    fun `YES refused leaves the question and the Menu row in place, with the refusal`() = runBlocking<Unit> {
        val id = finishedMatch()
        relay.contactKeys = false
        val owner = owner()
        val page = FaxViewModel(owner, FaxPage.EXCHANGE, id, null)
        page.shown()
        page.yes()
        assertEquals(FaxPage.EXCHANGE, page.page, "never Name them for an offer that wasn't saved")
        assertEquals(UiCopy.OFFER_NOT_SENT, page.error)
        assertEquals(PlayAgain.CAN_OFFER, owner.state.value.playAgain[id])
        assertEquals(FriendMenuEntry.EXCHANGE, FriendMenu.of(assertNotNull(owner.state.value.game(id)), owner.state.value, null, now = relay.now).first().entry)

        relay.contactKeys = true
        page.yes()
        assertEquals(FaxPage.NAME, page.page)
        assertEquals(PlayAgain.OFFERED, owner.state.value.playAgain[id])
    }

    @Test
    fun `the question shown from the Menu counts as asked for leaving any Game of the chain`() = runBlocking<Unit> {
        val id = finishedMatch()
        val owner = owner()
        assertTrue(Exchange.asksOnLeaving(assertNotNull(owner.state.value.game(id)), owner.state.value.playAgain[id], owner.state.value.exchangeAsked[id]))
        FaxViewModel(owner, FaxPage.EXCHANGE, id, null).shown()
        assertEquals(ExchangeAsk.ON_LEAVING, owner.state.value.exchangeAsked[id])
        assertFalse(Exchange.asksOnLeaving(assertNotNull(owner.state.value.game(id)), owner.state.value.playAgain[id], owner.state.value.exchangeAsked[id]))
        assertEquals(FriendMenuEntry.EXCHANGE, FriendMenu.of(assertNotNull(owner.state.value.game(id)), owner.state.value, null, now = relay.now).first().entry, "NO is not now")
    }

    @Test
    fun `past the rematch window both a first ask and an answer are gone from the Menu`() = runBlocking<Unit> {
        val id = finishedMatch()
        done(b.c.offerContact(id))
        a.c.syncAll()
        relay.now += Correspondence.REMATCH_WINDOW_MS - 1
        assertEquals(PlayAgain.THEY_OFFERED, owner().state.value.playAgain[id], "a read the ask in time: it may answer until the deadline")
        relay.now += 1
        val owner = owner()
        assertEquals(PlayAgain.NOT_AVAILABLE, owner.state.value.playAgain[id], "a late yes could make a one-sided Contact (coordinator ruling, 2026-12-08)")
        assertTrue(FriendMenu.of(assertNotNull(owner.state.value.game(id)), owner.state.value, null, now = relay.now).none { it.entry == FriendMenuEntry.EXCHANGE })

        val late = finishedMatch()
        relay.now += Correspondence.REMATCH_WINDOW_MS
        assertEquals(PlayAgain.NOT_AVAILABLE, a.c.playAgain(late), "b no longer reads the Game: no first ask")
        assertNull(Exchange.menuItem(a.game(late), a.c.playAgain(late)))
        assertFalse(Exchange.asksOnLeaving(a.game(late), a.c.playAgain(late), a.c.exchangeAsked()[late]))
    }
}
