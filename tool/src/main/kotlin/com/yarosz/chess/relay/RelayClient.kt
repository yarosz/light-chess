package com.yarosz.chess.relay

import com.yarosz.chess.rules.Side
import java.io.IOException
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonElement

/** What one call to the Relay came to. */
sealed interface RelayReply<out T> {
    /** The Relay answered with [value]; [status] tells a new entry (201) from a matching retry (200). */
    data class Ok<T>(val value: T, val status: Int) : RelayReply<T>

    /** The Relay refused, with one of the protocol's error codes. */
    data class Refused(val error: RelayError) : RelayReply<Nothing>

    /**
     * No answer the phone can use: no response at all (offline, a timeout, a lost response), a 5xx
     * (a Relay restart or an outage), or a body that isn't the protocol's. The request may or may not
     * have been acted on; try again later.
     */
    data class Unreachable(val why: String) : RelayReply<Nothing>
}

/**
 * The Relay's endpoints (protocol/protocol.md "Endpoints"), typed. Every call returns a [RelayReply] and
 * never throws for anything the network or the Relay does. A call about a Game goes to its pinned
 * [Major]'s path; an [Append] names its major in its `v`. The live WebSocket (`/live`) is
 * [OkHttpLiveConnector]'s.
 */
class RelayClient(private val transport: RelayTransport) {

    suspend fun health(): RelayReply<Health> = call(RelayRequest("GET", "/health"), Health.serializer())

    /**
     * Creates a Game on [major] with the creator's [side] and [timeControl] (C2, C3), passed by an
     * Invite Code or a join token. v1's body carries the days as `daysPerMove`.
     */
    suspend fun create(side: Side, timeControl: TimeControl.Correspondence, invite: InviteKind, major: Major = Major.CURRENT): RelayReply<Created> {
        val body = if (major == Major.V1) CreateRequest(major.version, side, daysPerMove = timeControl.days, invite = invite.wire)
        else CreateRequest(major.version, side, timeControl = timeControl, invite = invite.wire)
        return post("${major.path}/games", null, body, CreateRequest.serializer(), Created.serializer())
            .checked { Protocol.isGameId(it.gameId) && Protocol.isToken(it.seatSecret) && it.side == side && it.control == timeControl &&
                if (invite == InviteKind.CODE) it.inviteCode?.let(InviteCodes::normalize) != null else it.joinToken?.let(Protocol::isToken) == true }
    }

    /**
     * Takes the other Seat with an Invite Code, already [InviteCodes.normalize]d, and [seatSecret], the
     * secret this phone chose (W9), on [major]. Sent again with the same secret, it answers the same Seat.
     */
    suspend fun redeem(code: String, seatSecret: String = SeatSecrets.fresh(), major: Major = Major.CURRENT): RelayReply<Redeemed> =
        post("${major.path}/invites/${requireNotNull(InviteCodes.normalize(code))}/redeem", null, RedeemRequest(major.version, secret(seatSecret)), RedeemRequest.serializer(), Redeemed.serializer())
            .checked(::seated).withSecret(seatSecret)

    /** Takes the other Seat of a rematch Game with its join token (E8) and [seatSecret], as [redeem] does. */
    suspend fun join(gameId: String, joinToken: String, seatSecret: String = SeatSecrets.fresh(), major: Major = Major.CURRENT): RelayReply<Redeemed> =
        post("${major.path}/games/${id(gameId)}/join", null, JoinRequest(major.version, secret(seatSecret), joinToken), JoinRequest.serializer(), Redeemed.serializer())
            .checked { seated(it) && it.gameId == gameId }.withSecret(seatSecret)

    /** Cancels the creator's unredeemed invite, which deletes the Game (G2). */
    suspend fun cancelInvite(gameId: String, seatSecret: String, major: Major): RelayReply<Cancelled> =
        call(RelayRequest("DELETE", "${major.path}/games/${id(gameId)}/invite", seatSecret), Cancelled.serializer())

    /** The Game as [seatSecret]'s Seat sees it, with the entries after [since]. */
    suspend fun events(gameId: String, seatSecret: String, since: Long, major: Major): RelayReply<GameView> =
        call(RelayRequest("GET", "${major.path}/games/${id(gameId)}/events?since=$since", seatSecret), GameView.serializer())

