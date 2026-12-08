package com.yarosz.chess.rules

import java.io.File

/**
 * The generator of chessfax/protocol's rules conformance vectors (vectors/perft.json, moves.json,
 * results.json, games.json, refusals.json and manifest.json; their format is chessfax/protocol's
 * vectors/README.md). The inputs (FENs, Move lists, Game Events) are chosen here; every expected value
 * comes from this module's rules, the reference. Run scripts/conformance-vectors.sh to write them into
 * a protocol checkout.
 *
 * Every claim a case's name makes is asserted here, and generation fails when the rules disagree: a
 * case named "double check" has two checkers, a case named "a promotion that mates" has a `#`.
 */
object ConformanceVectors {

    /** The format of the vector files, as manifest.json states it. Raised when a runner must change. */
    const val FORMAT = 2

    private class PerftInput(val name: String, val fen: String, val depth: Int)

    /**
     * A Position for moves.json, with what its name claims: Moves that are and are not legal, SAN
     * that appears, the number of pieces giving check, squares the side not to move attacks, and
     * whether only the king may move.
     */
    private class MovesInput(
        val name: String,
        val fen: String,
        val with: List<String> = emptyList(),
        val without: List<String> = emptyList(),
        val sans: List<String> = emptyList(),
        val checkers: Int? = null,
        val attacked: List<String> = emptyList(),
        val notAttacked: List<String> = emptyList(),
        val kingOnly: Boolean = false,
    )

    private class ResultInput(val name: String, val fen: String, val expect: String?, val onTime: String? = null)

    /** A whole Game: its Game Events as text (see [event]), the Result it must end with, and any other claim its name makes. */
    private class GameInput(
        val name: String,
        val events: String,
        val start: String? = null,
        val expect: String?,
        val claim: (Game) -> Unit = {},
    )

    /** A Game Event that the rules must refuse after the Game [events]. */
    private class RefusedInput(val name: String, val events: String, val refused: String, val start: String? = null)

    /** A Result stated for the Game [events] that is false: the rules give another. */
    private class ClaimInput(val name: String, val events: String, val claimed: String?, val start: String? = null)

    private class FenInput(val name: String, val fen: String)

    private val perftInputs = listOf(
        PerftInput("the start Position", Position.START_FEN, 5),
        PerftInput("Kiwipete: castling, en passant and promotion together", "r3k2r/p1ppqpb1/bn2pnp1/3PN3/1p2P3/2N2Q1p/PPPBBPPP/R3K2R w KQkq - 0 1", 4),
        PerftInput("chessprogramming.org position 3: en passant and checks on an open board", "8/2p5/3p4/KP5r/1R3p1k/8/4P1P1/8 w - - 0 1", 5),
        PerftInput("chessprogramming.org position 4: promotions and castling under attack", "r3k2r/Pppp1ppp/1b3nbN/nP6/BBP1P3/q4N2/Pp1P2PP/R2Q1RK1 w kq - 0 1", 4),
        PerftInput("chessprogramming.org position 4, colours swapped", "r2q1rk1/pP1p2pp/Q4n2/bbp1p3/Np6/1B3NBn/pPPP1PPP/R3K2R b KQ - 0 1", 4),
        PerftInput("chessprogramming.org position 5", "rnbq1k1r/pp1Pbppp/2p5/8/2B5/8/PPP1NnPP/RNBQK2R w KQ - 1 8", 4),
        PerftInput("chessprogramming.org position 6", "r4rk1/1pp1qppp/p1np1n2/2b1p1B1/2B1P1b1/P1NP1N2/1PP1QPPP/R4RK1 w - - 0 10", 4),
        PerftInput("an en passant capture that would leave the king in check along the rank", "3k4/3p4/8/K1P4r/8/8/8/8 b - - 0 1", 6),
        PerftInput("an en passant capture that would leave the king in check along a diagonal", "8/8/1k6/2b5/2pP4/8/5K2/8 b - d3 0 1", 6),
        PerftInput("castling kingside only", "5k2/8/8/8/8/8/8/4K2R w K - 0 1", 6),
        PerftInput("castling queenside only", "3k4/8/8/8/8/8/8/R3K3 w Q - 0 1", 6),
        PerftInput("castling with sliders on both sides", "r3k2r/1b4bq/8/8/8/8/7B/R3K2R w KQkq - 0 1", 4),
        PerftInput("castling rights lost by captures on the rooks' squares", "r3k2r/8/3Q4/8/8/5q2/8/R3K2R b KQkq - 0 1", 4),
        PerftInput("a promotion that gives check", "2K2r2/4P3/8/8/8/8/8/3k4 w - - 0 1", 6),
        PerftInput("underpromotion to stop a mate", "4k3/1P6/8/8/8/8/K7/8 w - - 0 1", 6),
        PerftInput("a pawn about to promote beside its king", "8/P1k5/K7/8/8/8/8/8 w - - 0 1", 6),
        PerftInput("stalemate traps", "K1k5/8/P7/8/8/8/8/8 w - - 0 1", 6),
        PerftInput("a king and pawn against a king", "8/k1P5/8/1K6/8/8/8/8 w - - 0 1", 7),
        PerftInput("a knight and queen against a king", "8/8/2k5/5q2/5n2/8/5K2/8 b - - 0 1", 4),
    )

