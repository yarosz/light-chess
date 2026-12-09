package com.yarosz.chess

import com.yarosz.chess.correspondence.Contact
import com.yarosz.chess.correspondence.ContactOpening
import com.yarosz.chess.correspondence.CorrespondenceGame
import com.yarosz.chess.correspondence.IncomingInvite
import com.yarosz.chess.correspondence.OpenTicket
import com.yarosz.chess.correspondence.PendingSeat
import com.yarosz.chess.correspondence.Refusal
import com.yarosz.chess.correspondence.Stage
import com.yarosz.chess.rules.Side
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** Play online's title, notes, rows and bar corners as the slots of the cap of five fill (PV77), with fax numbers on and off (PV79). */
class OnlineListTest {
    private val scenes = FriendScenes()

    @AfterTest
    fun clean() = scenes.clean()

    private val now get() = scenes.now

    /** The Game a rematch offer made: waiting for the other Seat, with no Invite Code. */
    private fun rematchOffer(): CorrespondenceGame = runBlocking {
        val p = scenes.started()
        p.a.c.resign(p.id)
        p.b.c.syncAll()
        p.a.c.offerRematch(p.id)
        p.a.c.games.single { it.stage == Stage.WAITING }
    }

    private val both = listOf(OnlineCorner.FIND_GAME, OnlineCorner.CODE)

    private val seat = PendingSeat("seat-secret", "WXYZ", code = "WXYZBCDF")
    private val ticket = OpenTicket("ticket-secret", 3, expiresAt = Long.MAX_VALUE)

    @Test
    fun `with nothing on it the page says what each corner does, and the title has no count`() {
        val list = OnlineList.of(FriendState(), now)
        assertEquals("Play online", list.title)
        assertEquals(
            listOf(
                "No games yet.",
                "FIND GAME plays whoever else is looking, at the days per move you choose.",
                "CODE plays someone you know: give them a code, or enter theirs.",
            ),
            list.notes,
        )
        assertFalse(list.lightNotes)
        assertEquals(listOf(OnlineCorner.FIND_GAME, OnlineCorner.CODE), list.corners)
        assertNull(list.ticket)
        assertTrue(list.rows.isEmpty())
    }

    @Test
    fun `the corners read FIND GAME and CODE`() {
        val corners = OnlineCorner.of(faxNumbers = false, full = false)
        assertEquals(listOf("FIND GAME", "CODE"), corners.map { ActionBarLayout.label(it.label) })
    }

    @Test
    fun `each corner's help line starts with its own label, so one entry exchanges a corner`() {
        for (corner in OnlineCorner.entries) assertTrue(corner.help.startsWith("${ActionBarLayout.label(corner.label)} "), corner.help)
    }

    @Test
    fun `a waiting search alone is a row, one slot, with no help`() {
        val list = OnlineList.of(FriendState(ticket = ticket), now)
        assertEquals("Play online · 1 of 5", list.title)
        assertEquals(UiCopy.friendRow(UiCopy.FIND_OPPONENT, UiCopy.WAITING), list.ticket?.text)
        assertTrue(list.notes.isEmpty())
        assertEquals(both, list.corners)
    }

    @Test
    fun `an expired search takes no slot and stays a row until Find an opponent shows it`() {
        val list = OnlineList.of(FriendState(ticket = ticket.copy(expired = true)), now)
        assertEquals("Play online", list.title)
        assertEquals(UiCopy.friendRow(UiCopy.FIND_OPPONENT, UiCopy.NO_OPPONENT), list.ticket?.text)
        assertTrue(list.notes.isEmpty())
    }

    @Test
    fun `a request the cap refuses says the line's first sentence`() {
        assertEquals("Five is the most at once", UiCopy.refusal(Refusal.CAP_REACHED))
        assertTrue(UiCopy.AT_FIVE.startsWith(UiCopy.refusal(Refusal.CAP_REACHED)))
    }

    @Test
    fun `a finished Game takes no slot, and the rows are the whole page`() {
        val list = OnlineList.of(FriendState(games = listOf(scenes.over())), now)
        assertEquals("Play online", list.title)
        assertEquals(1, list.rows.size)
        assertTrue(list.notes.isEmpty())
        assertEquals(both, list.corners)
    }

