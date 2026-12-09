package com.yarosz.chess.relay

import com.yarosz.chess.rules.Side
import java.io.IOException
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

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
 * The Relay's requests (protocol/protocol.md "Request shapes (v3)"), typed. Every call goes through one
 * [Route], so every path is a fixed `/v3/` string and every id travels in the body. Every call returns
 * a [RelayReply] and never throws for anything the network or the Relay does. The live WebSocket
 * (`GET /v3/live`) is [OkHttpLiveConnector]'s, opened with a [liveTicket].
 */
class RelayClient(private val transport: RelayTransport) {

    suspend fun health(): RelayReply<Health> = call(Route.HEALTH, null, null, Health.serializer())

    /**
     * Creates a Game with the creator's [side] and [timeControl] (C2, C3), passed by an Invite Code or a
     * join token. [gameV] is the pin a rematch asks for (PV32); a new Game sends none, and the Relay's
     * answer says the pin it gave.
     */
    suspend fun create(side: Side, timeControl: TimeControl.Correspondence, invite: InviteKind, gameV: String? = null): RelayReply<Created> {
        val route = Route.GAMES_CREATE
        return post(route, null, CreateRequest(route.version, gameV, side, timeControl, invite.wire), CreateRequest.serializer(), Created.serializer())
            .checked { Protocol.isGameId(it.gameId) && Protocol.isToken(it.seatSecret) && it.side == side && it.control == timeControl &&
                if (invite == InviteKind.CODE) it.inviteCode?.let(InviteCodes::normalize) != null else it.joinToken?.let(Protocol::isToken) == true }
    }

    /**
     * Takes the other Seat with an Invite Code, already [InviteCodes.normalize]d, and [seatSecret], the
     * secret this phone chose (W9), in a Game of any pin. Sent again with the same secret, it answers
     * the same Seat.
     */
    suspend fun redeem(code: String, seatSecret: String = SeatSecrets.fresh()): RelayReply<Redeemed> {
        val route = Route.INVITE_REDEEM
        return post(route, null, RedeemRequest(route.version, requireNotNull(InviteCodes.normalize(code)), secret(seatSecret)), RedeemRequest.serializer(), Redeemed.serializer())
            .checked(::seated).withSecret(seatSecret)
    }

    /** Takes the other Seat of a rematch Game with its join token (E8) and [seatSecret], as [redeem] does. */
    suspend fun join(gameId: String, joinToken: String, seatSecret: String = SeatSecrets.fresh()): RelayReply<Redeemed> {
        val route = Route.GAME_JOIN
        return post(route, null, JoinRequest(route.version, id(gameId), joinToken, secret(seatSecret)), JoinRequest.serializer(), Redeemed.serializer())
            .checked { seated(it) && it.gameId == gameId }.withSecret(seatSecret)
    }

    /** Cancels the creator's unredeemed invite, which deletes the Game (G2). */
    suspend fun cancelInvite(gameId: String, seatSecret: String): RelayReply<Cancelled> {
        val route = Route.INVITE_CANCEL
        return post(route, seatSecret, GameRef(route.version, id(gameId)), GameRef.serializer(), Cancelled.serializer())
    }

    /**
     * Cancels a started Game whose log holds no Move (3.5, PV81). A Relay older than 3.5 answers
     * `404 not_found`.
     */
    suspend fun cancelGame(gameId: String, seatSecret: String): RelayReply<Cancelled> {
        val route = Route.GAME_CANCEL
        return post(route, seatSecret, GameRef(route.version, id(gameId)), GameRef.serializer(), Cancelled.serializer())
    }

    /**
     * The Game as [seatSecret]'s Seat sees it, with the entries after [since]: a sync of one. The
     * Game's own refusal, which a sync answers inside its `200`, comes back as [RelayReply.Refused]
     * with no HTTP status of its own (0).
     */
    suspend fun events(gameId: String, seatSecret: String, since: Long): RelayReply<GameView> =
        when (val reply = sync(listOf(SyncItem(id(gameId), seatSecret, since)))) {
            is RelayReply.Ok -> {
                val result = reply.value.singleOrNull()?.takeIf { it.gameId == gameId }
                val game = result?.game
                val error = result?.error
                when {
                    result == null -> RelayReply.Unreachable("a sync that answered another Game")
                    result.ok && game != null -> RelayReply.Ok(game, reply.status)
                    !result.ok && error != null -> RelayReply.Refused(RelayError(0, error))
                    else -> RelayReply.Unreachable("a sync result that isn't the protocol's")
                }
            }
            is RelayReply.Refused -> reply
            is RelayReply.Unreachable -> reply
        }

    /** Appends one entry, in its Game's pin, compare-and-swap on its seq; a repeat of a stored entry answers 200 with it (C8). */
    suspend fun append(gameId: String, seatSecret: String, append: Append): RelayReply<LogEntry> {
        requireNotNull(Major.of(append.v)) { "an entry of a pin the phone doesn't know" }
        val entry = Protocol.json.encodeToJsonElement(Append.serializer(), append).jsonObject
        val body = JsonObject(mapOf("v" to entry.getValue("v"), "gameId" to JsonPrimitive(id(gameId))) + entry)
        return when (val reply = post(Route.EVENTS_APPEND, seatSecret, body, JsonObject.serializer(), AppendReply.serializer())) {
            is RelayReply.Ok -> RelayReply.Ok(reply.value.entry, reply.status)
            is RelayReply.Refused -> reply
            is RelayReply.Unreachable -> reply
        }
    }