    private val castlingInputs = listOf(
        MovesInput("castling on both wings for both sides, nothing attacked: White to move", "r3k2r/8/8/8/8/8/8/R3K2R w KQkq - 0 1", with = listOf("e1g1", "e1c1"), sans = listOf("O-O", "O-O-O"), notAttacked = listOf("e1", "f1", "g1", "d1", "c1", "b1")),
        MovesInput("castling on both wings for both sides, nothing attacked: Black to move", "r3k2r/8/8/8/8/8/8/R3K2R b KQkq - 0 1", with = listOf("e8g8", "e8c8"), sans = listOf("O-O", "O-O-O"), notAttacked = listOf("e8", "f8", "g8", "d8", "c8", "b8")),
        MovesInput("castling: White's king may not pass through f1", "4k3/8/8/8/8/8/5r2/R3K2R w KQ - 0 1", without = listOf("e1g1"), with = listOf("e1c1"), attacked = listOf("f1"), notAttacked = listOf("e1", "g1")),
        MovesInput("castling: White's king may not land on g1", "4k3/8/8/8/8/8/6r1/R3K2R w KQ - 0 1", without = listOf("e1g1"), with = listOf("e1c1"), attacked = listOf("g1"), notAttacked = listOf("e1", "f1")),
        MovesInput("castling: White's king may not pass through d1", "4k3/8/8/8/8/8/3r4/R3K2R w KQ - 0 1", without = listOf("e1c1"), with = listOf("e1g1"), attacked = listOf("d1"), notAttacked = listOf("e1", "c1")),
        MovesInput("castling: White's king may not land on c1", "4k3/8/8/8/8/8/2r5/R3K2R w KQ - 0 1", without = listOf("e1c1"), with = listOf("e1g1"), attacked = listOf("c1"), notAttacked = listOf("e1", "d1")),
        MovesInput("castling: b1 is attacked, White's queenside castling is still legal", "4k3/8/8/8/8/8/1r6/R3K2R w KQ - 0 1", with = listOf("e1c1", "e1g1"), attacked = listOf("b1"), notAttacked = listOf("c1", "d1", "e1")),
        MovesInput("castling: White may not castle out of check", "4k3/8/8/8/8/8/4r3/R3K2R w KQ - 0 1", without = listOf("e1g1", "e1c1"), checkers = 1),
        MovesInput("castling: both White rooks attacked, both castlings legal", "4k3/8/8/8/8/8/r6r/R3K2R w KQ - 0 1", with = listOf("e1g1", "e1c1"), attacked = listOf("a1", "h1"), notAttacked = listOf("c1", "d1", "e1", "f1", "g1")),
        MovesInput("castling: Black's king may not pass through f8", "r3k2r/5R2/8/8/8/8/8/4K3 b kq - 0 1", without = listOf("e8g8"), with = listOf("e8c8"), attacked = listOf("f8"), notAttacked = listOf("e8", "g8")),
        MovesInput("castling: Black's king may not land on g8", "r3k2r/6R1/8/8/8/8/8/4K3 b kq - 0 1", without = listOf("e8g8"), with = listOf("e8c8"), attacked = listOf("g8"), notAttacked = listOf("e8", "f8")),
        MovesInput("castling: Black's king may not pass through d8", "r3k2r/3R4/8/8/8/8/8/4K3 b kq - 0 1", without = listOf("e8c8"), with = listOf("e8g8"), attacked = listOf("d8"), notAttacked = listOf("e8", "c8")),
        MovesInput("castling: Black's king may not land on c8", "r3k2r/2R5/8/8/8/8/8/4K3 b kq - 0 1", without = listOf("e8c8"), with = listOf("e8g8"), attacked = listOf("c8"), notAttacked = listOf("e8", "d8")),
        MovesInput("castling: Black may not castle out of check", "r3k2r/4R3/8/8/8/8/8/4K3 b kq - 0 1", without = listOf("e8g8", "e8c8"), checkers = 1),
        MovesInput("castling: both Black rooks attacked, both castlings legal", "r3k2r/R6R/8/8/8/8/8/4K3 b kq - 0 1", with = listOf("e8g8", "e8c8"), attacked = listOf("a8", "h8"), notAttacked = listOf("c8", "d8", "e8", "f8", "g8")),
        MovesInput("castling: a piece between king and rook", "4k3/8/8/8/8/8/8/RN2K1NR w KQ - 0 1", without = listOf("e1g1", "e1c1")),
    )

    private val sanInputs = listOf(
        MovesInput("SAN: castling that gives check, White", "5k2/8/8/8/8/8/8/4K2R w K - 0 1", sans = listOf("O-O+")),
        MovesInput("SAN: castling that gives check, Black", "4k2r/8/8/8/8/8/8/5K2 b k - 0 1", sans = listOf("O-O+")),
        MovesInput("SAN: castling that gives checkmate", "2rkr3/2p1p3/8/8/8/8/8/R3K3 w Q - 0 1", sans = listOf("O-O-O#")),
        MovesInput("SAN: en passant that gives check", "8/4k3/8/3pP3/8/8/8/4K3 w - d6 0 2", sans = listOf("exd6+")),
        MovesInput("SAN: en passant that uncovers a check by a bishop", "8/6k1/8/3pP3/8/8/8/B3K3 w - d6 0 2", sans = listOf("exd6+", "e6+")),
        MovesInput("SAN: en passant that uncovers a check along the rank", "8/8/8/R2pP2k/8/8/8/4K3 w - d6 0 2", sans = listOf("exd6+")),
        MovesInput("SAN: a promotion that mates", "k7/7P/1K6/8/8/8/8/8 w - - 0 1", sans = listOf("h8=Q#", "h8=R#", "h8=B", "h8=N")),
        MovesInput("SAN: promotions that give check, none mates", "1k6/4P3/8/8/8/8/8/K7 w - - 0 1", sans = listOf("e8=Q+", "e8=R+", "e8=B", "e8=N")),
        MovesInput("SAN: a capture-promotion with check", "1n2k3/P7/8/8/8/8/8/4K3 w - - 0 1", sans = listOf("axb8=Q+", "axb8=R+", "a8=Q", "axb8=N")),
        MovesInput("SAN: an underpromotion to a knight gives check", "8/4P1k1/8/8/8/8/8/K7 w - - 0 1", sans = listOf("e8=N+")),
        MovesInput("SAN: checkmate by a knight", "6rk/6pp/8/6N1/8/8/8/4K3 w - - 0 1", sans = listOf("Nf7#")),
        MovesInput("SAN: checkmate by a bishop", "6bk/7p/8/8/8/4B3/8/4K3 w - - 0 1", sans = listOf("Bd4#")),
        MovesInput("SAN: checkmate by a pawn", "7k/5K1p/6P1/8/8/8/8/8 w - - 0 1", sans = listOf("g7#")),
        MovesInput("SAN: a Move that gives checkmate along the back rank", "6k1/5ppp/8/8/8/8/8/R5K1 w - - 0 1", sans = listOf("Ra8#")),
        MovesInput("SAN: a discovered checkmate", "3rkr2/3p1p2/8/4N3/8/8/8/4R1K1 w - - 0 1", sans = listOf("Nc6#", "Ng6#", "Nxd7+")),
        MovesInput("double check: two pieces give check, only the king may move", "4k3/8/8/8/8/3n4/1Q6/r3K3 w - - 0 1", checkers = 2, kingOnly = true),
        MovesInput("two knights reach one square: the file tells them apart", "4k3/8/8/8/8/8/8/1N2KN2 w - - 0 1", sans = listOf("Nbd2", "Nfd2")),
        MovesInput("two rooks on one file reach one square: the rank tells them apart", "4k3/R7/8/8/8/8/R7/4K3 w - - 0 1", sans = listOf("R2a4", "R7a4")),
        MovesInput("three queens reach one square: only the square tells one apart", "6k1/8/8/8/8/Q7/8/Q1Q1K3 w - - 0 1", sans = listOf("Qa1b2")),
        MovesInput("a pinned knight is no rival", "4k3/8/8/8/8/2N5/8/r1N1K3 w - - 0 1", sans = listOf("Ne4"), checkers = 0),
    )

