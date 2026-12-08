// Drives the probe Worker from outside, one request at a time, and writes what each request got.
//
//   node campaign.mjs <base url> [runs=50] [case regex]   every case [runs] times -> results.json
//   node campaign.mjs <base url> drain [gap seconds=15]    Worker Tickets back to back until five
//                                                          refusals, then one every [gap] seconds
//
// Each case starts at a clock minute and should end inside it, so Cloudflare's per-minute CPU sum
// for that minute belongs to that case alone (README.md). The Worker cases run after the Durable
// Object cases, so the Worker's slack is spent by the busy loops before its Ticket case runs.
import { writeFileSync } from "node:fs";

const [base, mode = "50", arg] = process.argv.slice(2);
if (!base || (mode !== "drain" && !(Number(mode) > 0))) throw new Error("usage: node campaign.mjs <base url> [runs|drain] [regex|gap]");
const LOOP_PER_MS = 450_000; // busy-loop iterations per CPU millisecond on Cloudflare, 2026-12-08 (burn of 285M took 626 ms)
const MULTS = { ticket: 148, end: 96 };

async function hit(path, tag) {
  const res = await fetch(`${base}${path}${path.includes("?") ? "&" : "?"}c=${tag}`);
  const text = await res.text();
  if (res.status === 200) {
    const body = JSON.parse(text);
    const expected = MULTS[body.case];
    const done = expected === undefined || (body.verified && body.issued && body.mults === expected);
    return { kind: done ? "ok" : "answered, not verified" };
  }
  const code = text.match(/error code:?\s*(?:<[^>]*>\s*)*(1\d{3})/i)?.[1];
  return { kind: code ? `cf ${code}` : `http ${res.status}` };
}

const cases = ["d", "w"].flatMap((where) => [
  ...[20, 50, 100, 200, 500].map((ms) => ({ name: `${where}/burn${ms}`, path: `/${where}/burn?n=${ms * LOOP_PER_MS}` })),
  { name: `${where}/ticket`, path: `/${where}/ticket` },
  { name: `${where}/end`, path: `/${where}/end` },
]);

const nextMinute = () => new Promise((r) => setTimeout(r, 60_000 - (Date.now() % 60_000) + 1000));

if (mode === "drain") {
  const gap = Number(arg ?? 15), seen = [];
  let refusedInARow = 0;
  while (refusedInARow < 5 && seen.length < 400) {
    const { kind } = await hit("/w/ticket", `drain-${seen.length}-${Date.now()}`);
    seen.push(kind);
    refusedInARow = kind === "ok" ? 0 : refusedInARow + 1;
  }
  console.log(`back to back: ${seen.join(", ")}`);
  for (let i = 0; i < 16; i++) {
    await new Promise((r) => setTimeout(r, gap * 1000));
    console.log(`after ${(i + 1) * gap} s: ${(await hit("/w/ticket", `sparse-${i}-${Date.now()}`)).kind}`);
  }
} else {
  const runs = Number(mode), only = arg ? new RegExp(arg) : null, rows = [];
  for (const c of cases.filter((c) => !only || only.test(c.name))) {
    await nextMinute();
    const minute = new Date(Date.now() - (Date.now() % 60_000)).toISOString(), tally = {};
    for (let i = 0; i < runs; i++) {
      const { kind } = await hit(c.path, `${c.name.replace("/", "-")}-${i}-${Date.now()}`);
      tally[kind] = (tally[kind] ?? 0) + 1;
    }
    const ownMinute = Date.now() - Date.parse(minute) < 60_000;
    rows.push({ case: c.name, minute, ownMinute, tally });
    console.log(c.name.padEnd(12), minute, ownMinute ? "" : "(ran past its minute)", JSON.stringify(tally));
  }
  writeFileSync(new URL("./results.json", import.meta.url), JSON.stringify(rows, null, 1));
}
