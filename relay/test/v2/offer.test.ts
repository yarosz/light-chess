// Protocol 2.1, PV51: the Offer. A new Ticket with no partner at its own Time Control is told the
// Time Control of the oldest Ticket waiting at another one, and may accept it with
// POST /v2/match/accept. The waiting phone gets exactly the Game it asked for and is never asked;
// two phones accepting the same Ticket at once get one Game and one offer_gone.
import { runInDurableObject } from "cloudflare:test";
import { beforeEach, describe, expect, it } from "vitest";
import { newToken } from "../../src/secrets";
import { call, freshV6 } from "../helpers";
import { DAY, append2, events2, matchmaker, resetMatchmaker, tc } from "./helpers";

const enter = (seatSecret: string, days = 3, v = "2.0") =>
  call("POST", "/v2/match", { ip: freshV6(), body: { v, timeControl: tc(days), seatSecret } });
const status = (seatSecret: string) => call("GET", "/v2/match", { secret: seatSecret });
const cancel = (seatSecret: string) => call("DELETE", "/v2/match", { secret: seatSecret });
const accept = (seatSecret: string, days: number, v = "2.1") =>
  call("POST", "/v2/match/accept", { secret: seatSecret, body: { v, timeControl: tc(days) } });

const ticketRows = () =>
  runInDurableObject(matchmaker(), (_i, state) => state.storage.sql.exec<{ n: number }>("SELECT COUNT(*) AS n FROM tickets").one().n);

beforeEach(resetMatchmaker);

describe("the Offer on POST /v2/match", () => {
  it("names the Time Control of a Ticket waiting at another one, and nothing else", async () => {
    const waiting = newToken();
    expect((await enter(waiting, 3)).json).toEqual({ status: "waiting", ticketExpiresAt: expect.any(Number) });
    const arriving = await enter(newToken(), 1);
    expect(arriving.status).toBe(200);
    expect(arriving.json).toEqual({ status: "waiting", ticketExpiresAt: expect.any(Number), offer: { timeControl: tc(3) } });
    // The arriving Ticket is opened as usual: a later 1-day Ticket pairs with it.
    expect((await enter(newToken(), 1)).json.status).toBe("matched");
  });

  it("names the oldest Ticket waiting at another Time Control", async () => {
    await enter(newToken(), 7);
    await enter(newToken(), 3);
    expect((await enter(newToken(), 1)).json.offer).toEqual({ timeControl: tc(7) });
  });

  it("is never on GET, so a phone that already waits is never asked", async () => {
    const waiting = newToken();
    await enter(waiting, 3);
    await enter(newToken(), 1);
    expect(await status(waiting).then((r) => r.json)).toEqual({ status: "waiting", ticketExpiresAt: expect.any(Number) });
  });

  it("is on a repeated POST of a waiting Ticket, so a lost answer loses nothing (W9)", async () => {
    const arriving = newToken();
    await enter(newToken(), 3);
    const first = await enter(arriving, 1);
    expect((await enter(arriving, 1)).json).toEqual(first.json);
  });

  it("leaves a 2.0 answer as it was when no other Ticket waits", async () => {
    const res = await enter(newToken(), 3);
    expect(Object.keys(res.json)).toEqual(["status", "ticketExpiresAt"]);
  });
});