    private val movesInputs = listOf(
        MovesInput("the start Position", Position.START_FEN),
        MovesInput("Kiwipete", "r3k2r/p1ppqpb1/bn2pnp1/3PN3/1p2P3/2N2Q1p/PPPBBPPP/R3K2R w KQkq - 0 1", with = listOf("e1g1", "e1c1")),
        MovesInput("Kiwipete, Black to move", "r3k2r/p1ppqpb1/bn2pnp1/3PN3/1p2P3/2N2Q1p/PPPBBPPP/R3K2R b KQkq - 0 1", with = listOf("e8g8", "e8c8")),
        MovesInput("chessprogramming.org position 4: White in check, castling rights for Black only", "r3k2r/Pppp1ppp/1b3nbN/nP6/BBP1P3/q4N2/Pp1P2PP/R2Q1RK1 w kq - 0 1", checkers = 1),
        MovesInput("chessprogramming.org position 5: a promotion by capture", "rnbq1k1r/pp1Pbppp/2p5/8/2B5/8/PPP1NnPP/RNBQK2R w KQ - 1 8", sans = listOf("dxc8=Q", "dxc8=N")),
        MovesInput("an en passant capture is legal", "rnbqkbnr/ppp1p1pp/8/3pPp2/8/8/PPPP1PPP/RNBQKBNR w KQkq f6 0 3", with = listOf("e5f6"), sans = listOf("exf6")),
        MovesInput("an en passant capture would expose the king along the rank, so it is not legal", "8/8/8/KPp4r/8/8/8/7k w - c6 0 2", without = listOf("b5c6")),
        MovesInput("an en passant capture is the only answer to a check", "8/8/8/2k5/3Pp3/8/8/4K3 b - d3 0 1", with = listOf("e4d3"), checkers = 1),
        MovesInput("checkmate: no legal Moves", "rnb1kbnr/pppp1ppp/8/4p3/6Pq/5P2/PPPPP2P/RNBQKBNR w KQkq - 1 3", checkers = 1),
        MovesInput("stalemate: no legal Moves", "7k/5Q2/6K1/8/8/8/8/8 b - - 0 1", checkers = 0),
    ) + castlingInputs + sanInputs

    /** Positions from random Games, every 23rd ply, frozen as FENs: broad coverage for the Move lists. */
    private val randomPositions = listOf(
        "r1b1kbnr/2p1qp1p/6p1/pp1pQ3/4n1PP/PPP4R/3PPP1N/RNB1KB2 b Qkq - 2 12",
        "4kq1r/2pbnpbp/4r1Q1/p1Bp2nP/PP3PP1/RP1P3R/4P2N/1N1K1B2 w k - 1 24",
        "4kq1r/1np2p1p/6n1/3p3P/bp1B1PP1/1P1P3R/2K2N1N/R4B2 b k - 0 35",
        "2k1r3/1n3p1p/2p3nP/3p2P1/b2q4/pPBP3R/2K2N1N/5B2 w - - 1 47",
        "3nR2r/3k1p1p/q1p3nP/3p2P1/8/3P4/p4N1N/2K1BB2 b - - 3 58",
        "1R6/r2k3p/6nP/2pp1pP1/3N4/8/2K5/3BB2N w - - 4 70",
        "r2qkb1r/1p2np1p/p7/3PP1p1/1np1KPb1/2N5/P2BP1PP/2RQ1BNR b kq - 6 12",
        "2kq1b1r/4np1p/pr6/1pKPPbp1/Pnp2P2/4P3/4NBPP/1NR1QB1R w - - 4 24",
        "2kq1b1r/2r2p1p/2n1P3/pQ4P1/P1p2K1B/1n1RP3/4N1PP/1N3BR1 b - - 4 35",
        "2k2b1r/6rp/q3Pp2/p3n3/P3PKBB/7P/3p2P1/n1N3R1 w - - 2 47",
        "5b1r/4qr2/2nkPp1p/p7/P3P2B/K2B3P/6P1/NR6 b - - 7 58",
        "5Rr1/4r1b1/4n2p/p1k1Pp2/P6B/K6P/2N3P1/8 w - - 2 70",
        "r1bqkb1r/2ppppp1/pp5p/4P2n/1n3N1P/P4KP1/1PPP1P2/RNBQ3R b k - 4 12",
        "1rb1kb1r/3pp1p1/1pq4p/pN2Pp2/1n1P1B1P/P3K1n1/1PP1Q3/4R3 w k - 2 24",
        "2b2b1r/Nr2pk2/1p1p2pp/p2Pnpq1/5B1P/P3K1n1/1PPQ4/3R4 b - - 7 35",
        "2r5/Nr1kp3/1p1p3p/p2P1pp1/3K1n1P/PPP5/7q/2B2n1R w - - 3 47",
        "r1bq1knr/1p1pp1bp/4npp1/p6N/P4PP1/2Pp3P/1P2P3/RNBQKB1R b Q f3 0 12",
        "1rbqk1nr/1p1p2bp/4p3/p4PpN/P3nP2/N1PPQ1RP/RP6/2B1KB2 w - - 0 24",
        "1rbq1R1r/1p1pk2p/4p3/pN2bP2/PP1P1Pn1/4Q2P/R3K3/4BB2 b - - 6 35",
        "1rbk4/1p6/3NpR2/p2P1Pr1/PP3Pqp/2B4B/2R2K2/8 w - - 0 47",
        "r7/5k2/R3b1r1/p2P1P2/PP3PBp/5K2/3NR3/4B3 b - - 10 58",
        "5k2/8/rR1PP3/P4P2/P6r/7p/3NBK2/4R3 w - - 0 70",
    ).mapIndexed { i, fen -> MovesInput("a Position from a random Game (${i + 1})", fen) }

