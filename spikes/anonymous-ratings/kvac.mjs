// A keyed-verification credential over P-256 (MAC_GGM of Chase, Meiklejohn and Zaverucha, 2014)
// with one operation, use-and-reissue: reveal the id, prove facts about hidden attributes, and get
// a new credential on the same attributes plus amounts the issuer names.
// Attributes: id (revealed at use), k (never revealed), r (rating), n (rated Games finished),
// q (disputes decided against the holder).
// Proof of concept only: not constant time, not reviewed, not for use.
import { G, H, ZERO, add, sub, mul, mod, randomScalar, prove, verify, encode, hex, sha256, proofBytes } from "./sigma.mjs";

const HIDDEN = ["k", "r", "n", "q"];

export function issuerKeygen() {
  const x = Array.from({ length: 6 }, randomScalar); // x0, then one per attribute id, k, r, n, q
  const x0t = randomScalar();
  const params = { Cx0: add(mul(G, x[0]), mul(H, x0t)), X: x.slice(1).map((xi) => mul(H, xi)) };
  return { secret: { x, x0t }, params };
}

const elgamal = (gamma, value, rho) => [mul(G, rho), add(mul(G, value), mul(gamma, rho))];

/** The issuer's side of blind issuance: a MAC over five encrypted attributes, with a proof. */
function blindIssue(key, gamma, encrypted, context) {
  const { x, x0t } = key.secret;
  const b = randomScalar();
  const U = mul(G, b);
  const t = x.map((xi) => mod(b * xi));
  const t0t = mod(b * x0t);
  const rPrime = randomScalar();
  const F1 = add(...encrypted.map(([e1], i) => mul(e1, t[i + 1])), mul(G, rPrime));
  const F2 = add(mul(G, t[0]), ...encrypted.map(([, e2], i) => mul(e2, t[i + 1])), mul(gamma, rPrime));
  const equations = issueEquations(key.params, gamma, encrypted, U, F1, F2);
  const witness = { b, t0: t[0], t0t, rPrime };
  t.slice(1).forEach((ti, i) => (witness["t" + (i + 1)] = ti));
  return { U, F1, F2, proof: prove("issue|" + context, equations, witness) };
}

function issueEquations(params, gamma, encrypted, U, F1, F2) {
  const eqs = [
    { point: U, terms: [["b", G]] },
    { point: ZERO, terms: [["b", params.Cx0], ["t0", G.negate()], ["t0t", H.negate()]] },
  ];
  params.X.forEach((Xi, i) => eqs.push({ point: ZERO, terms: [["b", Xi], ["t" + (i + 1), H.negate()]] }));
  eqs.push({ point: F1, terms: [...encrypted.map(([e1], i) => ["t" + (i + 1), e1]), ["rPrime", G]] });
  eqs.push({ point: F2, terms: [["t0", G], ...encrypted.map(([, e2], i) => ["t" + (i + 1), e2]), ["rPrime", gamma]] });
  return eqs;
}

/** The holder's side: check the issuer's proof against the published parameters and decrypt. */
function finishIssue(params, pending, answer, context) {
  const encrypted = applyAmounts(pending.encrypted, answer.amounts);
  const equations = issueEquations(params, pending.gamma, encrypted, answer.U, answer.F1, answer.F2);
  if (!verify("issue|" + context, equations, answer.proof)) throw new Error("issuer's proof does not verify");
  const a = answer.amounts;
  return {
    U: answer.U,
    Up: sub(answer.F2, mul(answer.F1, pending.d)),
    id: mod(pending.values.id + a.id),
    k: pending.values.k,
    r: mod(pending.values.r + a.r),
    n: mod(pending.values.n + a.n),
    q: mod(pending.values.q + a.q),
  };
}

