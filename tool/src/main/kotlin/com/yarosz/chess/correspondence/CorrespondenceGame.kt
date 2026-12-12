package com.yarosz.chess.correspondence

import com.yarosz.chess.relay.Append
import com.yarosz.chess.relay.EntryKind
import com.yarosz.chess.relay.LogEntry
import com.yarosz.chess.relay.Major
import com.yarosz.chess.relay.Protocol
import com.yarosz.chess.relay.WireSide
import com.yarosz.chess.rules.Side
import kotlinx.serialization.Serializable

/**
 * This phone's Seat in a Correspondence Game: its Side and the seat secret the Relay returned once
 * (C3). The secret never leaves [CorrespondenceStore]'s file except as the bearer of a request to
 * the Relay, and there is no recovery (E6). toString leaves it out.
 */
@Serializable
data class Seat(@Serializable(with = WireSide::class) val side: Side, val secret: String) {
    override fun toString() = "Seat($side)"
}

/** The creator's open invite: its Invite Code (none for a rematch's join token) and when it expires (C3, E8). */
@Serializable
data class OpenInvite(
    val code: String? = null,
    val expiresAt: Long,
    /** A cancel was asked for and the Relay hasn't confirmed it; the slot stays taken until it does (G2). */
    val cancelling: Boolean = false,
)

/** Why a Correspondence Game stopped: nothing is sent or accepted for it until the reason goes away. */
enum class HaltReason {
    /** An entry the rules core or the protocol refuses, or the Relay disagrees with this phone's log (C5). */
    OUT_OF_SYNC,

    /** The Game or the Relay uses a protocol this version doesn't know: "Update Chess to continue this game" (E9, R6). */
    NEEDS_UPDATE,

    /** The Relay no longer has the Game (deleted 30 days after its last entry, C6). */
    GONE,

    /** The Relay refuses this phone's seat secret (E6: there is no recovery). */
    SEAT_LOST,

    /** The Opponent cancelled the Game before White's first Move (PV81): no Result, no slot, no History. */
    CANCELLED,
}

/**
 * A Correspondence Game's stop: why, and the Relay's words for it. [toolVersion] is the Tool's
 * version (`UiCopy.VERSION`) that stopped it as [HaltReason.NEEDS_UPDATE], and null for every other
 * reason. A Tool of another version reads that Game again when it opens (decision log V6), since it
 * may read what this one couldn't. A NEEDS_UPDATE stop saved before this field existed has none,
 * which counts as another version.
 */
@Serializable
data class Halt(
    val reason: HaltReason,
    val detail: String = "",
    val toolVersion: String? = null,
    /** [HaltReason.CANCELLED]: the user's first Move was waiting to send and was dropped with the Game. */
    val pendingDropped: Boolean = false,
    /**
     * When the Game stopped, in Relay time (PV101), for every reason but [HaltReason.NEEDS_UPDATE]. A stop
     * saved before this field gets the moment this version first loads it, saved once.
     */
    val stoppedAt: Long? = null,
)

/** Where a Correspondence Game is: waiting for its invite to be redeemed, being played, or over. */
enum class Stage { WAITING, ACTIVE, OVER }

/**
 * One Correspondence Game as this phone holds it (CONTEXT.md): its [seat], its log of checked
 * entries, and the one entry of the user's that is written but not yet confirmed by the Relay
 * ([pending], C8). Everything else, the Position and the Result included, follows from replaying
 * [entries] through the rules core ([log]).
 *
 * [v] is the version the Game is pinned to (E9): a Game an older Chess created stays on v1, every
 * Game created now is v2. [label] is the local name for the opponent, the first four characters of
 * the Invite Code (or of the Game's id, for a Game Find an opponent paired) by default, never sent
 * (F11). A Game this phone holds is always Correspondence: a Time Control of any other kind stops at
 * the Relay's boundary as "Update Chess", so [daysPerMove] is the whole of it.
 */
