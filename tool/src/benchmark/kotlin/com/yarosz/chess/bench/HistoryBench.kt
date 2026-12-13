package com.yarosz.chess.bench

import com.yarosz.chess.FinishedGames
import com.yarosz.chess.correspondence.Correspondence
import com.yarosz.chess.correspondence.CorrespondenceData
import com.yarosz.chess.correspondence.CorrespondenceGame
import com.yarosz.chess.correspondence.CorrespondenceStore
import com.yarosz.chess.correspondence.GameLog
import com.yarosz.chess.correspondence.HistoryData
import com.yarosz.chess.correspondence.HistoryRecord
import com.yarosz.chess.correspondence.HistoryStore
import com.yarosz.chess.correspondence.Seat
import com.yarosz.chess.correspondence.Stage
import com.yarosz.chess.correspondence.Verdict
import com.yarosz.chess.games.GameData
import com.yarosz.chess.games.GameRecord
import com.yarosz.chess.games.GameStore
import com.yarosz.chess.games.InPersonGame
import com.yarosz.chess.games.Pgn
import com.yarosz.chess.games.PgnHistoryData
import com.yarosz.chess.games.PgnHistoryStore
import com.yarosz.chess.games.PgnRecord
import com.yarosz.chess.games.SavedGame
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
 * What an uncapped History costs (PV96: "History keeps ALL Games"; PV97: History in its own files).
 * For [SIZES] finished Games of each source (online, against the computer, in person), the History
 * files' sizes and the median and P90 of: saving a History file at a Game's finish, a Move's save of
 * each source's per-Move file, opening History cold (three files loaded, rows built), opening one
 * Game, and the hourly `syncAll`, cold and warm.
 *
 * The Games are real-shaped: random legal Games of 60 to 120 plies, ended by a Move or a
 * resignation, each online one logged through [GameLog] as the Relay serves it, then kept as
 * History keeps it ([HistoryRecord], [PgnRecord]). The files are written whole, past the caps of 50
 * the app still applies until this gate passes. One "history ..." line per measure goes to [log];
 * the last line is "done".
 *
 * `correspondence.json` holds what it holds between Games: [LIVE] Games finished within their
 * rematch window. `syncAll` runs against a Relay that never answers (its `calls` are counted), so its
 * time is the phone's own work. "cold" is a fresh process: the files loaded, then the first use.
 */
object HistoryBench {
    val SIZES = listOf(500, 2000, 3650)
    private const val LIVE = 3
    private const val DAY_MS = 24 * 3_600_000L
    private const val NOW = 1_800_000_000_000L

    fun run(dir: File, repeats: Int, log: (String) -> Unit, sizes: List<Int> = SIZES) {
        val random = Random(96)
        val n = sizes.max()
        val online = List(n) { checkNotNull(HistoryRecord.of(onlineGame(random, it))) }
        val live = List(LIVE) { onlineGame(random, -1 - it) }
        val computer = List(n) { checkNotNull(PgnRecord.of(computerGame(random, it))) }
        val inPerson = List(n) { checkNotNull(PgnRecord.of(inPersonGame(random), kind = PgnRecord.IN_PERSON)) }
        log("history games onlineRecordBytes=${HistoryData(games = online).encode().length / n} pgnRecordBytes=${PgnHistoryData(games = computer).encode().length / n}")
        for (size in sizes) at(File(dir, "n-$size").apply { deleteRecursively(); mkdirs() }, online.take(size), live, computer.take(size), inPerson.take(size), repeats, log)
        log("done")
    }

    /**
     * The Tool's own History files, written over with [n] Games of each source, for timing the Games page
     * (PV97; `scripts/bench.sh -s games-page`): `history.json` with [n] online Games,
     * `history-computer.json` with [n] against the computer and `history-in-person.json` with [n] in
     * person. Only on an emulator whose data is backed up.
     */
    fun seed(filesDir: File, n: Int, log: (String) -> Unit) {
        val random = Random(97)
        val online = HistoryData(games = List(n) { checkNotNull(HistoryRecord.of(onlineGame(random, it))) })
        val computer = PgnHistoryData(games = List(n) { checkNotNull(PgnRecord.of(computerGame(random, it))) })
        val inPerson = PgnHistoryData(games = List(n) { checkNotNull(PgnRecord.of(inPersonGame(random), PgnRecord.IN_PERSON)) })
        HistoryStore(CorrespondenceStore.noBackupDir(filesDir)).save(online)
        PgnHistoryStore(filesDir).save(computer)
        PgnHistoryStore(filesDir, PgnHistoryStore.IN_PERSON_FILE).save(inPerson)
        log("history seeded online=$n computer=$n inPerson=$n")
        log("done")
    }

