package com.yarosz.chess.correspondence

import com.yarosz.chess.UiCopy
import com.yarosz.chess.relay.Append
import com.yarosz.chess.relay.EntryKind
import com.yarosz.chess.relay.ErrorCode
import com.yarosz.chess.relay.GameView
import com.yarosz.chess.relay.InviteCodes
import com.yarosz.chess.relay.InviteKind
import com.yarosz.chess.relay.LiveTicket
import com.yarosz.chess.relay.LogEntry
import com.yarosz.chess.relay.Major
import com.yarosz.chess.relay.Protocol
import com.yarosz.chess.relay.RelayClient
import com.yarosz.chess.relay.RelayError
import com.yarosz.chess.relay.RelayReply
import com.yarosz.chess.relay.Redeemed
import com.yarosz.chess.relay.RematchRef
import com.yarosz.chess.relay.SeatSecrets
import com.yarosz.chess.relay.SyncItem
import com.yarosz.chess.relay.Ticket
import com.yarosz.chess.relay.TimeControl
import com.yarosz.chess.rules.LostOnTime
import com.yarosz.chess.rules.Move
import com.yarosz.chess.rules.Side
import java.io.IOException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What happened to one of the user's requests. */
sealed interface Delivery {
    /** The Relay confirmed it. [game] is the Game now, or null when its row went away (a cancelled invite). */
    data class Done(val game: CorrespondenceGame?) : Delivery

    /** Saved on the phone, not yet confirmed: "waiting to send" (C8). [Correspondence.syncAll] sends it. */
    data class Queued(val game: CorrespondenceGame) : Delivery

    /** Nothing changed on the Relay, for [reason]. */
    data class Refused(val reason: Refusal, val game: CorrespondenceGame? = null) : Delivery
}

enum class Refusal {
    /** The rules or the protocol don't allow it now; the phone didn't send it. */
    NOT_ALLOWED,

    /** Five slots used already ([Correspondence.slotsUsed], E7, F9, PV77). */
    CAP_REACHED,
    NO_SUCH_GAME,

    /** The Game is stopped ([CorrespondenceGame.halt]). */
    HALTED,

    /** The text can't be an Invite Code. */
    BAD_CODE,
    INVITE_NOT_FOUND,
    INVITE_USED,

    /** A cancel came too late: the friend already took the Seat, and the row is now the Game (G2). */
    ALREADY_REDEEMED,
    RATE_LIMITED,

    /** "Update Chess to continue this game" (E9, R6). */
    NEEDS_UPDATE,

    /** It needs the Relay's answer and none came. Nothing is queued; try again. */
    OFFLINE,

    /** The log moved on before the entry was stored, and it no longer made sense (C8); [CorrespondenceGame.rolledBack] holds it. */
    ROLLED_BACK,

    /** The Referee refused the entry (protocol 3.1): rolled back at once, [CorrespondenceGame.refused] holds it. */
    REFEREE,

    /** A timeout claim before the deadline, by the phone's estimate or the Relay's clock. */
    TOO_EARLY,

    /** The phone couldn't write its file, so nothing was sent. */
    NOT_SAVED,

    /** v2: the Deadline had passed when the entry arrived (`time_up`); the Game is lost on time, as its state shows. */
    TIME_UP,

    /** A cancel came after White's first Move was stored: the Game goes on (PV81). */
    MOVE_PLAYED,

    /** Black's cancel of a rated Game before it opens ([CorrespondenceGame.cancelOpensAt]). */
    CANCEL_TOO_EARLY,

    /** The Relay is older than 3.5 and can't cancel a Game; the Game is kept. */
    CANCEL_UNAVAILABLE,

    /** Find an opponent: the Ticket expired with no opponent (7 days). */
    TICKET_EXPIRED,

    /** A cancel of Find an opponent came too late: the Matchmaker had paired the Ticket, and it is now a Game. */
    ALREADY_MATCHED,

    /** The Matchmaker holds as many Tickets as it takes. */
    MATCHMAKER_FULL,

    /** A Switch came too late: no older Ticket waits at those days any more, and the Ticket still waits at its own (PV61). */
    NO_TICKET_WAITING,

    /** The Contact offer was not sent: the Relay refused its key (one before 3.2), so the player may offer again later (PV70). */
    OFFER_NOT_SENT,
}

/**
 * What [Correspondence.syncAll] did, for the background job that runs it and the home screen
 * (C2, D6). [changed] lists the Games whose state changed.
 */
data class SyncReport(
    val changed: List<String>,
    /** An entry is still waiting to send, or the Relay didn't answer: the job asks to run again (LightJobResult.Retry). */
    val retry: Boolean,
    /** Some Game waits on the other Seat: keep the periodic poll scheduled (C2). */
    val waitingOnOpponent: Boolean,
    /** "Your move: N" (C2, D6). */
    val yourMove: Int,
)

/**
 * The phone's side of every Correspondence Game (ADR 0002, protocol/protocol.md "What the phone does
 * with this"): invites, the user's entries, and syncing with the Relay. Pure Kotlin over a
 * [RelayClient] and a [CorrespondenceStore]; no UI, no Android.
 *
 * - Every change is saved before anything is sent (C8), so a kill at any moment leaves either the
 *   old state or the new one with its entry pending, and a pending entry is re-sent as is: the
 *   Relay's idempotent retry answers a repeat of a stored entry with that entry.
 * - Every entry that arrives, and every one the user makes, is checked by [GameLog] with the rules
 *   core. One the core or the protocol refuses stops the Game as "Out of sync" (C5) and is never
 *   added to the log; the phone derives every Result itself, timeouts included.
 * - One pending entry per Game (C8). If the log moved on before it was stored (`seq_conflict`, or
 *   a refusal whose cause a fresh read shows), the phone replays the new entries and drafts the
 *   entry again at the new place, or rolls it back when it no longer makes sense. A pending Move is
 *   also rolled back when the other Seat offered a draw in the meantime, so the user sees the offer
 *   before their Move declines it (decision log "v3 PR 1").
 * - Every operation holds one lock, so the screen and a background sync never interleave. Hold one
 *   instance per process over one file (like EngineHost.shared).
 *
 * - Every request goes through `/v3/` (protocol.md "Versions in v3"), and every Game keeps the pin
 *   the Relay gave it (E9): a v1 Game an older Chess created keeps its claim and late Moves (R3); a v2
 *   or v3 Game is ended on time by the Relay ([GameLog.timeUp]). The phone never chooses a new Game's
 *   pin: a new Game gets the Relay's default, and a rematch asks for its old Game's (PV32, PV65), but
 *   a v1 Game's, which the Relay no longer creates, gets the default too. A redeem or a join seats a
 *   Game of any pin.
 * - Find an opponent (v2) is one [OpenTicket], saved before it is sent (W9), read with the Games, and
 *   turned into a Game once the Matchmaker pairs it.
 *
 * [clock] is this phone's clock. The phone's only use of it is to estimate the Relay's time (from
 * the offset seen at the last response) for a v1 claim button and time left; the Relay's serverTime
 * stamps decide every timeout (C2).
 */