@Serializable
data class CorrespondenceGame(
    val gameId: String,
    val seat: Seat,
    val v: String,
    val daysPerMove: Int,
    val label: String,
    /** The creator's open invite; null once redeemed, and always null for the Seat that joined. */
    val invite: OpenInvite? = null,
    /** Null while waiting for the invite to be redeemed. */
    val startedAt: Long? = null,
    /** The checked log, entries 1 to n in order. */
    val entries: List<LogEntry> = emptyList(),
    /** The user's entry, saved before it is sent: shown as "waiting to send" (C8). */
    val pending: Append? = null,
    /** The user's latest entry that the Relay's log made meaningless before it was stored (C8), for the screen to say so. */
    val rolledBack: Append? = null,
    val halt: Halt? = null,
    /** The newest serverTime the Relay reported about this Game. */
    val serverTime: Long = 0,
    /** When the log closed, in the Relay's time; a closed Game is polled for a rematch offer for a while after (decision log "v3 PR 1"). */
    val closedAt: Long? = null,
    /** The Game this one is a rematch of. */
    val rematchOf: String? = null,
    /**
     * "Send and offer draw" (W2): a draw offer held on the phone, not a second pending entry (V8). It is
     * drafted and sent once the pending Move is stored, or dropped as "Offer not sent" when the
     * opponent has moved by then.
     */
    val drawOfferHeld: Boolean = false,
    /** v2: the side that ran out of time, as the Relay reported it (`ended`, `time_up`). The log closes on it ([GameLog.timeUp]). */
    @Serializable(with = WireSide::class) val ranOut: Side? = null,
    /** v2: the Deadline the Relay last reported, which Outage Grace may have moved past the phone's own. */
    val relayDeadline: RelayDeadline? = null,
    /** The user's latest entry the Referee refused (protocol 3.1), for the screen to say so; cleared by their next entry. */
    val refused: Append? = null,
    /** The Referee refused this phone's `timeResult` (3.1): it is never drafted again for this Game. */
    val timeResultRefused: Boolean = false,
    /** How this Game's chain began (PV70); a rematch keeps its old Game's. */
    val origin: Origin = Origin.UNKNOWN,
    /** The id of the chain's first Game (a Game and its rematches); null for a Game saved before chains, which is its own. */
    val chain: String? = null,
    /** The Contact Invite id this Game was opened or redeemed at, id(n) of [contactId]: a waiting one is cancelled there. */
    val contactInvite: String? = null,
    /** The Contact whose invite started this chain. */
    val contactId: String? = null,
    /** This Game's Contact exchange (v3.2), from the first offer read or made. */
    val exchange: ContactExchange? = null,
    /** A code's first Game decided its automatic Contact offer, made or not, once started ([Contacts.settle]). */
    val autoOfferDecided: Boolean = false,
    /**
     * The user's cancel of the Game (PV81), saved before it is sent (W9) and sent again until the Relay
     * answers. The slot stays taken, and no entry is taken, meanwhile.
     */
    val cancelling: Boolean = false,
    /** The Relay's view carries `rating` (3.4): White can't cancel, and Black only from [cancelOpensAt]. */
    val rated: Boolean = false,
    /**
     * The user's cancel lost the race with White's first Move (`move_played`, PV81): the Game goes on.
     * Kept until their next entry, so a cancel resent by the background sync is still told once.
     */
    val cancelLost: Boolean = false,
    /**
     * Hide game (PV96): off Play online before it would leave by itself, holding no slot and read for
     * no rematch. Its data stays, so History keeps a finished Game.
     */
    val hidden: Boolean = false,
) {
    /** The user's own entry waiting to send: the Pending Entry, unless it is the phone's Contact offer, which yields to any other. */
    val userPending: Append? get() = pending?.takeUnless { it.entryKind == EntryKind.CONTACT_OFFER }

    /** This Game with a pending Contact offer set back to held (it becomes the Pending Entry again once the next entry is stored). */
    val yielded: CorrespondenceGame get() = if (pending != null && userPending == null) copy(pending = null) else this

    /** Whether a Rating may ever count this Game: never one from a Contact Invite, nor its rematches (protocol.md "Ratings and Contacts"). */
    val mayBeRated: Boolean get() = origin != Origin.CONTACT

    /** The protocol major the Game is pinned to; the file holds only Games whose version was checked. */
    val major: Major get() = checkNotNull(Major.of(v)) { "a Game of protocol $v" }

    /** [entries] replayed through the rules core; null while waiting, or if a stored log no longer replays. */
    val log: GameLog? by lazy {
        val started = startedAt ?: return@lazy null
        (GameLog.replay(gameId, started, daysPerMove, major, entries, ranOut) as? Verdict.Accepted)?.log
    }

    /**
     * When the side to move's time runs out, in the Relay's time: the log's own Deadline, or the later
     * one the Relay reported for this same Move (Outage Grace, v2). Null while waiting or once over.
     */
    val deadline: Long?
        get() {
            val log = log ?: return null
            val own = log.deadline ?: return null
            val reported = relayDeadline?.takeIf { it.ply == log.game.ply }?.at ?: return own
            return maxOf(own, reported)
        }

    val stage: Stage
        get() = when {
            startedAt == null -> Stage.WAITING
            log?.closed == true -> Stage.OVER
            else -> Stage.ACTIVE
        }

    /**
     * Whether an entry or a cancel (PV81) of the user's waits to send ("Saved · will send", PV41), on the board
     * and in the list alike. The phone's own report of a time loss (PV36), which the user never made, doesn't
     * count: the screen shows the Result while it waits.
     */
    val unsent: Boolean get() = cancelling || userPending != null && pending?.entryKind != EntryKind.TIME_RESULT

    /** Whether the user is to move: the Game is played, nothing is waiting to send, and nothing stopped it. */
    val yourMove: Boolean
        get() = halt == null && userPending == null && !cancelling && stage == Stage.ACTIVE && log?.game?.position?.sideToMove == seat.side

    /**
     * Whether the Game waits on the other Seat: its invite, its Move, or its answer to the user's
     * rematch offer. A background poll runs only while some Game does (C2).
     */
    val waitingOnOpponent: Boolean
        get() = halt == null && when (stage) {
            Stage.WAITING -> invite?.cancelling != true
            Stage.ACTIVE -> log?.game?.position?.sideToMove != seat.side
            Stage.OVER -> log?.rematch?.let { it.offeredBy == seat.side && it.accepted == null } == true
        }

    /**
     * Counts toward the cap of five (E7, F9): an open invite (a rematch offer's included) or a Game being
     * played. A Game the Opponent cancelled (PV81), or a Contact Invite whose Seat was lost, holds none: nothing more can come of it (PV79).
     */
    val takesASlot: Boolean
        get() = !hidden && stage != Stage.OVER && halt?.reason != HaltReason.GONE && halt?.reason != HaltReason.CANCELLED && !(halt?.reason == HaltReason.SEAT_LOST && contactInvite != null && stage == Stage.WAITING)

    /**
     * Hide game is offered (PV96): the Game is finished, and not stopped as "Update Chess", which an
     * update lifts (V6). A Game stopped before its end has Remove game instead ([removable], PV101).
     */
    val hideable: Boolean
        get() = stage == Stage.OVER && halt?.reason != HaltReason.NEEDS_UPDATE

    /**
     * A Game stopped before its end by anything but "Update Chess" (PV101): Remove game deletes it, and it
     * leaves Chess by itself at [leavesAt]. It was never in History, which lists finished Games only.
     */
    val removable: Boolean
        get() = halt != null && halt.reason != HaltReason.NEEDS_UPDATE && stage != Stage.OVER

    /** When a [removable] Game leaves Chess by itself: [STOPPED_KEPT_MS] after it stopped (PV101). */
    val leavesAt: Long?
        get() = halt?.stoppedAt?.takeIf { removable }?.plus(STOPPED_KEPT_MS)

    /** This phone's invite to a Contact, still at its id(n) on the Relay: waiting, its Seat not lost (PV79). */
    val isOwnContactInvite: Boolean
        get() = stage == Stage.WAITING && contactInvite != null && halt?.reason != HaltReason.SEAT_LOST

    /**
     * When the user may cancel this Game (PV81), in the Relay's time, or null when they never may: a
     * started v2 or v3 Game, its log open and holding no Move, nothing of the user's waiting to send,
     * no cancel already saved and nothing stopping it. Unrated, at once; rated, never for White, and
     * for Black once the shorter of 24 hours and half of White's first-move time has passed since
     * the start (owner ruling, 2026-12-09).
     */
    val cancelOpensAt: Long?
        get() {
            val started = startedAt ?: return null
            val log = log ?: return null
            if (halt != null || cancelling || userPending != null || major == Major.V1) return null
            if (log.closed || entries.any { it.entryKind == EntryKind.MOVE }) return null
            if (!rated) return started
            if (seat.side == Side.WHITE) return null
            return started + minOf(Protocol.DAY_MS, daysPerMove * Protocol.DAY_MS / 2)
        }

    /** Whether "Cancel game" is open at the Relay time [now]: from [cancelOpensAt], and before the Deadline the board shows. */
    fun canCancel(now: Long): Boolean {
        val opens = cancelOpensAt ?: return false
        val deadline = deadline ?: return false
        return now in opens until deadline
    }

    /**
     * Stopped (CONTEXT.md): nothing more is sent or accepted for this Game, for [halt]'s reason (Out of
     * Sync, Update Chess, deleted, Seat lost, cancelled by the Opponent).
     */
    val stopped: Boolean get() = halt != null

    override fun toString() = "CorrespondenceGame($gameId, $seat, $stage, ${entries.size} entries, pending=${pending?.kind}, halt=${halt?.reason})"
}

