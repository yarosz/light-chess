package com.yarosz.chess.relay

import com.yarosz.chess.rules.Result
import com.yarosz.chess.rules.Side
import java.security.SecureRandom
import java.util.Base64
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * The Relay's wire protocol, v3.0 requests over Games of every pin (protocol/protocol.md, ADR 0002):
 * constants, every request and response body, and the error codes. Pure Kotlin, no network:
 * [RelayClient] sends these through a [RelayTransport], each as one [Route].
 *
 * Versions (E9, R6, protocol.md "Versions in v3"): every request goes to `/v3/` and every body but an
 * append carries [REQUEST_VERSION]. A Game keeps the pin ([Major]) the Relay gave it, and an append
 * carries that pin. A later minor only adds optional fields, kinds and endpoints, so [json] ignores
 * fields it doesn't know; an unknown kind in a Game's log is the Correspondence Game's question (it
 * stops as "Update Chess").
 */
object Protocol {
    /** A batched sync reads at most this many Games (E7). */
    const val MAX_SYNC_GAMES = 5

    /** A request body is at most this many bytes (R5); the phone's bodies are far below it. */
    const val MAX_BODY_BYTES = 4_096

    const val DAY_MS = 86_400_000L

    /** The `v` of every body the phone sends but an append, whose `v` is its Game's pin. */
    const val REQUEST_VERSION = "3.0"

    /** Days per Move a Game may have (C2); 3 is the default. */
    val DAYS_PER_MOVE = listOf(1, 3, 7)
    const val DEFAULT_DAYS_PER_MOVE = 3

    /** A Game's id as the Relay hands it out: 64 lowercase hex characters. */
    fun isGameId(text: String): Boolean = GAME_ID.matches(text)

    /** A seat secret or a join token: 32 bytes as unpadded base64url, 43 characters. */
    fun isToken(text: String): Boolean = TOKEN.matches(text)

    /**
     * A live ticket as the Relay writes it: 134 base64url characters, the last canonical (`A`, `Q`, `g`
     * or `w`), protocol.md "The ticket". The Relay refuses any other upgrade with `400 bad_request`.
     */
    fun isLiveTicket(text: String): Boolean = LIVE_TICKET.matches(text)

    /** A digest (`hash`): the rules core's Position.digest, 64 lowercase hex characters. */
    fun isDigest(text: String): Boolean = GAME_ID.matches(text)

    /** Whether the version [v] is [major].[minor] or later, compared as numbers; false when [v] is null or isn't a version. */
    fun atLeast(v: String?, major: Int, minor: Int): Boolean {
        val (a, b) = VERSION_TEXT.matchEntire(v ?: return false)?.destructured ?: return false
        return a.toInt() > major || a.toInt() == major && b.toInt() >= minor
    }

    /** The major of a `major.minor` version, or null when [v] isn't one. */
    fun majorOf(v: String): Int? = VERSION_TEXT.matchEntire(v)?.groupValues?.get(1)?.toIntOrNull()

    /** A Result as a v2 final Move's `result` carries it: `1-0`, `0-1` or `1/2-1/2`; null for none. */
    fun resultText(result: Result?): String? = when (result) {
        null -> null
        is Result.Draw -> "1/2-1/2"
        is Result.Win -> if (result.winner == Side.WHITE) "1-0" else "0-1"
    }

    /**
     * The codec for every body: unknown fields ignored, absent optional fields left out (the Relay
     * refuses a `null` where a field must be absent, such as `uci` on a `resign`).
     */
    val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = true
    }

    private val VERSION_TEXT = Regex("""(\d{1,4})\.(\d{1,4})""")
    private val GAME_ID = Regex("[0-9a-f]{64}")
    private val TOKEN = Regex("[A-Za-z0-9_-]{43}")
    private val LIVE_TICKET = Regex("[A-Za-z0-9_-]{133}[AQgw]")
}

/**
 * [Side] on the wire: `"white"` or `"black"`. Anything else fails the body, so a response the phone
 * can't read is never half read.
 */
object WireSide : KSerializer<Side> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("com.yarosz.chess.relay.WireSide", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: Side) = encoder.encodeString(name(value))

    override fun deserialize(decoder: Decoder): Side = when (val text = decoder.decodeString()) {
        "white" -> Side.WHITE
        "black" -> Side.BLACK
        else -> throw SerializationException("unknown side \"$text\"")
    }

    fun name(side: Side): String = if (side == Side.WHITE) "white" else "black"
}

