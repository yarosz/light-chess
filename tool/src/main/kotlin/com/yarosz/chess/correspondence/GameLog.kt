package com.yarosz.chess.correspondence

import com.yarosz.chess.relay.Append
import com.yarosz.chess.relay.EntryKind
import com.yarosz.chess.relay.LogEntry
import com.yarosz.chess.relay.Major
import com.yarosz.chess.relay.Protocol
import com.yarosz.chess.relay.RematchRef
import com.yarosz.chess.rules.DrawAcceptance
import com.yarosz.chess.rules.DrawOffer
import com.yarosz.chess.rules.DrawRefusal
import com.yarosz.chess.rules.Game
import com.yarosz.chess.rules.GameEvent
import com.yarosz.chess.rules.InvalidGameEventException
import com.yarosz.chess.rules.LostOnTime
import com.yarosz.chess.rules.Move
import com.yarosz.chess.rules.Resignation
import com.yarosz.chess.rules.Side
import com.yarosz.chess.rules.TimeoutClaim

/** A rematch offer in a closed log (E8): who offered, the new Game, and the answer once given (true: accepted). */
data class Rematch(val offeredBy: Side, val ref: RematchRef, val accepted: Boolean? = null)

/** What [GameLog.check] makes of one entry. */
sealed interface Verdict {
    data class Accepted(val log: GameLog) : Verdict

    /** The entry is one the rules core or the protocol refuses: the Game is "Out of sync" (C5). */
    data class Rejected(val why: String) : Verdict

    /** A kind from a later protocol minor: "Update Chess to continue this game" (E9). */
    data class UnknownKind(val kind: String) : Verdict
}

/**
 * A started Correspondence Game's log, every entry checked by the rules core and the protocol
 * (ADR 0002, C5). The Relay knows no chess, so this is where a Move is found legal, a `hash` is
 * compared with [com.yarosz.chess.rules.Position.digest], an `end` flag (and on v2 its `result`) with
 * the Result the core derives, and a v1 timeout claim with the deadline computed from the Relay's own
 * serverTime stamps (C2). The Result is [game]'s: the phone derives it and the Relay never states one.
 *
 * [major] is the protocol the Game is pinned to (E9). On v1 a late Move is accepted and only a claim
 * ends the Game on time (R3). On v2 there is no claim: the Relay ends the Game when the Deadline has
 * passed and says which side ran out ([timeUp]), and a phone reports the Result in a `timeResult`
 * ([timeResult], compared like a final Move's); a `contactOffer` changes nothing in the Game.
 *
 * The same check runs on the phone's own entries before they are sent ([draft]) and on every entry
 * that arrives, so the two phones, running the same core over the same log, end with the same Game.
 */