class Correspondence(
    private val relay: RelayClient,
    private val store: CorrespondenceStore,
    /** This Tool's version, recorded in every "Update Chess" stop ([Halt.toolVersion]). */
    private val toolVersion: String = UiCopy.VERSION,
    /** A fresh key pair for each Contact offer (PV70). */
    private val newKeys: () -> ContactKeys = ContactCrypto::newKeyPair,
    /**
     * Fax numbers are on (PV79: the beta switch's [com.yarosz.chess.BetaFeature.FAX_NUMBERS]), asked at
     * each use. Off, the phone sends exactly what it sent before Contacts; what the file holds stays.
     */
    private val faxNumbers: () -> Boolean = { false },
    /** With fax numbers on, a code's Game offers a Contact once started (PV79); off in the tests of other Contact rules. */
    private val autoOffer: Boolean = true,
    /** Where finished Games go once nothing more can happen to them (PV97); null keeps them all in [store]. */
    private val history: HistoryStore? = null,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val mutex = Mutex()

    /** `history.json` as read; null when there is no [history] or its file is there but doesn't read (kept as it is, PV97). */
    @Volatile
    private var historyData: HistoryData? = history?.load()

    /**
     * The saved Games, with every "Update Chess" stop lifted that another version of the Tool
     * recorded, or that has no version (V6). The next [syncAll] reads those Games again and sends
     * their Pending Entry (V7 applies as usual); a Game this version still can't read stops again,
     * recorded with this version, and a Game hidden while stopped comes back (PV101). Every other stop
     * stays. The file changes with the next save.
     *
     * A stop saved before [Halt.stoppedAt] counts from now, saved at once so a relaunch never restarts
     * its 48 h; a stopped Game past its 48 h is deleted (PV101).
     */
    @Volatile
    private var data: CorrespondenceData = (store.load() ?: CorrespondenceData()).let { saved ->
        val now = clock() + saved.clockOffset
        val stamped = saved.copy(games = saved.games.map { stamped(it, now) })
        if (stamped != saved) store.save(stamped)
        // A Game in both files was moved to History and the phone stopped before the second save (PV97).
        val loaded = stamped.copy(games = stamped.games.filter { it.gameId !in historyData?.ids.orEmpty() }.map { if (it.halt?.let(::liftedHere) == true) it.copy(halt = null, hidden = false) else it })
        expired(loaded, now)
    }

    /** The finished online Games moved to History (PV97), newest first. */
    val finished: List<HistoryRecord> get() = historyData?.games.orEmpty()

    private fun liftedHere(halt: Halt): Boolean = halt.reason == HaltReason.NEEDS_UPDATE && halt.toolVersion != toolVersion

    private fun stamped(game: CorrespondenceGame, now: Long): CorrespondenceGame {
        val halt = game.halt ?: return game
        if (halt.stoppedAt != null || halt.reason == HaltReason.NEEDS_UPDATE) return game
        return game.copy(halt = halt.copy(stoppedAt = now))
    }

    /** [data] without the stopped Games whose 48 h are over (PV101), saved when that drops one. */
    private fun expired(data: CorrespondenceData, now: Long): CorrespondenceData {
        val gone = data.games.filter { game -> game.leavesAt?.let { now >= it } == true }
        if (gone.isEmpty()) return data
        return gone.fold(data) { d, g -> d.without(g.gameId) }.also(store::save)
    }

    /**
     * The Games, and below the Seats being taken: with fax numbers off (PV79) a Contact Invite not yet
     * started and a yes to one saved offline are hidden, shown nowhere and counted in no slot, as their
     * Contacts are; they come back with fax numbers.
     */
    val games: List<CorrespondenceGame>
        get() {
            val now = serverNow()
            val kept = data.games.filterNot { game -> game.leavesAt?.let { now >= it } == true }
            return if (faxNumbers()) kept else kept.filterNot { it.contactInvite != null && it.stage == Stage.WAITING }
        }

    /** Seats being taken that the Relay hasn't confirmed yet (W9). */
    val seats: List<PendingSeat> get() = data.seats.filter { !it.withdrawing && (faxNumbers() || it.contactInvite == null) }

    /** Find an opponent's Ticket, waiting, being cancelled, or expired; null when there is none. */
    val ticket: OpenTicket? get() = data.ticket

    /** Whether the one-time notice that online Games are public has been shown (PV1). */
    val noticeShown: Boolean get() = data.noticeVersion >= NOTICE_VERSION

    fun game(gameId: String): CorrespondenceGame? = data.game(gameId)

    /** This phone's Contacts (PV70). */
    val contacts: List<Contact> get() = if (faxNumbers()) data.contacts else emptyList()

    val faxNumbersOn: Boolean get() = faxNumbers()

    /**
     * Whether the Relay serves the cancel (PV81): its last `/health` said protocol 3.5 or later. Unknown
     * until one answers, and false again after a rollback below 3.5.
     */
    val cancelServed: Boolean get() = Protocol.atLeast(data.relayProtocol, 3, 5)

    /** What [gameId]'s "Play again sometime" shows. */
    fun playAgain(gameId: String): PlayAgain =
        data.game(gameId)?.takeIf { faxNumbers() }?.let { Contacts.playAgain(data, it, serverNow()) } ?: PlayAgain.NOT_AVAILABLE

    /** Every Game's [PlayAgain], for the screens. */
    fun playAgain(): Map<String, PlayAgain> =
        if (!faxNumbers()) emptyMap() else data.let { d -> serverNow().let { now -> d.games.associate { it.gameId to Contacts.playAgain(d, it, now) } } }

    /** Every Game's chain's [ExchangeAsk], for the screens. */
    fun exchangeAsked(): Map<String, ExchangeAsk> = data.let { d -> d.games.associate { it.gameId to (d.exchangeAsked[Contacts.chainOf(it)] ?: ExchangeAsk.NONE) } }

    /** The phone's estimate of the Relay's clock now. */
    fun serverNow(): Long = clock() + data.clockOffset

    // ---- Invites (C3, G2) --------------------------------------------------------------------

    /** A new Game with the user on [side], passed to a friend by Invite Code. Needs the Relay. */
    suspend fun createInvite(side: Side, daysPerMove: Int = Protocol.DEFAULT_DAYS_PER_MOVE): Delivery = locked {
        require(daysPerMove in Protocol.DAYS_PER_MOVE) { "days per Move is 1, 3 or 7" }
        if (slotsFull()) return@locked Delivery.Refused(Refusal.CAP_REACHED)
        when (val reply = relay.create(side, TimeControl.Correspondence(daysPerMove), InviteKind.CODE)) {
            is RelayReply.Ok -> {
                val created = reply.value
                heard(created.serverTime)
                if (Major.of(created.v) == null) return@locked Delivery.Refused(Refusal.NEEDS_UPDATE)
                val code = checkNotNull(created.inviteCode?.let(InviteCodes::normalize))
                val game = CorrespondenceGame(
                    created.gameId, Seat(created.side, created.seatSecret), created.v, daysPerMove,
                    label = code.take(LABEL_LENGTH), invite = OpenInvite(code, created.inviteExpiresAt), serverTime = created.serverTime,
                    origin = Origin.CODE, chain = created.gameId,
                )
                save(data.with(game))
                Delivery.Done(game)
            }
            is RelayReply.Refused -> Delivery.Refused(refusal(reply.error))
            is RelayReply.Unreachable -> Delivery.Refused(Refusal.OFFLINE)
        }
    }

    /**
     * Takes the other Seat with a friend's Invite Code, as typed. Needs the Relay. The seat secret is
     * this phone's own (W9), saved before the request: with no answer the redeem is kept as a
     * [PendingSeat], and the next try (the user's, or [syncAll]'s) sends the same secret, which the
     * Relay answers with the same Seat if it had already given it.
     */
    suspend fun redeemInvite(typed: String): Delivery = locked {
        val code = InviteCodes.normalize(typed) ?: return@locked Delivery.Refused(Refusal.BAD_CODE)
        if (data.games.any { it.invite?.code == code }) return@locked Delivery.Refused(Refusal.NOT_ALLOWED)
        val seat = data.seats.firstOrNull { it.code == code } ?: run {
            if (slotsFull()) return@locked Delivery.Refused(Refusal.CAP_REACHED)
            PendingSeat(SeatSecrets.fresh(), label = code.take(LABEL_LENGTH), code = code).also { save(data.withSeat(it)) }
        }
        takeSeat(seat)
    }

    /**
     * Cancels the user's open invite (G2). The row, and its slot, go only once the Relay confirms;
     * offline, the cancel is queued. If the friend redeemed it first, the row becomes the Game.
     */
    suspend fun cancelInvite(gameId: String): Delivery = locked {
        val game = data.game(gameId) ?: return@locked Delivery.Refused(Refusal.NO_SUCH_GAME)
        val invite = game.invite
        if (invite == null || game.stage != Stage.WAITING || game.contactInvite != null && !faxNumbers()) return@locked Delivery.Refused(Refusal.NOT_ALLOWED, game)
        save(data.with(game.copy(invite = invite.copy(cancelling = true))))
        sendCancel(gameId)
    }

    /**
     * Cancels a started Game before White's first Move (PV81), for both Seats: no Result, no History,
     * and its slot goes once the Relay confirms. Saved before it is sent (W9); offline, it is queued
     * and [syncAll] sends it again. If White's Move was stored first, the Game goes on
     * ([Refusal.MOVE_PLAYED]).
     */
    suspend fun cancelGame(gameId: String): Delivery = locked {
        val game = data.game(gameId) ?: return@locked Delivery.Refused(Refusal.NO_SUCH_GAME)
        if (!game.canCancel(serverNow())) return@locked Delivery.Refused(Refusal.NOT_ALLOWED, game)
        save(data.with(game.copy(cancelling = true)))
        sendGameCancel(gameId)
    }

    /**
     * Takes a finished Game off Play online (PV96), unless "Update Chess" stopped it. Nothing is dropped:
     * History keeps it, and the Relay deletes the Game on its own (C6).
     */
    suspend fun hide(gameId: String): Delivery = locked {
        val game = data.game(gameId) ?: return@locked Delivery.Refused(Refusal.NO_SUCH_GAME)
        if (!game.hideable) return@locked Delivery.Refused(Refusal.NOT_ALLOWED, game)
        val hidden = game.copy(hidden = true)
        save(data.with(hidden))
        Delivery.Done(hidden)
    }

    /** Remove game (PV101): deletes a Game stopped before its end, at once. It was never in History. */
    suspend fun remove(gameId: String): Delivery = locked {
        val game = data.game(gameId) ?: return@locked Delivery.Refused(Refusal.NO_SUCH_GAME)
        if (!game.removable) return@locked Delivery.Refused(Refusal.NOT_ALLOWED, game)
        save(data.without(gameId))
        Delivery.Done(null)
    }

    /**
     * Renames the opponent (the Opponent Label, F11): on this phone only, never sent. Spaces are
     * collapsed and the name cut to [MAX_LABEL] characters; a blank name changes nothing.
     */
    suspend fun rename(gameId: String, label: String): Delivery = locked {
        val game = data.game(gameId) ?: return@locked Delivery.Refused(Refusal.NO_SUCH_GAME)
        val name = label.trim().replace(Regex("\\s+"), " ").take(MAX_LABEL)
        if (name.isEmpty()) return@locked Delivery.Refused(Refusal.NOT_ALLOWED, game)
        val next = game.copy(label = name)
        save(data.with(next))
        Delivery.Done(next)
    }

    // ---- The user's entries (C4, R1, C2) -----------------------------------------------------

    /**
     * Plays [move], checked by the rules core, and sends it. With [offerDraw] ("Send and offer draw",
     * W2) a draw offer is held on the phone and sent once the Move is stored.
     */
    suspend fun play(gameId: String, move: Move, offerDraw: Boolean = false): Delivery =
        locked { appendOwn(gameId, EntryKind.MOVE, move = move, holdOffer = offerDraw) }

    /** Offers a draw, FIDE style: after the user's own Move, before the other Seat's reply (G3, R1). */
    suspend fun offerDraw(gameId: String): Delivery = locked { appendOwn(gameId, EntryKind.DRAW_OFFER) }

    suspend fun acceptDraw(gameId: String): Delivery = locked { appendOwn(gameId, EntryKind.DRAW_ACCEPT) }

    suspend fun declineDraw(gameId: String): Delivery = locked { appendOwn(gameId, EntryKind.DRAW_DECLINE) }

    suspend fun resign(gameId: String): Delivery = locked { appendOwn(gameId, EntryKind.RESIGN) }

    /** Claims a win on time in a v1 Game: one tap, never automatic, once the deadline has passed (C2, R3). A v2 Game has no claim. */
    suspend fun claimTimeout(gameId: String): Delivery = locked { appendOwn(gameId, EntryKind.CLAIM) }

    // ---- Rematch (E8, F9) --------------------------------------------------------------------

    /**
     * Offers a rematch of a Game that is over: creates the new Game (the user takes the other Side,
     * same days per Move) with a join token, and appends the offer to the old log. Needs the Relay
     * for the new Game; the offer itself can wait to send. If the other Seat offered first, the new
     * Game is cancelled and the offer rolled back.
     */
    suspend fun offerRematch(gameId: String): Delivery = locked {
        sendTimeResult(gameId)
        val old = data.game(gameId)?.yielded ?: return@locked Delivery.Refused(Refusal.NO_SUCH_GAME)
        val log = old.log
        if (old.halt != null) return@locked Delivery.Refused(Refusal.HALTED, old)
        // sendTimeResult just sent the phone's Result of a Game closed on time (PV36): still pending, it got
        // no answer, so the rematch waits for it, with that request's own words (PV41).
        if (old.pending?.entryKind == EntryKind.TIME_RESULT) return@locked Delivery.Refused(Refusal.OFFLINE, old)
        if (old.pending != null || log == null || !log.closed || log.rematch != null) return@locked Delivery.Refused(Refusal.NOT_ALLOWED, old)
        if (slotsFull()) return@locked Delivery.Refused(Refusal.CAP_REACHED, old)
        val side = old.seat.side.opponent
        // A rematch keeps its Game's pin, so a pair of phones never moves to a new one (PV32). The Relay
        // creates no v1 Game, so a v1 Game's rematch asks for none and keeps the pin it gets (PV65).
        val gameV = old.major.takeIf { it != Major.V1 }?.version
        val created = when (val reply = relay.create(side, TimeControl.Correspondence(old.daysPerMove), InviteKind.TOKEN, gameV)) {
            is RelayReply.Ok -> reply.value
            is RelayReply.Refused -> return@locked Delivery.Refused(refusal(reply.error), old)
            is RelayReply.Unreachable -> return@locked Delivery.Refused(Refusal.OFFLINE, old)
        }
        heard(created.serverTime)
        val pin = Major.of(created.v)
        if (pin == null || gameV != null && pin != old.major) return@locked Delivery.Refused(Refusal.NEEDS_UPDATE, old)
        val fresh = CorrespondenceGame(
            created.gameId, Seat(created.side, created.seatSecret), created.v, old.daysPerMove,
            label = old.label, invite = OpenInvite(expiresAt = created.inviteExpiresAt), serverTime = created.serverTime, rematchOf = old.gameId,
            origin = old.origin, chain = Contacts.chainOf(old), contactId = old.contactId,
        )
        val offer = log.draft(old.seat.side, EntryKind.REMATCH_OFFER, rematch = RematchRef(created.gameId, checkNotNull(created.joinToken)))
            ?: error("a closed log without a rematch takes an offer")
        save(data.with(fresh).with(old.copy(pending = offer, rolledBack = null, refused = null)))
        val sent = flush(gameId)
        if (sent is Delivery.Refused && (sent.reason == Refusal.ROLLED_BACK || sent.reason == Refusal.REFEREE)) {
            data.game(created.gameId)?.let { save(data.with(it.copy(invite = it.invite?.copy(cancelling = true)))) }
            sendCancel(created.gameId)
        }
        sent
    }

    /** Accepts the other Seat's rematch offer: takes the new Game's Seat, then answers in the old log. Needs the Relay. */
    suspend fun acceptRematch(gameId: String): Delivery = locked {
        sendTimeResult(gameId)
        val old = data.game(gameId)?.yielded ?: return@locked Delivery.Refused(Refusal.NO_SUCH_GAME)
        if (old.halt != null) return@locked Delivery.Refused(Refusal.HALTED, old)
        if (old.pending?.entryKind == EntryKind.TIME_RESULT) return@locked Delivery.Refused(Refusal.OFFLINE, old)
        val log = old.log ?: return@locked Delivery.Refused(Refusal.NOT_ALLOWED, old)
        val rematch = log.rematch
        if (old.pending != null || rematch == null || rematch.offeredBy == old.seat.side || rematch.accepted != null) {
            return@locked Delivery.Refused(Refusal.NOT_ALLOWED, old)
        }
        log.draft(old.seat.side, EntryKind.REMATCH_ACCEPT) ?: return@locked Delivery.Refused(Refusal.NOT_ALLOWED, old)
        val seat = data.seats.firstOrNull { it.gameId == rematch.ref.gameId } ?: run {
            if (slotsFull()) return@locked Delivery.Refused(Refusal.CAP_REACHED, old)
            PendingSeat(
                SeatSecrets.fresh(), old.label, gameId = rematch.ref.gameId, joinToken = rematch.ref.joinToken, rematchOf = old.gameId,
                contactId = old.contactId, origin = old.origin, chain = Contacts.chainOf(old),
            ).also { save(data.withSeat(it)) }
        }
        when (val taken = takeSeat(seat)) {
            is Delivery.Refused -> taken.copy(game = data.game(gameId))
            else -> taken
        }
    }

    /**
     * Declines the other Seat's rematch offer. Not while an Accept is taking the new Game's Seat
     * (PV96): that join may already be stored, and a decline after it would leave a started rematch
     * whose old log says declined.
     */
    suspend fun declineRematch(gameId: String): Delivery = locked {
        val offered = data.game(gameId)?.log?.rematch?.ref?.gameId
        if (offered != null && data.seats.any { it.gameId == offered }) return@locked Delivery.Refused(Refusal.NOT_ALLOWED, data.game(gameId))
        appendOwn(gameId, EntryKind.REMATCH_DECLINE)
    }

    // ---- Contacts (protocol v3.2, PV70) -------------------------------------------------------

    /**
     * "Play again sometime": offers a Contact from [gameId]. A fresh key pair is saved with the offer
     * before anything is sent; the offer is the Pending Entry once no other entry waits, and is sent
     * as one (C8). [Refusal.OFFER_NOT_SENT] when a Relay before 3.2 refused the key.
     */
    suspend fun offerContact(gameId: String): Delivery = locked {
        if (!faxNumbers()) return@locked Delivery.Refused(Refusal.NOT_ALLOWED)
        val game = data.game(gameId) ?: return@locked Delivery.Refused(Refusal.NO_SUCH_GAME)
        if (Contacts.playAgain(data, game, serverNow()).let { it != PlayAgain.CAN_OFFER && it != PlayAgain.THEY_OFFERED }) {
            return@locked Delivery.Refused(Refusal.NOT_ALLOWED, game)
        }
        val chain = Contacts.chainOf(game)
        save(data.with(Contacts.offered(game, newKeys())).copy(offeredChains = (data.offeredChains + chain).distinct()))
        val sent = if (data.game(gameId)?.pending?.entryKind == EntryKind.CONTACT_OFFER) flush(gameId) else Delivery.Done(data.game(gameId))
        val now = data.game(gameId)
        when {
            now?.exchange?.own == OwnOffer.NOT_SENT -> Delivery.Refused(Refusal.OFFER_NOT_SENT, now)
            sent is Delivery.Queued -> sent
            now == null -> Delivery.Done(null)
            now.pending?.entryKind == EntryKind.CONTACT_OFFER -> Delivery.Queued(now)
            else -> Delivery.Done(now)
        }
    }

    /**
     * Invites [contactId] to a Game with the user on [side]: opens its invite at id(n), with a seat
     * secret saved before the open is sent (W9). With no answer the open stays saved and [syncAll]
     * sends it again. If the other phone invited first (`invite_used`), its invite shows instead.
     */
    suspend fun inviteContact(contactId: String, side: Side, daysPerMove: Int = Protocol.DEFAULT_DAYS_PER_MOVE): Delivery = locked {
        if (!faxNumbers()) return@locked Delivery.Refused(Refusal.NOT_ALLOWED)
        require(daysPerMove in Protocol.DAYS_PER_MOVE) { "days per Move is 1, 3 or 7" }
        // An incoming invite past its expiry holds id(n) until a read finds it gone: read it first.
        if (data.contact(contactId)?.incoming?.let { it.expiresAt <= serverNow() } == true && !readContactInvite(contactId)) {
            return@locked Delivery.Refused(Refusal.OFFLINE)
        }
        val contact = data.contact(contactId) ?: return@locked Delivery.Refused(Refusal.NOT_ALLOWED)
        if (contact.opening != null || contact.incoming != null || ownInvite(contact) != null) return@locked Delivery.Refused(Refusal.NOT_ALLOWED)
        if (slotsFull()) return@locked Delivery.Refused(Refusal.CAP_REACHED)
        save(data.with(contact.copy(opening = ContactOpening(contact.n, SeatSecrets.fresh(), side, daysPerMove), unanswered = false)))
        sendOpening(contactId)
    }

    /** Cancels this phone's open invite to [contactId] (G2): as an Invite Code's cancel. */
    suspend fun cancelContactInvite(contactId: String): Delivery = locked {
        if (!faxNumbers()) return@locked Delivery.Refused(Refusal.NOT_ALLOWED)
        if (data.contact(contactId)?.opening?.withdrawing == false) sendOpening(contactId)
        val contact = data.contact(contactId) ?: return@locked Delivery.Refused(Refusal.NOT_ALLOWED)
        if (contact.opening != null) return@locked Delivery.Refused(Refusal.OFFLINE)
        val game = ownInvite(contact) ?: return@locked Delivery.Refused(Refusal.NOT_ALLOWED)
        save(data.with(game.copy(invite = game.invite?.copy(cancelling = true))))
        sendCancel(game.gameId)
    }

    /**
     * The player's yes to [contactId]'s invite: takes its Seat with a seat secret saved first (W9).
     * A phone never redeems one by itself. The Game is saved with `n` moved, in one save.
     */
    suspend fun acceptContactInvite(contactId: String): Delivery = locked {
        if (!faxNumbers()) return@locked Delivery.Refused(Refusal.NOT_ALLOWED)
        val contact = data.contact(contactId) ?: return@locked Delivery.Refused(Refusal.NOT_ALLOWED)
        val incoming = contact.incoming ?: return@locked Delivery.Refused(Refusal.INVITE_NOT_FOUND)
        if (incoming.daysPerMove == null) return@locked Delivery.Refused(Refusal.NEEDS_UPDATE)
        val id = contact.inviteId
        val seat = data.seats.firstOrNull { it.contactInvite == id }?.let { old ->
            old.copy(withdrawing = false).also { if (old.withdrawing) save(data.copy(seats = data.seats.map { s -> if (s == old) it else s })) }
        } ?: run {
            if (slotsFull()) return@locked Delivery.Refused(Refusal.CAP_REACHED)
            PendingSeat(SeatSecrets.fresh(), contact.name, contactInvite = id, contactId = contactId).also { save(data.withSeat(it)) }
        }
        takeSeat(seat)
    }

    /** Renames [contactId] on this phone only, as an Opponent Label is renamed. */
    suspend fun renameContact(contactId: String, name: String): Delivery = locked {
        val contact = data.contact(contactId) ?: return@locked Delivery.Refused(Refusal.NOT_ALLOWED)
        val clean = name.trim().replace(Regex("\\s+"), " ").take(MAX_LABEL)
        if (clean.isEmpty()) return@locked Delivery.Refused(Refusal.NOT_ALLOWED)
        val open = ownInvite(contact)
        save(data.with(contact.copy(name = clean)).let { d -> if (open != null) d.with(open.copy(label = clean)) else d })
        Delivery.Done(null)
    }

    /**
     * Deletes [contactId]: its secret and `n` go, and this phone's open invite to it is cancelled.
     * The other phone is never told. An open still unanswered is sent first, so that its Game can be
     * cancelled; with no answer nothing is deleted ([Refusal.OFFLINE]).
     */
    suspend fun deleteContact(contactId: String): Delivery = locked {
        if (!faxNumbers()) return@locked Delivery.Refused(Refusal.NOT_ALLOWED)
        when (data.contact(contactId)?.opening?.withdrawing) {
            false -> sendOpening(contactId)
            true -> withdrawOpening(contactId)
            null -> {}
        }
        val contact = data.contact(contactId) ?: return@locked Delivery.Done(null)
        if (contact.opening != null) return@locked Delivery.Refused(Refusal.OFFLINE)
        val open = ownInvite(contact)
        var next = data.copy(contacts = data.contacts.filterNot { it.id == contactId })
        if (open != null) next = next.with(open.copy(invite = open.invite?.copy(cancelling = true)))
        save(next)
        if (open != null) sendCancel(open.gameId)
        Delivery.Done(null)
    }

    /** The player said no to [contactId]'s invite: it shows no more. Nothing is sent, so the other phone is never told. */
    suspend fun declineContactInvite(contactId: String): Delivery = locked {
        val contact = data.contact(contactId)
        val incoming = contact?.incoming
        if (contact != null && incoming != null) save(data.with(contact.copy(declined = incoming.expiresAt, seen = incoming.expiresAt)))
        Delivery.Done(null)
    }

    /** [contactId]'s page showed: it is no longer new, and a lapsed invite has been said. */
    suspend fun contactShown(contactId: String): Delivery = locked {
        val contact = data.contact(contactId)
        if (contact != null && (contact.unanswered || !contact.listed)) save(data.with(contact.copy(unanswered = false, listed = true)))
        Delivery.Done(null)
    }

    /** The highest Ply [gameId]'s board has drawn at its latest Position (PV103), or null before this build drew it. */
    fun animatedPly(gameId: String): Int? = data.animatedPly[gameId]

    /** [gameId]'s board drew Ply [ply] at its latest Position (PV103): no Move up to it replays. */
    suspend fun animated(gameId: String, ply: Int): Delivery = locked {
        if (data.game(gameId) != null && (data.animatedPly[gameId] ?: -1) < ply) save(data.copy(animatedPly = data.animatedPly + (gameId to ply)))
        Delivery.Done(null)
    }

    /** [gameId]'s chain put its "Exchange fax numbers?" question [ask] to its player: no Game of the chain does again. */
    suspend fun exchangeAsked(gameId: String, ask: ExchangeAsk): Delivery = locked {
        val game = data.game(gameId) ?: return@locked Delivery.Refused(Refusal.NO_SUCH_GAME)
        val chain = Contacts.chainOf(game)
        if ((data.exchangeAsked[chain] ?: ExchangeAsk.NONE).ordinal < ask.ordinal) save(data.copy(exchangeAsked = data.exchangeAsked + (chain to ask)))
        Delivery.Done(data.game(gameId))
    }

    /**
     * Reads this phone's invite to [contactId] alone, its open sent first if it waits (the Sent page's
     * poll): taken, its Game starts; lapsed, the Contact says it wasn't answered.
     */
    suspend fun readOwnInvite(contactId: String): Delivery = locked {
        if (!faxNumbers()) return@locked Delivery.Refused(Refusal.NOT_ALLOWED)
        if (data.contact(contactId)?.opening != null) sendOpening(contactId)
        val contact = data.contact(contactId) ?: return@locked Delivery.Done(null)
        val game = ownInvite(contact)?.takeIf { it.halt == null && it.invite?.cancelling != true } ?: return@locked Delivery.Done(null)
        if (refresh(game.gameId)) Delivery.Done(data.game(game.gameId)) else Delivery.Refused(Refusal.OFFLINE, game)
    }

    /**
     * "Name them" after the player's yes in [gameId]: the Opponent Label, which the Contact takes once
     * it is made, and the Contact's name if it is made already. On this phone only.
     */
    suspend fun nameExchange(gameId: String, name: String): Delivery = locked {
        val game = data.game(gameId) ?: return@locked Delivery.Refused(Refusal.NO_SUCH_GAME)
        val clean = name.trim().replace(Regex("\\s+"), " ").take(MAX_LABEL)
        if (clean.isEmpty()) return@locked Delivery.Refused(Refusal.NOT_ALLOWED, game)
        val chain = Contacts.chainOf(game)
        val made = data.games.firstNotNullOfOrNull { g -> g.exchange?.contactId?.takeIf { Contacts.chainOf(g) == chain } }
        var next = data.with(game.copy(label = clean))
        next.contact(made ?: "")?.let { next = next.with(it.copy(name = clean)) }
        save(next)
        Delivery.Done(data.game(gameId))
    }

    /** The screens showed [contactId]'s incoming invite: it is no longer Unseen News. Nothing is sent. */
    suspend fun contactInviteShown(contactId: String): Delivery = locked {
        val contact = data.contact(contactId)
        val incoming = contact?.incoming
        if (contact != null && incoming != null && contact.seen != incoming.expiresAt) save(data.with(contact.copy(seen = incoming.expiresAt)))
        Delivery.Done(null)
    }

    // ---- Find an opponent (v2) -----------------------------------------------------------------

    /**
     * Asks the Matchmaker for an opponent at [daysPerMove]. The Ticket's secret is saved before the
     * request (W9); with no answer it stays and [syncAll] sends it again. [Delivery.Done] carries the
     * Game once paired, or null while the Ticket waits. An open Ticket is sent again as it is.
     */
    suspend fun findOpponent(daysPerMove: Int = Protocol.DEFAULT_DAYS_PER_MOVE): Delivery = locked {
        require(daysPerMove in Protocol.DAYS_PER_MOVE) { "days per Move is 1, 3 or 7" }
        val open = data.ticket?.takeIf { it.open }
        if (open == null) {
            if (slotsFull()) return@locked Delivery.Refused(Refusal.CAP_REACHED)
            save(data.copy(ticket = OpenTicket(SeatSecrets.fresh(), daysPerMove)))
        }
        sendOpenTicket()
    }

    /**
     * Reads the open Ticket, what Find an opponent on screen does every 15 seconds (PV28). It
     * never opens one: with no open Ticket it sends nothing, and while a cancel or a Switch waits it
     * sends that.
     */
    suspend fun readTicket(): Delivery = locked {
        if (data.ticket?.open != true) return@locked Delivery.Done(null)
        sendOpenTicket()
    }

    /**
     * Switches the waiting Ticket to [daysPerMove] (protocol 2.1, PV61), where an older Ticket waits:
     * the Switch is saved before it is sent (W9). [Delivery.Done] carries the Game, at [daysPerMove];
     * [Refusal.NO_TICKET_WAITING] means no one waits there any more, and the Ticket goes on waiting at
     * its own days, unchanged.
     */
    suspend fun switchTicket(daysPerMove: Int): Delivery = locked {
        val ticket = data.ticket?.takeIf { it.open && !it.cancelling && it.expiresAt != null && it.switchingTo == null }
            ?: return@locked Delivery.Refused(Refusal.NOT_ALLOWED)
        if (daysPerMove == ticket.daysPerMove || daysPerMove !in Protocol.DAYS_PER_MOVE) return@locked Delivery.Refused(Refusal.NOT_ALLOWED)
        save(data.copy(ticket = ticket.copy(switchingTo = daysPerMove, switchesAsked = (ticket.switchesAsked + daysPerMove).distinct())))
        sendSwitch()
    }

    /**
     * Find an opponent showed Ticket [secret] offering a Switch to [daysPerMove] (PV61): it is no longer
     * news. A Ticket since replaced keeps its own. Nothing is sent.
     */
    suspend fun offerShown(secret: String, daysPerMove: Int): Delivery = locked {
        val ticket = data.ticket
        if (ticket?.secret == secret && daysPerMove !in ticket.shownDays) {
            save(data.copy(ticket = ticket.copy(shownDays = ticket.shownDays + daysPerMove)))
        }
        Delivery.Done(null)
    }

    /**
     * Withdraws the Ticket. Its slot goes once the Relay confirms; offline, the cancel waits for
     * [syncAll]. If the Matchmaker paired it first, the Ticket becomes the Game ([Refusal.ALREADY_MATCHED]).
     * A Ticket that expired is just dropped: Find an opponent has shown it.
     */
    suspend fun cancelFind(): Delivery = locked {
        val ticket = data.ticket ?: return@locked Delivery.Done(null)
        if (!ticket.open) {
            save(data.copy(ticket = null))
            return@locked Delivery.Done(null)
        }
        save(data.copy(ticket = ticket.copy(cancelling = true)))
        sendTicketCancel()
    }

    /**
     * A one-use ticket for [gameId]'s live socket, as its Seat ([RelayClient.liveTicket]), or null when
     * the Game isn't on this phone. Nothing is saved, so it takes no lock: a long sync never holds up a
     * socket.
     */
    suspend fun liveTicket(gameId: String): RelayReply<LiveTicket>? {
        val game = data.game(gameId) ?: return null
        return relay.liveTicket(gameId, game.seat.secret)
    }

    /** The one-time notice that online Games are public has been shown (PV1): it never shows again. */
    suspend fun noticeSeen(): Delivery = locked {
        if (!noticeShown) save(data.copy(noticeShown = true, noticeVersion = NOTICE_VERSION))
        Delivery.Done(null)
    }

    // ---- Syncing -----------------------------------------------------------------------------

    /** Sends [gameId]'s pending entry, or its saved cancel, then reads what is new: what the Game's screen calls. */
    suspend fun sync(gameId: String): Delivery = locked {
        val held = data.game(gameId) ?: return@locked Delivery.Refused(Refusal.NO_SUCH_GAME)
        if (held.cancelling && held.halt == null) return@locked sendGameCancel(gameId)
        val sent = flush(gameId)
        if (sent is Delivery.Queued) return@locked sent
        val read = refresh(gameId)
        sendTimeResult(gameId)
        val game = data.game(gameId) ?: return@locked Delivery.Done(null)
        when {
            !read -> Delivery.Queued(game)
            sent is Delivery.Refused -> sent.copy(game = game)
            else -> Delivery.Done(game)
        }
    }

    /**
     * The background sync (C2, C8, E7): what a LightWork job runs, and what the Tool may run when it
     * opens. It never throws. In order:
     *
     * 1. Sends every queued invite cancel and every pending entry (each is safe to repeat).
     * 2. Reads every Game that can change, five per `/v3/sync` request, whatever their pins: open invites, Games being
     *    played, and Games that are over while a rematch can still come (ours unanswered, or up to
     *    [REMATCH_WINDOW_MS] after the Result). Stopped Games are not read.
     * 3. Checks and adds what arrived; cancels the new Game of a rematch offer that was declined;
     *    sends any entry that a new entry made the phone draft again.
     *
     * The job maps [SyncReport.retry] to `LightJobResult.Retry` and keeps its periodic schedule
     * (every 1 to 2 hours; LightWork's minimum is 15 minutes) only while
     * [SyncReport.waitingOnOpponent]. It can't alert the user (PLATFORM.md); the Tool shows
     * [SyncReport.yourMove] when it next opens.
     */
    suspend fun syncAll(): SyncReport = mutex.withLock {
        val before = data
        var retry = false
        try {
            // A exchange's deadline may have passed since the last save: its keys go before anything is read for them (PV70).
            if (settled(data) != data) save(data)
            data = expired(data, serverNow())
            val fax = faxNumbers()
            withdrawal()
            overCap()
            for (contact in data.contacts.filter { it.opening?.withdrawing == true }) if (!withdrawOpening(contact.id)) retry = true
            for (seat in data.seats.filter { it.withdrawing && !it.needsUpdate }) if (!withdrawSeat(seat)) retry = true
            for (seat in data.seats.filter { !it.withdrawing && (fax || it.contactInvite == null) }) {
                if (takeSeat(seat).let { it is Delivery.Refused && (it.reason == Refusal.OFFLINE || it.reason == Refusal.RATE_LIMITED) }) retry = true
            }
            if (data.ticket?.open == true) {
                val sent = sendOpenTicket()
                if (sent is Delivery.Refused && (sent.reason == Refusal.OFFLINE || sent.reason == Refusal.RATE_LIMITED)) retry = true
            }
            for (contact in data.contacts.filter { fax && it.opening?.withdrawing == false }) {
                sendOpening(contact.id)
                if (data.contact(contact.id)?.opening != null) retry = true
            }
            for (game in data.games.filter { fax && stranded(it) }) save(data.with(game.copy(invite = game.invite?.copy(cancelling = true))))
            for (game in data.games.filter(::cancels)) {
                if (sendCancel(game.gameId) is Delivery.Queued) retry = true
            }
            for (game in data.games.filter { it.halt == null && it.cancelling }) {
                if (sendGameCancel(game.gameId) is Delivery.Queued) retry = true
            }
            for (game in data.games.filter { it.halt == null && it.pending != null }) {
                if (flush(game.gameId) is Delivery.Queued) retry = true
            }
            if (fax) for (contact in data.contacts) if (!readContactInvite(contact.id)) retry = true
            if (data.games.any { it.cancelOpensAt != null }) readHealth()
            for (batch in data.games.filter(::needsRead).chunked(Protocol.MAX_SYNC_GAMES)) {
                when (val reply = relay.sync(batch.map { SyncItem(it.gameId, it.seat.secret, it.entries.size.toLong()) })) {
                    is RelayReply.Ok -> for (result in reply.value) {
                        val game = data.game(result.gameId) ?: continue
                        val view = result.game
                        when {
                            result.ok && view != null -> save(apply(game, view))
                            result.error != null -> save(afterRefusedRead(game, RelayError(0, result.error)))
                            else -> retry = true
                        }
                    }
                    is RelayReply.Refused ->
                        if (reply.error.needsUpdate) {
                            for (game in batch.mapNotNull { data.game(it.gameId) }) save(data.with(game.halted(HaltReason.NEEDS_UPDATE, reply.error.detail.message)))
                        }
                        else retry = true
                    is RelayReply.Unreachable -> retry = true
                }
            }
            cancelOrphanedRematches()
            for (game in data.games.filter { it.halt == null && it.pending != null }) {
                if (flush(game.gameId) is Delivery.Queued) retry = true
            }
            if (data.games.any { cancels(it) || it.halt == null && it.cancelling }) retry = true
            if (data.contacts.any { it.opening?.withdrawing == true }) retry = true
            if (data.seats.any { !it.needsUpdate && (fax || it.contactInvite == null || it.withdrawing) } || data.ticket?.let { it.open && it.expiresAt == null } == true) retry = true
        } catch (e: IOException) {
            retry = true
        }
        try {
            compact()
        } catch (e: IOException) {
            // Both files are as they were, or the Game is in both, which the next start resolves.
        }
        val ids = (before.games.map { it.gameId } + data.games.map { it.gameId }).distinct()
        SyncReport(
            changed = ids.filter { before.game(it) != data.game(it) },
            retry = retry,
            waitingOnOpponent = data.games.any { it.waitingOnOpponent } || data.ticket?.open == true,
            yourMove = data.games.count { it.yourMove },
        )
    }

    /**
     * Moves the settled Games to History now (PV97), as [syncAll] does: the owner calls it in the
     * background at start, so today's file from before History had its own moves at the first start.
     * A failed write leaves both files as they were, or a Game in both, which the next start resolves.
     */
    suspend fun moveSettled() = mutex.withLock {
        try {
            compact()
        } catch (e: IOException) {
        }
    }

    /**
     * Moves every settled chain's Games to History (PV97): History's file is written first, then this
     * one without them, so a stop in between leaves a Game in both, never in neither. A chain is
     * settled when every Game of it is finished and needs nothing more: no entry waiting, no key of a
     * Contact exchange held, no read for a rematch, no Seat of it being taken, and its deadline and the
     * exchange's grace past. A chain moves whole: the Contact rules read a chain's Games together.
     */
    private fun compact() {
        val store = history ?: return
        // A file that didn't read at start is read again here; while it doesn't, nothing moves and it stays as it is.
        val known = historyData ?: store.load() ?: return
        historyData = known
        val now = serverNow()
        val moving = data.games.groupBy(Contacts::chainOf).filter { (chain, games) -> movesToHistory(chain, games, now) }.values.flatten()
        if (moving.isEmpty()) return
        val records = moving.map { checkNotNull(HistoryRecord.of(it)) }
        val next = known.with(records)
        store.save(next)
        historyData = next
        val ids = moving.mapTo(HashSet()) { it.gameId }
        save(data.copy(games = data.games.filterNot { it.gameId in ids }))
    }

    private fun movesToHistory(chain: String, games: List<CorrespondenceGame>, now: Long): Boolean {
        val deadline = Contacts.deadline(data, chain) ?: return false
        if (now < deadline + Contacts.EXCHANGE_GRACE_MS) return false
        if (data.seats.any { it.chain == chain || games.any { g -> g.gameId == it.rematchOf } }) return false
        return games.all { game ->
            game.stage == Stage.OVER && HistoryRecord.of(game) != null && game.pending == null && !game.cancelling &&
                game.exchange?.keys == null && game.exchange?.otherKey == null && !needsRead(game)
        }
    }

    /** Whether [syncAll] has anything to do: a Game to send or read, or a Seat being taken. With none, it sends nothing (W1). */
    val hasWork: Boolean
        get() = data.seats.any { faxNumbers() || it.contactInvite == null || it.withdrawing && !it.needsUpdate } || data.ticket?.open == true ||
            faxNumbers() && data.contacts.isNotEmpty() || data.contacts.any { it.opening?.withdrawing == true } ||
            !faxNumbers() && !data.faxWithdrawn && (data.seats.any { it.contactInvite != null } || data.contacts.any { it.opening != null } ||
                data.games.any { it.isOwnContactInvite && it.invite?.cancelling == false }) ||
            data.games.any { it.halt == null && (it.pending != null || it.cancelling) || cancels(it) || needsRead(it) }

    /** Whether something saved still waits to be sent: a Seat, an open, a Ticket, an entry or a cancel. */
    val unsent: Boolean
        get() = data.seats.any { faxNumbers() || it.contactInvite == null || it.withdrawing && !it.needsUpdate } || data.ticket?.unsent == true ||
            data.contacts.any { it.opening != null && (faxNumbers() || it.opening.withdrawing) } ||
            data.games.any { it.halt == null && (it.pending != null || it.cancelling) || cancels(it) }

    /**
     * Turning fax numbers off withdraws what they have pending, once, at the switch (PV79, coordinator
     * 2026-12-09): this phone's waiting Contact Invites are cancelled, and an open or a yes not yet
     * answered is taken back ([withdrawOpening], [withdrawSeat]). [syncAll] sends these with fax
     * numbers off: the only fax-number requests it then sends. The Contacts stay, hidden.
     */
    suspend fun withdrawFaxNumbers() = mutex.withLock {
        try {
            withdrawal()
        } catch (e: IOException) {
            // Not saved: the next sync marks it again.
        }
    }

    /**
     * Marks the withdrawal once per time fax numbers are off ([CorrespondenceData.faxWithdrawn]), from the
     * switch or, if that was missed, the next sync; on again clears the mark. Marked items stay marked.
     */
    private fun withdrawal() {
        if (faxNumbers()) {
            if (data.faxWithdrawn) save(data.copy(faxWithdrawn = false))
            return
        }
        if (data.faxWithdrawn) return
        var next = data
        for (game in data.games) {
            val invite = game.invite
            if (game.isOwnContactInvite && invite != null && !invite.cancelling) next = next.with(game.copy(invite = invite.copy(cancelling = true)))
        }
        next = next.copy(seats = next.seats.map { if (it.contactInvite != null) it.copy(withdrawing = true) else it })
        for (contact in next.contacts) {
            val opening = contact.opening
            if (opening != null && !opening.withdrawing) next = next.with(contact.copy(opening = opening.copy(withdrawing = true)))
        }
        if (next != data) save(next.copy(faxWithdrawn = true))
    }

    // ---- Inside the lock ---------------------------------------------------------------------

    private suspend inline fun locked(crossinline block: suspend () -> Delivery): Delivery = mutex.withLock {
        try {
            block()
        } catch (e: IOException) {
            Delivery.Refused(Refusal.NOT_SAVED)
        }
    }

    /**
     * Every save runs [Contacts.settle], so the Contact rules hold in each file written (PV70), and
     * keeps [CorrespondenceData.animatedPly] to the Games still held (PV103).
     */
    private fun save(next: CorrespondenceData) {
        val settled = settled(next).let { it.copy(animatedPly = it.animatedPly.filterKeys { id -> it.game(id) != null }) }
        store.save(settled)
        data = settled
    }

    private fun settled(next: CorrespondenceData): CorrespondenceData = faxNumbers().let { fax ->
        Contacts.settle(next, newKeys, SeatSecrets::fresh, autoOffer = fax && autoOffer, now = serverNow(), sends = fax)
    }

    private fun heard(serverTime: Long) {
        data = data.copy(clockOffset = serverTime - clock())
    }

    private fun slotsFull() = slotsUsed(games, seats, data.ticket, contacts) >= MAX_GAMES

    /**
     * Past the cap of five, an open or a yes to a Contact Invite saved offline is taken back before it
     * is sent again, as the cap would have refused it: nothing deferred takes a sixth slot.
     */
    private fun overCap() {
        while (slotsUsed(games, seats, data.ticket, contacts) > MAX_GAMES) {
            val seat = data.seats.lastOrNull { it.contactInvite != null && !it.withdrawing }
            val contact = data.contacts.lastOrNull { it.opening?.withdrawing == false }
            when {
                seat != null -> save(data.copy(seats = data.seats.map { if (it == seat) it.copy(withdrawing = true) else it }))
                contact != null -> save(data.with(contact.copy(opening = contact.opening?.copy(withdrawing = true))))
                else -> return
            }
        }
    }

    /** This phone's open invite to [contact]: its waiting Game, at the Contact's id(n). */
    private fun ownInvite(contact: Contact): CorrespondenceGame? =
        data.games.firstOrNull { it.contactId == contact.id && it.isOwnContactInvite }

    /**
     * A stopped Contact Invite of this phone's, still holding its Contact's id(n) on the Relay: [syncAll]
     * cancels it, so the Contact's invites can be read and sent again, or, if the other phone took it,
     * the read that follows starts it and moves `n` on both phones.
     */
    private fun stranded(game: CorrespondenceGame): Boolean =
        game.halt != null && game.isOwnContactInvite && game.invite?.cancelling != true

    /**
     * An invite whose cancel waits to send: a stopped Game's only if it is a Contact Invite ([stranded]).
     * A Contact Invite's cancel is sent with fax numbers off too: it is how they withdraw ([withdrawFaxNumbers]).
     */
    /** Keeps the Relay's `/health` protocol ([cancelServed]); an unanswered read keeps the last one. */
    private suspend fun readHealth() {
        val health = (relay.health() as? RelayReply.Ok)?.value ?: return
        if (health.protocol != data.relayProtocol) save(data.copy(relayProtocol = health.protocol))
    }

    private fun cancels(game: CorrespondenceGame): Boolean =
        game.invite?.cancelling == true && (game.halt == null || game.contactInvite != null)

    /**
     * Sends [contactId]'s open (W9). The Relay's answer becomes the waiting Game; `invite_used` means
     * the other phone opened id(n) first, which a read then shows as its invite; no answer keeps the
     * open for the next try.
     */
    private suspend fun sendOpening(contactId: String): Delivery {
        val contact = data.contact(contactId) ?: return Delivery.Done(null)
        val opening = contact.opening ?: return Delivery.Done(null)
        val id = contact.inviteId
        return when (val reply = relay.openContactInvite(id, opening.side, TimeControl.Correspondence(opening.daysPerMove), opening.secret)) {
            is RelayReply.Ok -> {
                val opened = reply.value
                heard(opened.serverTime)
                if (Major.of(opened.v) == null) {
                    // Being taken back, the other phone's yes already in: kept, sent again until an updated Chess can play it.
                    if (!opening.withdrawing) {
                        // An invite this Chess can't play: cancelled, so it is never read back as theirs.
                        save(data.with(contact.copy(opening = opening.copy(withdrawing = true))))
                        withdrawOpening(contactId)
                    }
                    return Delivery.Refused(Refusal.NEEDS_UPDATE)
                }
                val game = data.game(opened.gameId) ?: CorrespondenceGame(
                    opened.gameId, Seat(opened.side, opening.secret), opened.v, opening.daysPerMove,
                    label = contact.name, invite = OpenInvite(expiresAt = opened.inviteExpiresAt), serverTime = opened.serverTime,
                    origin = Origin.CONTACT, chain = opened.gameId, contactInvite = id, contactId = contactId,
                )
                save(data.with(game).with(contact.copy(opening = null)))
                Delivery.Done(data.game(opened.gameId))
            }
            is RelayReply.Refused -> {
                val error = reply.error
                if (error.code == ErrorCode.RATE_LIMITED) return Delivery.Refused(Refusal.RATE_LIMITED)
                save(data.with(contact.copy(opening = null)))
                if (error.code == ErrorCode.INVITE_USED) readContactInvite(contactId)
                Delivery.Refused(refusal(error))
            }
            is RelayReply.Unreachable -> Delivery.Refused(Refusal.OFFLINE)
        }
    }

    /**
     * Takes back [contactId]'s open: cancels id(n) with its secret, then forgets it. Gone, or another
     * phone's, it never reached the Relay; taken, the other phone said yes first, and the open, sent
     * again, returns that Game (W9). False when the Relay didn't answer.
     */
    private suspend fun withdrawOpening(contactId: String): Boolean {
        val contact = data.contact(contactId) ?: return true
        val opening = contact.opening ?: return true
        return when (val reply = relay.cancelContactInvite(contact.inviteId, opening.secret)) {
            is RelayReply.Ok -> true.also { save(data.with(contact.copy(opening = null))) }
            is RelayReply.Refused -> when (reply.error.code) {
                ErrorCode.INVITE_REDEEMED -> {
                    sendOpening(contactId)
                    data.contact(contactId)?.opening == null
                }
                ErrorCode.GAME_NOT_FOUND, ErrorCode.INVITE_NOT_FOUND, ErrorCode.BAD_SEAT_SECRET -> true.also { save(data.with(contact.copy(opening = null))) }
                // Rate limited, or a refusal that says nothing of whether the open landed: kept, sent again later.
                else -> false
            }
            is RelayReply.Unreachable -> false
        }
    }

    /**
     * Takes back a yes to a Contact Invite: still open at id(n), the redeem never landed and the Seat
     * goes; gone, the redeem, sent again with the same secret, gets the Seat it took or is refused (W9).
     */
    private suspend fun withdrawSeat(seat: PendingSeat): Boolean {
        val id = seat.contactInvite ?: return true
        return when (val reply = relay.readContactInvite(id)) {
            is RelayReply.Ok -> true.also { save(data.withoutSeat(seat)) }
            is RelayReply.Refused ->
                reply.error.code != ErrorCode.RATE_LIMITED &&
                    takeSeat(seat).let { it !is Delivery.Refused || (it.reason != Refusal.OFFLINE && it.reason != Refusal.RATE_LIMITED) }
            is RelayReply.Unreachable -> false
        }
    }

    /**
     * Reads [contactId]'s id(n) (protocol.md "What the phone does with this (v3.2)"): an open invite
     * there is the other phone's, shown until it goes. Not while this phone's own invite or open, or
     * its yes, is at that id. False when the Relay didn't answer.
     */
    private suspend fun readContactInvite(contactId: String): Boolean {
        val contact = data.contact(contactId) ?: return true
        val id = contact.inviteId
        if (contact.opening != null || ownInvite(contact) != null || data.seats.any { it.contactInvite == id }) return true
        return when (val reply = relay.readContactInvite(id)) {
            is RelayReply.Ok -> {
                val view = reply.value
                val days = (view.timeControl as? TimeControl.Correspondence)?.days
                val incoming = IncomingInvite(contact.n, view.side, days, view.inviteExpiresAt)
                if (contact.incoming != incoming) save(data.with(contact.copy(incoming = incoming)))
                true
            }
            is RelayReply.Refused -> {
                if (reply.error.code == ErrorCode.INVITE_NOT_FOUND && contact.incoming != null) save(data.with(contact.copy(incoming = null)))
                true
            }
            is RelayReply.Unreachable -> false
        }
    }

    /**
     * Sends [seat]'s redeem or join with the phone's own secret (W9). The Relay's Seat becomes the
     * Game (and a rematch's answer is appended to the old log); a refusal drops the [PendingSeat], but
     * for `rate_limited`; no answer keeps it for the next try.
     */
    private suspend fun takeSeat(seat: PendingSeat): Delivery {
        val code = seat.code
        val contactInvite = seat.contactInvite
        val reply = when {
            code != null -> relay.redeem(code, seat.secret)
            contactInvite != null -> relay.redeemContactInvite(contactInvite, seat.secret)
            else -> relay.join(checkNotNull(seat.gameId), checkNotNull(seat.joinToken), seat.secret)
        }
        return when (reply) {
            is RelayReply.Ok -> seated(seat, reply.value)
            is RelayReply.Refused -> {
                val error = reply.error
                if (error.code != ErrorCode.RATE_LIMITED) {
                    // A Contact Invite gone or taken: the next read finds what is at id(n) now.
                    val contact = seat.contactId?.let(data::contact)
                    save(data.withoutSeat(seat).let { d -> if (contact != null) d.with(contact.copy(incoming = null)) else d })
                }
                Delivery.Refused(
                    when {
                        code != null && error.code == ErrorCode.BAD_REQUEST -> Refusal.BAD_CODE
                        code == null && error.code == ErrorCode.GAME_NOT_FOUND -> Refusal.INVITE_NOT_FOUND
                        else -> refusal(error)
                    },
                )
            }
            is RelayReply.Unreachable -> Delivery.Refused(Refusal.OFFLINE)
        }
    }

    /** The Seat the Relay gave for [pending]: the Game saved with the phone's own secret, and a rematch answered. */
    private suspend fun seated(pending: PendingSeat, given: Redeemed): Delivery {
        heard(given.serverTime)
        val control = given.control
        if (Major.of(given.v) == null || control !is TimeControl.Correspondence) {
            // The Relay gave this secret the Seat: keep it, so the same redeem, sent again by an updated
            // Chess, gets the same Seat back.
            save(data.withSeat(pending.copy(needsUpdate = true)))
            return Delivery.Refused(Refusal.NEEDS_UPDATE)
        }
        val from = pending.rematchOf?.let { data.game(it) }
        val game = data.game(given.gameId) ?: CorrespondenceGame(
            given.gameId, Seat(given.side, pending.secret), given.v, control.days,
            label = pending.label, startedAt = given.startedAt, serverTime = given.serverTime, rematchOf = pending.rematchOf,
            origin = when {
                from != null -> from.origin
                pending.origin != null -> pending.origin
                pending.code != null -> Origin.CODE
                pending.contactInvite != null -> Origin.CONTACT
                else -> Origin.UNKNOWN
            },
            chain = from?.let(Contacts::chainOf) ?: pending.chain ?: given.gameId,
            contactInvite = pending.contactInvite,
            contactId = pending.contactId ?: from?.contactId,
        )
        // A Game started through id(n): the same save moves the Contact's n ([Contacts.settle]).
        var next = data.with(game).withoutSeat(pending)
        val old = pending.rematchOf?.let { next.game(it) }?.yielded
        val answer = old?.takeIf { it.pending == null && it.halt == null }?.log?.let { log ->
            log.rematch?.takeIf { it.accepted == null && it.offeredBy != old.seat.side && it.ref.gameId == given.gameId }
                ?.let { log.draft(old.seat.side, EntryKind.REMATCH_ACCEPT) }
        }
        if (old != null && answer != null) next = next.with(old.copy(pending = answer, rolledBack = null, refused = null))
        save(next)
        if (old != null && answer != null) flush(old.gameId)
        return Delivery.Done(data.game(given.gameId))
    }

    private suspend fun appendOwn(gameId: String, kind: EntryKind, move: Move? = null, holdOffer: Boolean = false): Delivery {
        val game = data.game(gameId)?.yielded ?: return Delivery.Refused(Refusal.NO_SUCH_GAME)
        if (game.halt != null) return Delivery.Refused(if (game.halt.reason == HaltReason.NEEDS_UPDATE) Refusal.NEEDS_UPDATE else Refusal.HALTED, game)
        val log = game.log
        if (game.pending != null || game.cancelling || log == null) return Delivery.Refused(Refusal.NOT_ALLOWED, game)
        val append = log.draft(game.seat.side, kind, move, serverNow = serverNow())
        if (append == null) {
            val early = kind == EntryKind.CLAIM && log.draft(game.seat.side, kind) != null
            return Delivery.Refused(if (early) Refusal.TOO_EARLY else Refusal.NOT_ALLOWED, game)
        }
        save(data.with(game.copy(pending = append, rolledBack = null, refused = null, cancelLost = false, drawOfferHeld = holdOffer && kind == EntryKind.MOVE)))
        return flush(gameId)
    }

    /**
     * Sends [gameId]'s pending entry until the Relay stores it, the phone rolls it back, or no
     * answer comes. Each round after a conflict first reads the log and drafts the entry again.
     */
    private suspend fun flush(gameId: String): Delivery {
        repeat(MAX_ROUNDS) {
            val game = data.game(gameId) ?: return Delivery.Done(null)
            val pending = game.pending ?: return if (game.rolledBack != null) Delivery.Refused(Refusal.ROLLED_BACK, game) else Delivery.Done(game)
            if (game.halt != null) return Delivery.Refused(Refusal.HALTED, game)
            if (pending.entryKind == EntryKind.CONTACT_OFFER && !faxNumbers()) {
                save(data)
                return Delivery.Done(data.game(gameId))
            }
            when (val reply = relay.append(gameId, game.seat.secret, pending)) {
                is RelayReply.Ok -> {
                    val entry = reply.value
                    heard(entry.serverTime)
                    val next = if (entry.matches(pending, game.seat.side)) accept(game, listOf(entry))
                    else game.halted(HaltReason.OUT_OF_SYNC, "the Relay stored another entry ${entry.seq}")
                    save(data.with(next.copy(serverTime = maxOf(next.serverTime, entry.serverTime))))
                    val saved = data.game(gameId) ?: return Delivery.Done(null)
                    // A held draw offer (W2), or a Contact offer, became the next pending entry: send it in the next round.
                    if (saved.halt == null && saved.pending != null) return@repeat
                    return if (saved.halt != null) Delivery.Refused(Refusal.HALTED, saved) else Delivery.Done(saved)
                }
                is RelayReply.Refused -> {
                    val error = reply.error
                    when {
                        error.needsUpdate -> {
                            val halted = game.halted(HaltReason.NEEDS_UPDATE, error.detail.message)
                            save(data.with(halted))
                            return Delivery.Refused(Refusal.NEEDS_UPDATE, halted)
                        }
                        error.code == ErrorCode.GAME_NOT_FOUND || error.code == ErrorCode.BAD_SEAT_SECRET -> {
                            save(afterRefusedRead(game, error))
                            return Delivery.Refused(Refusal.HALTED, data.game(gameId))
                        }
                        pending.entryKind == EntryKind.CONTACT_OFFER && error.code != ErrorCode.SEQ_CONFLICT -> {
                            // v3.2: `contact_already_offered` means an earlier offer of this Seat's was lost (no
                            // Contact from this Game); any other refusal, a Relay before 3.2's `400` first, means
                            // the offer was not sent. Either way the key pair goes.
                            val x = game.exchange ?: ContactExchange()
                            val lost = error.code == ErrorCode.CONTACT_ALREADY_OFFERED
                            val next = game.copy(pending = null, exchange = x.copy(own = if (lost) OwnOffer.LOST else OwnOffer.NOT_SENT, keys = null))
                            val chain = Contacts.chainOf(game)
                            save(data.with(next).let { if (lost) it else it.copy(offeredChains = it.offeredChains - chain) })
                            return Delivery.Done(data.game(gameId))
                        }
                        error.code.referee -> {
                            // v3.1: the rules core and the Referee disagree. No read and no resend: the
                            // Game goes on, and the user may play another Move.
                            val next = if (pending.entryKind == EntryKind.TIME_RESULT) game.copy(pending = null, timeResultRefused = true)
                            else game.copy(pending = null, refused = pending, drawOfferHeld = false)
                            save(data.with(next))
                            return if (next.refused == null) Delivery.Done(next) else Delivery.Refused(Refusal.REFEREE, next)
                        }
                        error.code == ErrorCode.CLAIM_TOO_EARLY -> {
                            save(data.with(game.copy(pending = null, rolledBack = pending)))
                            refresh(gameId)
                            return Delivery.Refused(Refusal.TOO_EARLY, data.game(gameId))
                        }
                        error.code == ErrorCode.TIME_UP -> {
                            // v2: the Relay ended the Game on time when this entry arrived; it was never stored.
                            // The read brings `ended` and any Move this phone missed; without one, `side` closes
                            // the log here when it can.
                            save(data.with(game.copy(pending = null, drawOfferHeld = false)))
                            if (!refresh(gameId)) data.game(gameId)?.let { save(data.with(timedOut(it, error.detail.side))) }
                            sendTimeResult(gameId)
                            return Delivery.Refused(Refusal.TIME_UP, data.game(gameId))
                        }
                    }
                    // seq_conflict, or a refusal a stale log explains: read what is new, then decide again.
                    // (No Relay route rate-limits an append: `rate_limited` comes only from creating,
                    // redeeming and matching, and a WAF 429 is Cloudflare's page, which is no answer.)
                    if (!refresh(gameId)) return Delivery.Queued(game)
                    val now = data.game(gameId) ?: return Delivery.Done(null)
                    if (error.code != ErrorCode.SEQ_CONFLICT && now.pending == pending) {
                        // The log didn't move, and the Relay still refuses it: roll it back (C8).
                        val rolled = now.copy(pending = null, rolledBack = pending, drawOfferHeld = false)
                        save(data.with(rolled))
                        return Delivery.Refused(Refusal.ROLLED_BACK, rolled)
                    }
                }
                is RelayReply.Unreachable -> return Delivery.Queued(game)
            }
        }
        return data.game(gameId)?.let { if (it.pending != null) Delivery.Queued(it) else Delivery.Done(it) } ?: Delivery.Done(null)
    }

    /** Reads [gameId]'s new entries and applies them. False when the Relay didn't answer. */
    private suspend fun refresh(gameId: String): Boolean {
        val game = data.game(gameId) ?: return true
        return when (val reply = relay.events(gameId, game.seat.secret, since = game.entries.size.toLong())) {
            is RelayReply.Ok -> true.also { save(apply(game, reply.value)) }
            is RelayReply.Refused -> true.also { save(afterRefusedRead(game, reply.error)) }
            is RelayReply.Unreachable -> false
        }
    }

    private suspend fun sendCancel(gameId: String): Delivery {
        val game = data.game(gameId) ?: return Delivery.Done(null)
        val contactInvite = game.contactInvite
        val sent = if (contactInvite != null) relay.cancelContactInvite(contactInvite, game.seat.secret) else relay.cancelInvite(gameId, game.seat.secret)
        return when (val reply = sent) {
            is RelayReply.Ok -> {
                save(data.without(gameId))
                Delivery.Done(null)
            }
            is RelayReply.Refused -> when (reply.error.code) {
                ErrorCode.INVITE_REDEEMED -> {
                    save(data.with(game.copy(invite = game.invite?.copy(cancelling = false))))
                    refresh(gameId)
                    Delivery.Refused(Refusal.ALREADY_REDEEMED, data.game(gameId))
                }
                ErrorCode.GAME_NOT_FOUND -> {
                    save(data.without(gameId))
                    Delivery.Done(null)
                }
                else -> {
                    val kept = game.copy(invite = game.invite?.copy(cancelling = false))
                    save(data.with(kept))
                    save(afterRefusedRead(kept, reply.error))
                    Delivery.Refused(refusal(reply.error), data.game(gameId))
                }
            }
            is RelayReply.Unreachable -> Delivery.Queued(game)
        }
    }

    /**
     * Sends [gameId]'s saved cancel (PV81). A `404 game_not_found`, with `cancelled` or without, is the
     * answer to it as much as a `200`: the Game is gone for both Seats. Every refusal rolls the cancel
     * back with no resend, and a refusal that a read explains (a Move stored first, a closed log) reads
     * the Game.
     */
    private suspend fun sendGameCancel(gameId: String): Delivery {
        val game = data.game(gameId) ?: return Delivery.Done(null)
        val reply = relay.cancelGame(gameId, game.seat.secret)
        if (reply is RelayReply.Unreachable) return Delivery.Queued(game)
        if (reply is RelayReply.Ok || (reply as RelayReply.Refused).error.code == ErrorCode.GAME_NOT_FOUND) {
            save(data.without(gameId))
            return Delivery.Done(null)
        }
        val error = reply.error
        val kept = game.copy(cancelling = false)
        save(data.with(kept))
        return when {
            error.needsUpdate || error.code == ErrorCode.BAD_SEAT_SECRET -> {
                save(afterRefusedRead(kept, error))
                Delivery.Refused(refusal(error), data.game(gameId))
            }
            error.code == ErrorCode.MOVE_PLAYED || error.code == ErrorCode.GAME_CLOSED -> {
                if (error.code == ErrorCode.MOVE_PLAYED) save(data.with(kept.copy(cancelLost = true)))
                refresh(gameId)
                Delivery.Refused(if (error.code == ErrorCode.MOVE_PLAYED) Refusal.MOVE_PLAYED else Refusal.NOT_ALLOWED, data.game(gameId))
            }
            error.code == ErrorCode.TIME_UP -> {
                if (!refresh(gameId)) data.game(gameId)?.let { save(data.with(timedOut(it, error.detail.side))) }
                sendTimeResult(gameId)
                Delivery.Refused(Refusal.TIME_UP, data.game(gameId))
            }
            error.code == ErrorCode.CANCEL_TOO_EARLY || error.code == ErrorCode.CANCEL_NOT_ALLOWED -> {
                // The Relay knows the Game is rated before this phone's next read does.
                val rated = kept.copy(rated = true)
                save(data.with(rated))
                Delivery.Refused(if (error.code == ErrorCode.CANCEL_TOO_EARLY) Refusal.CANCEL_TOO_EARLY else Refusal.NOT_ALLOWED, rated)
            }
            error.code == ErrorCode.NOT_FOUND -> Delivery.Refused(Refusal.CANCEL_UNAVAILABLE, kept)
            else -> Delivery.Refused(refusal(error), kept)
        }
    }

    /**
     * The new Game of a rematch offer of ours that will never start: declined, rolled back because
     * the other Seat offered first, or its old Game forgotten. Its invite is cancelled.
     */
    private suspend fun cancelOrphanedRematches() {
        for (fresh in data.games) {
            val old = fresh.rematchOf?.let { data.game(it) }
            val invite = fresh.invite ?: continue
            if (fresh.rematchOf == null || fresh.stage != Stage.WAITING || invite.cancelling || fresh.halt != null) continue
            val rematch = old?.log?.rematch
            val offering = old?.pending?.rematch?.gameId == fresh.gameId
            val offered = rematch != null && rematch.ref.gameId == fresh.gameId && rematch.accepted != false
            if (offering || offered) continue
            save(data.with(fresh.copy(invite = invite.copy(cancelling = true))))
            sendCancel(fresh.gameId)
        }
    }

    /**
     * Sends the Ticket ([OpenTicket], W9): `POST /v3/match` until the Relay has answered once (it is
     * idempotent per secret), then `GET`. A match becomes the Game; an expiry marks the Ticket expired.
     */
    private suspend fun sendTicket(): Delivery {
        val ticket = data.ticket?.takeIf { it.open } ?: return Delivery.Done(null)
        val reply = if (ticket.expiresAt == null) relay.openTicket(TimeControl.Correspondence(ticket.daysPerMove), ticket.secret)
        else relay.ticket(ticket.secret)
        return when (reply) {
            is RelayReply.Ok -> when (val state = reply.value) {
                is Ticket.Waiting -> {
                    save(data.copy(ticket = ticket.copy(expiresAt = state.expiresAt, waitingDays = state.waitingDays)))
                    Delivery.Done(null)
                }
                is Ticket.Matched -> matched(ticket, state)
            }
            is RelayReply.Refused -> {
                val error = reply.error
                when {
                    error.code == ErrorCode.TICKET_NOT_FOUND -> {
                        save(data.copy(ticket = ticket.copy(expired = true, cancelling = false)))
                        Delivery.Refused(Refusal.TICKET_EXPIRED)
                    }
                    error.code == ErrorCode.RATE_LIMITED -> Delivery.Refused(Refusal.RATE_LIMITED)
                    else -> {
                        save(data.copy(ticket = null))
                        Delivery.Refused(if (error.code == ErrorCode.MATCHMAKER_FULL) Refusal.MATCHMAKER_FULL else refusal(error))
                    }
                }
            }
            is RelayReply.Unreachable -> Delivery.Refused(Refusal.OFFLINE)
        }
    }

    /** Sends what the open Ticket waits on: its cancel, its Switch, or the Ticket itself. */
    private suspend fun sendOpenTicket(): Delivery {
        val ticket = data.ticket?.takeIf { it.open } ?: return Delivery.Done(null)
        return when {
            ticket.cancelling -> sendTicketCancel()
            ticket.switchingTo != null -> sendSwitch()
            else -> sendTicket()
        }
    }

    /**
     * Sends the Switch (PV61). A match becomes the Game; `no_ticket_waiting` leaves the Ticket
     * waiting at its own days; a pairing that came first (at its own days, or by this Switch whose
     * answer was lost) is read and becomes the Game. With no answer the Switch stays saved and is
     * sent again; any other refusal stops sending it, though the Relay may still have paired it
     * ([OpenTicket.switchesAsked]).
     */
    private suspend fun sendSwitch(): Delivery {
        val ticket = data.ticket?.takeIf { it.open } ?: return Delivery.Done(null)
        val days = ticket.switchingTo ?: return sendTicket()
        return when (val reply = relay.switchTicket(ticket.secret, TimeControl.Correspondence(days))) {
            is RelayReply.Ok -> matched(ticket, reply.value)
            is RelayReply.Refused -> when (reply.error.code) {
                ErrorCode.NO_TICKET_WAITING -> Delivery.Refused(Refusal.NO_TICKET_WAITING).also {
                    save(data.copy(ticket = ticket.copy(switchingTo = null, switchesAsked = ticket.switchesAsked - days, waitingDays = ticket.waitingDays - days)))
                }
                ErrorCode.TICKET_NOT_FOUND -> {
                    save(data.copy(ticket = ticket.copy(expired = true, switchingTo = null)))
                    Delivery.Refused(Refusal.TICKET_EXPIRED)
                }
                ErrorCode.TICKET_MATCHED -> when (val read = relay.ticket(ticket.secret)) {
                    is RelayReply.Ok -> (read.value as? Ticket.Matched)?.let { matched(ticket, it) } ?: Delivery.Refused(Refusal.OFFLINE)
                    else -> Delivery.Refused(Refusal.OFFLINE)
                }
                else -> {
                    save(data.copy(ticket = ticket.copy(switchingTo = null)))
                    Delivery.Refused(refusal(reply.error))
                }
            }
            is RelayReply.Unreachable -> Delivery.Refused(Refusal.OFFLINE)
        }
    }

    /** Withdraws the Ticket; a match that came first is read and becomes the Game. */
    private suspend fun sendTicketCancel(): Delivery {
        val ticket = data.ticket?.takeIf { it.open } ?: return Delivery.Done(null)
        return when (val reply = relay.cancelTicket(ticket.secret)) {
            is RelayReply.Ok -> Delivery.Done(null).also { save(data.copy(ticket = null)) }
            is RelayReply.Refused -> when (reply.error.code) {
                ErrorCode.TICKET_NOT_FOUND -> Delivery.Done(null).also { save(data.copy(ticket = null)) }
                ErrorCode.TICKET_MATCHED -> when (val read = relay.ticket(ticket.secret)) {
                    is RelayReply.Ok -> {
                        val state = read.value
                        if (state is Ticket.Matched) {
                            val made = matched(ticket, state)
                            Delivery.Refused(if (made is Delivery.Done) Refusal.ALREADY_MATCHED else (made as Delivery.Refused).reason, (made as? Delivery.Done)?.game)
                        } else Delivery.Refused(Refusal.OFFLINE)
                    }
                    else -> Delivery.Refused(Refusal.OFFLINE)
                }
                else -> {
                    save(data.copy(ticket = ticket.copy(cancelling = false)))
                    Delivery.Refused(refusal(reply.error))
                }
            }
            is RelayReply.Unreachable -> Delivery.Refused(Refusal.OFFLINE)
        }
    }

    /**
     * The Game the Matchmaker paired [ticket] into: this phone's Seat is the Ticket's secret. Its Time
     * Control is the Ticket's own, or one of a Switch that may have paired it ([OpenTicket.matchDays],
     * PV61); any other is refused as "Update Chess", as before 2.1.
     */
    private fun matched(ticket: OpenTicket, match: Ticket.Matched): Delivery {
        heard(match.serverTime)
        val days = ticket.matchDays.firstOrNull { match.timeControl == TimeControl.Correspondence(it) }
        if (Major.of(match.v) == null || days == null) {
            save(data.copy(ticket = null))
            return Delivery.Refused(Refusal.NEEDS_UPDATE)
        }
        val game = data.game(match.gameId) ?: CorrespondenceGame(
            match.gameId, Seat(match.side, ticket.secret), match.v, days,
            label = matchedLabel(match.gameId), startedAt = match.startedAt, serverTime = match.serverTime,
            origin = Origin.MATCHED, chain = match.gameId,
        )
        // The Game row replaces the Ticket: the Game's seat secret is the Ticket's, which is how Find an
        // opponent, if it showed the Ticket waiting, knows which board to open.
        save(data.with(game).copy(ticket = null))
        return Delivery.Done(game)
    }

    /**
     * [game] closed on time by [side], from a `time_up` with no read after it (v2); unchanged when its
     * log can't close that way here (it is behind the Relay's), until the next read brings `ended`.
     */
    private fun timedOut(game: CorrespondenceGame, side: com.yarosz.chess.rules.Side?): CorrespondenceGame {
        val log = game.log ?: return game
        val verdict = side?.let(log::timeUp) as? Verdict.Accepted ?: return game
        return reportTime(game.copy(ranOut = side).withClosedAt(verdict.log))
    }

    /**
     * PV36: a v2 Game the Relay closed by time with no `timeResult` stored gets this phone's Result as
     * its pending entry, saved before it is sent and sent with retry like any other (C8). If the other
     * phone's report is stored first, [reconcile] drops this one and [GameLog.check] compares the two.
     */
    private fun reportTime(game: CorrespondenceGame): CorrespondenceGame {
        if (game.halt != null || game.userPending != null || game.ranOut == null || game.timeResultRefused) return game
        val log = game.log ?: return game
        if (log.timeResult != null) return game
        return log.draft(game.seat.side, EntryKind.TIME_RESULT)?.let { game.yielded.copy(pending = it) } ?: game
    }

    /**
     * Sends [gameId]'s pending `timeResult`, if a read drafted one ([reportTime]). A rematch sends it
     * first: the user never made it, so it can't make their offer or answer "Not allowed now".
     */
    private suspend fun sendTimeResult(gameId: String) {
        if (data.game(gameId)?.pending?.entryKind == EntryKind.TIME_RESULT) flush(gameId)
    }

    private fun needsRead(game: CorrespondenceGame): Boolean {
        if (game.halt != null || game.invite?.cancelling == true || game.cancelling) return false
        // An offer waiting for the other Seat's key, or one the Relay holds until this Seat reads past it (v3.2).
        val fax = faxNumbers()
        if (fax && Contacts.needsRead(data, game)) return true
        return when (game.stage) {
            Stage.WAITING, Stage.ACTIVE -> true
            Stage.OVER -> {
                val rematch = game.log?.rematch
                val inWindow = serverNow() < (game.closedAt ?: 0) + REMATCH_WINDOW_MS
                when {
                    // The other Seat may still offer a Contact here, whatever came of the rematch (PV70).
                    fax && inWindow && !game.hidden && Contacts.mayOffer(data, game, serverNow()) -> true
                    rematch != null -> rematch.offeredBy == game.seat.side && rematch.accepted == null
                    else -> inWindow && !game.hidden
                }
            }
        }
    }

    /** [view] applied to [game]: the start, the new entries checked, then the Relay's bookkeeping compared with the phone's. */
    private fun apply(game: CorrespondenceGame, view: GameView): CorrespondenceData {
        heard(view.serverTime)
        // The read just answered was sent with `since` = the entries held: the Relay counts it toward forgetting a Contact key.
        var next = game.copy(serverTime = maxOf(game.serverTime, view.serverTime), exchange = game.exchange?.let { it.copy(heldThrough = maxOf(it.heldThrough, game.entries.size.toLong())) })
        val control = view.control
        if (Major.of(view.v) != game.major || control !is TimeControl.Correspondence) {
            return data.with(next.halted(HaltReason.NEEDS_UPDATE, "the Game uses protocol ${view.v}, ${view.control}"))
        }
        if (view.gameId != game.gameId || view.side != game.seat.side || control.days != game.daysPerMove) {
            return data.with(next.halted(HaltReason.OUT_OF_SYNC, "the Relay describes another Game or Seat"))
        }
        if (next.startedAt == null) {
            if (view.waiting) return data.with(next.copy(invite = next.invite?.let { it.copy(expiresAt = view.inviteExpiresAt ?: it.expiresAt) }))
            val startedAt = view.startedAt ?: return data.with(next.halted(HaltReason.OUT_OF_SYNC, "a started Game without a start"))
            next = next.copy(startedAt = startedAt, invite = null)
        }
        if (view.rating != null) next = next.copy(rated = true)
        if (game.major != Major.V1) {
            next = next.copy(
                ranOut = next.ranOut ?: view.ended?.ranOut,
                relayDeadline = view.deadline?.let { RelayDeadline(it, view.latestPly) } ?: next.relayDeadline,
            )
        }
        next = accept(next, view.entries)
        if (next.halt == null) disagreement(next, view)?.let { next = next.halted(HaltReason.OUT_OF_SYNC, it) }
        return data.with(next)
    }

    /**
     * [entries] checked and added to [game]'s log, in order. An entry the phone already has must be
     * the same one; the first that isn't, or that the core refuses, stops the Game. Then the pending
     * entry is reconciled with the new log.
     */
    private fun accept(game: CorrespondenceGame, entries: List<LogEntry>): CorrespondenceGame {
        val started = game.startedAt ?: return game.halted(HaltReason.OUT_OF_SYNC, "a log before the start")
        // The saved entries, with a time loss only where one of them shows it: the Relay may have just
        // reported it, after Moves this phone is about to read.
        val saved = GameLog.replay(game.gameId, started, game.daysPerMove, game.major, game.entries, game.ranOut, closeAtEnd = false)
        var log = (saved as? Verdict.Accepted)?.log ?: return game.halted(HaltReason.OUT_OF_SYNC, "the saved log doesn't replay")
        // The log keeps no Contact key: the exchange takes what it needs from the entries accepted (v3.2).
        fun read() = Contacts.afterRead(game, log.entries.drop(game.entries.size)).copy(entries = log.entries.map { it.kept })
        fun stop(reason: HaltReason, why: String, ranOut: com.yarosz.chess.rules.Side? = game.ranOut) =
            read().copy(ranOut = ranOut.takeIf { log.closed }).withClosedAt(log).halted(reason, why)
        fun onTime(next: LogEntry?): String? = when (val timed = log.closeOnTime(game.ranOut, next)) {
            null -> null
            is Verdict.Accepted -> null.also { log = timed.log }
            is Verdict.Rejected -> timed.why
            is Verdict.UnknownKind -> timed.kind
        }
        for (entry in entries) {
            if (entry.seq < 1) return stop(HaltReason.OUT_OF_SYNC, "entry ${entry.seq}")
            if (entry.seq <= log.latestSeq) {
                if (log.entries[(entry.seq - 1).toInt()].kept != entry.kept) return stop(HaltReason.OUT_OF_SYNC, "entry ${entry.seq} changed on the Relay")
                continue
            }
            onTime(entry)?.let { return stop(HaltReason.OUT_OF_SYNC, it, ranOut = null) }
            when (val verdict = log.check(entry)) {
                is Verdict.Accepted -> log = verdict.log
                is Verdict.Rejected -> return stop(HaltReason.OUT_OF_SYNC, verdict.why)
                is Verdict.UnknownKind -> return stop(HaltReason.NEEDS_UPDATE, "entry ${entry.seq} is a ${verdict.kind}")
            }
        }
        onTime(null)?.let { return stop(HaltReason.OUT_OF_SYNC, it, ranOut = null) }
        return reportTime(heldOffer(reconcile(read().withClosedAt(log))))
    }

    /**
     * W2: once the Move it waited for is stored, a held draw offer becomes the pending entry, if the
     * rules still allow it; else (the opponent has moved since) it is dropped and shown as "Offer not
     * sent" through [CorrespondenceGame.rolledBack]. A Move rolled back takes its offer with it.
     */
    private fun heldOffer(game: CorrespondenceGame): CorrespondenceGame {
        if (!game.drawOfferHeld || game.pending != null) return game
        val log = game.log ?: return game.copy(drawOfferHeld = false)
        if (game.halt != null || game.rolledBack?.entryKind == EntryKind.MOVE) return game.copy(drawOfferHeld = false)
        val offer = log.draft(game.seat.side, EntryKind.DRAW_OFFER)
        if (offer != null) return game.copy(pending = offer, drawOfferHeld = false)
        val notSent = Append(v = log.major.version, seq = log.latestSeq + 1, ply = log.game.ply, kind = EntryKind.DRAW_OFFER.wire, hash = log.game.position.digest)
        return game.copy(drawOfferHeld = false, rolledBack = notSent)
    }

    /**
     * When [log] closed, in the Relay's time: the closing entry's. A Game closed by time has no such
     * entry, so the rematch window ([needsRead]) starts at the read that brought the close, or at the
     * Deadline if that is later: never before the close.
     */
    private fun CorrespondenceGame.withClosedAt(log: GameLog): CorrespondenceGame {
        if (closedAt != null || !log.closed) return this
        if (log.game.events.lastOrNull() is LostOnTime) return copy(closedAt = maxOf(serverTime, relayDeadline?.at ?: 0))
        val closing = log.entries.lastOrNull { entry -> entry.entryKind.let { it == null || !it.isRematch && it != EntryKind.CONTACT_OFFER && it != EntryKind.TIME_RESULT } }
        return copy(closedAt = closing?.serverTime ?: serverTime)
    }

    /**
     * The pending entry against a log that may have grown past it: stored (a lost response), so
     * cleared; or displaced by the other Seat, so drafted again at the new place or rolled back.
     */
    private fun reconcile(game: CorrespondenceGame): CorrespondenceGame {
        val pending = game.pending ?: return game
        val log = game.log ?: return game
        if (pending.seq > log.latestSeq) return game
        // The log keeps no Contact key, so the exchange says whether this Seat's offer was stored ([Contacts.afterRead]).
        if (pending.entryKind == EntryKind.CONTACT_OFFER && game.exchange?.own != OwnOffer.SAVED) return game.copy(pending = null)
        if (log.entries[(pending.seq - 1).toInt()].matches(pending, game.seat.side)) return game.copy(pending = null)
        // The other phone reported the time loss first (PV36): its report was compared with this phone's Result.
        if (pending.entryKind == EntryKind.TIME_RESULT && log.timeResult != null) return game.copy(pending = null)
        val kind = pending.entryKind ?: return game.copy(pending = null, rolledBack = pending)
        val displacing = log.entries.drop((pending.seq - 1).toInt())
        val offerArrived = kind == EntryKind.MOVE && displacing.any { it.side != game.seat.side && it.entryKind == EntryKind.DRAW_OFFER }
        val again = if (offerArrived) null else log.draft(
            game.seat.side, kind,
            move = pending.uci?.let { log.game.position.moveFromUci(it) },
            rematch = pending.rematch,
            serverNow = serverNow(),
            contactKey = pending.contactKey,
        )
        return if (again != null) game.copy(pending = again) else game.copy(pending = null, rolledBack = pending)
    }

    /** What the Relay's bookkeeping says that the phone's log doesn't, or null when they agree. */
    private fun disagreement(game: CorrespondenceGame, view: GameView): String? {
        val log = game.log ?: return "the saved log doesn't replay"
        val closed = view.status == "closed"
        return when {
            view.latestSeq != log.latestSeq -> "the Relay has ${view.latestSeq} entries, this phone ${log.latestSeq}"
            view.latestPly != log.game.ply -> "the Relay is at ply ${view.latestPly}, this phone at ${log.game.ply}"
            closed != log.closed -> if (closed) "the Relay closed the log, but the Game goes on here" else "the Game is over here (${log.game.result}), but the Relay's log is open"
            view.openDrawBy != log.game.openDrawOffer -> "the open draw offer differs"
            // v1's deadline is the phone's to compute; on v2 Outage Grace can move it, so the Relay's is taken as reported.
            game.major == Major.V1 && !closed && view.deadline != log.deadline -> "the deadline differs"
            game.major != Major.V1 && !closed && view.deadline != null && view.deadline < (log.deadline ?: 0) -> "the Relay's Deadline is before this phone's"
            view.ended?.ranOut != null && log.game.events.lastOrNull() !is LostOnTime -> "the Relay ended the Game on time, this phone didn't"
            view.ended?.ranOut != null && view.ended.result != log.timeResult -> "the Relay's Result for the time loss is ${view.ended.result}, this phone's log has ${log.timeResult}"
            view.rematch?.offeredBy != log.rematch?.offeredBy || view.rematch?.gameId != log.rematch?.ref?.gameId -> "the rematch offer differs"
            view.rematch != null && view.rematch.answer != when (log.rematch?.accepted) { true -> "accept"; false -> "decline"; null -> null } -> "the rematch answer differs"
            else -> null
        }
    }

    /** [game] after the Relay refused to read it (or to act on it) with [error]. */
    private fun afterRefusedRead(game: CorrespondenceGame, error: RelayError): CorrespondenceData = when {
        error.needsUpdate -> data.with(game.halted(HaltReason.NEEDS_UPDATE, error.detail.message))
        // This phone's own cancel, answered (PV81).
        error.code == ErrorCode.GAME_NOT_FOUND && game.cancelling -> data.without(game.gameId)
        // The Opponent cancelled (PV81): a pending entry is dropped unsent, and an invite this phone still
        // held as waiting was started and then cancelled.
        error.code == ErrorCode.GAME_NOT_FOUND && error.detail.cancelled == true ->
            data.with(game.copy(pending = null, drawOfferHeld = false, invite = null).halted(HaltReason.CANCELLED, pendingDropped = game.pending != null))
        error.code == ErrorCode.GAME_NOT_FOUND ->
            // An invite that expired or was cancelled drops its row (G2); a started Game was deleted (C6).
            // A Contact Invite of this phone's that wasn't being cancelled lapsed: its Contact's page says so.
            if (game.stage == Stage.WAITING) {
                val lapsed = game.contactId?.takeIf { game.contactInvite != null && game.invite?.cancelling != true }?.let(data::contact)
                data.without(game.gameId).let { d -> if (lapsed != null) d.with(lapsed.copy(unanswered = true)) else d }
            } else data.with(game.halted(HaltReason.GONE))
        error.code == ErrorCode.BAD_SEAT_SECRET -> data.with(game.halted(HaltReason.SEAT_LOST))
        else -> data
    }

    private fun refusal(error: RelayError): Refusal = when {
        error.needsUpdate -> Refusal.NEEDS_UPDATE
        else -> when (error.code) {
            ErrorCode.INVITE_NOT_FOUND -> Refusal.INVITE_NOT_FOUND
            ErrorCode.INVITE_USED -> Refusal.INVITE_USED
            ErrorCode.INVITE_REDEEMED -> Refusal.ALREADY_REDEEMED
            ErrorCode.RATE_LIMITED -> Refusal.RATE_LIMITED
            ErrorCode.GAME_NOT_FOUND -> Refusal.NO_SUCH_GAME
            ErrorCode.BAD_SEAT_SECRET -> Refusal.HALTED
            else -> Refusal.NOT_ALLOWED
        }
    }

    /**
     * This Game stopped for [reason]; an "Update Chess" stop records this Tool's version (V6), every other
     * stop when it stopped (PV101), kept if the Game had stopped already.
     */
    private fun CorrespondenceGame.halted(reason: HaltReason, detail: String = "", pendingDropped: Boolean = false): CorrespondenceGame {
        val update = reason == HaltReason.NEEDS_UPDATE
        val stoppedAt = if (update) null else halt?.stoppedAt ?: serverNow()
        return copy(halt = Halt(reason, detail, toolVersion.takeIf { update }, pendingDropped, stoppedAt))
    }

    companion object {
        /** The cap on Games at once (E7, F9). */
        const val MAX_GAMES = 5

        /**
         * The slots of the cap of five in use (E7, F9, PV77): Games being played, open invites (unused
         * codes, the user's rematch offers and Contact Invites), Seats being taken, an open Ticket and a
         * Contact Invite still being opened (PV79). The cap refuses at
         * [MAX_GAMES], and Play online's title shows the same count.
         */
        fun slotsUsed(games: List<CorrespondenceGame>, seats: List<PendingSeat>, ticket: OpenTicket?, contacts: List<Contact> = emptyList()): Int =
            games.count { it.holdsASlot } + seats.count { !it.withdrawing } + (if (ticket?.open == true) 1 else 0) +
                contacts.count { it.opening?.withdrawing == false }

        /** Send attempts per pending entry in one call, each after reading what displaced it. */
        const val MAX_ROUNDS = 4

        /** A Game that is over is read this long after its Result, so a rematch offer from the other Seat is seen (the invite's 48 h). */
        const val REMATCH_WINDOW_MS = 48 * 3_600_000L

        /** The default opponent label's length: the first characters of the Invite Code (F11). */
        const val LABEL_LENGTH = 4

        /** The default Opponent Label of a Game Find an opponent paired, which has no Invite Code: its id's first characters, in upper case. */
        fun matchedLabel(gameId: String): String = gameId.take(LABEL_LENGTH).uppercase()

        /** The longest Opponent Label a rename keeps. */
        const val MAX_LABEL = 16
    }
}

/** The online notice's version: 1 said Games are public (0.7.0), 2 says who receives the IP address (0.7.1). */
const val NOTICE_VERSION = 2
