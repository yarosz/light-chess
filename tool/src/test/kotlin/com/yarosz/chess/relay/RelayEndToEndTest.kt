package com.yarosz.chess.relay

import com.yarosz.chess.correspondence.Correspondence
import com.yarosz.chess.correspondence.CorrespondenceStore
import com.yarosz.chess.correspondence.Delivery
import com.yarosz.chess.correspondence.LiveOwner
import com.yarosz.chess.correspondence.Origin
import com.yarosz.chess.correspondence.PlayAgain
import com.yarosz.chess.correspondence.Stage
import com.yarosz.chess.rules.DrawReason
import com.yarosz.chess.rules.Result
import com.yarosz.chess.rules.Side
import com.yarosz.chess.rules.WinReason
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue

/**
 * The Kotlin client against the real Worker, run locally (chessfax/relay README.md, "End-to-end test"):
 * two phones' sync engines over [OkHttpTransport] play through `wrangler dev --local`. Skipped
 * unless `-Drelay.e2e=http://127.0.0.1:8787` names the running Worker; it never runs in CI. It plays
 * real Games, so it refuses any URL but a local Worker or staging, never production, whose Public Log
 * is permanent ([TestRelay], decision log PV58).
 */
class RelayEndToEndTest {

    private val url: String? = System.getProperty("relay.e2e")?.takeIf { it.isNotBlank() }?.let { TestRelay.require(it, "relay.e2e") }

    /** A phone on this Chess, or on [olderChess] (an Opponent who hasn't updated). */
    private fun phone(olderChess: Major? = null, faxNumbers: Boolean = false): Correspondence {
        val dir = Files.createTempDirectory("relay-e2e").toFile().also { it.deleteOnExit() }
        val transport = OkHttpTransport(url!!).let { t -> olderChess?.let { OlderChess(it, t) } ?: t }
        return Correspondence(RelayClient(transport), CorrespondenceStore(dir), faxNumbers = { faxNumbers })
    }

    private fun done(delivery: Delivery) = assertIs<Delivery.Done>(delivery, "$delivery").game

    /** Waits up to 10 s of real time for [condition]. */
    private suspend fun waitFor(what: String, condition: () -> Boolean) {
        repeat(100) {
            if (condition()) return
            delay(100)
        }
        throw AssertionError("timed out: $what")
    }

