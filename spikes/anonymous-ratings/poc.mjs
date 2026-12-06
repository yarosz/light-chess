// Proof of concept for docs/design/anonymous-ratings.md: one rated Game between a client that
// follows the rules and one that does not, through a Relay that holds no rules of its own.
// It runs the credential (use-and-reissue with a range proof, a stake and a tag) and the referee
// (a dispute over an illegal Move, and a check of the Result at the close), then tries six ways
// to cheat. Everything runs in this process: no network, no Relay, no phone.
//
//   npm install && node poc.mjs            prints the run and writes trace.json
import { writeFileSync } from "node:fs";
import { randomBytes } from "node:crypto";
import { performance } from "node:perf_hooks";
import { startPosition } from "../../relay/public/chess.js";
import { counters, mod, pointFrom, sha256, hex } from "./sigma.mjs";
import * as kvac from "./kvac.mjs";
import { rules, digest } from "./referee.mjs";

export const K = 32;          // the stake: the most one Game can cost
export const WIDTH = 128;     // a range is 128 points wide, so its proof is 7 binary digits
export const START = 1500;
export const rangeOf = (r) => ({ lo: Math.floor(Number(r) / WIDTH) * WIDTH, bits: 7 });
const middle = (range) => range.lo + WIDTH / 2;
const expected = (mine, theirs) => 1 / (1 + 10 ** ((middle(theirs) - middle(mine)) / 400));
const words = (range) => `${range.lo} to ${range.lo + WIDTH - 1}`;
const short = (point) => hex(point.toBytes(true)).slice(2, 14);
const tagBaseOf = (seatHash) => pointFrom("seat|" + seatHash);

function timed(fn) {
  const before = counters.mults, t = performance.now();
  const value = fn();
  return { value, ms: performance.now() - t, mults: counters.mults - before };
}

// ---------- The Relay: order, Seats, used ids, amounts. No rules of its own. ----------
export function newRelay() {
  return {
    key: kvac.issuerKeygen(),
    used: new Map(),    // id -> { requestKey, answer }: one row per use, kept so a retry gets the same answer
    seats: new Map(),   // seat hash -> { tag, range, stake, against, paid }
    saw: [],            // everything the Relay learned from credential requests, in order
    first(request) { return kvac.issueFirst(this.key, request, START); },
    /** Checks a use, records the id, and answers with a new credential on the old values plus [amounts]. */
    use(request, tagBase, amounts, what) {
      const key = kvac.requestKey(request);
      const row = this.used.get(request.id);
      if (row) return row.requestKey === key ? { ok: true, answer: row.answer, retry: true } : { ok: false, why: "this id was already used" };
      if (!kvac.checkUse(this.key, request, tagBase)) return { ok: false, why: "the proof does not verify" };
      const scalars = Object.fromEntries(Object.entries(amounts).map(([name, value]) => [name, mod(BigInt(value))]));
      const answer = kvac.reissue(this.key, request, scalars);
      this.used.set(request.id, { requestKey: key, answer });
      this.saw.push({ what, id: kvac.shortId(request.id), range: request.range ? words(request.range) : "not asked",
        tag: short(request.tag), added: amounts.r ?? 0 });
      return { ok: true, answer };
    },
    openTicket(seatHash, request) {
      const r = request.range;
      if (!r || r.bits !== 7 || r.lo % WIDTH !== 0) return { ok: false, why: "a Ticket needs a range of the agreed width" };
      if (request.context !== "ticket|" + seatHash) return { ok: false, why: "the request is for another Seat" };
      const out = this.use(request, tagBaseOf(seatHash), { r: -K }, "Ticket");
      if (out.ok && !out.retry) this.seats.set(seatHash, { tag: request.tag, range: r, stake: K, against: 0, paid: false });
      return out;
    },
    /** The end of a Game: [score] is 1, 0.5 or 0 for this Seat, as the referee confirmed it. */
    payEnd(seatHash, otherHash, score, request) {
      const seat = this.seats.get(seatHash), other = this.seats.get(otherHash);
      if (!seat) return { ok: false, why: "no such Seat" };
      if (request.context !== "end|" + seatHash) return { ok: false, why: "the request is for another Seat" };
      if (!request.tag.equals(seat.tag)) return { ok: false, why: "the tag is not the one this Seat's Ticket gave" };
      const key = kvac.requestKey(request);
      if (seat.paid && this.used.get(request.id)?.requestKey !== key) return { ok: false, why: "this Seat was already paid" };
      const amount = Math.round(seat.stake * (1 + score - expected(seat.range, other.range)));
      const out = this.use(request, tagBaseOf(seatHash), { r: amount, n: 1, q: seat.against }, "end of Game");
      if (out.ok) seat.paid = true;
      return out.ok ? { ...out, amount } : out;
    },
  };
}

