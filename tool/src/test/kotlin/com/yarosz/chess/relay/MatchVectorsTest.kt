package com.yarosz.chess.relay

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * protocol/vectors/match-v2.1.json, every case and race, replayed twice: against [FakeRelay], which
 * stands in for the Relay in the phone's tests, and through [RelayClient], which must read each
 * answer as the protocol means it and send a Switch's body as the vector does, on v3. From v3 a
 * matched answer also says the Game's pin in `v` ("Versions in v3"), on `/v2/` too, where a 2.x
 * client ignores it. The vectors list the v2.1 answers; their `about` says a Relay that serves v3
 * adds that `v`, which these replays accept.
 */
class MatchVectorsTest {

    private val vectors = Json.parseToJsonElement(File("../protocol/vectors/match-v2.1.json").readText()).jsonObject
    private val anyValue = vectors.getValue("anyValue").jsonArray.map { it.jsonPrimitive.content }.toSet()
    private val cases = vectors.getValue("cases").jsonArray.map { it.jsonObject }
    private val races = vectors.getValue("races").jsonArray.map { it.jsonObject }

    private fun secret(letter: String) = letter.repeat(43)

    /** One case's Matchmaker: [before]'s Tickets opened at their minutes, and the Games named by `sameGame`. */
    private inner class Replay(before: JsonArray) {
        /** The Relay of protocol 2.1, which the vectors describe, before it served major 3. */
        val relay = FakeRelay().apply { majors = listOf(1, 2) }
        private var minute = -120L
        private val games = mutableMapOf<String, String>()

        init {
            for (t in before.map { it.jsonObject }) {
                minute = t["openedAtMinute"]?.jsonPrimitive?.content?.toLong() ?: (minute + 120)
                relay.now = FakeRelay.START + minute * 60_000
                val body = """{"v":"2.0","timeControl":${t.getValue("timeControl")},"seatSecret":"${secret(t.str("ticket"))}"}"""
                val answer = relay.serve(RelayRequest("POST", "/v2/match", null, body))
                assertEquals(200, answer.status, "opening ${t.str("ticket")}: ${answer.body}")
            }
            minute += 120
            relay.now = FakeRelay.START + minute * 60_000
        }

        fun send(request: JsonObject): RelayResponse {
            val body = request["body"]?.takeIf { it != JsonNull }?.toString()?.let { Regex("\"<([A-Z])>\"").replace(it) { m -> "\"${secret(m.groupValues[1])}\"" } }
            val bearer = request["bearer"]?.takeIf { it != JsonNull }?.jsonPrimitive?.content?.let(::secret)
            return relay.serve(RelayRequest(request.str("method"), request.str("path"), bearer, body))
        }

        fun read(letter: String): RelayResponse = relay.serve(RelayRequest("GET", "/v2/match", secret(letter)))

        fun check(want: JsonObject, got: RelayResponse, where: String) {
            assertEquals(want.getValue("status").jsonPrimitive.int, got.status, "$where: ${got.body}")
            val body = Json.parseToJsonElement(got.body)
            same(want.getValue("body"), body, where)
            want["sameGame"]?.jsonPrimitive?.content?.let { label ->
                val gameId = body.jsonObject.getValue("gameId").jsonPrimitive.content
                assertEquals(games.getOrPut(label) { gameId }, gameId, "$where: the same Game as before")
            }
        }
    }

    private fun JsonObject.str(key: String) = getValue(key).jsonPrimitive.content

    /** [got] is [want], where a key of `anyValue` only has to be there with a value of the same type. */
    private fun same(want: JsonElement, got: JsonElement, where: String) {
        when (want) {
            is JsonObject -> {
                val obj = assertIs<JsonObject>(got, where)
                assertEquals(want.keys, if ("v" in want) obj.keys else obj.keys - "v", "$where: keys")
                for ((key, value) in want) {
                    if (key in anyValue) assertEquals((value as JsonPrimitive).isString, (obj.getValue(key) as JsonPrimitive).isString, "$where.$key: type")
                    else same(value, obj.getValue(key), "$where.$key")
                }
            }
            is JsonArray -> {
                val array = assertIs<JsonArray>(got, where)
                assertEquals(want.size, array.size, "$where: ${array}")
                want.zip(array).forEachIndexed { i, (w, g) -> same(w, g, "$where[$i]") }
            }
            else -> assertEquals(want, got, where)
        }
    }

    @Test
    fun `the fake Relay answers every case as the vectors do`() {
        assertTrue(cases.size >= 10)
        for (case in cases) {
            val name = case.str("name")
            val replay = Replay(case.getValue("before").jsonArray)
            replay.check(case.getValue("response").jsonObject, replay.send(case.getValue("request").jsonObject), name)
            for (read in case.getValue("after").jsonArray.map { it.jsonObject }) {
                replay.check(read.getValue("response").jsonObject, replay.read(read.str("ticket")), "$name, then ${read.str("ticket")} reads")
            }
        }
    }