    @Test
    fun `three slots, a Game, an unused code and a rematch offer, show in the title with both corners`() {
        val state = FriendState(games = listOf(scenes.yourMove(), scenes.waiting(), rematchOffer(), scenes.over()))
        assertEquals(3, state.slotsUsed)
        val list = OnlineList.of(state, now)
        assertEquals("Play online · 3 of 5", list.title)
        assertTrue(list.notes.isEmpty())
        assertEquals(both, list.corners)
        assertEquals(4, list.rows.size)
    }

    @Test
    fun `at five the bar empties and one lightened note takes the help's place, and every row still opens`() {
        val code = scenes.waiting()
        val offer = rematchOffer()
        val state = FriendState(games = listOf(scenes.yourMove(), code, offer), seats = listOf(seat), ticket = ticket)
        assertEquals(5, state.slotsUsed)
        assertTrue(state.full)
        val list = OnlineList.of(state, now)
        assertEquals("Play online · 5 of 5", list.title)
        assertEquals(listOf("Five is the most at once. Finish a game or cancel a code to start another."), list.notes)
        assertTrue(list.lightNotes)
        assertTrue(list.corners.isEmpty())
        assertNotNull(list.ticket, "the waiting search is a row, opening Find an opponent to cancel it")
        val opened = list.rows.mapNotNull { it.gameId ?: it.seat?.secret }
        assertTrue(code.gameId in opened && offer.gameId in opened && seat.secret in opened, opened.toString())
    }

    @Test
    fun `four slots leave both corners, and an expired search holds none`() {
        val state = FriendState(games = listOf(scenes.yourMove(), scenes.waiting()), seats = listOf(seat), ticket = ticket)
        assertEquals(4, state.slotsUsed)
        assertFalse(state.full)
        assertEquals(both, OnlineList.of(state, now).corners)
        assertEquals(2, FriendState(games = listOf(scenes.yourMove()), seats = listOf(seat), ticket = ticket.copy(expired = true)).slotsUsed)
    }

    private fun contact(name: String, opening: Boolean = false, listed: Boolean = true, invitesYou: Boolean = false) = Contact(
        id = name, name = name, secret = name.lowercase().padEnd(64, '0').map { if (it in "0123456789abcdef") it else '1' }.joinToString(""),
        opening = ContactOpening(1, "seat-secret-$name", Side.WHITE, 3).takeIf { opening },
        incoming = IncomingInvite(1, Side.WHITE, 3, Long.MAX_VALUE).takeIf { invitesYou },
        listed = listed,
    )

    /** This phone's invite to [contact], waiting at its id(n). */
    private fun invitation(contact: Contact) = scenes.waiting().copy(label = contact.name, contactId = contact.id, contactInvite = contact.inviteId)

    @Test
    fun `with fax numbers on the right corner reads FAX # and is spoken Fax numbers`() {
        val list = OnlineList.of(FriendState(faxNumbers = true), now)
        assertEquals(listOf(OnlineCorner.FIND_GAME, OnlineCorner.FAX), list.corners)
        assertEquals("FAX #", ActionBarLayout.label(OnlineCorner.FAX.label))
        assertEquals("Fax numbers", OnlineCorner.FAX.description)
        assertEquals(
            listOf(
                "No games yet.",
                "FIND GAME plays whoever else is looking, at the days per move you choose.",
                "FAX # plays someone you know: add them once, then invite them anytime.",
            ),
            list.notes,
        )
    }

    @Test
    fun `at five with fax numbers on FAX # stays while FIND GAME goes`() {
        val state = FriendState(games = listOf(scenes.yourMove(), scenes.waiting(), rematchOffer()), seats = listOf(seat), ticket = ticket, faxNumbers = true)
        assertTrue(state.full)
        val list = OnlineList.of(state, now)
        assertEquals(listOf(OnlineCorner.FAX), list.corners)
        assertEquals(listOf(UiCopy.AT_FIVE), list.notes)
    }

    @Test
    fun `an invite to a Contact being sent is a row and a slot, and at five the line is the owner's`() {
        val held = contact("Ana", opening = true)
        val state = FriendState(games = listOf(scenes.yourMove(), scenes.waiting()), seats = listOf(seat), ticket = ticket, contacts = listOf(contact("Bo"), held), faxNumbers = true)
        assertEquals(5, state.slotsUsed)
        val list = OnlineList.of(state, now)
        assertEquals(listOf("Five is the most at once. Finish a game or cancel a code to start another."), list.notes)
        val row = list.invites.single()
        assertEquals("Invite to Ana · ${UiCopy.saved(state.reach)}", row.text)
        assertEquals(FaxTap.SENT, row.tap)
        assertEquals(5, listOfNotNull(list.ticket).size + list.invites.size + list.rows.size, "5 of 5 shows five rows")
    }

