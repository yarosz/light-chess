// A referee as a rules module: a pure function over a Game's entries. The Relay calls it and holds
// no rules of its own. This one is for chess and uses the page's rules (relay/public/chess.js).
// Proof of concept only.
import { legalMoves, playMove, replay, squareName } from "../../relay/public/chess.js";
import { sha256, hex } from "./sigma.mjs";

/** Stands in for the protocol's Position digest: pieces, side to move, castling, a playable en passant. */
export function digest(pos) {
  const ep = pos.ep >= 0 && legalMoves(pos).some((m) => m.to === pos.ep && pos.board[m.from].toUpperCase() === "P") ? pos.ep : -1;
  return hex(sha256(pos.board.map((p) => p || ".").join("") + (pos.white ? "w" : "b") + pos.castling + ep));
}

const find = (pos, uci) => legalMoves(pos).find((m) =>
  squareName(m.from) === uci.slice(0, 2) && squareName(m.to) === uci.slice(2, 4) && m.promo === (uci[4] ?? ""));

export const chess = {
  name: "chess",
  /** A client's own step: the Position after [uci], or null when the Move is not legal. */
  play(pos, uci) {
    const move = /^[a-h][1-8][a-h][1-8][qrbn]?$/.test(uci) ? find(pos, uci) : undefined;
    return move ? playMove(pos, move).pos : null;
  },
  /**
   * One-step ruling on a disputed Move. [before] is the Position the disputing client sends;
   * [agreed] is the digest both clients accepted for it. One Move is checked, not the Game.
   */
  ruleOnMove(before, agreed, uci) {
    if (digest(before) !== agreed) return { upheld: false, why: "the Position sent is not the agreed one" };
    return this.play(before, uci) ? { upheld: false, why: "the Move is legal" } : { upheld: true, why: "the Move is not legal" };
  },
  /** At the close: replay every Move and say whether the stated Result is the one the rules give. */
  ruleOnResult(moves, stated) {
    const game = replay(moves);
    if (game.error) return { ok: false, why: `Move ${game.error.move} at ply ${game.error.ply} is not legal` };
    const last = game.plies[game.plies.length - 1].pos;
    let result = null;
    if (game.end === "checkmate") result = last.white ? "0-1" : "1-0";
    else if (game.end) result = "1/2-1/2";
    if (result === null) return { ok: false, why: "the Game has not ended on the board" };
    return result === stated ? { ok: true, result, end: game.end } : { ok: false, why: `the rules give ${result}, not ${stated}` };
  },
};

export const rules = { chess };