/** Adds amounts the issuer knows to encrypted values it cannot read. Order: id, k, r, n, q. */
function applyAmounts(encrypted, amounts) {
  const list = [amounts.id, 0n, amounts.r, amounts.n, amounts.q];
  return encrypted.map(([e1, e2], i) => [e1, add(e2, mul(G, list[i]))]);
}

// ---- First issuance: the holder chooses k and its part of the id; r, n and q start public. ----

export function requestFirst() {
  const d = randomScalar(), gamma = mul(G, d);
  const values = { id: randomScalar(), k: randomScalar(), r: 0n, n: 0n, q: 0n };
  const rho = { id: randomScalar(), k: randomScalar() };
  const E = { id: elgamal(gamma, values.id, rho.id), k: elgamal(gamma, values.k, rho.k) };
  const equations = firstEquations(gamma, E);
  const proof = prove("first", equations, { d, idc: values.id, k: values.k, rhoId: rho.id, rhoK: rho.k });
  const nothing = [ZERO, ZERO];
  return {
    request: { gamma, E, proof },
    pending: { d, gamma, values, encrypted: [E.id, E.k, nothing, nothing, nothing] },
  };
}
const firstEquations = (gamma, E) => [
  { point: gamma, terms: [["d", G]] },
  { point: E.id[0], terms: [["rhoId", G]] },
  { point: E.id[1], terms: [["idc", G], ["rhoId", gamma]] },
  { point: E.k[0], terms: [["rhoK", G]] },
  { point: E.k[1], terms: [["k", G], ["rhoK", gamma]] },
];

export function issueFirst(key, request, startRating) {
  if (!verify("first", firstEquations(request.gamma, request.E), request.proof)) return { ok: false, why: "bad proof" };
  const nothing = [ZERO, ZERO];
  const amounts = { id: randomScalar(), r: BigInt(startRating), n: 0n, q: 0n };
  const encrypted = applyAmounts([request.E.id, request.E.k, nothing, nothing, nothing], amounts);
  return { ok: true, answer: { amounts, ...blindIssue(key, request.gamma, encrypted, "first") } };
}
export const acceptFirst = (params, pending, answer) => finishIssue(params, pending, answer, "first");

// ---- Use-and-reissue ----

/**
 * What the holder states at a use. [context] binds the proof to one request. [tagBase] is a point
 * for the Seat; the tag is k times it. [range] = { lo, bits } states lo <= r < lo + 2^bits.
 */
function useEquations(params, pub) {
  const { Ua, C, V, gamma, E, tagBase, tag, range, D } = pub;
  const eqs = [];
  for (const name of HIDDEN) eqs.push({ point: C[name], terms: [[name, Ua], ["z_" + name, H]] });
  eqs.push({ point: V, terms: [...HIDDEN.map((name, i) => ["z_" + name, params.X[i + 1]]), ["rr", G.negate()]] });
  eqs.push({ point: tag, terms: [["k", tagBase]] });
  eqs.push({ point: gamma, terms: [["d", G]] });
  eqs.push({ point: E.id[0], terms: [["rho_id", G]] });
  eqs.push({ point: E.id[1], terms: [["idc", G], ["rho_id", gamma]] });
  for (const name of HIDDEN) {
    eqs.push({ point: E[name][0], terms: [["rho_" + name, G]] });
    eqs.push({ point: E[name][1], terms: [[name, G], ["rho_" + name, gamma]] });
  }
  if (range) {
    // Each D[j] commits to one binary digit of r - lo; the digits add up to r - lo.
    D.forEach((Dj, j) => {
      eqs.push({ point: Dj, terms: [["b" + j, G], ["s" + j, H]] });
      eqs.push({ point: Dj, terms: [["b" + j, Dj], ["t" + j, H]] });
    });
    const sum = add(...D.map((Dj, j) => mul(Dj, 1n << BigInt(j))));
    eqs.push({ point: add(sum, mul(G, BigInt(range.lo))), terms: [["r", G], ["S", H]] });
  }
  return eqs;
}

