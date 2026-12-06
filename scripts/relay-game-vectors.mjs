#!/usr/bin/env node
// Writes protocol/vectors/games.json from the cases below, with the browser's rules
// (relay/public/chess.js), or checks that the file is what they give.
//
//   node scripts/relay-game-vectors.mjs           write the file
//   node scripts/relay-game-vectors.mjs --check   exit 1 if the file differs
//
// The file is the contract, not this script: the Tool's GameVectorsTest replays every case with the
// Kotlin rules core and must reach the same canonical FEN, digest, SAN and Result at every ply. A case
// the two disagree on fails there, so a value written here is never trusted on the browser's word
// alone. Each case names what it pins: the places where two rules engines would part silently (an
// en passant square that no pawn can take, a repetition through such a square, the order of the
// automatic draws, the lone-king rule on time).

import { readFileSync, writeFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const root = join(dirname(fileURLToPath(import.meta.url)), "..");
const FILE = join(root, "protocol", "vectors", "games.json");
const { fromFen, toFen, startPosition, moveFromUci, playMove, sanOf, repetitionKey, digest, automaticEnd, endResult, timeResult } =
  await import(join(root, "relay", "public", "chess.js"));

const START = toFen(startPosition());

const GAMES = [
  { name: "castling both ways: SAN O-O and O-O-O, rights dropped in KQkq order", moves: "e2e4 e7e5 g1f3 b8c6 f1c4 d7d6 e1g1 c8g4 d2d3 d8d7 b1c3 e8c8" },
  { name: "after e4 no pawn can take en passant, so no square is written; after d5 beside e5 one can, so d6 is", moves: "e2e4 g8f6 e4e5 d7d5" },
  { name: "en passant taken: the captured pawn leaves its own square", moves: "e2e4 g8f6 e4e5 d7d5 e5d6" },
  {
    name: "an en passant capture that would expose the king is not legal, so the square is not written",
    start: "8/8/8/K2p3r/8/8/4P3/7k w - - 0 1",
    moves: "e2e4",
  },
  {
    name: "repetition through an en passant square no pawn can take: the third occurrence draws",
    moves: "e2e4 g8f6 g1f3 f6g8 f3g1 g8f6 g1f3 f6g8 f3g1",
  },
  {
    name: "a Position with a legal en passant capture is not a repetition of the same pieces without it: the draw comes at ply 13, not 12",
    moves: "e2e4 g8f6 e4e5 d7d5 g1f3 f6g8 f3g1 g8f6 g1f3 f6g8 f3g1 g8f6 g1f3",
  },
  { name: "a rook taken on its own square loses that castling right", start: "r3k2r/8/8/8/8/8/8/R3K2B w Qkq - 0 1", moves: "h1a8 e8g8" },
  { name: "promotion and under-promotion", start: "8/1P3k2/8/8/8/8/5p2/K7 w - - 0 1", moves: "b7b8q f2f1n" },
  { name: "checkmate ends the Game: Fool's mate", moves: "f2f3 e7e5 g2g4 d8h4" },
  { name: "stalemate", start: "7k/5Q2/6K1/8/8/8/8/8 w - - 0 1", moves: "g6h6" },
  { name: "the 50-move rule draws at a halfmove clock of 100", start: "8/8/4k3/8/8/4K3/8/7R w - - 98 80", moves: "h1h2 e6e7" },
  {
    name: "checkmate on the Move that reaches the 50-move limit is still checkmate",
    start: "7k/8/6K1/8/8/8/8/R7 w - - 99 90",
    moves: "a1a8",
  },
  { name: "a capture that leaves king and bishop against king is a draw", start: "8/8/4k3/8/3r4/8/3B4/4K2B b - - 0 1", moves: "d4d2 e1d2" },
  { name: "a capture that leaves only bishops, all on one shade, is a draw", start: "8/8/4k3/8/5b2/8/3n4/2B1K3 w - - 0 1", moves: "c1d2" },
  { name: "bishops on both shades: the Game goes on", start: "8/8/4k3/8/2b5/8/3B4/4K2B w - - 0 1", moves: "d2c3 c4d5 h1d5" },
];

const TIME = [
  { name: "the side that ran out loses", fen: START, ranOut: "white" },
  { name: "against a lone king, running out is a draw", fen: "8/8/4k3/8/8/8/4P3/4K3 w - - 0 1", ranOut: "white" },
  { name: "a lone king running out still loses: only the winner's material counts", fen: "8/8/4k3/8/8/8/4P3/4K3 b - - 0 1", ranOut: "black" },
  { name: "king and two knights cannot force mate but are not a lone king: a win (the exact case only)", fen: "8/8/4k3/8/8/8/3NN3/4K3 b - - 0 1", ranOut: "black" },
];

async function build() {
  const games = [];
  for (const g of GAMES) {
    let pos = g.start ? fromFen(g.start) : startPosition();
    const keys = [repetitionKey(pos)];
    const plies = [];
    let end = null;
    for (const uci of g.moves.split(" ")) {
      if (end) throw new Error(`${g.name}: ${uci} after the end`);
      const move = moveFromUci(pos, uci);
      if (!move) throw new Error(`${g.name}: ${uci} is not legal in ${toFen(pos)}`);
      const san = sanOf(pos, move);
      pos = playMove(pos, move).pos;
      keys.push(repetitionKey(pos));
      end = automaticEnd(pos, keys);
      plies.push({ uci, san, fen: toFen(pos), digest: await digest(pos) });
    }
    games.push({ name: g.name, start: g.start ?? START, startDigest: await digest(g.start ? fromFen(g.start) : startPosition()), plies, end, result: end ? endResult(end, pos) : null });
  }
  const time = TIME.map((t) => ({ ...t, result: timeResult(fromFen(t.fen), t.ranOut) }));
  return {
    about:
      "Games every client replays with its own rules core (docs/protocol.md, ADR 0002): from start (FEN), each ply's UCI Move, its SAN, the canonical FEN after it (en passant square only when a capture is legal, castling in KQkq order) and that Position's digest; then the automatic end the rules impose after the last Move (checkmate, stalemate, insufficient, repetition, fifty-move, or null) and its Result. time: the Result when ranOut lets its Deadline pass in fen (the lone-king rule, V4). Written by scripts/relay-game-vectors.mjs; checked by GameVectorsTest (Kotlin) and scripts/relay-play-test.mjs (browser).",
    games,
    time,
  };
}

const text = JSON.stringify(await build(), null, 2) + "\n";
if (process.argv.includes("--check")) {
  const current = readFileSync(FILE, "utf8");
  if (current !== text) {
    console.error("protocol/vectors/games.json differs from scripts/relay-game-vectors.mjs: run it and commit the result");
    process.exit(1);
  }
  console.log("game vectors: up to date");
} else {
  writeFileSync(FILE, text);
  console.log(`wrote ${FILE.slice(root.length + 1)}`);
}