    private val resultInputs = listOf(
        ResultInput("the start Position: no Result", Position.START_FEN, expect = null, onTime = "0-1 time"),
        ResultInput("checkmate", "rnb1kbnr/pppp1ppp/8/4p3/6Pq/5P2/PPPPP2P/RNBQKBNR w KQkq - 1 3", expect = "0-1 checkmate"),
        ResultInput("checkmate on the back rank", "R5k1/5ppp/8/8/8/8/8/6K1 b - - 1 1", expect = "1-0 checkmate"),
        ResultInput("stalemate", "7k/5Q2/6K1/8/8/8/8/8 b - - 0 1", expect = "1/2-1/2 stalemate"),
        ResultInput("stalemate with a king and bishop against a king: stalemate is checked first", "k7/2K5/1B6/8/8/8/8/8 b - - 0 1", expect = "1/2-1/2 stalemate"),
        ResultInput("king against king", "8/8/4k3/8/8/3K4/8/8 w - - 0 1", expect = "1/2-1/2 insufficientMaterial"),
        ResultInput("king and bishop against king", "8/8/4k3/8/8/3K4/8/5B2 w - - 0 1", expect = "1/2-1/2 insufficientMaterial"),
        ResultInput("king and knight against king", "8/8/4k3/8/8/3K4/8/6n1 w - - 0 1", expect = "1/2-1/2 insufficientMaterial"),
        ResultInput("Black to move: king and bishop against king", "8/8/4k3/8/8/3K4/8/6b1 b - - 0 1", expect = "1/2-1/2 insufficientMaterial"),
        ResultInput("Black to move: king and two bishops on dark squares against king", "8/8/4k3/8/8/3K4/8/2b1b3 b - - 0 1", expect = "1/2-1/2 insufficientMaterial"),
        ResultInput("king and two knights against king: not insufficient material", "8/8/4k3/8/8/3K4/8/5NN1 w - - 0 1", expect = null, onTime = "1/2-1/2 insufficientMaterial"),
        ResultInput("king and knight against king and knight: not insufficient material", "8/8/1n2k3/8/8/3K4/8/6N1 w - - 0 1", expect = null, onTime = "0-1 time"),
        ResultInput("bishops of both sides on light squares", "8/8/4k3/8/4b3/1K6/8/5B2 w - - 0 1", expect = "1/2-1/2 insufficientMaterial"),
        ResultInput("bishops of both sides on dark squares", "5b2/8/4k3/8/8/3K4/8/2B5 w - - 0 1", expect = "1/2-1/2 insufficientMaterial"),
        ResultInput("bishops on squares of both colours: not insufficient material", "8/8/4k3/8/5b2/3K4/8/5B2 w - - 0 1", expect = null),
        ResultInput("three bishops of one side, all on light squares", "7k/8/8/8/8/3K4/B1B5/1B6 w - - 0 1", expect = "1/2-1/2 insufficientMaterial"),
        ResultInput("two bishops on dark squares and a knight: not insufficient material", "8/8/4k3/8/8/3KB3/8/2B3N1 w - - 0 1", expect = null),
        ResultInput("king and bishop against king and knight: not insufficient material", "8/8/4k3/8/8/3K4/8/5Bn1 w - - 0 1", expect = null),
        ResultInput("a pawn left: not insufficient material", "8/8/4k3/8/8/3K4/P7/8 b - - 0 1", expect = null, onTime = "1-0 time"),
        ResultInput("halfmove clock 99: no Result yet", "4k3/8/8/8/8/8/8/R3K3 w - - 99 80", expect = null),
        ResultInput("halfmove clock 100: the 50-move rule", "4k3/8/8/8/8/8/8/R3K3 b - - 100 80", expect = "1/2-1/2 fiftyMoveRule"),
        ResultInput("halfmove clock 150: the 50-move rule", "4k3/8/8/8/8/8/8/R3K3 b - - 150 100", expect = "1/2-1/2 fiftyMoveRule"),
        ResultInput("halfmove clock 100 and checkmate: checkmate", "R5k1/5ppp/8/8/8/8/8/6K1 b - - 100 80", expect = "1-0 checkmate"),
        ResultInput("halfmove clock 100 and stalemate: stalemate", "7k/5Q2/6K1/8/8/8/8/8 b - - 100 80", expect = "1/2-1/2 stalemate"),
        ResultInput("halfmove clock 100 and insufficient material: insufficient material", "8/8/4k3/8/8/3K4/8/8 w - - 100 80", expect = "1/2-1/2 insufficientMaterial"),
        ResultInput("time: White runs out, Black has only its king, so a draw", "8/8/4k3/8/8/3K4/8/7Q w - - 0 1", expect = null, onTime = "1/2-1/2 insufficientMaterial"),
        ResultInput("time: Black runs out, White has only its king, so a draw", "8/8/4k3/8/8/3K4/8/7q b - - 0 1", expect = null, onTime = "1/2-1/2 insufficientMaterial"),
        ResultInput("time: White runs out, Black has a king and a knight, a win (only a lone king draws)", "8/8/4k3/8/8/3K4/8/6nQ w - - 0 1", expect = null, onTime = "0-1 time"),
        ResultInput("time: White runs out, Black has a king and a bishop, a win", "8/8/4k3/8/3b4/3K4/8/7Q w - - 0 1", expect = null, onTime = "0-1 time"),
        ResultInput("time: Black runs out, White has a king and a pawn, a win", "8/8/4k3/8/8/3K4/P7/7q b - - 0 1", expect = null, onTime = "1-0 time"),
    )