    /** Reads up to [Protocol.MAX_SYNC_GAMES] Games at once, of any pins, in request order (E7). */
    suspend fun sync(items: List<SyncItem>): RelayReply<List<SyncResult>> {
        require(items.size in 1..Protocol.MAX_SYNC_GAMES) { "a sync reads 1 to ${Protocol.MAX_SYNC_GAMES} Games" }
        val route = Route.SYNC
        return when (val reply = post(route, null, SyncRequest(route.version, items), SyncRequest.serializer(), SyncReply.serializer())) {
            is RelayReply.Ok -> RelayReply.Ok(reply.value.results, reply.status)
            is RelayReply.Refused -> reply
            is RelayReply.Unreachable -> reply
        }
    }

    /**
     * A one-use ticket for [gameId]'s live socket, as [seatSecret]'s Seat (protocol.md "The live socket
     * (v3)"): asked for before every upgrade, and used at once. The Relay checks the Game and the Seat
     * here, as v2's upgrade did: `404 game_not_found`, `401 bad_seat_secret`, `409 game_not_started`.
     * A ticket that isn't [Protocol.isLiveTicket] is no answer the phone can use.
     */
    suspend fun liveTicket(gameId: String, seatSecret: String): RelayReply<LiveTicket> {
        val route = Route.LIVE_TICKET
        return post(route, seatSecret, GameRef(route.version, id(gameId)), GameRef.serializer(), LiveTicket.serializer())
            .checked { Protocol.isLiveTicket(it.ticket) }
    }

    /**
     * Sends one Beta feedback message (PV76). Only 204 is the Relay keeping it. A 4xx is the
     * protocol's error shape (`bad_request`, `rate_limited`), and a 413, whatever its body, reads as
     * `bad_request`. Anything else is no answer, another 2xx included (a login or captive-portal page
     * that a redirect led to). The phone never repeats it on its own, OkHttp's retry on a dropped
     * pooled connection aside; a lost response leaves SEND again to the player.
     */
    suspend fun feedback(feedback: Feedback): RelayReply<Unit> {
        val response = try {
            transport.exchange(RelayRequest("POST", Feedback.PATH, null, feedback.body()))
        } catch (e: IOException) {
            return RelayReply.Unreachable("no response: ${e.message ?: "I/O error"}")
        }
        if (response.status == NO_CONTENT) return RelayReply.Ok(Unit, response.status)
        if (response.status == TOO_LARGE) return RelayReply.Refused(RelayError(TOO_LARGE, ErrorDetail(ErrorCode.BAD_REQUEST.wire)))
        return when (val reply = decode(response, JsonElement.serializer())) {
            is RelayReply.Ok -> RelayReply.Unreachable("status ${response.status}")
            is RelayReply.Refused -> reply
            is RelayReply.Unreachable -> reply
        }
    }

    // ---- Contact Invites (protocol.md "Contacts", v3.2) ------------------------------------------

    /**
     * Opens the Contact Invite at [id] (64 lowercase hex characters, id(n)) with the creator's [side],
     * [timeControl] and [seatSecret], the secret this phone chose and saved first (W9). The same
     * secret again answers the same body, however far the Game has gone; another gets `409 invite_used`.
     */
    suspend fun openContactInvite(id: String, side: Side, timeControl: TimeControl.Correspondence, seatSecret: String): RelayReply<ContactInviteOpened> {
        val route = Route.CONTACT_INVITE_OPEN
        return post(route, null, ContactInviteOpen(route.version, inviteId(id), side, timeControl, secret(seatSecret)), ContactInviteOpen.serializer(), ContactInviteOpened.serializer())
            .checked { Protocol.isGameId(it.gameId) && it.side == side && it.timeControl == timeControl }
    }

    /** The invite open at [id], or `404 invite_not_found` when none is (never opened, redeemed, expired or cancelled). */
    suspend fun readContactInvite(id: String): RelayReply<ContactInviteView> {
        val route = Route.CONTACT_INVITE_READ
        return post(route, null, ContactInviteRef(route.version, inviteId(id)), ContactInviteRef.serializer(), ContactInviteView.serializer())
    }

    /** Takes the other Seat of the invite at [id] with [seatSecret] (W9), as a code's redeem does. */
    suspend fun redeemContactInvite(id: String, seatSecret: String): RelayReply<Redeemed> {
        val route = Route.CONTACT_INVITE_REDEEM
        return post(route, null, ContactInviteRedeem(route.version, inviteId(id), secret(seatSecret)), ContactInviteRedeem.serializer(), Redeemed.serializer())
            .checked(::seated).withSecret(seatSecret)
    }

