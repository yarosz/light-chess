# Losing on time: the Relay decides time, never Results

Supersedes R3 (late Moves are accepted; a Game is lost on time only through a claim) for v2 Games
only. v1 Games keep the claim and R3. Amends ADR 0002's "timeouts computed from the Relay's
timestamps": in a v2 Game the Relay decides that a Deadline has passed, and each phone derives the
Result from that fact. ADR 0002's core stands: the Relay knows no chess and writes no Result. Amends
V4 (FIDE 6.9: a claimant with only a king draws) for v2 Games: the side that ran out loses whatever
the other side has left (PV15).

In protocol v2 a Game ends for both players when the side to move's **Deadline** passes, and that
side loses on time. Nobody claims (the owner's option B, LEDGER.md "Time running out",
2026-12-04). The Relay is the authority on time and on nothing else:

- The Deadline is the latest Move's `serverTime` (or the Game's start) plus the Time Control's days,
  plus any Outage Grace.
- The Relay checks the Deadline when a request arrives. An append at or after it gets
  `409 time_up`, with the Deadline and the side that ran out, and the Relay closes the Game's log
  with `ended: { reason: "time", side }`.
- A read after the Deadline closes the Game the same way. So does the Game Durable Object's alarm,
  set at the Deadline, so an abandoned Game ends with no request at all. The alarm and the close on
  a read depart from LEDGER.md "Time running out" ("a check when the request arrives, no timer"):
  an abandoned Game must end and enter the Public Log without any request (PV29). The check on
  arrival is unchanged.
- Both phones derive the Result from `ended`: the side that ran out loses. The Relay never looks at
  a Position and never writes a Result.

**Outage Grace.** A scheduled trigger records a **Heartbeat** every 5 minutes in the `Heartbeat`
Durable Object. Two consecutive beats more than 15 minutes apart are a gap. A Deadline is extended
by the length of every gap that overlaps the turn or the 6 hours after the Deadline, computed to a
fixed point, since an extension can bring another gap into range. If the latest beat is more than 15
minutes old when a time decision is due, the scheduler itself may be down, so the Relay treats the
Deadline as not passed and looks again 15 minutes later. An outage of the Relay or its scheduler
therefore never loses a Game. A phone that can't reach the Relay shows that, never a loss.

**Typed Time Control.** v2 replaces Days per Move with a Time Control,
`{ "kind": "correspondence", "days": 1 | 3 | 7 }`. The shape
`{ "kind": "live", "base", "increment" }` is reserved: the 2.0 Relay refuses it with
`400 unsupported_time_control`, and a phone refuses any kind it doesn't know. Live play is not
planned. If it comes, the same split holds: a live Game's side running out of time would be a
`time_up` fact from the Game's alarm, and the phones would still derive the Result. The Public Log
never carries per-Move timing for any kind.

## Considered Options

- Keep the claim (R3): a Game whose side to move stops playing stays open until the other player
  taps a claim, and a late Move still counts until then, so the Deadline is not a deadline. An
  abandoned Game holds both Seats until someone acts. With Find an opponent, losing on time is also
  what clears abandoned Games (LEDGER.md "Strangers").
- A claim that the Relay enforces automatically after a grace period: still two steps for one
  fact, and the late side can still move inside the grace.
- Phones decide time from their own clocks: two phones can disagree, and C2 already rules that
  timeouts come from the Relay's stamps.
- The Relay derives the Result: it would need chess rules, which ADR 0002 rejected. Losing on time
  needs no chess: the side to move is known from the ply parity.
- No Outage Grace: an outage of the Relay, or of Cloudflare's scheduler, would make players lose
  Games they could not play.

## Consequences

- v2 has no `claim` kind and no `claim_too_early`. The phone has no "Claim win on time" button for
  v2 Games.
- A Move sent after the Deadline is refused. A phone treats `time_up` on its pending entry as the
  Game's end.
- On a v2 time loss the side that ran out loses whatever material the other side has left. This
  drops V4's FIDE 6.9 lone-king draw for v2 Games, since the Relay can't see material (PV15).
- The Relay runs a Cron Trigger every 5 minutes, and `Heartbeat` keeps 60 days of beats.
- Still open, as LEDGER.md "Time running out" asks: a spot check that the Heartbeat sees real gaps.
- `GET events` returns the extended Deadline once the unextended one has passed, so a phone's Time
  Left can grow once.
