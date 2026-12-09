package com.yarosz.chess.relay

import com.yarosz.chess.rules.Side
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

/**
 * The Tool's requests against protocol/vectors/requests-v3.json: each [Route] is one of its requests
 * by name, method and path, and [RelayClient] sends each one as the vector's example and reads its
 * answer.
 */
class RequestsV3Test {

    private val requests = Json.parseToJsonElement(File("../protocol/vectors/requests-v3.json").readText())
        .jsonObject.getValue("requests").jsonArray.map { it.jsonObject }.associateBy { it.str("name") }

    private fun JsonObject.str(key: String) = getValue(key).jsonPrimitive.content

    @Test
    fun `every route is a request of the vectors, by name, method and path`() {
        for (route in Route.entries.filter { "${it.method} ${it.path}" !in RequestsV3.awaitingVectors }) {
            val vector = assertNotNull(requests[route.wire], "${route.wire} in requests-v3.json")
            assertEquals(vector.str("method"), route.method, route.wire)
            assertEquals(vector.str("path"), route.path, route.wire)
        }
        assertEquals(RequestsV3.awaitingVectors.keys, Route.entries.map { "${it.method} ${it.path}" }.filter { it !in RequestsV3.listed }.toSet())
        assertEquals(emptySet(), RequestsV3.awaitingVectors.keys.filter { it in RequestsV3.listed }.toSet(), "a request the vectors list is no longer awaiting them")
    }

    @Test
    fun `the Tool sends no Public Log request`() {
        val sent = Route.entries.map { it.path }
        assertTrue(sent.none { it.startsWith("/v3/log") || it == "/v3/find" }, "$sent")
    }

    /** The vectors' requests [exchange] has sent, by name. */
    private val exchanged = mutableSetOf<String>()

    /** The one request [send] makes, answered with the vector's example response. */
    private fun exchange(name: String, send: suspend (RelayClient) -> RelayReply<*>): Pair<RelayRequest, RelayReply<*>> = runBlocking {
        exchanged += name
        val vector = requests.getValue(name)
        val response = vector.getValue("response").jsonObject
        var sent: RelayRequest? = null
        val client = RelayClient { request ->
            assertEquals(null, sent, "one request")
            sent = request
            RelayResponse(response.getValue("status").jsonPrimitive.int, response.getValue("body").toString())
        }
        val reply = send(client)
        val request = assertNotNull(sent, name)
        val example = vector.getValue("example").jsonObject
        assertEquals("${vector.str("method")} ${vector.str("path")}", "${request.method} ${request.path}", name)
        val auth = example.getValue("headers").jsonObject["Authorization"]?.jsonPrimitive?.content
        assertEquals(auth?.removePrefix("Bearer "), request.bearer, "$name: the bearer")
        val body = example.getValue("body")
        if (body is JsonNull) assertEquals(null, request.body, name)
        else assertEquals(codeAsTyped(body), codeAsTyped(Json.parseToJsonElement(checkNotNull(request.body))), "$name: the body")
        if (response.getValue("status").jsonPrimitive.int < 300) assertIs<RelayReply.Ok<*>>(reply, "$name: $reply")
        else assertEquals(
            response.getValue("body").jsonObject.getValue("error").jsonObject.str("code"),
            assertIs<RelayReply.Refused>(reply, "$name: $reply").error.detail.code,
        )
        request to reply
    }

    /** An Invite Code goes as the player typed it, normalized: the vector's `ABCD-EFGH` and the Tool's `ABCDEFGH` are one code. */
    private fun codeAsTyped(body: JsonElement): JsonElement {
        val o = body.jsonObject
        val code = o["inviteCode"]?.jsonPrimitive?.content ?: return body
        return JsonObject(o + ("inviteCode" to JsonPrimitive(InviteCodes.normalize(code))))
    }

    private fun example(name: String): JsonObject = requests.getValue(name).getValue("example").jsonObject.getValue("body").jsonObject

    private fun bearer(name: String): String =
        requests.getValue(name).getValue("example").jsonObject.getValue("headers").jsonObject.getValue("Authorization").jsonPrimitive.content.removePrefix("Bearer ")

