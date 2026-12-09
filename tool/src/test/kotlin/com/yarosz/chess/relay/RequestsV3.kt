package com.yarosz.chess.relay

import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * The requests a v3 client may send: each method and path pair of protocol/vectors/requests-v3.json,
 * with its `auth`, read from the file (protocol.md "What the phone does with this (v3)": a client's
 * tests check every request it sends against it). [FakeRelay]'s door for the Tool holds every request
 * to it, and to the Tool's own [Route]s, so every test that plays through the fake Relay checks it.
 */
object RequestsV3 {
    private val vectors = Json.parseToJsonElement(File("../protocol/vectors/requests-v3.json").readText()).jsonObject

    /** Each request the vectors list, as "METHOD path", with its `auth`: `none`, `bearer`, `body` or `ticket`. */
    private val auth: Map<String, String> = vectors.getValue("requests").jsonArray.associate { r ->
        val o = r.jsonObject
        "${o.getValue("method").jsonPrimitive.content} ${o.getValue("path").jsonPrimitive.content}" to o.getValue("auth").jsonPrimitive.content
    }

    /** Every request the vectors list, as "METHOD path". */
    val listed: Set<String> = auth.keys

    /**
     * The Tool's requests that protocol/vectors/requests-v3.json doesn't list yet, with their `auth`:
     * the 3.5 cancel (PV81), until the copy in protocol/ moves to the v3.5 tag. Then this goes, and
     * every check holds it to the vectors as any other request.
     */
    val awaitingVectors: Map<String, String> = mapOf("POST /v3/games/cancel" to BEARER)

    /** The 3.5 error codes of the cancel (PV81), which the doc in protocol/ lacks until the copy moves to the v3.5 tag, with their statuses. */
    val awaitingCodes: Map<String, Int> = mapOf("move_played" to 409, "cancel_too_early" to 409, "cancel_not_allowed" to 403)

    /** The Tool's own requests: [Route]'s, a subset of [listed] and [awaitingVectors]. */
    private val tool: Set<String> = Route.entries.map { "${it.method} ${it.path}" }.toSet()

    /** Why [method] [path], sent with a bearer or without, is no request of this Tool, or null when it is one. */
    fun why(method: String, path: String, bearer: Boolean): String? {
        val request = "$method $path"
        val auth = auth[request] ?: awaitingVectors[request]
        return when {
            '?' in path -> "a query string; a v3 request has none"
            auth == null -> "no method and path of protocol/vectors/requests-v3.json"
            request !in tool -> "a request of the vectors, but none of the Tool's (Route)"
            auth == BEARER && !bearer -> "no bearer, where the vectors' auth is bearer"
            auth != BEARER && bearer -> "a bearer, where the vectors' auth is $auth"
            else -> null
        }
    }

    private const val BEARER = "bearer"
}