    private val gameInputs = listOf(
        GameInput("the shortest checkmate", "f2f3 e7e5 g2g4 d8h4", expect = "0-1 checkmate"),
        GameInput("a checkmate in four Moves", "e2e4 e7e5 f1c4 b8c6 d1h5 g8f6 h5f7", expect = "1-0 checkmate"),
        GameInput("a stalemate in ten Moves with every piece on the board", "e2e3 a7a5 d1h5 a8a6 h5a5 h7h5 h2h4 a6h6 a5c7 f7f6 c7d7 e8f7 d7b7 d8d3 b7b8 d3h7 b8c8 f7g6 c8e6", expect = "1/2-1/2 stalemate"),
        GameInput("the start Position three times", "g1f3 g8f6 f3g1 f6g8 g1f3 g8f6 f3g1 f6g8", expect = "1/2-1/2 repetition"),
        GameInput("the start Position twice: no Result", "g1f3 g8f6 f3g1 f6g8", expect = null),
        GameInput("an en passant square with no legal capture does not make a Position differ", "e2e4 g8f6 g1f3 f6g8 f3g1 g8f6 g1f3 f6g8 f3g1", expect = "1/2-1/2 repetition"),
        GameInput("a legal en passant capture makes a Position differ: two occurrences only", "g1f3 d7d5 f3g1 d5d4 e2e4 g8f6 g1f3 f6g8 f3g1 b8c6 b1c3 c6b8 c3b1", expect = null),
        GameInput("a legal en passant capture makes a Position differ: the third occurrence comes later", "g1f3 d7d5 f3g1 d5d4 e2e4 g8f6 g1f3 f6g8 f3g1 b8c6 b1c3 c6b8 c3b1 g8h6 g1h3 h6g8 h3g1", expect = "1/2-1/2 repetition"),
        GameInput(
            "castling rights lost make a Position differ: the third occurrence is at ply 12, not 10",
            "e2e4 e7e5 e1e2 e8e7 e2e1 e7e8 e1e2 e8e7 e2e1 e7e8 e1e2 e8e7", expect = "1/2-1/2 repetition",
            claim = { game -> check(boardCount(game, 10, castling = false) == 3) { "the board and side at ply 10 should occur a third time when castling rights are left out" } },
        ),
        GameInput(
            "a Position repeated with the other side to move is not the same Position",
            "h1h2 a8b8 h2h3 b8a8 h3h1 a8b8 h1h2 b8a8 h2h3 a8b8 h3h1 b8a8", start = "k7/8/8/8/8/8/8/K6R w - - 0 1", expect = null,
            claim = { game -> check(boardCount(game, 12, side = false) == 3) { "the board at ply 12 should occur a third time when the side to move is left out" } },
        ),
        GameInput(
            "repetition and the 100th halfmove on the same Move: repetition",
            "h1h2 a8b8 h2h1 b8a8 h1h2 a8b8 h2h1 b8a8", start = "k7/8/8/8/8/8/8/K6R w - - 92 60", expect = "1/2-1/2 repetition",
            claim = { game -> check(game.position.halfmoveClock == 100) { "the halfmove clock should reach 100 on the last Move" } },
        ),
        GameInput("castling on both wings, then en passant and a promotion", "e2e4 d7d5 e4e5 f7f5 e5f6 b8c6 f6g7 c8e6 g1f3 d8d6 f1e2 e8c8 e1g1 h7h6 g7h8n", expect = null),
        GameInput(
            "castling rights lost by a rook Move and a king Move, each side",
            "h1h2 a8a7 e1d1 e8f8", start = "r3k2r/8/8/8/8/8/8/R3K2R w KQkq - 0 1", expect = null,
            claim = { game -> checkRights(game, "Qkq", "Qk", "k", "-") },
        ),
        GameInput(
            "castling rights lost by a king Move first, each side",
            "e1f1 e8d8", start = "r3k2r/8/8/8/8/8/8/R3K2R w KQkq - 0 1", expect = null,
            claim = { game -> checkRights(game, "kq", "-") },
        ),
        GameInput(
            "castling rights lost when a rook is captured on its corner: White's h1 rook",
            "g2h1 a1a2", start = "r3k2r/8/8/8/8/8/6b1/R3K2R b KQkq - 0 1", expect = null,
            claim = { game -> checkRights(game, "Qkq", "kq") },
        ),
        GameInput(
            "castling rights lost when a rook is captured on its corner: White's a1 rook",
            "b2a1 h1h2", start = "r3k2r/8/8/8/8/8/1b6/R3K2R b KQkq - 0 1", expect = null,
            claim = { game -> checkRights(game, "Kkq", "kq") },
        ),
        GameInput(
            "castling rights lost when a rook is captured on its corner: Black's a8 rook",
            "b7a8 h8h7", start = "r3k2r/1B6/8/8/8/8/8/R3K2R w KQkq - 0 1", expect = null,
            claim = { game -> checkRights(game, "KQk", "KQ") },
        ),
        GameInput(
            "castling rights lost when a rook is captured on its corner: Black's h8 rook",
            "g7h8 a8a7", start = "r3k2r/6B1/8/8/8/8/8/R3K2R w KQkq - 0 1", expect = null,
            claim = { game -> checkRights(game, "KQq", "KQ") },
        ),
        GameInput(
            "a rook arriving on an empty corner does not bring the right back",
            "h1h3 e8d8 g2g1 d8e8 g1h1", start = "4k3/8/8/8/8/8/6R1/4K2R w K - 0 1", expect = null,
            claim = { game -> checkRights(game, "-", "-", "-", "-", "-"); check(game.position.pieceAt(Square.parse("h1")!!) == Piece.WHITE_ROOK) { "a rook should stand on h1" } },
        ),
        GameInput("a back-rank checkmate from a chosen start", "a1a8", start = "6k1/5ppp/8/8/8/8/8/R5K1 w - - 0 1", expect = "1-0 checkmate"),
        GameInput("the 100th halfmove from a chosen start: the 50-move rule", "a1b1", start = "7k/8/6K1/8/8/8/8/R7 w - - 99 80", expect = "1/2-1/2 fiftyMoveRule"),
        GameInput("the 100th halfmove gives checkmate: checkmate", "a1a8", start = "7k/8/6K1/8/8/8/8/R7 w - - 99 80", expect = "1-0 checkmate"),
        GameInput(
            "a capture leaves bishops on one colour: insufficient material",
            "f1g2", start = "2b5/8/4k3/8/8/3K4/6p1/5B2 w - - 0 1", expect = "1/2-1/2 insufficientMaterial",
            claim = { game -> check(game.positions[0].pieceAt(Square.parse("g2")!!) == Piece.BLACK_PAWN) { "the Move should capture a pawn" } },
        ),
        GameInput(
            "a capture leaves a knight each: the Game goes on",
            "e1g2", start = "8/8/1n2k3/8/8/3K4/6p1/4N3 w - - 0 1", expect = null,
            claim = { game -> check(game.positions[0].pieceAt(Square.parse("g2")!!) == Piece.BLACK_PAWN) { "the Move should capture a pawn" } },
        ),
        GameInput("White resigns", "e2e4 e7e5 resign:white", expect = "0-1 resignation"),
        GameInput("Black resigns", "e2e4 resign:black", expect = "1-0 resignation"),
        GameInput("White resigns when it is Black's turn", "e2e4 e7e5 g1f3 resign:white", expect = "0-1 resignation"),
        GameInput("White offers a draw and Black accepts", "e2e4 drawOffer:white drawAccept:black", expect = "1/2-1/2 agreement"),
        GameInput("Black offers a draw and White accepts", "e2e4 e7e5 drawOffer:black drawAccept:white", expect = "1/2-1/2 agreement"),
        GameInput("a draw offer refused, then play goes on", "e2e4 drawOffer:white drawDecline:black e7e5 g1f3", expect = null),
        GameInput("a draw offer answered by a Move, then play goes on", "e2e4 drawOffer:white e7e5 g1f3 b8c6", expect = null),
        GameInput("White runs out of time after Moves", "e2e4 e7e5 outOfTime:white", expect = "0-1 time"),
        GameInput("Black runs out of time after Moves", "e2e4 outOfTime:black", expect = "1-0 time"),
        GameInput("White runs out of time with a draw offer open", "e2e4 e7e5 drawOffer:black outOfTime:white", expect = "0-1 time"),
        GameInput("Black runs out of time, White has only its king: a draw", "e1d1 outOfTime:black", start = "4k3/8/8/8/8/8/7q/4K3 w - - 0 1", expect = "1/2-1/2 insufficientMaterial"),
    )

