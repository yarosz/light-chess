// The same work in the Worker (/w/...) and in a SQLite-backed Durable Object (/d/...): a busy loop,
// point multiplications, and the Relay's part of a Ticket and of the end of a Game.
import { DurableObject } from "cloudflare:workers";
import * as kvac from "../kvac.mjs";
import { counters, mod, pointFrom, randomScalar } from "../sigma.mjs";
import { fromWire } from "./wire.mjs";
import fixtures from "./fixtures.json";

function burn(iters) {
  let x = 0x9e3779b9 | 0;
  for (let i = 0; i < iters; i++) { x ^= x << 13; x ^= x >>> 17; x ^= x << 5; }
  return x;
}

const CASES = {
  burn: (q) => ({ x: burn(Number(q.get("n"))) }),
  mults: (q) => {
    const fx = fromWire(fixtures);
    let p = fx.key.params.Cx0;
    for (let i = 0; i < Number(q.get("n")); i++) p = p.multiply(randomScalar());
    return { last: p.toHex(true).slice(0, 8) };
  },
  ticket: () => {
    const fx = fromWire(fixtures), base = pointFrom("seat|" + fx.seat);
    const ok = kvac.checkUse(fx.key, fx.ticket, base);
    const answer = ok && kvac.reissue(fx.key, fx.ticket, { r: mod(-32n) });
    return { verified: ok, issued: !!answer };
  },
  end: () => {
    const fx = fromWire(fixtures), base = pointFrom("seat|" + fx.seat);
    const ok = kvac.checkUse(fx.key, fx.end, base);
    const answer = ok && kvac.reissue(fx.key, fx.end, { r: 40n, n: 1n, q: 0n });
    return { verified: ok, issued: !!answer };
  },
};

function run(where, url) {
  const name = url.pathname.split("/")[2];
  const c = CASES[name];
  if (!c) return Response.json({ error: "no such case" }, { status: 404 });
  const before = counters.mults;
  const result = c(url.searchParams);
  return Response.json({ where, case: name, mults: counters.mults - before, ...result });
}

export class Probe extends DurableObject {
  async fetch(request) { return run("do", new URL(request.url)); }
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (url.pathname.startsWith("/w/")) return run("worker", url);
    if (url.pathname.startsWith("/d/")) {
      const stub = env.PROBE.get(env.PROBE.idFromName("probe"));
      try { return await stub.fetch(request); }
      catch (e) { return Response.json({ where: "do", error: String(e && e.message || e) }, { status: 502 }); }
    }
    return Response.json({ error: "not found" }, { status: 404 });
  },
};
