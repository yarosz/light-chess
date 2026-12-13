package com.yarosz.chess.correspondence

import com.yarosz.chess.relay.Major
import com.yarosz.chess.rules.sha256Hex

/**
 * Log codes (CONTEXT.md, decision log PV39, protocol/protocol.md "Log code"): three words that find a
 * finished Game's Log Entry in the Public Log. A presentation of the entry's `game`, the SHA-256 of
 * the gameId, and never sent: the first 40 bits of `game`, modulo 1296^3, written in base 1296 as
 * three indices into the EFF short word list 1. It is a label, not a secret.
 *
 * [words] is the list as the Tool ships it ([ASSET]); [parse] refuses any list but the pinned one, so
 * a code on this phone is always the code the public page computes.
 */
class LogCodes private constructor(private val words: List<String>) {

    /** The Log code of the Game [gameId]: "ebay paper spout". */
    fun of(gameId: String): String = forGame(game(gameId))

    /** The Log code of a Log Entry's [game] (64 lowercase hex characters). */
    fun forGame(game: String): String = indices(game).joinToString(" ") { words[it] }

    /**
     * [game]'s Log code, or null when it has none: only a finished v2 Game with at least one Move
     * enters the Public Log (PV5: v1 Games never do; PV6: a Game that ends before White's first Move
     * doesn't).
     */
    fun of(game: CorrespondenceGame): String? {
        if (game.major == Major.V1 || game.stage != Stage.OVER) return null
        val played = game.log?.game ?: return null
        if (played.ply < 1) return null
        return of(game.gameId)
    }

    /** A Game in History's Log code (PV97), by the same rule: v2 or later, with at least one Move. */
    fun of(record: HistoryRecord): String? {
        if (Major.of(record.v) == Major.V1) return null
        if (record.events.split(' ').none { it.isNotEmpty() && ':' !in it }) return null
        return of(record.id)
    }

    companion object {
        /** The word list, byte for byte as EFF publishes it (eff.org/dice, 2016). */
        const val ASSET = "logcode/eff_short_wordlist_1.txt"

        /** The word list's SHA-256: the list never changes once a phone ships (PV39). */
        const val SHA256 = "8f5ca830b8bffb6fe39c9736c024a00a6a6411adb3f83a9be8bfeeb6e067ae69"

        /** Words in the list: 6^4, one per roll of four dice. */
        const val SIZE = 1296

        private const val CUBE = SIZE.toLong() * SIZE * SIZE

        /** A Log Entry's `game` for [gameId]: `sha256hex` of its UTF-8 bytes. */
        fun game(gameId: String): String = sha256Hex(gameId)

        /** The first 10 hex characters of [game] as an unsigned 40-bit integer. */
        fun n40(game: String): Long {
            require(game.length >= 10 && game.substring(0, 10).all { it in '0'..'9' || it in 'a'..'f' }) { "not a lowercase hex game: $game" }
            return game.substring(0, 10).toLong(16)
        }

        /** [n40] modulo 1296^3. */
        fun n(game: String): Long = n40(game) % CUBE

        /** [n] in base 1296, most significant first: the three words' 0-based indices. */
        fun indices(game: String): List<Int> {
            val n = n(game)
            return listOf((n / (SIZE.toLong() * SIZE)).toInt(), ((n / SIZE) % SIZE).toInt(), (n % SIZE).toInt())
        }

        /**
         * The codes of the word list [bytes] (`dddd<TAB>word` lines, LF, a final LF), or null when the
         * bytes are not the pinned list ([SHA256]).
         */
        fun parse(bytes: ByteArray): LogCodes? {
            if (sha256Hex(bytes) != SHA256) return null
            val lines = bytes.decodeToString().removeSuffix("\n").split('\n')
            if (lines.size != SIZE) return null
            return LogCodes(lines.map { it.substringAfter('\t') })
        }

        @Volatile private var shared: LogCodes? = null

        /** The process's codes, read from the Tool's assets once; null when the list doesn't read or doesn't match. */
        fun shared(readAsset: (String) -> ByteArray): LogCodes? =
            shared ?: runCatching { parse(readAsset(ASSET)) }.getOrNull()?.also { shared = it }
    }
}
