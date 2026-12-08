package com.yarosz.chess.relay

import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * The requests a v3 client may send: each method and path pair of protocol/vectors/requests-v3.json,
 * read from the file (protocol.md "What the phone does with this (v3)": a client's tests check every
 * request it sends against it). [FakeRelay]'s door for the Tool holds every request to it, so every
 * test that plays through the fake Relay checks it.
 */
object RequestsV3 {
    private val vectors = Json.parseToJsonElement(File("../protocol/vectors/requests-v3.json").readText()).jsonObject

    /** Every request the vectors list, as "METHOD path". */
    val listed: Set<String> = vectors.getValue("requests").jsonArray.map { r ->
        val o = r.jsonObject
        "${o.getValue("method").jsonPrimitive.content} ${o.getValue("path").jsonPrimitive.content}"
    }.toSet()

    /**
     * What the Tool sends that the vectors of protocol v2.1.0 don't list yet: the Switch on v3
     * ([Route.MATCH_SWITCH]), which chessfax/protocol is adding. [RequestsV3Test] fails once the vectors
     * list it, so this entry goes then.
     */
    val notYetListed: Set<String> = setOf("POST /v3/match/switch")

    /** Why [method] [path] is no request of a v3 client, or null when it is one. */
    fun why(method: String, path: String): String? = when {
        '?' in path -> "a query string; a v3 request has none"
        "$method $path" in listed || "$method $path" in notYetListed -> null
        else -> "no method and path of protocol/vectors/requests-v3.json"
    }
}