// ---------- A client: holds a credential and plays through its own copy of the rules. ----------
export function newClient(name, relay) {
  const first = kvac.requestFirst();
  const answer = relay.first(first.request);
  return { name, cred: kvac.acceptFirst(relay.key.params, first.pending, answer.answer) };
}
export function openTicket(client, relay) {
  const seatHash = hex(sha256(randomBytes(32)));
  const made = kvac.requestUse(relay.key.params, client.cred, { context: "ticket|" + seatHash, tagBase: tagBaseOf(seatHash), range: rangeOf(client.cred.r) });
  const out = relay.openTicket(seatHash, made.request);
  if (out.ok) client.cred = kvac.acceptReissue(relay.key.params, made.pending, out.answer, made.request.context);
  return { seatHash, request: made.request, out };
}
export function askEnd(client, relay, seatHash, otherHash, score, cred = client.cred) {
  const made = kvac.requestUse(relay.key.params, cred, { context: "end|" + seatHash, tagBase: tagBaseOf(seatHash) });
  const out = relay.payEnd(seatHash, otherHash, score, made.request);
  const next = out.ok ? kvac.acceptReissue(relay.key.params, made.pending, out.answer, made.request.context) : null;
  return { request: made.request, out, next };
}

// ---------- The run ----------
function run() {
  const trace = { K, width: WIDTH, start: START, steps: [], attacks: [], costs: [], relaySaw: [] };
  const hidden = (a, b) => ({ lp3: Number(a.cred.r), web: Number(b.cred.r) });
  const step = (actor, title, detail, extra = {}) => {
    trace.steps.push({ n: trace.steps.length + 1, actor, title, detail, ...extra });
    console.log(`${String(trace.steps.length).padStart(2)}. [${actor}] ${title}`);
  };

  const relay = newRelay();
  step("Relay", "Makes its key and publishes the parameters",
    "One secret key for issuing and checking. The published parameters let every client check that its credential was made with the same key as everyone else's.");

  const lp3 = newClient("LP3 client", relay), web = newClient("web client", relay);
  step("LP3 client", "Gets a first credential", `The client chooses a secret k and its part of the id, both encrypted. The Relay sets the rating to ${START} and signs without seeing k or the id.`, { hidden: hidden(lp3, web) });
  step("web client", "Gets a first credential", "The same request. The Relay cannot tell later which credential it gave to whom.", { hidden: hidden(lp3, web) });
  const oldWeb = { ...web.cred };

  const ta = openTicket(lp3, relay), tb = openTicket(web, relay);
  step("LP3 client", "Opens a Ticket", `Reveals the credential's id and proves the rating is in ${words(ta.request.range)} without showing it. The Relay subtracts the stake of ${K} and returns a new credential.`,
    { hidden: hidden(lp3, web), relaySees: relay.saw[0], bytes: kvac.requestBytes(ta.request) });
  step("web client", "Opens a Ticket", `The same, with its own range proof. Its stake of ${K} is subtracted too.`, { hidden: hidden(lp3, web), relaySees: relay.saw[1] });
  step("Relay", "Pairs the two Tickets", "It knows two ranges, two tags and two used ids. It knows neither rating and holds no rules.", { hidden: hidden(lp3, web) });

  // The Game. Each client steps its own Position; the Relay only keeps the entries in order.
  const referee = rules.chess;
  let pos = startPosition();
  const entries = [];
  const accept = (uci) => { pos = referee.play(pos, uci); entries.push({ uci, digest: digest(pos) }); };
  for (const uci of ["e2e4", "e7e5", "d1h5"]) accept(uci);
  step("both clients", "Play 1. e4 e5 2. Qh5", "Each entry carries a digest of the Position after it. The Relay stores them in order and checks nothing.", { moves: entries.map((e) => e.uci) });

  const bad = "e8e6";
  step("web client", `Sends an illegal Move, ${bad}`, "The king cannot go two squares. The Relay stores the entry: it has no rules to refuse it with.", { moves: [...entries.map((e) => e.uci), bad], illegal: bad });

  const mine = referee.play(pos, bad);
  const ruling = timed(() => referee.ruleOnMove(pos, entries[entries.length - 1].digest, bad));
  step("LP3 client", "Its rules core refuses the entry, and it disputes", "The client does this by itself; the user is not asked. It sends the Position before the Move, which both clients had accepted by its digest.", { refusedLocally: mine === null });
  relay.seats.get(tb.seatHash).against += ruling.value.upheld ? 1 : 0;
  step("Referee", ruling.value.upheld ? "Upholds the dispute and strikes the entry" : "Refuses the dispute",
    `It checks the Position against the agreed digest, then checks one Move: ${ruling.value.why}. The web client is to move again, on the Deadline it already had.`, { ms: ruling.ms, moves: entries.map((e) => e.uci), struck: bad });

  for (const uci of ["e8e7", "h5e5"]) accept(uci);
  const close = timed(() => referee.ruleOnResult(entries.map((e) => e.uci), "1-0"));
  step("both clients", "Play 2... Ke7 3. Qxe5#", "The LP3 client's last Move states the Result 1-0.", { moves: entries.map((e) => e.uci) });
  step("Referee", close.value.ok ? "Confirms the Result at the close" : "Refuses the Result", `It replays the Game once: ${close.value.end}, ${close.value.result}.`, { ms: close.ms });

  // Ways to cheat, tried before the web client asks honestly.
  const attack = (title, expectedRefusal, out) => {
    const refused = !out.ok;
    trace.attacks.push({ title, refused, why: out.why ?? (out.retry ? "the stored answer was returned" : "accepted") });
    console.log(`    attack: ${title} -> ${refused ? "refused: " + out.why : out.retry ? "same answer as before" : "ACCEPTED"}`);
    if (refused !== expectedRefusal) throw new Error("unexpected outcome for: " + title);
  };
  const fresh = newClient("web client, second credential", relay);
  attack("The loser asks for the end-of-Game amount on a new credential, to keep the stake off its real one", true,
    askEnd(web, relay, tb.seatHash, ta.seatHash, 0, fresh.cred).out);
  const again = kvac.requestUse(relay.key.params, oldWeb, { context: "ticket|" + tb.seatHash, tagBase: tagBaseOf(tb.seatHash), range: rangeOf(oldWeb.r) });
  attack("The loser opens a Ticket with the credential from before its stake was subtracted", true, relay.openTicket(tb.seatHash, again.request));
  const lie = kvac.requestUse(relay.key.params, fresh.cred, { context: "ticket|x", tagBase: tagBaseOf("x"), range: rangeOf(fresh.cred.r) });
  lie.request.range = { lo: lie.request.range.lo + 2 * WIDTH, bits: 7 };
  attack("A client states a range two ranges above its rating", true, relay.openTicket("x", lie.request));
  attack("The loser states the Result 0-1 for the same Moves", true,
    (() => { const r = referee.ruleOnResult(entries.map((e) => e.uci), "0-1"); return { ok: r.ok, why: r.why }; })());

  const ea = askEnd(lp3, relay, ta.seatHash, tb.seatHash, 1);
  lp3.cred = ea.next;
  step("LP3 client", "Asks for its end-of-Game amount", `Shows its current credential and makes the same tag as its Ticket. The Relay adds ${ea.out.amount}: the stake back plus the win. It never sees the rating.`,
    { hidden: hidden(lp3, web), relaySees: relay.saw[relay.saw.length - 1], bytes: kvac.requestBytes(ea.request) });
  const eb = askEnd(web, relay, tb.seatHash, ta.seatHash, 0);
  web.cred = eb.next;
  step("web client", "Asks for its end-of-Game amount", `The Relay adds ${eb.out.amount}, and adds 1 to the hidden count of disputes decided against this credential.`,
    { hidden: hidden(lp3, web), relaySees: relay.saw[relay.saw.length - 1] });

  attack("The winner sends its end-of-Game request a second time (a retry)", false, relay.payEnd(ta.seatHash, tb.seatHash, 1, ea.request));
  attack("The winner asks for the amount again with its new credential", true, askEnd(lp3, relay, ta.seatHash, tb.seatHash, 1).out);

  trace.final = { lp3: { rating: Number(lp3.cred.r), games: Number(lp3.cred.n), against: Number(lp3.cred.q) },
    web: { rating: Number(web.cred.r), games: Number(web.cred.n), against: Number(web.cred.q) } };
  trace.relaySaw = relay.saw;
  trace.usedIds = relay.used.size;
  return { trace, relay };
}