/**
 * A Game's pin (E9, protocol.md "Versions in v3"): what the Game is, its entries and its rules, for its
 * whole life. The Relay gives it; the phone never chooses one, but a rematch asks for its old Game's.
 * Every request goes to `/v3/` whatever the pin, so a pin is never a path.
 */
enum class Major(val number: Int, val version: String) {
    /** Late Moves accepted, a timeout claim ends the Game (R3). */
    V1(1, "1.0"),

    /** A typed Time Control; the Relay ends a Game whose Deadline has passed (`time_up`, `ended`); no claim. */
    V2(2, "2.0"),

    /** v2's entries and rules: v3.0 changed only how requests are sent. */
    V3(3, "3.0"),
    ;

    companion object {
        /** The pin of version [v], or null when the phone doesn't know it. */
        fun of(v: String): Major? = Protocol.majorOf(v)?.let { n -> entries.firstOrNull { it.number == n } }
    }
}

/**
 * A Game's Time Control (protocol v2, CONTEXT.md): `{"kind":"correspondence","days":3}` on the wire.
 * v1 bodies carry `daysPerMove` instead, read as [Correspondence]. A kind this version doesn't know,
 * or days outside 1, 3 and 7, reads as [Unknown]: the phone shows "Update Chess to continue this game"
 * and never plays it. `live` is reserved by the protocol and refused by the 2.0 Relay.
 */
@Serializable(with = TimeControlSerializer::class)
sealed interface TimeControl {
    data class Correspondence(val days: Int) : TimeControl {
        init {
            require(days in Protocol.DAYS_PER_MOVE) { "days per Move is 1, 3 or 7" }
        }
    }

    data class Unknown(val kind: String) : TimeControl

    companion object {
        /** A v1 body's `daysPerMove`, or a v2 kind's days, as a Time Control. */
        fun days(days: Int): TimeControl = if (days in Protocol.DAYS_PER_MOVE) TimeControl.Correspondence(days) else Unknown("correspondence")
    }
}

object TimeControlSerializer : KSerializer<TimeControl> {
    override val descriptor: SerialDescriptor = JsonObject.serializer().descriptor

    override fun serialize(encoder: Encoder, value: TimeControl) {
        val control = value as? TimeControl.Correspondence ?: throw SerializationException("the phone never sends a Time Control it doesn't know")
        (encoder as JsonEncoder).encodeJsonElement(buildJsonObject { put("kind", "correspondence"); put("days", control.days) })
    }

