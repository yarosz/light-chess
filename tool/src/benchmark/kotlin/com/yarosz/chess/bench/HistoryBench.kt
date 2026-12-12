package com.yarosz.chess.bench

import com.yarosz.chess.FinishedGames
import com.yarosz.chess.correspondence.Correspondence
import com.yarosz.chess.correspondence.CorrespondenceData
import com.yarosz.chess.correspondence.CorrespondenceGame
import com.yarosz.chess.correspondence.CorrespondenceStore
import com.yarosz.chess.correspondence.GameLog
import com.yarosz.chess.correspondence.Seat
import com.yarosz.chess.correspondence.Stage
import com.yarosz.chess.correspondence.Verdict
import com.yarosz.chess.games.GameData
import com.yarosz.chess.games.GameRecord
import com.yarosz.chess.games.GameStore
import com.yarosz.chess.relay.EntryKind
import com.yarosz.chess.relay.LogEntry
import com.yarosz.chess.relay.Major
import com.yarosz.chess.relay.RelayClient
import com.yarosz.chess.relay.RelayTransport
import com.yarosz.chess.rules.Game
import com.yarosz.chess.rules.Resignation
import com.yarosz.chess.rules.Side
import java.io.File
import java.io.IOException
import kotlin.random.Random

/**
 * What an uncapped History costs (PV96: "History keeps ALL Games"): for [SIZES] finished Games, online
 * (`correspondence.json`) and against the computer (`games.json`), the file's size and the median and
 * P90 of saving it, loading it, building History from it, and a full `syncAll` (the hourly job).
 *
 * The Games are real-shaped: random legal Games of 60 to 120 plies, ended by a Move or a resignation,
 * each online one logged through [GameLog] as the Relay would serve it. One "history ..." line per
 * measure goes to [log]; the last line is "done".
 *
 * The cap of 50 still holds in the app; the files here are written whole, as an uncapped History would
 * be, and "keptAfterSync" says whether a sync's save pruned them.
 *
 * `syncAll` runs against a Relay that never answers (counted): every Game is past its rematch window,
 * so a sync that reads nothing is the expected result, and `calls` says if it read anything.
 * "cold" is a fresh process: the file loaded, then the first use, which replays every log.
 */
object HistoryBench {
    val SIZES = listOf(500, 2000, 3650)
    private const val DAY_MS = 24 * 3_600_000L
    private const val NOW = 1_800_000_000_000L

