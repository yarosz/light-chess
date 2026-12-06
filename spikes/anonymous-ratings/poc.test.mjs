import test from "node:test";
import assert from "node:assert/strict";
import { run, K, START } from "./poc.mjs";
import { rules } from "./referee.mjs";
import { startPosition } from "../../relay/public/chess.js";

test("the run ends with the Elo change and every way to cheat refused", () => {
  const { trace } = run();
  assert.deepEqual(trace.final.lp3, { rating: START + K / 2, games: 1, against: 0 });
  assert.deepEqual(trace.final.web, { rating: START - K / 2, games: 1, against: 1 });
  const retry = trace.attacks.find((a) => a.title.includes("retry"));
  assert.equal(retry.refused, false);
  for (const a of trace.attacks) if (a !== retry) assert.equal(a.refused, true, a.title);
  for (const saw of trace.relaySaw) assert.equal(JSON.stringify(saw).includes(String(START)), false, "the Relay saw no rating");
});

test("the referee refuses a dispute over a legal Move, and one with the wrong Position", () => {
  const pos = startPosition();
  const agreed = "not the digest";
  assert.equal(rules.chess.ruleOnMove(pos, agreed, "e2e4").upheld, false);
});
