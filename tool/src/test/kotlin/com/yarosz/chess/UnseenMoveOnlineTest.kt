package com.yarosz.chess

import com.yarosz.chess.board.UnseenMove
import com.yarosz.chess.correspondence.Correspondence
import com.yarosz.chess.correspondence.CorrespondenceData
import com.yarosz.chess.correspondence.CorrespondenceStore
import com.yarosz.chess.correspondence.Delivery
import com.yarosz.chess.correspondence.ExchangeAsk
import com.yarosz.chess.correspondence.Phone
import com.yarosz.chess.correspondence.Stage
import com.yarosz.chess.relay.FakeRelay
import com.yarosz.chess.relay.RelayClient
import com.yarosz.chess.relay.RelayTransport
import com.yarosz.chess.rules.Side
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain

/** PV103 on Play online: the opponent's Move this phone hasn't drawn moving replays, once per Move. */
class UnseenMoveOnlineTest {
    private val relay = FakeRelay()
    private val dir: File = Files.createTempDirectory("unseen-move-online").toFile()
    private val friend = Phone(relay, 7, "friend")
    private val other = Phone(relay, 8, "other")

    private val jobs = object : SyncJobs {
        override fun periodic(every: kotlin.time.Duration?) {}
        override fun soon() {}
    }

    private val notifier = object : Notifier {
        override fun granted() = true
        override fun post(lines: NotificationText) {}
        override fun cancel() {}
    }

    /** The board's wake timer runs on the main dispatcher, which a JVM test doesn't have. */
    @BeforeTest
    fun main() = Dispatchers.setMain(Dispatchers.Unconfined)

    @AfterTest
    fun clean() {
        Dispatchers.resetMain()
        dir.deleteRecursively()
        friend.clean()
        other.clean()
    }

    /** This phone's Games; each request to the Relay waits for [gate] when there is one. */
    private fun correspondence(gate: java.util.concurrent.Semaphore? = null): Correspondence {
        val transport = RelayTransport { request ->
            gate?.let { it.acquire(); it.release() }
            relay.exchange(request)
        }
        return Correspondence(RelayClient(transport), CorrespondenceStore(dir)) { relay.now }
    }