    private val refusedInputs = listOf(
        RefusedInput("a Move outside the legal set", "", "e2e5"),
        RefusedInput("a Move by the side not to move", "e2e4", "d2d4"),
        RefusedInput("a Move from an empty square", "", "e3e4"),
        RefusedInput("a pawn reaching the last rank with no promotion letter", "", "e7e8", start = "6k1/4P3/8/8/8/8/8/K7 w - - 0 1"),
        RefusedInput("a promotion letter on a Move that is no promotion", "", "e2e4q"),
        RefusedInput("a promotion letter in upper case", "", "e7e8Q", start = "6k1/4P3/8/8/8/8/8/K7 w - - 0 1"),
        RefusedInput("squares in upper case", "", "E2E4"),
        RefusedInput("a promotion to a king", "", "e7e8k", start = "6k1/4P3/8/8/8/8/8/K7 w - - 0 1"),
        RefusedInput("a promotion to a pawn", "", "e7e8p", start = "6k1/4P3/8/8/8/8/8/K7 w - - 0 1"),
        RefusedInput("Move text that is too short", "", "e2e"),
        RefusedInput("Move text with a space", "", "e2 e4"),
        RefusedInput("castling written as White's king onto its own rook, kingside", "", "e1h1", start = "r3k2r/8/8/8/8/8/8/R3K2R w KQkq - 0 1"),
        RefusedInput("castling written as White's king onto its own rook, queenside", "", "e1a1", start = "r3k2r/8/8/8/8/8/8/R3K2R w KQkq - 0 1"),
        RefusedInput("castling written as Black's king onto its own rook, kingside", "", "e8h8", start = "r3k2r/8/8/8/8/8/8/R3K2R b KQkq - 0 1"),
        RefusedInput("castling written as Black's king onto its own rook, queenside", "", "e8a8", start = "r3k2r/8/8/8/8/8/8/R3K2R b KQkq - 0 1"),
        RefusedInput("a Move after checkmate", "f2f3 e7e5 g2g4 d8h4", "a2a3"),
        RefusedInput("a resignation after checkmate", "f2f3 e7e5 g2g4 d8h4", "resign:white"),
        RefusedInput("a draw offer after checkmate", "f2f3 e7e5 g2g4 d8h4", "drawOffer:black"),
        RefusedInput("a Move after stalemate", "e2e3 a7a5 d1h5 a8a6 h5a5 h7h5 h2h4 a6h6 a5c7 f7f6 c7d7 e8f7 d7b7 d8d3 b7b8 d3h7 b8c8 f7g6 c8e6", "a2a3"),
        RefusedInput("a resignation after stalemate", "e2e3 a7a5 d1h5 a8a6 h5a5 h7h5 h2h4 a6h6 a5c7 f7f6 c7d7 e8f7 d7b7 d8d3 b7b8 d3h7 b8c8 f7g6 c8e6", "resign:black"),
        RefusedInput("a Move after insufficient material", "f1g2", "e6d6", start = "2b5/8/4k3/8/8/3K4/6p1/5B2 w - - 0 1"),
        RefusedInput("running out of time after insufficient material", "f1g2", "outOfTime:black", start = "2b5/8/4k3/8/8/3K4/6p1/5B2 w - - 0 1"),
        RefusedInput("a Move after threefold repetition", "g1f3 g8f6 f3g1 f6g8 g1f3 g8f6 f3g1 f6g8", "e2e4"),
        RefusedInput("a resignation after threefold repetition", "g1f3 g8f6 f3g1 f6g8 g1f3 g8f6 f3g1 f6g8", "resign:white"),
        RefusedInput("a Move after the 50-move rule", "a1b1", "h8g8", start = "7k/8/6K1/8/8/8/8/R7 w - - 99 80"),
        RefusedInput("a draw offer after the 50-move rule", "a1b1", "drawOffer:white", start = "7k/8/6K1/8/8/8/8/R7 w - - 99 80"),
        RefusedInput("a Move after a resignation", "e2e4 resign:black", "e7e5"),
        RefusedInput("a second resignation", "e2e4 resign:black", "resign:white"),
        RefusedInput("a Move after a draw by agreement", "e2e4 drawOffer:white drawAccept:black", "e7e5"),
        RefusedInput("a resignation after a draw by agreement", "e2e4 drawOffer:white drawAccept:black", "resign:black"),
        RefusedInput("a Move after time ran out", "e2e4 outOfTime:black", "e7e5"),
        RefusedInput("a draw acceptance after time ran out", "e2e4 drawOffer:white outOfTime:black", "drawAccept:black"),
        RefusedInput("a draw acceptance with no draw offer", "e2e4", "drawAccept:black"),
        RefusedInput("a draw refusal with no draw offer", "e2e4", "drawDecline:black"),
        RefusedInput("accepting one's own draw offer", "e2e4 drawOffer:white", "drawAccept:white"),
        RefusedInput("a draw acceptance after the offer was answered by a Move", "e2e4 drawOffer:white e7e5", "drawAccept:black"),
        RefusedInput("a second draw offer while one is open", "e2e4 drawOffer:white", "drawOffer:black"),
        RefusedInput("the side not to move runs out of time", "e2e4", "outOfTime:white"),
    )

    private val claimInputs = listOf(
        ClaimInput("checkmate stated where there is none", "e2e4 e7e5", claimed = "1-0 checkmate"),
        ClaimInput("a win stated on a stalemate", "e2e3 a7a5 d1h5 a8a6 h5a5 h7h5 h2h4 a6h6 a5c7 f7f6 c7d7 e8f7 d7b7 d8d3 b7b8 d3h7 b8c8 f7g6 c8e6", claimed = "1-0 checkmate"),
        ClaimInput("a win on time stated where only a draw is right", "outOfTime:white", claimed = "0-1 time", start = "8/8/4k3/8/8/3K4/8/7Q w - - 0 1"),
        ClaimInput("a draw by agreement stated with no offer", "e2e4 e7e5", claimed = "1/2-1/2 agreement"),
        ClaimInput("a draw by repetition stated after two occurrences", "g1f3 g8f6 f3g1 f6g8", claimed = "1/2-1/2 repetition"),
        ClaimInput("the 50-move rule stated at halfmove 99", "a1b1", claimed = "1/2-1/2 fiftyMoveRule", start = "7k/8/6K1/8/8/8/8/R7 w - - 98 80"),
        ClaimInput("no Result stated after a checkmate", "f2f3 e7e5 g2g4 d8h4", claimed = null),
        ClaimInput("the wrong winner stated after a checkmate", "f2f3 e7e5 g2g4 d8h4", claimed = "1-0 checkmate"),
        ClaimInput("insufficient material stated for king and knight against king and knight", "e1g2", claimed = "1/2-1/2 insufficientMaterial", start = "8/8/1n2k3/8/8/3K4/6p1/4N3 w - - 0 1"),
    )

    private val fenInputs = listOf(
        FenInput("five fields", "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0"),
        FenInput("seven ranks", "rnbqkbnr/pppppppp/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"),
        FenInput("a rank of nine squares", "rnbqkbnr/pppppppp/9/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"),
        FenInput("a rank of seven squares", "rnbqkbnr/ppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"),
        FenInput("an unknown piece letter", "rnbqkbnr/pppppppp/8/8/4X3/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"),
        FenInput("two white kings", "4k3/8/8/8/8/8/8/3KK3 w - - 0 1"),
        FenInput("no black king", "8/8/8/8/8/8/8/4K3 w - - 0 1"),
        FenInput("a pawn on the eighth rank", "P3k3/8/8/8/8/8/8/4K3 w - - 0 1"),
        FenInput("a pawn on the first rank", "4k3/8/8/8/8/8/8/p3K3 w - - 0 1"),
        FenInput("the side to move in upper case", "4k3/8/8/8/8/8/8/4K3 W - - 0 1"),
        FenInput("a castling right with no rook at home", "4k3/8/8/8/8/8/8/4K3 w K - 0 1"),
        FenInput("a castling right with the king away from home", "4k3/8/8/8/8/8/8/3K3R w K - 0 1"),
        FenInput("a castling right written twice", "4k3/8/8/8/8/8/8/R3K2R w KK - 0 1"),
        FenInput("an unknown castling letter", "4k3/8/8/8/8/8/8/R3K2R w X - 0 1"),
        FenInput("an en passant square on the wrong rank for the side to move", "4k3/8/8/3pP3/8/8/8/4K3 w - d3 0 1"),
        FenInput("an en passant square with no pawn in front of it", "4k3/8/8/4P3/8/8/8/4K3 w - d6 0 1"),
        FenInput("an en passant square that is not a square", "4k3/8/8/3pP3/8/8/8/4K3 w - i6 0 1"),
        FenInput("a negative halfmove clock", "4k3/8/8/8/8/8/8/4K3 w - - -1 1"),
        FenInput("a fullmove number of 0", "4k3/8/8/8/8/8/8/4K3 w - - 0 0"),
        FenInput("a halfmove clock that is not a number", "4k3/8/8/8/8/8/8/4K3 w - - x 1"),
        FenInput("the side not to move is in check", "7k/8/8/8/8/8/8/4K2R w - - 0 1"),
        FenInput("an empty string", ""),
    )

