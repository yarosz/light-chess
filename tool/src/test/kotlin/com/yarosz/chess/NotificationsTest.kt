package com.yarosz.chess

import com.thelightphone.sdk.LightJobResult
import com.yarosz.chess.correspondence.Correspondence
import com.yarosz.chess.correspondence.CorrespondenceStore
import com.yarosz.chess.correspondence.Delivery
import com.yarosz.chess.correspondence.OpenTicket
import com.yarosz.chess.correspondence.Phone
import com.yarosz.chess.correspondence.Refusal
import com.yarosz.chess.relay.FakeRelay
import com.yarosz.chess.relay.Protocol
import com.yarosz.chess.relay.RelayClient
import com.yarosz.chess.relay.RelayTransport
import com.yarosz.chess.rules.Side
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/**
 * Chess's notifications (PV52) on the JVM: which events notify, the copy for one Game or several, the
 * Deadline Reminders, the adaptive cadence, Match found, and the one-time Notifications page that asks
 * for POST_NOTIFICATIONS.
 */
class NotificationsTest {

    /** The Tool's notification, as a list of what was posted and cancelled. */
    private class FakeNotifier(var allowed: Boolean = true) : Notifier {
        val shown = mutableListOf<NotificationText?>()
        val current: NotificationText? get() = shown.lastOrNull()
        override fun granted() = allowed
        override fun post(lines: NotificationText) {
            shown += lines
        }

        override fun cancel() {
            shown += null
        }
    }

    private class Jobs : SyncJobs {
        val intervals = mutableListOf<Duration?>()
        override fun periodic(every: Duration?) {
            intervals += every
        }

        override fun soon() {}
    }

    private val relay = FakeRelay()
    private val dir: File = Files.createTempDirectory("notifications").toFile()
    private val friend = Phone(relay, 7, "friend")
    private val notifier = FakeNotifier()
    private val jobs = Jobs()
    private val phones = mutableListOf(friend)

    /** No connection while set: every request fails as it would offline. */
    private var offline = false

    @AfterTest
    fun clean() {
        dir.deleteRecursively()
        phones.forEach(Phone::clean)
    }

