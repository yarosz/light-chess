// Makes one issuer key, one Ticket request and one end-of-Game request with the spike's own client
// code, and writes them as fixtures.json for the probe Worker. Also times the Relay's part in Node.
import { writeFileSync } from "node:fs";
import { performance } from "node:perf_hooks";
import * as kvac from "../kvac.mjs";
import { counters, mod, pointFrom } from "../sigma.mjs";
import { toWire, fromWire } from "./wire.mjs";

const key = kvac.issuerKeygen();
const first = kvac.requestFirst();
const cred = kvac.acceptFirst(key.params, first.pending, kvac.issueFirst(key, first.request, 1500).answer);
const seat = "probe-seat", tagBase = pointFrom("seat|" + seat);
const range = { lo: 1408, bits: 7 };
const ticket = kvac.requestUse(key.params, cred, { context: "ticket|" + seat, tagBase, range }).request;
const end = kvac.requestUse(key.params, cred, { context: "end|" + seat, tagBase }).request;
const fx = { key: toWire(key), ticket: toWire(ticket), end: toWire(end), seat };
writeFileSync(new URL("./fixtures.json", import.meta.url), JSON.stringify(fx));

const back = fromWire(JSON.parse(JSON.stringify(fx)));
const t = (label, fn) => {
  const runs = [];
  let ok, m;
  for (let i = 0; i < 15; i++) { const c = counters.mults, s = performance.now(); ok = fn(); runs.push(performance.now() - s); m = counters.mults - c; }
  runs.sort((a, b) => a - b);
  console.log(label.padEnd(28), "median", runs[7].toFixed(1), "ms", m, "mults", "ok", !!ok);
};
t("ticket check", () => kvac.checkUse(back.key, back.ticket, tagBase));
t("ticket check+issue", () => kvac.checkUse(back.key, back.ticket, tagBase) && kvac.reissue(back.key, back.ticket, { r: mod(-32n) }));
t("end check", () => kvac.checkUse(back.key, back.end, tagBase));
t("end check+issue", () => kvac.checkUse(back.key, back.end, tagBase) && kvac.reissue(back.key, back.end, { r: 40n, n: 1n, q: 0n }));
console.log(process.version, process.arch);