    // --- what the rules core says, in the vectors' words

    fun resultText(result: Result?): String? = when (result) {
        null -> null
        is Result.Win -> (if (result.winner == Side.WHITE) "1-0 " else "0-1 ") + when (result.by) {
            WinReason.CHECKMATE -> "checkmate"
            WinReason.RESIGNATION -> "resignation"
            WinReason.TIME -> "time"
        }
        is Result.Draw -> "1/2-1/2 " + when (result.by) {
            DrawReason.STALEMATE -> "stalemate"
            DrawReason.AGREEMENT -> "agreement"
            DrawReason.REPETITION -> "repetition"
            DrawReason.FIFTY_MOVE_RULE -> "fiftyMoveRule"
            DrawReason.INSUFFICIENT_MATERIAL -> "insufficientMaterial"
        }
    }

    private fun resultJson(text: String?): Any? = text?.split(' ')?.let { (score, reason) -> linkedMapOf("result" to score, "reason" to reason) }

    private val sides = mapOf("white" to Side.WHITE, "black" to Side.BLACK)

    /**
     * One Game Event as the vectors write it: UCI text for a Move, `kind:side` for the rest, read for
     * [game]. Null when the rules refuse the text as a Move here (the strict reader, [Position.moveFromUci]).
     */
    fun event(text: String, game: Game): GameEvent? {
        val (kind, sideName) = text.split(':').let { if (it.size == 2) it[0] to it[1] else return game.position.moveFromUci(text) }
        val side = sides.getValue(sideName)
        return when (kind) {
            "resign" -> Resignation(side)
            "drawOffer" -> DrawOffer(side)
            "drawAccept" -> DrawAcceptance(side)
            "drawDecline" -> DrawRefusal(side)
            "outOfTime" -> LostOnTime(side)
            else -> error("no Game Event kind $kind")
        }
    }

    private fun eventJson(text: String): Any = text.split(':').let { if (it.size == 2) linkedMapOf("kind" to it[0], "side" to it[1]) else text }

    private fun words(text: String) = text.split(' ').filter { it.isNotEmpty() }

    /** Replays [events] from [start]; fails generation when the rules refuse one. */
    private fun play(name: String, start: String?, events: List<String>): Game {
        var game = Game.of(start?.let { Position.fromFen(it) } ?: Position.START)
        for (text in events) {
            val event = event(text, game) ?: error("$name: $text is not legal in ${game.position.fen}")
            game += event
        }
        return game
    }

    /** Whether the rules refuse [text] after [game]: the reader gives no Move, or the Game throws. */
    private fun refuses(game: Game, text: String): Boolean {
        val event = event(text, game) ?: return true
        return runCatching { game + event }.isFailure
    }

    private fun checkRights(game: Game, vararg rights: String) {
        val got = game.positions.drop(1).map { it.castling.fen }
        check(got == rights.toList()) { "castling rights after each Move: $got, expected ${rights.toList()}" }
    }

    /** How often the Position after [ply] occurs up to it, when the comparison leaves out the castling rights or the side to move. */
    private fun boardCount(game: Game, ply: Int, castling: Boolean = true, side: Boolean = true): Int {
        fun key(p: Position) = p.canonicalFen.split(' ').let { f -> listOfNotNull(f[0], f[1].takeIf { side }, f[2].takeIf { castling }, f[3]) }
        val keys = game.positions.take(ply + 1).map(::key)
        return keys.count { it == keys[ply] }
    }

    private fun Position.checkers(): Int {
        val board = boardCopy()
        val king = board.indexOf(Piece.of(sideToMove, PieceType.KING))
        val them = sideToMove.opponent
        val own = Piece.of(sideToMove, PieceType.PAWN)
        return (0..63).count { s ->
            val piece = board[s]
            piece != null && piece.side == them && piece.type != PieceType.KING &&
                Position.attacked(Array(64) { i -> board[i]?.let { if (it.side == them && it.type != PieceType.KING && i != s) own else it } }, king, them)
        }
    }

    private fun Position.attackedByOpponent(square: String) = Position.attacked(boardCopy(), Square.parse(square)!!.index, sideToMove.opponent)

    // --- the files

    private fun file(about: String, cases: List<Map<String, Any?>>) = linkedMapOf("about" to about, "cases" to cases)

    fun perft(): Map<String, Any?> = file(
        "Perft: counts[i] is the number of distinct Move sequences of i + 1 plies from fen. Every count is below 2^31.",
        perftInputs.map { input ->
            val position = Position.fromFen(input.fen)
            val counts = (1..input.depth).map { perft(position, it) }
            check(counts.all { it < Int.MAX_VALUE }) { "${input.name}: a count does not fit 32 bits" }
            linkedMapOf("name" to input.name, "fen" to input.fen, "counts" to counts)
        },
    )

    fun moves(): Map<String, Any?> = file(
        "Every legal Move of a Position, as UCI (castling as the king's two-square step) mapped to its SAN, keys in ascending order; with the Position's canonical FEN and digest.",
        (movesInputs + randomPositions).map { input ->
            val name = input.name
            val position = Position.fromFen(input.fen)
            val moves = position.legalMoves.map { it.uci to position.san(it) }.sortedBy { it.first }.toMap(LinkedHashMap())
            for (m in input.with) check(m in moves) { "$name: $m should be legal" }
            for (m in input.without) check(m !in moves) { "$name: $m should not be legal" }
            for (s in input.sans) check(s in moves.values) { "$name: no Move has the SAN $s (${moves.values})" }
            input.checkers?.let { check(position.checkers() == it) { "$name: ${position.checkers()} pieces give check, expected $it" } }
            for (s in input.attacked) check(position.attackedByOpponent(s)) { "$name: $s should be attacked" }
            for (s in input.notAttacked) check(!position.attackedByOpponent(s)) { "$name: $s should not be attacked" }
            if (input.kingOnly) check(position.legalMoves.all { position.pieceAt(it.from)?.type == PieceType.KING }) { "$name: a Move by a piece other than the king" }
            if (name.startsWith("checkmate")) check(position.isCheckmate) { "$name: not checkmate" }
            if (name.startsWith("stalemate")) check(position.isStalemate) { "$name: not stalemate" }
            linkedMapOf("name" to name, "fen" to input.fen, "canonicalFen" to position.canonicalFen, "digest" to position.digest, "moves" to moves)
        },
    )