class GameLog private constructor(
    val gameId: String,
    /** When the Game started (the invite was redeemed): White's clock runs from here (C2). */
    val startedAt: Long,
    val daysPerMove: Int,
    val major: Major,
    val entries: List<LogEntry>,
    val game: Game,
    val rematch: Rematch?,
    /** serverTime of the latest `move` entry. */
    private val lastMoveAt: Long?,
) {
    val latestSeq: Long get() = entries.size.toLong()

    /** The log takes only the rematch kinds once the Game has a Result (protocol/protocol.md "After the end"). */
    val closed: Boolean get() = game.isOver

    /** v2: the Result a `timeResult` entry reported for a Game lost on time (PV36), or null while none is stored. */
    val timeResult: String? get() = entries.firstOrNull { it.entryKind == EntryKind.TIME_RESULT }?.result

    /**
     * When the side to move's time runs out, in the Relay's time, or null once closed (C2, H3). On v2
     * the Relay may extend it after an outage (Outage Grace), so this is the earliest it can be.
     */
    val deadline: Long? get() = if (closed) null else (lastMoveAt ?: startedAt) + daysPerMove * Protocol.DAY_MS

    /** Checks [entry] as the next one of this log. */
    fun check(entry: LogEntry): Verdict {
        fun invalid(why: String) = Verdict.Rejected("entry ${entry.seq} (${entry.kind}): $why")
        if (entry.gameId != gameId) return invalid("belongs to another Game")
        if (entry.seq != latestSeq + 1) return invalid("expected entry ${latestSeq + 1}")
        val kind = entry.entryKind ?: return Verdict.UnknownKind(entry.kind)
        if (Major.of(entry.v) != major) return invalid("protocol ${entry.v} in a Game of major ${major.number}")
        if (kind == EntryKind.CLAIM && major != Major.V1) return invalid("a v${major.number} Game has no claim")
        if ((kind == EntryKind.CONTACT_OFFER || kind == EntryKind.TIME_RESULT) && major == Major.V1) return Verdict.UnknownKind(entry.kind)
        if (!Protocol.isDigest(entry.hash)) return invalid("the hash isn't a digest")
        if (kind != EntryKind.MOVE && (entry.uci != null || entry.end != null)) return invalid("only a move carries uci or end")
        if (kind != EntryKind.MOVE && kind != EntryKind.TIME_RESULT && entry.result != null) return invalid("only a move or a timeResult carries result")
        if (kind != EntryKind.REMATCH_OFFER && entry.rematch != null) return invalid("only a rematchOffer carries rematch")
        if (kind != EntryKind.CONTACT_OFFER && (entry.contactKey != null || entry.contact != null)) return invalid("only a contactOffer carries a Contact key")
        if (kind == EntryKind.MOVE && entry.end == false) return invalid("end is true or absent")
        if (kind == EntryKind.CONTACT_OFFER) return noChange(entry, ::invalid)
        if (kind == EntryKind.TIME_RESULT) {
            // PV36: once per Game, only after the Relay closed it by time, and the Result this phone derives (C5).
            if (game.events.lastOrNull() !is LostOnTime) return invalid("the Game wasn't lost on time")
            if (timeResult != null) return invalid("a Game gets one timeResult")
            val own = Protocol.resultText(game.result)
            if (entry.result != own) return invalid("result ${entry.result}, this phone derives $own")
            return noChange(entry, ::invalid)
        }
        if (closed != kind.isRematch) return invalid(if (closed) "the Game is over (${game.result})" else "the Game isn't over")

        val side = entry.side
        val toMove = game.position.sideToMove
        if (kind.isRematch) return rematchEntry(entry, kind, ::invalid)

        val event: GameEvent = when (kind) {
            EntryKind.MOVE -> {
                if (side != toMove) return invalid("$side moved on $toMove's turn")
                val uci = entry.uci ?: return invalid("a move without uci")
                game.position.moveFromUci(uci) ?: return invalid("$uci is not a legal Move in ${game.position.fen}")
            }
            EntryKind.RESIGN -> Resignation(side)
            EntryKind.DRAW_OFFER -> {
                // R1: offered with the sender's own Move, so by the side not to move, once a Move is played.
                if (side == toMove || game.ply < 1) return invalid("a draw offer comes from the side that has just moved")
                DrawOffer(side)
            }
            EntryKind.DRAW_ACCEPT, EntryKind.DRAW_DECLINE -> {
                if (side != toMove) return invalid("a draw offer is answered by the side to move")
                if (kind == EntryKind.DRAW_ACCEPT) DrawAcceptance(side) else DrawRefusal(side)
            }
            EntryKind.CLAIM -> {
                if (side == toMove) return invalid("only the side not to move can claim on time")
                val deadline = checkNotNull(deadline)
                if (entry.serverTime < deadline) return invalid("claimed at ${entry.serverTime}, before the deadline $deadline")
                TimeoutClaim(side)
            }
            else -> error("rematch and contact kinds are handled above")
        }
        val next = try {
            game + event
        } catch (e: InvalidGameEventException) {
            return invalid(e.message ?: "the rules refuse it")
        }
        if (entry.ply != next.ply) return invalid("ply ${entry.ply}, expected ${next.ply}")
        if (entry.hash != next.position.digest) return invalid("the hash doesn't match this phone's digest")
        if (kind == EntryKind.MOVE && (entry.end == true) != next.isOver) {
            return invalid(if (next.isOver) "the Move ends the Game (${next.result}) but isn't marked end" else "marked end, but the Game goes on")
        }
        // v2 (brief section 3): the final Move carries its mover's Result, compared with this phone's own (C5).
        val result = if (major == Major.V1 || entry.end != true) null else Protocol.resultText(next.result)
        if (entry.result != result) return invalid("result ${entry.result}, this phone derives ${result ?: "none"}")
        val movedAt = if (kind == EntryKind.MOVE) entry.serverTime else lastMoveAt
        return Verdict.Accepted(GameLog(gameId, startedAt, daysPerMove, major, entries + entry, next, rematch, movedAt))
    }

    /**
     * The Relay ended this v2 Game because [side], to move, let the Deadline pass (`ended.reason` time,
     * or `time_up`): [side] loses on time, or draws against a lone king (V4). The Relay decides time;
     * the Result is still this phone's.
     */
    fun timeUp(side: Side): Verdict {
        if (major == Major.V1) return Verdict.Rejected("a v1 Game ends on time only by a Timeout Claim")
        if (closed) return Verdict.Rejected("the Relay ended on time a Game that is over here (${game.result})")
        if (side != game.position.sideToMove) return Verdict.Rejected("the Relay says $side ran out, but ${game.position.sideToMove} is to move")
        return Verdict.Accepted(GameLog(gameId, startedAt, daysPerMove, major, entries, game + LostOnTime(side), rematch, lastMoveAt))
    }

    /**
     * The time loss of [ranOut], if the Relay reported one, when it falls before [next]: a log closed on
     * time takes no more Game Events, so it closed before the first rematch or `timeResult` entry, or
     * after the last entry ([next] null). Null when nothing is due here.
     */
    fun closeOnTime(ranOut: Side?, next: LogEntry?): Verdict? {
        if (ranOut == null || closed) return null
        if (next != null && next.entryKind.let { it == null || !it.isRematch && it != EntryKind.TIME_RESULT }) return null
        return timeUp(ranOut)
    }

    /** A kind that changes nothing in the Game (a contact half): only its place in the log is checked. */
    private fun noChange(entry: LogEntry, invalid: (String) -> Verdict): Verdict {
        if (entry.ply != game.ply) return invalid("ply ${entry.ply}, expected ${game.ply}")
        if (entry.hash != game.position.digest) return invalid("the hash doesn't match this phone's digest")
        return Verdict.Accepted(GameLog(gameId, startedAt, daysPerMove, major, entries + entry, game, rematch, lastMoveAt))
    }

    private fun rematchEntry(entry: LogEntry, kind: EntryKind, invalid: (String) -> Verdict): Verdict {
        if (entry.ply != game.ply) return invalid("ply ${entry.ply}, expected ${game.ply}")
        if (entry.hash != game.position.digest) return invalid("the hash doesn't match this phone's digest")
        val next = when (kind) {
            EntryKind.REMATCH_OFFER -> {
                if (rematch != null) return invalid("a Game gets one rematch offer")
                val ref = entry.rematch ?: return invalid("a rematch offer without its Game")
                if (!Protocol.isGameId(ref.gameId) || !Protocol.isToken(ref.joinToken)) return invalid("a malformed rematch Game")
                Rematch(entry.side, ref)
            }
            else -> {
                if (rematch == null) return invalid("no rematch offer to answer")
                if (rematch.accepted != null) return invalid("the rematch offer was already answered")
                if (rematch.offeredBy == entry.side) return invalid("only the other Seat answers a rematch offer")
                rematch.copy(accepted = kind == EntryKind.REMATCH_ACCEPT)
            }
        }
        return Verdict.Accepted(GameLog(gameId, startedAt, daysPerMove, major, entries + entry, game, next, lastMoveAt))
    }

    /**
     * The phone's own next entry for [side], of [kind] (with [move], [rematch] or [contactKey] where
     * the kind needs one), or null when the rules or the protocol don't allow it now. [serverNow] is the
     * phone's estimate of the Relay's time, which only a v1 claim needs; the Relay decides with its own.
     */
    fun draft(side: Side, kind: EntryKind, move: Move? = null, rematch: RematchRef? = null, serverNow: Long = Long.MAX_VALUE, contactKey: String? = null): Append? {
        if ((kind == EntryKind.CONTACT_OFFER) != (contactKey != null)) return null
        val after = if (kind == EntryKind.MOVE) {
            if (move == null || closed) return null
            try {
                game + move
            } catch (e: InvalidGameEventException) {
                return null
            }
        } else game
        val end = kind == EntryKind.MOVE && after.isOver
        val append = Append(
            v = major.version,
            seq = latestSeq + 1,
            ply = after.ply,
            kind = kind.wire,
            uci = move?.uci,
            end = if (end) true else null,
            hash = after.position.digest,
            rematch = rematch,
            result = if ((end || kind == EntryKind.TIME_RESULT) && major != Major.V1) Protocol.resultText(after.result) else null,
            contactKey = contactKey,
        )
        val entry = LogEntry(append.v, gameId, append.seq, append.ply, side, append.kind, append.uci, append.end, append.hash, append.rematch, serverNow, append.result, contactKey)
        return append.takeIf { check(entry) is Verdict.Accepted }
    }

    companion object {
        /** The log of a Game on [major] that started at [startedAt], before any entry. */
        fun start(gameId: String, startedAt: Long, daysPerMove: Int, major: Major): GameLog =
            GameLog(gameId, startedAt, daysPerMove, major, emptyList(), Game.of(), null, null)

        /**
         * [entries] checked one by one from the start, with the time loss of [ranOut] where it falls
         * ([closeOnTime]); the first refusal stops it. Without [closeAtEnd], a time loss no entry
         * places is left for the entries still to come.
         */
        fun replay(gameId: String, startedAt: Long, daysPerMove: Int, major: Major, entries: List<LogEntry>, ranOut: Side? = null, closeAtEnd: Boolean = true): Verdict {
            var log = start(gameId, startedAt, daysPerMove, major)
            for (entry in entries) {
                when (val timed = log.closeOnTime(ranOut, entry)) {
                    null -> {}
                    is Verdict.Accepted -> log = timed.log
                    else -> return timed
                }
                when (val verdict = log.check(entry)) {
                    is Verdict.Accepted -> log = verdict.log
                    else -> return verdict
                }
            }
            return log.closeOnTime(ranOut.takeIf { closeAtEnd }, null) ?: Verdict.Accepted(log)
        }
    }
}