    /** Appends one entry to its `v`'s major, compare-and-swap on its seq; a repeat of a stored entry answers 200 with it (C8). */
    suspend fun append(gameId: String, seatSecret: String, append: Append): RelayReply<LogEntry> {
        val major = requireNotNull(Major.of(append.v)) { "an entry of a major the phone doesn't speak" }
        return when (val reply = post("${major.path}/games/${id(gameId)}/events", seatSecret, append, Append.serializer(), AppendReply.serializer())) {
            is RelayReply.Ok -> RelayReply.Ok(reply.value.entry, reply.status)
            is RelayReply.Refused -> reply
            is RelayReply.Unreachable -> reply
        }
    }

    /** Reads up to [Protocol.MAX_SYNC_GAMES] Games of one [major] at once, in request order (E7). */
    suspend fun sync(items: List<SyncItem>, major: Major): RelayReply<List<SyncResult>> {
        require(items.size in 1..Protocol.MAX_SYNC_GAMES) { "a sync reads 1 to ${Protocol.MAX_SYNC_GAMES} Games" }
        return when (val reply = post("${major.path}/sync", null, SyncRequest(major.version, items), SyncRequest.serializer(), SyncReply.serializer())) {
            is RelayReply.Ok -> RelayReply.Ok(reply.value.results, reply.status)
            is RelayReply.Refused -> reply
            is RelayReply.Unreachable -> reply
        }
    }

    // ---- Find an opponent (v2) ------------------------------------------------------------------

    /**
     * Asks the Matchmaker for an opponent with the same [timeControl], as [seatSecret]'s Ticket (W9:
     * the phone chose it and saved it first). The same secret again answers the Ticket as it is now.
     */
    suspend fun openTicket(timeControl: TimeControl.Correspondence, seatSecret: String): RelayReply<Ticket> =
        post("${Major.V2.path}/match", null, NewTicket(Major.V2.version, timeControl, secret(seatSecret)), NewTicket.serializer(), TicketBody.serializer()).ticket()

    /** [seatSecret]'s Ticket as it is now: `404 ticket_not_found` once it expired, was cancelled or never arrived. */
    suspend fun ticket(seatSecret: String): RelayReply<Ticket> =
        call(RelayRequest("GET", "${Major.V2.path}/match", secret(seatSecret)), TicketBody.serializer()).ticket()

    /** Withdraws [seatSecret]'s Ticket; `409 ticket_matched` when the Matchmaker paired it first. */
    suspend fun cancelTicket(seatSecret: String): RelayReply<TicketCancelled> =
        call(RelayRequest("DELETE", "${Major.V2.path}/match", secret(seatSecret)), TicketCancelled.serializer())

    /**
     * Switches [seatSecret]'s waiting Ticket to [timeControl] (2.1, PV61): it pairs with the older
     * Ticket waiting there, and the answer is the matched one, at [timeControl]. `409
     * no_ticket_waiting` when none waits there any more (the Ticket still waits at its own);
     * `409 ticket_matched` when it was paired first, by a Switch whose answer was lost included.
     * A Switch never answers `waiting`: such an answer is no answer the phone can use.
     */
    suspend fun switchTicket(seatSecret: String, timeControl: TimeControl.Correspondence): RelayReply<Ticket.Matched> =
        when (val reply = post("${Major.V2.path}/match/switch", secret(seatSecret), SwitchTicket(Protocol.SWITCH_VERSION, timeControl), SwitchTicket.serializer(), TicketBody.serializer()).ticket()) {
            is RelayReply.Ok -> (reply.value as? Ticket.Matched)?.let { RelayReply.Ok(it, reply.status) } ?: RelayReply.Unreachable("a Switch answered waiting")
            is RelayReply.Refused -> reply
            is RelayReply.Unreachable -> reply
        }