    /** This phone's owner, as the process would make it: its Games and notifications in [dir]. */
    private fun owner(): FriendOwner {
        val transport = RelayTransport { request -> if (offline) throw IOException("offline") else relay.exchange(request) }
        val correspondence = Correspondence(RelayClient(transport), CorrespondenceStore(dir)) { relay.now }
        return FriendOwner(
            correspondence, jobs, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), Dispatchers.Unconfined,
            clock = { relay.now }, liveTickMs = null, notifier = notifier, notificationStore = NotificationStore(dir),
        )
    }

    /** The background job, which alone posts. */
    private fun job(owner: FriendOwner) = runBlocking { assertIs<LightJobResult.Success>(FriendJobs.run(owner, periodic = true)) }

    /** A Game with [friend], who made its code with [friendSide]; this phone redeems it through [owner]. */
    private fun joined(owner: FriendOwner, friendSide: Side = Side.BLACK): String {
        val invite = assertNotNull(runBlocking { (friend.c.createInvite(friendSide, 3) as Delivery.Done).game })
        var id: String? = null
        owner.redeem(assertNotNull(invite.invite?.code)) { id = (it as? Delivery.Done)?.game?.gameId }
        runBlocking { friend.c.syncAll() }
        return assertNotNull(id)
    }

    private fun label(owner: FriendOwner, id: String) = assertNotNull(owner.state.value.game(id)).label

    // ---- Copy for one Game or several (owner, 2026-12-03) -------------------------------------

    @Test
    fun `one Game reads Your move over the opponent's Move in SAN, several read Your move over N games`() {
        val owner = owner()
        val id = joined(owner, friendSide = Side.WHITE)
        runBlocking { friend.c.play(id, friend.move(id, "e2e4")) }
        job(owner)
        assertEquals(NotificationText("Your move", "${label(owner, id)} played e4"), notifier.current)

        val second = joined(owner, friendSide = Side.WHITE)
        runBlocking { friend.c.play(second, friend.move(second, "d2d4")) }
        job(owner)
        assertEquals(NotificationText("Your move", "2 games"), notifier.current)
        assertEquals(NotificationText("Your move", "2 games"), NotificationRules.lines(mapOf("a" to unseen(), "b" to unseen())))
        assertNull(NotificationRules.lines(emptyMap()), "nothing unseen: no notification")
    }

    private fun unseen() = Unseen(NotificationKind.MOVE, "Your move", "ABCD played e4")

    @Test
    fun `the same news is posted once, a screen's own sync never posts, and the list or a board on screen clears it`() {
        val owner = owner()
        val id = joined(owner, friendSide = Side.WHITE)
        runBlocking { friend.c.play(id, friend.move(id, "e2e4")) }
        runBlocking { owner.syncNow() }
        assertTrue(notifier.shown.isEmpty(), "a screen's sync: the Tool is in front")
        job(owner)
        job(owner)
        assertEquals(1, notifier.shown.size, "posted once")

        val list = Any()
        owner.attend(list, true)
        assertNull(notifier.current, "seen on the list: cancelled")
        assertTrue(assertNotNull(owner.notifications).data.value.unseen.isEmpty())
        owner.attend(list, false)
        job(owner)
        assertEquals(2, notifier.shown.size, "nothing new: nothing posted again")
    }

    @Test
    fun `news that arrives while a board is on screen is seen there`() {
        val owner = owner()
        val id = joined(owner, friendSide = Side.WHITE)
        val board = Any()
        owner.attend(board, true)
        runBlocking { friend.c.play(id, friend.move(id, "e2e4")) }
        job(owner)
        assertTrue(notifier.shown.isEmpty())
        owner.pause()
        job(owner)
        assertTrue(notifier.shown.isEmpty(), "seen before the pause")
    }

    // ---- Which events notify -------------------------------------------------------------------

    @Test
    fun `a draw offer, a rematch offer and a code joined notify`() {
        val owner = owner()
        val id = joined(owner, friendSide = Side.WHITE)
        runBlocking { friend.c.play(id, friend.move(id, "e2e4"), offerDraw = true) }
        runBlocking { friend.c.syncAll() }
        job(owner)
        val name = label(owner, id)
        assertEquals(NotificationText("Draw offered", "$name offered a draw"), notifier.current)

        // The user resigns on the board (no news), then the friend offers a rematch.
        owner.attend(this, true)
        owner.resign(id)
        owner.attend(this, false)
        runBlocking { friend.c.syncAll(); friend.c.offerRematch(id) }
        job(owner)
        assertEquals(NotificationText("Rematch offered", "$name offered a rematch"), notifier.current)

        // A code this phone made, joined by the friend: the friend is White and hasn't moved.
        owner.attend(this, true)
        owner.attend(this, false)
        var made: String? = null
        owner.create(Side.BLACK, 3) { made = (it as? Delivery.Done)?.game?.gameId }
        val code = assertNotNull(owner.state.value.game(assertNotNull(made))?.invite?.code)
        runBlocking { friend.c.redeemInvite(code) }
        job(owner)
        assertEquals(NotificationText("Game started", "${label(owner, made!!)} joined"), notifier.current)
    }

    @Test
    fun `a Game the opponent ended notifies only with Game over switched on, and the user's own resignation never`() {
        val owner = owner()
        val id = joined(owner, friendSide = Side.WHITE)
        runBlocking { friend.c.resign(id) }
        job(owner)
        assertTrue(notifier.shown.isEmpty(), "Game over starts off (PV52, owner to confirm)")

        owner.setNotifications(NotificationGroup.ENDINGS, true)
        val second = joined(owner, friendSide = Side.WHITE)
        runBlocking { friend.c.resign(second) }
        job(owner)
        assertEquals(NotificationText("Game over", "${label(owner, second)} · You won by resignation"), notifier.current)

        owner.attend(this, true)
        owner.attend(this, false)
        val third = joined(owner, friendSide = Side.BLACK)
        owner.resign(third)
        job(owner)
        assertNull(notifier.current, "the user's own resignation is no news")
    }

    @Test
    fun `a group switched off notifies nothing, and drops its news`() {
        val owner = owner()
        val id = joined(owner, friendSide = Side.WHITE)
        runBlocking { friend.c.play(id, friend.move(id, "e2e4")) }
        runBlocking { owner.syncNow() }
        owner.setNotifications(NotificationGroup.MOVES, false)
        job(owner)
        assertTrue(notifier.shown.isEmpty())
        assertTrue(assertNotNull(owner.notifications).data.value.unseen.isEmpty())
    }

    // ---- Unseen News on the rows and Home (PV62, owner 2026-12-08) -------------------------------

    /** Play online's Game rows as the user sees them. */
    private fun rows(owner: FriendOwner): List<String> {
        val state = owner.state.value
        val unseen = assertNotNull(owner.notifications).data.value.unseenGames
        return FriendRows.of(state.games, state.seats, owner.serverNow(), state.reach, unseen).map { it.text }
    }

    /** Home's Play online row as the user sees it. */
    private fun home(owner: FriendOwner): String {
        val state = owner.state.value
        val unseen = assertNotNull(owner.notifications).data.value.unseenGames
        return HomeRows.of(FriendRows.anyUnseen(state.games, state.seats, state.ticket, owner.serverNow(), unseen)).single { it.entry == HomeEntry.PLAY_FRIEND }.text
    }

    private fun row(owner: FriendOwner, id: String) = rows(owner).single { it.startsWith(label(owner, id)) }

    @Test
    fun `a row has an asterisk while its Game has news, which only its own board clears, and Home follows any row`() {
        val owner = owner()
        val first = joined(owner, friendSide = Side.WHITE)
        val second = joined(owner, friendSide = Side.WHITE)
        assertEquals("Play online", home(owner), "a code the user typed is no news")
        assertTrue(rows(owner).none { "*" in it }, rows(owner).toString())
        runBlocking { friend.c.play(first, friend.move(first, "e2e4")); friend.c.play(second, friend.move(second, "d2d4")) }
        job(owner)
        assertEquals(NotificationText("Your move", "2 games"), notifier.current)
        assertTrue(row(owner, first).startsWith("${label(owner, first)}* · Your move · "), row(owner, first))
        assertTrue(row(owner, second).startsWith("${label(owner, second)}* · Your move · "), row(owner, second))
        assertEquals("Play online*", home(owner))

        // Opening the list cancels LightOS's notification, and leaves every row's asterisk.
        val list = Any()
        owner.attend(list, true)
        assertNull(notifier.current, "seen on the list: the notification goes")
        assertTrue("*" in row(owner, first) && "*" in row(owner, second), rows(owner).toString())
        assertEquals("Play online*", home(owner))

        // The first Game's board clears its own asterisk, not the other's.
        val board = Any()
        owner.attend(board, true, first)
        owner.attend(board, false)
        assertTrue("*" !in row(owner, first), row(owner, first))
        assertTrue("*" in row(owner, second), row(owner, second))
        assertEquals("Play online*", home(owner), "one row still unseen")
        owner.attend(list, false)

        // Kept across a restart, as the notification's news is.
        val again = owner()
        assertTrue("*" in row(again, second) && "*" !in row(again, first), rows(again).toString())

        owner.attend(board, true, second)
        assertTrue(rows(owner).none { "*" in it }, rows(owner).toString())
        assertEquals("Play online", home(owner), "every row seen")
    }

    @Test
    fun `news that arrives on the list marks its row, and on a Game's board leaves that row unmarked`() {
        val owner = owner()
        val first = joined(owner, friendSide = Side.WHITE)
        val second = joined(owner, friendSide = Side.WHITE)
        val list = Any()
        owner.attend(list, true)
        runBlocking { friend.c.play(first, friend.move(first, "e2e4")) }
        job(owner)
        assertTrue(notifier.shown.isEmpty(), "the list is on screen: nothing posted")
        assertTrue("*" in row(owner, first), row(owner, first))
        owner.attend(list, false)

        val board = Any()
        owner.attend(board, true, second)
        runBlocking { friend.c.play(second, friend.move(second, "d2d4")) }
        runBlocking { owner.syncNow() }
        assertTrue("*" !in row(owner, second), "seen on its board: ${row(owner, second)}")
        assertTrue("*" in row(owner, first), "another board leaves it: ${row(owner, first)}")
    }

    @Test
    fun `a Game's board opened from a code clears its own asterisk, without the list`() {
        val owner = owner()
        var made: String? = null
        owner.create(Side.BLACK, 3) { made = (it as? Delivery.Done)?.game?.gameId }
        val id = assertNotNull(made)
        val code = assertNotNull(owner.state.value.game(id)?.invite?.code)
        runBlocking { friend.c.redeemInvite(code); friend.c.syncAll() }
        runBlocking { friend.c.play(id, friend.move(id, "e2e4")) }
        job(owner)
        assertTrue("*" in row(owner, id), row(owner, id))
        assertEquals("Play online*", home(owner))
        owner.attend(Any(), true, id)
        assertTrue("*" !in row(owner, id), row(owner, id))
        assertEquals("Play online", home(owner))
    }

    @Test
    fun `with notifications not allowed or a group switched off, the rows still show news`() {
        notifier.allowed = false
        val owner = owner()
        owner.setNotifications(NotificationGroup.MOVES, false)
        val id = joined(owner, friendSide = Side.WHITE)
        runBlocking { friend.c.play(id, friend.move(id, "e2e4")) }
        job(owner)
        assertTrue(notifier.shown.isEmpty(), "nothing posted")
        assertTrue("*" in row(owner, id), row(owner, id))
        assertEquals("Play online*", home(owner))

        // Game over starts off, and its news still marks the row.
        val second = joined(owner, friendSide = Side.WHITE)
        runBlocking { friend.c.resign(second) }
        job(owner)
        assertTrue("*" in row(owner, second), row(owner, second))
    }

    @Test
    fun `a Deadline Reminder marks its row with Reminders switched off`() {
        val owner = owner()
        val id = joined(owner, friendSide = Side.BLACK)
        owner.setNotifications(NotificationGroup.REMINDERS, false)
        job(owner)
        assertTrue("*" !in row(owner, id), "3 days left: nothing new, ${row(owner, id)}")
        relay.now = assertNotNull(owner.state.value.game(id)?.deadline) - 3 * 3_600_000L
        job(owner)
        assertTrue(notifier.shown.isEmpty(), "Reminders off: nothing posted")
        assertTrue("*" in row(owner, id), row(owner, id))
        assertEquals("Play online*", home(owner))
    }

    @Test
    fun `a 0_7_2 file's posted news marks its Games' rows after the upgrade`() {
        val old = """{"unseen":{"g1":{"kind":"MOVE","title":"Your move","text":"ABCD"}},"posted":"Your move"}"""
        assertEquals(setOf("g1"), NotificationData.decode(old)?.unseenGames)
        assertEquals(emptySet(), NotificationData.decode("""{"unseen":{"g1":{"kind":"MOVE","title":"t","text":"x"}},"unseenGames":[]}""")?.unseenGames)
    }

    @Test
    fun `a file from before this build counts as Move news only the Games its notification tells of a Move (PV103)`() {
        val old = """{"unseen":{"g1":{"kind":"MOVE","title":"t","text":"x"},"g2":{"kind":"DRAW_OFFER","title":"t","text":"x"}},"unseenGames":["g1","g2","g3"]}"""
        assertEquals(setOf("g1"), NotificationData.decode(old)?.moveGames)
    }

    // ---- An offer Find an opponent hasn't shown (PV61, owner 2026-12-08) --------------------------

    /** Find an opponent's row on Play online as the user sees it. */
    private fun findRow(owner: FriendOwner): FriendRow? {
        val state = owner.state.value
        return findRow(state.ticket, state.reach, assertNotNull(owner.notifications).data.value.unseenGames)
    }

    /**
     * A Ticket at [own] days saved with no connection, so the background job sends it once a Ticket
     * opened before it waits at each of [days]: the offer arrives with no page on screen. The waiting
     * phones, in order.
     */
    private fun offered(owner: FriendOwner, vararg days: Int, own: Int = 3): List<Phone> {
        offline = true
        owner.findOpponent(own)
        offline = false
        return days.map { d -> Phone(relay, 20 + d, "waiting$d").also(phones::add).also { runBlocking { it.c.findOpponent(d) } } }
    }

    private fun ticket(owner: FriendOwner) = assertNotNull(owner.state.value.ticket)

    /** Find an opponent's page on screen, displaying its Ticket as the page does. */
    private fun findPage(owner: FriendOwner) = FriendViewModel(owner, FriendPage.FIND, null).also { it.shown() }

    private val someoneWaiting = NotificationText("Someone is waiting", "at 1 day per move")

    @Test
    fun `an offer the page hasn't shown notifies in Offers, marks Find an opponent's row and Home, and the page showing it clears both`() {
        val owner = owner()
        offered(owner, 1)
        assertEquals("Find an opponent · Saved · will send", findRow(owner)?.text)
        job(owner)
        assertEquals(someoneWaiting, notifier.current)
        assertEquals("Find an opponent* · Waiting", findRow(owner)?.text)
        assertEquals("Find an opponent, new · Waiting", findRow(owner)?.description)
        assertEquals("Play online*", home(owner))

        val list = Any()
        owner.attend(list, true)
        assertNull(notifier.current, "the list cancels LightOS's notification")
        assertEquals("Find an opponent* · Waiting", findRow(owner)?.text, "and keeps the row's asterisk")
        assertEquals("Play online*", home(owner))
        owner.attend(list, false)

        val page = findPage(owner)
        assertEquals("Find an opponent · Waiting", findRow(owner)?.text)
        assertEquals("Play online", home(owner))
        page.displayed(ticket(owner))
        page.hidden()
        assertEquals("Find an opponent · Waiting", findRow(owner)?.text)
        job(owner)
        assertNull(notifier.current, "seen: nothing posted again")
    }

    /** What Find an opponent's page shows now, as the page computes it. */
    private fun shows(owner: FriendOwner, page: FriendViewModel) = WaitingPage.of(ticket(owner), 0, asking = page.question(ticket(owner)) != null)

    private fun asked(owner: FriendOwner, page: FriendViewModel) = assertIs<WaitingPage.Question>(shows(owner, page)).text

    private fun rowDays(owner: FriendOwner, page: FriendViewModel) = assertIs<WaitingPage.Waiting>(shows(owner, page)).lines.filterIsInstance<FindRow>().map { it.days }

    private fun bar(shown: WaitingPage) = shown.buttons.map { ActionBarLayout.label(it.label) }

    /** The owner's rulings of 2026-12-08: an unseen offer is asked at once; NO and Back are "not now"; the row asks again. */
    @Test
    fun `an unseen offer is the question from the first frame, and NO leaves it seen and standing as the row`() {
        val owner = owner()
        offered(owner, 1)
        job(owner)
        val page = findPage(owner)
        assertEquals("Play someone waiting at 1 day per move?", asked(owner, page), "before the page's effect has run")
        assertEquals(listOf("YES", "NO"), bar(shows(owner, page)))
        page.displayed(ticket(owner))
        assertEquals("Play someone waiting at 1 day per move?", asked(owner, page), "still asking once seen")

        assertTrue(page.notNow(ticket(owner)))
        assertEquals(listOf(1), rowDays(owner, page))
        assertEquals(listOf("CANCEL"), bar(shows(owner, page)))
        assertEquals(1, ticket(owner).switchDays, "not declined")
        page.hidden()
        job(owner)
        assertNull(notifier.current, "seen: no notification")
        assertEquals("Find an opponent · Waiting", findRow(owner)?.text)
        assertEquals("Play online", home(owner))

        page.shown()
        page.ask(ticket(owner), 1)
        assertEquals("Play someone waiting at 1 day per move?", asked(owner, page), "the row asks again")
    }

    @Test
    fun `NO wins even before the page has marked the offer seen`() {
        val owner = owner()
        offered(owner, 1)
        job(owner)
        val page = findPage(owner)
        assertTrue(page.notNow(ticket(owner)))
        assertEquals(1, ticket(owner).newOffer, "not saved as seen yet")
        assertEquals(listOf(1), rowDays(owner, page))
        page.displayed(ticket(owner))
        assertEquals(listOf(1), rowDays(owner, page), "the page's effect does not ask again")
        assertNull(ticket(owner).newOffer)
    }

    @Test
    fun `the top bar's arrow on the question is not now, and anywhere else, and any other goBack, leaves`() {
        val owner = owner()
        offered(owner, 1)
        job(owner)
        val page = findPage(owner)
        page.displayed(ticket(owner))
        assertTrue(!page.onBackPressed(), "the system back key and the page's own goBack are never taken by the question")
        assertIs<WaitingPage.Question>(shows(owner, page))
        assertTrue(page.notNow(ticket(owner)), "the arrow stays on the page")
        assertEquals(listOf(1), rowDays(owner, page))
        assertEquals(1, ticket(owner).switchDays)
        assertTrue(!page.notNow(ticket(owner)), "the arrow on the waiting page leaves Find an opponent")
        assertTrue(!page.onBackPressed())
    }

    /** LightScreen.goBack asks the view model first, so a page that took Back while asking would swallow its own exit. */
    @Test
    fun `a pairing while the question shows opens the board`() {
        val owner = owner()
        offered(owner, 1)
        job(owner)
        val page = findPage(owner)
        page.displayed(ticket(owner))
        assertNull(page.paired(owner.state.value))
        assertIs<WaitingPage.Question>(shows(owner, page))
        val taker = Phone(relay, 40, "taker").also(phones::add)
        runBlocking { taker.c.findOpponent(3) }
        owner.readTicket()
        val game = assertNotNull(page.paired(owner.state.value), "the Ticket was taken at its own days")
        assertEquals(3, assertNotNull(owner.state.value.game(game)).daysPerMove)
        assertTrue(!page.onBackPressed(), "goBack(FriendExit) reaches the caller")
    }

    @Test
    fun `reopening with a seen offer shows the row, not the question`() {
        val owner = owner()
        offered(owner, 1)
        job(owner)
        findPage(owner).also { it.displayed(ticket(owner)) }.hidden()
        val again = findPage(owner)
        assertEquals(listOf(1), rowDays(owner, again))
        again.displayed(ticket(owner))
        assertEquals(listOf(1), rowDays(owner, again))
    }

    @Test
    fun `when the offer asked about goes, the next unseen one is asked at once, and a row for a gone offer asks nothing`() {
        val owner = owner()
        val (first, second) = offered(owner, 1, 7)
        job(owner)
        val page = findPage(owner)
        page.displayed(ticket(owner))
        assertEquals("Play someone waiting at 1 day per move?", asked(owner, page))
        runBlocking { first.c.cancelFind() }
        owner.readTicket()
        assertEquals("Play someone waiting at 7 days per move?", asked(owner, page), "7 days, never shown, is asked before the page's effect runs")
        page.displayed(ticket(owner))
        assertTrue(page.notNow(ticket(owner)))
        runBlocking { second.c.cancelFind() }
        owner.readTicket()
        page.displayed(ticket(owner))
        assertIs<WaitingPage.Waiting>(shows(owner, page))
        page.ask(ticket(owner), 7)
        assertEquals(emptyList(), rowDays(owner, page), "a tap on the gone offer's row asks nothing")

        // The Relay lists only older Tickets, so a gone speed coming back is the Relay's order changing.
        val back = ticket(owner).copy(waitingDays = listOf(7))
        page.displayed(back)
        assertNull(page.question(back), "7 days was seen: a row, never the question unasked")
    }

    @Test
    fun `a question left open for an offer that went is forgotten, and does not come back with it`() {
        val owner = owner()
        val (first) = offered(owner, 1)
        job(owner)
        val page = findPage(owner)
        page.displayed(ticket(owner))
        assertIs<WaitingPage.Question>(shows(owner, page))
        runBlocking { first.c.cancelFind() }
        owner.readTicket()
        page.displayed(ticket(owner))
        val back = ticket(owner).copy(waitingDays = listOf(1))
        page.displayed(back)
        assertNull(page.question(back))
    }

    @Test
    fun `YES plays at the days the question showed, though the head has moved on`() {
        val owner = owner()
        val (first) = offered(owner, 1, 7)
        job(owner)
        val page = findPage(owner)
        page.displayed(ticket(owner))
        val question = assertIs<WaitingPage.Question>(shows(owner, page))
        runBlocking { first.c.cancelFind() }
        owner.readTicket()
        page.displayed(ticket(owner))
        assertEquals("Play someone waiting at 7 days per move?", asked(owner, page))
        page.switchTicket(question.days)
        assertEquals(3, ticket(owner).daysPerMove, "no one waits at 1 day now, and 7 days was not what YES said")
        assertTrue(owner.state.value.games.isEmpty())
        assertEquals(listOf(7), ticket(owner).waitingDays)
        assertEquals(UiCopy.refusal(Refusal.NO_TICKET_WAITING), page.findError)
    }

    @Test
    fun `YES opens the board at the days it showed`() {
        val owner = owner()
        offered(owner, 1)
        job(owner)
        val page = findPage(owner)
        page.displayed(ticket(owner))
        page.paired(owner.state.value)
        page.switchTicket(assertIs<WaitingPage.Question>(shows(owner, page)).days)
        val game = assertNotNull(page.paired(owner.state.value))
        assertEquals(1, assertNotNull(owner.state.value.game(game)).daysPerMove)
    }

    @Test
    fun `Find an opponent marks only the offer it shows, and only on screen`() {
        val owner = owner()
        offered(owner, 1)
        job(owner)
        val page = FriendViewModel(owner, FriendPage.FIND, null)
        page.displayed(ticket(owner))
        assertEquals(emptyList(), ticket(owner).shownDays, "composed but not on screen")
        owner.offerShown("another Ticket", 1)
        assertEquals(emptyList(), ticket(owner).shownDays, "another Ticket's page")
        page.shown()
        page.displayed(ticket(owner))
        assertEquals(listOf(1), ticket(owner).shownDays)
        assertNull(ticket(owner).newOffer)
        page.onAppPause()
        job(owner)
        assertNull(notifier.current)
        assertEquals("Find an opponent · Waiting", findRow(owner)?.text)
    }

    @Test
    fun `the offer behind the one shown is news once it comes to the head`() {
        val owner = owner()
        val (first) = offered(owner, 1, 7)
        job(owner)
        assertEquals(1, ticket(owner).switchDays)
        val page = findPage(owner)
        page.displayed(ticket(owner))
        page.hidden()
        assertEquals(listOf(1), ticket(owner).shownDays, "7 was never on the page")
        runBlocking { first.c.cancelFind() }
        job(owner)
        assertEquals(NotificationText("Someone is waiting", "at 7 days per move"), notifier.current)
        assertEquals("Find an opponent* · Waiting", findRow(owner)?.text)
        assertEquals("Play online*", home(owner))
    }

    @Test
    fun `an unseen offer that leaves for the next one tells of the next one`() {
        val owner = owner()
        val (first) = offered(owner, 3, 7, own = 1)
        job(owner)
        assertEquals(NotificationText("Someone is waiting", "at 3 days per move"), notifier.current)
        runBlocking { first.c.cancelFind() }
        job(owner)
        assertEquals(NotificationText("Someone is waiting", "at 7 days per move"), notifier.current)
        assertEquals("Find an opponent* · Waiting", findRow(owner)?.text)
    }

    @Test
    fun `the background job posts nothing while Find an opponent is on screen`() {
        val owner = owner()
        offline = true
        owner.findOpponent(3)
        val page = findPage(owner)
        offline = false
        phones += Phone(relay, 21, "waiting1").also { runBlocking { it.c.findOpponent(1) } }
        job(owner)
        assertTrue(notifier.shown.isEmpty(), notifier.shown.toString())
        assertEquals("Find an opponent · Waiting", findRow(owner)?.text)
        page.displayed(ticket(owner))
        page.hidden()
        job(owner)
        assertTrue(notifier.shown.isEmpty(), notifier.shown.toString())
    }

    @Test
    fun `a stale read after the page showed the offer raises no news again`() {
        val center = NotificationCenter(null, notifier, emptyList(), null)
        val stale = OpenTicket("s", 3, expiresAt = 9, waitingDays = listOf(1))
        val fresh = stale.copy(shownDays = listOf(1))
        val page = Any()
        center.attend(page, true, NotificationData.TICKET)
        center.record(emptyList(), fresh, 0)
        center.record(emptyList(), stale, 0)
        center.show()
        center.attend(page, false)
        center.record(emptyList(), fresh, 0)
        center.show()
        assertTrue(notifier.shown.isEmpty(), notifier.shown.toString())
        assertEquals(emptySet(), center.data.value.unseenGames)
        assertEquals(emptyMap(), center.data.value.unseen)
        assertTrue(!ticketUnseen(fresh, center.data.value.unseenGames))
    }

    private fun assertOfferGone(owner: FriendOwner) {
        val data = assertNotNull(owner.notifications).data.value
        assertTrue(NotificationData.TICKET !in data.unseen && NotificationData.TICKET !in data.unseenGames, data.toString())
        assertTrue(findRow(owner)?.unseen != true, "the row's asterisk is gone")
        assertTrue(notifier.current != someoneWaiting, notifier.shown.toString())
    }

    @Test
    fun `the offer's news goes when the Ticket is matched`() {
        val owner = owner()
        offered(owner, 1)
        job(owner)
        assertEquals(someoneWaiting, notifier.current)
        phones += Phone(relay, 30, "stranger").also { runBlocking { it.c.findOpponent(3) } }
        job(owner)
        assertNull(owner.state.value.ticket)
        assertOfferGone(owner)
    }

    @Test
    fun `the offer's news goes when the Ticket expires`() {
        val owner = owner()
        offered(owner, 1)
        job(owner)
        relay.now += 8 * Protocol.DAY_MS
        job(owner)
        assertTrue(ticket(owner).expired)
        assertOfferGone(owner)
        assertNull(notifier.current)
        assertEquals("Play online", home(owner))
    }

    @Test
    fun `the offer's news goes when the Ticket is cancelled`() {
        val owner = owner()
        offered(owner, 1)
        job(owner)
        owner.cancelFind()
        job(owner)
        assertOfferGone(owner)
        assertNull(notifier.current)
        assertEquals("Play online", home(owner))
    }

    @Test
    fun `an offer that arrives on the list marks the row and posts nothing`() {
        val owner = owner()
        owner.attend(Any(), true)
        offered(owner, 7)
        runBlocking { owner.syncNow() }
        job(owner)
        assertTrue(notifier.shown.isEmpty(), notifier.shown.toString())
        assertEquals("Find an opponent* · Waiting", findRow(owner)?.text)
    }

    @Test
    fun `with Offers off an offer gives the asterisks only`() {
        val owner = owner()
        owner.setNotifications(NotificationGroup.OFFERS, false)
        offered(owner, 1)
        job(owner)
        assertTrue(notifier.shown.isEmpty(), notifier.shown.toString())
        assertEquals("Find an opponent* · Waiting", findRow(owner)?.text)
        assertEquals("Play online*", home(owner))
    }

    @Test
    fun `an offer that vanishes unseen takes its asterisks, and the notification goes when nothing else is unseen`() {
        val owner = owner()
        val (waiting) = offered(owner, 1)
        job(owner)
        assertEquals(someoneWaiting, notifier.current)
        runBlocking { waiting.c.cancelFind() }
        job(owner)
        assertNull(notifier.current, "cancelled")
        assertEquals("Find an opponent · Waiting", findRow(owner)?.text)
        assertEquals("Play online", home(owner))
    }

    @Test
    fun `an offer that vanishes beside a Game's news leaves that Game's notification`() {
        val owner = owner()
        val id = joined(owner, friendSide = Side.WHITE)
        runBlocking { friend.c.play(id, friend.move(id, "e2e4")) }
        val (waiting) = offered(owner, 1)
        job(owner)
        assertEquals(NotificationText("Your move", "1 game · Someone is waiting"), notifier.current)
        runBlocking { waiting.c.cancelFind() }
        job(owner)
        assertEquals(NotificationText("Your move", "${label(owner, id)} played e4"), notifier.current)
        assertEquals("Play online*", home(owner))
    }

    @Test
    fun `only the offer at the head not yet shown is news`() {
        val shown = OpenTicket("s", 3, expiresAt = 9, waitingDays = listOf(1), shownDays = listOf(1))
        assertTrue(NotificationRules.news(emptyList(), shown.copy(waitingDays = emptyList()), emptyList(), shown).isEmpty(), "shown")
        val behind = shown.copy(waitingDays = listOf(1, 7))
        assertTrue(NotificationRules.news(emptyList(), shown, emptyList(), behind).isEmpty(), "7 behind the 1 on the page")
        val head = shown.copy(waitingDays = listOf(7))
        assertEquals(Unseen(NotificationKind.OFFER_WAITING, "Someone is waiting", "at 7 days per move"), NotificationRules.news(emptyList(), behind, emptyList(), head)[NotificationData.TICKET])
        assertTrue(NotificationRules.news(emptyList(), head, emptyList(), head).isEmpty(), "the same offer again")
        assertTrue(NotificationRules.news(emptyList(), null, emptyList(), head.copy(switchingTo = 7)).isEmpty(), "a Switch waiting to send")
    }

    @Test
    fun `several items with the offer among them read N games and Someone is waiting`() {
        val offer = Unseen(NotificationKind.OFFER_WAITING, "Someone is waiting", "at 1 day per move")
        assertEquals(NotificationText("Your move", "1 game · Someone is waiting"), NotificationRules.lines(mapOf("a" to unseen(), NotificationData.TICKET to offer)))
        assertEquals(NotificationText("Your move", "2 games · Someone is waiting"), NotificationRules.lines(mapOf("a" to unseen(), "b" to unseen(), NotificationData.TICKET to offer)))
        assertEquals(someoneWaiting, NotificationRules.lines(mapOf(NotificationData.TICKET to offer)))
    }

    // ---- Match found (owner, 2026-12-06) -------------------------------------------------------

    @Test
    fun `Match found, the background sync reads a waiting Ticket, every 15 minutes, and notifies the pairing`() {
        val owner = owner()
        owner.findOpponent(3)
        assertTrue(assertNotNull(owner.state.value.ticket).open)
        assertEquals(15.minutes, jobs.intervals.last(), "a waiting Ticket asks for the fastest cadence")
        val stranger = Phone(relay, 8, "stranger").also(phones::add)
        val game = assertNotNull(runBlocking { (stranger.c.findOpponent(3) as Delivery.Done).game })
        job(owner)
        val mine = assertNotNull(owner.state.value.game(game.gameId))
        assertNull(owner.state.value.ticket)
        assertEquals(NotificationText("Match found", "${mine.label} · You play ${UiCopy.sideName(mine.seat.side)}"), notifier.current)
    }

    @Test
    fun `a Game that was not there is Match found only when it holds the Ticket's secret`() {
        val owner = owner()
        val id = joined(owner, friendSide = Side.WHITE)
        val game = assertNotNull(owner.state.value.game(id))
        val ticket = OpenTicket(game.seat.secret, 3, expiresAt = relay.now + Protocol.DAY_MS)
        assertEquals(NotificationKind.MATCH_FOUND, NotificationRules.news(emptyList(), ticket, listOf(game))[id]?.kind)
        assertTrue(NotificationRules.news(emptyList(), ticket.copy(secret = "other"), listOf(game)).isEmpty(), "a code the user typed")
        assertTrue(NotificationRules.news(emptyList(), null, listOf(game)).isEmpty())
    }

    // ---- Deadline Reminders (decided by the coordinator, owner to confirm) -----------------------

    @Test
    fun `reminders fall when a quarter of the time is left and 4 hours before the Deadline`() {
        val hour = 3_600_000L
        assertEquals(listOf(4 * hour), NotificationRules.reminderTimes(1), "1 day: the quarter (6h) is too near the last")
        assertEquals(listOf(12 * hour, 4 * hour), NotificationRules.reminderTimes(2))
        assertEquals(listOf(18 * hour, 4 * hour), NotificationRules.reminderTimes(3))
        assertEquals(listOf(42 * hour, 4 * hour), NotificationRules.reminderTimes(7))
    }

    @Test
    fun `a Deadline Reminder is given once per step on the user's Move, the latest only after a gap`() {
        val owner = owner()
        val id = joined(owner, friendSide = Side.BLACK)
        val deadline = assertNotNull(owner.state.value.game(id)?.deadline)
        val name = label(owner, id)
        job(owner)
        assertTrue(notifier.shown.isEmpty(), "3 days left: no reminder yet")

        relay.now = deadline - 17 * 3_600_000L
        job(owner)
        assertEquals(NotificationText("Your move", "$name · 17h left"), notifier.current)
        job(owner)
        assertEquals(1, notifier.shown.size, "once per step")

        relay.now = deadline - 3 * 3_600_000L
        job(owner)
        assertEquals(NotificationText("Your move", "$name · 3h left"), notifier.current)
        assertEquals(2, notifier.shown.size)

        // A gap: both steps passed while no job ran, on a new Game: only the latest is given.
        val game = assertNotNull(owner.state.value.game(id))
        val fresh = NotificationRules.reminderDue(game, deadline - 3_600_000L, null)
        assertEquals(1, fresh?.step)
        assertNull(NotificationRules.reminderDue(game, deadline + 1, null), "past the Deadline: none")
    }

    @Test
    fun `reminders switched off give none`() {
        val owner = owner()
        val id = joined(owner, friendSide = Side.BLACK)
        owner.setNotifications(NotificationGroup.REMINDERS, false)
        relay.now = assertNotNull(owner.state.value.game(id)?.deadline) - 3_600_000L
        job(owner)
        assertTrue(notifier.shown.isEmpty())
    }

    // ---- Adaptive cadence (owner, 2026-12-03) ------------------------------------------------

    @Test
    fun `the cadence is 15 minutes, 30, 1 hour or 3 by the opponent's last Move`() {
        val hour = 3_600_000L
        assertEquals(15.minutes, NotificationRules.interval(10 * 60_000L))
        assertEquals(30.minutes, NotificationRules.interval(2 * hour))
        assertEquals(1.hours, NotificationRules.interval(10 * hour))
        assertEquals(3.hours, NotificationRules.interval(3 * 24 * hour))

        val owner = owner()
        val id = joined(owner, friendSide = Side.WHITE)
        runBlocking { friend.c.play(id, friend.move(id, "e2e4")) }
        runBlocking { owner.syncNow() }
        val played = assertNotNull(owner.state.value.game(id)?.log).game.position.moveFromUci("e7e5")!!
        owner.choose(id, played)
        owner.send(id)
        val games = owner.state.value.games
        val start = relay.now
        assertEquals(15.minutes, jobs.intervals.last(), "the opponent moved a moment ago")
        assertEquals(30.minutes, NotificationRules.cadence(games, null, start + 2 * hour, reminders = false))
        assertEquals(1.hours, NotificationRules.cadence(games, null, start + 10 * hour, reminders = false))
        assertEquals(3.hours, NotificationRules.cadence(games, null, start + 30 * hour, reminders = false))
    }

    @Test
    fun `nothing waiting and no reminder to give, no periodic job, and a Game on the user's Move keeps one for its reminders`() {
        val hour = 3_600_000L
        val owner = owner()
        val id = joined(owner, friendSide = Side.BLACK)
        val game = assertNotNull(owner.state.value.game(id))
        assertTrue(game.yourMove)
        assertNull(NotificationRules.cadence(listOf(game), null, relay.now, reminders = false), "nothing waits on the opponent")
        // 3 days per Move: the first reminder falls 54 hours from now.
        assertEquals(3.hours, NotificationRules.cadence(listOf(game), null, relay.now, reminders = true))
        assertEquals(3.hours, jobs.intervals.last())
        assertEquals(15.minutes, NotificationRules.cadence(listOf(game), null, game.deadline!! - 18 * hour - 60_000L, reminders = true))
        assertEquals(15.minutes, NotificationRules.cadence(emptyList(), OpenTicket("s", 3), relay.now, reminders = false))
        assertNull(NotificationRules.cadence(emptyList(), OpenTicket("s", 3, expired = true), relay.now, reminders = false))
    }

    // ---- The one-time Notifications page and POST_NOTIFICATIONS (PV52, owner 2026-12-06) ---------

    /** How often [center] asked LightOS for POST_NOTIFICATIONS while [block] ran. */
    private fun asks(center: NotificationCenter, block: () -> Unit): Int {
        var asks = 0
        val listening = CoroutineScope(Dispatchers.Unconfined).launch { center.asking.collect { asks++ } }
        block()
        listening.cancel()
        return asks
    }

    private fun page(owner: FriendOwner) = OnlinePage.of(owner.state.value.noticeShown, owner.notifications?.data?.value)

    @Test
    fun `Play online shows the notice, then the Notifications page once, then the list`() {
        val owner = owner()
        assertEquals(OnlinePage.NOTICE, page(owner))
        owner.noticeSeen()
        assertEquals(OnlinePage.NOTIFICATIONS, page(owner), "right after OK")
        assertEquals(OnlinePage.NOTIFICATIONS, page(owner()), "back without Continue: shown again next time")
        owner.finishNotificationSetup(NotificationGroup.entries.associateWith { it.on })
        assertEquals(OnlinePage.LIST, page(owner))
        assertEquals(OnlinePage.LIST, page(owner()), "saved: a later process shows the list")
        assertTrue(assertNotNull(NotificationStore(dir).load()).setupShown)
        // Without notifications (no Notifier) there is no page to show.
        assertEquals(OnlinePage.LIST, OnlinePage.of(noticeShown = true, notifications = null))
        assertEquals(OnlinePage.NOTICE, OnlinePage.of(noticeShown = false, notifications = null))
    }

    @Test
    fun `a 0_7_0 user who accepted the notice sees the Notifications page once`() {
        // 0.7.0 wrote noticeShown in correspondence.json and had no notifications.json.
        owner().noticeSeen()
        File(dir, NotificationStore.FILE).delete()
        val upgraded = owner()
        assertEquals(OnlinePage.NOTIFICATIONS, page(upgraded))
        upgraded.finishNotificationSetup(emptyMap())
        assertEquals(OnlinePage.LIST, page(owner()))
        // A file from before the page (no setupShown) reads as not shown.
        assertEquals(false, NotificationData.decode("""{"switches":{"MOVES":false}}""")?.setupShown)
    }

    @Test
    fun `Continue saves the switches and asks only when a group is on and the permission isn't granted`() {
        notifier.allowed = false
        val owner = owner()
        val center = assertNotNull(owner.notifications)
        val chosen = mapOf(
            NotificationGroup.MOVES to true,
            NotificationGroup.OFFERS to false,
            NotificationGroup.ENDINGS to true,
            NotificationGroup.REMINDERS to false,
        )
        assertEquals(1, asks(center) { owner.finishNotificationSetup(chosen) })
        val saved = assertNotNull(NotificationStore(dir).load())
        assertEquals(chosen, NotificationGroup.entries.associateWith(saved::isOn), "switches saved")
        assertEquals(chosen.values.toList(), NotificationGroup.entries.map { owner().notifications!!.data.value.isOn(it) })

        // Already granted: nothing to ask.
        notifier.allowed = true
        assertEquals(0, asks(center) { owner.finishNotificationSetup(chosen) })
        assertTrue(!NotificationRules.shouldAsk(chosen, granted = true))
        assertTrue(NotificationRules.shouldAsk(chosen, granted = false))
    }

    @Test
    fun `with every group off Continue never asks`() {
        notifier.allowed = false
        val owner = owner()
        val center = assertNotNull(owner.notifications)
        val allOff = NotificationGroup.entries.associateWith { false }
        assertEquals(0, asks(center) { owner.finishNotificationSetup(allOff) })
        assertTrue(!NotificationRules.shouldAsk(allOff, granted = false))
        assertTrue(NotificationGroup.entries.none { center.data.value.isOn(it) })
        assertTrue(center.data.value.setupShown)
    }

    @Test
    fun `Create code, Join game and Find an opponent never ask, even before the page`() {
        notifier.allowed = false
        val owner = owner()
        val center = assertNotNull(owner.notifications)
        assertEquals(0, asks(center) {
            owner.create(Side.WHITE, 3) {}
            joined(owner)
            owner.findOpponent(3)
        })
        assertTrue(!center.data.value.setupShown)
    }

    @Test
    fun `without the permission nothing is posted, and the news waits for it`() {
        notifier.allowed = false
        val owner = owner()
        val id = joined(owner, friendSide = Side.WHITE)
        runBlocking { friend.c.play(id, friend.move(id, "e2e4")) }
        job(owner)
        assertTrue(notifier.shown.isEmpty())
        notifier.allowed = true
        job(owner)
        assertEquals(NotificationText("Your move", "${label(owner, id)} played e4"), notifier.current)
    }

    @Test
    fun `the switches default to all on but Game over, and are saved`() {
        assertEquals(listOf(true, true, false, true), NotificationGroup.entries.map { NotificationData().isOn(it) })
        val owner = owner()
        owner.setNotifications(NotificationGroup.OFFERS, false)
        assertEquals(false, NotificationStore(dir).load()?.isOn(NotificationGroup.OFFERS))
        assertEquals("Offers · Off", UiCopy.switchRow(NotificationGroup.OFFERS, false))
    }
}