    @Test
    fun `FAX # has an asterisk while Fax numbers has Unseen News, and says so aloud`() {
        assertEquals("Fax #*", UiCopy.corner(OnlineCorner.FAX.label, unseen = true))
        assertEquals("Fax #", UiCopy.corner(OnlineCorner.FAX.label, unseen = false))
        assertTrue(UiCopy.cornerDescription(OnlineCorner.FAX.description, unseen = true).startsWith("Fax numbers"))
    }

    @Test
    fun `this phone's waiting invite to a Contact is a row among the waiting ones, so 5 of 5 shows five rows`() {
        val ana = contact("Ana")
        val invite = invitation(ana)
        val state = FriendState(games = listOf(scenes.yourMove(), scenes.waiting(), invite), seats = listOf(seat), ticket = ticket, contacts = listOf(ana), faxNumbers = true)
        assertEquals(5, state.slotsUsed)
        val list = OnlineList.of(state, now)
        assertEquals(listOf(UiCopy.AT_FIVE), list.notes)
        val row = list.rows.single { it.gameId == invite.gameId }
        assertTrue(row.text.startsWith("Invite to Ana · Expires in "), row.text)
        assertEquals(5, listOfNotNull(list.ticket).size + list.invites.size + list.rows.size)
    }

    @Test
    fun `an invite to a Contact alone is the page's one row, under 1 of 5`() {
        val ana = contact("Ana")
        val list = OnlineList.of(FriendState(games = listOf(invitation(ana)), contacts = listOf(ana), faxNumbers = true), now)
        assertEquals("Play online · 1 of 5", list.title)
        assertEquals(1, list.rows.size)
        assertTrue(list.notes.isEmpty())
    }

    @Test
    fun `FAX # has its asterisk for a Contact not yet shown, and none with fax numbers off`() {
        val fresh = listOf(contact("Ana", listed = false))
        assertTrue(OnlineList.of(FriendState(contacts = fresh, faxNumbers = true), now).faxUnseen)
        assertFalse(OnlineList.of(FriendState(contacts = listOf(contact("Ana")), faxNumbers = true), now).faxUnseen)
        assertFalse(OnlineList.of(FriendState(contacts = fresh, faxNumbers = false), now).faxUnseen)
    }

    @Test
    fun `a Contact's invite to this phone is a row, and once said yes to it shows only as the Seat being taken`() {
        val mira = contact("Mira", invitesYou = true)
        val list = OnlineList.of(FriendState(contacts = listOf(mira), faxNumbers = true), now)
        assertEquals(listOf("Mira"), list.invites.map { it.contactId })
        assertTrue(list.notes.isEmpty())
        val yes = PendingSeat("seat-secret-mira", "Mira", contactInvite = mira.inviteId, contactId = mira.id)
        val accepting = OnlineList.of(FriendState(seats = listOf(yes), contacts = listOf(mira), faxNumbers = true), now)
        assertTrue(accepting.invites.isEmpty())
        assertEquals(1, accepting.rows.size)
        assertTrue(OnlineList.of(FriendState(contacts = listOf(mira), faxNumbers = false), now).invites.isEmpty())
    }

    @Test
    fun `a new Contact's row on Fax numbers shows an asterisk and says new aloud`() {
        val row = FaxNumbers.list(listOf(contact("Ana", listed = false)), emptyList(), now).single()
        assertEquals("Ana*", row.text)
        assertEquals("Ana, new", row.description)
    }

    @Test
    fun `turning beta off says which invites it cancels, one, two or more, and nothing with none waiting`() {
        assertNull(UiCopy.betaOffCancels(emptyList()))
        assertEquals("Your invite to ABCD will be cancelled.", UiCopy.betaOffCancels(listOf("ABCD")))
        assertEquals("Your invites to ABCD and EFGH will be cancelled.", UiCopy.betaOffCancels(listOf("ABCD", "EFGH")))
        assertEquals("Your 3 invites will be cancelled.", UiCopy.betaOffCancels(listOf("A", "B", "C")))
        val ana = contact("Ana")
        val bo = contact("Bo", opening = true)
        assertEquals(listOf("Ana", "Bo"), FaxNumbers.withdrawnBy(listOf(ana, bo, contact("Cy")), listOf(invitation(ana))))
        assertEquals(emptyList(), FaxNumbers.withdrawnBy(listOf(ana), emptyList()))
    }
}
