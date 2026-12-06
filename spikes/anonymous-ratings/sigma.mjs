// Group helpers and one proof: knowledge of scalars that satisfy a list of linear equations over
// P-256 points. Proof of concept only: not constant time, not reviewed, not for use.
import { p256, p256_hasher } from "@noble/curves/nist.js";
import { createHash, randomBytes } from "node:crypto";

export const Point = p256.Point;
export const ORDER = Point.Fn.ORDER;
export const G = Point.BASE;
export const ZERO = Point.ZERO;

export const counters = { mults: 0 };

export const mod = (a) => ((a % ORDER) + ORDER) % ORDER;
export const randomScalar = () => mod(BigInt("0x" + randomBytes(48).toString("hex")) % (ORDER - 1n)) + 1n;

/** [scalar] times [point]; counts every multiplication so the cost of a proof can be reported. */
export function mul(point, scalar) {
  const s = mod(scalar);
  if (s === 0n || point.equals(ZERO)) return ZERO;
  counters.mults += 1;
  if (counters.onMul) counters.onMul(point, s);
  return point.multiply(s);
}
export const add = (...points) => points.reduce((sum, p) => sum.add(p), ZERO);
export const sub = (a, b) => a.add(b.negate());

export const encode = (point) => (point.equals(ZERO) ? new Uint8Array([0]) : point.toBytes(true));
export const hex = (bytes) => Buffer.from(bytes).toString("hex");
export const sha256 = (...parts) => {
  const h = createHash("sha256");
  for (const part of parts) h.update(typeof part === "string" ? Buffer.from(part) : part);
  return h.digest();
};

/** A point nobody knows the discrete logarithm of, from a label (RFC 9380 hash-to-curve). */
export function pointFrom(label) {
  const p = p256_hasher.hashToCurve(Buffer.from(label), { DST: "light-chess-spike-anonymous-ratings" });
  return typeof p.toAffine === "function" && !(p instanceof Point) ? Point.fromAffine(p.toAffine()) : p;
}
export const H = pointFrom("generator H");

function challenge(context, equations, commitments) {
  const h = createHash("sha256");
  h.update(Buffer.from(context));
  for (const [i, eq] of equations.entries()) {
    h.update(encode(eq.point));
    for (const [name, base] of eq.terms) {
      h.update(Buffer.from(name));
      h.update(encode(base));
    }
    h.update(encode(commitments[i]));
  }
  return mod(BigInt("0x" + h.digest("hex")));
}

/**
 * Proves knowledge of [witness] (name -> scalar) such that every equation holds:
 * eq.point = sum over eq.terms of witness[name] * base. Fiat-Shamir over [context].
 */
export function prove(context, equations, witness) {
  const nonces = {};
  for (const eq of equations) for (const [name] of eq.terms) nonces[name] ??= randomScalar();
  const commitments = equations.map((eq) => add(...eq.terms.map(([name, base]) => mul(base, nonces[name]))));
  const c = challenge(context, equations, commitments);
  const responses = {};
  for (const name of Object.keys(nonces)) {
    if (witness[name] === undefined) throw new Error("no witness for " + name);
    responses[name] = mod(nonces[name] + c * witness[name]);
  }
  return { c, responses };
}

export function verify(context, equations, proof) {
  for (const eq of equations) for (const [name] of eq.terms) if (proof.responses[name] === undefined) return false;
  const commitments = equations.map((eq) =>
    sub(add(...eq.terms.map(([name, base]) => mul(base, proof.responses[name]))), mul(eq.point, proof.c)));
  return challenge(context, equations, commitments) === proof.c;
}

/** Bytes a proof would take on the wire: 32 for the challenge and for each response. */
export const proofBytes = (proof) => 32 * (1 + Object.keys(proof.responses).length);
