package com.yarosz.chess.correspondence

import com.yarosz.chess.SaveFile
import com.yarosz.chess.relay.WireSide
import com.yarosz.chess.rules.DrawAcceptance
import com.yarosz.chess.rules.DrawOffer
import com.yarosz.chess.rules.DrawRefusal
import com.yarosz.chess.rules.Game
import com.yarosz.chess.rules.GameEvent
import com.yarosz.chess.rules.LostOnTime
import com.yarosz.chess.rules.Move
import com.yarosz.chess.rules.Resignation
import com.yarosz.chess.rules.Result
import com.yarosz.chess.rules.Side
import com.yarosz.chess.rules.TimeoutClaim
import java.io.File
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * A finished online Game that can no longer change, as History keeps it (PV97): no secrets, no wire
 * log, just what its row shows and the Game's events to replay when it is opened. About 650 bytes
 * for a Game of 90 plies, against about 30 KB as a [CorrespondenceGame].
 *
 * [events] is the Game's [GameEvent]s, space-separated: a Move as UCI, anything else as
 * `<kind>:<side>` (resign, offer, accept, refuse, claim, time). [winner] is null for a draw.
 */
@Serializable
data class HistoryRecord(
    /** Which History this is (PV97): `online` here; Games against the computer and in person share the shape. */
    val kind: String = ONLINE,
    val id: String,
    val v: String,
    @Serializable(with = WireSide::class) val side: Side,
    val label: String,
    val origin: Origin = Origin.UNKNOWN,
    val chain: String? = null,
    val startedAt: Long,
    /** When the Game ended, in the Relay's time: History's sort key. */
    val endedAt: Long,
    @Serializable(with = WireSide::class) val winner: Side? = null,
    val events: String,
) {
    /** The Game, replayed from [events]; only opening the Game needs it. */
    fun game(): Game = events.split(' ').filter { it.isNotEmpty() }.fold(Game.of()) { game, token -> game + event(game, token) }

    companion object {
        const val ONLINE = "online"

        /** [game] as History keeps it, or null if it isn't a finished Game whose log replays. */
        fun of(game: CorrespondenceGame): HistoryRecord? {
            val log = game.log?.takeIf { it.closed } ?: return null
            val result = log.game.result ?: return null
            return HistoryRecord(
                id = game.gameId,
                v = game.v,
                side = game.seat.side,
                label = game.label,
                origin = game.origin,
                chain = game.chain,
                startedAt = checkNotNull(game.startedAt),
                endedAt = game.closedAt ?: game.serverTime,
                winner = (result as? Result.Win)?.winner,
                events = log.game.events.joinToString(" ", transform = ::token),
            )
        }

        private fun token(event: GameEvent): String = when (event) {
            is Move -> event.uci
            is Resignation -> "resign:${side(event.side)}"
            is DrawOffer -> "offer:${side(event.side)}"
            is DrawAcceptance -> "accept:${side(event.side)}"
            is DrawRefusal -> "refuse:${side(event.side)}"
            is TimeoutClaim -> "claim:${side(event.side)}"
            is LostOnTime -> "time:${side(event.side)}"
            else -> error("no History token for $event")
        }

        private fun event(game: Game, token: String): GameEvent {
            val kind = token.substringBefore(':', "")
            if (kind.isEmpty()) return checkNotNull(game.position.moveFromUci(token)) { "not a Move here: $token" }
            val side = if (token.substringAfter(':') == "white") Side.WHITE else Side.BLACK
            return when (kind) {
                "resign" -> Resignation(side)
                "offer" -> DrawOffer(side)
                "accept" -> DrawAcceptance(side)
                "refuse" -> DrawRefusal(side)
                "claim" -> TimeoutClaim(side)
                "time" -> LostOnTime(side)
                else -> error("unknown History token $token")
            }
        }

        private fun side(side: Side) = if (side == Side.WHITE) "white" else "black"
    }
}

/** `history.json` (PV97): the finished online Games moved out of `correspondence.json`, newest first. */
@Serializable
data class HistoryData(
    val schemaVersion: Int = SCHEMA_VERSION,
    val games: List<HistoryRecord> = emptyList(),
) {
    val ids: Set<String> by lazy { games.mapTo(HashSet()) { it.id } }

    /** [records] added (one with an id already here is skipped), newest first, at most [CAP]. */
    fun with(records: List<HistoryRecord>): HistoryData {
        val added = records.filter { it.id !in ids }
        if (added.isEmpty()) return this
        return copy(games = (games + added).sortedByDescending { it.endedAt }.take(CAP))
    }

    fun encode(): String = json.encodeToString(serializer(), this)

    companion object {
        const val SCHEMA_VERSION = 1

        /** The cap of 50 (W5) holds here too until the gate in PV96's follow-up passes. */
        const val CAP = CorrespondenceData.OVER_CAP

        private val json = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
            encodeDefaults = true
        }

        fun decode(text: String): HistoryData? = runCatching { json.decodeFromString(serializer(), text) }.getOrNull()
    }
}

/** [HistoryData] through [SaveFile], beside `correspondence.json`. */
class HistoryStore(dir: File) {
    private val file = SaveFile(dir.also { it.mkdirs() }, FILE, HistoryData::encode, HistoryData::decode)

    /**
     * The file's History, empty when there is none, or null when one is there but doesn't read: it is
     * then kept as it is, never written over, and Games stay where they are until it reads (PV97).
     */
    fun load(): HistoryData? = file.load() ?: HistoryData().takeUnless { file.exists() }

    fun save(data: HistoryData) = file.save(data)

    companion object {
        const val FILE = "history.json"
    }
}