/** A Deadline the Relay reported ([at]) while the Game stood at [ply]: it holds until the next Move. */
@Serializable
data class RelayDeadline(val at: Long, val ply: Int)

/**
 * This phone's Ticket for Find an opponent (v2): the seat secret it chose, saved before the request
 * is sent (W9) so a retry after a lost response finds the same Ticket, and the days per Move asked
 * for. [expiresAt] is null until the Relay has answered once. A Ticket holds a slot of the five (E7)
 * until it is matched, cancelled or expired.
 */
@Serializable
data class OpenTicket(
    val secret: String,
    val daysPerMove: Int,
    val expiresAt: Long? = null,
    /** A cancel was asked for and the Relay hasn't confirmed it. */
    val cancelling: Boolean = false,
    /** The Relay no longer has it (7 days without an opponent): shown once as "No opponent found", holds no slot. */
    val expired: Boolean = false,
    /**
     * 2.1 (PV61): the days per Move at which, by the Relay's last answer, an older Ticket waits, in
     * the Relay's offer order (the longest wait first; owner, 2026-12-08). A reading of that moment:
     * the Ticket there may be gone by the time the user answers.
     */
    val waitingDays: List<Int> = emptyList(),
    /**
     * A Switch the user asked for, to these days per Move, saved before it is sent (W9) and sent again
     * until the Relay answers.
     */
    val switchingTo: Int? = null,
    /**
     * The days per Move of every Switch saved for this Ticket that the Relay hasn't refused as
     * `no_ticket_waiting`: once saved it may have reached the Relay and paired, whatever answer
     * came back or didn't, so a match at these days is this Ticket's Game until the Ticket ends.
     */
    val switchesAsked: List<Int> = emptyList(),
    /** The days per Move whose Switch Find an opponent has shown for this Ticket, on screen: no longer news (PV61). */
    val shownDays: List<Int> = emptyList(),
) {
    /** The days per Move a match of this Ticket may have: its own, and every Switch that may have paired it. */
    val matchDays: List<Int> get() = (listOf(daysPerMove) + listOfNotNull(switchingTo) + switchesAsked).distinct()

    /** Still asking the Relay. A matched Ticket is gone: its Game row, with the Ticket's secret as its seat secret, replaces it. */
    val open: Boolean get() = !expired

    /** Sent and not yet acknowledged, a cancel not yet confirmed, or a Switch not yet answered: "Saved · will send" (W9, PV41). */
    val unsent: Boolean get() = open && (expiresAt == null || cancelling || switchingTo != null)

    /**
     * The one Switch to propose now (PV61), or null: the first of [waitingDays] at other days, in the
     * Relay's offer order. The phone keeps no order of its own, and NO only means "not now" (owner,
     * 2026-12-08). Only while the Ticket waits with nothing left to send.
     */
    val switchDays: Int?
        get() = if (!open || unsent) null
        else waitingDays.firstOrNull { it != daysPerMove }

    /**
     * [switchDays] while Find an opponent hasn't shown it: the Ticket's Unseen News (PV61). The page
     * shows only that one, so a Switch behind it is news once it comes to the head.
     */
    val newOffer: Int? get() = switchDays?.takeUnless { it in shownDays }

    override fun toString() =
        "OpenTicket($daysPerMove, expiresAt=$expiresAt, cancelling=$cancelling, expired=$expired, waiting=$waitingDays, switchingTo=$switchingTo, asked=$switchesAsked, shown=$shownDays)"
}