export function requestUse(params, cred, { context, tagBase, range }) {
  const a = randomScalar();
  const Ua = mul(cred.U, a), Upa = mul(cred.Up, a);
  const w = { k: cred.k, r: cred.r, n: cred.n, q: cred.q, rr: randomScalar(), d: randomScalar(), idc: randomScalar() };
  const C = {};
  for (const name of HIDDEN) {
    w["z_" + name] = randomScalar();
    C[name] = add(mul(Ua, cred[name]), mul(H, w["z_" + name]));
  }
  const CUp = add(Upa, mul(G, w.rr));
  const V = sub(add(...HIDDEN.map((name, i) => mul(params.X[i + 1], w["z_" + name]))), mul(G, w.rr));
  const gamma = mul(G, w.d);
  const E = {};
  for (const name of ["id", ...HIDDEN]) {
    w["rho_" + name] = randomScalar();
    E[name] = elgamal(gamma, name === "id" ? w.idc : cred[name], w["rho_" + name]);
  }
  const tag = mul(tagBase, cred.k);
  let D;
  if (range) {
    const v = cred.r - BigInt(range.lo);
    if (v < 0n || v >= 1n << BigInt(range.bits)) throw new Error("the rating is not in the stated range");
    D = [];
    w.S = 0n;
    for (let j = 0; j < range.bits; j++) {
      const bit = (v >> BigInt(j)) & 1n, s = randomScalar();
      w["b" + j] = bit;
      w["s" + j] = s;
      w["t" + j] = mod(s * (1n - bit));
      w.S = mod(w.S + (s << BigInt(j)));
      D.push(add(mul(G, bit), mul(H, s)));
    }
  }
  const pub = { id: cred.id, Ua, C, CUp, V, gamma, E, tagBase, tag, range, D };
  const proof = prove("use|" + context, useEquations(params, pub), w);
  const request = { id: cred.id, Ua, C, CUp, gamma, E, tag, range, D, proof, context };
  const values = { id: w.idc, k: cred.k, r: cred.r, n: cred.n, q: cred.q };
  return { request, pending: { d: w.d, gamma, values, encrypted: ["id", ...HIDDEN].map((name) => E[name]) } };
}

/** The issuer's check of a use. Returns the tag it saw; the caller decides what to do with it. */
export function checkUse(key, request, tagBase) {
  const { x } = key.secret;
  // V, computed with the secret key: x0*Ua + x1*id*Ua + sum of xi*C_i - CUp
  const V = sub(add(mul(request.Ua, mod(x[0] + x[1] * request.id)),
    ...HIDDEN.map((name, i) => mul(request.C[name], x[i + 2]))), request.CUp);
  if (request.Ua.equals(ZERO)) return false;
  return verify("use|" + request.context, useEquations(key.params, { ...request, V, tagBase }), request.proof);
}

export function reissue(key, request, amounts) {
  const full = { id: randomScalar(), r: 0n, n: 0n, q: 0n, ...amounts };
  const encrypted = applyAmounts(["id", ...HIDDEN].map((name) => request.E[name]), full);
  return { amounts: full, ...blindIssue(key, request.gamma, encrypted, request.context) };
}
export const acceptReissue = (params, pending, answer, context) => finishIssue(params, pending, answer, context);

/** Wire size of a use request, in bytes: 33 a point, 32 a scalar. */
export function requestBytes(request) {
  const points = 2 + HIDDEN.length + 1 + 2 * (HIDDEN.length + 1) + 1 + (request.D?.length ?? 0);
  return 32 + 33 * points + proofBytes(request.proof);
}
export const answerBytes = (answer) => 33 * 3 + 32 * 4 + proofBytes(answer.proof);
export const requestKey = (request) => hex(sha256(encode(request.Ua), encode(request.CUp), request.context));
export const shortId = (id) => id.toString(16).padStart(64, "0").slice(0, 12);
