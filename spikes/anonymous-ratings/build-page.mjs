// Builds one HTML page that steps through trace.json: node build-page.mjs <output.html>
import { readFileSync, writeFileSync } from "node:fs";
import { replay, squareOf } from "../../relay/public/chess.js";

const trace = JSON.parse(readFileSync(new URL("./trace.json", import.meta.url)));
for (const step of trace.steps) {
  if (!step.moves) continue;
  const legal = step.illegal ? step.moves.slice(0, -1) : step.moves;
  const game = replay(legal);
  step.board = game.plies[game.plies.length - 1].pos.board.map((p) => p || ".").join("");
  step.san = game.plies.slice(1).map((p) => p.san);
  const mark = step.illegal ?? step.struck;
  if (mark) step.mark = [squareOf(mark.slice(0, 2)), squareOf(mark.slice(2, 4))];
}

const page = String.raw`<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Anonymous ratings proof of concept</title>
<link rel="preconnect" href="https://fonts.googleapis.com">
<link href="https://fonts.googleapis.com/css2?family=IBM+Plex+Mono:wght@400;500&family=IBM+Plex+Sans:wght@400;500;600&family=IBM+Plex+Serif:wght@500&display=swap" rel="stylesheet">
<style>
/* Layout idea: a ledger. Left, the 14 steps of one run; right, the step in three columns:
   what the clients hold, what the Relay learned, and the Position. Tables below for the rest. */
:root {
  --paper: #f6f5f1; --panel: #ffffff; --ink: #1b2330; --muted: #5b6676; --rule: #d9d6cd;
  --accent: #1f4e8c; --hidden: #0f6e63; --hidden-bg: #e3f1ee; --seen: #8a5a00; --seen-bg: #f7ecd4;
  --bad: #a3271f; --bad-bg: #f8e4e1; --ok: #1d6b34; --sq-light: #ece9df; --sq-dark: #b9b3a2;
  --display: "IBM Plex Serif", Georgia, serif; --body: "IBM Plex Sans", system-ui, sans-serif;
  --mono: "IBM Plex Mono", ui-monospace, Menlo, monospace;
}
@media (prefers-color-scheme: dark) { :root:not([data-theme="light"]) {
  --paper: #14181f; --panel: #1c222c; --ink: #e7eaf0; --muted: #9aa5b5; --rule: #313a48;
  --accent: #8db7f0; --hidden: #6fd0c2; --hidden-bg: #16332f; --seen: #e5b85c; --seen-bg: #3a2d10;
  --bad: #f0958c; --bad-bg: #40201d; --ok: #7fcf96; --sq-light: #46505f; --sq-dark: #2a323e; color-scheme: dark; } }
:root[data-theme="dark"] {
  --paper: #14181f; --panel: #1c222c; --ink: #e7eaf0; --muted: #9aa5b5; --rule: #313a48;
  --accent: #8db7f0; --hidden: #6fd0c2; --hidden-bg: #16332f; --seen: #e5b85c; --seen-bg: #3a2d10;
  --bad: #f0958c; --bad-bg: #40201d; --ok: #7fcf96; --sq-light: #46505f; --sq-dark: #2a323e; color-scheme: dark; }
* { box-sizing: border-box; }
body { margin: 0; background: var(--paper); color: var(--ink); font: 16px/1.5 var(--body); }
main { max-width: 1100px; margin: 0 auto; padding: 28px 20px 60px; display: grid; gap: 28px; }
h1 { font: 500 30px/1.2 var(--display); margin: 0 0 8px; text-wrap: balance; }
h2 { font: 600 13px/1.3 var(--body); letter-spacing: .06em; text-transform: uppercase; color: var(--muted); margin: 0 0 10px; }
p { margin: 0; max-width: 68ch; }
.lede { color: var(--muted); }
.note { font-size: 14px; color: var(--muted); }
code, .mono { font-family: var(--mono); font-size: .9em; }
.figures { display: grid; grid-template-columns: repeat(auto-fit, minmax(190px, 1fr)); gap: 12px; }
.figure { background: var(--panel); border: 1px solid var(--rule); border-radius: 6px; padding: 12px 14px; }
.figure b { display: block; font: 500 24px/1.2 var(--mono); font-variant-numeric: tabular-nums; }
.figure span { font-size: 13px; color: var(--muted); }
.run { display: grid; grid-template-columns: 290px 1fr; gap: 16px; align-items: start; }
.steps { list-style: none; margin: 0; padding: 0; display: grid; gap: 2px; }
.steps button { width: 100%; text-align: left; font: inherit; color: inherit; background: none; border: 0; border-left: 3px solid transparent;
  padding: 6px 8px; cursor: pointer; display: grid; grid-template-columns: 22px 1fr; gap: 6px; border-radius: 0 4px 4px 0; }
.steps button:hover { background: var(--panel); }
.steps button:focus-visible { outline: 2px solid var(--accent); outline-offset: 1px; }
.steps button[aria-current="true"] { background: var(--panel); border-left-color: var(--accent); }
.steps .num { font: 400 13px/1.6 var(--mono); color: var(--muted); }
.steps .who { display: block; font-size: 12px; color: var(--muted); }
.steps .t { font-size: 14.5px; line-height: 1.3; }
.detail { background: var(--panel); border: 1px solid var(--rule); border-radius: 6px; padding: 18px; display: grid; gap: 16px; min-width: 0; }
.detail h3 { font: 500 21px/1.25 var(--display); margin: 0; text-wrap: balance; }
.who-chip { display: inline-block; font-size: 12px; font-weight: 600; letter-spacing: .04em; text-transform: uppercase; color: var(--accent); }
.nav { display: flex; gap: 8px; align-items: center; }
.nav button { font: inherit; color: var(--ink); background: var(--paper); border: 1px solid var(--rule); border-radius: 4px; padding: 5px 12px; cursor: pointer; }
.nav button:disabled { opacity: .4; cursor: default; }
.nav button:focus-visible { outline: 2px solid var(--accent); }
.nav span { font-size: 13px; color: var(--muted); }
.cols { display: grid; grid-template-columns: repeat(auto-fit, minmax(230px, 1fr)); gap: 14px; }
.box { border-radius: 6px; padding: 12px; min-width: 0; }
.box.hidden { background: var(--hidden-bg); } .box.hidden h4 { color: var(--hidden); }
.box.seen { background: var(--seen-bg); } .box.seen h4 { color: var(--seen); }
.box h4 { margin: 0 0 8px; font: 600 12px/1.3 var(--body); letter-spacing: .05em; text-transform: uppercase; }
.kv { display: grid; grid-template-columns: auto 1fr; gap: 2px 12px; font-size: 14px; }
.kv dt { color: var(--muted); } .kv dd { margin: 0; font-family: var(--mono); font-variant-numeric: tabular-nums; overflow-wrap: anywhere; }
.seenlist { margin: 0; padding: 0; list-style: none; display: grid; gap: 6px; font-size: 13.5px; }
.seenlist li { display: grid; gap: 1px; padding-bottom: 6px; border-bottom: 1px solid color-mix(in srgb, var(--seen) 25%, transparent); }
.seenlist li:last-child { border-bottom: 0; padding-bottom: 0; }
.seenlist li.new { font-weight: 600; }
.board { display: grid; grid-template-columns: repeat(8, 1fr); width: 100%; max-width: 232px; aspect-ratio: 1; border: 1px solid var(--rule); }
.board div { display: grid; place-items: center; font-size: 21px; line-height: 1; }
.board .l { background: var(--sq-light); } .board .d { background: var(--sq-dark); }
.board .w { color: #fff; text-shadow: 0 0 2px #000, 0 0 1px #000; } .board .b { color: #111; }
.board .mark { outline: 3px solid var(--bad); outline-offset: -3px; }
.san { font: 400 14px/1.5 var(--mono); }
.san s { color: var(--bad); }
.tablewrap { overflow-x: auto; background: var(--panel); border: 1px solid var(--rule); border-radius: 6px; }
table { border-collapse: collapse; width: 100%; font-size: 14.5px; }
th, td { text-align: left; padding: 8px 12px; border-bottom: 1px solid var(--rule); vertical-align: top; }
tr:last-child td { border-bottom: 0; }
th { font: 600 12px/1.3 var(--body); letter-spacing: .05em; text-transform: uppercase; color: var(--muted); }
td.num { font-family: var(--mono); font-variant-numeric: tabular-nums; text-align: right; white-space: nowrap; }
th.num { text-align: right; }
.pill { display: inline-block; font-size: 12px; font-weight: 600; padding: 1px 8px; border-radius: 99px; white-space: nowrap; }
.pill.refused { background: var(--bad-bg); color: var(--bad); } .pill.same { background: var(--hidden-bg); color: var(--ok); }
.limits { display: grid; gap: 6px; padding-left: 18px; margin: 0; max-width: 70ch; }
@media (max-width: 760px) { .run { grid-template-columns: 1fr; } .steps { grid-template-columns: 1fr; max-height: 240px; overflow-y: auto; border: 1px solid var(--rule); border-radius: 6px; } }
@media (prefers-reduced-motion: no-preference) { .steps button { transition: background .12s; } }
</style>
</head>
<body>
<main>
  <header>
    <h1>Anonymous ratings proof of concept</h1>
    <p class="lede">One rated Game, run on 2026-12-06 in a single process: a client that follows the rules against one that does not, through a Relay that holds no chess rules and never sees a rating. It goes with <code>docs/design/anonymous-ratings.md</code> in the light-chess repository. It is an experiment, not reviewed, and not for real use.</p>
  </header>

  <section class="figures" id="figures"></section>

  <section>
    <h2>The run, step by step</h2>
    <div class="run">
      <ol class="steps" id="steps"></ol>
      <article class="detail" id="detail" aria-live="polite"></article>
    </div>
  </section>

  <section>
    <h2>Six ways to cheat, tried in the same run</h2>
    <div class="tablewrap"><table id="attacks"><thead><tr><th>What was tried</th><th>Outcome</th><th>Why</th></tr></thead><tbody></tbody></table></div>
  </section>

  <section>
    <h2>What it cost</h2>
    <div class="tablewrap"><table id="costs"><thead><tr><th>Operation</th><th>Who does it</th><th class="num">Time</th><th class="num">Point multiplications</th></tr></thead><tbody></tbody></table></div>
    <p class="note" id="costnote" style="margin-top:10px"></p>
  </section>

  <section>
    <h2>What this does not show</h2>
    <ul class="limits">
      <li>Nothing ran on an LP3, in a browser client, or inside Cloudflare Workers. The times are from Node on a Mac.</li>
      <li>No effort went into speed: no combined multiplications and no precomputed tables.</li>
      <li>The protocol has no security proof, and the code is not constant time.</li>
      <li>Starting over with a new credential, and one person playing two credentials against each other, are not prevented by this design.</li>
      <li>The Relay's storage, retries after a crash, and recovery from a seed are not built.</li>
    </ul>
  </section>
</main>
<script>
const T = __TRACE__;
const el = (tag, cls, text) => { const e = document.createElement(tag); if (cls) e.className = cls; if (text !== undefined) e.textContent = text; return e; };
const GLYPH = { K: "♚", Q: "♛", R: "♜", B: "♝", N: "♞", P: "♟" };

const f = document.getElementById("figures");
[[T.final.lp3.rating, "rule-following client's hidden rating at the end (started at " + T.start + ")"],
 [T.final.web.rating, "other client's hidden rating at the end"],
 [T.final.web.against, "dispute decided against the other client, counted in its credential"],
 ["0", "ratings the Relay saw at any point"],
 [T.attacks.filter(a => a.refused).length + " of " + T.attacks.length, "cheating attempts refused; the other was a retry and got its first answer"]]
  .forEach(([n, label]) => { const d = el("div", "figure"); d.append(el("b", "", String(n)), el("span", "", label)); f.append(d); });

const list = document.getElementById("steps"), detail = document.getElementById("detail");
let current = 0;
T.steps.forEach((s, i) => {
  const li = el("li"), b = el("button");
  b.type = "button";
  const t = el("span", "t"); t.append(el("span", "who", s.actor), document.createTextNode(s.title));
  b.append(el("span", "num", String(s.n)), t);
  b.addEventListener("click", () => show(i));
  li.append(b); list.append(li);
});

function hiddenAt(i) { for (let j = i; j >= 0; j--) if (T.steps[j].hidden) return T.steps[j].hidden; return null; }
function seenUpTo(i) { return T.steps.slice(0, i + 1).filter(s => s.relaySees).map(s => ({ ...s.relaySees, at: s.n, who: s.actor })); }
function boardAt(i) { for (let j = i; j >= 0; j--) if (T.steps[j].board) return T.steps[j]; return null; }

function show(i) {
  current = i;
  const s = T.steps[i];
  [...list.querySelectorAll("button")].forEach((b, j) => b.setAttribute("aria-current", j === i ? "true" : "false"));
  detail.replaceChildren();
  const head = el("div"); head.append(el("span", "who-chip", s.actor), el("h3", "", s.title));
  const body = el("p", "", s.detail);
  const cols = el("div", "cols");

  const h = hiddenAt(i), hb = el("div", "box hidden");
  hb.append(el("h4", "", "Held only by the clients"));
  if (h) {
    const dl = el("dl", "kv");
    [["LP3 client's rating", h.lp3], ["web client's rating", h.web]].forEach(([k, v]) => dl.append(el("dt", "", k), el("dd", "", String(v))));
    hb.append(dl);
    if (s.bytes) hb.append(el("p", "note", "This request: " + s.bytes.toLocaleString("en") + " bytes."));
  } else hb.append(el("p", "note", "No credential yet."));
  cols.append(hb);

  const seen = seenUpTo(i), sb = el("div", "box seen");
  sb.append(el("h4", "", "Learned by the Relay so far"));
  if (seen.length) {
    const ul = el("ul", "seenlist");
    seen.forEach(r => {
      const li = el("li", r.at === s.n ? "new" : "");
      li.append(el("span", "", r.what + " (" + r.who + ")"),
        el("span", "mono", "id " + r.id + "…  tag " + r.tag + "…"),
        el("span", "", "range " + r.range + " · added " + (r.added > 0 ? "+" : "") + r.added));
      ul.append(li);
    });
    sb.append(ul);
  } else sb.append(el("p", "note", "Nothing about any rating."));
  cols.append(sb);

  const g = boardAt(i);
  if (g) {
    const gb = el("div", "box"); gb.style.border = "1px solid var(--rule)";
    gb.append(el("h4", "", "The Position"));
    const board = el("div", "board");
    for (let rank = 7; rank >= 0; rank--) for (let file = 0; file < 8; file++) {
      const sq = rank * 8 + file, p = g.board[sq];
      const d = el("div", ((rank + file) % 2 ? "l" : "d") + (p !== "." ? (p === p.toUpperCase() ? " w" : " b") : "") + (g === s && s.illegal && s.mark?.includes(sq) ? " mark" : ""));
      if (p !== ".") d.textContent = GLYPH[p.toUpperCase()];
      board.append(d);
    }
    const san = el("p", "san");
    g.san.forEach((m, k) => san.append(document.createTextNode((k % 2 === 0 ? (k / 2 + 1) + ". " : "") + m + " ")));
    if (g === s && s.illegal) { const x = el("s", "", s.illegal); san.append(x, document.createTextNode(" (not legal)")); }
    gb.append(board, san);
    if (s.ms !== undefined) gb.append(el("p", "note", "The referee took " + (s.ms < 1 ? "under 1" : s.ms.toFixed(1)) + " ms."));
    cols.append(gb);
  }

  const nav = el("div", "nav"), prev = el("button", "", "Previous"), next = el("button", "", "Next");
  prev.type = next.type = "button"; prev.disabled = i === 0; next.disabled = i === T.steps.length - 1;
  prev.addEventListener("click", () => show(i - 1)); next.addEventListener("click", () => show(i + 1));
  nav.append(prev, next, el("span", "", "Step " + s.n + " of " + T.steps.length + ". The arrow keys also work."));
  detail.append(head, body, cols, nav);
}
document.addEventListener("keydown", (e) => {
  if (e.target.closest("input, textarea")) return;
  if (e.key === "ArrowRight" && current < T.steps.length - 1) show(current + 1);
  if (e.key === "ArrowLeft" && current > 0) show(current - 1);
});
show(9);

const at = document.querySelector("#attacks tbody");
T.attacks.forEach(a => {
  const tr = el("tr"), td = el("td");
  td.append(el("span", "pill " + (a.refused ? "refused" : "same"), a.refused ? "Refused" : "Same answer"));
  tr.append(el("td", "", a.title), td, el("td", "", a.why.charAt(0).toUpperCase() + a.why.slice(1) + "."));
  at.append(tr);
});

const ct = document.querySelector("#costs tbody");
T.costs.forEach(c => { const tr = el("tr"); tr.append(el("td", "", c.label), el("td", "", c.who), el("td", "num", c.ms.toFixed(1) + " ms"), el("td", "num", String(c.mults))); ct.append(tr); });
const relayTicket = T.costs.filter(c => c.who === "Relay" && c.label.startsWith("Ticket")).reduce((a, c) => a + c.ms, 0);
document.getElementById("costnote").textContent =
  "Measured with " + T.where + ". The Relay's part of one Ticket is about " + Math.round(relayTicket) + " ms of CPU here. A request on the Workers Free plan gets 10 ms, so this would need a paid plan or a much cheaper proof. Sizes: a Ticket's request is " +
  T.bytes.ticketRequest.toLocaleString("en") + " bytes, an end-of-Game request " + T.bytes.endRequest.toLocaleString("en") + ", an answer " + T.bytes.answer + ". The referee's ruling on one Move and its replay of the Game each took under 1 ms.";
</script>
</body>
</html>
`;
const out = process.argv[2];
if (!out) throw new Error("usage: node build-page.mjs <output.html>");
writeFileSync(out, page.replace("__TRACE__", () => JSON.stringify(trace)));
console.log("wrote", out);
