# A Playdate client for ChessFax (plan)

Status: plan. The owner was not available on 2026-12-06, so the coordinator took the recommended
option of each decision at the end of this plan, to be confirmed by the owner (decision log PV56,
reserved for that ruling). The build starts once the owner approves them, phase by phase in draft PRs;
none merges before the owner's review.

ChessFax is built so that any client that passes `protocol/`'s vectors can play at
https://chessfax.com (decision log PV42, relay/README.md "Built to stand alone"). This plan is for a
second client, on Panic's Playdate, that plays Correspondence Games against Light Phone III players
through the same Relay, with protocol v2.0 as docs/protocol.md describes it.

Sources: Panic's "Inside Playdate" for Lua and for C (the 2.6.2 copy installed with the SDK, and the
current one at https://sdk.play.date), the SDK changelog (https://sdk.play.date/changelog/),
`SDK_LICENSE.md`, and help.play.date's pages on sideloading and the Catalog. Section numbers below
are Inside Playdate's. Anything the docs do not say is marked not documented, to be tested in
phase 2.

## Feasibility

### The SDK version

The SDK installed on the build Mac is 2.6.2. It has no network API: no
`playdate.network` in Lua and no `pd_api_network.h` in C. HTTP and TCP arrived in SDK and Playdate
OS 2.7.0 (2025-04-23: "TCP socket and HTTP request support", a permissions manager in Settings,
and Wi-Fi access point emulation in the Simulator). The current SDK is 3.1.2 (2026-09-16), and
the changelogs from 2.7.1 to 3.1.2 fix many networking crashes ("crash when locking a device after
system has run an HTTP query"). The client targets SDK and OS 3.1 or later, so the SDK on the
build Mac must be upgraded before phase 3 (an owner decision below).

### Network

- HTTP and HTTPS. `playdate.network.http.new(server, [port], [usessl], [reason])` (section 7.24;
  `https.new` since 3.1.0). Requests: `get(path, [headers])`, `post(path, [headers], data)`,
  `query(...)`; the response is read with callbacks and `read()`. Up to four connections at once.
  TLS is a flag: certificate checking and the trusted roots are not documented, so the first
  request to chessfax.com (Cloudflare's certificate) is tested on a device in phase 4.
- HTTP methods. Lua has `get`, `post` and `query(path, [headers], data)`, and `query` takes no
  method: Lua can send only GET and POST. The C call `http->query(conn, method, ...)` takes the
  method as a string (C docs, section 7.6). The protocol uses DELETE twice: to cancel an unredeemed
  invite (`DELETE /v2/games/{id}/invite`) and a waiting Ticket (`DELETE /v2/match`). Without
  cancelling, a waiting Ticket could be matched days later into a Game the player has forgotten. The
  plan sends those two requests from a small C function called from Lua (an owner decision below).
- No WebSocket. The live socket (`/v2/games/{id}/live`) is out; the client reads with
  `POST /v2/sync`, which the protocol already offers for this.
- The permission prompt. The first connection to a server pauses the game while the system asks
  the player, showing the game's `reason` string. `playdate.network.http.requestAccess(server, ...)`
  asks ahead of time, for a server and its subdomains. The answer is remembered and can be changed in
  Settings > Permissions (changelog 2.7.4, 3.0.5). The client asks once, for chessfax.com, before
  Play online's first request, with a reason such as "To send and receive your moves through
  chessfax.com". A refusal shows where to change it, never a loss.
- Wi-Fi. Connecting "can take upwards of 10 seconds", and the radio turns off after 30 seconds
  idle (C docs, section 7.6). `getStatus` tells "not connected" from "no access point configured".
  Every request is short and retried; the screen says "Connecting" rather than freezing.
- Plain HTTP to the Simulator's host. `usessl` false gives plain HTTP on port 80 or the port
  given; that the Simulator reaches `127.0.0.1` on the Mac is not documented. The Relay accepts
  plain HTTP only from `localhost`, `127.0.0.1` and `[::1]` (docs/protocol.md "Conventions"), so the
  done bar needs it. Tested first thing in phase 4.

### No background, so no notifications

A Playdate game runs only while it is on screen. The docs have no background execution, push,
notification or scheduled wake. The lifecycle hooks are lock and unlock, sleep on low battery, the
Menu button, and termination (section 7.4); game time does not run while the device is locked
(7.13). So:

- A Move from the other side is seen only when the player opens the game; the client syncs on
  launch, on unlock, and every 60 seconds while it is open.
- Notifications are not possible. "Your move" can only be the first thing the game shows when
  opened.
- With Days per Move of 1, 3 or 7, this is the same rhythm as a phone that is checked once a day, and
  Outage Grace does not cover a player who forgets to look. The plan says so in the game's help text.

### Storage

Each game has its own Data folder (`/Data/<bundleID>`), readable and writable, and nothing outside
it (section 7.18). `playdate.datastore.write(table, name)` saves a table as JSON. No size cap is
documented; a Game's state is a few kilobytes. That the Data folder survives an update of the game
is implied by the bundle ID, not stated (to confirm on a sideloaded update). Seat secrets live
there; the Playdate has no backup that would copy them elsewhere.

### Numbers: Lua on the Playdate is 32-bit

Lua 5.4 on the Playdate is "configured to use 32-bit numbers" (section 5). The docs do not say the
float width, but the C JSON API's value is an `int` or a `float` (`pd_api_json.h`), and
`getServerTime` returns a string "to avoid 32-bit rollover". The plan assumes 32-bit integers and
32-bit floats. Three things in the protocol do not fit:

- Times. `serverTime`, `deadline`, `startedAt` are milliseconds since 1970, about 1.8 × 10^12.
  A 32-bit float holds them only to about 2 minutes. The client never sends a time back, and only
  shows Time Left in hours and minutes, but it must compare `deadline` with `serverTime` correctly.
  `playdate.json.decode` would turn them into floats. The client reads the response bytes itself
  (it has them from `read()`) with a small JSON reader that keeps every number as its decimal
  string, and compares and subtracts times as two 32-bit halves. No Relay change: the protocol stays
  as it is for every client.
- The Log code. `n40` is 40 bits. It is computed from the hex digits in parts (`n40 mod 1296^3`
  by long division), and `protocol/vectors/log-code.json`'s edge cases cover the boundary.
- SHA-256. It works on 32-bit words, which suits 32-bit integers, but shifts and additions must
  wrap as unsigned. The digest vectors catch a mistake.

CI runs the Lua tests on a Lua 5.4 built with `LUA_32BITS`, the same number width as the device, so
a 64-bit desktop Lua does not hide a bug.

### No hash and no secure random numbers

The SDK, up to 3.1, has no SHA-256 or any other hash, and no secure source of random bytes: only
`math.random` and `playdate.string.UUID`, neither meant for secrets. It does have
`getElapsedTime()` ("microsecond accuracy") and the accelerometer (`startAccelerometer`,
`readAccelerometer`).

- SHA-256 is written in Lua (or C) and tested on `digest.json`, `log-code.json` and the standard
  SHA-256 test strings.
- Seat secrets. The protocol has the client choose 32 random bytes for a redeem and for Find an
  opponent (the creator's secret is made by the Relay). Without a secure source, the client builds
  one: a SHA-256 pool fed with timings of every button press and crank movement, crank angles, the
  accelerometer's readings, `getElapsedTime()` in microseconds and the Relay's `serverTime`, and stirred
  before each secret. This is weaker than a phone's `SecureRandom`: someone who could reproduce the
  exact timings could guess a secret. The secret travels only over TLS and only to the Relay. It is
  named in the owner's decisions below.

### Input

- Picking squares. The d-pad moves a cursor over the board (key repeat with
  `playdate.timer.keyRepeatTimer`), A picks a piece and then its square, B steps back. The crank,
  when undocked, turns through the picked piece's legal Moves, or through every legal Move if none is
  picked, with the SAN shown in the side panel; A plays it. Either way a confirm step comes before the
  Move is sent, since a Correspondence Game has no Takeback.
- Entering an Invite Code. 8 characters from 32 (Crockford base32): the crank turns through the
  characters at the cursor, left and right move the cursor. `playdate.keyboard` (CoreLibs) is the
  other choice, but a 32-character wheel is faster and needs no CoreLibs (see "Licensing").
- System Menu. The game may add three items (section 7.5): Offer draw, Resign, and Games.

### The screen

400 × 240, 1-bit, 30 frames a second by default (section 1.1). A board of 30-pixel squares is
240 × 240, which leaves 160 × 240 for a side panel: whose Move it is, Time Left, the last Moves in
SAN, the Game's status (waiting, Pending Entry, Out of Sync, the Result) and the Log code. The pieces
are drawn from the Tool's CC0 drawings in `art/pieces/` at 26 to 28 pixels, black and white with an
outline so a white piece shows on a light square; dark squares use a dither pattern. Fonts are
`.fnt` files; the system font fits about 20 characters in the panel.

### Lua or C

Lua for the whole client: the rules core must be readable and tested in CI, and the Playdate Lua
calls cover the network, storage and drawing. Inside Playdate says Lua's drawbacks are speed and
garbage-collection pauses (section 5). The work per frame is small: one Position's legal Moves (well
under a thousand checks) when a piece is picked, and a digest per Move. Phase 2 measures both on a
device; if either is slow, that piece moves to C behind the same Lua interface. C is used from
the start only for the two DELETE requests.

### Time

The clock can be set by the player, so it is never used to judge time (C2 holds: only the Relay's
`serverTime`). The client keeps the offset between the latest `serverTime` and its own clock to count
Time Left down between syncs. `playdate.getSecondsSinceEpoch()` counts from 2000-01-01, not 1970.

### Licensing and distribution

- The SDK licence (`SDK_LICENSE.md`): "Any programs you develop with the SDK are yours", "You can
  distribute your programs any way you'd like", "You can't distribute our SDK", and the game's name
  may not include "Playdate". Section 2 forbids conveying the SDK so that it becomes subject to a
  licence requiring its source to be disclosed.
- The conflict. This repository is GPL-3.0. A game that uses CoreLibs (Panic's Lua libraries,
  compiled into the `.pdx`) and is released under the GPL alone may put Panic's code under the GPL's
  terms, which their licence forbids. Two ways out, both the owner's call (not legal advice):
  1. License `playdate/` under GPL-3.0 with an additional permission (GPL-3.0 section 7) to combine it
     with Panic's SDK and CoreLibs and convey the result. The usual answer for GPL code on a closed
     platform library.
  2. License `playdate/` under a permissive licence (MIT). It holds no GPL code (it does not use
     Pirarucu or any other GPL code), and the CC0 pieces and the CC BY 4.0 word list allow either.
  The plan also uses no CoreLibs where it can do without them, so less of Panic's code is ever in
  the `.pdx`.
- Sideloading. A `.pdx` (or a zipped `.pdx`) uploaded at play.date > Account > Sideload installs
  on a device registered to that account; `buildNumber` in `pdxinfo` must go up for an update to
  show. itch.io offers the same file for players to sideload.
- Catalog. Panic curates it ("Once your game has been approved..."). It needs 1-bit card art
  (380 × 180, 380 × 90, 185 × 90, a 400 × 208 header) and 400 × 240 screenshots, at least one
  still and one animated. Pricing, free games and rules about network use are in the Catalog Sales
  Agreement, which is not public; not documented here.
- Name. Not "Playdate", and not "Light" (no permission, PV42). The service's name, ChessFax, is
  the obvious one; the owner decides.

## Where it lives

Recommendation: a new top-level `playdate/` in this repository, with a later `git subtree split`
if it becomes its own product. The owner decides.

| | `playdate/` here | A separate repository |
|---|---|---|
| Vectors | A new or changed vector in `protocol/` lands in one PR with the Tool's, the Relay's and the Playdate client's tests. | The Playdate repository pins a copy or a submodule of `protocol/` and can fall behind it. |
| Boundary | `scripts/boundary-check.sh` grows a third side: `playdate/` reads neither `tool/` nor `relay/`, and neither reads `playdate/`. The Playdate client passes the same check the Tool does, which is what PV42 says a second client should do. | Separation is physical; nothing to check. |
| CI | One new job in the `ci` workflow: the rules core's Lua tests on stock Lua 5.4 (no Playdate SDK). The `build` check stays as it is. | Its own workflow; the same Lua job. |
| Scope of this repository | AGENTS.md says this repository is the Light Phone III Tool. A second client widens it, and `domain-drift.sh` and the review rules would have to say what applies to `playdate/`. | The repository keeps one product. |
| Later split | When ChessFax leaves (relay/README.md "Built to stand alone"), `protocol/` goes with it, and `playdate/` takes `protocol/` from ChessFax's repository the same way `tool/` would. | Already separate. |

What `playdate/` holds:

```
playdate/
  README.md            how to build (pdc), run in the Simulator, and test
  source/
    main.lua           screens and input (Playdate SDK)
    rules/             the rules core: pure Lua 5.4, no `playdate.*` calls
    json.lua           a JSON reader that keeps numbers as decimal strings
    relay/             protocol v2 client: requests, the Pending Entry, sync
    store.lua          playdate.datastore: Games, seat secrets, Pending Entries
    sha256.lua         SHA-256 in Lua (digest, Log code, entropy pool)
    images/            1-bit pieces made from art/pieces (CC0), launch card, icon
    pdxinfo
  c/                   the two DELETE requests, called from Lua
  test/                rules core and client tests, run with `lua` (no SDK)
  scripts/             pieces converter; the scripted opponent for the done bar
```

`playdate/` reads `protocol/` (vectors, the word list, `commons.json`) and `art/pieces/` (CC0
drawings, through a converter script). It reads nothing under `tool/` or `relay/`. The word list
ships as a copy in `playdate/source/`, and `boundary-check.sh` checks it is protocol/'s, byte for
byte, as it does the Tool's and the page's.

## The rules core

The Playdate client needs its own legal-move generator: it cannot run the Tool's Kotlin, and the
Relay knows no chess (ADR 0002). It must agree with the Tool exactly, or Games freeze as Out of Sync
(C5): each side checks every Move, the digest (`hash`) of every Position, the `end` flag and the
`result`.

Language: Lua 5.4, written as plain Lua with no `playdate.*` call, so the same files run in the
Simulator, on the device and under stock `lua` in CI. One Position's legal Moves is a few hundred
pseudo-legal Moves checked for check: well under the frame budget in Lua (measured on the device in
phase 1; C only if that measurement says so).

What the Tool's rules core does that the Playdate client must match:

- Legal Moves, castling, en passant, promotion (Q, R, B, N).
- FEN read and write; the canonical FEN and the digest (protocol/vectors/digest.json).
- UCI (the wire) and SAN (what the player reads in the Move list).
- The Result: checkmate, stalemate, threefold repetition and the 50-move rule (automatic, no claim,
  contradiction 9), insufficient material as `Position.hasInsufficientMaterial` defines it (no
  pawns, rooks or queens, and at most one minor piece in all, or only bishops all on squares of one
  colour), and a Game lost on time: the side that did not run out wins unless it has only its king
  (V4, PV36).

Vectors to add to `protocol/`, each read by the Tool's tests in the same PR (so the Tool proves it
passes them, as `DigestTest` does today) and by `playdate/test/`:

| File | Holds | Tool test that reads it |
|---|---|---|
| `vectors/perft.json` | The six standard perft positions (start, Kiwipete, positions 3 to 6) with node counts to depth 4 (depth 5 marked deep). | `PerftTest` |
| `vectors/fen.json` | FENs that read and write back unchanged, FENs that must be refused, and canonical forms. | `FenTest` |
| `vectors/san.json` | Position, UCI, SAN: disambiguation by file, rank and both; castling; en passant; promotions; `+` and `#`. | `NotationTest` |
| `vectors/game.json` | Games as UCI lists from the start or a FEN, with the Result and its reason after each: checkmate, stalemate, threefold (including an en passant square that changes the key), the 50-move rule on the 100th Ply, each insufficient-material case and its near misses, and the time Result with and without a lone king. | `GameTest` |

`vectors/log-code.json` and the word list already exist. The Playdate client passes them too.

## Scope of v1

In v1 (each is protocol v2.0 as docs/protocol.md describes it; the Playdate client creates every
Game as v2):

- Share or enter a code. Create a Game (`POST /v2/games`, a Side and a Time Control of 1, 3 or
  7 days) and show its Invite Code; enter an Invite Code (`POST /v2/invites/{code}/redeem`). The
  code is 8 characters of Crockford base32, entered with the crank (turn to pick a character) or the
  d-pad.
- Find an opponent. `POST /v2/match`, then `GET /v2/match` every 15 seconds while that screen is
  open, and at every launch while a Ticket waits (the Playdate has no hourly job). Protocol 2.1's
  Offer (PR #74, PV51, not merged) is left for later; a 2.0 client reads a 2.1 waiting answer as a
  plain waiting answer.
- Moves. Pick a square with the d-pad and A, or turn the crank through the selected piece's
  legal Moves; confirm before sending. Every Move goes through a Pending Entry saved to the datastore
  first and sent with retry (C8), handling `seq_conflict` and `time_up`.
- Draw offer, accept, decline; resign. From the System Menu's game items and a confirm screen.
- Losing on time. Show Time Left from `deadline` and `serverTime`; read the Game when the shown
  Deadline passes; derive the Result and append the `timeResult` (PV36).
- Out of Sync. A refused entry, a digest, `end` or `result` that disagrees freezes the Game,
  as on the phone.
- Log code. Shown for a finished v2 Game with at least one Move (PV39).
- Up to 5 Games (E7), including a waiting invite and a waiting Ticket.
- Rematch: in v1 if phase 4 has room (offer and answer are two kinds and a join token);
  otherwise v1.1.

Not in v1:

- The live socket (`/v2/games/{id}/live`): the Playdate SDK has no WebSocket. The client reads
  with `POST /v2/sync` instead: on launch, when a Game is opened, and every 60 seconds while a Game
  where it is the other side's Move is on screen.
- Notifications: a Playdate game runs only while it is the game on screen. There is no push, no
  background task and no scheduled wake, so "Your move" is seen only by opening the game. See
  "Feasibility".
- Contacts (`contactOffer`): the phone's Contact screens are parked (PV10); the Playdate client
  sends no half, so no Contact forms with a Playdate player. Nothing on the phone waits for it.
- Games against the computer, Puzzles, the Public Log reader.

## Verification

- `lua playdate/test/run.lua`: every vector in `protocol/vectors/`, perft to depth 4, the
  client's request and Pending Entry logic against a fake Relay. Runs in the `ci` workflow's build
  job on Lua 5.4 built from source with `LUA_32BITS`, the device's number width (a few seconds of
  `make`, cached).
- `pdc` with the SDK (3.1 or later) builds the `.pdx`; the C part (the two DELETE requests) is
  built with the SDK's CMake setup, for the Simulator with the Mac's compiler and for the device with
  `arm-none-eabi-gcc`. The SDK is not in CI (Panic's licence forbids redistributing it, and a
  download needs an account), so the `.pdx` is built on the Mac, as `mise run light-build` is.
  Screenshots come from `playdate.simulator.writeToFile` in a debug build, so a run saves the board
  to a file without anyone at the Simulator.
- The done bar: one Game played to its end between the Simulator and a local `wrangler dev` Relay
  (`npm run dev -- --port 8791 --ip 127.0.0.1 --test-scheduled`; never 8799, never production). The
  other Seat is a Node script in `playdate/scripts/` that speaks the protocol over HTTP and plays a
  fixed list of Moves (it reads `protocol/`, not `relay/`). Screenshots of the board in the PR.
- `scripts/boundary-check.sh` and its self-test with the third side.
- `mise run domain-drift`: new terms enter CONTEXT.md or `docs/domain-ignore.txt`.

## Build phases (after approval)

Each phase is one draft PR, built by a subagent in its own worktree and reviewed by the coordinator
(re-run the tests, read the diff) before it goes to the owner.

1. Vectors. `protocol/vectors/perft.json`, `fen.json`, `san.json`, `game.json`, generated from
   the Tool's rules core and read by its tests. Tool-side only, plus `protocol/README.md`. The
   boundary check's third side, with an empty `playdate/README.md`.
2. Rules core in Lua. `playdate/source/rules/`, `sha256.lua`, the Log code, `playdate/test/`
   passing every vector; the CI job. A timing of legal-Move generation and a digest on the device
   (or in the Simulator if no device is at hand; marked as such).
3. The board. Pieces converted from `art/pieces`, the board and Move list, d-pad and crank input,
   a local Game between two Sides on one Playdate (no network) to exercise it. Simulator
   screenshots.
4. ChessFax. The protocol client, the datastore, Share or enter a code, Find an opponent, draw,
   resign, losing on time, Out of Sync, Log code. The done bar against a local Relay.
5. Release (owner's call): launch card, icon, sideload build, itch.io page or a Catalog
   application.

## Decisions pending owner confirmation

The coordinator went ahead with the first option of each; the others remain open until the owner
confirms.


1. Scope of v1, as "Scope of v1" says: Share or enter a code, Find an opponent, Moves, draw and
   resign, losing on time, Out of Sync, Log code; no live socket, no notifications (not possible),
   no Contacts. Rematch in v1 or v1.1.
2. Location: `playdate/` in this repository (recommended), or a separate repository.
3. SDK upgrade: install Playdate SDK 3.1.2 on the build Mac (2.6.2 has no network). Needed
   before phase 3; phases 1 and 2 need no SDK.
4. Licence of `playdate/`: GPL-3.0 with an additional permission for Panic's SDK (recommended),
   or MIT.
5. DELETE from C: a small C function for the two cancel requests (recommended), or a Relay
   change that adds POST forms of them (a protocol 2.x addition, every client affected), or no
   cancelling on the Playdate (an invite expires in 48 hours, a Ticket in 7 days, and may be matched
   meanwhile).
6. Seat secrets from an entropy pool: accept the weaker source described in "No hash and no
   secure random numbers", or ask for something else.
7. The game's name and its bundle ID (for example `com.yarosz.chessfax`), and whether to
   distribute by sideload, itch.io or a Catalog application (phase 5).
8. A device: a Playdate for phase 2's timing and phase 4's TLS check. Without one, those are
   measured in the Simulator and marked as unchecked on a device.
