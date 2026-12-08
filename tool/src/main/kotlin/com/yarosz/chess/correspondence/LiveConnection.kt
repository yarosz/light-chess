package com.yarosz.chess.correspondence

import com.yarosz.chess.relay.LiveEntry
import com.yarosz.chess.relay.LiveFrame
import com.yarosz.chess.relay.LivePresence

/** What a [LiveConnection] asks of whoever drives it. */
enum class LiveCommand {
    /** Ask the Relay for a fresh ticket (`POST /v3/live/ticket`) and open a new socket with it. */
    CONNECT,

    /** Send [LiveFrame.PING] on the open socket. */
    PING,

    /** Close the socket, open or opening, and forget it. */
    CLOSE,

    /**
     * Read the Game (`Correspondence.sync`, `POST /v3/sync`): on every open, since a push may have been
     * missed while the socket was down, after a pushed entry, after a close (the read says why), while
     * no socket opens (the poll), and once more when the Relay refuses the ticket for the Game, the
     * Seat or the version, so the Game's own state says why (Game deleted, Seat lost, Update Chess).
     */
    SYNC,

    /**
     * Read every Game (`Correspondence.syncAll`), after a pushed rematch entry: an accepted offer of
     * ours starts its new Game, which only a read of that Game shows, and a declined one cancels it.
     */
    SYNC_ALL,
}

/** Why a [LiveConnection] stopped for good. */
enum class LiveStop {
    /** The board left the screen (or the Game can no longer change). */
    LEFT,

    /** Another socket of this Seat took its place (close code 4001): none again until the player opens the Game. */
    REPLACED,

    /** The Relay refused the Game: deleted (close code 4004), or its ticket refused for the Game, the Seat or the version. */
    REFUSED,
}

/** Where a [LiveConnection] is. */
sealed interface LiveState {
    /** A ticket and then a socket have been coming since [since]; [failures] opens in a row failed before it. */
    data class Connecting(val failures: Int, val since: Long) : LiveState

    /**
     * The socket is open since [openedAt]: the latest [presence], when the Relay was last heard from,
     * and when the next ping goes. [failures] carries over from before the open, so a Relay that
     * accepts and drops a socket within [LiveConnection.PING_MS] counts it as an open that failed.
     */
    data class Open(val openedAt: Long, val presence: LivePresence?, val heardAt: Long, val pingAt: Long, val failures: Int) : LiveState

    /** No socket after [failures] failed opens in a row; the next ticket is asked for at [until]. */
    data class Backoff(val failures: Int, val until: Long) : LiveState

    data class Stopped(val why: LiveStop) : LiveState
}

/** A step of a [LiveConnection]: the connection after it, and what to do now. */
data class LiveStep(val connection: LiveConnection, val commands: List<LiveCommand> = emptyList())

/**
 * One Game's live socket as a pure state machine (G3, W7, protocol.md "What a client does when the
 * socket closes or fails"): no clock, no thread, no socket. Its driver tells it what happened, with
 * the time ([now]), and does the [LiveStep.commands] it answers. `LiveOwner` drives it on the phone;
 * tests drive it by hand. Every socket opens with a fresh ticket, and no time the Relay gives is
 * compared with the phone's clock.
 *
 * - Open: a ping every [PING_MS]; every message counts as hearing from the Relay, which answers each
 *   ping. [SILENCE_MS] without a message drops the socket: the network may have gone without a close.
 * - Opening: a socket that hasn't opened [CONNECT_TIMEOUT_MS] after its ticket was asked for is
 *   abandoned, since OkHttp bounds the TCP connect and the handshake reads but no whole upgrade.
 * - A refused or failed open (the upgrade refused, `bad_live_ticket` included, no answer, a ticket
 *   refused for any reason but the Game, the Seat or the version, or no ticket for want of an
 *   answer): one new ticket at once. If that fails too, a read of the Game (the poll) and another
 *   ticket after [FIRST_RETRY_MS], doubling to [MAX_BACKOFF_MS], a read each time. A socket closed
 *   before it was open [PING_MS], or before the Relay's first presence, failed too, so a Relay that
 *   accepts and drops each socket gets the same waits.
 * - Close code 4001 stops it until the player acts ([LiveStop.REPLACED]): two sockets of one Seat
 *   would take the socket from each other forever. Close code 4004, or a ticket refused for the
 *   Game, the Seat or the version, stops it after one [LiveCommand.SYNC], whose refusal stops the
 *   Game itself.
 * - Any other close of a socket that stayed open [PING_MS] and heard the Relay's presence: a read of
 *   the Game, then a new ticket at once, and the count of failed opens starts over.
 */
data class LiveConnection(val state: LiveState) {
    /** Whether the socket is open: the board needs no poll (Y12) while it is. */
    val open: Boolean get() = state is LiveState.Open

    /** Live (G3): the socket is open and the Relay last reported both Seats here. */
    val live: Boolean get() = (state as? LiveState.Open)?.presence?.live == true

    val stopped: Boolean get() = state is LiveState.Stopped

    /** The socket opened: read the Game, in case an entry came while it was down, and ping from now on. */
    fun opened(now: Long): LiveStep = when (state) {
        is LiveState.Connecting ->
            LiveStep(LiveConnection(LiveState.Open(now, null, now, now + PING_MS, state.failures)), listOf(LiveCommand.SYNC))
        else -> LiveStep(this)
    }

