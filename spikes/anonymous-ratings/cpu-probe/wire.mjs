// JSON form of the spike's credential objects: points as compressed hex, scalars as hex.
import { Point } from "../sigma.mjs";

const isPoint = (v) => v instanceof Point;
export function toWire(v) {
  if (typeof v === "bigint") return { s: v.toString(16) };
  if (isPoint(v)) return { p: v.equals(Point.ZERO) ? "00" : v.toHex(true) };
  if (Array.isArray(v)) return v.map(toWire);
  if (v && typeof v === "object") return Object.fromEntries(Object.entries(v).map(([k, x]) => [k, toWire(x)]));
  return v;
}
export function fromWire(v) {
  if (Array.isArray(v)) return v.map(fromWire);
  if (v && typeof v === "object") {
    if (typeof v.s === "string" && Object.keys(v).length === 1) return BigInt("0x" + v.s);
    if (typeof v.p === "string" && Object.keys(v).length === 1) return v.p === "00" ? Point.ZERO : Point.fromHex(v.p);
    return Object.fromEntries(Object.entries(v).map(([k, x]) => [k, fromWire(x)]));
  }
  return v;
}
