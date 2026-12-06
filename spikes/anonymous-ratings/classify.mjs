// Sorts the client's scalar multiplications in one Game by the kind of point multiplied, to show
// how much a precomputed table or a combined multiplication could save. Run: node classify.mjs
import { counters, G, H, encode, hex, mod, pointFrom } from "./sigma.mjs";
import * as kvac from "./kvac.mjs";
import { K, WIDTH, newRelay, newClient } from "./poc.mjs";

const relay = newRelay();
const client = newClient("c", relay);
const params = relay.key.params;
const key = (p) => hex(encode(p));
// Points every client knows before any Game: a table for each can be built once and stored.
const fixed = new Set([G, G.negate(), H, H.negate(), params.Cx0, ...params.X].map(key));

function classed(fn) {
  const tally = { fixed: 0, small: 0, other: 0 };
  counters.onMul = (point, scalar) => {
    if (scalar < 1n << 16n) tally.small += 1;         // a digit, a power of two or a range start
    else if (fixed.has(key(point))) tally.fixed += 1;
    else tally.other += 1;                            // a point that is new in this request
  };
  const value = fn();
  counters.onMul = null;
  return { value, tally };
}

const base = pointFrom("seat s");
const lo = Number(client.cred.r) - (Number(client.cred.r) % WIDTH);
const rows = [];
const step = (label, fn) => { const r = classed(fn); rows.push({ label, ...r.tally }); return r.value; };

const ticket = step("Ticket: make the request", () =>
  kvac.requestUse(params, client.cred, { context: "ticket|s", tagBase: base, range: { lo, bits: Math.log2(WIDTH) } }));
kvac.checkUse(relay.key, ticket.request, base);
const answer = kvac.reissue(relay.key, ticket.request, { r: mod(BigInt(-K)) });
const cred = step("Ticket: check the answer", () => kvac.acceptReissue(params, ticket.pending, answer, ticket.request.context));
const end = step("End of Game: make the request", () => kvac.requestUse(params, cred, { context: "end|s", tagBase: base }));
kvac.checkUse(relay.key, end.request, base);
const answer2 = kvac.reissue(relay.key, end.request, { r: 48n });
step("End of Game: check the answer", () => kvac.acceptReissue(params, end.pending, answer2, end.request.context));

const total = rows.reduce((t, r) => ({ fixed: t.fixed + r.fixed, small: t.small + r.small, other: t.other + r.other }), { fixed: 0, small: 0, other: 0 });
console.table([...rows, { label: "One Game, one client", ...total }]);
