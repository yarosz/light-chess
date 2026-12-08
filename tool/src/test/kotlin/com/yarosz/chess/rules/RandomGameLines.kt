package com.yarosz.chess.rules

import java.io.File
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * Random Games from the rules core, written one per line for protocol/rules/check-games.mjs, which
 * replays them through the Relay's rules (protocol/rules/README.md "Random Games"; run by
 * scripts/random-games.sh). -Drandom.games=<n> and -Drandom.games.seed=<s> set the run: 200 Games of
 * seed 1 unless given.
 */
class RandomGameLines {

    private val vectors = File("../protocol/vectors")
    private val out = File("build/random-games.jsonl")

    @Test
    fun `random Games are written for the Relay's rules to replay`() {
        val games = System.getProperty("random.games")?.toInt() ?: 200
        val seed = System.getProperty("random.games.seed") ?: "1"
        val starts = starts()
        out.parentFile.mkdirs()
        out.bufferedWriter().use { w ->
            for (index in 0 until games) w.appendLine(line(seed, index, starts).toString())
        }
        assertTrue(out.length() > 0, "${out.path} is empty")
    }

    /** The start Position, and every Position of perft.json and of results.json with no Result. */
    private fun starts(): List<String> {
        fun cases(file: String) = Json.parseToJsonElement(File(vectors, file).readText()).jsonObject.getValue("cases").jsonArray.map { it.jsonObject }
        return listOf(Position.START.fen) +
            cases("perft.json").map { it.text("fen") } +
            cases("results.json").filter { it["result"] is JsonNull }.map { it.text("fen") }
    }

    private fun line(seed: String, index: Int, starts: List<String>): JsonObject {
        val random = Random(seed.hashCode().toLong() shl 32 or index.toLong())
        val start = if (random.nextBoolean()) starts.first() else starts.random(random)
        val backAndForth = listOf(0.0, 0.0, 0.5, 0.9).random(random)
        var game = Game.of(Position.fromFen(start))
        val plies = mutableListOf<JsonObject>()
        while (true) {
            if (game.result != null || game.ply == MAX_MOVES) {
                plies += ply(game, null)
                break
            }
            val move = choose(game, random, backAndForth)
            plies += ply(game, move)
            game += move
        }
        return buildJsonObject {
            put("by", "light-chess rules core")
            put("seed", seed)
            put("game", index)
            if (start != starts.first()) put("start", start)
            putJsonArray("moves") { game.moves.forEach { add(JsonPrimitive(it.uci)) } }
            putJsonArray("plies") { plies.forEach { add(it) } }
        }
    }

    /** The Position of [game] now, and the SAN of [next], the Move played from it, if any. */
    private fun ply(game: Game, next: Move?): JsonObject = buildJsonObject {
        val position = game.position
        put("legal", position.legalMoves.map { it.uci }.sorted().joinToString(" "))
        put("digest", position.digest)
        put("halfmove", position.halfmoveClock)
        put("result", wire(game.result) ?: JsonNull)
        if (game.result == null) put("onTime", wire((game + LostOnTime(position.sideToMove)).result) ?: JsonNull)
        if (next != null) put("san", position.san(next))
    }

    /** The mover's last Move undone, with chance [backAndForth] when legal, else a weighted pick. */
    private fun choose(game: Game, random: Random, backAndForth: Double): Move {
        val position = game.position
        val legal = position.legalMoves
        val last = game.moves.getOrNull(game.moves.size - 2)
        if (last != null && random.nextDouble() < backAndForth) {
            val back = Move(last.to, last.from)
            if (back in legal) return back
        }
        val weights = legal.map { weight(position, it) }
        var pick = random.nextInt(weights.sum())
        for ((i, w) in weights.withIndex()) {
            pick -= w
            if (pick < 0) return legal[i]
        }
        error("no Move picked")
    }

    private fun weight(position: Position, move: Move): Int {
        val piece = position.pieceAt(move.from)!!.type
        val castling = piece == PieceType.KING && abs(move.to.file - move.from.file) == 2
        val enPassant = piece == PieceType.PAWN && move.to == position.enPassant && move.to.file != move.from.file
        return when {
            castling || enPassant -> 8
            move.promotion != null -> 4
            position.play(move).inCheck -> 3
            position.pieceAt(move.to) != null -> 2
            else -> 1
        }
    }

    private fun wire(result: Result?): JsonObject? = when (result) {
        null -> null
        is Result.Win -> buildJsonObject {
            put("result", if (result.winner == Side.WHITE) "1-0" else "0-1")
            put("reason", result.by.name.lowercase())
        }
        is Result.Draw -> buildJsonObject {
            put("result", "1/2-1/2")
            put("reason", DRAW_REASONS.getValue(result.by))
        }
    }

    private fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.content

    companion object {
        const val MAX_MOVES = 400

        val DRAW_REASONS = mapOf(
            DrawReason.STALEMATE to "stalemate",
            DrawReason.AGREEMENT to "agreement",
            DrawReason.REPETITION to "repetition",
            DrawReason.FIFTY_MOVE_RULE to "fiftyMoveRule",
            DrawReason.INSUFFICIENT_MATERIAL to "insufficientMaterial",
        )
    }
}