// ---------- Costs: medians over repeated runs, in this process ----------
function costs() {
  const relay = newRelay();
  const median = (xs) => xs.slice().sort((a, b) => a - b)[Math.floor(xs.length / 2)];
  const rows = [];
  const measure = (label, who, fn, runs = 15) => {
    const samples = Array.from({ length: runs }, () => timed(fn));
    rows.push({ label, who, ms: Number(median(samples.map((s) => s.ms)).toFixed(1)), mults: samples[0].mults });
    return samples[0].value;
  };
  const client = newClient("c", relay);
  const seat = "s", base = tagBaseOf(seat);
  const ticket = measure("Ticket: make the request (7-digit range proof)", "client", () =>
    kvac.requestUse(relay.key.params, client.cred, { context: "ticket|" + seat, tagBase: base, range: rangeOf(client.cred.r) }));
  measure("Ticket: check the request", "Relay", () => kvac.checkUse(relay.key, ticket.request, base));
  const answer = measure("Ticket: make the new credential", "Relay", () => kvac.reissue(relay.key, ticket.request, { r: mod(BigInt(-K)) }));
  measure("Ticket: check the answer and decrypt", "client", () => kvac.acceptReissue(relay.key.params, ticket.pending, answer, ticket.request.context));
  const end = measure("End of Game: make the request (no range proof)", "client", () =>
    kvac.requestUse(relay.key.params, client.cred, { context: "end|" + seat, tagBase: base }));
  measure("End of Game: check the request", "Relay", () => kvac.checkUse(relay.key, end.request, base));
  const bytes = { ticketRequest: kvac.requestBytes(ticket.request), endRequest: kvac.requestBytes(end.request), answer: kvac.answerBytes(answer) };
  return { rows, bytes, where: `Node ${process.version} on ${process.arch} ${process.platform}, one thread, @noble/curves 2.4.0` };
}

if (import.meta.url === `file://${process.argv[1]}`) {
  const { trace } = run();
  const c = costs();
  trace.costs = c.rows; trace.bytes = c.bytes; trace.where = c.where;
  console.log("\nFinal hidden values:", JSON.stringify(trace.final));
  console.log(`Used ids kept by the Relay: ${trace.usedIds}`);
  console.log(`\nCosts (${c.where}):`);
  for (const row of c.rows) console.log(`  ${row.label.padEnd(52)} ${row.who.padEnd(7)} ${String(row.ms).padStart(6)} ms  ${row.mults} multiplications`);
  console.log(`  Bytes: Ticket request ${c.bytes.ticketRequest}, end-of-Game request ${c.bytes.endRequest}, answer ${c.bytes.answer}`);
  writeFileSync(new URL("./trace.json", import.meta.url), JSON.stringify(trace, null, 2) + "\n");
}
export { run };