    /** A message from the Relay (null: one this version can't read, still a sign of life). */
    fun heard(now: Long, message: LiveFrame?): LiveStep {
        val open = state as? LiveState.Open ?: return LiveStep(this)
        val presence = message as? LivePresence
        val next = open.copy(heardAt = now, presence = presence ?: open.presence)
        val read = when {
            message !is LiveEntry -> emptyList()
            message.entry.entryKind?.isRematch == true -> listOf(LiveCommand.SYNC_ALL)
            else -> listOf(LiveCommand.SYNC)
        }
        return LiveStep(LiveConnection(next), read)
    }

    /**
     * The Relay closed the socket with [code]; or [code] is null: the socket broke, or never opened (the
     * upgrade refused, `401 bad_live_ticket` included, or no answer).
     */
    fun closed(now: Long, code: Int?): LiveStep = when {
        stopped -> LiveStep(this)
        code == REPLACED -> LiveStep(LiveConnection(LiveState.Stopped(LiveStop.REPLACED)))
        code == DELETED -> LiveStep(LiveConnection(LiveState.Stopped(LiveStop.REFUSED)), listOf(LiveCommand.SYNC))
        else -> lost(now)
    }

    /** The Relay refused the ticket, for the Game, the Seat or the version: no socket can open; the read says why. */
    fun ticketRefused(): LiveStep =
        if (stopped) LiveStep(this) else LiveStep(LiveConnection(LiveState.Stopped(LiveStop.REFUSED)), listOf(LiveCommand.SYNC))

    /** Time passed: a ping due, a silent socket dropped, a stuck opening abandoned, or a back-off over. */
    fun tick(now: Long): LiveStep = when (val s = state) {
        is LiveState.Open -> when {
            now - s.heardAt >= SILENCE_MS -> lost(now).closing()
            now >= s.pingAt -> LiveStep(LiveConnection(s.copy(pingAt = now + PING_MS)), listOf(LiveCommand.PING))
            else -> LiveStep(this)
        }
        is LiveState.Connecting ->
            if (now - s.since >= CONNECT_TIMEOUT_MS) lost(now).closing() else LiveStep(this)
        is LiveState.Backoff ->
            if (now >= s.until) LiveStep(LiveConnection(LiveState.Connecting(s.failures, now)), listOf(LiveCommand.CONNECT)) else LiveStep(this)
        is LiveState.Stopped -> LiveStep(this)
    }

    /** The same step, closing the socket first. */
    private fun LiveStep.closing() = copy(commands = listOf(LiveCommand.CLOSE) + commands)

    /** The board left: close whatever socket there is. */
    fun stop(): LiveStep = when (state) {
        is LiveState.Connecting, is LiveState.Open -> LiveStep(LiveConnection(LiveState.Stopped(LiveStop.LEFT)), listOf(LiveCommand.CLOSE))
        is LiveState.Backoff -> LiveStep(LiveConnection(LiveState.Stopped(LiveStop.LEFT)))
        is LiveState.Stopped -> LiveStep(this)
    }

    /**
     * No socket any more. One that heard the Relay's presence and stayed open [PING_MS] closed: read the
     * Game, then a new ticket at once. Anything else is an open that failed: the first gets a new ticket
     * at once, each after it a read and a wait.
     */
    private fun lost(now: Long): LiveStep {
        val failures = when (val s = state) {
            is LiveState.Open ->
                if (s.presence != null && now - s.openedAt >= PING_MS) return LiveStep(LiveConnection(LiveState.Connecting(0, now)), listOf(LiveCommand.SYNC, LiveCommand.CONNECT))
                else s.failures + 1
            is LiveState.Connecting -> s.failures + 1
            is LiveState.Backoff, is LiveState.Stopped -> return LiveStep(this)
        }
        return if (failures == 1) LiveStep(LiveConnection(LiveState.Connecting(failures, now)), listOf(LiveCommand.CONNECT))
        else LiveStep(LiveConnection(LiveState.Backoff(failures, now + backoff(failures))), listOf(LiveCommand.SYNC))
    }

    companion object {
        /** W7: a ping every 5 seconds while the board shows. */
        const val PING_MS = 5_000L

        /** No message for this long drops the socket: two pings unanswered, and some slack. */
        const val SILENCE_MS = 12_000L

        /** A socket not open this long after its ticket was asked for is abandoned: a hung TLS or upgrade. */
        const val CONNECT_TIMEOUT_MS = 15_000L

        /** The wait after the second failed open in a row; it doubles with each one after, up to [MAX_BACKOFF_MS]. */
        const val FIRST_RETRY_MS = 5_000L
        const val MAX_BACKOFF_MS = 60_000L

        /** Close codes from chessfax/relay src/game.ts. */
        const val REPLACED = 4001
        const val DELETED = 4004

        /** A new connection: its first ticket is asked for [now]. */
        fun start(now: Long): LiveStep = LiveStep(LiveConnection(LiveState.Connecting(0, now)), listOf(LiveCommand.CONNECT))

        /** The wait after [failures] failed opens in a row (2 or more): 5 s, 10 s, 20 s, 40 s, then 60 s. */
        fun backoff(failures: Int): Long = (FIRST_RETRY_MS shl (failures - 2).coerceIn(0, 4)).coerceAtMost(MAX_BACKOFF_MS)
    }
}