    @Test
    fun `two phones play through the local Worker`() = runBlocking<Unit> {
        assumeTrue("set -Drelay.e2e=<local Worker URL> to run", url != null)
        val client = RelayClient(OkHttpTransport(url!!))
        val health = assertIs<RelayReply.Ok<Health>>(client.health()).value
        assertTrue(listOf(1, 2, 3).all { it in health.majors }, "the Relay serves the majors this test plays: ${health.majors}")

        val a = phone()
        val b = phone()
        val invite = assertNotNull(done(a.createInvite(Side.WHITE, 1)))
        val id = invite.gameId
        val joined = assertNotNull(done(b.redeemInvite(invite.invite!!.code!!.lowercase())))
        assertEquals(Side.BLACK, joined.seat.side)
        a.syncAll()
        assertEquals(Stage.ACTIVE, a.game(id)!!.stage)

        suspend fun play(phone: Correspondence, uci: String) {
            phone.syncAll()
            val position = phone.game(id)!!.log!!.game.position
            done(phone.play(id, checkNotNull(position.moveFromUci(uci))))
        }
        play(a, "e2e4")
        play(b, "e7e5")
        done(b.offerDraw(id))
        a.syncAll()
        done(a.declineDraw(id))
        play(a, "d1h5")
        play(b, "b8c6")
        play(a, "f1c4")
        play(b, "g8f6")
        play(a, "h5f7")
        b.syncAll()
        assertEquals(Result.Win(Side.WHITE, WinReason.CHECKMATE), b.game(id)!!.log!!.game.result)
        assertEquals(a.game(id)!!.entries, b.game(id)!!.entries)
        assertEquals(true, a.game(id)!!.entries.last().end)
        assertEquals(Major.V2, a.game(id)!!.major)
        assertEquals("1-0", a.game(id)!!.entries.last().result, "v2: the final Move carries its result")
        println("e2e v2: checkmate stored with result ${a.game(id)!!.entries.last().result}, both phones ${b.game(id)!!.log!!.game.result}")

        // A repeat of a stored entry answers 200 with it: what a lost response's retry gets.
        val last = a.game(id)!!.entries.last()
        val again = client.append(id, a.game(id)!!.seat.secret, Append(v = last.v, seq = last.seq, ply = last.ply, kind = last.kind, uci = last.uci, end = last.end, hash = last.hash, result = last.result))
        assertEquals(200, assertIs<RelayReply.Ok<LogEntry>>(again).status)
        assertEquals(last, again.value)

        // A rematch through the old log, then a draw by agreement in it.
        done(b.offerRematch(id))
        a.syncAll()
        val rematch = assertNotNull(done(a.acceptRematch(id)))
        assertEquals(Side.BLACK, rematch.seat.side)
        b.syncAll()
        assertEquals(Stage.ACTIVE, b.game(rematch.gameId)!!.stage)
        val r = rematch.gameId
        b.syncAll()
        done(b.play(r, b.game(r)!!.log!!.game.position.moveFromUci("d2d4")!!))
        done(b.offerDraw(r))
        a.syncAll()
        done(a.acceptDraw(r))
        b.syncAll()
        assertEquals(Result.Draw(DrawReason.AGREEMENT), b.game(r)!!.log!!.game.result)

        // The live socket (G3, U5) over OkHttp's WebSocket: Live once both are here, a Move pushed
        // and read at once, and Live gone when one phone leaves.
        val live = OkHttpLiveConnector(url, OkHttpTransport.defaultClient())
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val liveA = LiveOwner(a, live, scope)
        val liveB = LiveOwner(b, live, scope)
        assertNotNull(done(b.offerRematch(r)))
        a.syncAll()
        val third = assertNotNull(done(a.acceptRematch(r))).gameId
        b.syncAll()
        try {
            liveA.watch(third)
            liveB.watch(third)
            waitFor("both phones Live") { liveA.view.live && liveB.view.live }
            val white = if (a.game(third)!!.seat.side == Side.WHITE) a else b
            val black = if (white === a) b else a
            done(white.play(third, white.game(third)!!.log!!.game.position.moveFromUci("e2e4")!!))
            waitFor("the Move pushed to the other phone") { black.game(third)!!.log!!.game.ply == 1 }
            liveB.unwatch(third, now = true)
            waitFor("Live gone with B's socket") { !liveA.view.live }
            assertTrue(liveA.view.open)
        } finally {
            liveA.unwatch(third, now = true)
            liveB.unwatch(third, now = true)
        }

        // An invite cancelled before anyone redeems it.
        val spare = assertNotNull(done(a.createInvite(Side.BLACK)))
        assertEquals(null, done(a.cancelInvite(spare.gameId)))
        assertIs<RelayReply.Refused>(client.redeem(InviteCodes.normalize(spare.invite!!.code!!)!!))
    }

    @Test
    fun `a v1 Game Chess 0_6_x created plays on through v3 against it`() = runBlocking<Unit> {
        assumeTrue("set -Drelay.e2e=<local Worker URL> to run", url != null)
        val old = phone(olderChess = Major.V1)
        val b = phone()
        val invite = assertNotNull(done(old.createInvite(Side.WHITE, 3)))
        val id = invite.gameId
        assertEquals(Major.V1, invite.major)
        val joined = assertNotNull(done(b.redeemInvite(invite.invite!!.code!!)))
        assertEquals(Major.V1, joined.major, "the newer phone took the v1 Seat through v3")
        suspend fun play(phone: Correspondence, uci: String) {
            phone.syncAll()
            done(phone.play(id, checkNotNull(phone.game(id)!!.log!!.game.position.moveFromUci(uci))))
        }
        play(old, "f2f3")
        play(b, "e7e5")
        play(old, "g2g4")
        play(b, "d8h4")
        old.syncAll()
        assertEquals(Result.Win(Side.BLACK, WinReason.CHECKMATE), old.game(id)!!.log!!.game.result)
        assertEquals(null, old.game(id)!!.entries.last().result, "v1 carries no result")
        println("e2e v1: fool's mate on v1, ${old.game(id)!!.entries.size} entries, result ${old.game(id)!!.log!!.game.result}")
    }