    fun results(): Map<String, Any?> = file(
        "The Result the rules give a Position as the start of a Game, or null; and, when there is none, the Result if the side to move runs out of time.",
        resultInputs.map { input ->
            val game = Game.of(Position.fromFen(input.fen))
            check(resultText(game.result) == input.expect) { "${input.name}: ${resultText(game.result)}, expected ${input.expect}" }
            val case = linkedMapOf<String, Any?>("name" to input.name, "fen" to input.fen, "result" to resultJson(resultText(game.result)))
            if (game.result == null) {
                val onTime = resultText((game + LostOnTime(game.position.sideToMove)).result)
                if (input.onTime != null) check(onTime == input.onTime) { "${input.name}: on time $onTime, expected ${input.onTime}" }
                case["sideToMoveRunsOut"] = resultJson(onTime)
            }
            case
        },
    )

    private fun randomGames(): List<GameInput> {
        val text = checkNotNull(javaClass.getResource("/conformance/random-games.txt")) { "conformance/random-games.txt" }.readText()
        return text.lines().filter { it.isNotBlank() && !it.startsWith("#") }.map { line ->
            val number = line.substringBefore(' ')
            val moves = line.substringAfter(' ')
            val game = play("random Game $number", null, words(moves))
            val reason = resultText(game.result) ?: error("random Game $number: no Result")
            GameInput("random Game $number: ${reason.substringAfter(' ')}", moves, expect = reason)
        }
    }

    fun games(): Map<String, Any?> = file(
        "Whole Games: the Game Events from start (the start Position when absent), the SAN, canonical FEN and digest after each Move, and the Game's Result after the last Game Event.",
        (gameInputs + randomGames()).map { input ->
            val events = words(input.events)
            val game = play(input.name, input.start, events)
            check(resultText(game.result) == input.expect) { "${input.name}: ${resultText(game.result)}, expected ${input.expect}" }
            check(game.moves.isNotEmpty()) { "${input.name}: no Move" }
            input.claim(game)
            val case = linkedMapOf<String, Any?>("name" to input.name)
            if (input.start != null) case["start"] = input.start
            case["moves"] = game.moves.map { it.uci }
            if (events.any { ':' in it }) case["events"] = events.map(::eventJson)
            case["san"] = game.moves.mapIndexed { i, m -> game.positions[i].san(m) }
            case["fens"] = game.positions.drop(1).map { it.canonicalFen }
            case["digests"] = game.positions.drop(1).map { it.digest }
            case["result"] = resultJson(resultText(game.result))
            case
        },
    )

    fun refusals(): Map<String, Any?> = file(
        "What the rules refuse: a Game Event after a valid Game (`refused`), a Result stated for a Game that the rules do not give (`claimed`, with the Result they do give), and a FEN (`fen`).",
        refusedInputs.map { input ->
            val events = words(input.events)
            val game = play(input.name, input.start, events)
            check(refuses(game, input.refused)) { "${input.name}: ${input.refused} is not refused after ${input.events}" }
            linkedMapOf<String, Any?>("name" to input.name).apply {
                if (input.start != null) put("start", input.start)
                put("events", events.map(::eventJson))
                put("refused", eventJson(input.refused))
            }
        } + claimInputs.map { input ->
            val events = words(input.events)
            val result = resultText(play(input.name, input.start, events).result)
            check(result != input.claimed) { "${input.name}: ${input.claimed} is the Result the rules give" }
            linkedMapOf<String, Any?>("name" to input.name).apply {
                if (input.start != null) put("start", input.start)
                put("events", events.map(::eventJson))
                put("claimed", resultJson(input.claimed))
                put("result", resultJson(result))
            }
        } + fenInputs.map { input ->
            check(runCatching { Position.fromFen(input.fen) }.exceptionOrNull() is FenException) { "${input.name}: the FEN reader accepts ${input.fen}" }
            linkedMapOf("name" to input.name, "fen" to input.fen)
        },
    )

    private val rulesFiles = listOf("perft.json", "moves.json", "results.json", "games.json", "refusals.json")

    /** The files, by name, as written to disk: the rules files, then manifest.json, which names each with its case count and SHA-256. */
    fun files(): Map<String, String> {
        val contents = listOf(perft(), moves(), results(), games(), refusals())
        val texts = rulesFiles.zip(contents.map(::json)).toMap(LinkedHashMap())
        val manifest = linkedMapOf(
            "about" to "The rules conformance files: for each, its number of cases and the SHA-256 (lowercase hex) of its bytes. A runner checks every entry before it reads a file.",
            "format" to FORMAT,
            "files" to rulesFiles.zip(contents).associateTo(LinkedHashMap()) { (name, content) ->
                name to linkedMapOf("cases" to (content.getValue("cases") as List<*>).size, "sha256" to sha256Hex(texts.getValue(name)))
            },
        )
        return texts + ("manifest.json" to json(manifest))
    }

    fun write(dir: File) {
        dir.mkdirs()
        for ((name, text) in files()) File(dir, name).writeText(text)
    }

    /** JSON with two-space indentation; an array of strings or numbers stays on one line. */
    fun json(value: Any?): String = StringBuilder().also { write(it, value, "") }.append('\n').toString()

    private fun write(out: StringBuilder, value: Any?, indent: String) {
        when (value) {
            null -> out.append("null")
            is String -> out.append(quote(value))
            is Number, is Boolean -> out.append(value.toString())
            is Map<*, *> -> if (value.isEmpty()) out.append("{}") else {
                out.append("{\n")
                value.entries.forEachIndexed { i, (k, v) ->
                    out.append("$indent  ").append(quote(k as String)).append(": ")
                    write(out, v, "$indent  ")
                    out.append(if (i < value.size - 1) ",\n" else "\n")
                }
                out.append(indent).append('}')
            }
            is List<*> -> when {
                value.isEmpty() -> out.append("[]")
                value.all { it is String || it is Number } -> value.joinTo(out, ", ", "[", "]") { if (it is String) quote(it) else it.toString() }
                else -> {
                    out.append("[\n")
                    value.forEachIndexed { i, v ->
                        out.append("$indent  ")
                        write(out, v, "$indent  ")
                        out.append(if (i < value.size - 1) ",\n" else "\n")
                    }
                    out.append(indent).append(']')
                }
            }
            else -> error("no JSON for $value")
        }
    }

    private fun quote(s: String) = buildString {
        append('"')
        for (c in s) when {
            c == '"' -> append("\\\"")
            c == '\\' -> append("\\\\")
            c < ' ' -> append("\\u%04x".format(c.code))
            else -> append(c)
        }
        append('"')
    }
}
