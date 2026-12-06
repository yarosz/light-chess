package com.yarosz.chess

import com.thelightphone.sdk.LightJobResult
import com.yarosz.chess.correspondence.Correspondence
import com.yarosz.chess.correspondence.CorrespondenceStore
import com.yarosz.chess.correspondence.Delivery
import com.yarosz.chess.correspondence.OpenTicket
import com.yarosz.chess.correspondence.Phone
import com.yarosz.chess.relay.FakeRelay
import com.yarosz.chess.relay.Protocol
import com.yarosz.chess.relay.RelayClient
import com.yarosz.chess.rules.Side
import java.io.File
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
 * Chess's notifications (PV51) on the JVM: which events notify, the copy for one Game or several, the
 * Deadline Reminders, the adaptive cadence, Match found, and POST_NOTIFICATIONS asked once.
 */
class NotificationsTest {

    /** The Tool's notification, as a list of what was posted and cancelled. */
    private class FakeNotifier(var allowed: Boolean = true) : Notifier {
        val shown = mutableListOf<NotificationLines?>()
        val current: NotificationLines? get() = shown.lastOrNull()
        override fun granted() = allowed
        override fun post(lines: NotificationLines) {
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

    @AfterTest
    fun clean() {
        dir.deleteRecursively()
        phones.forEach(Phone::clean)
    }

    /** This phone's owner, as the process would make it: its Games and notifications in [dir]. */
    private fun owner(): FriendOwner {
        val correspondence = Correspondence(RelayClient(relay), CorrespondenceStore(dir)) { relay.now }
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
        assertEquals(NotificationLines("Your move", "${label(owner, id)} played e4"), notifier.current)

        val second = joined(owner, friendSide = Side.WHITE)
        runBlocking { friend.c.play(second, friend.move(second, "d2d4")) }
        job(owner)
        assertEquals(NotificationLines("Your move", "2 games"), notifier.current)
        assertEquals(NotificationLines("Your move", "2 games"), NotificationRules.lines(mapOf("a" to unseen(), "b" to unseen())))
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
        assertEquals(NotificationLines("Draw offered", "$name offered a draw"), notifier.current)

        // The user resigns on the board (no news), then the friend offers a rematch.
        owner.attend(this, true)
        owner.resign(id)
        owner.attend(this, false)
        runBlocking { friend.c.syncAll(); friend.c.offerRematch(id) }
        job(owner)
        assertEquals(NotificationLines("Rematch offered", "$name offered a rematch"), notifier.current)

        // A code this phone made, joined by the friend: the friend is White and hasn't moved.
        owner.attend(this, true)
        owner.attend(this, false)
        var made: String? = null
        owner.create(Side.BLACK, 3) { made = (it as? Delivery.Done)?.game?.gameId }
        val code = assertNotNull(owner.state.value.game(assertNotNull(made))?.invite?.code)
        runBlocking { friend.c.redeemInvite(code) }
        job(owner)
        assertEquals(NotificationLines("Game started", "${label(owner, made!!)} joined"), notifier.current)
    }

    @Test
    fun `a Game the opponent ended notifies only with Game over switched on, and the user's own resignation never`() {
        val owner = owner()
        val id = joined(owner, friendSide = Side.WHITE)
        runBlocking { friend.c.resign(id) }
        job(owner)
        assertTrue(notifier.shown.isEmpty(), "Game over starts off (PV51, owner to confirm)")

        owner.setNotifications(NotificationGroup.ENDINGS, true)
        val second = joined(owner, friendSide = Side.WHITE)
        runBlocking { friend.c.resign(second) }
        job(owner)
        assertEquals(NotificationLines("Game over", "${label(owner, second)} · You won by resignation"), notifier.current)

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
        assertEquals(NotificationLines("Match found", "${mine.label} · You play ${UiCopy.sideName(mine.seat.side)}"), notifier.current)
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
        assertEquals(NotificationLines("Your move", "$name · 17h left"), notifier.current)
        job(owner)
        assertEquals(1, notifier.shown.size, "once per step")

        relay.now = deadline - 3 * 3_600_000L
        job(owner)
        assertEquals(NotificationLines("Your move", "$name · 3h left"), notifier.current)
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

    // ---- POST_NOTIFICATIONS, asked once (PV51) ---------------------------------------------------

    @Test
    fun `POST_NOTIFICATIONS is asked the first time an online Game is created, joined or a Ticket opened, and never again`() {
        notifier.allowed = false
        val owner = owner()
        val center = assertNotNull(owner.notifications)
        var asks = 0
        val listening = CoroutineScope(Dispatchers.Unconfined).launch { center.asking.collect { asks++ } }
        owner.create(Side.WHITE, 3) {}
        assertEquals(1, asks)
        joined(owner)
        owner.findOpponent(3)
        assertEquals(1, asks, "asked once")
        assertTrue(center.data.value.asked)
        listening.cancel()

        // Saved: a later process never asks either.
        val again = assertNotNull(owner().notifications)
        assertTrue(again.data.value.asked)
        assertTrue(!NotificationRules.shouldAsk(again.data.value, granted = false))
        // Already granted, or every switch off: nothing to ask.
        assertTrue(!NotificationRules.shouldAsk(NotificationData(), granted = true))
        assertTrue(NotificationRules.shouldAsk(NotificationData(), granted = false))
        val allOff = NotificationData(switches = NotificationGroup.entries.associateWith { false })
        assertTrue(!NotificationRules.shouldAsk(allOff, granted = false))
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
        assertEquals(NotificationLines("Your move", "${label(owner, id)} played e4"), notifier.current)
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