    @Test
    fun `Find an opponent pairs two phones into a Game of the default pin`() = runBlocking<Unit> {
        assumeTrue("set -Drelay.e2e=<local Worker URL> to run", url != null)
        val lone = phone()
        assertEquals(null, done(lone.findOpponent(7)))
        assertTrue(lone.ticket!!.open)
        assertEquals(null, done(lone.cancelFind()))
        assertEquals(null, lone.ticket)

        val a = phone()
        val b = phone()
        assertEquals(null, done(a.findOpponent(1)), "the first Ticket waits")
        val game = assertNotNull(done(b.findOpponent(1)), "the second is paired at once")
        a.syncAll()
        val mine = assertNotNull(a.game(game.gameId))
        assertEquals(game.seat.side.opponent, mine.seat.side)
        assertEquals(Major.V2, mine.major)
        val white = if (mine.seat.side == Side.WHITE) a else b
        val black = if (white === a) b else a
        done(white.play(game.gameId, white.game(game.gameId)!!.log!!.game.position.moveFromUci("e2e4")!!))
        black.syncAll()
        assertEquals(1, black.game(game.gameId)!!.log!!.game.ply)
        println("e2e match: paired ${Correspondence.matchedLabel(game.gameId)}, ${mine.seat.side} and ${game.seat.side}, first Move read by both")
    }

    @Test
    fun `a Switch over v3 pairs a waiting Ticket with an older one at other days`() = runBlocking<Unit> {
        assumeTrue("set -Drelay.e2e=<local Worker URL> to run", url != null)
        val older = phone()
        val later = phone()
        assertEquals(null, done(older.findOpponent(7)), "the older Ticket waits at 7 days")
        assertEquals(null, done(later.findOpponent(3)), "the later Ticket waits at 3 days")
        assertEquals(7, later.ticket!!.switchDays, "the Relay lists 7 days as waiting longer")
        val game = assertNotNull(done(later.switchTicket(7)), "the Switch is answered with the Game")
        assertEquals(7, game.daysPerMove)
        older.syncAll()
        val theirs = assertNotNull(older.game(game.gameId), "the older Ticket reads the same Game")
        assertEquals(game.seat.side.opponent, theirs.seat.side)
        assertEquals(null, older.ticket)
        println("e2e switch: ${Correspondence.matchedLabel(game.gameId)} at ${game.daysPerMove} days, read by both")
    }

    @Test
    fun `two phones exchange fax numbers and invite each other through the local Worker`() = runBlocking<Unit> {
        assumeTrue("set -Drelay.e2e=<local Worker URL> to run", url != null)
        val a = phone(faxNumbers = true)
        val b = phone(faxNumbers = true)
        suspend fun syncBoth() = repeat(2) { a.syncAll(); b.syncAll() }

        val coded = assertNotNull(done(a.createInvite(Side.WHITE, 3)))
        done(b.redeemInvite(coded.invite!!.code!!))
        syncBoth()
        val (ca, cb) = listOf(a, b).map { assertNotNull(it.contacts.singleOrNull(), "a code's first Game exchanges by itself") }
        assertEquals(ca.secret, cb.secret)
        assertEquals(PlayAgain.CONTACT_MADE, a.playAgain(coded.gameId))

        val invited = assertNotNull(done(a.inviteContact(ca.id, Side.BLACK, 7)))
        assertEquals(Stage.WAITING, invited.stage)
        syncBoth()
        assertNotNull(b.contacts.single().incoming, "B reads A's invite on sync")
        val started = assertNotNull(done(b.acceptContactInvite(cb.id)))
        a.syncAll()
        assertEquals(Stage.ACTIVE, a.game(started.gameId)!!.stage)
        assertEquals(Origin.CONTACT, a.game(started.gameId)!!.origin)
        assertEquals(2L, a.contacts.single().n)
        assertEquals(2L, b.contacts.single().n)

        assertEquals(null, done(a.findOpponent(1)))
        val matched = assertNotNull(done(b.findOpponent(1))).gameId
        syncBoth()
        assertEquals(PlayAgain.CAN_OFFER, a.playAgain(matched), "no exchange after Find an opponent until asked")
        done(a.offerContact(matched))
        b.syncAll()
        assertEquals(PlayAgain.THEY_OFFERED, b.playAgain(matched))
        done(b.offerContact(matched))
        a.syncAll()
        assertEquals(PlayAgain.CONTACT_MADE, a.playAgain(matched))
        assertEquals(2, a.contacts.size)
        assertEquals(a.contacts.map { it.secret }.toSet(), b.contacts.map { it.secret }.toSet())
        println("e2e fax numbers: code exchange, invite accepted (n=2), matched exchange; ${a.contacts.size} Contacts on each phone")
    }
}
