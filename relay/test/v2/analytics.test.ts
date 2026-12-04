// v2 section 7: Analytics Engine. One data point per request and per event, never an identifier,
// the daily Matchmaker summary, and a failed write that costs no request.
import { createScheduledController, env, runInDurableObject } from "cloudflare:test";
import { afterEach, describe, expect, it, vi } from "vitest";
import worker from "../../src/index";
import { newToken, sha256Hex } from "../../src/secrets";
import { call, freshIp } from "../helpers";
import { append2, create2, events2, matchmaker, play2, redeem2, resetMatchmaker, tc, utc } from "./helpers";

const record = () => vi.spyOn(env.ANALYTICS!, "writeDataPoint");

afterEach(() => vi.restoreAllMocks());

describe("request data points", () => {
  it("carry the major, a fixed route name and the status class", async () => {
    const spy = record();
    await call("GET", "/health");
    await call("GET", "/v1/nope");
    await call("GET", "/v3/games");
    await call("GET", "/v2/log");
    await call("GET", "/v2/match", { secret: newToken() });
    await call("POST", "/v1/games", { ip: freshIp(), body: { v: "1.0", side: "white", daysPerMove: 3 } });
    const requests = spy.mock.calls.map(([p]) => p!).filter((p) => p.blobs!.length === 3);
    expect(requests).toEqual([
      { blobs: ["-", "health", "2xx"], doubles: [1], indexes: ["health"] },
      { blobs: ["v1", "unknown", "4xx"], doubles: [1], indexes: ["unknown"] },
      { blobs: ["-", "unknown", "4xx"], doubles: [1], indexes: ["unknown"] },
      { blobs: ["v2", "log_index", "2xx"], doubles: [1], indexes: ["log_index"] },
      { blobs: ["v2", "match_read", "4xx"], doubles: [1], indexes: ["match_read"] },
      { blobs: ["v1", "games_create", "2xx"], doubles: [1], indexes: ["games_create"] },
    ]);
    expect(spy.mock.calls.map(([p]) => p!).filter((p) => p.blobs!.length === 1)).toEqual([
      { blobs: ["game_created"], doubles: [1], indexes: ["game_created"] },
    ]);
  });

  it("never carry an address, a Seat, a Game, an invite, a Ticket or a contact", async () => {
    const spy = record();
    const ip = freshIp();
    const created = await create2();
    const joiner = newToken();
    await call("POST", `/v2/invites/${created.inviteCode}/redeem`, { ip, body: { v: "2.0", seatSecret: joiner } });
    const game = { gameId: created.gameId, white: created.seatSecret, black: joiner };
    const contact = newToken();
    await append2(game.gameId, game.white, { seq: 1, ply: 0, kind: "contactOffer", contact });
    await append2(game.gameId, game.white, { seq: 2, ply: 1, kind: "move", uci: "e2e4" });
    await append2(game.gameId, game.black, { seq: 3, ply: 1, kind: "resign" });
    await events2(game.gameId, game.black);
    const ticketA = newToken();
    const ticketB = newToken();
    await call("POST", "/v2/match", { ip, body: { v: "2.0", timeControl: tc(1), seatSecret: ticketA } });
    const matched = await call("POST", "/v2/match", { ip, body: { v: "2.0", timeControl: tc(1), seatSecret: ticketB } });
    const inviteId = "ab".repeat(32);
    await call("PUT", `/v2/contact-invites/${inviteId}`, { ip, body: { v: "2.0", side: "white", timeControl: tc(3), seatSecret: newToken() } });

    const secrets = [created.seatSecret, joiner, contact, ticketA, ticketB];
    const forbidden = [
      ip,
      created.gameId,
      matched.json.gameId,
      created.inviteCode,
      created.inviteCode.replace("-", ""),
      inviteId,
      await sha256Hex(created.gameId),
      ...secrets,
      ...(await Promise.all(secrets.map(sha256Hex))),
    ];
    const written = spy.mock.calls.map(([p]) => JSON.stringify(p));
    expect(written.length).toBeGreaterThan(10);
    for (const point of written) for (const id of forbidden) expect(point).not.toContain(id);
    const events = spy.mock.calls.map(([p]) => p!).filter((p) => p.blobs!.length === 1).map((p) => p.blobs![0]);
    expect(events).toEqual(["game_created", "invite_redeemed", "game_ended:resignation", "match_waiting", "match_paired", "game_created", "game_created"]);
  });

  it("are written for each Game's end, by reason", async () => {
    const spy = record();
    const created = await create2();
    const secret = newToken();
    await redeem2(created.inviteCode, secret);
    await play2({ gameId: created.gameId, white: created.seatSecret, black: secret }, ["f2f3", "e7e5", "g2g4", "d8h4"], { end: true, result: "0-1" });
    expect(spy.mock.calls.map(([p]) => p!.blobs![0])).toContain("game_ended:final-move");
  });
});

