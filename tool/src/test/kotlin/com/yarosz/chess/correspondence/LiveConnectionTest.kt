package com.yarosz.chess.correspondence

import com.yarosz.chess.relay.LiveEntry
import com.yarosz.chess.relay.LiveError
import com.yarosz.chess.relay.LivePresence
import com.yarosz.chess.relay.LogEntry
import com.yarosz.chess.rules.Side
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * The live socket's pure state machine (G3, W7, decision log U5, protocol.md "What a client does when
 * the socket closes or fails") under virtual time: the test is its clock.
 */
class LiveConnectionTest {

    private fun open(at: Long = 0): LiveConnection = LiveConnection.start(0).connection.opened(at).connection

    private val here = LivePresence(live = true, opponent = "here", serverTime = 0)
    private val gone = LivePresence(live = false, opponent = "gone", serverTime = 0)

    @Test
    fun `a connection opens a socket, and reads the Game on every open`() {
        val start = LiveConnection.start(0)
        assertEquals(listOf(LiveCommand.CONNECT), start.commands)
        assertEquals(LiveState.Connecting(0, 0), start.connection.state)
        val opened = start.connection.opened(100)
        assertEquals(listOf(LiveCommand.SYNC), opened.commands, "a push missed while it was down is read now")
        assertTrue(opened.connection.open)
        assertFalse(opened.connection.live, "not Live until the Relay reports both Seats here")
    }

    @Test
    fun `it pings every 5 seconds while the Relay answers`() {
        var connection = open()
        var pings = 0
        // A minute of one-second ticks; the Relay answers each ping at once.
        for (now in 1_000L..60_000L step 1_000L) {
            val step = connection.tick(now)
            connection = step.connection
            if (LiveCommand.PING in step.commands) {
                pings++
                connection = connection.heard(now, here).connection
            }
            assertTrue(connection.open, "never dropped at $now")
        }
        assertEquals(12, pings)
        assertTrue(connection.live)
    }

    /** A socket the Relay confirmed with its first presence. */
    private fun confirmed(at: Long = 0): LiveConnection = open(at).heard(at, here).connection

    @Test
    fun `12 seconds without a message drops the socket, reads the Game and asks for a new ticket at once`() {
        var connection = confirmed()
        assertEquals(listOf(LiveCommand.PING), connection.tick(5_000).commands)
        connection = connection.tick(5_000).connection
        assertEquals(listOf(LiveCommand.PING), connection.tick(11_999).commands, "still pinging, not dropped")
        val drop = connection.tick(12_000)
        assertEquals(listOf(LiveCommand.CLOSE, LiveCommand.SYNC, LiveCommand.CONNECT), drop.commands)
        assertEquals(LiveState.Connecting(0, 12_000), drop.connection.state)
        assertFalse(drop.connection.live)
        // Any message counts, one this version can't read too.
        val heard = confirmed().heard(11_000, null).connection
        assertTrue(heard.tick(22_999).connection.open)
    }

    @Test
    fun `any other close of a socket the Relay confirmed reads the Game, then asks for a new ticket at once`() {
        for (code in listOf(1000, 1001, 1006, 1011, null)) {
            val step = confirmed().closed(7_000, code)
            assertEquals(listOf(LiveCommand.SYNC, LiveCommand.CONNECT), step.commands, "$code: the read says why, then a new ticket")
            assertEquals(LiveState.Connecting(0, 7_000), step.connection.state)
        }
    }

