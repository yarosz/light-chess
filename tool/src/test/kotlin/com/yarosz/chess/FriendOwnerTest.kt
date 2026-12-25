package com.yarosz.chess

import com.thelightphone.sdk.LightJobResult
import com.thelightphone.sdk.textentry.LightTextEditResult
import com.yarosz.chess.board.LastMoveMark
import com.yarosz.chess.correspondence.Correspondence
import com.yarosz.chess.correspondence.CorrespondenceStore
import com.yarosz.chess.correspondence.Delivery
import com.yarosz.chess.correspondence.Halt
import com.yarosz.chess.correspondence.HaltReason
import com.yarosz.chess.correspondence.LiveOwner
import com.yarosz.chess.correspondence.Phone
import com.yarosz.chess.correspondence.PlayAgain
import com.yarosz.chess.correspondence.Refusal
import com.yarosz.chess.correspondence.Stage
import com.yarosz.chess.relay.FakeRelay
import com.yarosz.chess.relay.LiveConnector
import com.yarosz.chess.relay.Protocol
import com.yarosz.chess.relay.RelayClient
import com.yarosz.chess.relay.RelayRequest
import com.yarosz.chess.relay.RelayResponse
import com.yarosz.chess.relay.RelayTransport
import com.yarosz.chess.relay.Weather
import com.yarosz.chess.rules.Side
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/**
 * Play a friend's process-wide owner on the JVM (W1, W7, W8, F11): what it sends, when it schedules
 * the LightWork jobs, the confirmation before a Move goes, and the Menu's count.
 */
class FriendOwnerTest {

    /** The LightWork calls the owner made, in order. */
    private class RecordingJobs : SyncJobs {
        val calls = mutableListOf<String>()

        /** Every interval the periodic job was given, null for a cancel (PV52's cadence). */
        val intervals = mutableListOf<kotlin.time.Duration?>()
        private var on = false
        override fun periodic(every: kotlin.time.Duration?) {
            intervals += every
            // A changed interval keeps the job on: "periodic on" is logged once per start.
            if (every != null && on) return
            on = every != null
            calls += if (every != null) "periodic on" else "periodic off"
        }

        override fun soon() {
            calls += "soon"
        }
    }

    /** Every request that reached the transport; [offline] makes each one fail as no connection would. */
    private class CountingTransport(private val relay: FakeRelay) : RelayTransport {
        var calls = 0
        var offline = false
        var cancelled = false

        /** While set, a request waits for it, as on a stalled network. */
        var stall: CompletableDeferred<Unit>? = null

        /** A response that stands in for every answer while set: a 5xx, Cloudflare's own 429 page. */
        var outage: RelayResponse? = null
        override suspend fun exchange(request: RelayRequest): RelayResponse {
            calls++
            if (cancelled) throw CancellationException("the job was stopped")
            stall?.await()
            if (offline) throw IOException("offline")
            outage?.let { return it }
            return relay.handle(request)
        }
    }

