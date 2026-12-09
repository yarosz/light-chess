package com.yarosz.chess.relay

import com.yarosz.chess.rules.Side
import java.io.IOException
import java.security.MessageDigest
import kotlin.random.Random
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * An in-memory Relay that follows protocol/protocol.md 1.0, 2.0 and 3.0 the way chessfax/relay src/ does
 * (game.ts, index.ts, protocol.ts): the same routes, checks, error codes and bookkeeping, with a clock
 * the test moves ([now]). It knows no chess, like the real one. `/v3/` serves a Game of every pin, with
 * its ids in the body; `/v1/` and `/v2/` act only on a Game of their own pin. On a v2 or v3 Game it ends
 * a Game whose Deadline has passed (`time_up`, `ended`), with [extension] standing for Outage Grace,
 * and runs the Matchmaker (`/v3/match`, `/v2/match`), with `waitingTimeControls` and the Switch unless
 * [switches] is off.
 *
 * Two doors: [handle] (and [exchange], [live]) is the Tool's, and holds every request to the Tool's
 * own [Route]s with the bearer protocol/vectors/requests-v3.json gives each ([RequestsV3]); [serve] is an Opponent's on an older Chess
 * ([OlderChess]) and a test's of the Relay itself, which may send `/v1/` and `/v2/` requests.
 *
 * For the tests that a real Relay can't stage, [tamper] appends an entry without any check (a
 * Relay bug, or a phone the protocol can't catch), and [rewrite] changes a stored entry.
 *
 * The live socket ([live], game.ts's presence over WebSocket Hibernation): a Seat is here while it
 * has an open socket heard from (open or ping) in the last 10 seconds of [now]; every open and close
 * tells both sockets, every ping is answered, and every append is pushed. What a socket hears is
 * delivered once the operation that caused it is done, as a real socket's messages come later.
 */
class FakeRelay(var now: Long = START, seed: Int = 1) : RelayTransport {
    private val random = Random(seed)
    private val games = LinkedHashMap<String, Stored>()
    private val redemptions = ArrayDeque<Long>()

    /** Every request handled, through either door, as "METHOD path" (secrets never recorded). */
    val requests = mutableListOf<String>()

    /** Every request through the Tool's door that isn't one of the Tool's [Route]s, with the bearer protocol/vectors/requests-v3.json gives it. */
    val violations = mutableListOf<String>()

    /** The request majors served; taking 1 or 2 out retires it ("Retiring a major"). */
    var majors = listOf(1, 2, 3)

    /** Waiting answers list `waitingTimeControls`, and the Switch is served (`/v3/match/switch`, `/v2/match/switch`). Off, a Relay without them. */
    var switches = true

    /** Serves protocol 3.2: a `contactOffer` may carry `contactKey`. Off, a Relay of 3.1 or older, which answers one `400 bad_request`. */
    var contactKeys = true

    /** `/health`'s `protocol`; null answers the highest major served, as `"<major>.0"`. */
    var protocol: String? = null

    /** Outage Grace added to every v2 Deadline (the heartbeat's gaps, protocol/protocol.md "Losing on time"). */
    var extension = 0L

    /** `POST /v3/games/cancel` is served (3.5, PV81). Off, a Relay before 3.5 answers it `404 not_found`. */
    var cancels = true

    /** Each cancelled Game's tombstone: when it was cancelled. A request naming it within [RETENTION] gets `cancelled: true`. */
    private val tombstones = HashMap<String, Long>()

    /** [gameId] reads with `rating` (3.4): both Tickets had a note, so the cancel's rated rules apply (PV81). */
    fun rate(gameId: String) {
        games.getValue(gameId).rated = true
    }

    /** Whether [gameId] was cancelled (3.5). */
    fun cancelled(gameId: String) = gameId in tombstones

    /** How many times each error code was answered. */
    val refusals = mutableMapOf<String, Int>()

    override suspend fun exchange(request: RelayRequest): RelayResponse = handle(request)

    /** The Tool's door: a request that isn't the protocol's fails the test where it was sent, and stays in [violations]. */
    fun handle(request: RelayRequest): RelayResponse {
        tool(request.method, request.path, request.bearer != null)
        return serve(request)
    }

    /** Any request, unchecked: an Opponent on an older Chess, or a test of the Relay's own answers. */
    fun serve(request: RelayRequest): RelayResponse = outer {
        requests += request.toString()
        try {
            route(request)
        } catch (e: Refusal) {
            refusals.merge(e.code, 1, Int::plus)
            e.response
        }
    }

    private fun tool(method: String, path: String, bearer: Boolean) {
        RequestsV3.why(method, path, bearer)?.let { why ->
            synchronized(violations) { violations += "$method $path" }
            throw AssertionError("the Tool sent $method $path: $why")
        }
    }

    /** The default pin of a new Game: "2.0" while major 2 is served, "3.0" after (protocol.md "Versions in v3"). */
    val defaultPin: String get() = if (2 in majors) "2.0" else "3.0"

    fun entries(gameId: String): List<LogEntry> = games.getValue(gameId).entries.toList()

    fun exists(gameId: String) = gameId in games

    fun gameIds(): Set<String> = games.keys.toSet()

    /** The side the Relay closed [gameId] on time for (v2 `ended.reason = "time"`), or null. */
    fun ranOut(gameId: String): Side? = games.getValue(gameId).ended
        ?.takeIf { (it["reason"] as? kotlinx.serialization.json.JsonPrimitive)?.content == "time" }
        ?.let { (it["side"] as? kotlinx.serialization.json.JsonPrimitive)?.content }
        ?.let { if (it == "white") Side.WHITE else Side.BLACK }

    /** The `result` of [gameId]'s `ended` once a `timeResult` is stored (PV36), or null. */
    fun timeResult(gameId: String): String? = games.getValue(gameId).ended
        ?.takeIf { it.string("reason") == "time" }?.string("result")

    /** Appends [entry] (its gameId, seq and serverTime filled in) with no check at all, and closes the log if [closes]. */
    fun tamper(gameId: String, closes: Boolean = false, entry: (seq: Long, gameId: String, now: Long) -> LogEntry) {
        val game = games.getValue(gameId)
        val e = entry(game.entries.size + 1L, gameId, now)
        game.entries += e
        game.latestPly = e.ply
        if (e.kind == "move") {
            game.lastMoveAt = now
            game.openDrawBy = null
        }
        if (closes) game.closed = true
    }

    /** Replaces stored entry [seq] with [change] of it. */
    fun rewrite(gameId: String, seq: Long, change: (LogEntry) -> LogEntry) {
        val list = games.getValue(gameId).entries
        list[(seq - 1).toInt()] = change(list[(seq - 1).toInt()])
    }

    /** Deletes the Game, as the retention alarm does: its sockets close with 4004. */
    fun delete(gameId: String) = outer {
        games.remove(gameId)
        for (socket in sockets.remove(gameId).orEmpty()) {
            socket.open = false
            later { socket.listener.onClosed(4004) }
        }
    }

    // ---- The live socket (game.ts fetch, webSocketMessage, webSocketClose) --------------------

    private val sockets = HashMap<String, MutableList<FakeSocket>>()
    private val outbox = ArrayDeque<() -> Unit>()
    private var depth = 0

    /** How many sockets were asked for, refused ones included. */
    var liveOpens = 0
        private set

    /** How many live tickets were made. */
    var liveTicketsMade = 0
        private set

    /** While on, every upgrade is refused as `401 bad_live_ticket`, its ticket used up: a Relay whose ticket key keeps being replaced. */
    var refuseUpgrades = false

    private class LiveGrant(val gameId: String, val side: Side, val expiresAt: Long)

    private val liveTickets = HashMap<String, LiveGrant>()

    /** Every ticket made so far stops opening, as when Cloudflare evicts the `live-ticket` instance and its key with it. */
    fun evictTicketKey() = outer { liveTickets.clear() }

    /** The live endpoint, `GET /v3/live`, as a [LiveConnector]: the Tool's door. */
    fun live(): LiveConnector = LiveConnector { ticket, listener ->
        tool(Route.LIVE.method, Route.LIVE.path, bearer = false)
        openLive(ticket, listener)
    }

    /** The open sockets of [gameId]. */
    fun liveSockets(gameId: String): Int = sockets[gameId].orEmpty().count { it.open }

    /** [side]'s sockets of [gameId] go silent both ways, as on a network that died without a close. */
    fun silence(gameId: String, side: Side, silent: Boolean = true) {
        for (socket in sockets[gameId].orEmpty()) if (socket.side == side) socket.silent = silent
    }

    /** [side]'s sockets of [gameId] break with no close frame (OkHttp reports a failure with no response). */
    fun breakLive(gameId: String, side: Side) = outer {
        for (socket in sockets[gameId].orEmpty().filter { it.side == side && it.open }) {
            socket.open = false
            sockets.getValue(gameId).remove(socket)
            later { socket.listener.onFailure(null) }
        }
        broadcastPresence(gameId)
    }

    private inner class FakeSocket(val gameId: String, val side: Side, val listener: LiveListener, var lastSeen: Long) : LiveSocket {
        var open = true
        var silent = false

        override fun send(text: String) = outer {
            if (!open || silent) return@outer
            val type = runCatching { Protocol.json.parseToJsonElement(text).jsonObject["type"] }.getOrNull()
            if (text.toByteArray().size > MAX_LIVE_BYTES || type != JsonPrimitive("ping")) {
                deliver(this, """{"type":"error","code":"bad_request"}""")
                return@outer
            }
            lastSeen = now
            deliver(this, presence(gameId, side))
        }

        override fun close() = outer {
            if (!open) return@outer
            open = false
            sockets[gameId]?.remove(this)
            broadcastPresence(gameId)
        }
    }

    /** index.ts's upgrade: the ticket opened once, then the Game's checks, as the Durable Object makes them. */
    private fun openLive(ticket: String, listener: LiveListener): LiveSocket = outer {
        liveOpens++
        requests += "${Route.LIVE.method} ${Route.LIVE.path}"
        val grant = liveTickets.remove(ticket)?.takeIf { now < it.expiresAt && !refuseUpgrades }
        val game = grant?.let { live(it.gameId) }
        val side = grant?.side?.takeIf { game?.seats?.get(it) != null }
        val status = when {
            grant == null -> 401
            game == null -> 404
            side == null -> 401
            else -> null
        }
        if (status != null || side == null || game == null) {
            later { listener.onFailure(status) }
            return@outer object : LiveSocket {
                override fun send(text: String) {}
                override fun close() {}
            }
        }
        val gameId = game.gameId
        val list = sockets.getOrPut(gameId) { mutableListOf() }
        for (old in list.filter { it.side == side }) {
            old.open = false
            list.remove(old)
            later { old.listener.onClosed(4001) }
        }
        val socket = FakeSocket(gameId, side, listener, now)
        list += socket
        later { listener.onOpen() }
        broadcastPresence(gameId)
        socket
    }

    /** `POST /v3/live/ticket`: the Game and the Seat checked as v2's `/live` did, then a ticket good for one open within 60 seconds. */
    private fun liveTicket(gameId: String, secret: String): RelayResponse {
        if (!Protocol.isGameId(gameId)) fail("game_not_found")
        val game = live(gameId) ?: gone(gameId)
        val side = game.seatOf(secret) ?: fail("bad_seat_secret")
        if (game.invite != null) fail("game_not_started")
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
        val ticket = String(CharArray(133) { alphabet[random.nextInt(64)] }) + "AQgw"[random.nextInt(4)]
        liveTickets[ticket] = LiveGrant(gameId, side, now + LIVE_TICKET_TTL)
        liveTicketsMade++
        return ok(buildJsonObject { put("ticket", ticket); put("expiresAt", now + LIVE_TICKET_TTL) })
    }

    private fun isHere(gameId: String, side: Side): Boolean =
        sockets[gameId].orEmpty().any { it.open && it.side == side && now - it.lastSeen < PRESENCE_TIMEOUT }

    private fun presence(gameId: String, side: Side): String {
        val opponentHere = isHere(gameId, side.opponent)
        return buildJsonObject {
            put("type", "presence"); put("live", opponentHere && isHere(gameId, side))
            put("opponent", if (opponentHere) "here" else "gone"); put("serverTime", now)
        }.toString()
    }

    private fun broadcastPresence(gameId: String) {
        for (socket in sockets[gameId].orEmpty().filter { it.open }) deliver(socket, presence(gameId, socket.side))
    }

    private fun deliver(socket: FakeSocket, text: String) = later { if (socket.open && !socket.silent) socket.listener.onMessage(text) }

    private fun later(delivery: () -> Unit) {
        outbox.addLast(delivery)
        if (depth == 0) drain()
    }

    /**
     * Runs [block] as one operation of the Relay; what it made sockets hear is delivered after it.
     * One at a time, as the Relay's Durable Objects serialize requests: two phones racing don't interleave.
     */
    private fun <T> outer(block: () -> T): T = synchronized(this) {
        depth++
        try {
            block()
        } finally {
            depth--
            if (depth == 0) drain()
        }
    }

    private fun drain() {
        while (outbox.isNotEmpty()) outbox.removeFirst().invoke()
    }

    // ---- Routing (index.ts) ------------------------------------------------------------------

    private fun route(request: RelayRequest): RelayResponse {
        if (request.path.startsWith("/v3/")) return routeV3(request)
        val path = request.path.substringBefore('?')
        val query = request.path.substringAfter('?', "")
        if (path == "/health") {
            if (request.method != "GET") fail("method_not_allowed")
            return ok(buildJsonObject { put("status", "ok"); put("protocol", protocol ?: "${majors.max()}.0"); put("majors", JsonArray(majors.map { JsonPrimitive(it) })); put("commit", "fake") })
        }
        val versioned = Regex("""^/v(\d+)(/.*)$""").matchEntire(path) ?: fail("not_found")
        val major = versioned.groupValues[1].toInt()
        if (major !in majors) fail("unsupported_version", extra = majorsField())
        val rest = versioned.groupValues[2]
        fun methods(vararg allowed: String) { if (request.method !in allowed) fail("method_not_allowed") }
        Regex("^/games$").matchEntire(rest)?.let { methods("POST"); val o = body(request); return create(checkVersion(o["v"], major), o) }
        Regex("^/invites/([^/]+)/redeem$").matchEntire(rest)?.let {
            methods("POST")
            limitRedeems()
            val o = body(request)
            val v = checkVersion(o["v"], major)
            val seat = seatSecret(o)
            return redeemCode(it.groupValues[1], v, seat)
        }
        Regex("^/games/([^/]+)/join$").matchEntire(rest)?.let {
            methods("POST")
            val o = body(request)
            return redeemToken(it.groupValues[1], o, checkVersion(o["v"], major))
        }
        Regex("^/games/([^/]+)/invite$").matchEntire(rest)?.let { methods("DELETE"); return cancel(bearer(request), it.groupValues[1]) }
        Regex("^/games/([^/]+)/events$").matchEntire(rest)?.let {
            methods("GET", "POST")
            val game = it.groupValues[1]
            if (request.method == "GET") return read(game, bearer(request), since(query), major)
            val secret = bearer(request)
            val o = body(request)
            return append(game, secret, parseAppend(o, checkVersion(o["v"], major)))
        }
        Regex("^/games/([^/]+)/live$").matchEntire(rest)?.let { methods("GET"); fail("upgrade_required") }
        Regex("^/sync$").matchEntire(rest)?.let { methods("POST"); val o = body(request); checkVersion(o["v"], major); return sync(o, major) }
        if (major >= 2) Regex("^/match$").matchEntire(rest)?.let {
            methods("POST", "GET", "DELETE")
            return when (request.method) {
                "POST" -> body(request).let { o -> checkVersion(o["v"], major); match(o) }
                "GET" -> readTicket(bearer(request))
                else -> cancelTicket(bearer(request))
            }
        }
        if (major >= 2 && switches) Regex("^/match/switch$").matchEntire(rest)?.let {
            methods("POST")
            val secret = bearer(request)
            if (!Protocol.isToken(secret)) fail("bad_seat_secret")
            val o = body(request)
            checkVersion(o["v"], major)
            return switchTicket(secret, o)
        }
        fail("not_found")
    }

    /**
     * index.ts's `/v3/` (protocol.md "Order of checks (v3)"): the path and the method, then no query
     * string, the body and its `v`, the ids in the body, and only then the bearer and the Game.
     */
    private fun routeV3(request: RelayRequest): RelayResponse {
        // A Relay before v3 reads /v3/ as a major it doesn't serve.
        if (3 !in majors) fail("unsupported_version", extra = majorsField())
        val path = request.path.substringBefore('?')
        val methods = V3_ROUTES[path] ?: fail("not_found")
        if (path == "/v3/match/switch" && !switches) fail("not_found")
        if (path == "/v3/games/cancel" && !cancels) fail("not_found")
        if (request.method !in methods) fail("method_not_allowed")
        if ('?' in request.path) fail("bad_request")
        if (path == "/v3/live") fail("upgrade_required")
        if (request.method == "GET") return when (path) {
            "/v3/match" -> readTicket(bearer(request))
            else -> fail("not_found")
        }
        if (path == "/v3/invites/redeem") limitRedeems()
        val o = body(request)
        if (path == "/v3/events") {
            val v = (o["v"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { VERSION.matches(it) } ?: fail("bad_request")
            if (v.substringBefore('.').toInt() !in 1..3) fail("unsupported_version", extra = majorsField())
            val gameId = o.string("gameId") ?: fail("bad_request")
            val e = parseAppend(o, v)
            return append(gameId, bearer(request), e)
        }
        requestVersion(o["v"])
        return when (path) {
            "/v3/games" -> create(newPin(o["gameV"]), o)
            "/v3/invites/redeem" -> {
                val code = o.string("inviteCode") ?: fail("bad_request")
                redeemCode(code, null, seatSecret(o))
            }
            "/v3/games/join" -> redeemToken(o.string("gameId") ?: fail("bad_request"), o, null)
            "/v3/invites/cancel" -> cancel(bearer(request), o.gameId())
            "/v3/games/cancel" -> cancelGame(bearer(request), o.gameId())
            "/v3/sync" -> sync(o, 3)
            "/v3/live/ticket" -> o.gameId().let { liveTicket(it, bearer(request)) }
            "/v3/match" -> match(o)
            "/v3/match/cancel" -> cancelTicket(bearer(request))
            "/v3/match/switch" -> switchTicket(bearer(request), o)
            "/v3/contact-invites/open" -> openContact(o)
            "/v3/contact-invites/read" -> readContact(contactId(o))
            "/v3/contact-invites/redeem" -> redeemContact(contactId(o), seatSecret(o))
            "/v3/contact-invites/cancel" -> cancelContact(contactId(o), bearer(request))
            else -> fail("not_found")
        }
    }

    private fun JsonObject.gameId(): String = string("gameId") ?: fail("bad_request")

    private fun majorsField() = mapOf("majors" to JsonArray(majors.map { JsonPrimitive(it) }))

    /** A v3 body's `v`: `major.minor` of request major 3, any minor ("Versions in v3"). */
    private fun requestVersion(v: JsonElement?) {
        val text = (v as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (text == null || !VERSION.matches(text)) fail("bad_request")
        val major = text.substringBefore('.').toInt()
        if (major !in majors) fail("unsupported_version", extra = majorsField())
        if (major != 3) fail("bad_request")
    }

    /** `gameV` of `POST /v3/games`: `"2.0"` or `"3.0"`, or absent for the [defaultPin]. A v1 Game is never created through `/v3/`. */
    private fun newPin(gameV: JsonElement?): String {
        if (gameV == null || gameV is JsonNull) return defaultPin
        return (gameV as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it == "2.0" || it == "3.0" } ?: fail("bad_request")
    }

    private fun body(request: RelayRequest): JsonObject {
        val text = request.body ?: ""
        if (text.toByteArray().size > Protocol.MAX_BODY_BYTES) fail("body_too_large")
        val element = runCatching { Protocol.json.parseToJsonElement(text) }.getOrNull() ?: fail("bad_request")
        return element as? JsonObject ?: fail("bad_request")
    }

    private fun bearer(request: RelayRequest): String = request.bearer ?: fail("bad_seat_secret")

    private fun since(query: String): Long {
        val raw = query.split('&').firstOrNull { it.startsWith("since=") }?.substringAfter('=') ?: return 0
        if (raw.isEmpty()) return 0
        if (!Regex("""\d{1,9}""").matches(raw)) fail("bad_request")
        return raw.toLong()
    }

    // ---- Validation (protocol.ts) ------------------------------------------------------------

    /** A v1 or v2 body's `v`, which names the path's major. */
    private fun checkVersion(v: JsonElement?, pathMajor: Int): String {
        val text = (v as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (text == null || !VERSION.matches(text)) fail("bad_request")
        val major = text.substringBefore('.').toInt()
        if (major !in majors || major != pathMajor) fail("unsupported_version", extra = majorsField())
        return text
    }

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonObject.count(key: String): Long? = (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull?.takeIf { it >= 0 }

    /** v1's `daysPerMove`, or v2's `timeControl` (only correspondence; live and unknown kinds refused). */
    private fun days(o: JsonObject, major: Int): Int {
        if (major == 1) return o.count("daysPerMove")?.toInt()?.takeIf { it in Protocol.DAYS_PER_MOVE } ?: fail("bad_request")
        val tc = o["timeControl"] as? JsonObject ?: fail("bad_request")
        val kind = tc.string("kind") ?: fail("bad_request")
        if (kind != "correspondence") fail("unsupported_time_control")
        return tc.count("days")?.toInt()?.takeIf { it in Protocol.DAYS_PER_MOVE } ?: fail("bad_request")
    }

    private fun JsonObjectBuilder.timeControl(major: Int, days: Int) {
        if (major == 1) put("daysPerMove", days)
        else put("timeControl", buildJsonObject { put("kind", "correspondence"); put("days", days) })
    }

    /** An append read by the parser of [v]'s pin: v1's for `"1.0"`, v2's for `"2.0"` and `"3.0"`. */
    private fun parseAppend(o: JsonObject, v: String): Pending {
        val major = v.substringBefore('.').toInt()
        val seq = o.count("seq")?.takeIf { it >= 1 } ?: fail("bad_request")
        val ply = o.count("ply")?.toInt() ?: fail("bad_request")
        val kind = o.string("kind")?.takeIf { EntryKind.of(it) != null } ?: fail("bad_request")
        if (major == 1 && kind in setOf("contactOffer", "timeResult")) fail("bad_request")
        if (major >= 2 && kind == "claim") fail("bad_request")
        var result: String? = null
        if ("result" in o) {
            val finalMove = kind == "move" && (o["end"] as? JsonPrimitive)?.booleanOrNull == true
            if (major == 1 || !finalMove && kind != "timeResult") fail("bad_request")
            result = o.string("result")?.takeIf { it in setOf("1-0", "0-1", "1/2-1/2") } ?: fail("bad_request")
        } else if (major >= 2 && (kind == "timeResult" || kind == "move" && (o["end"] as? JsonPrimitive)?.booleanOrNull == true)) fail("bad_request")
        val hash = o.string("hash")?.takeIf { Regex("[0-9a-f]{64}").matches(it) } ?: fail("bad_request")
        var uci: String? = null
        var end: Boolean? = null
        if (kind == "move") {
            uci = o.string("uci")?.takeIf { Regex("^[a-h][1-8][a-h][1-8][qrbn]?$").matches(it) } ?: fail("bad_request")
            if ("end" in o) {
                if ((o["end"] as? JsonPrimitive)?.booleanOrNull != true) fail("bad_request")
                end = true
            }
        } else if ("uci" in o || "end" in o) fail("bad_request")
        var rematch: RematchRef? = null
        if (kind == "rematchOffer") {
            val r = o["rematch"] as? JsonObject ?: fail("bad_request")
            val gameId = r.string("gameId")?.takeIf { Protocol.isGameId(it) } ?: fail("bad_request")
            val token = r.string("joinToken")?.takeIf { Protocol.isToken(it) } ?: fail("bad_request")
            rematch = RematchRef(gameId, token)
        } else if ("rematch" in o) fail("bad_request")
        // v3.2: exactly one of `contact` and `contactKey` on a contactOffer, each in its form; neither on any other kind.
        val contact = o.string("contact")
        val contactKey = o.string("contactKey")
        if (("contact" in o && contact == null) || ("contactKey" in o && contactKey == null)) fail("bad_request")
        if (kind == "contactOffer") {
            if ((contact == null) == (contactKey == null)) fail("bad_request")
            if (contact != null && !Protocol.isToken(contact)) fail("bad_request")
            if (contactKey != null && (!contactKeys || !isContactKey(contactKey))) fail("bad_request")
        } else if (contact != null || contactKey != null) fail("bad_request")
        return Pending(v, seq, ply, kind, uci, end, hash, rematch, result, contactKey, contact)
    }

    /** The Relay's form check of a Contact key: 87 base64url characters, the canonical encoding of 65 bytes starting 0x04. No curve check. */
    private fun isContactKey(text: String): Boolean {
        if (!Regex("[A-Za-z0-9_-]{87}").matches(text)) return false
        val bytes = runCatching { java.util.Base64.getUrlDecoder().decode(text) }.getOrNull() ?: return false
        return bytes.size == 65 && bytes[0] == 0x04.toByte() && java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes) == text
    }

    private class Pending(
        val v: String, val seq: Long, val ply: Int, val kind: String, val uci: String?, val end: Boolean?, val hash: String,
        val rematch: RematchRef?, val result: String?, val contactKey: String? = null, val contact: String? = null,
    )

    // ---- The Durable Object (game.ts) --------------------------------------------------------

    private class Invite(val kind: String, val secret: String, val expiresAt: Long)

    private class Stored(
        val v: String,
        val gameId: String,
        val createdAt: Long,
        val daysPerMove: Int,
        val creatorSide: Side,
        val seats: MutableMap<Side, String?>,
        var invite: Invite?,
        var usedInvite: String? = null,
        var startedAt: Long? = null,
        var deleteAt: Long,
        val entries: MutableList<LogEntry> = mutableListOf(),
        var latestPly: Int = 0,
        var lastMoveAt: Long? = null,
        var closed: Boolean = false,
        var openDrawBy: Side? = null,
        var rematch: RematchStatus? = null,
        /** v2: how the log closed. */
        var ended: JsonObject? = null,
        /** Each Seat's highest read `since` (v3.2 forgets a Contact key once both are at or past it). */
        val readSince: MutableMap<Side, Long> = mutableMapOf(),
        var rated: Boolean = false,
    ) {
        fun seatOf(secret: String): Side? = seats.entries.firstOrNull { it.value == secret }?.key
        val major: Int get() = v.substringBefore('.').toInt()
        val toMove: Side get() = if ((latestPly + 1) % 2 == 1) Side.WHITE else Side.BLACK
        var extension = 0L
        val deadline: Long get() = (lastMoveAt ?: startedAt!!) + daysPerMove * Protocol.DAY_MS + (if (major >= 2) extension else 0)
    }

    /** A v2 Game whose Deadline has passed is closed on time now, as the Relay does on any read or append. */
    private fun closeIfTimeUp(game: Stored) {
        game.extension = extension
        if (game.major < 2 || game.closed || game.invite != null || now < game.deadline) return
        game.closed = true
        game.openDrawBy = null
        game.ended = buildJsonObject { put("reason", "time"); put("side", WireSide.name(game.toMove)) }
    }

    /** The Game, or null; an expired invite or a Game past its retention is deleted on sight (the alarm). */
    private fun live(gameId: String): Stored? {
        val game = games[gameId] ?: return null
        val invite = game.invite
        if ((invite != null && now >= invite.expiresAt) || now >= game.deleteAt) {
            games.remove(gameId)
            return null
        }
        return game
    }

    /** A new Game pinned [v]: v1's body carries `daysPerMove`, every later one a `timeControl`. */
    private fun create(v: String, o: JsonObject): RelayResponse {
        val major = v.substringBefore('.').toInt()
        val side = when (o.string("side")) { "white" -> Side.WHITE; "black" -> Side.BLACK; else -> fail("bad_request") }
        val days = days(o, major)
        val invite = if (o["invite"] == null || o["invite"] is JsonNull) "code" else o.string("invite") ?: fail("bad_request")
        if (invite != "code" && invite != "token") fail("bad_request")
        val seat = token()
        val secret = if (invite == "code") newCode() else token()
        val gameId = hex(if (invite == "code") "invite:$secret" else "unique:${random.nextLong()}")
        val game = Stored(v, gameId, now, days, side, mutableMapOf(Side.WHITE to null, Side.BLACK to null), Invite(invite, secret, now + INVITE_TTL), deleteAt = now + INVITE_TTL)
        game.seats[side] = seat
        games[gameId] = game
        return ok(buildJsonObject {
            put("v", v); put("gameId", gameId); put("side", WireSide.name(side)); timeControl(major, days)
            put("inviteExpiresAt", now + INVITE_TTL); put("serverTime", now); put("seatSecret", seat)
            if (invite == "code") put("inviteCode", "${secret.take(4)}-${secret.drop(4)}") else put("joinToken", secret)
        }, 201)
    }

    /** The redeem limit, counted before the body is read. */
    private fun limitRedeems() {
        while (redemptions.isNotEmpty() && redemptions.first() <= now - 60_000) redemptions.removeFirst()
        if (redemptions.size >= REDEEM_LIMIT) throw Refusal("rate_limited", RelayResponse(429, error("rate_limited"), "60"))
        redemptions.addLast(now)
    }

    /** [v] is the request's version on `/v1/` and `/v2/`, null on `/v3/`, which seats a Game of any pin. */
    private fun redeemCode(raw: String, v: String?, seat: String): RelayResponse {
        val code = InviteCodes.normalize(raw) ?: fail("bad_request")
        return redeem(hex("invite:$code"), v, code, seat)
    }

    private fun redeemToken(gameId: String, o: JsonObject, v: String?): RelayResponse {
        val seat = seatSecret(o)
        val token = o.string("joinToken")?.takeIf { Protocol.isToken(it) } ?: fail("bad_request")
        if (!Protocol.isGameId(gameId)) fail("game_not_found")
        return redeem(gameId, v, token, seat)
    }

    /** The joining Seat's own secret (W9): 43 base64url characters, or `bad_request`. */
    private fun seatSecret(o: JsonObject): String = o.string("seatSecret")?.takeIf { Protocol.isToken(it) } ?: fail("bad_request")

    /** game.ts redeem: the Seat for [seat]'s secret; the same invite and secret again answer the same Seat (W9). */
    private fun redeem(gameId: String, v: String?, secret: String, seat: String): RelayResponse {
        val game = live(gameId) ?: gone(gameId, "invite_not_found")
        val side = game.creatorSide.opponent
        fun seated() = ok(buildJsonObject {
            put("v", game.v); put("gameId", game.gameId); put("side", WireSide.name(side)); timeControl(game.major, game.daysPerMove)
            put("startedAt", game.startedAt!!); put("serverTime", now)
        })
        val invite = game.invite
        if (invite == null) {
            if (game.usedInvite != secret) fail("invite_not_found")
            return if (game.seats[side] == seat) seated() else fail("invite_used")
        }
        if (invite.secret != secret) fail("invite_not_found")
        if (v != null && v.substringBefore('.') != game.v.substringBefore('.')) fail("version_mismatch", extra = mapOf("gameV" to JsonPrimitive(game.v)))
        if (game.seats[game.creatorSide] == seat) fail("bad_request")
        game.seats[side] = seat
        game.usedInvite = invite.secret
        game.invite = null
        game.startedAt = now
        game.deleteAt = now + RETENTION
        return seated()
    }

    private fun cancel(secret: String, gameId: String): RelayResponse {
        if (!Protocol.isGameId(gameId)) fail("game_not_found")
        val game = live(gameId) ?: gone(gameId)
        if (game.seats[game.creatorSide] != secret) fail("bad_seat_secret")
        if (game.invite == null) fail("invite_redeemed")
        games.remove(gameId)
        return ok(buildJsonObject { put("cancelled", true); put("gameId", gameId) })
    }

    /** No such Game: `cancelled: true` while a cancel's tombstone stands (3.5). */
    private fun gone(gameId: String, code: String = "game_not_found"): Nothing {
        val at = tombstones[gameId]
        fail(code, extra = if (at != null && now < at + RETENTION) mapOf("cancelled" to JsonPrimitive(true)) else emptyMap())
    }

    /**
     * `POST /v3/games/cancel` (3.5, PV81), its checks in protocol.md's order. The tombstone is written
     * first; then both sockets close with 4004 and the Game's entries and secrets go.
     */
    private fun cancelGame(secret: String, gameId: String): RelayResponse {
        if (!Protocol.isGameId(gameId)) fail("game_not_found")
        val game = live(gameId) ?: gone(gameId)
        val side = game.seatOf(secret) ?: fail("bad_seat_secret")
        if (game.invite != null) fail("game_not_started")
        if (game.major == 1) fail("version_mismatch", extra = mapOf("gameV" to JsonPrimitive(game.v)))
        if (game.closed && game.ended?.string("reason") != "time") fail("game_closed")
        closeIfTimeUp(game)
        if (game.ended?.string("reason") == "time") fail("time_up", extra = mapOf("deadline" to JsonPrimitive(game.deadline), "side" to game.ended!!["side"]!!))
        if (game.entries.any { it.kind == "move" }) fail("move_played")
        if (game.rated && side == Side.WHITE) fail("cancel_not_allowed")
        val opensAt = game.startedAt!! + minOf(Protocol.DAY_MS, game.daysPerMove * Protocol.DAY_MS / 2)
        if (game.rated && now < opensAt) fail("cancel_too_early", extra = mapOf("opensAt" to JsonPrimitive(opensAt)))
        tombstones[gameId] = now
        games.remove(gameId)
        for (socket in sockets.remove(gameId).orEmpty()) {
            socket.open = false
            later { socket.listener.onClosed(4004) }
        }
        return ok(buildJsonObject { put("cancelled", true); put("gameId", gameId) })
    }

    /** The Game as [secret]'s Seat sees it, on request major [major]: `/v3/` (3) reads a Game of any pin. */
    private fun view(gameId: String, secret: String, since: Long, major: Int): JsonObject {
        if (!Protocol.isGameId(gameId)) fail("game_not_found")
        val game = live(gameId) ?: gone(gameId)
        val side = game.seatOf(secret) ?: fail("bad_seat_secret")
        if (major != 3 && game.major != major) fail("version_mismatch", extra = mapOf("gameV" to JsonPrimitive(game.v)))
        closeIfTimeUp(game)
        forget(game, side, since)
        return buildJsonObject {
            put("v", game.v); put("gameId", game.gameId)
            put("status", if (game.invite != null) "waiting" else if (game.closed) "closed" else "active")
            put("side", WireSide.name(side)); timeControl(game.major, game.daysPerMove); put("createdAt", game.createdAt)
            if (game.major >= 2) put("ended", game.ended ?: JsonNull)
            put("startedAt", game.startedAt?.let(::JsonPrimitive) ?: JsonNull)
            put("inviteExpiresAt", game.invite?.expiresAt?.let(::JsonPrimitive) ?: JsonNull)
            put("latestSeq", game.entries.size); put("latestPly", game.latestPly)
            put("openDrawBy", game.openDrawBy?.let { JsonPrimitive(WireSide.name(it)) } ?: JsonNull)
            put("deadline", if (game.invite != null || game.closed) JsonNull else JsonPrimitive(game.deadline))
            put("rematch", game.rematch?.let { r ->
                buildJsonObject {
                    put("offeredBy", WireSide.name(r.offeredBy)); put("gameId", r.gameId)
                    put("answer", r.answer?.let(::JsonPrimitive) ?: JsonNull)
                }
            } ?: JsonNull)
            if (game.rated) put("rating", buildJsonObject { put("white", 1500); put("black", 1500) })
            put("serverTime", now)
            put("entries", JsonArray(game.entries.filter { it.seq > since }.map { Protocol.json.encodeToJsonElement(LogEntry.serializer(), it) }))
        }
    }

    private fun read(gameId: String, secret: String, since: Long, major: Int) = ok(view(gameId, secret, since, major))

    /** PV20, v3.2: once both Seats have read with `since` at or past a contactOffer, its key or half is blanked. */
    private fun forget(game: Stored, side: Side, since: Long) {
        game.readSince[side] = maxOf(game.readSince[side] ?: 0, minOf(since, game.entries.size.toLong()))
        val both = minOf(game.readSince[Side.WHITE] ?: 0, game.readSince[Side.BLACK] ?: 0)
        for (i in game.entries.indices) {
            val e = game.entries[i]
            if (e.seq <= both && (e.contactKey != null || e.contact != null)) game.entries[i] = e.copy(contactKey = null, contact = null, contactForgotten = true)
        }
    }

    private fun append(gameId: String, secret: String, e: Pending): RelayResponse {
        if (!Protocol.isGameId(gameId)) fail("game_not_found")
        val game = live(gameId) ?: gone(gameId)
        val side = game.seatOf(secret) ?: fail("bad_seat_secret")
        if (game.invite != null) fail("game_not_started")
        if (e.v.substringBefore('.') != game.v.substringBefore('.')) fail("version_mismatch", extra = mapOf("gameV" to JsonPrimitive(game.v)))
        val latestSeq = game.entries.size.toLong()
        // PV16: an identical re-append is answered before time_up.
        if (e.seq <= latestSeq) {
            val stored = game.entries[(e.seq - 1).toInt()]
            val same = stored.side == side && stored.kind == e.kind && stored.ply == e.ply && stored.hash == e.hash &&
                stored.uci == e.uci && stored.end == e.end && stored.rematch == e.rematch && stored.result == e.result &&
                (stored.contactForgotten == true || stored.contactKey == e.contactKey && stored.contact == e.contact)
            if (same) return ok(buildJsonObject { put("entry", Protocol.json.encodeToJsonElement(LogEntry.serializer(), stored)) })
        }
        if (e.kind == "timeResult") {
            // PV36: an open Game past its Deadline closes by time first; then only a Game closed by time takes one, once.
            closeIfTimeUp(game)
            if (game.ended?.string("reason") != "time") fail(if (game.closed) "game_closed" else "game_not_over")
            if ("result" in game.ended!!) fail("game_closed")
        } else if (game.major >= 2 && !EntryKind.of(e.kind)!!.isRematch && e.kind != "contactOffer") {
            val wasOpen = !game.closed
            closeIfTimeUp(game)
            if (game.ended?.string("reason") == "time" && (wasOpen || game.closed)) {
                fail("time_up", extra = mapOf("deadline" to JsonPrimitive(game.deadline), "side" to game.ended!!["side"]!!))
            }
        }
        if (e.seq <= latestSeq) fail("seq_conflict", extra = mapOf("latestSeq" to JsonPrimitive(latestSeq)))
        if (e.seq != latestSeq + 1) fail("seq_conflict", extra = mapOf("latestSeq" to JsonPrimitive(latestSeq)))
        if (latestSeq >= MAX_ENTRIES && e.kind in setOf("move", "drawOffer", "drawDecline")) fail("log_full")
        val expectedPly = if (e.kind == "move") game.latestPly + 1 else game.latestPly
        if (e.ply != expectedPly) fail("bad_request")
        refusal(game, side, e)?.let { fail(it.first, extra = it.second) }
        // A final Move's result is a win for the mover or a draw; a timeResult's, a win for the side that didn't run out or a draw.
        val winner = if (e.kind == "timeResult") ranOut(gameId)!!.opponent else side
        if (e.result != null && e.result != "1/2-1/2" && e.result != (if (winner == Side.WHITE) "1-0" else "0-1")) fail("bad_request")

        val entry = LogEntry(e.v, gameId, e.seq, e.ply, side, e.kind, e.uci, e.end, e.hash, e.rematch, now, e.result, e.contactKey, e.contact)
        game.entries += entry
        game.latestPly = e.ply
        if (e.kind == "move") game.lastMoveAt = now
        if (e.kind == "timeResult") game.ended = JsonObject(game.ended!! + ("result" to JsonPrimitive(e.result)))
        if (e.kind == "drawOffer") game.openDrawBy = side
        if (e.kind == "move" || e.kind == "drawDecline") game.openDrawBy = null
        if (e.kind in setOf("resign", "drawAccept", "claim") || e.end == true) {
            game.closed = true
            game.openDrawBy = null
            if (game.major >= 2) game.ended = buildJsonObject {
                when (e.kind) {
                    "resign" -> { put("reason", "resignation"); put("side", WireSide.name(side)) }
                    "drawAccept" -> put("reason", "agreement")
                    else -> { put("reason", "final-move"); put("result", e.result) }
                }
            }
        }
        when (e.kind) {
            "rematchOffer" -> game.rematch = RematchStatus(side, e.rematch!!.gameId, null)
            "rematchAccept" -> game.rematch = game.rematch!!.copy(answer = "accept")
            "rematchDecline" -> game.rematch = game.rematch!!.copy(answer = "decline")
        }
        game.deleteAt = now + RETENTION
        val pushed = buildJsonObject { put("type", "entry"); put("entry", Protocol.json.encodeToJsonElement(LogEntry.serializer(), entry)) }.toString()
        for (socket in sockets[gameId].orEmpty().filter { it.open }) deliver(socket, pushed)
        return ok(buildJsonObject { put("entry", Protocol.json.encodeToJsonElement(LogEntry.serializer(), entry)) }, 201)
    }

    private fun refusal(game: Stored, side: Side, e: Pending): Pair<String, Map<String, JsonElement>>? {
        fun no(code: String, extra: Map<String, JsonElement> = emptyMap()) = code to extra
        return when (e.kind) {
            "rematchOffer" -> when {
                !game.closed -> no("game_not_over")
                game.rematch != null -> no("rematch_already_offered")
                else -> null
            }
            "rematchAccept", "rematchDecline" -> when {
                game.rematch == null -> no("no_rematch_offer")
                game.rematch!!.answer != null -> no("rematch_answered")
                game.rematch!!.offeredBy == side -> no("not_your_turn")
                else -> null
            }
            "contactOffer" -> if (game.entries.any { it.side == side && it.kind == "contactOffer" }) no("contact_already_offered") else null
            "timeResult" -> null
            else -> {
                if (game.closed) return no("game_closed")
                val toMove = if ((game.latestPly + 1) % 2 == 1) Side.WHITE else Side.BLACK
                when (e.kind) {
                    "move" -> if (side != toMove) no("not_your_turn") else null
                    "claim" -> when {
                        side == toMove -> no("not_your_turn")
                        now < game.deadline -> no("claim_too_early", mapOf("deadline" to JsonPrimitive(game.deadline)))
                        else -> null
                    }
                    "drawOffer" -> when {
                        side == toMove || game.latestPly < 1 -> no("not_your_turn")
                        game.openDrawBy != null -> no("draw_already_offered")
                        else -> null
                    }
                    "drawAccept", "drawDecline" -> if (side != toMove || game.openDrawBy != side.opponent) no("no_draw_offer") else null
                    else -> null
                }
            }
        }
    }

    private fun sync(o: JsonObject, major: Int): RelayResponse {
        val items = o["games"] as? JsonArray ?: fail("bad_request")
        if (items.size !in 1..Protocol.MAX_SYNC_GAMES) fail("bad_request")
        val results = items.map { raw ->
            val item = raw as? JsonObject ?: fail("bad_request")
            val gameId = item.string("gameId") ?: fail("bad_request")
            val secret = item.string("seatSecret") ?: fail("bad_request")
            val since = if (item["since"] == null) 0 else item.count("since") ?: fail("bad_request")
            try {
                buildJsonObject { put("gameId", gameId); put("ok", true); put("game", view(gameId, secret, since, major)) }
            } catch (e: Refusal) {
                val error = Protocol.json.parseToJsonElement(e.response.body).jsonObject
                JsonObject(mapOf("gameId" to JsonPrimitive(gameId), "ok" to JsonPrimitive(false)) + error)
            }
        }
        return ok(buildJsonObject { put("results", JsonArray(results)) })
    }

    // ---- Contact Invites (protocol.md "Contacts") --------------------------------------------------

    /** Each id ever opened: its Game, the creator's secret and the open's answer, as the Durable Object `contact:<id>` holds them. */
    private class ContactSlot(val gameId: String, val creatorSecret: String, val opened: JsonObject)

    private val contactSlots = HashMap<String, ContactSlot>()

    private fun contactId(o: JsonObject): String = o.string("contactInviteId")?.takeIf { Protocol.isGameId(it) } ?: fail("bad_request")

    /** The slot at [id] whose Game still exists, or null (never opened, or expired and deleted). */
    private fun contactSlot(id: String): ContactSlot? {
        val slot = contactSlots[id] ?: return null
        if (live(slot.gameId) == null) {
            contactSlots.remove(id)
            return null
        }
        return slot
    }

    private fun openContact(o: JsonObject): RelayResponse {
        val id = contactId(o)
        val seat = seatSecret(o)
        val side = when (o.string("side")) { "white" -> Side.WHITE; "black" -> Side.BLACK; else -> fail("bad_request") }
        val days = days(o, 2)
        contactSlot(id)?.let { slot -> return if (slot.creatorSecret == seat) ok(slot.opened) else fail("invite_used") }
        val gameId = hex("contact:$id:${random.nextLong()}")
        val game = Stored(defaultPin, gameId, now, days, side, mutableMapOf(Side.WHITE to null, Side.BLACK to null), Invite("contact", id, now + INVITE_TTL), deleteAt = now + INVITE_TTL)
        game.seats[side] = seat
        games[gameId] = game
        val opened = buildJsonObject {
            put("v", game.v); put("gameId", gameId); put("side", WireSide.name(side)); timeControl(2, days)
            put("inviteExpiresAt", now + INVITE_TTL); put("serverTime", now)
        }
        contactSlots[id] = ContactSlot(gameId, seat, opened)
        return ok(opened, 201)
    }

    private fun readContact(id: String): RelayResponse {
        val slot = contactSlot(id) ?: fail("invite_not_found")
        val game = games.getValue(slot.gameId)
        val invite = game.invite ?: fail("invite_not_found")
        return ok(buildJsonObject {
            timeControl(2, game.daysPerMove); put("side", WireSide.name(game.creatorSide.opponent)); put("inviteExpiresAt", invite.expiresAt)
        })
    }

    private fun redeemContact(id: String, seat: String): RelayResponse {
        val slot = contactSlot(id) ?: fail("invite_not_found")
        return redeem(slot.gameId, null, id, seat)
    }

    private fun cancelContact(id: String, secret: String): RelayResponse {
        val slot = contactSlot(id) ?: fail("game_not_found")
        if (slot.creatorSecret != secret) fail("bad_seat_secret")
        if (games.getValue(slot.gameId).invite == null) fail("invite_redeemed")
        games.remove(slot.gameId)
        contactSlots.remove(id)
        return ok(buildJsonObject { put("cancelled", true); put("gameId", slot.gameId) })
    }

    // ---- The Matchmaker (v2) ------------------------------------------------------------------

    /** A Ticket; once paired, its Game's [gameId], [side], [startedAt] and pin [v]. */
    private class FakeTicket(var days: Int, val openedAt: Long, val expiresAt: Long, var gameId: String? = null, var side: Side? = null, var startedAt: Long? = null, var v: String? = null)

    private val tickets = LinkedHashMap<String, FakeTicket>()

    /** How many Tickets wait. */
    fun waitingTickets(): Int = tickets.values.count { it.gameId == null && now < it.expiresAt }

    private fun ticketBody(secret: String, t: FakeTicket): JsonObject {
        if (t.gameId == null && now >= t.expiresAt) fail("ticket_not_found")
        return buildJsonObject {
            if (t.gameId == null) {
                put("status", "waiting"); put("ticketExpiresAt", t.expiresAt)
                val elsewhere = offerOrder(olderWaiting(secret).map { it.value }.filter { it.days != t.days }, t.days)
                if (switches && elsewhere.isNotEmpty()) {
                    put("waitingTimeControls", JsonArray(elsewhere.map { d -> buildJsonObject { put("kind", "correspondence"); put("days", d) } }))
                }
            } else {
                put("status", "matched"); put("v", t.v); put("gameId", t.gameId); put("side", WireSide.name(t.side!!))
                timeControl(2, t.days); put("startedAt", t.startedAt!!); put("serverTime", now)
            }
        }
    }

    private fun readTicket(secret: String): RelayResponse = ok(ticketBody(secret, tickets[secret] ?: fail("ticket_not_found")))

    /** `POST /v3/match` or `/v2/match`, its `v` checked: a Ticket opened through either pairs with one opened through the other. */
    private fun match(o: JsonObject): RelayResponse {
        val secret = seatSecret(o)
        tickets[secret]?.takeIf { it.gameId != null || now < it.expiresAt }?.let { return ok(ticketBody(secret, it)) }
        val days = days(o, 2)
        val waiting = tickets.entries.firstOrNull { (_, t) -> t.gameId == null && now < t.expiresAt && t.days == days }
        val ticket = FakeTicket(days, now, now + TICKET_TTL)
        tickets.remove(secret)
        tickets[secret] = ticket
        if (waiting != null) pair(waiting.key, waiting.value, secret, ticket)
        return ok(ticketBody(secret, ticket))
    }

    /** A new Game for two Tickets, at [ticket]'s days, with the [defaultPin] whatever request major opened them. */
    private fun pair(otherSecret: String, other: FakeTicket, secret: String, ticket: FakeTicket) {
        val gameId = hex("unique:${random.nextLong()}")
        val otherSide = if (random.nextBoolean()) Side.WHITE else Side.BLACK
        val pin = defaultPin
        games[gameId] = Stored(pin, gameId, now, ticket.days, otherSide, mutableMapOf(otherSide to otherSecret, otherSide.opponent to secret), null, startedAt = now, deleteAt = now + RETENTION)
        other.gameId = gameId; other.side = otherSide; other.startedAt = now; other.v = pin
        ticket.gameId = gameId; ticket.side = otherSide.opponent; ticket.startedAt = now; ticket.v = pin
    }

    /** The waiting Tickets opened before [secret]'s, oldest first (2.1: the only ones it hears of, or may Switch to). */
    private fun olderWaiting(secret: String): List<Map.Entry<String, FakeTicket>> =
        tickets.entries.takeWhile { it.key != secret }.filter { (_, t) -> t.gameId == null && now < t.expiresAt }

    /**
     * The days of [waiting] in protocol.md's offer order for a Ticket at [own] days: the longest wait
     * first, and within SIMILAR_WAIT of a group's first, the nearest days, then the shorter.
     */
    private fun offerOrder(waiting: List<FakeTicket>, own: Int): List<Int> {
        val nearest = compareBy<Pair<Int, Long>>({ kotlin.math.abs(it.first - own) }, { it.first })
        val opened = waiting.groupBy { it.days }.map { (days, ts) -> days to ts.minOf { it.openedAt } }
        val groups = mutableListOf<MutableList<Pair<Int, Long>>>()
        for (tc in opened.sortedWith(compareBy<Pair<Int, Long>> { it.second }.then(nearest))) {
            val group = groups.lastOrNull()
            if (group != null && tc.second - group.first().second <= SIMILAR_WAIT) group += tc else groups += mutableListOf(tc)
        }
        return groups.flatMap { group -> group.sortedWith(nearest).map { it.first } }
    }

    /** The Switch (`/v3/match/switch`, `/v2/match/switch`), its `v` checked, in protocol.md's order of checks. */
    private fun switchTicket(secret: String, o: JsonObject): RelayResponse {
        if (!Protocol.isToken(secret)) fail("bad_seat_secret")
        val days = days(o, 2)
        val ticket = tickets[secret]?.takeIf { it.gameId != null || now < it.expiresAt } ?: fail("ticket_not_found")
        if (ticket.gameId != null) fail("ticket_matched", extra = ticketBody(secret, ticket))
        val (otherSecret, other) = olderWaiting(secret).firstOrNull { it.value.days == days } ?: fail("no_ticket_waiting")
        ticket.days = days
        pair(otherSecret, other, secret, ticket)
        return ok(ticketBody(secret, ticket))
    }

    private fun cancelTicket(secret: String): RelayResponse {
        val ticket = tickets[secret]?.takeIf { it.gameId != null || now < it.expiresAt } ?: fail("ticket_not_found")
        if (ticket.gameId != null) fail("ticket_matched", extra = ticketBody(secret, ticket))
        tickets.remove(secret)
        return ok(buildJsonObject { put("cancelled", true) })
    }

    // ---- Secrets and replies -----------------------------------------------------------------

    private fun token(): String {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
        return String(CharArray(43) { alphabet[random.nextInt(64)] })
    }

    private fun newCode(): String {
        val crockford = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
        while (true) {
            val code = String(CharArray(8) { crockford[random.nextInt(32)] })
            if (hex("invite:$code") !in games) return code
        }
    }

    private fun hex(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

    private class Refusal(val code: String, val response: RelayResponse) : RuntimeException()

    private fun fail(code: String, extra: Map<String, JsonElement> = emptyMap()): Nothing =
        throw Refusal(code, RelayResponse(STATUS.getValue(code), error(code, extra)))

    private fun error(code: String, extra: Map<String, JsonElement> = emptyMap()): String =
        JsonObject(mapOf("error" to JsonObject(mapOf("code" to JsonPrimitive(code), "message" to JsonPrimitive("fake: $code")) + extra))).toString()

    private fun ok(body: JsonObject, status: Int = 200) = RelayResponse(status, body.toString())

    companion object {
        const val START = 1_790_000_000_000L
        const val INVITE_TTL = 48 * 3_600_000L
        const val RETENTION = 30 * Protocol.DAY_MS
        const val MAX_ENTRIES = 2_000
        const val REDEEM_LIMIT = 10
        const val TICKET_TTL = 7 * Protocol.DAY_MS
        const val SIMILAR_WAIT = 3_600_000L
        const val LIVE_TICKET_TTL = 60_000L

        private val VERSION = Regex("""\d{1,4}\.\d{1,4}""")

        /** Every `/v3/` path and its methods (protocol.md "Request shapes (v3)"), the Public Log aside. */
        private val V3_ROUTES = mapOf(
            "/v3/games" to setOf("POST"), "/v3/invites/redeem" to setOf("POST"), "/v3/games/join" to setOf("POST"),
            "/v3/invites/cancel" to setOf("POST"), "/v3/games/cancel" to setOf("POST"), "/v3/sync" to setOf("POST"), "/v3/events" to setOf("POST"),
            "/v3/live/ticket" to setOf("POST"), "/v3/live" to setOf("GET"), "/v3/match" to setOf("POST", "GET"),
            "/v3/match/cancel" to setOf("POST"), "/v3/match/switch" to setOf("POST"),
            "/v3/contact-invites/open" to setOf("POST"), "/v3/contact-invites/read" to setOf("POST"),
            "/v3/contact-invites/redeem" to setOf("POST"), "/v3/contact-invites/cancel" to setOf("POST"),
        )

        /** game.ts: PRESENCE_TIMEOUT_MS and MAX_WS_MESSAGE_BYTES. */
        const val PRESENCE_TIMEOUT = 10_000L
        const val MAX_LIVE_BYTES = 256

        val STATUS = mapOf(
            "bad_request" to 400, "unsupported_version" to 400, "bad_seat_secret" to 401, "not_your_turn" to 403,
            "not_found" to 404, "game_not_found" to 404, "invite_not_found" to 404, "method_not_allowed" to 405,
            "version_mismatch" to 409, "invite_used" to 409, "invite_redeemed" to 409, "game_not_started" to 409,
            "seq_conflict" to 409, "game_closed" to 409, "rematch_already_offered" to 409, "no_rematch_offer" to 409,
            "rematch_answered" to 409, "claim_too_early" to 409, "draw_already_offered" to 409, "no_draw_offer" to 409,
            "game_not_over" to 409, "log_full" to 409, "body_too_large" to 413, "upgrade_required" to 426, "rate_limited" to 429,
            "unsupported_time_control" to 400, "ticket_not_found" to 404, "time_up" to 409, "ticket_matched" to 409,
            "contact_already_offered" to 409, "matchmaker_full" to 429, "no_ticket_waiting" to 409,
            "illegal_move" to 422, "wrong_result" to 422, "wrong_hash" to 422,
            "move_played" to 409, "cancel_too_early" to 409, "cancel_not_allowed" to 403,
        )
    }
}

/** What can go wrong between a phone and the Relay, injected per request. */
class Weather(
    val offline: Double = 0.0,
    val lostResponse: Double = 0.0,
    val duplicate: Double = 0.0,
    val restart: Double = 0.0,
)

/**
 * A transport to [relay] through bad [weather]: a request that never arrives (offline), a response
 * that never comes back after the Relay acted (lost), a request delivered twice (duplicate), and a
 * Relay restart that answers 503 without acting. [beforeDelivery] runs just before a request reaches
 * the Relay, so a test can interleave the other phone's actions there.
 */
class FlakyTransport(
    private val relay: FakeRelay,
    private val random: Random,
    var weather: Weather = Weather(),
    var beforeDelivery: (suspend (RelayRequest) -> Unit)? = null,
    /** The Relay's door this phone knocks at: the Tool's, or an older Chess's ([FakeRelay.serve]). */
    private val door: (FakeRelay, RelayRequest) -> RelayResponse = FakeRelay::handle,
) : RelayTransport {
    var delivered = 0
        private set

    override suspend fun exchange(request: RelayRequest): RelayResponse {
        val w = weather
        if (random.nextDouble() < w.offline) throw IOException("offline")
        if (random.nextDouble() < w.restart) return RelayResponse(503, "<html>restarting</html>")
        beforeDelivery?.invoke(request)
        delivered++
        var response = door(relay, request)
        if (random.nextDouble() < w.duplicate) response = door(relay, request)
        if (random.nextDouble() < w.lostResponse) throw IOException("the response was lost")
        return response
    }
}