    /** Cancels the creator's open invite at [id]: `409 invite_redeemed` once it was taken. */
    suspend fun cancelContactInvite(id: String, seatSecret: String): RelayReply<Cancelled> {
        val route = Route.CONTACT_INVITE_CANCEL
        return post(route, secret(seatSecret), ContactInviteRef(route.version, inviteId(id)), ContactInviteRef.serializer(), Cancelled.serializer())
    }

    // ---- Find an opponent -------------------------------------------------------------------------

    /**
     * Asks the Matchmaker for an opponent with the same [timeControl], as [seatSecret]'s Ticket (W9:
     * the phone chose it and saved it first). The same secret again answers the Ticket as it is now.
     */
    suspend fun openTicket(timeControl: TimeControl.Correspondence, seatSecret: String): RelayReply<Ticket> {
        val route = Route.MATCH_OPEN
        return post(route, null, NewTicket(route.version, timeControl, secret(seatSecret)), NewTicket.serializer(), TicketBody.serializer()).ticket()
    }

    /** [seatSecret]'s Ticket as it is now: `404 ticket_not_found` once it expired, was cancelled or never arrived. */
    suspend fun ticket(seatSecret: String): RelayReply<Ticket> = call(Route.MATCH_READ, secret(seatSecret), null, TicketBody.serializer()).ticket()

    /** Withdraws [seatSecret]'s Ticket; `409 ticket_matched` when the Matchmaker paired it first. */
    suspend fun cancelTicket(seatSecret: String): RelayReply<TicketCancelled> {
        val route = Route.MATCH_CANCEL
        return post(route, secret(seatSecret), Versioned(route.version), Versioned.serializer(), TicketCancelled.serializer())
    }

    /**
     * Switches [seatSecret]'s waiting Ticket to [timeControl] (PV61): it pairs with the older Ticket
     * waiting there, and the answer is the matched one, at [timeControl]. `409 no_ticket_waiting` when
     * none waits there any more (the Ticket still waits at its own); `409 ticket_matched` when it was
     * paired first, by a Switch whose answer was lost included. A Switch never answers `waiting`: such
     * an answer is no answer the phone can use.
     */
    suspend fun switchTicket(seatSecret: String, timeControl: TimeControl.Correspondence): RelayReply<Ticket.Matched> {
        val route = Route.MATCH_SWITCH
        return when (val reply = post(route, secret(seatSecret), SwitchTicket(route.version, timeControl), SwitchTicket.serializer(), TicketBody.serializer()).ticket()) {
            is RelayReply.Ok -> (reply.value as? Ticket.Matched)?.let { RelayReply.Ok(it, reply.status) } ?: RelayReply.Unreachable("a Switch answered waiting")
            is RelayReply.Refused -> reply
            is RelayReply.Unreachable -> reply
        }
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
                if (gameId != null && b.v != null && b.side != null && b.timeControl != null && b.startedAt != null) {
                    Ticket.Matched(gameId, b.side, b.timeControl, b.startedAt, b.serverTime ?: b.startedAt, b.v)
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

    /** A Contact Invite id is 64 lowercase hex characters, like a Game id. */
    private fun inviteId(id: String): String = id.also { require(Protocol.isGameId(it)) { "not a Contact Invite id" } }

    /** A Game id is sent only as the Relay handed it out. */
    private fun id(gameId: String): String = gameId.also { require(Protocol.isGameId(it)) { "not a Game id" } }

    /** An Ok reply whose value fails [valid] is no answer the phone can use. */
    private inline fun <T> RelayReply<T>.checked(valid: (T) -> Boolean): RelayReply<T> =
        if (this is RelayReply.Ok && !valid(value)) RelayReply.Unreachable("a reply that isn't the protocol's") else this

    private suspend fun <B, T> post(route: Route, bearer: String?, body: B, bodySerializer: KSerializer<B>, serializer: KSerializer<T>): RelayReply<T> {
        val text = Protocol.json.encodeToString(bodySerializer, body)
        check(text.length <= Protocol.MAX_BODY_BYTES) { "a request body is at most ${Protocol.MAX_BODY_BYTES} bytes" }
        return call(route, bearer, text, serializer)
    }

    private suspend fun <T> call(route: Route, bearer: String?, body: String?, serializer: KSerializer<T>): RelayReply<T> {
        check(route != Route.LIVE) { "the live socket is the connector's" }
        val response = try {
            transport.exchange(RelayRequest(route.method, route.path, bearer, body))
        } catch (e: IOException) {
            return RelayReply.Unreachable("no response: ${e.message ?: "I/O error"}")
        }
        return decode(response, serializer)
    }

    companion object {
        /**
         * Whether [response] is the Relay speaking its protocol: a 2xx with a JSON body, or a 4xx with
         * the error shape. A 5xx, a 429 with Cloudflare's page in place of ours (its daily limit, 1027),
         * or any body that isn't the protocol's is the Relay not answering (PV41). A 204 is Beta
         * feedback kept.
         */
        fun answered(response: RelayResponse): Boolean =
            response.status == NO_CONTENT || decode(response, JsonElement.serializer()) !is RelayReply.Unreachable

        /** Beta feedback's success (PV76), the one answer with no body. */
        const val NO_CONTENT = 204
        private const val TOO_LARGE = 413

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