    @Test
    fun `the Tool sends each request as the vector's example, and reads its answer`() {
        exchange("health") { it.health() }
        exchange("games_create") { it.create(Side.WHITE, TimeControl.Correspondence(3), InviteKind.CODE) }
        example("invite_redeem").let { b -> exchange("invite_redeem") { it.redeem(b.str("inviteCode"), b.str("seatSecret")) } }
        example("game_join").let { b -> exchange("game_join") { it.join(b.str("gameId"), b.str("joinToken"), b.str("seatSecret")) } }
        exchange("invite_cancel") { it.cancelInvite(example("invite_cancel").str("gameId"), bearer("invite_cancel")) }
        val item = example("sync").getValue("games").jsonArray.single().jsonObject
        val (_, read) = exchange("sync") { it.sync(listOf(SyncItem(item.str("gameId"), item.str("seatSecret"), item.getValue("since").jsonPrimitive.long))) }
        assertEquals("2.0", (read as RelayReply.Ok<List<SyncResult>>).value.single().game?.v, "a Game's pin")
        val append = example("events_append")
        exchange("events_append") {
            it.append(append.str("gameId"), bearer("events_append"), Append(append.str("v"), append.getValue("seq").jsonPrimitive.long, append.getValue("ply").jsonPrimitive.int, append.str("kind"), uci = append.str("uci"), hash = append.str("hash")))
        }
        exchange("live_ticket") { it.liveTicket(example("live_ticket").str("gameId"), bearer("live_ticket")) }
        example("match_open").let { b -> exchange("match_open") { it.openTicket(TimeControl.Correspondence(3), b.str("seatSecret")) } }
        val (_, matched) = exchange("match_read") { it.ticket(bearer("match_read")) }
        assertEquals("2.0", assertIs<Ticket.Matched>((matched as RelayReply.Ok<*>).value).v, "a matched answer's v is the pin")
        exchange("match_cancel") { it.cancelTicket(bearer("match_cancel")) }
        val days = example("match_switch").getValue("timeControl").jsonObject.getValue("days").jsonPrimitive.int
        val (_, switched) = exchange("match_switch") { it.switchTicket(bearer("match_switch"), TimeControl.Correspondence(days)) }
        assertEquals(TimeControl.Correspondence(days), assertIs<Ticket.Matched>((switched as RelayReply.Ok<*>).value).timeControl)
        example("contact_invite_open").let { b ->
            val (_, opened) = exchange("contact_invite_open") {
                it.openContactInvite(b.str("contactInviteId"), Side.WHITE, TimeControl.Correspondence(3), b.str("seatSecret"))
            }
            assertIs<RelayReply.Ok<*>>(opened)
        }
        val (_, view) = exchange("contact_invite_read") { it.readContactInvite(example("contact_invite_read").str("contactInviteId")) }
        assertEquals(Side.BLACK, assertIs<ContactInviteView>((view as RelayReply.Ok<*>).value).side, "the joiner's side")
        example("contact_invite_redeem").let { b -> exchange("contact_invite_redeem") { it.redeemContactInvite(b.str("contactInviteId"), b.str("seatSecret")) } }
        exchange("contact_invite_cancel") { it.cancelContactInvite(example("contact_invite_cancel").str("contactInviteId"), bearer("contact_invite_cancel")) }
        assertEquals((Route.entries - Route.LIVE).map { it.wire }.toSet(), exchanged, "every request the client sends; the socket is the connector's")
    }