/**
 * A Seat this phone is taking but the Relay hasn't confirmed (W9): the redeem of an Invite Code, or
 * the join of a rematch Game ([gameId] and [joinToken], for the Game [rematchOf]). [secret] is the
 * seat secret the phone chose, saved before the request is sent, so every retry sends the same one
 * and a lost response never loses the Seat. It holds a slot of the five (E7) until the Relay answers.
 */
@Serializable
data class PendingSeat(
    val secret: String,
    val label: String,
    /** The Invite Code, canonical, for a redeem. */
    val code: String? = null,
    val gameId: String? = null,
    val joinToken: String? = null,
    val rematchOf: String? = null,
    /** The Relay gave the Seat, on a Time Control this Chess doesn't know: kept for the same redeem after an update. */
    val needsUpdate: Boolean = false,
    /** A Contact Invite's redeem: its id, id(n), and the Contact it came from (or, for a rematch, its old Game's). */
    val contactInvite: String? = null,
    val contactId: String? = null,
    /**
     * A yes being taken back (PV79): the redeem may have reached the Relay with its answer lost, so
     * [Correspondence.syncAll] reads id(n) first, and only an invite gone takes the Seat again.
     */
    val withdrawing: Boolean = false,
    /** A rematch's old Game's origin and chain, kept here in case that Game is forgotten before the Seat is taken. */
    val origin: Origin? = null,
    val chain: String? = null,
) {
    override fun toString() = "PendingSeat(${code ?: gameId ?: "contact"})"
}

/** How long a stopped Game stays on the phone before it leaves by itself (PV101). */
const val STOPPED_KEPT_MS = 48 * 3_600_000L