    /**
     * A Ticket body as a [Ticket], or no answer the phone can use when it is neither. A waiting
     * Ticket's `waitingTimeControls` keeps only the Correspondence days this phone plays, in the
     * Relay's offer order (the first of a repeated day stays).
     */
    private fun RelayReply<TicketBody>.ticket(): RelayReply<Ticket> {
        val b = when (this) {
            is RelayReply.Ok -> value
            is RelayReply.Refused -> return this
            is RelayReply.Unreachable -> return this
        }
        val ticket = when (b.status) {
            "waiting" -> b.ticketExpiresAt?.let { expiresAt ->
                val days = b.waitingTimeControls.orEmpty().mapNotNull { element ->
                    (runCatching { Protocol.json.decodeFromJsonElement(TimeControl.serializer(), element) }.getOrNull() as? TimeControl.Correspondence)?.days
                }
                Ticket.Waiting(expiresAt, days.filter { it in Protocol.DAYS_PER_MOVE }.distinct())
            }
            "matched" -> {
                val gameId = b.gameId?.takeIf(Protocol::isGameId)
                if (gameId != null && b.side != null && b.timeControl != null && b.startedAt != null) {
                    Ticket.Matched(gameId, b.side, b.timeControl, b.startedAt, b.serverTime ?: b.startedAt, b.v ?: Major.V2.version)
                } else null
            }
            else -> null
        }
        return if (ticket != null) RelayReply.Ok(ticket, (this as RelayReply.Ok).status) else RelayReply.Unreachable("a Ticket the phone can't read")
    }

    private fun seated(r: Redeemed) = Protocol.isGameId(r.gameId)

    private fun secret(seatSecret: String): String = seatSecret.also { require(Protocol.isToken(it)) { "a seat secret is 43 base64url characters" } }

    private fun RelayReply<Redeemed>.withSecret(seatSecret: String): RelayReply<Redeemed> =
        if (this is RelayReply.Ok) copy(value = value.copy(seatSecret = seatSecret)) else this

    /** A Game id goes into a path only as the Relay handed it out. */
    private fun id(gameId: String): String = gameId.also { require(Protocol.isGameId(it)) { "not a Game id" } }

    /** An Ok reply whose value fails [valid] is no answer the phone can use. */
    private inline fun <T> RelayReply<T>.checked(valid: (T) -> Boolean): RelayReply<T> =
        if (this is RelayReply.Ok && !valid(value)) RelayReply.Unreachable("a reply that isn't the protocol's") else this

    private suspend fun <B, T> post(path: String, bearer: String?, body: B, bodySerializer: KSerializer<B>, serializer: KSerializer<T>): RelayReply<T> {
        val text = Protocol.json.encodeToString(bodySerializer, body)
        check(text.length <= Protocol.MAX_BODY_BYTES) { "a request body is at most ${Protocol.MAX_BODY_BYTES} bytes" }
        return call(RelayRequest("POST", path, bearer, text), serializer)
    }

    private suspend fun <T> call(request: RelayRequest, serializer: KSerializer<T>): RelayReply<T> {
        val response = try {
            transport.exchange(request)
        } catch (e: IOException) {
            return RelayReply.Unreachable("no response: ${e.message ?: "I/O error"}")
        }
        return decode(response, serializer)
    }

    companion object {
        /**
         * Whether [response] is the Relay speaking its protocol: a 2xx with a JSON body, or a 4xx with
         * the error shape. A 5xx, a 429 with Cloudflare's page in place of ours (its daily limit, 1027),
         * or any body that isn't the protocol's is the Relay not answering (PV41).
         */
        fun answered(response: RelayResponse): Boolean = decode(response, JsonElement.serializer()) !is RelayReply.Unreachable

        /** A response as a [RelayReply]: a 2xx body read as [serializer], a 4xx as the error shape, anything else unreachable. */
        fun <T> decode(response: RelayResponse, serializer: KSerializer<T>): RelayReply<T> = try {
            when (response.status) {
                in 200..299 -> RelayReply.Ok(Protocol.json.decodeFromString(serializer, response.body), response.status)
                in 400..499 -> {
                    val detail = Protocol.json.decodeFromString(ErrorBody.serializer(), response.body).error
                    RelayReply.Refused(RelayError(response.status, detail, response.retryAfter?.trim()?.toLongOrNull()))
                }
                else -> RelayReply.Unreachable("status ${response.status}")
            }
        } catch (e: SerializationException) {
            RelayReply.Unreachable("status ${response.status} with a body that isn't the protocol's")
        } catch (e: IllegalArgumentException) {
            RelayReply.Unreachable("status ${response.status} with a body that isn't the protocol's")
        }
    }
}