describe("POST /v2/match/accept", () => {
  it("takes the waiting Ticket on its Time Control: one Game, one Ticket per Seat", async () => {
    const waiting = newToken();
    const arriving = newToken();
    await enter(waiting, 3);
    await enter(arriving, 1);
    expect(await ticketRows()).toBe(2);

    const taken = await accept(arriving, 3);
    expect(taken.status).toBe(200);
    expect(taken.json).toMatchObject({ status: "matched", timeControl: tc(3) });
    expect(Object.keys(taken.json)).toEqual(["status", "gameId", "side", "timeControl", "startedAt", "serverTime"]);
    expect(await ticketRows()).toBe(2);

    // The waiting phone reads an ordinary match, on the Time Control it asked for.
    const other = await status(waiting);
    expect(other.json).toMatchObject({ status: "matched", gameId: taken.json.gameId, timeControl: tc(3), startedAt: taken.json.startedAt });
    expect([other.json.side, taken.json.side].sort()).toEqual(["black", "white"]);

    // The Game is an ordinary 3-day Game, pinned to the waiting Ticket's v.
    const secrets = { [taken.json.side]: arriving, [other.json.side]: waiting } as Record<"white" | "black", string>;
    const read = await events2(taken.json.gameId, secrets.white);
    expect(read.json).toMatchObject({ v: "2.0", status: "active", timeControl: tc(3), inviteExpiresAt: null });
    expect(read.json.deadline).toBe(read.json.startedAt + 3 * DAY);
    expect((await append2(taken.json.gameId, secrets.white, { seq: 1, ply: 1, kind: "move", uci: "d2d4" })).status).toBe(201);

    // The 1-day Ticket is gone: a new 1-day Ticket waits.
    expect((await enter(newToken(), 1)).json.status).toBe("waiting");
  });

  it("pins the Game to the waiting Ticket's v, whatever the accepting phone speaks", async () => {
    const waiting = newToken();
    const arriving = newToken();
    await enter(waiting, 3, "2.0");
    await enter(arriving, 7, "2.1");
    const taken = await accept(arriving, 3);
    expect((await events2(taken.json.gameId, arriving)).json.v).toBe("2.0");
  });

  it("answers the same Game to a repeat (W9)", async () => {
    const arriving = newToken();
    await enter(newToken(), 3);
    await enter(arriving, 1);
    const first = await accept(arriving, 3);
    const again = await accept(arriving, 3);
    expect(again.status).toBe(200);
    expect(again.json).toMatchObject({ status: "matched", gameId: first.json.gameId, side: first.json.side });
  });

  it("answers offer_gone when the waiting Ticket was matched, cancelled or expired, and the Ticket keeps waiting", async () => {
    const waiting = newToken();
    const arriving = newToken();
    await enter(waiting, 3);
    await enter(arriving, 1);
    await cancel(waiting);
    const gone = await accept(arriving, 3);
    expect([gone.status, gone.json.error.code]).toEqual([409, "offer_gone"]);
    expect((await status(arriving)).json.status).toBe("waiting");
    expect((await enter(newToken(), 1)).json.status).toBe("matched");
  });

  it("takes another Ticket at the same Time Control if the offered one went (first in, first out)", async () => {
    const first = newToken();
    const second = newToken();
    const arriving = newToken();
    await enter(first, 3);
    await enter(arriving, 1);
    await cancel(first);
    await enter(second, 3);
    const taken = await accept(arriving, 3);
    expect(taken.json.status).toBe("matched");
    expect((await status(second)).json.gameId).toBe(taken.json.gameId);
  });

  it("serialises two phones accepting the same Ticket: exactly one wins, the other keeps waiting", async () => {
    for (let round = 0; round < 5; round++) {
      const waiting = newToken();
      const one = newToken();
      const seven = newToken();
      await enter(waiting, 3);
      await enter(one, 1);
      await enter(seven, 7);
      const [a, b] = await Promise.all([accept(one, 3), accept(seven, 3)]);
      const answers = [a, b].map((r) => (r.status === 200 ? r.json.status : r.json.error.code)).sort();
      expect(answers).toEqual(["matched", "offer_gone"]);
      const [winner, loser] = a.status === 200 ? [one, seven] : [seven, one];
      expect((await status(waiting)).json.gameId).toBe((await status(winner)).json.gameId);
      expect((await status(loser)).json.status).toBe("waiting");
      expect(await ticketRows()).toBe(3);
      await resetMatchmaker();
    }
  });

  it("serialises an accept with a cancel of the accepting Ticket: exactly one wins", async () => {
    for (let round = 0; round < 5; round++) {
      const waiting = newToken();
      const arriving = newToken();
      await enter(waiting, 3);
      await enter(arriving, 1);
      const [taken, cancelled] = await Promise.all([accept(arriving, 3), cancel(arriving)]);
      if (cancelled.status === 200) {
        expect(taken.json.error.code).toBe("ticket_not_found");
        expect((await status(waiting)).json.status).toBe("waiting");
      } else {
        expect([taken.json.status, cancelled.json.error.code]).toEqual(["matched", "ticket_matched"]);
        expect(cancelled.json.error.gameId).toBe(taken.json.gameId);
      }
      await resetMatchmaker();
    }
  });

  it("answers ticket_matched with the Game when the Ticket was paired on its own Time Control first", async () => {
    const arriving = newToken();
    await enter(newToken(), 3);
    await enter(arriving, 1);
    const paired = await enter(newToken(), 1);
    const late = await accept(arriving, 3);
    expect(late.status).toBe(409);
    expect(late.json.error).toMatchObject({ code: "ticket_matched", status: "matched", gameId: paired.json.gameId, timeControl: tc(1) });
  });

  it("refuses what isn't an Offer", async () => {
    const arriving = newToken();
    await enter(arriving, 1);
    expect((await accept(newToken(), 3)).json.error.code).toBe("ticket_not_found");
    expect((await accept(arriving, 1)).json.error.code).toBe("bad_request");
    expect((await accept(arriving, 2)).json.error.code).toBe("bad_request");
    expect((await call("POST", "/v2/match/accept", { body: { v: "2.1", timeControl: tc(3) } })).json.error.code).toBe("bad_seat_secret");
    expect((await accept(arriving, 3, "1.0")).json.error.code).toBe("unsupported_version");
    expect((await call("GET", "/v2/match/accept", { secret: arriving })).json.error.code).toBe("method_not_allowed");
    expect((await call("POST", "/v1/match/accept", { secret: arriving, body: { v: "1.0", timeControl: tc(3) } })).json.error.code).toBe("not_found");
    expect((await status(arriving)).json.status).toBe("waiting");
  });
});