    @Test
    fun `a refused open gets one new ticket at once, then a read and a wait of 5 seconds doubling to 60, until a socket opens`() {
        assertEquals(5_000, LiveConnection.backoff(2))
        assertEquals(10_000, LiveConnection.backoff(3))
        assertEquals(40_000, LiveConnection.backoff(5))
        assertEquals(60_000, LiveConnection.backoff(6))
        assertEquals(60_000, LiveConnection.backoff(60), "capped")

        var now = 0L
        // bad_live_ticket, or any refusal of the upgrade, reaches the machine as a failed open (no close code).
        val first = LiveConnection.start(0).connection.closed(now, null)
        assertEquals(listOf(LiveCommand.CONNECT), first.commands, "one new ticket at once")
        assertEquals(LiveState.Connecting(1, now), first.connection.state)
        var connection = first.connection
        val waits = mutableListOf<Long>()
        repeat(7) {
            val failed = connection.closed(now, null)
            assertEquals(listOf(LiveCommand.SYNC), failed.commands, "the poll, while no socket opens")
            connection = failed.connection
            val backoff = assertIs<LiveState.Backoff>(connection.state)
            waits += backoff.until - now
            assertEquals(emptyList(), connection.tick(backoff.until - 1).commands)
            now = backoff.until
            val again = connection.tick(now)
            assertEquals(listOf(LiveCommand.CONNECT), again.commands)
            connection = again.connection
        }
        assertEquals(listOf(5_000L, 10_000, 20_000, 40_000, 60_000, 60_000, 60_000), waits)
        connection = connection.opened(now).connection.heard(now, here).connection
        now += LiveConnection.PING_MS
        val after = connection.closed(now, 1006)
        assertEquals(LiveState.Connecting(0, now), after.connection.state, "a socket that stayed open reset the wait")
        assertEquals(listOf(LiveCommand.CONNECT), after.connection.closed(now, null).commands, "and the next failure gets its new ticket at once again")
    }

    @Test
    fun `a Relay that accepts, reports presence and drops within 5 seconds counts as a failed open each time`() {
        var now = 0L
        var connection = LiveConnection.start(0).connection
        val waits = mutableListOf<Long>()
        repeat(8) {
            connection = connection.opened(now).connection.heard(now, here).connection
            assertTrue(connection.live)
            now += LiveConnection.PING_MS - 1
            val closed = connection.closed(now, 1011)
            connection = closed.connection
            val state = connection.state
            if (state is LiveState.Backoff) {
                assertEquals(listOf(LiveCommand.SYNC), closed.commands, "the poll, not a read and a ticket at once")
                waits += state.until - now
                now = state.until
                connection = connection.tick(now).connection
            } else {
                assertEquals(listOf(LiveCommand.CONNECT), closed.commands, "only the first gets a new ticket at once")
            }
        }
        assertEquals(listOf(5_000L, 10_000, 20_000, 40_000, 60_000, 60_000, 60_000), waits, "not a reconnect and a read in a loop")
        connection = connection.opened(now).connection.heard(now, here).connection
        now += LiveConnection.PING_MS
        val lasted = connection.closed(now, 1011)
        assertEquals(listOf(LiveCommand.SYNC, LiveCommand.CONNECT), lasted.commands, "a socket open 5 seconds was a real one")
        assertEquals(LiveState.Connecting(0, now), lasted.connection.state)
    }

    @Test
    fun `a Relay that accepts and drops before any presence counts as a failed open each time`() {
        var now = 0L
        var connection = LiveConnection.start(0).connection
        val waits = mutableListOf<Long>()
        repeat(6) {
            // The socket opens, the open's read goes out, and the Relay closes it (1011) before any presence.
            val opened = connection.opened(now)
            assertEquals(listOf(LiveCommand.SYNC), opened.commands)
            connection = opened.connection.closed(now, 1011).connection
            val state = connection.state
            if (state is LiveState.Backoff) {
                waits += state.until - now
                now = state.until
                connection = connection.tick(now).connection
            }
        }
        assertEquals(listOf(5_000L, 10_000, 20_000, 40_000, 60_000), waits, "not a reconnect and a read in a loop")
        // A socket that dies silently before any presence counts too.
        val quiet = LiveConnection.SILENCE_MS
        val silent = LiveConnection(LiveState.Connecting(3, 0)).opened(0).connection.tick(quiet)
        assertEquals(LiveState.Backoff(4, quiet + LiveConnection.backoff(4)), silent.connection.state)
    }