describe("a failed write", () => {
  it("never fails the request", async () => {
    vi.spyOn(env.ANALYTICS!, "writeDataPoint").mockImplementation(() => {
      throw new Error("Analytics Engine is down");
    });
    expect((await call("GET", "/health")).status).toBe(200);
    const created = await create2();
    expect(created.gameId).toMatch(/^[0-9a-f]{64}$/);
  });
});

describe("the daily Matchmaker summary", () => {
  it("writes the day's Tickets, sources and top share, then deletes the counts and the salt", async () => {
    await resetMatchmaker();
    const busy = freshIp();
    for (const [ip, days] of [[busy, 1], [busy, 3], [busy, 7], [freshIp(), 7]] as const) {
      await call("POST", "/v2/match", { ip, body: { v: "2.0", timeControl: tc(days), seatSecret: newToken() } });
    }
    const salted = await runInDurableObject(matchmaker(), (_i, state) => ({
      salts: state.storage.sql.exec("SELECT 1 FROM salt").toArray().length,
      sources: state.storage.sql.exec<{ source: string }>("SELECT source FROM sources").toArray().map((r) => r.source),
    }));
    expect(salted.salts).toBe(1);
    expect(salted.sources).toHaveLength(2);
    for (const source of salted.sources) expect(source).toMatch(/^[0-9a-f]{64}$/);

    const spy = record();
    await worker.scheduled(createScheduledController({ cron: "5 0 * * *", scheduledTime: utc("2026-12-05T00:05:00Z") }), env);
    expect(spy.mock.calls.map(([p]) => p!).filter((p) => p.blobs![0] === "matchmaker_daily")).toEqual([
      { blobs: ["matchmaker_daily", "2026-12-04"], doubles: [4, 2, 0.75], indexes: ["matchmaker_daily"] },
    ]);
    const after = await runInDurableObject(matchmaker(), (_i, state) => ({
      salts: state.storage.sql.exec("SELECT 1 FROM salt").toArray().length,
      sources: state.storage.sql.exec("SELECT 1 FROM sources").toArray().length,
    }));
    expect(after).toEqual({ salts: 0, sources: 0 });
    // A day with no Tickets writes zeros.
    spy.mockClear();
    expect(await matchmaker().summarize("2026-12-05")).toEqual({ tickets: 0, sources: 0, topShare: 0 });
  });

  it("is written beside one log_day_sealed event per day sealed", async () => {
    const spy = record();
    await runInDurableObject(env.PUBLIC_LOG.getByName("log"), (_i, state) => {
      for (const table of ["entries", "days", "log_meta"]) state.storage.sql.exec(`DELETE FROM ${table}`);
      state.storage.sql.exec("INSERT INTO log_meta (key, value) VALUES ('first', '2026-12-05')");
    });
    await worker.scheduled(createScheduledController({ cron: "5 0 * * *", scheduledTime: utc("2026-12-08T00:05:00Z") }), env);
    expect(spy.mock.calls.filter(([p]) => p!.blobs![0] === "log_day_sealed")).toHaveLength(3);
  });
});