    /**
     * The 3.5 cancel (PV81), held to the example of chessfax/protocol's merged spec until the copy in
     * protocol/ moves to the v3.5 tag and its vector replaces this test.
     */
    @Test
    fun `the Tool sends the cancel as the 3_5 example, and reads its answer`() = runBlocking<Unit> {
        val gameId = "5f0c".padEnd(64, '1')
        val secret = bearer("live_ticket")
        var sent: RelayRequest? = null
        val client = RelayClient { request ->
            sent = request
            RelayResponse(200, """{"cancelled":true,"gameId":"$gameId"}""")
        }
        val reply = assertIs<RelayReply.Ok<Cancelled>>(client.cancelGame(gameId, secret))
        assertEquals(Cancelled(true, gameId), reply.value)
        val request = assertNotNull(sent)
        assertEquals("POST /v3/games/cancel", "${request.method} ${request.path}")
        assertEquals(secret, request.bearer)
        assertEquals(Json.parseToJsonElement("""{"v":"3.5","gameId":"$gameId"}"""), Json.parseToJsonElement(checkNotNull(request.body)))
        assertEquals(null, RequestsV3.why(request.method, request.path, bearer = true))
        val early = """{"error":{"code":"cancel_too_early","message":"…","opensAt":1797076800000}}"""
        val refused = assertIs<RelayReply.Refused>(RelayClient { RelayResponse(409, early) }.cancelGame(gameId, secret))
        assertEquals(ErrorCode.CANCEL_TOO_EARLY, refused.error.code)
        assertEquals(1797076800000, refused.error.detail.opensAt)
        val gone = """{"error":{"code":"game_not_found","message":"…","cancelled":true}}"""
        assertEquals(true, assertIs<RelayReply.Refused>(RelayClient { RelayResponse(404, gone) }.cancelGame(gameId, secret)).error.detail.cancelled)
        val old = """{"error":{"code":"not_found","message":"…"}}"""
        assertEquals(ErrorCode.NOT_FOUND, assertIs<RelayReply.Refused>(RelayClient { RelayResponse(404, old) }.cancelGame(gameId, secret)).error.code, "a Relay before 3.5 refuses, it doesn't go unanswered")
    }

    @Test
    fun `the fake Relay's door refuses any other request, loudly, and keeps it`() {
        val relay = FakeRelay()
        for ((method, path) in listOf("GET" to "/v2/match", "POST" to "/v3/sync?since=3", "DELETE" to "/v3/match", "GET" to "/v3/games/x/events")) {
            val failure = assertFailsWith<AssertionError> { relay.handle(RelayRequest(method, path, body = """{"v":"3.0"}""")) }
            assertTrue("$method $path" in failure.message.orEmpty(), failure.message)
        }
        assertEquals(listOf("GET /v2/match", "POST /v3/sync?since=3", "DELETE /v3/match", "GET /v3/games/x/events"), relay.violations.toList())
        assertEquals(400, relay.serve(RelayRequest("POST", "/v3/sync?since=3", body = """{"v":"3.0","games":[]}""")).status, "the Relay's own answer to a query string")
        val notTheTools = """{"v":"3.0","day":"2026-12-05"}"""
        val failure = assertFailsWith<AssertionError> { relay.handle(RelayRequest("POST", "/v3/log/day", body = notTheTools)) }
        assertTrue("none of the Tool's" in failure.message.orEmpty(), failure.message)
        val secret = bearer("live_ticket")
        val wrongBearer = listOf(
            RelayRequest("POST", Route.LIVE_TICKET.path, body = """{"v":"3.0","gameId":"${"a".repeat(64)}"}"""),
            RelayRequest("POST", Route.SYNC.path, secret, """{"v":"3.0","games":[]}"""),
            RelayRequest("POST", Route.GAMES_CREATE.path, secret, """{"v":"3.0"}"""),
            RelayRequest("GET", Route.HEALTH.path, secret),
        )
        for (request in wrongBearer) {
            val wrong = assertFailsWith<AssertionError>("$request") { relay.handle(request) }
            assertTrue("bearer" in wrong.message.orEmpty(), wrong.message)
        }
    }

    @Test
    fun `no request body prints an id or a secret`() {
        val id = "5f0c".padEnd(64, '1')
        val secret = bearer("live_ticket")
        val token = example("game_join").str("joinToken")
        val code = "ABCDEFGH"
        val bodies = listOf(
            CreateRequest("3.0", "2.0", Side.WHITE, TimeControl.Correspondence(3), "code"),
            RedeemRequest("3.0", code, secret),
            JoinRequest("3.0", id, token, secret),
            GameRef("3.0", id),
            Versioned("3.0"),
            SyncItem(id, secret, 3),
            SyncRequest("3.0", listOf(SyncItem(id, secret, 3))),
            NewTicket("3.0", TimeControl.Correspondence(3), secret),
            SwitchTicket("3.0", TimeControl.Correspondence(7)),
        )
        for (body in bodies) {
            val text = body.toString()
            assertTrue(listOf(id, secret, token, code).none { it in text }, text)
        }
    }
}