    override fun deserialize(decoder: Decoder): TimeControl {
        val o = (decoder as JsonDecoder).decodeJsonElement() as? JsonObject ?: throw SerializationException("a Time Control is an object")
        val kind = (o["kind"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: throw SerializationException("a Time Control without its kind")
        val days = (o["days"] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull
        return if (kind == "correspondence" && days != null) TimeControl.days(days) else TimeControl.Unknown(kind)
    }
}

/**
 * How a v2 Game's log closed, on a read (`ended`): `final-move`, `resignation`, `agreement` or `time`.
 * [side] is the resigning side or the side that ran out; [result] the final Move's, or, for `time`,
 * the stored `timeResult`'s (absent until one is stored).
 */
@Serializable
data class Ended(
    val reason: String,
    @Serializable(with = WireSide::class) val side: Side? = null,
    val result: String? = null,
) {
    /** The side that ran out of time, when the Relay ended the Game on time. */
    val ranOut: Side? get() = side.takeIf { reason == TIME }

    companion object {
        const val TIME = "time"
    }
}

/** The kinds of entry (C4, E8, contradiction 9). A later minor may add kinds. */
enum class EntryKind(val wire: String) {
    MOVE("move"),
    RESIGN("resign"),
    DRAW_OFFER("drawOffer"),
    DRAW_ACCEPT("drawAccept"),
    DRAW_DECLINE("drawDecline"),

    /** v1 only: a v2 Game ends on time by itself. */
    CLAIM("claim"),
    REMATCH_OFFER("rematchOffer"),
    REMATCH_ACCEPT("rematchAccept"),
    REMATCH_DECLINE("rematchDecline"),

    /**
     * v2 and v3 Games: one Seat's offer of a Contact, with its Contact key (v3.2, PV70), or an older
     * client's half, which no Chess sent and the phone ignores. It changes nothing in the Game.
     */
    CONTACT_OFFER("contactOffer"),

    /**
     * v2 only: the Result of a Game the Relay closed by time, as one phone's rules core derives it
     * (PV36). It changes nothing in the Game; the other phone compares it with its own.
     */
    TIME_RESULT("timeResult"),
    ;

    val isRematch: Boolean get() = this == REMATCH_OFFER || this == REMATCH_ACCEPT || this == REMATCH_DECLINE

    companion object {
        /** The kind named [wire], or null for a kind this version doesn't know. */
        fun of(wire: String): EntryKind? = entries.firstOrNull { it.wire == wire }
    }
}

/** A rematch offer's new Game, carried in the old Game's log (E8). The join token takes its other Seat. */
@Serializable
data class RematchRef(val gameId: String, val joinToken: String)

/**
 * One entry of a Game's log, as the Relay returns it: one Game Event, or a rematch entry once the
 * log is closed. [kind] stays text so that a kind from a later minor still reads; [entryKind] is
 * null for one. [end] is `true` or absent (R2); on v2 the final Move also carries its [result], and
 * so does a `timeResult`.
 */
@Serializable
data class LogEntry(
    val v: String,
    val gameId: String,
    val seq: Long,
    val ply: Int,
    @Serializable(with = WireSide::class) val side: Side,
    val kind: String,
    val uci: String? = null,
    val end: Boolean? = null,
    val hash: String,
    val rematch: RematchRef? = null,
    val serverTime: Long,
    val result: String? = null,
    /** v3.2, on a `contactOffer`: the sender's Contact key, until the Relay forgets it. */
    val contactKey: String? = null,
    /** v2, on a `contactOffer`: an older client's half. No Chess sends one, and none makes a Contact. */
    val contact: String? = null,
    /** On a `contactOffer` whose key or half the Relay has forgotten. */
    val contactForgotten: Boolean? = null,
) {
    val entryKind: EntryKind? get() = EntryKind.of(kind)

    /**
     * Whether this stored entry is the one [append] asked for: what the Relay's idempotent retry
     * compares. A Contact key the Relay has forgotten matches any (v3.2).
     */
    fun matches(append: Append, side: Side): Boolean =
        seq == append.seq && this.side == side && kind == append.kind && ply == append.ply && uci == append.uci &&
            (end == true) == (append.end == true) && hash == append.hash && rematch == append.rematch && result == append.result &&
            (contactKey == append.contactKey || contactForgotten == true)

    /** This entry without what the Relay forgets: what the phone keeps in its log (a Contact key is kept with its exchange). */
    val kept: LogEntry get() = if (contactKey == null && contact == null && contactForgotten == null) this else copy(contactKey = null, contact = null, contactForgotten = null)
}

/**
 * An entry the phone appends, without the fields the Relay stamps (side, serverTime): `POST /v3/events`
 * sends it beside its Game's id. [v] is the Game's pin, also in a Pending Entry an older Chess saved.
 */
@Serializable
data class Append(
    val v: String,
    val seq: Long,
    val ply: Int,
    val kind: String,
    val uci: String? = null,
    val end: Boolean? = null,
    val hash: String,
    val rematch: RematchRef? = null,
    val result: String? = null,
    /** v3.2: this Seat's Contact key, on its `contactOffer` only. */
    val contactKey: String? = null,
) {
    init {
        require(end == null || end) { "end is true or absent (R2)" }
    }

    val entryKind: EntryKind? get() = EntryKind.of(kind)
}

@Serializable
data class AppendReply(val entry: LogEntry)

/** How the other Seat of a new Game is passed: an Invite Code by hand, or a join token through a rematch offer. */
enum class InviteKind(val wire: String) { CODE("code"), TOKEN("token") }

/** `POST /v3/games`. [gameV], the pin asked for, only in a rematch: without it the Relay gives its default pin. */
@Serializable
data class CreateRequest(
    val v: String,
    val gameV: String? = null,
    @Serializable(with = WireSide::class) val side: Side,
    val timeControl: TimeControl,
    val invite: String,
)

/**
 * `201` from `POST /v3/games`: the creator's Seat, and exactly one of [inviteCode] or [joinToken]. [v]
 * is the Game's pin; a v1 Game, created by an older Chess, carried [daysPerMove].
 */
@Serializable
data class Created(
    val v: String,
    val gameId: String,
    @Serializable(with = WireSide::class) val side: Side,
    val daysPerMove: Int? = null,
    val timeControl: TimeControl? = null,
    val seatSecret: String,
    val inviteCode: String? = null,
    val joinToken: String? = null,
    val inviteExpiresAt: Long,
    val serverTime: Long,
) {
    val control: TimeControl? get() = timeControl ?: daysPerMove?.let(TimeControl::days)
}

/** `POST /v3/invites/redeem`, with the seat secret this phone chose (W9). */
@Serializable
data class RedeemRequest(val v: String, val inviteCode: String, val seatSecret: String) {
    override fun toString() = "RedeemRequest($v)"
}

/** `POST /v3/games/join`, with the seat secret this phone chose (W9). */
@Serializable
data class JoinRequest(val v: String, val gameId: String, val joinToken: String, val seatSecret: String) {
    override fun toString() = "JoinRequest($v)"
}

/** A body that names one Game: `POST /v3/invites/cancel` and `POST /v3/live/ticket`, each with the Seat's bearer. */
@Serializable
data class GameRef(val v: String, val gameId: String) {
    override fun toString() = "GameRef($v)"
}

/** A body with nothing but its version: `POST /v3/match/cancel`, whose Ticket is its bearer's. */
@Serializable
data class Versioned(val v: String)

/**
 * `200` from redeem or join: the other Seat. [v] is the Game's pinned version; [startedAt] starts
 * White's clock. The Relay doesn't send the secret back (the phone chose it): [seatSecret] is the one
 * [RelayClient] sent, filled in by the client.
 */
@Serializable
data class Redeemed(
    val v: String,
    val gameId: String,
    @Serializable(with = WireSide::class) val side: Side,
    val daysPerMove: Int? = null,
    val timeControl: TimeControl? = null,
    val startedAt: Long,
    val serverTime: Long,
    val seatSecret: String = "",
) {
    val control: TimeControl? get() = timeControl ?: daysPerMove?.let(TimeControl::days)

    override fun toString() = "Redeemed($gameId, $side)"
}

/**
 * The joining Seat's secret (W9, C3): 32 random bytes from the platform's secure generator, as unpadded
 * base64url, chosen by the phone and written to its file before the redeem or join is sent, so a
 * retry after a lost response sends the same one and gets the same Seat back.
 */
object SeatSecrets {
    private val random = SecureRandom()

    fun fresh(): String {
        val bytes = ByteArray(32).also(random::nextBytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }
}

/** `POST /v3/contact-invites/open` (v3, protocol.md "Contacts"): opens id(n) with the seat secret this phone chose (W9). */
@Serializable
data class ContactInviteOpen(
    val v: String,
    val contactInviteId: String,
    @Serializable(with = WireSide::class) val side: Side,
    val timeControl: TimeControl,
    val seatSecret: String,
) {
    override fun toString() = "ContactInviteOpen($v, $side, $timeControl)"
}

/** `POST /v3/contact-invites/read` and `/cancel`: the id alone (the cancel with the creator's bearer). */
@Serializable
data class ContactInviteRef(val v: String, val contactInviteId: String) {
    override fun toString() = "ContactInviteRef($v)"
}

/** `POST /v3/contact-invites/redeem`, with the seat secret this phone chose (W9). */
@Serializable
data class ContactInviteRedeem(val v: String, val contactInviteId: String, val seatSecret: String) {
    override fun toString() = "ContactInviteRedeem($v)"
}

/** `201` (or `200` for a retry with the same secret) from the open: the creator's Seat of a waiting Game. [v] is the Game's pin. */
@Serializable
data class ContactInviteOpened(
    val v: String,
    val gameId: String,
    @Serializable(with = WireSide::class) val side: Side,
    val timeControl: TimeControl,
    val inviteExpiresAt: Long,
    val serverTime: Long,
)

/** `200` from the read, while the invite at an id is open: the joiner's [side], the Time Control and when it expires. */
@Serializable
data class ContactInviteView(
    val timeControl: TimeControl,
    @Serializable(with = WireSide::class) val side: Side,
    val inviteExpiresAt: Long,
)

/** `200` from `POST /v3/invites/cancel`. */
@Serializable
data class Cancelled(val cancelled: Boolean, val gameId: String)

/** The rematch bookkeeping of `GET events`: who offered, the new Game, and the answer once given. */
@Serializable
data class RematchStatus(
    @Serializable(with = WireSide::class) val offeredBy: Side,
    val gameId: String,
    val answer: String? = null,
)

/** A Game as one of its Seats sees it: each `/v3/sync` result, with the fields of the Game's pin. */
@Serializable
data class GameView(
    val v: String,
    val gameId: String,
    /** `waiting`, `active` or `closed`. */
    val status: String,
    @Serializable(with = WireSide::class) val side: Side,
    val daysPerMove: Int? = null,
    val timeControl: TimeControl? = null,
    val createdAt: Long,
    val startedAt: Long? = null,
    val inviteExpiresAt: Long? = null,
    val latestSeq: Long,
    val latestPly: Int,
    @Serializable(with = WireSide::class) val openDrawBy: Side? = null,
    val deadline: Long? = null,
    val rematch: RematchStatus? = null,
    val serverTime: Long,
    val entries: List<LogEntry> = emptyList(),
    /** v2: how the log closed, once it has. */
    val ended: Ended? = null,
    /** 3.4: present when both Tickets had a note, so the Game is rated; only its presence is read (PV81). */
    val rating: JsonElement? = null,
) {
    val waiting: Boolean get() = status == "waiting"

    val control: TimeControl? get() = timeControl ?: daysPerMove?.let(TimeControl::days)
}

/** `POST /v3/sync`: one Game to read, with its own Seat's secret. */
@Serializable
data class SyncItem(val gameId: String, val seatSecret: String, val since: Long) {
    override fun toString() = "SyncItem(since=$since)"
}

@Serializable
data class SyncRequest(val v: String, val games: List<SyncItem>)

/** One Game's answer in a batch: [game] when [ok], else [error]. */
@Serializable
data class SyncResult(val gameId: String, val ok: Boolean, val game: GameView? = null, val error: ErrorDetail? = null)

@Serializable
data class SyncReply(val results: List<SyncResult>)

/** `GET /health`. */
@Serializable
data class Health(val status: String, val protocol: String, val majors: List<Int>, val commit: String? = null)

/** `POST /v3/match` (Find an opponent): a Ticket for [timeControl], with the Seat's secret this phone chose (W9). */
@Serializable
data class NewTicket(val v: String, val timeControl: TimeControl, val seatSecret: String) {
    override fun toString() = "NewTicket($v, $timeControl)"
}

/** A Ticket's state as the Relay answers it (`POST`, `GET /v3/match`), before [RelayClient] reads it as a [Ticket]. [v] is a matched Game's pin. */
@Serializable
data class TicketBody(
    val status: String,
    val ticketExpiresAt: Long? = null,
    val v: String? = null,
    val gameId: String? = null,
    @Serializable(with = WireSide::class) val side: Side? = null,
    val timeControl: TimeControl? = null,
    val startedAt: Long? = null,
    val serverTime: Long? = null,
    /**
     * 2.1, on a `waiting` answer: the other Time Controls at which a Ticket opened before this one
     * waits, in the Relay's offer order; absent when there are none (protocol.md "Switching Time
     * Control (v2.1)").
     * Kept as JSON so that one element this phone can't read is dropped, not the whole answer.
     */
    val waitingTimeControls: List<JsonElement>? = null,
)

/** `POST /v3/match/switch` (PV61): the waiting Ticket, named by its bearer secret, switches to [timeControl]. */
@Serializable
data class SwitchTicket(val v: String, val timeControl: TimeControl)

/** A Ticket (Find an opponent) as the Relay sees it: still waiting, or matched into a new Game. */
sealed interface Ticket {
    /**
     * Waiting until [expiresAt]. [waitingDays] (2.1): the days per Move of the other Time Controls at
     * which an older Ticket waits, the ones this phone may Switch to, in the Relay's offer order;
     * empty from a 2.0 Relay.
     */
    data class Waiting(val expiresAt: Long, val waitingDays: List<Int> = emptyList()) : Ticket

    /** The Relay paired this Ticket: its secret is the Seat's of [gameId], on [side], in a Game pinned [v]. */
    data class Matched(val gameId: String, val side: Side, val timeControl: TimeControl, val startedAt: Long, val serverTime: Long, val v: String) : Ticket
}

/** `200` from `POST /v3/match/cancel`. */
@Serializable
data class TicketCancelled(val cancelled: Boolean)

/** The one error shape; the fields after [message] come with some codes only. */
@Serializable
data class ErrorDetail(
    val code: String,
    val message: String = "",
    val latestSeq: Long? = null,
    val deadline: Long? = null,
    val gameV: String? = null,
    val majors: List<Int>? = null,
    /** `time_up`: the side that ran out. */
    @Serializable(with = WireSide::class) val side: Side? = null,
    /** 3.5, `game_not_found`: the Game was cancelled before White's first Move (PV81). */
    val cancelled: Boolean? = null,
    /** 3.5, `cancel_too_early`: when Black's cancel of a rated Game opens, in the Relay's time. */
    val opensAt: Long? = null,
)

@Serializable
data class ErrorBody(val error: ErrorDetail)

/** The Relay's error codes (protocol/protocol.md "Errors"). Phones branch on these only; [UNKNOWN] is one from a later version. */
enum class ErrorCode(val wire: String) {
    BAD_REQUEST("bad_request"),
    UNSUPPORTED_VERSION("unsupported_version"),
    BAD_SEAT_SECRET("bad_seat_secret"),
    NOT_YOUR_TURN("not_your_turn"),
    NOT_FOUND("not_found"),
    GAME_NOT_FOUND("game_not_found"),
    INVITE_NOT_FOUND("invite_not_found"),
    METHOD_NOT_ALLOWED("method_not_allowed"),
    VERSION_MISMATCH("version_mismatch"),
    INVITE_USED("invite_used"),
    INVITE_REDEEMED("invite_redeemed"),
    GAME_NOT_STARTED("game_not_started"),
    SEQ_CONFLICT("seq_conflict"),
    GAME_CLOSED("game_closed"),
    REMATCH_ALREADY_OFFERED("rematch_already_offered"),
    NO_REMATCH_OFFER("no_rematch_offer"),
    REMATCH_ANSWERED("rematch_answered"),
    CLAIM_TOO_EARLY("claim_too_early"),
    DRAW_ALREADY_OFFERED("draw_already_offered"),
    NO_DRAW_OFFER("no_draw_offer"),
    GAME_NOT_OVER("game_not_over"),
    LOG_FULL("log_full"),
    BODY_TOO_LARGE("body_too_large"),
    UPGRADE_REQUIRED("upgrade_required"),
    RATE_LIMITED("rate_limited"),
    UNSUPPORTED_TIME_CONTROL("unsupported_time_control"),
    TICKET_NOT_FOUND("ticket_not_found"),
    TIME_UP("time_up"),
    TICKET_MATCHED("ticket_matched"),
    CONTACT_ALREADY_OFFERED("contact_already_offered"),
    MATCHMAKER_FULL("matchmaker_full"),

    /** 2.1: a Switch named a Time Control at which no older Ticket waits any more; this Ticket still waits, unchanged. */
    NO_TICKET_WAITING("no_ticket_waiting"),

    /** 3.1, the Referee: a `move` whose `uci` is not legal in the Position. */
    ILLEGAL_MOVE("illegal_move"),

    /** 3.1, the Referee: a `move`'s `end` or `result`, or a `timeResult`'s `result`, that the rules don't give. */
    WRONG_RESULT("wrong_result"),

    /** 3.1, the Referee: an entry whose `hash` is not the Position's digest. */
    WRONG_HASH("wrong_hash"),

    /** 3.5: a cancel came after White's first Move was stored; the Game goes on (PV81). */
    MOVE_PLAYED("move_played"),

    /** 3.5: Black's cancel of a rated Game before it opens (`opensAt`). */
    CANCEL_TOO_EARLY("cancel_too_early"),

    /** 3.5: White's cancel of a rated Game, which White can never cancel. */
    CANCEL_NOT_ALLOWED("cancel_not_allowed"),
    UNKNOWN(""),
    ;

    /** The Referee refused the entry (3.1): it was not stored, and the Game goes on. */
    val referee: Boolean get() = this == ILLEGAL_MOVE || this == WRONG_RESULT || this == WRONG_HASH

    companion object {
        fun of(wire: String): ErrorCode = entries.firstOrNull { it.wire == wire && it != UNKNOWN } ?: UNKNOWN
    }
}

/** A refusal from the Relay: its HTTP [status], the [code] and the fields that come with it. */
data class RelayError(val status: Int, val detail: ErrorDetail, val retryAfterSeconds: Long? = null) {
    val code: ErrorCode get() = ErrorCode.of(detail.code)

    /**
     * `unsupported_version`, `version_mismatch` or `unsupported_time_control`, on any endpoint: "Update
     * Chess to continue this game" (E9, R6).
     */
    val needsUpdate: Boolean
        get() = code == ErrorCode.UNSUPPORTED_VERSION || code == ErrorCode.VERSION_MISMATCH || code == ErrorCode.UNSUPPORTED_TIME_CONTROL
}

/**
 * Invite Codes (C3): 8 characters of Crockford base32, shown as `ABCD-EFGH`. The phone reads a typed
 * code as the Relay does, so a code that can't be one is refused before it costs a redemption
 * against the rate limit (F11).
 */
object InviteCodes {
    private const val CROCKFORD = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"

    /** The canonical 8 characters of [typed] (any case, `-` and spaces ignored, O as 0, I and L as 1), or null. */
    fun normalize(typed: String): String? {
        val code = typed.uppercase().filterNot { it == '-' || it.isWhitespace() }
            .replace('O', '0').replace('I', '1').replace('L', '1')
        return code.takeIf { it.length == 8 && it.all { c -> c in CROCKFORD } }
    }

    /** `ABCDEFGH` as `ABCD-EFGH`. */
    fun display(code: String): String = normalize(code)?.let { "${it.take(4)}-${it.drop(4)}" } ?: code
}

/**
 * `200` from `POST /v3/live/ticket`: the one-use [ticket] that opens `GET /v3/live` once. Its
 * `expiresAt` is the Relay's clock, which the phone never compares with its own, so it isn't read.
 */
@Serializable
data class LiveTicket(val ticket: String) {
    override fun toString() = "LiveTicket"
}

/**
 * What the Relay sends down a Game's live socket (`GET /v3/live`, G3): presence, a
 * pushed entry, or an error. The phone sends only [PING]. A message of a type this version doesn't
 * know reads as null (a later minor may add types), as does one it can't read.
 */
sealed interface LiveFrame {
    companion object {
        /** The phone's only message: sent every 5 seconds while the Game's board shows (W7). */
        const val PING = """{"type":"ping"}"""

        fun decode(text: String): LiveFrame? = try {
            val message = Protocol.json.parseToJsonElement(text).jsonObject
            when ((message["type"] as? JsonPrimitive)?.contentOrNull) {
                "presence" -> Protocol.json.decodeFromJsonElement(LivePresence.serializer(), message)
                "entry" -> Protocol.json.decodeFromJsonElement(LiveEntry.serializer(), message)
                "error" -> Protocol.json.decodeFromJsonElement(LiveError.serializer(), message)
                else -> null
            }
        } catch (e: SerializationException) {
            null
        } catch (e: IllegalArgumentException) {
            null
        }
    }
}

/**
 * `{ "type": "presence", "live", "opponent", "serverTime" }`: whether each Seat is here, that is has
 * an open socket the Relay heard from in the last 10 seconds. [live] is true only when both are.
 */
@Serializable
data class LivePresence(val live: Boolean, val opponent: String, val serverTime: Long) : LiveFrame {
    val opponentHere: Boolean get() = opponent == "here"
}

/** `{ "type": "entry", "entry" }`: an entry the Relay just stored. The phone reads it with `POST /v3/sync`. */
@Serializable
data class LiveEntry(val entry: LogEntry) : LiveFrame

/** `{ "type": "error", "code" }`: the Relay refused a message (R5). */
@Serializable
data class LiveError(val code: String) : LiveFrame