    @Test
    fun `a socket that hangs while opening is abandoned after 15 seconds`() {
        val connecting = LiveConnection.start(1_000).connection
        assertEquals(emptyList(), connecting.tick(1_000 + LiveConnection.CONNECT_TIMEOUT_MS - 1).commands, "still opening")
        val abandoned = connecting.tick(1_000 + LiveConnection.CONNECT_TIMEOUT_MS)
        assertEquals(listOf(LiveCommand.CLOSE, LiveCommand.CONNECT), abandoned.commands, "the stuck call is cancelled, and a new ticket asked for")
        val at = 1_000 + LiveConnection.CONNECT_TIMEOUT_MS
        assertEquals(LiveState.Connecting(1, at), abandoned.connection.state)
        val twice = abandoned.connection.tick(at + LiveConnection.CONNECT_TIMEOUT_MS)
        assertEquals(listOf(LiveCommand.CLOSE, LiveCommand.SYNC), twice.commands)
        assertEquals(2, assertIs<LiveState.Backoff>(twice.connection.state).failures)
        // One that opens in time is not abandoned.
        assertTrue(connecting.opened(5_000).connection.tick(1_000 + LiveConnection.CONNECT_TIMEOUT_MS).connection.open)
    }

    @Test
    fun `4001 stops it, since another socket of the Seat replaced it`() {
        val step = confirmed().closed(1_000, LiveConnection.REPLACED)
        assertEquals(LiveState.Stopped(LiveStop.REPLACED), step.connection.state)
        assertEquals(emptyList(), step.commands)
        assertEquals(emptyList(), step.connection.tick(1_000_000).commands, "never reconnects")
    }

    @Test
    fun `4004 and a ticket refused for the Game stop it after one read, so the Game's own state says why`() {
        val deleted = confirmed().closed(1_000, LiveConnection.DELETED)
        assertEquals(LiveState.Stopped(LiveStop.REFUSED), deleted.connection.state)
        assertEquals(listOf(LiveCommand.SYNC), deleted.commands)
        for (connection in listOf(LiveConnection.start(0).connection, LiveConnection(LiveState.Connecting(1, 0)))) {
            val refused = connection.ticketRefused()
            assertEquals(LiveState.Stopped(LiveStop.REFUSED), refused.connection.state)
            assertEquals(listOf(LiveCommand.SYNC), refused.commands)
            assertEquals(emptyList(), refused.connection.tick(1_000_000).commands)
        }
    }

    @Test
    fun `a pushed entry is read, not applied, and presence says whether the Game is Live`() {
        val entry = LogEntry("1.0", "g", 1, 1, Side.WHITE, "move", "e2e4", null, "h", null, 0)
        assertEquals(listOf(LiveCommand.SYNC), open().heard(1, LiveEntry(entry)).commands)
        for (kind in listOf("rematchOffer", "rematchAccept", "rematchDecline")) {
            assertEquals(listOf(LiveCommand.SYNC_ALL), open().heard(1, LiveEntry(entry.copy(kind = kind))).commands, "$kind: the new Game too")
        }
        assertEquals(emptyList(), open().heard(1, LiveError("bad_request")).commands)
        val live = open().heard(1, here).connection
        assertTrue(live.live)
        assertTrue(live.heard(2, LiveEntry(entry)).connection.live, "an entry keeps the last presence")
        assertFalse(live.heard(3, gone).connection.live, "the Relay reports the opponent gone after 10 s (G3)")
        assertFalse(live.tick(20_000).connection.live, "a dropped socket is not Live")
    }

    @Test
    fun `stop closes whatever socket there is, and a stopped connection ignores everything`() {
        assertEquals(listOf(LiveCommand.CLOSE), open().stop().commands)
        assertEquals(listOf(LiveCommand.CLOSE), LiveConnection.start(0).connection.stop().commands)
        val backoff = LiveConnection(LiveState.Connecting(1, 0)).closed(0, null).connection
        assertIs<LiveState.Backoff>(backoff.state)
        assertEquals(emptyList(), backoff.stop().commands)
        val stopped = open().stop().connection
        assertEquals(LiveState.Stopped(LiveStop.LEFT), stopped.state)
        assertEquals(stopped, stopped.opened(1).connection)
        assertEquals(stopped, stopped.heard(1, here).connection)
        assertEquals(stopped, stopped.closed(1, 1006).connection)
        assertEquals(stopped, stopped.ticketRefused().connection)
        assertEquals(emptyList(), stopped.ticketRefused().commands)
    }
}