    /** An owner whose transport remembers what each request came to, with [online] as the phone's network state. */
    private fun reachOwner(online: () -> Boolean?): FriendOwner {
        val reach = ReachTransport(transport, online)
        val correspondence = Correspondence(RelayClient(reach), CorrespondenceStore(dir)) { relay.now }
        return FriendOwner(correspondence, jobs, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), Dispatchers.Unconfined, reach = { reach.reach })
    }

    private val relay = FakeRelay()
    private val dir: File = Files.createTempDirectory("friend-owner").toFile()
    private val transport = CountingTransport(relay)
    private val jobs = RecordingJobs()
    private val friend = Phone(relay, 7, "friend")

    private fun owner(): FriendOwner {
        val correspondence = Correspondence(RelayClient(transport), CorrespondenceStore(dir)) { relay.now }
        return FriendOwner(correspondence, jobs, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), Dispatchers.Unconfined)
    }

    /** The sockets the owner asked for. */
    private var opens = 0

    /** An owner with a live socket on the fake Relay, under virtual time: the test ticks it. */
    private fun liveOwner(): FriendOwner {
        val correspondence = Correspondence(RelayClient(transport), CorrespondenceStore(dir)) { relay.now }
        val live = LiveConnector { ticket, listener -> opens++; relay.live().open(ticket, listener) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        return FriendOwner(correspondence, jobs, scope, Dispatchers.Unconfined, live = live, clock = { relay.now }, liveTickMs = null)
    }

    @Test
    fun `the screens get each Game's Play again and the Contacts, and act on them (PV70)`() = runBlocking<Unit> {
        val correspondence = Correspondence(RelayClient(transport), CorrespondenceStore(dir), faxNumbers = { true }) { relay.now }
        val owner = FriendOwner(correspondence, jobs, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), Dispatchers.Unconfined)
        val other = Phone(relay, 8, "other", contactOffers = true)
        try {
            var created: String? = null
            owner.create(Side.WHITE, 3) { created = (it as? Delivery.Done)?.game?.gameId }
            val id = assertNotNull(created)
            other.c.redeemInvite(assertNotNull(owner.state.value.game(id)?.invite?.code))
            owner.syncNow()
            other.c.syncAll()
            owner.syncNow()
            assertEquals(PlayAgain.CONTACT_MADE, owner.state.value.playAgain[id])
            val contact = owner.state.value.contacts.single()
            assertEquals(owner.state.value.game(id)?.label, contact.name)
            owner.renameContact(contact.id, "Ana")
            assertEquals("Ana", owner.state.value.contacts.single().name)
            var invited: Delivery? = null
            owner.inviteContact(contact.id, Side.BLACK, 7) { invited = it }
            val waiting = assertNotNull((invited as? Delivery.Done)?.game)
            assertEquals(waiting.gameId, owner.state.value.invitation(contact.id)?.gameId)
            owner.cancelContactInvite(contact.id)
            assertNull(owner.state.value.invitation(contact.id))
            owner.deleteContact(contact.id)
            assertTrue(owner.state.value.contacts.isEmpty())
        } finally {
            other.clean()
        }
    }

    @Test
    fun `only the board of a started Game that isn't Stopped opens a socket (ADR 0004, U6)`() = runBlocking<Unit> {
        val owner = liveOwner()
        owner.watch("0".repeat(64))
        owner.sync()
        assertEquals(0, opens, "no Game")
        var created: String? = null
        owner.create(Side.WHITE, 3) { created = (it as? Delivery.Done)?.game?.gameId }
        val invite = assertNotNull(created)
        owner.watch(invite)
        assertEquals(0, opens, "an invite")
        assertNull(owner.state.value.linked)

        friend.c.redeemInvite(assertNotNull(owner.state.value.game(invite)?.invite?.code))
        owner.syncNow()
        assertEquals(1, opens, "the invite started while its board showed")
        assertEquals(invite, owner.state.value.linked)
        owner.unwatch(invite, now = true)
        assertNull(owner.state.value.linked)

        relay.delete(invite)
        owner.syncNow()
        assertEquals(HaltReason.GONE, owner.state.value.game(invite)?.halt?.reason)
        owner.watch(invite)
        assertEquals(1, opens, "a Stopped Game")
    }

    @Test
    fun `Live shows once both Seats are here, in place of the plain status lines only (G3, U2)`() = runBlocking<Unit> {
        val id = friendStarted()
        val owner = liveOwner()
        owner.watch(id)
        assertEquals(id, owner.state.value.linked, "the socket is open: the board needs no poll (U3)")
        assertNull(owner.state.value.live, "the friend isn't here")
        val friendLive = LiveOwner(friend.c, relay.live(), CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), clock = { relay.now }, tickMs = null)
        friendLive.watch(id)
        assertEquals(id, owner.state.value.live)
        val game = assertNotNull(owner.state.value.game(id))
        assertEquals(UiCopy.LIVE_YOUR_MOVE, FriendStrip.of(game, relay.now, live = true).status)

        // The friend's Move arrives by push; the strip says whose move it is, Live, with no Time Left.
        owner.choose(id, game.log!!.game.position.moveFromUci("e2e4")!!)
        owner.send(id)
        friend.c.play(id, friend.move(id, "e7e5"))
        assertEquals(2, owner.state.value.game(id)?.log?.game?.ply, "read on the push, with no poll")
        assertEquals(id, owner.state.value.live)

        // The friend's board goes: their socket closes, and Live goes with it.
        friendLive.unwatch(id, now = true)
        assertNull(owner.state.value.live)
        assertEquals(id, owner.state.value.linked)
        owner.unwatch(id, now = false)
        relay.now += LiveOwner.GRACE_MS
        owner.tickLive()
        assertNull(owner.state.value.linked, "closed 10 s after the board left")
    }

    @Test
    fun `a pause on a page over the board closes its socket now (W7, U1)`() = runBlocking<Unit> {
        val id = friendStarted()
        val owner = liveOwner()
        owner.watch(id)
        assertEquals(id, owner.state.value.linked)
        // The board's Menu comes on top: the board hears onScreenHide only.
        owner.unwatch(id, now = false)
        assertEquals(id, owner.state.value.linked, "the grace keeps it")
        // The Menu's onAppPause, from FriendViewModel: LightActivity pauses only the top screen.
        FriendViewModel(owner, FriendPage.MENU, id).onAppPause()
        assertNull(owner.state.value.linked, "closed at once, not 10 s later")
        assertEquals(0, relay.liveSockets(id))
        // The list's too, for a board just left.
        owner.watch(id)
        assertEquals(2, opens)
        owner.unwatch(id, now = false)
        FriendListViewModel(owner).onAppPause()
        assertNull(owner.state.value.linked)
    }

    @AfterTest
    fun cleanUp() {
        dir.deleteRecursively()
        friend.clean()
    }

    @Test
    fun `with an empty store, nothing is sent and no LightWork job is scheduled (W1)`() = runBlocking<Unit> {
        val owner = owner()
        owner.sync()
        assertNull(owner.syncNow(), "nothing to do")
        assertEquals(0, transport.calls)
        assertEquals(emptyList(), jobs.calls)
        assertEquals(0, owner.state.value.yourMove)
        assertFalse(owner.state.value.full)
    }

    @Test
    fun `with the Relay URL empty, Play a friend doesn't exist (W8)`() = runBlocking<Unit> {
        val filesDir = File(dir, "files").also { it.mkdirs() }
        assertNull(FriendOwner.of(filesDir, { error("no job may be scheduled") }, url = ""))
        assertFalse(File(dir, "no_backup").exists(), "no store was opened")
        assertIs<LightJobResult.Success>(FriendJobs.run(null, periodic = true))
        assertIs<LightJobResult.Success>(FriendJobs.run(null, periodic = false))
        assertTrue(UiCopy.PRIVACY in UiCopy.about(null, "", friends = false))
        assertFalse(UiCopy.about(null, "", friends = false).any { "Relay" in it })
        assertTrue(UiCopy.PRIVACY_FRIENDS in UiCopy.about(null, "", friends = true))
    }

    @Test
    fun `a Game waiting on the opponent keeps the hourly job, until none waits (W7)`() = runBlocking<Unit> {
        val owner = owner()
        var created: String? = null
        owner.create(Side.WHITE, 3) { created = (it as? com.yarosz.chess.correspondence.Delivery.Done)?.game?.gameId }
        val id = assertNotNull(created)
        assertEquals(listOf("periodic on"), jobs.calls, "the invite waits on the friend")
        val code = assertNotNull(owner.state.value.game(id)?.invite?.code)
        friend.c.redeemInvite(code)
        owner.syncNow()
        assertTrue(owner.state.value.game(id)?.yourMove == true)
        assertEquals(listOf("periodic on", "periodic off"), jobs.calls, "the user's Move waits on nobody")
        assertEquals(1, owner.state.value.yourMove, "the Menu's Your move: 1")

        owner.choose(id, assertNotNull(owner.state.value.game(id)?.log).game.position.moveFromUci("e2e4")!!)
        owner.send(id)
        assertEquals(listOf("periodic on", "periodic off", "periodic on"), jobs.calls)
        owner.resign(id)
        assertEquals(Stage.OVER, owner.state.value.game(id)?.stage)
        assertEquals("periodic off", jobs.calls.last())
        // The periodic job itself, finding nothing to wait for, cancels its own schedule.
        assertIs<LightJobResult.Success>(FriendJobs.run(owner, periodic = true))
        assertEquals("periodic off", jobs.calls.last())
    }

    @Test
    fun `a chosen Move is sent only on Send, and Undo takes it back (F11)`() = runBlocking<Unit> {
        val id = friendStarted()
        val owner = owner()
        val move = owner.state.value.game(id)!!.log!!.game.position.moveFromUci("d2d4")!!
        owner.choose(id, move)
        assertEquals(move, owner.state.value.chosen[id])
        assertTrue(relay.entries(id).isEmpty(), "nothing sent before Send")
        owner.undo(id)
        assertTrue(owner.state.value.chosen.isEmpty())
        owner.choose(id, move)
        owner.send(id)
        assertEquals(listOf("d2d4"), relay.entries(id).map { it.uci })
        assertTrue(owner.state.value.chosen.isEmpty())
        assertTrue(owner.state.value.sending.isEmpty())
        assertFalse(owner.state.value.game(id)!!.yourMove)
    }

    @Test
    fun `a Move that can't be sent schedules the one-off job, which retries until it goes (C8)`() = runBlocking<Unit> {
        val id = friendStarted()
        val owner = owner()
        transport.offline = true
        owner.choose(id, owner.state.value.game(id)!!.log!!.game.position.moveFromUci("e2e4")!!)
        owner.send(id)
        assertNotNull(owner.state.value.game(id)?.pending, "saved, not sent")
        assertTrue("soon" in jobs.calls)
        assertEquals("Saved · will send", FriendStrip.of(owner.state.value.game(id)!!, relay.now).status)
        assertIs<LightJobResult.Retry>(FriendJobs.run(owner, periodic = false))
        transport.offline = false
        assertIs<LightJobResult.Success>(FriendJobs.run(owner, periodic = false))
        assertNull(owner.state.value.game(id)?.pending)
        assertEquals(1, relay.entries(id).size)
        assertEquals(1, jobs.calls.count { it == "soon" }, "the job never enqueues itself")
    }

    @Test
    fun `a refusal shows its copy for a few seconds (W10)`() = runBlocking<Unit> {
        val id = friendStarted()
        val owner = owner()
        transport.offline = true
        owner.offerDraw(id)
        assertEquals(UiCopy.refusal(com.yarosz.chess.correspondence.Refusal.NOT_ALLOWED), owner.state.value.notices[id]?.text, "a draw is offered after one's own Move")
    }

    @Test
    fun `Your move counts only the user's Move and not a Stopped Game (W10)`() = runBlocking<Unit> {
        val id = friendStarted()
        val owner = owner()
        assertEquals(1, owner.state.value.yourMove)
        relay.delete(id)
        owner.syncNow()
        assertNotNull(owner.state.value.game(id)?.halt)
        assertEquals(0, owner.state.value.yourMove)
        assertEquals(UiCopy.GAME_DELETED, FriendStrip.of(owner.state.value.game(id)!!, relay.now).status)
    }

    @Test
    fun `a deleted Game's row leads to Remove game, which works on this phone alone, offline too (W13, V13, PV101)`() = runBlocking<Unit> {
        val id = friendStarted()
        val owner = owner()
        relay.delete(id)
        owner.syncNow()
        assertEquals(HaltReason.GONE, owner.state.value.game(id)?.halt?.reason)
        val row = FriendRows.of(owner.state.value.games, owner.state.value.seats, relay.now).single()
        assertEquals(id, row.gameId)
        assertTrue(row.menu, "the row opens the Game's Menu")

        // The Menu's Remove game: a first tap asks, the second removes (W6, Y8).
        val vm = FriendViewModel(owner, FriendPage.MENU, id)
        assertFalse(vm.confirm(FriendConfirm.REMOVE))
        assertEquals(FriendConfirm.REMOVE, vm.confirming)
        transport.offline = true
        transport.calls = 0
        var removed: Delivery? = null
        assertTrue(vm.confirm(FriendConfirm.REMOVE))
        owner.remove(id) { removed = it }
        assertIs<Delivery.Done>(removed)
        assertEquals(0, transport.calls, "nothing is asked of the Relay, which no longer has the Game")
        assertNull(owner.state.value.game(id), "deleted at once")
        assertTrue(FriendRows.of(owner.state.value.games, owner.state.value.seats, relay.now).isEmpty())
        assertEquals(0, owner.state.value.slotsUsed, "its place is free")
        assertFalse(owner.state.value.sending.contains(id))
        assertNull(Correspondence(RelayClient(transport), CorrespondenceStore(dir)) { relay.now }.game(id), "gone from the file too")
    }

    @Test
    fun `Moves and Rename open from a Correspondence Game's Menu, and a page over it drops a pending second tap (S3, N6)`() = runBlocking<Unit> {
        val id = friendStarted()
        val owner = owner()
        val menu = FriendViewModel(owner, FriendPage.MENU, id)
        // Moves and Rename are actions that open a screen of their own over the Menu, not pages of it.
        val game = assertNotNull(owner.state.value.game(id))
        val actions = FriendMenu.of(game, owner.state.value, menu.confirming, now = owner.serverNow()).mapNotNull { it.entry }
        assertTrue(FriendMenuEntry.MOVES in actions && FriendMenuEntry.RENAME in actions, "$actions")
        assertFalse(menu.confirm(FriendConfirm.RESIGN))
        menu.leaving()
        assertNull(menu.confirming, "Moves opening over the Menu drops \"Tap again to resign\"")
    }

    @Test
    fun `Join game reopens its editor on a refusal with the code kept, and leaves on back or a joined Game (LD5)`() = runBlocking<Unit> {
        val owner = owner()
        val vm = FriendViewModel(owner, FriendPage.ENTER_CODE, null)
        assertEquals(JoinStep.Editing(UiCopy.JOIN_GAME, ""), vm.join)
        vm.editorOpened()
        assertEquals(JoinStep.Open, vm.join)

        vm.answered(LightTextEditResult.Submitted("zzz"))
        assertEquals(JoinStep.Editing(UiCopy.refusal(Refusal.BAD_CODE), "zzz"), vm.join)

        vm.editorOpened()
        vm.answered(LightTextEditResult.Submitted("ABCD-EFGH"))
        assertEquals(JoinStep.Editing(UiCopy.refusal(Refusal.INVITE_NOT_FOUND), "ABCD-EFGH"), vm.join)

        val invite = assertNotNull((friend.c.createInvite(Side.BLACK) as Delivery.Done).game)
        vm.editorOpened()
        vm.answered(LightTextEditResult.Submitted(assertNotNull(invite.invite?.code)))
        val joined = assertIs<JoinStep.Done>(vm.join)
        assertNotNull(owner.state.value.game(assertNotNull(joined.exit?.open)))

        val other = FriendViewModel(owner, FriendPage.ENTER_CODE, null)
        other.editorOpened()
        other.answered(LightTextEditResult.Cancelled)
        assertEquals(JoinStep.Done(null), other.join)
    }

    @Test
    fun `a background job that is cancelled stays cancelled`() = runBlocking<Unit> {
        friendStarted()
        val owner = owner()
        transport.cancelled = true
        assertFailsWith<CancellationException> { FriendJobs.run(owner, periodic = false) }
        assertFailsWith<CancellationException> { FriendJobs.run(owner, periodic = true) }
    }

    @Test
    fun `Play online's notice shows until OK, once, across a restart`() {
        val owner = owner()
        assertFalse(owner.state.value.noticeShown)
        owner.noticeSeen()
        assertTrue(owner.state.value.noticeShown)
        assertTrue(owner().state.value.noticeShown, "a new process reads it from the file")
    }

    @Test
    fun `Find an opponent waits with the periodic job on, holds a slot, and a pairing opens the Game`() {
        val owner = owner()
        owner.findOpponent(3)
        val ticket = assertNotNull(owner.state.value.ticket)
        assertTrue(ticket.open)
        assertEquals(UiCopy.friendRow(UiCopy.FIND_OPPONENT, UiCopy.WAITING), findRow(ticket)?.text)
        assertTrue("periodic on" in jobs.calls, "the hourly job reads a waiting Ticket")
        val stranger = Phone(relay, 8, "stranger")
        val game = assertNotNull(runBlocking { (stranger.c.findOpponent(3) as com.yarosz.chess.correspondence.Delivery.Done).game })
        stranger.clean()
        owner.readTicket()
        assertNull(owner.state.value.ticket, "the Game row replaces the matched Ticket")
        assertEquals(game.seat.side.opponent, owner.state.value.game(game.gameId)?.seat?.side)
        assertNull(findRow(owner.state.value.ticket))
    }

    @Test
    fun `Find an opponent opens a paired Game only when the page showed its Ticket waiting`() {
        val owner = owner()
        owner.findOpponent(3)
        val page = FriendViewModel(owner, FriendPage.FIND, null)
        assertNull(page.paired(owner.state.value))
        val stranger = Phone(relay, 8, "stranger")
        val game = assertNotNull(runBlocking { (stranger.c.findOpponent(3) as Delivery.Done).game })
        stranger.clean()
        owner.readTicket()
        assertEquals(game.gameId, page.paired(owner.state.value), "the page that showed the Ticket waiting opens its Game")
        // Paired by the hourly job with no page open: a later Find an opponent opens nothing.
        owner.findOpponent(7)
        val second = Phone(relay, 9, "second")
        assertNotNull(runBlocking { (second.c.findOpponent(7) as Delivery.Done).game })
        second.clean()
        runBlocking { owner.syncNow() }
        assertNull(owner.state.value.ticket)
        assertNull(FriendViewModel(owner, FriendPage.FIND, null).paired(owner.state.value))
        // A cancelled Ticket opens nothing either.
        owner.findOpponent(1)
        val cancelled = FriendViewModel(owner, FriendPage.FIND, null)
        assertNull(cancelled.paired(owner.state.value))
        owner.cancelFind()
        assertNull(cancelled.paired(owner.state.value))
    }

    @Test
    fun `FIND OPPONENT paired at once opens the Game on the first tap`() {
        val owner = owner()
        val stranger = Phone(relay, 8, "stranger")
        assertNull(runBlocking { (stranger.c.findOpponent(3) as Delivery.Done).game }, "the stranger's Ticket waits")
        val page = FriendViewModel(owner, FriendPage.FIND, null)
        assertNull(page.paired(owner.state.value))
        page.days = 3
        page.find()
        assertNull(owner.state.value.ticket, "the Relay paired the Ticket in its answer")
        val game = assertNotNull(owner.state.value.games.singleOrNull())
        assertEquals(game.gameId, page.paired(owner.state.value), "the page that sent the Ticket opens its Game")
    }

    @Test
    fun `the Ticket is read every 15 seconds only on Find an opponent, on screen and awake, never after a pause`() {
        var now = 0L
        val owner = owner()
        val page = FriendViewModel(owner, FriendPage.FIND, null) { now }
        assertFalse(page.pollsTicket, "not on screen yet")
        page.shown()
        assertTrue(page.pollsTicket)
        now += PuzzleOwner.AWAKE_MS
        assertFalse(page.pollsTicket, "5 minutes without a touch: the screen may be off (contradiction 4)")
        page.touched()
        assertTrue(page.pollsTicket)
        page.onAppPause()
        assertFalse(page.pollsTicket, "the poll stops on pause; the hourly job reads the Ticket")
        page.shown()
        assertTrue(page.pollsTicket)
        assertFalse(FriendViewModel(owner, FriendPage.CODE, null) { now }.also { it.shown() }.pollsTicket, "only Find an opponent polls")
        transport.calls = 0
        owner.readTicket()
        assertEquals(0, transport.calls, "with no open Ticket, the read sends nothing and opens none")
    }

    @Test
    fun `a waiting Move and an unanswered request say why, as far as the phone can tell (PV41)`() = runBlocking<Unit> {
        val id = friendStarted()
        var online: Boolean? = true
        val owner = reachOwner { online }
        val page = FriendViewModel(owner, FriendPage.NEW, null)
        fun board() = owner.state.value.let { FriendStrip.of(it.game(id)!!, relay.now, reach = it.reach).status }
        fun row() = owner.state.value.let { s -> FriendRows.of(s.games, s.seats, relay.now, s.reach).single { it.gameId == id }.text }
        fun create(): String? = page.create().let { page.createError }

        // ChessFax answers 503 while the phone is online: it is named, and the Move is saved.
        transport.outage = RelayResponse(503, "Service Unavailable", null)
        owner.choose(id, owner.state.value.game(id)!!.log!!.game.position.moveFromUci("e2e4")!!)
        owner.send(id)
        assertNotNull(owner.state.value.game(id)?.pending, "saved, not sent")
        assertEquals(Reach.NOT_ANSWERING, owner.state.value.reach)
        assertEquals("Saved · will send", board(), "ChessFax's form doesn't fit the board's one title line")
        assertEquals("${owner.state.value.game(id)!!.label} · Saved · sends when ChessFax answers", row())
        assertEquals(listOf(FriendButton.RETRY), FriendStrip.of(owner.state.value.game(id)!!, relay.now, reach = owner.state.value.reach).buttons)
        assertEquals("ChessFax can't be reached", create())

        // A response arrived, so the phone is online whatever its network state says.
        online = false
        assertEquals("ChessFax can't be reached", create())
        // Cloudflare's own 429 page (its daily limit, 1027) is not the Relay's answer either.
        transport.outage = RelayResponse(429, "<html>error code: 1027</html>", null)
        assertEquals("ChessFax can't be reached", create())

        // No response, and no network.
        transport.outage = null
        transport.offline = true
        owner.retry(id)
        assertEquals(Reach.NO_NETWORK, owner.state.value.reach)
        assertEquals("Saved · sends when online", board())
        assertEquals("${owner.state.value.game(id)!!.label} · Saved · sends when online", row())
        assertEquals("No connection", create())

        // No response while the phone is online: a timeout, ChessFax not answering.
        online = true
        owner.retry(id)
        assertEquals(Reach.NOT_ANSWERING, owner.state.value.reach)
        assertEquals("ChessFax can't be reached", create())

        // No response, and the network state can't be read: no cause is named.
        online = null
        owner.retry(id)
        assertEquals(Reach.UNKNOWN, owner.state.value.reach)
        assertEquals("Saved · will send", board())
        assertEquals("${owner.state.value.game(id)!!.label} · Saved · will send", row())
        assertEquals("Couldn't reach ChessFax", create())

        // ChessFax answers again: the Move goes.
        transport.offline = false
        owner.retry(id)
        assertEquals(Reach.ANSWERED, owner.state.value.reach)
        assertNull(owner.state.value.game(id)?.pending)
        assertEquals(1, relay.entries(id).size)
    }

    @Test
    fun `the wheel goes to LightOS on every Play online page (PV80)`() = runBlocking<Unit> {
        val id = friendStarted()
        val owner = owner()
        owner.sync()
        for (page in FriendPage.entries) {
            for (key in WHEEL) assertFalse(FriendViewModel(owner, page, id).press(key), "$page leaves wheel key $key with LightOS")
        }
        for (key in WHEEL) assertFalse(FriendListViewModel(owner).press(key), "the list leaves wheel key $key with LightOS")
    }

    @Test
    fun `a waiting Move shows on the board, marked as not sent, and no second Move is taken (PV43)`() = runBlocking<Unit> {
        val id = friendStarted()
        val owner = reachOwner { true }
        val vm = FriendGameViewModel(owner, id)
        fun game() = owner.state.value.game(id)!!
        fun board() = vm.board(game(), owner.state.value)
        val start = game().log!!.game.position
        val e4 = start.moveFromUci("e2e4")!!
        assertEquals(LastMoveMark.PLAYED, board().mark)
        assertNull(board().lastMove)

        // Chosen, before Send: drawn as played and marked as not sent; Undo restores the Position.
        owner.choose(id, e4)
        assertEquals(start.play(e4).fen, board().position.fen)
        assertEquals(LastMoveMark.UNSENT, board().mark)
        assertNull(vm.input(game(), owner.state.value), "one Move at a time")
        owner.undo(id)
        assertEquals(start.fen, board().position.fen)
        assertEquals(LastMoveMark.PLAYED, board().mark)

        // ChessFax answers 503: the Move waits to send, and stays on the board.
        transport.outage = RelayResponse(503, "Service Unavailable", null)
        owner.choose(id, e4)
        owner.send(id)
        assertNotNull(game().pending)
        assertTrue(owner.state.value.chosen.isEmpty())
        assertEquals(start.play(e4).fen, board().position.fen)
        assertEquals(e4, board().lastMove)
        assertEquals(LastMoveMark.UNSENT, board().mark)
        assertEquals(1, board().ply)
        assertEquals("Saved · will send", FriendStrip.of(game(), relay.now, reach = owner.state.value.reach).status, "the title keeps PV41's words")
        assertNull(vm.input(game(), owner.state.value), "no second Move while one waits to send")
        // A Stopped Game sends nothing: its board is the Relay's Position.
        assertEquals(start.fen, FriendBoard.of(game().copy(halt = Halt(HaltReason.OUT_OF_SYNC)), null).position.fen)

        // ChessFax stores it: the same Position, with the normal last-move mark.
        transport.outage = null
        owner.retry(id)
        assertNull(game().pending)
        assertEquals(start.play(e4).fen, board().position.fen)
        assertEquals(e4, board().lastMove)
        assertEquals(LastMoveMark.PLAYED, board().mark)
        assertEquals(listOf("e2e4"), relay.entries(id).map { it.uci })
    }

    @Test
    fun `a waiting Move the Relay refuses leaves the board at the Relay's Position (PV43)`() = runBlocking<Unit> {
        val id = friendStarted()
        val owner = reachOwner { true }
        val vm = FriendGameViewModel(owner, id)
        fun game() = owner.state.value.game(id)!!
        val start = game().log!!.game.position
        transport.outage = RelayResponse(503, "Service Unavailable", null)
        owner.choose(id, start.moveFromUci("e2e4")!!)
        owner.send(id)
        assertEquals(LastMoveMark.UNSENT, vm.board(game(), owner.state.value).mark)
        // The Deadline passes while it waits: the Relay answers time_up, and the Move was never stored.
        relay.now += (Protocol.DEFAULT_DAYS_PER_MOVE + 1) * 86_400_000L
        transport.outage = null
        owner.retry(id)
        assertNull(game().pending)
        val board = vm.board(game(), owner.state.value)
        assertEquals(start.fen, board.position.fen)
        assertNull(board.lastMove)
        assertEquals(LastMoveMark.PLAYED, board.mark)
        assertEquals(emptyList(), relay.entries(id).filter { it.kind == "move" }, "the Move was never stored")
    }

    /** Resumes a coroutine on the thread that resumed it, at once: a collector on it sees every state a flow takes, none conflated. */
    private object Inline : CoroutineDispatcher() {
        override fun dispatch(context: CoroutineContext, block: Runnable) = block.run()
    }

    @Test
    fun `a sent Move stays on the board in every state from Send to stored, through a failed send (PV43)`() = runBlocking<Unit> {
        val id = friendStarted()
        val owner = reachOwner { true }
        val vm = FriendGameViewModel(owner, id)
        val start = owner.state.value.game(id)!!.log!!.game.position
        val e4 = start.moveFromUci("e2e4")!!
        val after = start.play(e4).fen

        // Every state the owner publishes, with the board the screen draws from it.
        val seen = mutableListOf<Pair<FriendState, FriendBoard>>()
        val watcher = CoroutineScope(Inline).launch(start = CoroutineStart.UNDISPATCHED) {
            owner.state.collect { s -> seen += s to vm.board(s.game(id)!!, s) }
        }
        try {
            owner.choose(id, e4)
            val fromChosen = seen.size - 1
            assertEquals(after, seen[fromChosen].second.position.fen)

            // No connection: the Move becomes the Pending Entry.
            transport.offline = true
            owner.send(id)
            assertNotNull(owner.state.value.game(id)!!.pending, "saved to send later")
            // ChessFax answers 503: still waiting.
            transport.offline = false
            transport.outage = RelayResponse(503, "Service Unavailable", null)
            owner.retry(id)
            assertNotNull(owner.state.value.game(id)!!.pending)
            assertEquals("Saved · will send", FriendStrip.of(owner.state.value.game(id)!!, relay.now, reach = owner.state.value.reach).status)
            // ChessFax answers: the Relay stores it.
            transport.outage = null
            owner.retry(id)
            assertNull(owner.state.value.game(id)!!.pending)
            assertEquals(listOf("e2e4"), relay.entries(id).map { it.uci })

            val states = seen.drop(fromChosen)
            for ((i, pair) in states.withIndex()) {
                val (s, board) = pair
                assertEquals(after, board.position.fen, "state $i of ${states.size}: sending=${s.sending}, chosen=${s.chosen}, pending=${s.game(id)?.pending?.uci}")
                assertEquals(e4, board.lastMove, "state $i")
                val stored = s.game(id)!!.log!!.game.ply == 1
                assertEquals(if (stored) LastMoveMark.PLAYED else LastMoveMark.UNSENT, board.mark, "state $i")
            }
            // The run went through each state the test is about.
            assertTrue(states.any { (s, _) -> id in s.sending && id in s.chosen }, "Sending, with the chosen Move")
            assertTrue(states.any { (s, _) -> id !in s.sending && s.game(id)!!.pending != null }, "Saved · will send")
            assertTrue(states.any { (s, _) -> id in s.sending && s.game(id)!!.pending != null }, "Retry, sending the Pending Entry")
            assertTrue(states.last().first.game(id)!!.log!!.game.ply == 1, "stored")
        } finally {
            watcher.cancel()
        }
    }

    /** An invite page on screen, its code made by [FriendViewModel.create], as New game makes it. */
    private fun invitePage(owner: FriendOwner, clock: () -> Long = { 0L }): FriendViewModel {
        val page = FriendViewModel(owner, FriendPage.NEW, null, clock)
        page.shown()
        page.create()
        assertEquals(FriendPage.INVITE, page.page)
        return page
    }

    private fun friendJoins(owner: FriendOwner, page: FriendViewModel) {
        val code = assertNotNull(owner.state.value.game(assertNotNull(page.gameId))?.invite?.code)
        assertIs<Delivery.Done>(runBlocking { friend.c.redeemInvite(code) })
    }

    @Test
    fun `a friend who joins while the invite page shows opens the board at its next read (PV104)`() {
        val owner = owner()
        val page = invitePage(owner)
        page.pollOnce()
        assertNull(page.joined(owner.state.value), "nobody has joined")
        friendJoins(owner, page)
        page.pollOnce()
        assertEquals(page.gameId, page.joined(owner.state.value))
        transport.calls = 0
        page.pollOnce()
        assertEquals(0, transport.calls, "joined: nothing left to read")
    }

    @Test
    fun `a friend who joins after the player left the invite page opens nothing (PV104)`() {
        val owner = owner()
        val page = invitePage(owner)
        page.hidden()
        friendJoins(owner, page)
        transport.calls = 0
        page.pollOnce()
        assertEquals(0, transport.calls, "a page that is gone reads nothing")
        runBlocking { owner.syncNow() }
        assertEquals(Stage.ACTIVE, owner.state.value.game(page.gameId!!)?.stage, "the list has the Game")
        assertNull(page.joined(owner.state.value))
    }

    @Test
    fun `the invite is read only while its page is on screen and awake, never while its cancel waits (PV104)`() {
        var now = 0L
        val owner = owner()
        val page = FriendViewModel(owner, FriendPage.NEW, null) { now }
        page.shown()
        now += PuzzleOwner.AWAKE_MS
        page.create()
        fun reads(): Int {
            transport.calls = 0
            page.pollOnce()
            return transport.calls
        }
        assertEquals(1, reads(), "CREATE CODE is a touch")
        now += PuzzleOwner.AWAKE_MS
        assertEquals(0, reads(), "5 minutes without a touch: the screen may be off (contradiction 4)")
        page.touched()
        assertEquals(1, reads())
        page.onAppPause()
        assertEquals(0, reads(), "nor after a pause")
        page.shown()
        assertEquals(1, reads())
        transport.offline = true
        owner.cancelInvite(page.gameId!!)
        transport.offline = false
        assertEquals(0, reads(), "the sync sends the cancel; the page doesn't read past it")
    }

    @Test
    fun `on a stalled network the invite page's reads don't queue ahead of the player's Cancel (PV104)`() {
        val owner = owner()
        val page = invitePage(owner)
        val stall = CompletableDeferred<Unit>()
        transport.stall = stall
        transport.calls = 0
        repeat(3) { page.pollOnce() }
        owner.cancelInvite(page.gameId!!)
        transport.stall = null
        stall.complete(Unit)
        assertEquals(2, transport.calls, "one read, then the cancel")
        assertNull(owner.state.value.game(page.gameId!!))
    }

    @Test
    fun `the invite page's reads leave the send job alone while something else waits to send (PV104)`() {
        val owner = owner()
        val page = invitePage(owner)
        transport.offline = true
        owner.findOpponent(3)
        assertTrue("soon" in jobs.calls)
        jobs.calls.clear()
        page.pollOnce()
        assertFalse("soon" in jobs.calls, "enqueueing it again would replace a running one")
    }

    @Test
    fun `a Ticket sent with no answer shows No connection until a read the Relay answers`() {
        val owner = owner()
        val page = FriendViewModel(owner, FriendPage.FIND, null)
        page.shown()
        transport.offline = true
        page.find()
        assertEquals(UiCopy.refusal(Refusal.OFFLINE), page.findError)
        assertTrue(owner.state.value.ticket!!.unsent)
        transport.offline = false
        page.pollOnce()
        assertNull(page.findError)
        assertFalse(owner.state.value.ticket!!.unsent, "the read sent the Ticket again")
    }

    @Test
    fun `the process owner's transport tells a Relay that can't be reached, and past the Deadline it says so, never a loss`() {
        val days = 1
        val invite = assertNotNull(runBlocking { (friend.c.createInvite(Side.BLACK, days) as Delivery.Done).game })
        val root = Files.createTempDirectory("friend-reach").toFile()
        val files = File(root, "files").apply { mkdirs() }
        try {
            val store = CorrespondenceStore(CorrespondenceStore.noBackupDir(files))
            runBlocking { Correspondence(RelayClient(transport), store) { relay.now }.redeemInvite(assertNotNull(invite.invite?.code)) }
            // Nothing listens on the discard port: every request fails as no connection would.
            val owner = assertNotNull(FriendOwner.of(files, { jobs }, url = "http://127.0.0.1:9"))
            val game = owner.state.value.games.single()
            assertTrue(owner.serverNow() > assertNotNull(game.deadline), "the fake Relay's start is long before this clock")
            runBlocking { owner.syncNow() }
            val state = owner.state.value
            assertEquals(Reach.UNKNOWN, state.reach, "no response, and no network state to read")
            val after = state.game(game.gameId)!!
            assertEquals(Stage.ACTIVE, after.stage)
            assertNull(after.log?.game?.result)
            assertEquals("Couldn't reach ChessFax", FriendStrip.of(after, owner.serverNow(), reach = state.reach).status)
        } finally {
            root.deleteRecursively()
        }
    }

    /** A Game the friend created as Black and this owner's phone took as White, through the same store. */
    private suspend fun friendStarted(): String {
        val invite = assertNotNull((friend.c.createInvite(Side.BLACK, Protocol.DEFAULT_DAYS_PER_MOVE) as com.yarosz.chess.correspondence.Delivery.Done).game)
        val here = Correspondence(RelayClient(transport), CorrespondenceStore(dir)) { relay.now }
        here.redeemInvite(assertNotNull(invite.invite?.code))
        friend.c.syncAll()
        transport.calls = 0
        return invite.gameId
    }
}