    private fun at(dir: File, online: List<HistoryRecord>, live: List<CorrespondenceGame>, computer: List<PgnRecord>, inPerson: List<PgnRecord>, repeats: Int, log: (String) -> Unit) {
        val n = online.size
        val onlineData = HistoryData(games = online)
        val computerData = PgnHistoryData(games = computer)
        val inPersonData = PgnHistoryData(games = inPerson)
        val historyStore = HistoryStore(dir)
        val computerStore = PgnHistoryStore(dir)
        val inPersonStore = PgnHistoryStore(dir, PgnHistoryStore.IN_PERSON_FILE)
        val liveStore = CorrespondenceStore(dir)
        val liveData = CorrespondenceData(games = live)
        val games = GameStore(dir)
        val inProgress = GameRecord(Game.of() + checkNotNull(Game.of().position.moveFromUci("e2e4")))
        val gameData = GameData(current = SavedGame(Pgn.write(inProgress), inProgress.game.position.fen), finished = listOf(computerGame(Random(2), 0)))
        historyStore.save(onlineData); computerStore.save(computerData); inPersonStore.save(inPersonData); liveStore.save(liveData); games.save(gameData)
        log("history n=$n bytes online=${File(dir, HistoryStore.FILE).length()} computer=${File(dir, PgnHistoryStore.COMPUTER_FILE).length()} inPerson=${File(dir, PgnHistoryStore.IN_PERSON_FILE).length()} correspondence=${File(dir, CorrespondenceStore.FILE).length()} games=${File(dir, GameStore.FILE).length()}")
        measure("n=$n online finish-save", repeats, log) { historyStore.save(onlineData) }
        measure("n=$n computer finish-save", repeats, log) { computerStore.save(computerData) }
        measure("n=$n inPerson finish-save", repeats, log) { inPersonStore.save(inPersonData) }
        measure("n=$n online move-save", repeats, log) { liveStore.save(liveData) }
        measure("n=$n computer move-save", repeats, log) { games.save(gameData) }
        measure("n=$n history-open-cold", repeats, log) {
            val moved = checkNotNull(historyStore.load()).games
            val rows = FinishedGames.merge(checkNotNull(computerStore.load()).games, checkNotNull(liveStore.load()).games, inPerson = checkNotNull(inPersonStore.load()).games, moved = moved)
            check(rows.size == 3 * n + live.size)
            rows.forEach { it.text.length }
        }
        measure("n=$n open-one online", repeats, log) { online[n / 2].game() }
        measure("n=$n open-one computer", repeats, log) { computer[n / 2].record() }
        val calls = intArrayOf(0)
        val relay = RelayClient(RelayTransport { calls[0]++; throw IOException("offline") })
        measure("n=$n sync-cold", repeats, log) {
            val c = Correspondence(relay, CorrespondenceStore(dir), history = HistoryStore(dir)) { NOW }
            kotlinx.coroutines.runBlocking { c.syncAll() }
        }
        val warm = Correspondence(relay, CorrespondenceStore(dir), history = HistoryStore(dir)) { NOW }
        kotlinx.coroutines.runBlocking { warm.syncAll() }
        calls[0] = 0
        measure("n=$n sync-warm", repeats, log) { kotlinx.coroutines.runBlocking { warm.syncAll() } }
        log("history n=$n syncCallsPerRun=${calls[0] / maxOf(1, repeats + 2)} live=${checkNotNull(liveStore.load()).games.size} moved=${checkNotNull(historyStore.load()).games.size}")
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
        // A negative index is a Game that ended within the last day, inside its rematch window.
        val startedAt = if (index < 0) NOW - DAY_MS else NOW - 40 * DAY_MS - index * DAY_MS / 5
        val moves = randomGame(random).moves
        var gameLog = GameLog.start(id, startedAt, 3, Major.V2)
        var time = startedAt
        fun add(kind: EntryKind, mover: Side, move: com.yarosz.chess.rules.Move? = null) {
            time += if (index < 0) 60_000L else random.nextLong(DAY_MS / 4)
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

    private fun computerGame(random: Random, index: Int) = SavedGame(
        Pgn.write(
            GameRecord(randomGame(random).let { if (it.isOver) it else it + Resignation(it.position.sideToMove) }, if (random.nextBoolean()) Side.WHITE else Side.BLACK, level = 1 + index % 8, date = "2026.01.01"),
        ),
    )

    private fun inPersonGame(random: Random) = SavedGame(
        Pgn.write(InPersonGame(randomGame(random).let { if (it.isOver) it else it + Resignation(it.position.sideToMove) }, date = "2026.01.01")),
    )
}