    fun run(dir: File, repeats: Int, log: (String) -> Unit, sizes: List<Int> = SIZES) {
        val random = Random(96)
        val online = List(sizes.max()) { onlineGame(random, it) }
        val computer = List(sizes.max()) { computerGame(random, it) }
        log("history games plies=${online.sumOf { it.entries.size } / online.size} pgnBytes=${computer.sumOf { it.pgn.length } / computer.size}")
        val one = CorrespondenceData(games = listOf(online.first())).encode()
        log("history online sample bytes=${one.length} entries=${online.first().entries.size} entry=${one.substringAfter("\"entries\":[").substringBefore("},{")}}")
        for (n in sizes) {
            onlineAt(File(dir, "online-$n").apply { deleteRecursively(); mkdirs() }, online.take(n), repeats, log)
            computerAt(File(dir, "computer-$n").apply { deleteRecursively(); mkdirs() }, computer.take(n), repeats, log)
        }
        log("done")
    }

    private fun onlineAt(dir: File, games: List<CorrespondenceGame>, repeats: Int, log: (String) -> Unit) {
        val n = games.size
        // Built whole, past the cap of 50 that `with` keeps until History is compacted (PV96).
        val data = CorrespondenceData(games = games)
        check(data.games.size == n)
        val store = CorrespondenceStore(dir)
        val file = File(dir, "correspondence.json")
        log("history online n=$n bytes=${(store.save(data)).let { file.length() }}")
        // One Move's save: the whole file is written again, as after every entry.
        measure("online n=$n save", repeats, log) { store.save(data) }
        measure("online n=$n load", repeats, log) { checkNotNull(store.load()) }
        measure("online n=$n history-cold", repeats, log) {
            val loaded = checkNotNull(store.load())
            check(FinishedGames.merge(emptyList(), loaded.games).size == n)
        }
        val calls = intArrayOf(0)
        val relay = RelayClient(RelayTransport { calls[0]++; throw IOException("offline") })
        measure("online n=$n sync-cold", repeats, log) {
            val c = Correspondence(relay, CorrespondenceStore(dir)) { NOW }
            kotlinx.coroutines.runBlocking { c.syncAll() }
        }
        val warm = Correspondence(relay, CorrespondenceStore(dir)) { NOW }
        kotlinx.coroutines.runBlocking { warm.syncAll() }
        calls[0] = 0
        measure("online n=$n sync-warm", repeats, log) { kotlinx.coroutines.runBlocking { warm.syncAll() } }
        log("history online n=$n syncCalls=${calls[0]} keptAfterSync=${checkNotNull(store.load()).games.size}")
    }

    private fun computerAt(dir: File, games: List<com.yarosz.chess.games.SavedGame>, repeats: Int, log: (String) -> Unit) {
        val n = games.size
        val data = GameData(finished = games)
        val store = GameStore(dir)
        store.save(data)
        log("history computer n=$n bytes=${File(dir, "games.json").length()}")
        measure("computer n=$n save", repeats, log) { store.save(data) }
        measure("computer n=$n load", repeats, log) { checkNotNull(store.load()) }
        measure("computer n=$n history-cold", repeats, log) { check(checkNotNull(store.load()).history().size == n) }
    }

    /** Two warm-up runs, then [repeats] timed ones: "history <name> p50=<ms> p90=<ms>". */
    private fun measure(name: String, repeats: Int, log: (String) -> Unit, block: () -> Unit) {
        repeat(2) { block() }
        val ms = List(repeats) {
            val start = System.nanoTime()
            block()
            (System.nanoTime() - start) / 1e6
        }.sorted()
        fun at(q: Double) = ms[((ms.size - 1) * q).toInt()]
        log("history $name p50=${"%.1f".format(at(0.5))} p90=${"%.1f".format(at(0.9))} runs=${ms.size}")
    }

    private fun randomGame(random: Random): Game {
        val target = 60 + random.nextInt(61)
        var game = Game.of()
        while (!game.isOver && game.ply < target) {
            val moves = game.position.legalMoves
            game = game + moves[random.nextInt(moves.size)]
        }
        return game
    }

    private fun hex(random: Random) = (1..32).joinToString("") { "%02x".format(random.nextInt(256)) }

    private fun onlineGame(random: Random, index: Int): CorrespondenceGame {
        val id = hex(random)
        val side = if (random.nextBoolean()) Side.WHITE else Side.BLACK
        // Newest first, one every few hours, each closed more than 48 h before NOW.
        val startedAt = NOW - 40 * DAY_MS - index * DAY_MS / 5
        val moves = randomGame(random).moves
        var gameLog = GameLog.start(id, startedAt, 3, Major.V2)
        var time = startedAt
        fun add(kind: EntryKind, mover: Side, move: com.yarosz.chess.rules.Move? = null) {
            time += random.nextLong(DAY_MS / 4)
            val append = checkNotNull(gameLog.draft(mover, kind, move, serverNow = time)) { "$kind ${move?.uci}" }
            val entry = LogEntry(append.v, id, append.seq, append.ply, mover, append.kind, append.uci, append.end, append.hash, append.rematch, time, append.result)
            gameLog = (gameLog.check(entry) as Verdict.Accepted).log
        }
        moves.forEachIndexed { ply, move -> add(EntryKind.MOVE, if (ply % 2 == 0) Side.WHITE else Side.BLACK, move) }
        if (!gameLog.closed) add(EntryKind.RESIGN, gameLog.game.position.sideToMove)
        return CorrespondenceGame(
            gameId = id,
            seat = Seat(side, hex(random)),
            v = Major.V2.version,
            daysPerMove = 3,
            label = id.take(4).uppercase(),
            startedAt = startedAt,
            entries = gameLog.entries,
            serverTime = time,
            closedAt = time,
        ).also { check(it.stage == Stage.OVER) }
    }

    private fun computerGame(random: Random, index: Int) = com.yarosz.chess.games.SavedGame(
        com.yarosz.chess.games.Pgn.write(
            GameRecord(randomGame(random).let { if (it.isOver) it else it + Resignation(it.position.sideToMove) }, if (random.nextBoolean()) Side.WHITE else Side.BLACK, level = 1 + index % 8, date = "2026.01.01"),
        ),
    )
}
