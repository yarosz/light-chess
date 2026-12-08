// Drives the probe Worker from outside, one request at a time, and writes what each request got.
//
//   node campaign.mjs <base url> [runs=50] [case regex]   every case [runs] times -> results.json
//   node campaign.mjs <base url> drain [gap seconds=15]    Worker Tickets back to back until five
//                                                          refusals, then one every [gap] seconds
//
// The CPU time of each invocation is Cloudflare's to report, not this script's: see README.md.
import { writeFileSync } from "node:fs";

const [base, mode = "50", arg] = process.argv.slice(2);
const LOOP_PER_MS = 570_000; // busy-loop iterations per CPU millisecond, measured on Cloudflare 2026-12-08

async function hit(path, tag) {
  const res = await fetch(`${base}${path}${path.includes("?") ? "&" : "?"}c=${tag}`);
  const text = await res.text();
  if (res.status === 200 && text.includes('"where"')) return { kind: "ok", status: 200, text };
  const code = text.match(/error code:?\s*(?:<[^>]*>\s*)*(1\d{3})/i)?.[1];
  return { kind: code ? `cf ${code}` : `http ${res.status}`, status: res.status, text: text.slice(0, 200) };
}

const cases = ["d", "w"].flatMap((where) => [
  ...[20, 50, 100, 200, 500].map((ms) => ({ name: `${where}/burn${ms}`, path: `/${where}/burn?n=${ms * LOOP_PER_MS}` })),
  { name: `${where}/ticket`, path: `/${where}/ticket` },
  { name: `${where}/end`, path: `/${where}/end` },
]);

if (mode === "drain") {
  const gap = Number(arg ?? 15), seen = [];
  let refusedInARow = 0;
  while (refusedInARow < 5 && seen.length < 400) {
    const { kind } = await hit("/w/ticket", `drain-${seen.length}-${Date.now()}`);
    seen.push(kind);
    refusedInARow = kind === "ok" ? 0 : refusedInARow + 1;
  }
  console.log(`back to back: ${seen.join(" ")}`);
  for (let i = 0; i < 16; i++) {
    await new Promise((r) => setTimeout(r, gap * 1000));
    console.log(`after ${(i + 1) * gap} s: ${(await hit("/w/ticket", `sparse-${i}-${Date.now()}`)).kind}`);
  }
} else {
  const runs = Number(mode), only = arg ? new RegExp(arg) : null, results = [];
  for (const c of cases.filter((c) => !only || only.test(c.name))) {
    const start = new Date().toISOString(), tally = {};
    for (let i = 0; i < runs; i++) {
      const tag = `${c.name.replace("/", "-")}-${i}-${Date.now()}`;
      const out = await hit(c.path, tag);
      tally[out.kind] = (tally[out.kind] ?? 0) + 1;
      results.push({ case: c.name, tag, kind: out.kind });
    }
    results.push({ case: c.name, window: { start, end: new Date().toISOString() } });
    console.log(c.name.padEnd(12), JSON.stringify(tally));
  }
  writeFileSync("results.json", JSON.stringify(results, null, 1));
}
