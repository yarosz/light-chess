package com.yarosz.chess.relay

import java.io.IOException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * A phone on an older Chess, as the Relay sees it: Chess 0.6.x speaks [Major.V1] only, Chess 0.7.0
 * [Major.V2]. Each request this Tool's [RelayClient] makes is sent as that Chess sent it, with the ids
 * in the path, through [next] (a [FakeRelay]'s unchecked door, or a real Worker), so a test can play
 * an Opponent who hasn't updated, or create a v1 Game as 0.6.x did before its phone updated. The
 * answers come back as the Relay gives them. Such a phone has no live socket.
 */
class OlderChess(private val major: Major, private val next: RelayTransport) : RelayTransport {
    constructor(major: Major, relay: FakeRelay) : this(major, RelayTransport { relay.serve(it) })

    init {
        require(major != Major.V3) { "an older Chess speaks major 1 or 2" }
    }

    private val v = major.version
    private val root = "/v${major.number}"

    override suspend fun exchange(request: RelayRequest): RelayResponse = next.exchange(older(request))

    private fun older(request: RelayRequest): RelayRequest {
        val o = request.body?.let { Protocol.json.parseToJsonElement(it).jsonObject } ?: JsonObject(emptyMap())
        fun text(key: String) = o.getValue(key).jsonPrimitive.content
        fun post(path: String, body: JsonObject, bearer: String? = request.bearer) = RelayRequest("POST", path, bearer, body.toString())
        return when ("${request.method} ${request.path}") {
            "GET /health" -> request
            "POST /v3/games" -> post("$root/games", buildJsonObject {
                put("v", v); put("side", o.getValue("side"))
                val tc = o.getValue("timeControl").jsonObject
                if (major == Major.V1) put("daysPerMove", tc.getValue("days")) else put("timeControl", tc)
                put("invite", o.getValue("invite"))
            })
            "POST /v3/invites/redeem" -> post("$root/invites/${text("inviteCode")}/redeem", buildJsonObject { put("v", v); put("seatSecret", o.getValue("seatSecret")) })
            "POST /v3/games/join" -> post("$root/games/${text("gameId")}/join", buildJsonObject {
                put("v", v); put("seatSecret", o.getValue("seatSecret")); put("joinToken", o.getValue("joinToken"))
            })
            "POST /v3/invites/cancel" -> RelayRequest("DELETE", "$root/games/${text("gameId")}/invite", request.bearer)
            "POST /v3/sync" -> post("$root/sync", buildJsonObject { put("v", v); put("games", o.getValue("games")) })
            // An older Chess sent an append to its own `v`'s major.
            "POST /v3/events" -> post("/v${text("v").substringBefore('.')}/games/${text("gameId")}/events", JsonObject(o - "gameId"))
            "POST /v3/match" -> post("/v2/match", JsonObject(o + ("v" to JsonPrimitive("2.0"))))
            "GET /v3/match" -> RelayRequest("GET", "/v2/match", request.bearer)
            "POST /v3/match/cancel" -> RelayRequest("DELETE", "/v2/match", request.bearer)
            "POST /v3/match/switch" -> post("/v2/match/switch", JsonObject(o + ("v" to JsonPrimitive("2.1"))))
            else -> throw IOException("Chess before v3 never sent ${request.method} ${request.path}")
        }
    }
}