    /** This phone's owner as the process makes it, reading [dir]: a second call is a relaunch. */
    private fun owner(correspondence: Correspondence = correspondence()): FriendOwner {
        return FriendOwner(
            correspondence, jobs, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), Dispatchers.Unconfined,
            clock = { relay.now }, liveTickMs = null, notifier = notifier, notificationStore = NotificationStore(dir),
        )
    }

    /** A Game with [phone] playing Black: this phone is White. */
    private fun joined(owner: FriendOwner, phone: Phone = friend): String = runBlocking {
        val invite = assertNotNull((phone.c.createInvite(Side.BLACK, 3) as Delivery.Done).game)
        var id: String? = null
        owner.redeem(assertNotNull(invite.invite?.code)) { id = (it as? Delivery.Done)?.game?.gameId }
        phone.c.syncAll()
        assertNotNull(id)
    }

    private fun FriendOwner.ply(id: String) = assertNotNull(state.value.game(id)?.log?.game?.ply)

    /** This phone plays [uci] and the Relay stores it. */
    private fun FriendOwner.plays(id: String, uci: String) {
        val position = assertNotNull(state.value.game(id)?.log?.game?.position)
        choose(id, assertNotNull(position.moveFromUci(uci)))
        send(id)
        runBlocking { syncNow() }
    }

    /** [phone] plays [uci]; this phone hasn't synced yet. */
    private fun theyPlay(id: String, uci: String, phone: Phone = friend) = runBlocking {
        phone.c.syncAll()
        val position = assertNotNull(phone.game(id).log?.game?.position)
        phone.c.play(id, assertNotNull(position.moveFromUci(uci)))
    }

    @Test
    fun `an opponent's Move the board never drew replays once, the Position before it then the Move`() {
        val owner = owner()
        val id = joined(owner)
        owner.plays(id, "e2e4")
        val vm = FriendGameViewModel(owner, id)
        vm.arrived()
        assertNull(vm.unseenMove, "this phone's own Move never replays")

        theyPlay(id, "e7e5")
        runBlocking { owner.syncNow() }
        val game = assertNotNull(owner.state.value.game(id))
        vm.arrived()
        val unseenMove = assertNotNull(vm.unseenMove)
        assertEquals(2, unseenMove.ply)
        assertEquals("e7e5", unseenMove.move.uci)
        assertTrue(unseenMove.holding)
        val held = vm.board(game, owner.state.value)
        assertEquals(1, held.ply, "the hold draws the Position before the Move")
        assertEquals("e2e4", held.lastMove?.uci, "with the Move before it marked")
        assertNull(unseenMove.motion, "nothing slides while it holds")

        vm.slide()
        val sliding = assertNotNull(vm.unseenMove)
        assertEquals(2, vm.board(game, owner.state.value).ply, "the slide lands on the latest Position")
        assertEquals("e7e5", sliding.motion?.move?.uci)
        vm.land()
        assertNull(vm.unseenMove)

        vm.arrived()
        assertNull(vm.unseenMove, "the same Move never replays twice")
        assertNull(FriendGameViewModel(owner(), id).also { it.arrived() }.unseenMove, "nor after a relaunch")
        assertEquals(2, CorrespondenceStore(dir).load()?.animatedPly?.get(id), "the file keeps the Ply drawn")
    }

    @Test
    fun `a Move that arrives while the board is watched slides at once, with no hold`() {
        val owner = owner()
        val id = joined(owner)
        owner.plays(id, "d2d4")
        val vm = FriendGameViewModel(owner, id)
        vm.arrived()
        theyPlay(id, "d7d5")
        runBlocking { owner.syncNow() }
        vm.moved()
        val unseenMove = assertNotNull(vm.unseenMove)
        assertFalse(unseenMove.holding)
        assertEquals("d7d5", unseenMove.motion?.move?.uci)
        assertEquals(owner.ply(id), vm.board(owner.state.value.game(id)!!, owner.state.value).ply)
    }

    @Test
    fun `a Game the opponent's Move ended replays that Move, the Position before it held`() {
        val owner = owner()
        val id = joined(owner)
        // Fool's mate with this phone as White: Black mates on Ply 4.
        owner.plays(id, "f2f3")
        theyPlay(id, "e7e5")
        runBlocking { owner.syncNow() }
        owner.plays(id, "g2g4")
        val vm = FriendGameViewModel(owner, id)
        vm.arrived()
        theyPlay(id, "d8h4")
        runBlocking { owner.syncNow() }
        val game = assertNotNull(owner.state.value.game(id))
        assertEquals(Stage.OVER, game.stage, "checkmate")
        vm.arrived()
        val unseenMove = assertNotNull(vm.unseenMove, "the mating Move replays")
        assertEquals("d8h4", unseenMove.move.uci)
        assertEquals(3, vm.board(game, owner.state.value).ply)
    }

    @Test
    fun `a first Move that arrives on a board opened before the Game had a log slides in`() {
        val owner = owner()
        var created: com.yarosz.chess.correspondence.CorrespondenceGame? = null
        owner.create(Side.BLACK, 3) { created = (it as? Delivery.Done)?.game }
        val game = assertNotNull(created)
        val vm = FriendGameViewModel(owner, game.gameId)
        vm.arrived()
        assertNull(owner.state.value.game(game.gameId)?.log, "the invite is waiting: no log yet")
        runBlocking { assertTrue(friend.c.redeemInvite(assertNotNull(game.invite?.code)) is Delivery.Done) }
        theyPlay(game.gameId, "e2e4")
        runBlocking { owner.syncNow() }
        vm.moved()
        val sliding = assertNotNull(vm.unseenMove, "White's first Move slides in on the watched board")
        assertFalse(sliding.holding)
        assertEquals("e2e4", sliding.motion?.move?.uci)
    }

    @Test
    fun `a hold the board loses to a pause or another screen doesn't count as seen`() {
        val owner = owner()
        val id = joined(owner)
        owner.plays(id, "e2e4")
        FriendGameViewModel(owner, id).arrived()
        theyPlay(id, "e7e5")
        runBlocking { owner.syncNow() }
        val vm = FriendGameViewModel(owner, id)
        vm.arrived()
        assertTrue(assertNotNull(vm.unseenMove).holding)
        vm.onAppPause()
        assertEquals(1, CorrespondenceStore(dir).load()?.animatedPly?.get(id), "the Move was never shown")
        vm.arrived()
        assertEquals("e7e5", vm.unseenMove?.move?.uci, "so it plays when the board shows again")
    }

    @Test
    fun `a board that shows before its Game is published still plays the Moves that arrive after`() {
        val correspondence = correspondence()
        val owner = owner(correspondence)
        val created = assertNotNull(runBlocking { correspondence.createInvite(Side.BLACK, 3) as Delivery.Done }.game)
        val vm = FriendGameViewModel(owner, created.gameId)
        assertNull(owner.state.value.game(created.gameId), "the owner hasn't published the Game yet")
        vm.arrived()
        runBlocking { owner.syncNow() }
        vm.moved()
        runBlocking { assertTrue(friend.c.redeemInvite(assertNotNull(created.invite?.code)) is Delivery.Done) }
        theyPlay(created.gameId, "e2e4")
        runBlocking { owner.syncNow() }
        vm.moved()
        assertEquals("e2e4", vm.unseenMove?.motion?.move?.uci, "the watched board slides it in")
    }

    @Test
    fun `a Move that landed doesn't play again on a reopen while a slow sync holds the file`() {
        val gate = java.util.concurrent.Semaphore(1)
        val correspondence = correspondence(gate)
        val owner = owner(correspondence)
        val id = joined(owner)
        owner.plays(id, "e2e4")
        FriendGameViewModel(owner, id).arrived()
        theyPlay(id, "e7e5")
        runBlocking { owner.syncNow() }
        val vm = FriendGameViewModel(owner, id)
        vm.arrived()
        assertNotNull(vm.unseenMove)
        gate.acquire()
        val sync = kotlin.concurrent.thread { runBlocking { owner.syncNow() } }
        waitUntil { gate.queueLength > 0 }
        vm.land()
        val reopened = FriendGameViewModel(owner, id)
        reopened.arrived()
        gate.release()
        sync.join(5_000)
        assertNull(reopened.unseenMove, "the Move landed: a reopen during the sync doesn't play it again")
    }

    private fun waitUntil(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (!condition()) {
            check(System.currentTimeMillis() < deadline) { "timed out" }
            Thread.sleep(5)
        }
    }

    @Test
    fun `a Move that arrives during Review counts as seen at once, even if the board is left in Review`() {
        val owner = owner()
        val id = joined(owner)
        owner.plays(id, "e2e4")
        val vm = FriendGameViewModel(owner, id)
        vm.arrived()
        assertTrue(vm.press(317), "the wheel enters Review")
        theyPlay(id, "e7e5")
        runBlocking { owner.syncNow() }
        vm.moved()
        vm.onAppPause()
        assertNull(FriendGameViewModel(owner, id).also { it.arrived() }.unseenMove, "it never plays later")
    }

    @Test
    fun `two Games keep their own Ply drawn`() {
        val owner = owner()
        val a = joined(owner, friend)
        val b = joined(owner, other)
        owner.plays(a, "e2e4")
        owner.plays(b, "d2d4")
        val boardA = FriendGameViewModel(owner, a).also { it.arrived() }
        val boardB = FriendGameViewModel(owner, b).also { it.arrived() }
        theyPlay(a, "e7e5", friend)
        theyPlay(b, "d7d5", other)
        runBlocking { owner.syncNow() }

        boardA.arrived()
        assertEquals("e7e5", boardA.unseenMove?.move?.uci)
        boardA.land()
        boardB.arrived()
        assertEquals("d7d5", boardB.unseenMove?.move?.uci, "replaying A drew nothing of B")
        boardB.land()
        assertEquals(mapOf(a to 2, b to 2), CorrespondenceStore(dir).load()?.animatedPly)
    }

    @Test
    fun `after the update, a Game this build never drew replays only while its Move is Unseen News`() {
        val owner = owner()
        val seen = joined(owner, friend)
        val unseen = joined(owner, other)
        owner.plays(seen, "e2e4")
        owner.plays(unseen, "d2d4")
        theyPlay(seen, "e7e5", friend)
        theyPlay(unseen, "d7d5", other)
        runBlocking { owner.syncNow(fromJob = true) }
        // The Play online list was looked at for the first Game only: its news is gone, the other's stays.
        owner.attend(this, true, seen)
        owner.attend(this, false)
        assertFalse(owner.unseen(seen))
        assertTrue(owner.unseen(unseen))
        assertNull(CorrespondenceStore(dir).load()?.animatedPly?.get(unseen), "no Ply drawn yet: as after the update")

        assertNull(FriendGameViewModel(owner, seen).also { it.arrived() }.unseenMove, "its Move was seen on the build before")
        assertEquals(2, CorrespondenceStore(dir).load()?.animatedPly?.get(seen), "and now counts as drawn")
        assertEquals("d7d5", FriendGameViewModel(owner, unseen).also { it.arrived() }.unseenMove?.move?.uci)
    }

    @Test
    fun `after the update, Unseen News that isn't the opponent's Move itself doesn't replay it`() {
        val owner = owner()
        val id = joined(owner)
        owner.plays(id, "e2e4")
        theyPlay(id, "e7e5")
        runBlocking { owner.syncNow(fromJob = true) }
        // The Move was seen on the build before: its board cleared the asterisk.
        owner.attend(this, true, id)
        owner.attend(this, false)
        assertFalse(owner.unseen(id))
        runBlocking {
            friend.c.syncAll()
            friend.c.offerDraw(id)
            owner.syncNow(fromJob = true)
        }
        assertTrue(owner.unseen(id), "the draw offer is Unseen News")
        assertNull(CorrespondenceStore(dir).load()?.animatedPly?.get(id), "no Ply drawn yet: as after the update")
        assertNull(FriendGameViewModel(owner, id).also { it.arrived() }.unseenMove, "the Move may have been seen on the build before")
    }

    @Test
    fun `the Ply drawn leaves the file with its Game, and a file from before reads as none drawn`() {
        val owner = owner()
        val id = joined(owner)
        owner.plays(id, "e2e4")
        theyPlay(id, "e7e5")
        runBlocking { owner.syncNow() }
        FriendGameViewModel(owner, id).also { it.arrived() }.land()
        val store = CorrespondenceStore(dir)
        val saved = assertNotNull(store.load())
        store.save(saved.copy(animatedPly = saved.animatedPly + ("gone" to 5)))
        val again = owner()
        theyPlayNothing(again, id)
        assertEquals(mapOf(id to 2), CorrespondenceStore(dir).load()?.animatedPly, "a Game no longer held keeps no Ply")

        val before = saved.encode().replace(Regex(""","animatedPly":\{[^}]*}"""), "")
        assertFalse("animatedPly" in before)
        assertEquals(emptyMap(), assertNotNull(CorrespondenceData.decode(before)).animatedPly)
    }

    /** Any save through [owner] that leaves [id]'s Moves alone. */
    private fun theyPlayNothing(owner: FriendOwner, id: String) = owner.exchangeAsked(id, ExchangeAsk.ON_LEAVING)
}

/** The board's clock, as UnseenMoveClock calls it for the Unseen Move playing now. */
private fun FriendGameViewModel.slide() = unseenMove?.let { slide(it.id) }

private fun FriendGameViewModel.land() = unseenMove?.let { land(it.id) }
