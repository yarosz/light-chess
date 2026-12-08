package com.yarosz.chess.correspondence

import com.yarosz.chess.FriendOwner
import com.yarosz.chess.FriendStrip
import com.yarosz.chess.SyncJobs
import com.yarosz.chess.UiCopy
import com.yarosz.chess.relay.FakeRelay
import com.yarosz.chess.relay.Protocol
import com.yarosz.chess.relay.RelayRequest
import com.yarosz.chess.relay.RelayResponse
import com.yarosz.chess.relay.RelayTransport
import com.yarosz.chess.rules.Result
import com.yarosz.chess.rules.Side
import com.yarosz.chess.rules.WinReason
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
 * Protocol v3.1's Referee (protocol/protocol.md "v3.1", PV67): an entry the Relay's rules refuse gets
 * `422` `illegal_move`, `wrong_result` or `wrong_hash`. The phone rolls it back at once, with no read
 * and no resend, and says so; a refused `timeResult` is dropped for good.
 */
class RefereeTest {

    private val relay = FakeRelay()

    /** A Referee in front of the fake Relay: it refuses the appends [refuse] names, with its code, and records every request. */
    private class Referee {
        var refuse: (RelayRequest) -> String? = { null }
        val requests = mutableListOf<RelayRequest>()

        fun wrap(inner: RelayTransport) = RelayTransport { request ->
            requests += request
            val code = if (request.method == "POST" && request.path == "/v3/events") refuse(request) else null
            if (code != null) RelayResponse(422, """{"error":{"code":"$code","message":"refused","result":null,"hash":"0000"}}""")
            else inner.exchange(request)
        }

        fun appends(kind: String) = requests.count { it.path == "/v3/events" && it.body.orEmpty().contains("\"kind\":\"$kind\"") }

        val reads: Int get() = requests.count { it.path == "/v3/sync" }
    }

    private val referee = Referee()
    private val a = Phone(relay, 1, "a", wrap = referee::wrap)
    private val b = Phone(relay, 2, "b")

    @AfterTest
    fun cleanUp() {
        a.clean()
        b.clean()
    }

    private suspend fun started(days: Int = Protocol.DEFAULT_DAYS_PER_MOVE): String {
        val invite = assertNotNull(done(a.c.createInvite(Side.WHITE, days)))
        done(b.c.redeemInvite(assertNotNull(invite.invite?.code)))
        a.c.syncAll()
        referee.requests.clear()
        return invite.gameId
    }

    private fun refusing(code: String, kind: String) {
        referee.refuse = { if (it.body.orEmpty().contains("\"kind\":\"$kind\"")) code else null }
    }

    @Test
    fun `a refused Move rolls back at once, with one append and no read, and the user plays another`() = runBlocking<Unit> {
        for (code in listOf("illegal_move", "wrong_result", "wrong_hash")) {
            val id = started()
            refusing(code, "move")
            val game = assertNotNull(refused(a.c.play(id, a.move(id, "e2e4")), Refusal.REFEREE))
            assertEquals(1, referee.appends("move"), code)
            assertEquals(0, referee.reads, "$code: rolled back without a read")
            assertNull(game.pending, code)
            assertNull(game.halt, code)
            assertEquals("e2e4", game.refused?.uci, code)
            assertTrue(relay.entries(id).isEmpty(), code)
            assertTrue(FriendStrip.of(game, relay.now).status.startsWith("Your move"), code)

            a.c.syncAll()
            assertEquals(1, referee.appends("move"), "$code: never sent again")

            referee.refuse = { null }
            val played = assertNotNull(done(a.c.play(id, a.move(id, "d2d4"))))
            assertNull(played.refused, code)
            assertEquals(listOf("d2d4"), relay.entries(id).map { it.uci })
        }
    }

    @Test
    fun `a held draw offer goes with its refused Move`() = runBlocking<Unit> {
        val id = started()
        refusing("illegal_move", "move")
        val game = assertNotNull(refused(a.c.play(id, a.move(id, "e2e4"), offerDraw = true), Refusal.REFEREE))
        assertFalse(game.drawOfferHeld)
        referee.refuse = { null }
        done(a.c.play(id, a.move(id, "d2d4")))
        b.c.syncAll()
        done(b.c.play(id, b.move(id, "d7d5")))
        a.c.syncAll()
        assertEquals(listOf("move", "move"), relay.entries(id).map { it.kind }, "no draw offer rode the next Move")
        assertNull(a.log(id).game.openDrawOffer)
    }

    @Test
    fun `a held draw offer goes with a Move rolled back after a read too (C8)`() = runBlocking<Unit> {
        val id = started()
        refusing("a_code_from_a_later_version", "move")
        val game = assertNotNull(refused(a.c.play(id, a.move(id, "e2e4"), offerDraw = true), Refusal.ROLLED_BACK))
        assertFalse(game.drawOfferHeld)
    }

    @Test
    fun `a refused timeResult is dropped and never drafted again, and the rematch goes`() = runBlocking<Unit> {
        val id = started(days = 1)
        done(a.c.play(id, a.move(id, "e2e4")))
        relay.now += Protocol.DAY_MS + 1
        refusing("wrong_result", "timeResult")
        a.c.syncAll()
        assertEquals(1, referee.appends("timeResult"))
        val game = a.game(id)
        assertNull(game.pending)
        assertNull(game.refused, "the user never made it")
        assertEquals(Stage.OVER, game.stage)
        assertNull(game.halt)
        assertEquals(Result.Win(Side.WHITE, WinReason.TIME), a.log(id).game.result)

        a.restart()
        a.c.syncAll()
        a.c.sync(id)
        assertEquals(1, referee.appends("timeResult"), "not drafted again, a restart included")
        assertNull(a.game(id).pending)

        done(a.c.offerRematch(id))
        assertEquals(listOf("move", "rematchOffer"), relay.entries(id).map { it.kind })
    }

    @Test
    fun `the board says ChessFax refused the Move, whether the user sent it or a sync did`() = runBlocking<Unit> {
        val id = started()
        val owner = FriendOwner(a.c, NoJobs, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), Dispatchers.Unconfined)
        refusing("illegal_move", "move")
        owner.choose(id, a.move(id, "e2e4"))
        owner.send(id)
        assertEquals(UiCopy.MOVE_REFUSED, owner.state.value.notices[id]?.text)
        assertNull(owner.state.value.game(id)?.pending)

        // Sent again later by a sync (the first try got no answer): the same notice.
        val other = started()
        referee.refuse = { throw java.io.IOException("offline") }
        owner.choose(other, a.move(other, "d2d4"))
        owner.send(other)
        assertNotNull(owner.state.value.game(other)?.pending)
        refusing("wrong_hash", "move")
        owner.syncNow()
        assertEquals(UiCopy.MOVE_REFUSED, owner.state.value.notices[other]?.text)
        assertNull(owner.state.value.game(other)?.pending)
        assertEquals("ChessFax refused it", UiCopy.refusal(Refusal.REFEREE))
    }

    private object NoJobs : SyncJobs {
        override fun periodic(every: Duration?) {}

        override fun soon() {}
    }
}
