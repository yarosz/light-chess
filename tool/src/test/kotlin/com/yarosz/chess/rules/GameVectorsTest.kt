package com.yarosz.chess.rules

import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * protocol/vectors/games.json: Games every client of the protocol replays with its own rules core
 * (ADR 0002, PV42). The browser client at chessfax.com/play passes the same file
 * (scripts/relay-play-test.mjs), so the phone and the web reach the same canonical FEN, digest, SAN
 * and Result at every ply, the lone-king rule on time included (V4).
 */
class GameVectorsTest {

    private val vectors = Json.parseToJsonElement(File("../protocol/vectors/games.json").readText()).jsonObject

    private fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.content
    private fun JsonObject.textOrNull(key: String) = getValue(key).takeIf { it != JsonNull }?.jsonPrimitive?.content

    private fun endOf(result: Result?): String? = when (result) {
        null -> null
        is Result.Win -> if (result.by == WinReason.CHECKMATE) "checkmate" else error("not an automatic end: $result")
        is Result.Draw -> when (result.by) {
            DrawReason.STALEMATE -> "stalemate"
            DrawReason.INSUFFICIENT_MATERIAL -> "insufficient"
            DrawReason.REPETITION -> "repetition"
            DrawReason.FIFTY_MOVE_RULE -> "fifty-move"
            DrawReason.AGREEMENT -> error("not an automatic end: $result")
        }
    }

    private fun resultText(result: Result?): String? = when (result) {
        null -> null
        is Result.Draw -> "1/2-1/2"
        is Result.Win -> if (result.winner == Side.WHITE) "1-0" else "0-1"
    }

    @Test
    fun `every ply of every Game - canonical FEN, digest and SAN - then the automatic end and its Result`() {
        val games = vectors.getValue("games").jsonArray.map { it.jsonObject }
        assertTrue(games.size >= 14)
        for (case in games) {
            val name = case.text("name")
            val start = Position.fromFen(case.text("start"))
            assertEquals(case.text("startDigest"), start.digest, name)
            var game = Game.of(start)
            for (ply in case.getValue("plies").jsonArray.map { it.jsonObject }) {
                val uci = ply.text("uci")
                assertEquals(null, game.result, "$name: $uci after the end")
                val move = assertNotNull(game.position.moveFromUci(uci), "$name: $uci is legal")
                assertEquals(uci, move.uci, name)
                assertEquals(ply.text("san"), game.position.san(move), "$name: $uci")
                game += move
                assertEquals(ply.text("fen"), game.position.canonicalFen, "$name: $uci")
                assertEquals(ply.text("digest"), game.position.digest, "$name: $uci")
            }
            assertEquals(case.textOrNull("end"), endOf(game.result), name)
            assertEquals(case.textOrNull("result"), resultText(game.result), name)
        }
    }

    @Test
    fun `the Result when time runs out, the lone-king draw included`() {
        val cases = vectors.getValue("time").jsonArray.map { it.jsonObject }
        assertTrue(cases.size >= 4)
        for (case in cases) {
            val side = if (case.text("ranOut") == "white") Side.WHITE else Side.BLACK
            val game = Game.of(Position.fromFen(case.text("fen"))) + LostOnTime(side)
            assertEquals(case.text("result"), resultText(game.result), case.text("name"))
        }
    }
}
