package com.yarosz.chess.rules

import java.io.File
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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The protocol's rules conformance vectors (protocol/vectors/README.md): the rules core passes every
 * case, as every other client must, and the generator still writes exactly the committed files.
 */
class ConformanceTest {

    private val dir = File("../protocol/vectors")

    private val required = mapOf(
        "perft.json" to listOf("name", "fen", "counts"),
        "moves.json" to listOf("name", "fen", "canonicalFen", "digest", "moves"),
        "results.json" to listOf("name", "fen", "result"),
        "games.json" to listOf("name", "moves", "san", "fens", "digests", "result"),
        "refusals.json" to listOf("name"),
    )

    /** A rules file's cases, after manifest.json vouches for its bytes and count and every case has its fields. */
    private fun cases(file: String): List<JsonObject> {
        val manifest = Json.parseToJsonElement(File(dir, "manifest.json").readText()).jsonObject
        assertEquals(ConformanceVectors.FORMAT, manifest.getValue("format").jsonPrimitive.int, "manifest.json format")
        val entry = assertNotNull(manifest.getValue("files").jsonObject[file], "$file is not in manifest.json").jsonObject
        val bytes = File(dir, file).readBytes()
        assertEquals(entry.getValue("sha256").jsonPrimitive.content, sha256Hex(bytes), "$file: SHA-256")
        val cases = Json.parseToJsonElement(bytes.decodeToString()).jsonObject.getValue("cases").jsonArray.map { it.jsonObject }
        assertEquals(entry.getValue("cases").jsonPrimitive.int, cases.size, "$file: number of cases")
        assertTrue(cases.isNotEmpty(), "$file: no cases")
        for (case in cases) for (field in required.getValue(file)) assertTrue(field in case, "$file: ${case["name"]} has no $field")
        return cases
    }

    private fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.content

    private fun JsonObject.texts(key: String) = getValue(key).jsonArray.map { it.jsonPrimitive.content }

    private fun resultText(json: JsonElement?): String? =
        if (json == null || json is JsonNull) null else json.jsonObject.let { "${it.text("result")} ${it.text("reason")}" }

    /** A Game Event as the vectors write it, in the generator's text form. */
    private fun eventText(json: JsonElement): String =
        if (json is JsonPrimitive) json.content else json.jsonObject.let { "${it.text("kind")}:${it.text("side")}" }

    private fun start(case: JsonObject) = Game.of(case["start"]?.let { Position.fromFen(it.jsonPrimitive.content) } ?: Position.START)

    @Test
    fun `perft json`() {
        for (case in cases("perft.json")) {
            val position = Position.fromFen(case.text("fen"))
            val want = case.getValue("counts").jsonArray.map { it.jsonPrimitive.long }
            assertEquals(want, want.indices.map { perft(position, it + 1) }, case.text("name"))
        }
    }

    @Test
    fun `moves json`() {
        for (case in cases("moves.json")) {
            val name = case.text("name")
            val position = Position.fromFen(case.text("fen"))
            assertEquals(case.text("canonicalFen"), position.canonicalFen, name)
            assertEquals(case.text("digest"), position.digest, name)
            val want = case.getValue("moves").jsonObject.mapValues { it.value.jsonPrimitive.content }
            assertEquals(want, position.legalMoves.associate { it.uci to position.san(it) }, name)
        }
    }

    @Test
    fun `results json`() {
        for (case in cases("results.json")) {
            val name = case.text("name")
            val game = Game.of(Position.fromFen(case.text("fen")))
            assertEquals(resultText(case["result"]), ConformanceVectors.resultText(game.result), name)
            if (game.result == null) {
                val onTime = (game + LostOnTime(game.position.sideToMove)).result
                assertEquals(resultText(case["sideToMoveRunsOut"]), ConformanceVectors.resultText(onTime), "$name: on time")
            } else {
                assertNull(case["sideToMoveRunsOut"], name)
            }
        }
    }

    @Test
    fun `games json`() {
        for (case in cases("games.json")) {
            val name = case.text("name")
            val events = case["events"]?.jsonArray?.map(::eventText) ?: case.texts("moves")
            val sans = case.texts("san")
            val fens = case.texts("fens")
            val digests = case.texts("digests")
            var game = start(case)
            for ((i, text) in events.withIndex()) {
                assertNull(game.result, "$name: a Result before Game Event ${i + 1}")
                val event = assertNotNull(ConformanceVectors.event(text, game), "$name: $text at Game Event ${i + 1}")
                game += event
                if (event is Move) {
                    val ply = game.ply - 1
                    assertEquals(sans[ply], game.positions[ply].san(event), "$name: SAN at ply ${ply + 1}")
                    assertEquals(fens[ply], game.position.canonicalFen, "$name: canonical FEN at ply ${ply + 1}")
                    assertEquals(digests[ply], game.position.digest, "$name: digest at ply ${ply + 1}")
                }
            }
            assertEquals(case.texts("moves"), game.moves.map { it.uci }, name)
            assertEquals(listOf(sans.size, fens.size, digests.size), List(3) { game.ply }, "$name: one SAN, FEN and digest per Move")
            assertEquals(resultText(case["result"]), ConformanceVectors.resultText(game.result), name)
        }
    }

    @Test
    fun `refusals json`() {
        for (case in cases("refusals.json")) {
            val name = case.text("name")
            case["fen"]?.let { fen ->
                assertTrue(runCatching { Position.fromFen(fen.jsonPrimitive.content) }.exceptionOrNull() is FenException, "$name: the FEN is read")
                return@let
            } ?: run {
                var game = start(case)
                for (text in case.getValue("events").jsonArray.map(::eventText)) game += assertNotNull(ConformanceVectors.event(text, game), "$name: $text")
                case["refused"]?.let { refused ->
                    val event = ConformanceVectors.event(eventText(refused), game)
                    assertTrue(event == null || runCatching { game + event }.isFailure, "$name: ${eventText(refused)} is accepted")
                } ?: run {
                    val result = ConformanceVectors.resultText(game.result)
                    assertEquals(resultText(case["result"]), result, name)
                    assertTrue(resultText(case["claimed"]) != result, "$name: the stated Result is the rules' own")
                }
            }
        }
    }

    @Test
    fun `the generator writes exactly the committed vectors`() {
        for ((file, text) in ConformanceVectors.files()) assertEquals(File(dir, file).readText(), text, file)
    }
}