    @Test
    fun `the fake Relay answers every race as the vectors do`() {
        assertTrue(races.isNotEmpty())
        for (race in races) {
            val name = race.str("name")
            val replay = Replay(race.getValue("before").jsonArray)
            val requests = race.getValue("requests").jsonArray.map { it.jsonObject }
            val answers = requests.map { replay.send(it) }
            val winners = answers.indices.filter { answers[it].status == 200 }
            assertEquals(1, winners.size, "$name: exactly one wins")
            val loser = answers.indices.single { it !in winners }
            replay.check(race.getValue("winner").jsonObject, answers[winners.single()], "$name, winner")
            replay.check(race.getValue("loser").jsonObject, answers[loser], "$name, loser")
            replay.check(race.getValue("loserAfter").jsonObject, replay.read(requests[loser].str("bearer")), "$name, the loser reads")
        }
    }

    /** What [RelayClient] makes of [answer] to [request]: a Ticket for a 2xx, the error code for a 4xx. */
    private fun read(request: JsonObject, answer: JsonObject, where: String) {
        val status = answer.getValue("status").jsonPrimitive.int
        val given = answer.getValue("body").jsonObject
        // The v3 Relay's matched answer carries the pin, which the phone reads.
        val body = if (given["status"]?.jsonPrimitive?.content == "matched" && "v" !in given) JsonObject(given + ("v" to JsonPrimitive("2.0"))) else given
        var sent: RelayRequest? = null
        val client = RelayClient { r -> sent = r; RelayResponse(status, body.toString()) }
        val switch = request.str("path") == "/v2/match/switch"
        val tc = request["body"]?.takeIf { it != JsonNull }?.jsonObject?.get("timeControl")?.jsonObject
        val days = tc?.takeIf { it["kind"]?.jsonPrimitive?.content == "correspondence" }?.get("days")?.jsonPrimitive?.int?.takeIf { it in Protocol.DAYS_PER_MOVE }
        val reply = runBlocking {
            if (switch) client.switchTicket(secret("A"), TimeControl.Correspondence(days ?: 7)) else client.ticket(secret("A"))
        }
        if (switch && days != null && request.getValue("body").jsonObject.str("v") == "2.1") {
            val v3 = JsonObject(request.getValue("body").jsonObject + ("v" to JsonPrimitive(Route.MATCH_SWITCH.version)))
            assertEquals("${Route.MATCH_SWITCH.method} ${Route.MATCH_SWITCH.path}", sent.toString(), where)
            assertEquals(v3, Json.parseToJsonElement(sent!!.body!!), "$where: the phone's Switch body, with v3's v")
        }
        if (status >= 400) {
            val refused = assertIs<RelayReply.Refused>(reply, "$where: $reply")
            assertEquals(body.getValue("error").jsonObject.str("code"), refused.error.detail.code, where)
            return
        }
        val ticket = assertIs<RelayReply.Ok<*>>(reply, "$where: $reply").value
        when (body.str("status")) {
            "waiting" -> {
                val listed = body["waitingTimeControls"]?.jsonArray.orEmpty().map { it.jsonObject.getValue("days").jsonPrimitive.int }
                assertEquals(Ticket.Waiting(body.getValue("ticketExpiresAt").jsonPrimitive.content.toLong(), listed), ticket, where)
            }
            "matched" -> {
                val matched = assertIs<Ticket.Matched>(ticket, where)
                assertEquals(body.str("gameId"), matched.gameId, where)
                assertEquals(TimeControl.Correspondence(body.getValue("timeControl").jsonObject.getValue("days").jsonPrimitive.int), matched.timeControl, where)
            }
            else -> fail("$where: status ${body.str("status")}")
        }
    }

    @Test
    fun `the phone reads every answer of the vectors, and sends a Switch as they do`() {
        for (case in cases) {
            val name = case.str("name")
            val request = case.getValue("request").jsonObject
            read(request, case.getValue("response").jsonObject, name)
            val get = JsonObject(mapOf("method" to JsonPrimitive("GET"), "path" to JsonPrimitive("/v2/match")))
            for (after in case.getValue("after").jsonArray.map { it.jsonObject }) read(get, after.getValue("response").jsonObject, "$name, after")
        }
        for (race in races) {
            val request = race.getValue("requests").jsonArray.first().jsonObject
            read(request, race.getValue("winner").jsonObject, race.str("name"))
            read(request, race.getValue("loser").jsonObject, race.str("name"))
        }
    }
}
