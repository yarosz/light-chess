# Settled decisions (running log; newest round last)

ChessFax moved to its own repositories on 2026-12-06. https://github.com/chessfax/relay
`docs/decision-log.md` holds copies, ids unchanged, of: every section holding a PV ruling; the
sections "Branch C: v3 network", "Relay build decisions", "Relay edge-case rulings", "The Relay's
address" (W11) and "Relay limits and plain HTTP"; and W1, W7, W8, W9 and W10 from "v3 PR 2 (expert
rulings)" (chessfax/relay#2). Everything here stays here. New rulings about ChessFax are recorded
there, from PV60 on.

## Round 1 (expert rulings, 2026-09-27)
- R1.1 Rules core: our own pure-Kotlin core, built for correctness and a clean domain model, not
  speed. Immutable Position values; legal movegen, SAN/FEN, repetition, 50-move rule, insufficient
  material, stalemate. Perft (startpos, Kiwipete, positions 3-6) to depth 5. The engine talks to it only
  through FEN + UCI strings, and the core validates every engine move.
- R1.2 Engine: vendor Pirarucu `pirarucu-common` (Kotlin, GPLv3, CCRL Blitz ~3058 1 CPU, 6,067 lines,
  one expect object, no reflection, unmaintained since 2020). Flatten per PLATFORM.md; single-thread
  MainSearch on a process-wide dispatcher; add our own difficulty levels (Pirarucu has none). Measure
  nps and time-to-depth on the LP3 before committing. CuckooChess rejected: Java, uses reflection via
  getResourceAsStream, uses threads, rated 2651. Check whether `SearchOptions.stop` needs @Volatile.
- R1.3 Licence: GPLv3-or-later; NOTICE credits for Pirarucu, cburnett and Lichess. OPEN: the maintainer asks
  Light whether a GPLv3 Tool is acceptable.
  (cburnett's NOTICE credit SUPERSEDED by P1: NOTICE credits Chess's own CC0 pieces instead.)
- R1.4 Puzzles: Lichess CC0 (6,100,952 puzzles; csv.zst 304 MB, 2026-09-09). Filter Popularity >= 85,
  NbPlays >= 500, RD <= 90; stratify by rating and theme; 100K-200K puzzles; fixed binary layout at
  ~40-60 B/puzzle; one .bin per rating band, each < 5 MB. Reproducible script, pinned dump date, dump not
  committed. FEN is the position before the opponent's move, Moves[0] is the opponent's, and the user
  plays the odd plies. Keep PuzzleId.
- R1.5 Progression: Glicko-2 (1500/350) serving unseen puzzles within about ±100 of the user's rating,
  plus one theme filter (Mate / Endgame / Any). Theme packs in v1.x.
- R1.6 Input: tap-tap primary (dots on legal targets, rings on captures; reselect/deselect rules),
  plus drag with the lifted piece drawn one square above the finger; four-piece promotion picker.
- R1.7 Rendering: cburnett (Wikimedia BSD-3 / GPLv2+ option), converted to ImageVector at build time.
  (Piece source SUPERSEDED by P1: an original CC0 set; the build-time conversion stays.)
  Tune shades on the LP3 (start: #D8D8D8 / #8C8C8C). Last move = shade + outline, check = ring,
  selection = heavy border, coordinates inside the edge squares. Exclude staunty and maestro (NC).
- R1.8 Layout: 312 dp board (39 dp = 117 px squares) plus a 48 dp strip: status + up to 3 text buttons.
  (The strip's width SUPERSEDED by N3: it spans the screen, with the back arrow at its left; its
  "Menu" text button SUPERSEDED by N4's mark, beside at most three text buttons. On the boards, the
  strip SUPERSEDED by layout E: a LightOS top bar over the board, E1, and an action row under it, E2.)
- R1.9 Keys: the wheel browses history in review AND mid-game (a "live" tap returns); otherwise return
  false. Volume and shutter stay with LightOS. (NARROWED by PV80: only while a board is in view.)
- R1.10 Identity: "Chess", com.yarosz.chess, github.com/yarosz/light-chess, light-reader template;
  vendor/pirarucu + scripts/vendor.py modelled on light-doom's.
- R1.11 Game model: Game = startFen + List<GameEvent> (Move(uci), Resign, DrawOffer/Accept, later Flag
  and clock stamps); all other state is derived by replay; both phones compare our own position digest
  over a canonical FEN (not the engine's Zobrist).

## Branch C: v3 network (expert rulings, 2026-09-27)
Facts found (SDK source): F1 remote push exists as a silent UnifiedPush wake (enablePushNotifications,
onPushNotification); it is unproven on production LightOS, and a Tool CANNOT alert the user
(android.app blocked, no notification shade, no badge method). F2 LightWork (WorkManager) gives
one-off and periodic background jobs (15 min minimum). F3 okhttp and ktor are in ALLOWED_DEPENDENCIES
(also BouncyCastle, tweetnacl). F4 DO free tier: 100k req/day, 5 GB; WebSocket hibernation. F5 Lichess
Board API needs accounts and OAuth and has no blitz.
- C1 Transport: Cloudflare Worker + one SQLite-backed Durable Object per game. Main path is HTTPS
  request/response (POST move, GET since ply). WSS via OkHttp + Hibernation only while both are on
  screen. Lichess and SMS rejected as the v3 transport.
- C2 Correspondence first: 3 days/move default (1/3/7). The relay stamps serverTime, and timeouts are
  computed from those stamps. "Live" = the same game with both sockets open. No alerts possible;
  LightWork periodic sync every 1-2 h only while waiting on the opponent; the home screen shows
  "Your move: N games".
  AMENDED by PV52 (2026-12-06): light-sdk's `notifications.post` lets a Tool notify (F1 no longer
  holds); the sync's cadence is adaptive.
- C3 Invite codes: 8-char Crockford base32, single use, 48 h expiry; the creator picks colour and time
  control; a per-seat random 256-bit bearer secret in filesDir; the relay stores its SHA-256.
- C4 Protocol: append-only log with CAS on ply; bearer auth, no signatures. Entry {v, gameId, ply,
  kind(move|resign|drawOffer|drawAccept|drawDecline|claim), uci?, hash=SHA-256(FEN fields 1-4)}.
  Idempotent re-append; serverTime; GET ?since=ply.
- C5 Disagreement freezes the game ("Out of sync"); results are derived by both clients; the relay
  closes the log after resign / drawAccept by kind alone.
- C6 Privacy: invites 48 h; a DO alarm deletes 30 days after the last entry; Workers Logs off; no
  chat; friends only, no ratings.
- C7 Ops: free tier holds only if polling is kept small; relay/ in repo, wrangler, /health.
- C8 Offline: write the pending entry to filesDir first, show "waiting to send", send via a LightWork
  job with Retry; one pending entry per game; roll back on refusal.
OPEN (maintainer → Light): production push for third-party Tools? any alert/badge method planned? privacy
statement needed for a Tool that talks to its author's server?

## Branch B: v2 engine (expert rulings, 2026-09-27; agrees with R1.2)
Facts: Pirarucu 3.3.5 CCRL 40/15 1 CPU = 3049; common code has no threads or reflection; no book,
node limit or strength limiter; stop is a plain var. CuckooChess 2577 (40/15). Chess22k 3117 (GPLv3,
Java, lazy SMP). Karballo = MIT Kotlin port of Carballo, ~2729 (40/2), Elo limiter 500-2100, Kotlin
1.2, last commit 2018. Belief: 0.3-1 Mnps on one A78 core under ART, 3x less on an A55; Pirarucu at
3 s/move ≈ 2700 CCRL-scale.
- B1 Vendor Pirarucu behind a narrow interface (FEN + moves in, best move + info out); keep our own
  core; drop UCI/tuning/MT code; make `stop` @Volatile; update Kotlin 1.3 → 2.3.20. Fallbacks: Karballo
  (MIT, if the licence must be non-GPL), then Chess22k via J2K.
- B2 Eight named levels; weakening lives in our wrapper: an added node limit (device-independent) plus
  a MultiPV-style pick among the top N root moves within a centipawn margin that tightens by level.
  Level 8 = full strength. Elo labels ("approx.") only after Mac calibration against Stockfish UCI_Elo
  or Karballo.
- B3 Level 8 ≤ 3 s: a node budget capped by wall time; thinking mark; input locked. LP3 nps benchmark
  in week 1, noting whether the thread lands on an A78 or an A55.
- B4 Our own small Polyglot book (< 1 MB, documented provenance; Karballo's MIT reader reusable);
  not Fruit's book_small.bin; CuckooChess book.txt usable as seed lines if GPL. Off at the lowest levels.
- B5 Colour choice, takeback always (counted in PGN), resign with confirm, the engine accepts a draw
  offer only at eval <= -50 cp and past move 30, automatic draw rules in our core, hint = level-8 best
  move (counted). No clocks. One game in progress, saved and resumed.
- B6 No pondering; stop on onAppPause, re-search on resume (TT in the process-wide owner); screen on
  while the engine thinks and while the user's turn < N min.
- B7 PGN, last 50 games; the in-progress game = PGN + FEN checkpoint; headers carry level/takebacks/hints.
- B8 Perft on both cores (must agree); vendored Pirarucu vs upstream 3.4.0 on the Mac by fixed-depth
  node counts (deterministic) + a short match; WAC/STS subsets; LP3 nps; cutechess gauntlet assigns the
  Elo labels.

## Branch A: v1 puzzles (expert rulings, 2026-09-27)
Facts: counted in the 2026-09-09 dump: Popularity >= 90 and NbPlays >= 1000 leaves 1,692,441, plus
RD <= 80 leaves 1,323,923; ~150k per band at 1100-1600, 2,042 in the 2800s; most solutions 4 or 6
plies. Lichess (lila moveTest.ts) accepts any checkmating move at any step and king-onto-own-rook
castling. A wrong move reverts, switches to try mode and scores a fail. A hint marks the piece only
and makes the attempt unrated. Glicko: 1500, RD 500, min 45, vol 0.09, provisional while RD > 75.
- A1 ~50,000 puzzles: 2,000 per 100-point band from 400 to 2800 (300s folded in; everything at
  2800+). Filter Popularity >= 95, NbPlays >= 1000, RD <= 80, one per GameUrl, theme-mixed sampling.
  SUPERSEDES R1.4's 100-200K count.
- A2 One .txt per band, lines `id;FEN;UCI moves;rating;RD;themes`, sorted by rating; ~6.5 MB in about
  25 files; pinned to the 2026-09-09 dump plus its SHA-256. SUPERSEDES R1.4's binary layout.
- A3 Wrong move: take it back, the attempt stays failed and is scored once, try mode continues,
  Solution shows at once.
- A4 Any mating move at any step wins; accept king-onto-rook castling; promotion must match the
  stored piece unless the move mates.
- A5 500 ms hold, 250 ms setup animation, reply 300 ms after the user's move lands; the side to move
  after the setup move is at the bottom; last-move marker always; "White/Black to move" in the strip.
  (The user's Move AMENDED by Z1: made by tap-tap it slides in over 250 ms, and "lands" is the
  moment it is played, so the reply comes 50 ms after that slide ends.)
- A6 One hint level: a ring on the piece to move; the attempt becomes unrated; a hint after a mistake
  is free.
- A7 Glicko-2 1500 / RD 500 / vol 0.09 / RD floor 45 (SUPERSEDES R1.5's RD 350); one puzzle = one
  rating period; puzzle ratings fixed; "1500?" while RD > 75; window ±100 widening by 100; never
  replay a finished puzzle. (The question mark SUPERSEDED by Q1: a provisional rating reads
  "(1500)".)
- A8 One JSON file (rating, RD, vol, pack SHA, finished Lichess ids, in-progress puzzle id + state
  unscored/failed/hinted), written via temp + rename on every result and in onAppPause; resume the
  same puzzle.
- A9 About: Lichess credit + per-puzzle lichess.org/training/<id> as text; the piece-set author and
  licence.
- A10 Open straight into the current puzzle; visible Menu (rating/history, About); themes v1.x,
  "Play the computer" v2. (The "visible Menu" SUPERSEDED by N1 and N5: the rating, its history and
  About are Home's rows, and the Puzzle board has no Menu. "Open straight into the current puzzle"
  KEPT by N2, with Home underneath.)

## Reconciliation
- Puzzle pool: A1/A2 over R1.4 (counted data; text reuses the core parsers).
- Rating: A7 over R1.5.
- Hint: puzzle hint (A6, a ring on the piece, unrated) and game hint (B5, best move, counted) are two
  different things. Name them Puzzle Hint vs Game Hint.
- Already settled, so not re-asked: promotion picker (R1.6), coordinates inside squares (R1.7),
  hardware keys (R1.9: wheel only), shared rules core for v3 (R1.1).

## Pirarucu spike (facts, 2026-09-27; scratch in now spikes/pirarucu)
(Note, 2026-12-06: `spikes/pirarucu` was deleted; it is in the git history.)
- VIABLE. Commit 987dd02 (v3.4.0, 2020). pirarucu-common builds unchanged on Kotlin 2.3.20 (no flags).
  The Light plugin's own scan logic, copied verbatim: 0 violations (original and flattened; the jvm
  module has 3, so the scanner works).
- Perft exact: startpos d5 4,865,609; Kiwipete d4 4,085,603. Mac M3 Pro, 1 thread: ~1.85M nps
  (depth 22-23 in 10 s). LP3 unmeasured.
- Changes: replace PlatformSpecific with a plain object (stdlib); delete UCI/epd/listener files;
  @Volatile SearchOptions.stop (verified stop from another thread at 1500 ms). A node cap is about 5
  lines. Pirarucu has NO multi-PV; for B2's top-N pick, score root moves with shallow searches or add
  evaluation noise.
- API: MainSearch(opts, listener, TT(mb), PawnEvaluationCache(mb), History()); startControl();
  search(board); searchInfo.bestMove/bestScore. BoardFactory.getBoard(fen) + doMove(Move.getMove(..))
  (which does NOT check legality: our core validates). No hidden global state that affects search.
- Risks: default TT = 256 MB and pawn cache = 32 MB, so ALWAYS pass explicit sizes (8-16 / 1-4 MB). A
  stop before depth 1 gives Move.NONE, so we need a fallback move + a minimum search time.
  bestMove is read from the TT, so record the root best move directly. 1024-ply limit. We own the
  fork. Not yet built inside the Light plugin or run on ART.

## Round 2B (expert rulings, 2026-09-27)
- E1 GPLv3-or-later with Pirarucu; Karballo (MIT) is the fallback. Stay relicensable: the maintainer keeps
  sole copyright of everything outside vendor/ (no outside contributions without a copyright
  assignment). v1 code has no GPL dependency (cburnett BSD-3, Lichess CC0). NEEDS THE MAINTAINER'S OK.
- E2 Level-8 "Think time" 3 s (default) / 10 s / 30 s = a wall-time cap on the node budget. "Move now"
  at every level plays the best move of the last COMPLETED iteration. If LP3 nps is far below
  0.3-1 M, the default becomes 10 s. Size the TT to the heap before offering 30 s.
- E3 Top-N sampling built in our wrapper: re-search the root excluding the best-so-far, N times
  (cheap at low depth; N=1 at level 8). Eval noise rejected (it breaks node-count parity with
  upstream). Mac feel check (3 games/level) before cutechess. On Karballo: built-in limiter for L1-5.
- E4 No engine in v1 puzzles.
- E5 Thread-priority calls pass the plugin (LightSdkPlugin.kt:78-127), but don't raise priority: keep
  nice 0. In the benchmark, log the engine thread's core (/proc/self/task/<tid>/stat field 39).
- E6 No seat recovery in v3.
- E7 Cap of 5 games; "Your move" first, sorted by time left; a batched sync endpoint (<= 5 {gameId, since}).
- E8 Rematch through the old log: rematchOffer{newGameId, joinToken}; after a result the relay
  accepts only rematchOffer/Accept/Decline, one offer per game, token expires in 48 h.
- E9 Pin v=major.minor per game; minor versions are additive; a major mismatch shows "Update Chess to
  continue this game"; the relay keeps serving every major pinned by a live game; /health lists them.
- E10 No Lichess ADR now.
- E11 v2 PRs: (1) vendor + plugin scan + light-build rehearsal + node-count parity; (2) engine holder
  + LP3 nps/time-to-depth + core logging = GO/NO-GO gate (else Karballo); (3) levels + top-N + feel
  check + gauntlet; (4) game screen (pause/stop, screen-on, Move now); (5) PGN history + resume;
  (6) book.

## Round 2A (expert rulings, 2026-09-27)
- D1 The strip shows "Solved +12" / "Failed −9" / "Solved, unrated" plus Next; never auto-advance;
  the next puzzle preloads once the result is scored; after a fail, Next appears once the Solution
  has played.
- D2 Missed = the last 100 Attempts that were Failed OR Hinted, newest first; replays are unrated;
  an entry leaves after a clean replay.
- D3 Keep the screen on while an Attempt is Open and the last touch/wheel event was < 5 min ago.
- D4 First-launch question: 4 plain-language rows (800/1200/1600/2000, RD 500) + Skip (1500); never
  re-asked, except through "Reset rating" in the rating screen.
- D5 The pool grows only through Tool updates; v1.x declares NO INTERNET permission.
- D6 One Tool "Chess"; the Menu grows by version; one saved-state file per mode; open on the mode
  LAST USED; the v3 menu entry shows "Your move: N". (The root SUPERSEDED by N1-N2: Home is the
  root and the last-used place opens over it.)
- D7 About: GPLv3-or-later + source URL as text; Lichess CC0 + dump date; cburnett; Apache-2.0
  notices for bundled libraries; later Pirarucu (ratosh, GPLv3) and the book's provenance.
  (The cburnett credit SUPERSEDED by P1: one line crediting Chess's own CC0 pieces, reworded by P2.)
- D8 Glossary (Reader format, grouped Platform/Board/Puzzles/Games/Network): Puzzle Rating = the
  puzzle's difficulty; Player Rating = the user's; Attempt states Open/Failed/Hinted/Solved; add
  Ply, Try Mode, Review, Missed, Result, Tool; Live is a state of a Correspondence Game.
- D9 v1 PRs: (1) template + lighttool.toml identity + ci.sh + light-build rehearsal + rules core
  with perft; (2) pack script + COMMITTED pack .txt (~6.5 MB; the builder is offline) + loader
  tests; (3) board + input; (4) puzzle flow + Glicko + save file with schemaVersion, lenient read,
  .bak; (5) release docs (README, LICENSE/NOTICE, SECURITY, CONTRIBUTING, RELEASING, one-line
  privacy statement, three-line release notes, R8 run, upgrade-path test, public-content check).
  Light needs: open source, a public commit, a monotonically increasing versionCode, a unique id,
  allowlisted permissions, an ethos review; the portal isn't live (#204); screenshots/privacy
  requirements UNKNOWN. Gate: Light's GPL answer.
- D10 The palette is all gray, so a screencap equals what the filter shows (belief; confirm with one
  photo). Contrast targets are unit-tested pixel constants: squares >= 60 levels apart; the
  last-move shade >= 25 from both squares + an outline; markers readable on both. LP3 photo as the
  final check. No board flip in v1 (v2 adds it). No sound in v1.

## Round 3 (expert rulings, 2026-09-27)
- F1 Pack update: finished ids (kept even if the puzzle left), Player Rating, Missed (minus puzzles
  that left) carry over; an Open Attempt whose puzzle left is dropped; if still present, it restarts
  from the setup on the NEW line and its Failed/Hinted state stays.
- F2 Wheel click: returns to the latest Position while in Review, in every mode; otherwise false (no
  click-for-Next).
- F3 Wheel on scrollable screens: one row / ~3 lines per detent, consumes every event even at the
  ends; false only where nothing scrolls. (REVERSED by PV80: lists scroll by touch only, and the wheel
  stays with LightOS.)
- F4 Clean Missed replays: silent.
- F5 Reset rating: only the Player Rating (re-asks D4); keeps finished + Missed; "Tap again to reset".
- F6 The seed screen before the first puzzle; on the first puzzle the strip reads "Tap a piece, then a
  square".
- F7 v2.x "Play from here": only from the puzzle's start position, the solver's side, current Level;
  hidden if the position is already decided; SetUp/FEN PGN headers; replacing a game in progress
  needs "Ends your current game" (second tap), and the old one is saved as unfinished.
- F8 The engine never offers a draw or resigns.
- F9 An outgoing rematch offer and an outstanding invite count toward the cap of 5; incoming don't;
  refuse "Finish a game first".
- F10 Device/build facts to measure: generated manifest allowBackup (a build fact; keep seat secrets
  out of backup paths); Runtime.maxMemory; screencap vs photo gray levels; nps + time-to-depth +
  core; cold start to the first puzzle < 500 ms; 10-min thermal soak at 30 s think; (v3) LightWork
  runs in Doze.
- F11 v3 moves need confirmation (pending piece + Send/Undo); v1/v2 never. v3 local opponent label
  (default: the first 4 chars of the invite), never sent. Per-IP rate limit on invite redemption
  (check the Workers rate-limit binding). v2/v3 "Moves" screen (SAN, two columns, wheel). Engine
  move animation 200 ms; user moves instant. Strip styled per light-reader DESIGN.md. Semantics
  labels on buttons/rows; board semantics deferred. English only, copy in one strings object.
  cburnett only; no v1 settings; v2 settings = Level, Think time, Colour. v1.x themes: Mate in 1 /
  Mate in 2 / Mate in 3+ / Endgame / Any. NEVER streaks, daily puzzle, badges. Rating history = text
  list of the last 50. Deferred: sound, premoves, eval bar, analysis, PGN export, Chess960,
  pass-and-play. Takeback while thinking = stop, then undo 2 plies. Icon: gray cburnett knight. No
  telemetry.
  ("cburnett only" and "Icon: gray cburnett knight" SUPERSEDED by P1: Chess's own CC0 set, and its
  knight for an icon; "cburnett only" then "one set" SUPERSEDED by P2: two sets, and the Piece Set is
  v1's one setting, so "no v1 settings" is SUPERSEDED by P2 for it alone.)
  ("user moves instant" SUPERSEDED by Z1: the user's Move made by tap-tap slides in, at the
  opponent's speed on that board; a dropped one stays instant.)
Contradictions resolved:
 1 No theme filter in v1 (R1.5's filter moves to v1.x).
 2 The strip shows <= 3 buttons chosen by context: your turn = Takeback, Game Hint, Menu; engine
   thinking = Move now, Menu; Resign and Draw offer live in the Menu. (AMENDED by N3 and N4: the
   back arrow at the left and the Menu mark at the right are not among the three text buttons.)
 3 While the engine thinks the board is locked; the strip stays live.
 4 One screen-on rule everywhere: 5 min since the last touch/wheel event (supersedes B6's rule).
 5 The save file uses "Open"; the schema includes Missed + rating history, both capped.
 6 v2 Takeback truncates the event list and bumps a counter in the PGN headers; v3 has NO takeback.
 7 v1 doesn't wait for Light's GPL answer; if GPL is refused, v1 ships permissive and v2 uses Karballo.
 8 Canonical FEN for the digest: the ep square only when a legal ep capture exists; castling in KQkq
   order; unit-tested.
 9 "claim" = timeout claim only; threefold and 50-move are automatic in every mode.

## Round 4 (expert rulings, 2026-09-27): FRONTIER EMPTY
- G1 The engine accepts a draw if (a) eval <= -50 cp past move 30, or (b) |eval| <= 15 cp on its last
  3 searches, move >= 40, neither side has more than R+minor of non-pawn material (no queens); judged
  on the true eval even at weakened Levels; answered at once ("Draw declined"/"Draw agreed"); a
  re-offer is allowed only after 10 more moves.
- G2 v3 outstanding invite row "Waiting for a friend · ABCD-EFGH · expires in N h"; cancel = second
  tap + DELETE on the relay; the slot is freed only once the relay confirms; if already redeemed, the
  row becomes the game; expired invites drop at 48 h.
- G3 "Live · Your move" only once both WSS connections are confirmed (the relay reports presence);
  it drops after the opponent has been gone >= 10 s.
- Defaults: v3 own colour at the bottom, no flip. v3 draw offers FIDE-style: offered with your own
  move; the opponent's next move implicitly declines; one open offer; the strip shows "Draw offered
  · Accept / Decline".
Waiting on outside answers (not design): Light on GPL; production push/alert/badge; privacy
statement; screenshot/submission requirements; the F10 device measurements (Pirarucu GO/NO-GO,
default Think time).

## Owner rulings (2026-09-27)
- LICENCE: MIT for now (SUPERSEDES R1.3 and E1). v1 has no GPL code (own core, Lichess CC0,
  cburnett BSD-3). No copyright-assignment rule is needed. If v2 vendors Pirarucu, the Tool as
  distributed becomes GPLv3 and our files stay MIT inside it. The choice is made at the start of v2.
- ENGINE: spike Karballo as well as Pirarucu, for reasons beyond the licence (built-in strength
  limiter, API, speed). v2 PR 1 picks the engine from both spikes' measurements and, if it is
  Pirarucu, Light's answer on a GPLv3 Tool. Karballo is no longer just the fallback.
- Light questions (production push, an alert/badge method, a privacy statement for a Tool that
  talks to its own server, listing requirements): unknown, and none of them blocks development.
- LICENCE, corrected by the owner the same day (SUPERSEDES the "MIT for now" entry above): GPL-3.0-
  or-later now, relicensable later (for example to MIT). This is E1's original ruling. It requires the
  maintainer to hold the copyright of everything outside vendor/, so no outside code without a
  copyright assignment (CONTRIBUTING.md). A relicense applies only to future releases, and a build
  that vendors Pirarucu stays GPLv3 as a whole.

## Karballo spike (facts, 2026-09-27; spikes/karballo)
(Note, 2026-12-06: the engine comparison in `spikes/karballo` was deleted; it is in the git history.
The flattened Karballo and its line server moved to `scripts/karballo-anchor/`.)
- Viable with work: no expect/actual; 0 plugin-scan violations (the scanner misses a bare
  `javaClass`, a light-sdk gap to report, which must come from the maintainer personally); 15
  lowercase fixes; perft exact.
- Much weaker than Pirarucu: 1.5/20 at 250 ms (~400 Elo); 7-20x slower to reach depth 12; ~1.6M nps
  vs 1.85M.
- Its limiter randomly rejects improvements at every node; it is not human-like and costs full CPU at
  every Elo. The bundled Fruit book has an unclear licence, so it is not used.
- Result: Pirarucu stays the v2 engine (ADR 0001 stays proposed until the LP3 benchmark); Karballo
  remains the fallback for a fully MIT Tool.

## Pack fill (expert ruling, 2026-09-28)
- Measured: A1's strict filter yields 33,707 puzzles (Band 400 and 2700+ empty; only 800-2200 reach
  2,000). RULING: keep a tiered fill (A1 strict first, then R1.4's looser filter only where a Band is
  short); no uniform filter, no third tier. Band 400 = 608 and top Band 2800 = 363 are accepted (the
  ±100 window draws from the neighbouring Band).
- In short Bands: all strict puzzles, then loose ones ordered by Popularity, then NbPlays, still
  theme-mixed; one puzzle per game across both tiers.
- The Glicko-2 update uses each puzzle's own RD (from the Pack line) rather than treating its rating
  as exact; the Puzzle Rating stays fixed (A7). Applies in PR 4.
- The build prints and pins a per-Band report: count per tier and median RD.
- Revisit only if Band 400's size is questioned: count Band 400/2800 with one strict condition
  relaxed at a time (Popularity >= 90, NbPlays >= 500, RD <= 120).

## v1 PR 4 rulings (orchestrator, 2026-09-28)
- Cold start: the SDK's LightActivity keeps its splash screen up for at least 1 s after onCreate
  (setKeepOnScreenCondition < 1000), so F10b's "< 500 ms to the first puzzle" can't be met by the Tool.
  RESTATED: the first Puzzle is drawn within 500 ms of the splash ending, i.e. <= 1.5 s from process
  start on the LP3. The 1 s floor is Light's; whether to raise it is the maintainer's call (Light's AI
  policy).
- Player Rating settling: with RD 500, vol 0.09, tau 0.75 and one Puzzle per rating period, RD settles
  at about 73-74, so the "?" goes after about 48 Puzzles and the 45 floor is never reached. ACCEPTED as
  is: RD <= 75 is Lichess's own "established" threshold. No change. (The "?" SUPERSEDED by Q1: it is
  the parentheses that go, at the same threshold.)

## v2 PR 1: Pirarucu vendored (facts and implementation choices, 2026-09-28)
- Layout: `tool/src/main/kotlin/vendor/pirarucu/<package>/`, package names kept (`pirarucu.*`), so
  unchanged files are byte-for-byte upstream. It must live under src/main/kotlin (the plugin bans
  srcDir); LICENSE and provenance go in `vendor/pirarucu/` at the root (the extractor takes only .kt
  there). `scripts/vendor-pirarucu.py` regenerates it; `--check` and `--parity` guard it.
- Plugin scan: the real `:tool:assembleDebug` scan covers the vendored tree (a probe `.javaClass` in
  it fails the build); 0 violations.
- Parity: upstream 987dd02 (pirarucu-common + its JVM `actual`, compiled at Kotlin API 2.0 because of
  one `toUpperCase()` in applyConfig) and the vendored copy agree node for node, move and score on 25
  fixed-depth searches (5 positions, depths 8, 9, 10, 12, 14); pinned in
  `tool/src/test/resources/engine/parity.txt`. Fresh 16 MB TT / 2 MB pawn cache per search.
- "Completed iteration" = an iteration whose result is inside the aspiration window, or fails high
  (the move is proven better than the window); a fail low never replaces the move. The root records
  its best move when not stopped; the TT-read bestMove agrees on all 25 parity searches.
- Engine board = the Position at the last 50-move reset plus the Moves after it: repetitions are seen,
  the 1,024-entry game history never fills.
- Wall limits are exact through a timer in EngineHost (Pirarucu reads the clock every 65,536 nodes);
  a per-search StopHandle keeps a late stop or timer from reaching the next search.
- Hash: 16 MB TT, 2 MB pawn cache (ADR 0001 range). Node budget overshoot: at most a few quiescence
  nodes (1,004 for 1,000; 20,001 for 20,000).
- Benchmark trigger: a debug-only `@EntryPoint` (src/debug, never in release or Light's builder) runs
  the suite when `files/chess-bench` exists. The SDK allows one @EntryPoint, so if main ever needs one,
  the trigger moves into it. Numbers come from a debuggable build.
- Release APK unchanged (27,855,909 bytes): R8 drops the engine until a screen calls it. Debug APK
  +246 KB.
- Mac JVM (M3 Pro, JDK 17, 1 thread, 5 runs): ~1.9M nps P50 (1.7-3.0M by position); depth 14 in
  195 ms P50 / 331 ms P90; 3 s reaches depth 20 P50 (18-28). The LP3 run is v2 PR 2's gate.

## v2 PR 2: LP3 benchmark (facts and implementation choices, 2026-09-28)
- Harness fixes: `logcat -s ChessBench:I` (the old second spec `ChessBench:E` replaced the first and
  hid every Info line, so bench.sh never saw "done"); bench.sh exits 0 on "done", reads and validates
  `stay_on_while_plugged_in` before any change and restores exactly that value (delete if unset) on
  exit, Ctrl-C, TERM and HUP. `scripts/bench-test.sh` checks this against a fake adb (CI + ci.sh).
- Thread: the search always ran on `chess-engine` through `EngineHost.search`; logcat's tid == pid was
  only the main thread logging the lines. Each search line now carries `thread=` and `tid=` sampled on
  the searching thread; `BenchSuiteJvmTest` asserts it is the engine thread, not the caller's.
- Benchmark build type `benchmark`: not debuggable (aapt: no `application-debuggable`), dev-signed, not
  minified, `matchingFallbacks = release`. It alone owns `src/benchmark` and `src/testBenchmark`: the
  plugin bans srcDir, so a source set shared with debug is impossible; `-Pbench.debuggable=true` builds
  a debuggable twin of the same APK instead. Debug and release dex carry 0 bench references; release is
  still 27,855,909 bytes; the extractor takes 88 files and none from src/benchmark; the unsigned
  offline release build passes.
- Trigger without run-as: a file adb writes under `/sdcard/Android/data/<pkg>/files` is created
  `shell:ext_data_rw`, which the Tool cannot read (seen on the emulator), and the entry point has no
  Context or Intent. So bench.sh builds with `-Pbench.id=<fresh> -Pbench.runs=<n>` (BuildConfig,
  `buildConfig = true`) and the Tool runs the suite once per id, writing the id to its own
  `files/chess-bench-ran` first (no crash loop, no rerun of the same build).
- The LP3, 10 runs + warm-up, non-debuggable benchmark build: think-time nps P50 558,116 /
  P90 862,055 (all 120 searches: 567,309 / 831,009); time to depth 14 P50 693 ms / P90 1,151 ms; depth
  in 3 s P50 18 / P90 22 (16-22 by position: ruylopez 16, endgame 22). Engine thread `chess-engine`
  tid 12064 (pid and main thread 12029) on the A78 cores only (6: 111 samples, 7: 9). maxMemory 128 MB,
  32 MB used at the end. Thermal status 0 before and 0 immediately after.
- Same session, debuggable twin: nps P50 153,614 / P90 263,687; depth 14 P50 2,551 / P90 4,301 ms;
  depth in 3 s P50 14 / P90 19; cores 6-7; thermal 0/0. It matches the earlier debug-build run (158,566
  nps, 2,473 ms). Non-debuggable / debuggable: 3.6x nps at P50 (3.3x P90), 3.7x faster to depth 14.
- Against E2: 0.56M nps is inside the 0.3-1M band, so the 3 s default stands; Pirarucu passes the
  E11 speed gate (GO pending the owner's call). The Tool must be measured as Light's release builder
  ships it (minified, not debuggable); the benchmark build is the closest proxy without R8.

## Takeback rule corrected (orchestrator, 2026-09-28)
- F11's "Takeback while thinking = stop, then undo 2 plies" is wrong: during the computer's think
  the user's Move is the last ply, so undoing 2 would also remove the computer's previous reply, which
  it would then replay. RULING (as built on feat/v2-record): a Takeback cuts the event list back to
  just before the user's latest Move (1 ply while the computer thinks, 2 after it has replied), and
  stops any search first. No Takeback before the user's first Move or after the Game is over.
  ("after the Game is over" AMENDED by X1: Takeback stays on at a Result the computer's own Move
  made, and reopens that Game.)

## v2 PR 5 core: game record and resume (implementation choices, 2026-09-28)
- Code: `tool/src/main/kotlin/com/yarosz/chess/games/`, pure Kotlin, no UI (the game screen comes
  later). `GameRecord` = a Game plus what is recorded with it (user's Side, Level, Level-8 think
  time, Takebacks, Game Hints, date); `Pgn` writes and reads it; `GameData`/`GameStore` save it.
- Tags (B5/B7, F7): the Seven Tag Roster (Event "Game against the computer", Site "?", Round "-",
  White/Black "You"/"Computer"), then SetUp "1" + FEN when the start isn't the standard Position,
  then Termination, then ours, named like PGN's own: `Level` (1-8), `ThinkTime` (whole seconds, when
  set), `Takebacks`, `GameHints`. Termination is a sentence per Result: "White wins by checkmate",
  "Black wins by resignation", "Draw by agreement", "Draw by threefold repetition", "Draw by the
  50-move rule", "Draw by insufficient material", "Draw by stalemate"; none while the Game goes on.
- Game Events that aren't Moves are PGN-style comment commands in place: `{[%draw offer white]}`,
  `{[%draw accept black]}`, `{[%draw refuse black]}`. A resignation has none: a decisive Result the
  Moves don't reach by checkmate reads back as the loser's resignation (so ordinary PGN resignations
  read too). A draw the Moves don't show without an accept command is rejected.
- Reader: rebuilds through the core; rejects illegal or unknown SAN, a Result tag the Game doesn't
  reach, a movetext marker that disagrees with the tag, bad Level/counter values, a bad FEN. Skips
  comments (other than the commands, and those only outside variations), NAGs, `!?` marks, nested
  variations, `;` comments and `%` lines; ignores unknown tags; a bad Date becomes "????.??.??".
  Movetext lines wrap at 79 columns; tag lines don't wrap.
- One file, `games.json` (schemaVersion 1), not a PGN file per game or one `.pgn`: `{current: {pgn,
  fen}, finished: [{pgn}]}`, newest first, capped at 50. Ending a Game (current to finished) and F7's
  replacement (old Game to finished as "*", new one current) are then one atomic save, schemaVersion
  and unknown fields have a place (the PuzzleData rule: later schemas only add), and the save
  pattern is the one `.bak` of `puzzles.json`. Size: about 1-2 KB per Game, under 100 KB at the cap.
  The temp + rename + `.bak` + `.corrupt` code moved from PuzzleStore into a shared `SaveFile`, which
  both stores now use (PuzzleStore's tests unchanged and green).
- Resume: the in-progress PGN replayed exactly (Position, events, open draw offer, counters). The FEN
  checkpoint is the fallback when the PGN doesn't read (a file from a newer build): the Game restarts
  from that Position without its earlier Moves or counters. When both read, the PGN wins.
- Takeback (contradiction 6): cut the event list just before the user's latest Move, so it drops that
  Move, the computer's reply if there is one yet (F11's "takeback while thinking" is then one ply),
  and any draw event after it; the counter goes up by one; the user is to move. No Takeback once the
  Game is over (it goes to the history) or before the user's first Move. (AMENDED by X1: at a
  Result the computer's own Move made, the Takeback takes the Game back off the history.)
- Tests: 200 seeded random Games (the rules tests' generator, now `RandomGames`, a quarter from set-up
  Positions, ended by the rules, resigned, agreed or left unfinished, random counters) round-trip
  equal and re-write to the same text; hand-written PGN (the Opera Game with comments, NAGs, nested
  variations, `;` and `%` lines); every Result and Termination; SetUp/FEN starts; castling, promotion
  and disambiguation SAN; the store (round trip, `.bak`, unknown fields, the 50 cap's order, F7,
  Takeback counter, the checkpoint fallback).

## Opening book rulings (expert, 2026-09-28; supersedes B4's source detail)
Facts: database.lichess.org's standard rated monthly dumps are CC0 1.0 (2018-01: 5.47 GB, 17.9M
games; 2026-08: 30.1 GB). No official elite subset. Broadcasts are CC BY-SA; masters data is API-only;
nikonoel has no licence; TWIC is personal use only: all rejected.
- (1) Source: stream `lichess_db_standard_rated_2018-01.pgn.zst` (URL + SHA-256 pinned), no local copy.
  Filter: both players >= 2200; base + 40 x increment >= 180 s; Termination "Normal"; the first 20
  plies. Keep a (Position, Move) pair with >= 10 occurrences AND >= 5% of the Position's games; drop a
  Move with >= 30 games where the side playing it scores < 40%. Weight = game count scaled per
  Position to 16 bits; learn = 0. Credit Lichess in About.
- (2) At most 40,000 entries (<= 640 KB) in one book.bin; over the cap, raise the minimum count until
  it fits. Commit the entry count and the book.bin SHA-256.
- (3) Build: a Kotlin JVM CLI on our rules core (SAN, Polyglot keys from the spec's Random64 table,
  sorted big-endian 16-byte entries), as a mise task; no Python. Gate: our keys against the spec's
  published keys. The build and the game share the reader.
- (4) Levels: L1 no book; L2-4 to ply 8, pick proportional to sqrt(weight); L5-8 to ply 20, pick
  proportional to weight; out of book, or once the user leaves book, the engine for the rest of the
  Game. The book RNG seed is stored with the saved Game (resume and Takeback replay the same pick);
  the strip says nothing about book Moves; the Game Hint stays the engine's best Move (B5); lookup is
  by Polyglot key (transpositions covered), and the ply limit counts real Game plies.

## v2 PR 6: the Book (facts and implementation choices, 2026-09-28)
- Spec: https://hgm.nubati.net/book_format.html. `scripts/polyglot-random64.sh` generates
  `rules/PolyglotRandom64.kt` from the page (781 constants, none typed by hand; `--check`).
  `Position.polyglotKey` matches all nine published test keys, from the spec's FENs and by playing
  its moves. The en passant file counts whenever a side-to-move pawn stands beside the pushed pawn,
  legal capture or not (the spec says so explicitly), unlike our canonical FEN.
- Dump pin: SHA-256 `8ac6ff9d722a4bba1c1d72c700523408dff2e09cc52cbfe4e454289ca60e8d6b`, from
  Lichess's `standard/sha256sums.txt`; the build hashes the streamed bytes through a fifo and
  publishes only on a match.
- Result: 17,945,784 games read, 77,509 kept (0.43%, below the ruling's 0.60% sample estimate of
  about 107k; the Termination filter is the likely difference, not measured), 0 unparseable; 7,082
  entries in 4,801 Positions, 113,312 bytes, SHA-256
  `0e5b8eb75b6556cf66d8a9526c682abdc32bc340d7565c7137be7b404d8c311c`. The cap is far away, so the
  minimum count stays 10. Two streaming runs and a rebuild from the kept games
  give identical bytes.
- Choices beyond the rulings: games with a SetUp/FEN header are skipped; entries in Positions the
  Book can't reach from the start by book Moves within 20 plies are pruned (they could never be
  played, since leaving the Book is final), before the cap applies; weights are scaled so each
  Position's top Move weighs 65,535 (rounded, at least 1); ties sort by weight descending, then move
  code. The reader rejects a king's two-square step (Polyglot castles only as king takes rook) and
  checks every Move with the core.
- `BookPolicy.pick(book, start, moves, seed)` is pure: it replays the Game's Moves, returns null once
  any Move wasn't a book Move (either side) or past the Level's ply, and draws with
  `Random(seed * mix + ply)`, so a pick depends only on the seed and the ply. The game screen (PR 4)
  wires it in and stores the seed.

## v2 PR 3: Levels (tuned values and calibration method, 2026-09-28; docs/levels.md)
- Values (nodes per search / depth cap / N / margin cp): L1 60/2/4/100, L2 400/4/4/150, L3 1,000/-/3/80,
  L4 2,500/-/3/55, L5 6,000/-/2/35, L6 25,000/-/2/20, L7 120,000/-/2/15; L8 one plain search with
  Think time × 1,000 nodes/ms (3M/10M/30M), wall-capped at 3/10/30 s. Estimated LP3 time per Move
  (nodes / 558K nps): L1-L5 < 25 ms, L6 ~90 ms, L7 ~430 ms; L8 is clock-bound on the LP3.
- Method: Mac JVM only. Nothing installed (no Stockfish, cutechess-cli or python-chess), so a Kotlin
  match runner in the Tool's test source set (`LevelCalibrationTest`, `-Dcalibrate=...`), our rules
  core as referee, fresh engines per Game, seeded and node-based, so every run replays. A self-play
  ladder (80 Games per pair), a gauntlet against Karballo's limiter (the spike's flattened Karballo
  behind a line server, `spikes/karballo/flat/serve`, in its own process; since 2026-12-06 at
  `scripts/karballo-anchor/flat/serve`), a blunder profile (40
  middlegames × 5 seeds, judged at depth 12), and Level 1 against a random mover.
- Measured: ladder gaps +436 to +636 (span ~3,450); gauntlet gaps +164 to +394 (span ~2,020);
  cp loss 131/61/59/32/26/17/13/11, blunders per 40 7.4/3.2/2.2/0.6/0.6/0/0/0; Level 1 38.5/40 against
  random; Level 8 (3 s of LP3 nodes) 75/80 against Level 7 and 31.5/40 against full Karballo at 2M
  nodes.
- The 150-300 target cannot hold in self-play with a beginner at Level 1 and full strength at Level 8:
  self-play inflates gaps. The settings aim for even gaps. The gauntlet gaps (closer to human feel) are
  within or near the target.
- NO Elo labels (B2): Karballo's own labels measure 505 Elo apart from 500 to 1000 but 755 from 1000 to
  1500, so an "approx." label would be off by ~250 depending on the reference. Levels show by number.
  Labels wait for a Stockfish UCI_Elo gauntlet (B8).
Implementation choices beyond the log:
- The random pick is seeded by (Game seed, Ply), so it does not depend on what was searched before; a
  pick is uniform among the candidates. Sampling stops at the first search outside the margin, and N
  never exceeds the number of legal Moves.
- Move now below Level 8: the search in progress stops and keeps its last completed iteration (a
  candidate if within the margin), and no further search starts. Before the first search completes
  depth 1, the fallback Move plays (as in v2 PR 1). EngineHost.play enforces Level 8's Think time as a
  Move now, to the millisecond.
- G1's true eval = the first, unrestricted search at the Level's own budget (`LevelMove.trueScore`). At
  Levels 1-2 it is shallow (depth 2-4). If PR 4 finds draw answers noisy there, add a separate eval
  search on a small engine of its own (not the shared TT, which would strengthen the next Move).
- The transposition table carries over between the searches of a choice and between Moves. A Game
  replays exactly from a fresh engine; a resumed or taken-back Game on a warm engine may choose
  differently (PR 5 should replay from a fresh engine if exact replay matters).
- Levels 6-7 keep N = 2 with a small margin (20/15 cp), so repeated Games don't repeat.
- The margin shrinks from Level 2 up; Level 1's margin (100) is below Level 2's (150). Level 1's
  blunders come from its 60-node, depth-2 search: margin 400 with N = 6 had the same blunder rate (7.7
  per 40) but played ~280 Elo weaker in self-play, which would widen the Level 1-2 gap for nothing.
- CONTEXT.md gains Think Time and Move Now.

## Stockfish for calibration (owner, 2026-09-28)
- The owner approved installing Stockfish on the Mac (for example `brew install stockfish`) to
  calibrate the Levels against UCI_LimitStrength / UCI_Elo, "maybe later". When it's done, rerun
  LevelCalibrationTest's anchor mode against Stockfish and, if the fit is consistent, show
  "approx." Elo labels (B2). Until then the UI shows Levels only (v2 PR 3).

## v2 PR 4: the game screen (rulings and implementation choices, 2026-09-28)
Rulings the log didn't make, each chosen as the one most consistent with it:
- R4.1 Result strip: "Next" and Menu, where Next ("Start a new game") opens the new-game page. The
  brief's "Next / New game" is read as one button: a Result next to three buttons (Next, New game,
  Menu) has 51 dp left, which fits no Result in two lines (StripFitTest). (AMENDED by X1: at a
  Result the computer's own Move made, the row reads "Takeback · Next".)
- R4.2 The Game Hint's strip label is "Hint", its semantics label "Game Hint: show the computer's best
  Move" (F11). "Game Hint" next to Takeback and Menu leaves 0 dp for the status. The user's-Move status
  is "Your move", which wraps in the 67 dp those three buttons leave.
- R4.3 Takeback while the computer thinks (contradiction 2 keeps that strip to Move now and Menu) is in
  the Menu, where Takeback also sits on the user's Move. The "Takeback rule corrected" cut applies in
  both.
- R4.4 Game Hint = a plain Level 8 search at the default Think Time (3 s, 3M nodes), whatever the Game's
  Think Time (30 s would be too long to wait for a hint). While it runs the strip reads "Finding a Game
  Hint" with Menu, and the board stays live: a Move stops the search and nothing is counted. It shows
  (Puzzle Hint ring on the piece, target mark on its square) for 5 s or until the user's Move ("shown
  briefly", B5), and it is counted once shown.
- R4.5 Draw offers are made from the Menu, on the user's Move only (the true eval is the computer's own
  search, and while it thinks there is none for the Position). The answer shows in place:
  "Draw declined", or back to the board with the Result "Draw agreed". G1's terms: "past move 30" =
  the Position's move number > 30; "move >= 40" = move number >= 40; "10 more moves" = 10 of each
  side's, 20 Plies; "R + minor" = non-pawn material <= 8 (minor 3, rook 5), and no queen on the board.
  With no eval yet (only book Moves), the computer declines.
- R4.6 The true evals G1 needs are saved with the Game, as Lichess's `{[%eval -0.52]}` comment after
  each Move the computer searched (pawns, White's view), so a resume or a Takeback judges the next
  offer on the same evals. `GameRecord.evals`; a Takeback drops the evals of the Moves it cuts. A
  search stopped before depth 1 leaves no eval: on the emulator, Level 1 reported exactly 0.00 in
  lost Positions (a 60-node search can end before depth 1), which could feed G1's dead-level rule.
- R4.7 One Game seed (`Random.nextLong` at Start) drives both the Book pick and the Level pick, saved as
  the PGN tag `Seed`. "Random" picks the user's Side from the same seed.
- R4.8 Exact replay: at Levels 1-7 the engine forgets what earlier searches learned before each of the
  computer's Moves (`Engine.newGame`, cheap at these budgets), so a Move depends only on the Game, the
  Level and the seed, and a resume or a Takeback followed by the same Move gets the same reply.
  Level 8 keeps its table between Moves (it ends on the clock, so it can't replay exactly anyway) and
  clears it at each new Game. The calibration (v2 PR 3) carried the table between Moves at every
  Level; the effect of clearing it at Levels 1-7 was not measured, and is expected to be small next
  to the 164-394 Elo gauntlet gaps.
- R4.9 The computer's Move lands no sooner than 300 ms after the user's (A5's reply delay, so a book or
  Level 1 Move doesn't land with the user's), then slides in over 200 ms (F11).
- R4.10 The last mode lives in `mode.txt` (one word; missing = Puzzles), not in either mode's file: it
  is read before either mode loads (D6). The new-game choices (Level, Side, Think Time; first time
  Level 1, White, 3 s) and the board flip are new fields of `games.json`, schemaVersion still 1
  (fields only added). (KEPT by N2, file and words; AMENDED by N1-N2: the last mode's place opens
  over Home, not as the root.)
- R4.11 On relaunch with no Game in progress, the game mode shows the last finished Game at its Result
  (Next leads on). "Play the computer" in the puzzle Menu returns to the Game in progress, else opens
  the new-game page. "Puzzles" in the game Menu stops the computer's search until the game mode
  shows again; the Menu itself doesn't stop it, and keeps the screen on while it thinks
  (contradiction 4). (The Menus' "Play the computer" and "Puzzles" SUPERSEDED by N1-N2: Home's
  rows; leaving the board for Home stops the search.)
- R4.12 The new-game page names the Side choice "Play as" (White, Black, Random): CONTEXT.md avoids
  "colour". Think Time is offered on it only at Level 8, and in the game Menu only for a Level 8 Game,
  where it applies from the computer's next Move; the record's ThinkTime tag keeps the latest value.
- R4.13 Result copy is from the user's view: "You won by checkmate", "You lost by checkmate", "You
  resigned", "Draw agreed", "Draw by stalemate", "Draw by repetition", "Draw by the 50-move rule",
  "Draw: insufficient material" ("Draw by insufficient material" needs three lines next to Next and
  Menu).
- R4.14 Games rows read "2026.09.28 · Level 3 · Won" (Won, Lost, Draw, Unfinished). A tap opens that
  Game at its Result, with the user's Side at the bottom, for Review by the wheel; Back returns.
  (The "Back" text button SUPERSEDED by N3: the strip's back arrow.)
- R4.15 "Play from here" (F7) is deferred to v2.x: it needs its own entry on the puzzle screen, a
  "decided Position" test (an eval before the Game starts) and the "Ends your current game" copy.
  LEDGER.md lists it. GameData.startNew already saves the replaced Game as unfinished.
- R4.16 Game strips hold one line on the LP3, but for a Result. Seen on the LP3 (Akkurat): "Your
  move" wrapped to "Your / move" next to Takeback, Hint and Menu, and "Computer thinking" to
  "Computer / thinking" next to Move now and Menu; the emulator's Roboto fit both, and StripFitTest
  allowed two lines (R4.2 had accepted the wrap). A state label broken word by word reads as a
  fault, where a Result is a sentence at rest, like the first Puzzle's status, and keeps R4.13's two
  lines. RULING, each change the one closest to an existing ruling:
  - The user's Move: "Your move", Hint, Menu. Takeback leaves the strip for the Menu, where R4.3 put
    it while the computer thinks and where it already sat on the user's Move.
  - The computer thinking: "Thinking", Move now, Menu (Move now and Menu stay, per contradiction 2).
  - Review, on the game screen and on the Games page: "Review · 12 of 40" and Latest alone. Next at
    the Result, Menu and Back come back at the latest Position, one tap (or a click, or a tap on the
    board: R1.9, F2) away. Next to Latest and Menu even "Review · 99 of 99" needs two lines, and a
    Game passes 100 Plies at move 50.
  - Unchanged: "Finding a Game Hint" with Menu, "New game" with Menu, a Result with Next and Menu
    (R4.1) or with Back. (Back SUPERSEDED by N3's arrow, Menu by N4's mark.)
  StripFitTest checks the game strips at one line (`GameStrip.statusLines`: 2 only for a Result) with
  "Review · 9999 of 9999". Its stand-in was recalibrated on the LP3 screencaps of v2 PR 4 (DESIGN.md
  "The strip"): it reproduces both wraps and both one-line strips, measures every string at least
  1 dp wider than the LP3 did, and every room narrower. The puzzle strips are unchanged.
- R4.17 A wheel key's up and repeats go where its down went. Seen on the LP3: in Review, a click
  returned to the latest Position and also turned the flashlight on (the torch was requested by
  com.lightos). LightActivity asks the screen about a key's down, repeats and up separately and
  forwards every LightDeviceKeys key the screen doesn't take to LightOS; our screens took only the
  down, so LightOS got the up. RULING: a screen that takes a press takes its repeats and its up; a
  press it leaves alone goes to LightOS whole (down, repeats, up), which keeps R1.9's "otherwise return
  false" (brightness and the flashlight when Chess has no use for the wheel). An up with no down seen
  isn't taken. A repeat gets its press's answer without acting again. `WheelViewModel` and
  `TakenKeys` (tested on the JVM) hold the rule for every screen. Also on fix/v1-keyup for v1.
Implementation:
- `games/GameFlow.kt` (pure): `GameState`, `GameFlow`, `DrawJudge` (G1), `ComputerReply` (a book Move
  or a `LevelRequest`, plus whether to start from a fresh engine). `GameOwner` runs it on
  `EngineHost.shared`; a stale reply (after a Takeback, Resign or new Game) is dropped by comparing the
  Game it was asked for. The file is written after every change (a force-stop skips onAppPause) and
  at once in onAppPause, which also stops the search; onScreenShow re-runs the computer's turn.
- `GameStrip` (pure) picks the strip; StripFitTest measures every state it returns, every Result for
  both Sides, and the Games Review strips.

## Relay build decisions (2026-09-28)
Taken while building relay/ (docs/protocol.md v1.0), then checked against the code by review.
- H1 `seq` (the entry's place in the log, from 1) is the compare-and-swap key and the sync cursor
  (refines C4's "CAS on ply"). `ply` is still sent and checked: +1 for a `move`, unchanged for
  every other kind, because draw, resign, claim and rematch entries don't advance the Ply. Ply
  parity is checked for `move` and `claim` only.
- H2 The Relay stamps `side` from the seat secret; the phone never sends it.
- H3 The Relay checks timeout claims: only the side not to move may claim, and only once
  `now >= T + daysPerMove × 24 h`, where T is the latest `move`'s serverTime (the Game's
  `startedAt` before the first Move). A claim at the deadline itself is accepted. The Relay does
  not refuse a `move` sent after its own deadline; once it is stored, the claim is gone.
  (Stands; confirmed and refined by R3: which late kinds stay valid, and when the window closes.)
- H4 (superseded by R2: a `rematchOffer` now needs a closed log, and a `move` with `end: true`
  closes it.) The Relay can't see checkmate, stalemate or an automatic draw, so it accepts a
  `rematchOffer` on an open log, and the offer closes the log. The phone sends one only after its
  rules core has derived a Result.
- H5 Rematch join tokens are 256-bit (43 base64url characters) and not rate-limited; they expire
  48 h after the new Game is created (E8). Only the Seat that did not offer may answer, once
  (`rematchAccept` or `rematchDecline`). `/join` refuses any `joinToken` that isn't 43 base64url
  characters, so an Invite Code can't be redeemed there around the rate limit.
- H6 A Game created with an Invite Code lives in the Durable Object named `invite:<code>`, and its
  `gameId` is that object's id, so cancel and redeem of one code are serialised by one object.
  The object's operations don't await between reading and writing the Game, so exactly one of a
  cancel and a redeem wins. A code (and so its `gameId`) can be issued again only after its Game
  is deleted. A rematch Game gets a fresh unique id.
- H7 GET events returns `status` `waiting`, `active` or `closed`. Appended entries are pushed over
  the WebSocket to both Seats. One socket per Seat: a new socket closes the old one with 4001, and
  deleting the Game closes its sockets with 4004. A Game holds at most 2,000 entries (`log_full`,
  for every kind, terminal and rematch kinds included; superseded by R4: only `move`, `drawOffer`
  and `drawDecline` are capped). `daysPerMove` is 1, 3 or 7. Redemption by
  Invite Code is limited to 10 per 60 s per client IP (F11), counted before the body and the code
  are parsed.
- H8 Wrangler's `send_metrics` is false and Workers observability is off (C6). The Relay stores
  game ids, seat secret hashes, the invite's hash (kept after redemption only to tell a used token
  from a wrong one), times and the Game Events, including a rematch offer's join token. It stores
  no IP address and no name.

## Relay edge-case rulings (2026-09-28)
Expert rulings on the Relay's edge cases, with the facilitator's defaults for the follow-up
questions. Applied in relay/ and docs/protocol.md.
- R1 Draw offers. The Relay tracks `openDrawBy` (null, white or black) from kinds alone. A
  `drawOffer` comes only from the side not to move (it has just moved; G3 "offer with your move"),
  only at ply >= 1 and only while no offer is open; otherwise `403 not_your_turn` or
  `409 draw_already_offered`. `drawAccept` and `drawDecline` come only from the side to move, and
  only while the other side's offer is open; otherwise `409 no_draw_offer`. A `move` or a
  `drawDecline` clears the offer. GET events returns `openDrawBy`.
- R2 No `rematchOffer` on an open log (supersedes H4). A `move` carries an optional `"end": true`,
  set by the mover's rules core when that Move ends the Game (checkmate, stalemate, threefold, the
  50-move rule, a dead position). It closes the log and is part of the idempotent-retry
  comparison. A `rematchOffer` on an open log gets `409 game_not_over`.
- R3 Late Moves are accepted (H3 stands): a Game is lost on time only through a claim. The claim
  window opens at the deadline and closes when any `move` from the late side is stored; the
  opponent's clock then runs from that Move's serverTime. `resign`, `drawAccept`, `drawDecline` and
  a late `move` with `end` stay valid after the deadline.
- R4 The 2,000-entry cap applies only to `move`, `drawOffer` and `drawDecline` (supersedes H7's
  "for every kind"). `resign`, `drawAccept`, `claim` and the rematch kinds are exempt. The Relay has
  no N-ply draw rule.
- R5 Request bodies are capped at 4,096 bytes (`413 body_too_large`), checked on Content-Length and
  on the bytes read, so chunked bodies are capped too. WebSocket messages are capped at 256 bytes;
  a larger one gets `{type: "error", code: "bad_request"}`.
- R6 The version check on GET events, sync, join and live is enforced from the second major; the
  per-Game pin is stored now. The Kotlin client handles `400 unsupported_version` and
  `409 version_mismatch` on every endpoint.
- Default: a timeout claim is a one-tap "Claim win on time" button, never automatic (client).
- Default: an `end` flag that doesn't match the phone's own derived Result freezes the Game as
  "Out of sync" (C5), as for any other disagreement.
- Default: GET events returns `deadline`, the serverTime at which the side to move's time runs out
  (null while waiting or closed), so both phones show the same time left.
- Implementation reading: a closed log has no open offer, so `openDrawBy` is null once the log
  closes (by `drawAccept`, `resign`, `claim` or an ending `move`). A `drawOffer` at ply 0 gets
  `not_your_turn` (nobody has moved yet). `end` is either `true` or absent; `false` is a
  `bad_request`.

## v3 PR 1: the correspondence client core (rulings and implementation choices, 2026-09-28)
Code: `tool/src/main/kotlin/com/yarosz/chess/relay/` (protocol 1.0 types, `RelayClient`, the
`RelayTransport` seam, `OkHttpTransport`) and `correspondence/` (`GameLog`, `CorrespondenceGame`,
`CorrespondenceStore`, `Correspondence`, the sync engine). Pure Kotlin, no UI; tests on the JVM against
a fake Relay that mirrors `relay/src`.
- V1 The split. PR 1 compiles the client into the Tool and nothing calls it: no INTERNET in
  `lighttool.toml`, ToolMetadataTest, the privacy line ("Chess never uses the network. Nothing leaves
  this phone.") and ADR 0003 unchanged (D5 holds for v1/v2 as shipped). `NoNetworkYetTest` fails if
  Tool code outside the client constructs `OkHttpTransport`, `RelayClient` or `Correspondence`. PR 2
  brings together the permission, the new privacy copy and its ADR, the Relay's URL, the screens, the
  LightWork job and the live WebSocket.
- V2 HTTP library: OkHttp (5.3.2), used directly. It is already in the APK through the SDK's
  `ktor-client-okhttp`, so no dependency is added and the APK's contents and permissions don't change;
  C1 names OkHttp for the live WebSocket, so one library serves HTTPS and WSS; a blocking call on
  `Dispatchers.IO` fits a suspend LightWork job. Ktor would be a second layer over the same OkHttp.
  `RelayTransport` is the seam, so the choice is cheap to reverse. Plain HTTP only to 127.0.0.1 or
  localhost (the opt-in end-to-end test); the manifest allows no cleartext anyway.
- V3 Seat secrets (C3, F10): the generated manifest leaves `allowBackup` at Android's default (true),
  so anything in filesDir can be backed up. Every Correspondence Game, secrets included, lives in one
  file, `correspondence.json`, in the app's `no_backup` directory beside filesDir (what
  getNoBackupFilesDir returns; Auto Backup and device transfer never copy it), reached from filesDir
  because `android.content.Context` is blocked. One file keeps a pending entry and the Games it touches
  (a rematch and its offer) in one atomic `SaveFile` save. A restored phone has no Games (E6).
- V4 Timeout Claim in the rules core: `TimeoutClaim(side)` Game Event and `WinReason.TIME`. Only the
  side not to move may claim; the core has no clock, so `GameLog` checks the entry's serverTime against
  the Deadline (the latest Move's serverTime, or startedAt, plus days per Move). FIDE 6.9, exact case
  only: a claimant with a lone king draws (`DrawReason.INSUFFICIENT_MATERIAL`); no helpmate search for
  king-and-minor cases. PGN writes `{[%claim white]}` and "White wins on time"; UiCopy gains "You won on
  time" / "You lost on time" (unreachable against the computer; PR 2 owns the correspondence copy).
- V5 What the phone checks on every entry, its own included (`GameLog.check`): gameId, seq contiguity,
  the major of `v`, the digest's format, which fields a kind may carry, R1's draw parity, the side to
  move for a Move, the claim's Deadline, the rematch bookkeeping, then the rules core: the Move legal
  in its canonical UCI (castling only as the king's step; `e1h1` is refused on the wire), `ply`, the
  digest equal to Position.digest, and `end` equal to the core's Result. After each read it also
  compares the Relay's bookkeeping (latestSeq, latestPly, status, openDrawBy, deadline, rematch) with
  its own. Any refusal or disagreement stops the Game Out of Sync (C5); the refused entry never joins
  the log. An entry the phone already has must come back identical.
- V6 Versions (E9, R6): `unsupported_version` or `version_mismatch` from any endpoint, a Game view
  whose `v` has another major, or an entry of a kind 1.0 doesn't know, stops the Game as "Update Chess
  to continue this game" (not Out of Sync); its pending entry is kept for the updated Tool. Unknown
  fields are ignored; an unknown error code is treated like any other refusal.
  AMENDED by PV44 (2026-12-05): the stop records the Tool's version, and a Tool of another version
  lifts it when it opens, reads the Game again and sends the kept entry.
- V7 Conflict recovery (C8): after `seq_conflict`, or a refusal that a fresh read explains, the phone
  checks the new entries and drafts the pending entry again at the new place if it still makes sense,
  else rolls it back (`rolledBack`, for the screen to say so). Exception: a pending Move displaced by
  the other Seat's draw offer is rolled back even though it is still legal, so the user sees the offer
  before their Move declines it. A refusal the fresh read doesn't explain (the log didn't move) rolls
  the entry back; `claim_too_early` rolls the claim back. A pending entry the read shows stored (a lost
  response) is simply confirmed.
- V8 One pending entry per Game (C8) means a draw offer is its own entry, sent once the Move is stored
  and before the reply, and nothing (not even a resignation) can be queued behind a Move waiting to
  send. PR 2 may present "Send and offer a draw" as the two steps.
- V9 Lost responses that protocol 1.0 can't recover: a lost redeem or join response loses the Seat
  (the secret is returned once); a lost create response leaves an invite nobody holds, which expires in
  48 h. Open for protocol 1.1: a seat secret chosen by the phone, or an idempotency key on redeem/join.
- V10 Background sync (`Correspondence.syncAll`, the LightWork job's body, wired in PR 2): sends queued
  cancels and pending entries, then reads, five per `/v1/sync`, every open invite, every Game being
  played, and a Game that is over while its rematch can still come (our offer unanswered, or 48 h after
  the Result for the other Seat's offer). Stopped Games aren't read. `SyncReport.retry` maps to
  `LightJobResult.Retry`; the periodic job stays scheduled only while `waitingOnOpponent` (C2);
  `yourMove` feeds "Your move: N". It never throws. One `Correspondence` per process (a Mutex serialises
  the screen and the job).
- V11 Rematch (E8, F9): the offerer takes the other Side, same days per Move. The new Game is created
  with a join token first (online), then the offer is appended to the old log (may wait to send). The
  new Game's invite is cancelled by itself when the offer is rolled back (the other Seat offered
  first), declined, or its old Game forgotten. Accepting joins first, then appends `rematchAccept`.
- V12 Invite cancel (G2): queued while offline; the row and its slot go only once the Relay confirms;
  `invite_redeemed` turns the row into the Game; `game_not_found` drops it.
- V13 The cap of five (E7, F9) counts open invites (a rematch's included) and Games being played; a
  stopped Game counts until the user forgets it (`forget`, allowed once a Game is over or stopped).
  Finished Games stay on the phone, the newest 50 by when they closed.
- V14 Time: the phone estimates the Relay's clock from the offset at its last response, only for the
  claim button and time left; the Relay's stamps decide (C2). A claim the estimate allows but the Relay
  refuses is rolled back as too early.
- V15 Tests: the fake Relay (`FakeRelay`, test sources) follows `relay/src` route by route; bad weather
  (`FlakyTransport`: offline, lost response, duplicate, 503 restart) and interleavings are injected
  per request. The property test's defaults are 40 seeds × 250 steps (`-Dcorrespondence.seeds=`).
  `RelayEndToEndTest` runs only with `-Drelay.e2e=<local Worker URL>` (relay/README.md).

## v3 PR 2 (expert rulings, 2026-09-28)
A fresh chess-expert agent's rulings on v3 PR 1's open questions (LEDGER.md "Open questions for PR
2"), recorded before building.
- W1 Privacy. Once the Relay URL is set, the About line (UiCopy.PRIVACY, README) becomes: "Chess uses
  the network only for Games with a friend: it sends their Moves to its Relay, with no name or
  account, and the Relay deletes them 30 days after the last Move. Puzzles and Games against the
  computer never leave this phone." The retention clause must match what relay/ does; the maintainer
  approves the final wording (a LEDGER item). ADR 0004 "The Relay is Chess's only network, and only
  for Correspondence Games" supersedes ADR 0003's no-INTERNET sentence and its last paragraph:
  (1) Chess declares INTERNET and talks to one host, the Relay, over HTTPS/WSS only. (2) It sends a
  request only while this phone holds a Correspondence Game or an open invite, or when the user
  creates or redeems a code. (3) It sends no names, accounts or telemetry, and the Relay keeps no IP
  logs (C6, H8); Puzzles and the computer stay fully offline. NoNetworkYetTest is replaced by a test
  that a Tool with an empty correspondence store makes no transport call and schedules no LightWork
  job.
- W2 One action, two entries. While a Move waits for confirmation (F11), the Menu offers "Send and
  offer draw". The phone holds the offer locally (not a second pending entry, V8), sends the Move,
  then sends the drawOffer once the Move is stored. Until the opponent moves, the Menu also offers
  "Offer draw" on its own. An offer refused because the opponent already moved: "Offer not sent".
- W3 No clock warning (V14, C2).
- W4 Strip copy, one line each (R4.16; every string in StripFitTest):
  - your move: "Your move · 2d" + Menu (one unit, rounded down: 2d / 5h / 40m; rounding SUPERSEDED by W12);
  - a Move chosen, not confirmed: its SAN + Send + Undo;
  - "Sending" + Menu, with the board locked;
  - "Not sent" + Retry + Menu;
  - "Their move · 2d" + Menu;
  - "Live · Your move" / "Live · Their move" + Menu (PR 3);
  - "Draw offered" + Accept + Decline (a Move also declines);
  - "Time is up" + "Claim win" + Menu (semantics label "Claim win on time"; the full label if it fits);
  - "Out of sync" + Menu, the Menu's first row "This game stopped: the two phones disagree.";
  - "Update Chess" + Menu, the Menu row "Update Chess to continue this game";
  - "Game deleted" + Menu (the Menu's first row SUPERSEDED by W13); "Seat lost" + Menu;
  - the invite page: "Expires in 47h" (a fresh invite now reads "48h", SUPERSEDED by W12) + Cancel (second tap "Tap again to cancel") + Menu;
  - a Result: R4.13's copy plus "You won on time" / "You lost on time", with Rematch + Menu;
  - "Rematch sent" + Menu; "Rematch?" + Accept + Decline;
  - a rolled-back claim shows "Not yet" for 5 s.
- W5 Keep 50 finished (V13). They show in the existing Games list, merged newest first, with the
  Opponent Label where the Level goes ("2026.09.28 · ABCD · Won"). Each kind keeps its own cap of 50
  in its own file. A finished Game stays in the Play a friend list only during V10's rematch window.
- W6 Screens:
  - The Menu entry "Play a friend", or "Play a friend · Your move: 2" when that count is above 0.
    (The entry SUPERSEDED by N1 and N5: it is Home's row, with the same words, and no Menu has it.)
  - The Play a friend page lists, in E7's order: your Move first, soonest time left first; then their
    move; then invites; then stopped Games. Rows look like "ABCD · Your move · 2d". The bottom buttons
    are "New game" and "Enter code".
  - At 5 slots (V13, F9), both buttons show lightened, with "Finish a game first".
  - New game: "Play as" White / Black / Random, "Days per move" 1 / 3 / 7 (default 3, C2), then
    "Create code".
  - The code shows as 8 Crockford characters, ABCD-EFGH, the largest text on the page and alone on
    its line. Below it: "Tell your friend this code. It works once, for 48 hours."
  - Enter code: one field on the LP3 keyboard, then "Join" (InviteCodes.normalize). Errors: "Not a
    code" / "No such code" / "Code already used" / "Try again in a minute" / "No connection".
  - The Opponent Label defaults to the first four characters (F11). The game's Menu adds "Rename",
    local and never sent.
  - Rematch is at the Result (V11). When the cap is full: "Finish a game first".
  - "Forget game", with the second tap "Tap again to forget", once the Game is over or stopped.
- W7 Background sync:
  - A periodic LightWork job every 1 h, only while some Game waits on the opponent (C2, V10).
  - A one-off C8 job for a pending entry, with Retry backoff.
  - syncAll also runs when the Tool opens and when Play a friend or a Correspondence Game comes on
    screen.
  - The WebSocket only while that Game's board is on screen, pinging every 5 s, closed in onAppPause:
    DEFERRED to v3 PR 3.
  - Nothing appears on the LightOS side. No push (F1).
  AMENDED by PV52 (2026-12-06): the periodic job runs at an adaptive cadence (15 min to 3 h), also
  while a Deadline Reminder is still to give, and posts Chess's one notification.
- W8 The Relay URL is a committed constant, RelayConfig.URL, empty until the maintainer deploys (Light
  builds from the public commit).
  - Debug and emulator builds may override it with -Prelay.url, through generated source in the debug
    source set only.
  - While it is empty: no "Play a friend" entry, no LightWork job, and About keeps the old line.
  - Tests: the URL is empty or https:// (cleartext only to 127.0.0.1 in debug).
  - release-check.sh refuses a release that declares Chess's own INTERNET while the URL is empty.
    INTERNET is already merged in from the SDK, so the check keys on lighttool.toml's declared
    permissions.
- W9 Fix V9 now, before any deploy: the phone chooses its own seat secret (32 random bytes,
  base64url), sends it on redeem and join, and the Relay stores its SHA-256 (C3). A retry with the
  same secret is idempotent. Folded into protocol 1.0, since nothing is deployed and no Game pins a
  version: docs/protocol.md, relay/ with its tests, and the Kotlin client with its fake Relay. A lost
  create response is still accepted (the code expires in 48 h).
- W10 Also in PR 2:
  - A Game against the computer and Correspondence Games coexist, in separate files and owners.
  - The engine never touches a Correspondence Game: no Game Hint, no Book, no evals, and no Takeback
    (contradiction 6), enforced in code with a test.
  - mode.txt gains "friend" (D6, R4.10).
  - The user's Side at the bottom, no flip (G3). The screen-on rule is contradiction 4. The Moves
    page is allowed.
  - Back mid-send is safe (C8).
  - Copy for every Refusal in UiCopy + StripFitTest: CAP_REACHED "Finish a game first", NOT_SAVED
    "Couldn't save", NO_SUCH_GAME "Game deleted".
  - The Menu's "Your move: N" counts only Games that are the user's Move and not Stopped.
  - Before merge: a device check of LightWork in Doze on the LP3 (orchestrator, under the lease), and
    one two-phone Game in bad weather on the emulator plus a JVM fake phone.
- New CONTEXT.md terms: Days per Move (avoid: time control, clock); Time Left; Opponent Label;
  Pending Entry (avoid: queued move, outbox); Stopped (Out of Sync, Update Chess, deleted, Seat lost;
  avoid: frozen, broken). UI vocabulary for docs/domain-ignore.txt: Play a friend, Enter code, Forget
  game.

## v3 PR 2 (implementation, 2026-09-28)
Rulings the log didn't make, each the one most consistent with it, taken while building W1-W10.
- Y1 W9 on the wire: redeem sends `{ v, seatSecret }`, join `{ v, seatSecret, joinToken }`; the reply
  no longer carries the secret. The same code or token with the same secret answers `200` with the
  same Seat and `startedAt` however far the Game has gone; another secret gets `409 invite_used`; a
  missing or malformed secret, or the creator's own, `400 bad_request`. Create is unchanged (V9's lost
  create response stays accepted). SUPERSEDES V9's "open for protocol 1.1".
- Y2 The phone saves its chosen secret as a `PendingSeat` (in `correspondence.json`, `seats`) before
  sending; a Seat being taken holds a slot of the five, is shown on the page as "ABCD-EFGH · Not
  sent" (a tap sends it again), and is sent again by syncAll. A refusal drops it (but
  `rate_limited`); no answer keeps it. A rematch's join works the same, then appends rematchAccept.
- Y3 W8's override: `-Prelay.url` goes into the debug build type's generated BuildConfig
  (`RELAY_URL`); every other build type's is `""`, set in defaultConfig, and `RelayConfig.url` reads
  `BuildConfig.RELAY_URL.ifEmpty { URL }`. Chosen over a debug-only Kotlin class or @EntryPoint: main
  code can't name a class that release lacks, and an @EntryPoint runs after the first screen is made
  (LightSdkApplication launches it on Dispatchers.Main), so the first screen could miss the override.
  Cleartext: `src/debug/AndroidManifest.xml` merges a network security config allowing 10.0.2.2 and
  127.0.0.1 only; `OkHttpTransport` accepts http:// only to those and localhost (`RelayConfig.allowed`).
  AMENDED by PV58 (2026-12-06): debug's `RELAY_URL` is staging when `-Prelay.url` is absent, and
  benchmark's is staging; only release keeps defaultConfig's `""`.
- Y4 W8's release check is its own step, `scripts/release-check.sh relay` (in `all`), not part of
  `apk`: lighttool.toml declares INTERNET now (W1) while the URL stays empty until the deploy, so
  `apk` (which pins INTERNET as declared) passes and `relay` refuses the release until the URL is set.
  The public-content scan allows `10.0.2.2`, the emulator's fixed host alias.
- Y5 W1's retention clause: relay/ moves a Game's deletion to 30 days after every append (any kind)
  and deletes an unredeemed invite at 48 h, so "30 days after the last Move" isn't exact. The line
  reads "the Relay deletes each Game within 30 days of the last thing either phone sent it." ADR 0003's
  "last paragraph" W1 names is read as its privacy sentence; its other paragraphs stand.
- Y6 The friend mode (mode.txt `FRIEND`, the enum's name as the other modes are written) makes the
  Play a friend page the Tool's first screen, as the game mode makes the Game's board. With the URL
  empty the friend mode shows Puzzles. The page's Menu is in the top bar: New game and Enter code
  leave the strip no room for it; that Menu offers Puzzles, Play the computer, Games and About.
  (SUPERSEDED by N2 and N7: the page opens over Home, and has no Menu.)
- Y7 A chosen Move's strip has four buttons (SAN, Send, Undo, Menu): W4 names Send and Undo, W2 puts
  "Send and offer draw" in the Menu while the Move waits, and StripFitTest holds it to one line. It is
  the only strip past contradiction 2's three. (AMENDED by N4: Menu is the mark, so the SAN sits
  beside two text buttons, Send and Undo, within contradiction 2's three.)
- Y8 Second taps (Cancel, Forget game, Resign) stand until the second tap or another page, as Resign
  does against the computer. "Tap again to cancel" shows next to Cancel alone: next to Cancel and
  Menu it needs two lines.
- Y9 "Draw: dead position" is a Correspondence Game's copy for `DrawReason.INSUFFICIENT_MATERIAL`
  (a dead position, or FIDE 6.9's claimant with a lone king): "Draw: insufficient material" needs
  three lines next to Rematch and Menu. The Games page's Review keeps R4.13's copy (next to Back it fits).
- Y10 Notices (5 s, W4): "Not yet" for a claim rolled back, "Offer not sent" for a held or pending draw
  offer the opponent's Move overtook (W2), and the Refusal's copy for any other refusal the Game's own
  state doesn't show. Refusal copy beyond W10's three: "Not allowed now", "This game stopped", "Not a
  code", "No such code", "Code already used", "Your friend joined", "Try again in a minute", "Update
  Chess", "No connection", "The game moved on", "Not yet".
- Y11 W7's jobs: `friend-sync` (periodic, 1 h) and `friend-send` (one-off). The periodic job is
  enqueued when some Game starts waiting on the opponent and cancelled when none does (the job itself
  cancels it when it finds nothing waiting). The one-off job is enqueued only after the user's own
  action leaves something unsent, never by a job (LightWork's REPLACE would cancel the running one); it
  returns Retry while something waits. No job is scheduled, and no request sent, while the store holds
  nothing to send or read (`Correspondence.hasWork`).
- Y12 Until v3 PR 3's live socket, a Correspondence Game's board syncs once a minute while it is on
  screen, the screen awake (contradiction 4) and the Game waiting on the opponent, so a reply shows
  without leaving the board. It stops with the screen timeout, on pause and off screen.
- Y13 W5's merge: Games against the computer carry only a date, so the Games page merges by date,
  newest first, and on the same date the Games against the computer come first.
- Y14 W10's engine boundary is held by BoundaryTest on the source: no `correspondence/` or `Friend*`
  file names the engine, the Book, the Level player, GameOwner, GameFlow, evals, Hints or Takeback,
  and `FriendButton` has no Hint, Takeback or Move now. The same test replaces NoNetworkYetTest: only
  FriendOwner constructs the client, after the URL check, and no Puzzle or computer code names it.

## v1 smoke fixes (orchestrator, 2026-09-29)
- S1 Reconciles A9 with D7. A9 asked About for "per-puzzle lichess.org/training/<id> as text"; D7,
  which built About, lists only the Lichess CC0 credit and dump date, and About is one page for the
  whole Tool, so no screen showed a Puzzle's id. RULING: About keeps D7's credit unchanged; the
  per-puzzle part of A9 moves to the Menu, the one screen opened from a Puzzle: a plain row under
  About, "Puzzle <id>" over "lichess.org/training/<id>", for the Attempt on screen (a Missed replay's
  own id). Text only, never a link: the phone has no browser and Chess never uses the network (D5).
  The address gets its own line because Android broke it at a slash when it shared one with the id
  (emulator); each line fits 360 dp whole with the widest id (`StripFitTest`). (The placement
  SUPERSEDED by N8: the lines end About.)
- S2 The save file keeps up with every result (A8, "written on every result"): a background save
  follows every change to what the file keeps except the Moves of the Attempt on screen, which is
  the Attempt's state, `done`, `solutionShown` and "Try again". Seen on the emulator: after a wrong
  Move, the Failed result reached the file only in onAppPause, so a kill at the result relaunched
  into the Puzzle mid-way. A relaunch in Try Mode after a wrong Move reads "Try again", as before the
  kill. Scoring stays on the Attempt's own transitions (A3), so a relaunch never scores twice.
- S3 Back is page-aware: each Menu page is its own screen on the SDK's back stack, so system Back
  from Player Rating, Missed or About returns to the Menu, as the arrow does, and the Menu returns to
  the Puzzle. System Back can't be intercepted by a screen (PLATFORM.md), which is why pages that were
  only state inside one screen skipped the Menu. Back from the puzzle screen still closes the Tool.
  (That last sentence SUPERSEDED by N2: it goes to Home.)

## Pieces: an original CC0 set (2026-09-29)
- P1 SUPERSEDES R1.7's piece source (cburnett), D7's cburnett credit, and F11's "cburnett only" and
  "Icon: gray cburnett knight" (one set, now this one; see the icon below); the rest of R1.7 stands,
  including the conversion to ImageVector at build time (`scripts/build-pieces.py`). RULING: the
  pieces are Chess's own drawings, twelve SVGs in `art/pieces/` released under CC0 1.0 Universal
  (`art/pieces/LICENSE.txt`), not derived from cburnett or any other set. The owner approved the
  design as drawn; a change to a drawing is a design change and goes back to the owner.
  - Style: LightOS's glyph style, geometric and flat on a 45 × 45 viewBox, no shading or texture.
  - One silhouette per piece. Black is that silhouette, solid, with thin white cuts where needed (the
    bishop's slot, the knight's eye).
  - White is its outer-line twin: the same silhouette filled white over a wider black stroke painted
    first, with thin black cuts, so a white piece keeps an edge on the light square as well as the
    dark one. The converter keeps each file's path order for this; `PieceVectorsTest` pins it.
  - Credit: one line, "Pieces: original drawings made for Chess, released under CC0 1.0 (no rights
    reserved).", in NOTICE, the README and About (`assets/about/notices.txt`). With cburnett gone,
    About no longer reproduces a BSD licence. (Wording SUPERSEDED by P2, for two sets; this set now
    lives in `art/pieces/geometric/`.)
  - The Tool icon is unchanged: Light's plugin generates the manifest with no `android:icon`,
    `lighttool.toml` has no icon field, a hand-written manifest fails the build, and LightOS lists
    Tools by label. When Light offers a way to set one, it is this set's knight (the owner has a
    white-on-black and a black-on-white version), not a cburnett knight.

## v1 review follow-ups (orchestrator, 2026-09-29)
- V1 A save at a result whose Moves don't replay against the Solution (only a damaged file does
  this) resumes at the result, with no Moves on the board, its state and the result strip's delta
  kept. It no longer restarts from the setup Move, where finishing it again scored or recorded a
  Solved or Hinted Attempt twice. An Attempt under way still restarts from the setup Move (F1).
- V2 An Attempt state this build doesn't know, in a Missed or history row, reads as Failed
  (`coerceInputValues` needs a default), so a newer build's file stays readable. An older build that
  rewrites the file writes Failed back: a new state therefore needs a new schemaVersion and its own
  migration, as the compatibility rule in `PuzzleData` implies.
- V3 Band files are read ahead on a background thread instead of choosing the next Puzzle
  asynchronously: the choice stays at the result (D1) and the strip behaves as before. Read ahead:
  the Bands for the Player Rating after a win, a loss or no change, when a rated Attempt starts or the
  rating changes; every Missed Puzzle's line when the Missed page opens. The seed screen's pick is
  not read ahead (once per install or Reset rating). A tap that outruns the read ahead reads the file
  on the main thread, as before.
- V4 Assets: the SDK reads them only through `SealedLightContext.readAsset`, which holds the
  screen's activity; `Context`, `LocalContext` and casts to it are blocked. The application's assets
  are reachable only around the SDK (an `AndroidView` factory's context, or Compose's
  `LocalResources`), which Chess doesn't do. RULING: the owner reads through the latest screen that
  asked for it, so a relaunch releases the old activity; the owner holds at most the latest one. A
  real fix needs an application-level asset reader in Light's SDK (a question for Light).
- V5 The stage clock restarts only when the Attempt on screen changed, and a slide is cleared once
  it has played or once its Move is no longer the latest (`slideAfter`, `restartsClock`).
  (EXTENDED by Z1: the user's tap-tap Move slides too, under the same rules.)

## Pieces: two sets, the player's choice (owner, 2026-09-29)
- P2 EXTENDS P1 to two sets and SUPERSEDES F11's "no v1 settings" for this one choice. RULING: the
  player chooses the Piece Set (CONTEXT.md) from two, both Chess's own drawings under CC0 1.0 in
  `art/pieces/` (one `LICENSE.txt` for both): geometric (`geometric/`, P1's set) and rounded
  (`rounded/`, drawn from circles, capsules and rounded rectangles; `rounded/tools/` generates its
  SVGs). The owner approved both as drawn; P1's design rules hold for both, and a change to either
  goes back to the owner.
  - Geometric is the default, for a new player and for an existing save.
  - The Menu shows the choice as a row, "Pieces · Geometric", between Missed and About; a tap moves to
    the next set ("Pieces · Rounded", then back) and stays on the Menu. The Puzzle id row stays the
    Menu's last row (S1). The Menu page doesn't scroll, so the row takes no wheel key (R4.17).
    (The placement SUPERSEDED by N1 and N5: the row is Home's, between Games and About, and no Menu
    has it; the Puzzle id by N8; the wheel by N10, as Home scrolls on the LP3.)
  - The board and the promotion picker draw the chosen set. It changes nothing about play.
  - Saved: `pieceSet` in `puzzles.json`, v1's only save file, written at once like every other kept
    change (S2). It outlasts a relaunch and Reset rating (F5 resets only the Player Rating). A file
    without it, or with a set this build doesn't know, reads as geometric (coerceInputValues, as V2).
    No schemaVersion bump: the field is only added, and no field an earlier schema knows changes
    meaning. An older build ignores it and, if it rewrites the file, drops it, so the player sees
    geometric again: a lost look, never a wrong result. V2's reason for a bump (an older build
    writing a different meaning back) doesn't arise. When v2 adds its own save file (D6), the Piece
    Set may move to a Tool-wide one, with a migration.
  - Credit: P1's line, reworded for two sets and identical in NOTICE, the README and About
    (`assets/about/notices.txt`): "Pieces: original drawings made for Chess (two sets), released
    under CC0 1.0 (no rights reserved)." `ToolMetadataTest` checks all three. `LICENSE.txt` is titled
    "Chess pieces", so it doesn't read as a work of Light's.
  - `scripts/build-pieces.py` converts both sets into `PieceVectors` and now fails loudly on numbers
    after Z (it looped forever) and on any attribute it doesn't understand (it dropped them);
    `--self-test`, which `--check` runs in CI, covers both.

## Forward merge: v2 on v1 0.1.0 (orchestrator, 2026-09-29)
v2 (feat/v2-play) takes main's v1 release, the smoke fixes (S1-S3), the new pieces (P1, P2) and the
review follow-ups (V1-V5). Two rulings reconcile them with v2's Menus and save files:
- M1 Reconciles P2's placement with v2 (D6's second save file, R4.11's two Menus). RULING: the Piece
  Set stays one Tool-wide choice, and every board draws it: the puzzle screen, the game screen, a
  finished Game from Games, and each one's promotion picker. It stays in `puzzles.json` (P2's
  field, its compatibility rule unchanged); `games.json` doesn't copy it, and the game screen and
  the Games Review read it from the puzzle owner. P2's "may move to a Tool-wide file, with a
  migration" is left for a second Tool-wide setting: one field doesn't need a third file. The row,
  "Pieces · Geometric", sits just above About in both Menus: the puzzle Menu reads Player Rating,
  Missed, Play the computer, Pieces, About, then the Puzzle id row, still last (S1); the game Menu
  ends New game, Games, Puzzles, Pieces, About. A tap moves to the next set and stays on the Menu.
  (The row's place SUPERSEDED by N1 and N5: it is Home's, and neither Menu has Pieces, Games,
  Puzzles, About or the Puzzle id, N8. The Tool-wide choice and every board drawing it stand.)
- M2 Applies S3 to v2's pages: New game, Games and Moves are each their own Menu screen on the back
  stack, so Back (the arrow or the system's) goes one page up to the Menu. Start leaves the Menu for
  the board, as a reset or a Missed replay does. New game opened from the Result's Next is its own
  screen over the board, so Back returns to the board. A finished Game opened from Games goes back to
  Games. (AMENDED by N2 and N5: Games is Home's page, not the Menu's; New game opened from Home is
  replaced by the board on Start, and sits over no board until then.)
- M3 V4 holds for the game owner too: `GameOwner` reads the Book through the latest screen that asked
  for it, as `PuzzleOwner` reads the Pack, so a relaunch releases the old activity.
- M4 Fixes M1 on a cold start into the game mode (PR 2 review): the game screen waited only for
  `games.json` and drew the default set until the puzzle owner had read `puzzles.json` and the first
  Puzzle's Band (about 250 KB), and the game Menu had no Pieces row until then. RULING: the puzzle
  owner reads `puzzles.json` first and publishes its Piece Set before any Band is read; the game
  screen draws no board until it has both its file and the Piece Set, and the game Menu and the Games
  Review read the set from there. Only a small file stands before the first frame, as `games.json`
  already did, so the Game isn't slowed; waiting for the whole puzzle session would have put the Band
  read in front of it. A tap on Pieces before the first Puzzle is read is kept and applied to it.

## Forward merge: v3 on v2 and v1 0.1.0 (orchestrator, 2026-09-29)
feat/v3 takes feat/v2-play after its forward merge above (M1-M3). These were M4 and M5 on
feat/v3; main's M4 above (a v2 review fix) reached main first, so they are M5 and M6 here.
- M5 M1 reaches Play a friend: the Correspondence Game's board draws the Piece Set, and its Menu
  has the Pieces row just above About; the Play a friend page's Menu (MenuScreen) has it above About
  too, as the puzzle and game Menus do. Still one choice, kept in `puzzles.json`. (The Pieces rows
  SUPERSEDED by N1, N5 and N7: the row is Home's, and the Play a friend page has no Menu.)
- M6 M2's pages: the Play a friend Menu's Play the computer opens the new-game page as its own
  screen when no Game is in progress (R4.11), and Games and About are their own screens (S3). The
  Correspondence Game's own Menu (FriendScreen: Moves, Rename) still keeps its pages as state in one
  screen, so system Back there skips to the board: S3 isn't applied to it yet (LEDGER.md). (FIXED by N6.)
  (The Play a friend Menu SUPERSEDED by N7: Home opens the new-game page, Games and About.)
- M7 M4 reaches Play a friend (the merge of main after 0.2.0): the Correspondence Game's board and
  its Menu's Pieces row read the Piece Set the puzzle owner publishes before any Band, as the game
  screen does, and so do the Play a friend page's Menu and the game Menu's row. (The rows
  SUPERSEDED by N1 and N5: Home's Pieces row reads the set the same way, waiting for it, M4.)

## Stockfish calibration (2026-09-29; docs/levels.md "The Stockfish gauntlet")
- Facts: Stockfish 19 (Homebrew; 17.x no longer offered), Mac only, run as a UCI process from
  `LevelCalibrationTest` (`-Dcalibrate=stockfish`), never in the APK, the runtime classpath or the
  repo; the mode skips when no `stockfish` is on PATH. No cutechess-cli: our rules core referees.
  `UCI_LimitStrength`, `UCI_Elo`, Threads 1, Hash 16, a fixed 1,000,000 nodes per Move (the pick
  depth, 1 + level, was reached on every Move up to 2700 and on 97.9% at 3000). Our Levels as on the
  LP3 (Level 8 = 1,674,000 nodes); the 20 openings × 2 colours; seeded on our side, clock-seeded on
  Stockfish's.
- Measured (1,280 Games, 80 per pairing, 4 h 40 min): Level 1 below 1320 (9/80 against 1320; ~960
  extrapolated), Level 2 1263 [1194, 1330], 3 1472 [1410, 1535], 4 1738 [1679, 1796], 5 1984 [1920,
  2047], 6 2390 [2326, 2453], 7 2628 [2565, 2692], 8 2948 [2888, 3008] (95% likelihood intervals,
  settings fixed at their labels).
- Contradiction: B2's "approx." labels need a consistent fit, and this one isn't. Seen from our
  Levels, the settings' steps are 463, 233 and 245 Elo from 1320 to 1700, 2100 and 2500, not 380,
  400 and 400 (free fit: 1700 +143 off its label, 2500 -179), and Level 5's scores against 1700 and
  2100 fit no single rating (p = 0.0003). The test, set before the fit: every Level at p >= 0.01 and
  every shared setting within ±100 of its label. Both parts fail.
- RULING: no Elo labels. The Level picker stays numbers only (v2 PR 3); B2 and B8 stand, and the
  estimates stay in docs/levels.md, not in the UI.
- Caveat for a rerun: the settings were calibrated at 120 s + 1 s (several million nodes per Move).
  A side run suggests they get stronger with the budget (Level 2 against 1320: 10/24 at 100K, 4.5/22
  at 3M), though not significantly at 20-24 Games a cell. A 3M-node gauntlet (about 15 hours with 8
  threads) is the next thing to try before giving up on UCI_Elo labels.

## The Relay's address (owner, 2026-09-29)
- W11 The Relay's URL, which W8 left empty until the deploy, is `https://chess-relay.yarosz.com`:
  `RelayConfig.URL`, committed. It is a Worker custom domain on the maintainer's `yarosz.com` zone, in
  the same Cloudflare account as the Worker, bound to the `chess-relay` Worker by the maintainer's
  infrastructure code, not by wrangler: `relay/wrangler.jsonc` has no `routes`, and `wrangler deploy`
  uploads the Worker and its Durable Object migration only, so it never creates DNS. Why: the Tool
  can't change the address it ships with, and a subdomain of a domain the maintainer owns survives a
  move of account or host, which a workers.dev address (named after the account) doesn't. It is
  first-level (`chess-relay.`, not `relay.chess.`), so the zone's Universal SSL certificate covers it
  with nothing to buy. `workers_dev` is `false`: one public address, the one the Tool ships. A debug
  build still takes `-Prelay.url` for a local Worker (W8, Y3); release,
  and a debug build without it, use this URL. The URL is set before the deploy, so a release waits
  on `/health` answering there as well as on `release-check.sh relay` (RELEASING.md).
  AMENDED by PV40 (2026-12-05): the address the Tool ships from 0.7.0 is `https://chessfax.com`;
  this one stays served for 0.6.x, and the Worker is renamed `chessfax`.
  AMENDED by PV58 (2026-12-06): only release uses the committed URL. A debug build without
  `-Prelay.url`, and every benchmark build, use staging, `https://staging.chessfax.com`.

## Captured Pieces under the board (owner, 2026-09-29)
- P3 RULING, from the owner's review of a mock-up drawn on the LP3's layout: every board in a Game
  shows the Captured Pieces (CONTEXT.md) in one row under the board: the game screen against the
  computer, a Correspondence Game's board, and Games Review. A Puzzle's board never does (a Puzzle
  starts mid-Game, so captures mean nothing there), and its strip is unchanged.
  - Place: the strip's top band, the gap between the board's bottom edge and the strip's text.
    (SUPERSEDED by E4: the row sits at the left of the action row, beside the buttons; and E4 by E12:
    the row is the action row's top line, the drawings 3 dp under the board, across its width.) At the
    left end the pieces the Side at the bottom of the board has taken, at the right end the other
    Side's, each end growing inwards from the board's edge; a flipped board swaps them. Both ends read
    pawn, knight, bishop, rook, queen from left to right, as the mock-up drew them, so the left end has
    its pawns at the edge and the right end its queens. Pieces of one kind overlap like a fanned hand,
    the inner piece over the outer. Every captured piece is drawn; nothing is summarised, and the row
    never wraps (`CapturedRowTest` proves the widest row, fifteen pieces at each end with a +103
    Material Lead, keeps its two ends apart). (AMENDED by J1: the bottom Side's end is at the right,
    the top Side's at the left, each starting at its edge with its pawns; a flip still swaps them.)
  - Sizes (`CapturedRowLayout`), from the mock-up's 52, 17 and 50 px at 3 px per dp: drawings 17 dp,
    5.5 dp from one piece to the next of its kind, 16.5 dp to the next kind, 3 dp below the board.
    (AMENDED by E13: drawings 15 dp, steps 5 and 14.5 dp, the mock-up's proportions; 3 dp holds.)
  - The Material Lead, "+7" from the material on the board (P1 N3 B3 R5 Q9, so a promotion counts), in
    LightOS Superfine and the secondary content colour, just inside the leading Side's end; nothing
    when the material is even.
  - A captured black piece is the white drawing with its body gray (`Shades.CAPTURED_BLACK_BODY`,
    150, the mock-up's #969696): solid black would vanish on the black ground, and the black outer
    line keeps overlapping pieces apart, as it does for white ones. `scripts/build-pieces.py` writes
    these twins for both Piece Sets (P1's rule that a change to a drawing goes back to the owner is
    kept: the twin changes only a fill colour, and the owner approved it in the mock-up), and
    `--check` covers them. The row uses the player's Piece Set.
  - What counts: the Game's Moves up to the Position shown (Review follows the Ply on screen; a
    Correspondence Game's chosen Move, not yet sent, counts as shown), en passant included. A piece
    taken is the one its capture removed from the board (en passant's pawn included), so a promoted
    pawn taken later is the piece it became, and the pawn it came from is never counted.
  - The strip (SUPERSEDED by E4 with the strip's band; the boards have no strip): on every Game
    board the status and buttons centre in the part of the strip below the
    row's band (a one-line status 10 dp lower than in a Puzzle), and a status's two lines are set
    closer (the room below the row divided by two, just under Copy's font size) so a two-line Result
    (R4.16) still fits there; the buttons' padding above and below is 4 dp there, not 8. The strip
    keeps its size and place, so the board never moves. A Puzzle's strip is exactly as before.
  - The band is reserved from a Game's first Position, before anything is captured (owner's choice,
    2026-09-29, SUPERSEDES this ruling's first draft, which lowered the text only at the first capture):
    the text never moves, neither when the first piece is taken nor when Review steps back across that
    Ply. The pieces simply appear in the band once there is a capture.
  - Accessibility: the row reads, in its own order, "Captured by White: two pawns, a queen. Captured by
    Black: a knight. White is ahead by 7." ("Material is even." when neither leads), from `UiCopy`.

## Play a friend: Time Left and a deleted Game (orchestrator, 2026-09-29; LEDGER "FOLLOW-UPS (v3 review)")
- W12 SUPERSEDES W4's "one unit, rounded down" for Time Left and the invite's expiry. Rounding down
  put a fresh Game on a unit's edge: a Deadline falls a whole number of days after a Move (C2), so
  a 3-day Game read "3d" on one phone and "2d" on the other a few seconds later, or with the phones'
  estimates of the Relay's time (V14) a few seconds apart. Rounding up has the same edge the other
  way (3d and a second reads "4d"). RULING: hours to the nearest (half up) while under 48 are left,
  days to the nearest (half up) above; the last hour in minutes rounded up. "3d" from 2d 12h to
  3d 12h, so a fresh 3-day Game reads "3d" on both phones through half a day of skew; "2d" from
  47h 30m; then "47h" down to "1h" (a fresh 1-day Game reads "24h", in the invite's "48h" style);
  then "59m" down to "1m". Days only from 48 hours because day-scale rounding overstates by up to
  12 hours ("2d" at 1d 12h would be a real hazard for a player planning to move "the day after
  tomorrow"); below 48 hours, wherever a misread can lose the Game, it overstates by at most 30
  minutes, and "3d" always means at least 2d 12h. "0m" shows only once the Deadline has passed,
  which is exactly when "Time is up" and "Claim win" show (the Relay's stamps still decide, and a
  claim it refuses is rolled back as "Not yet", V14). The invite's "Expires in 48h" rounds its hours
  the same way (it stays in hours: an invite lasts 48). The input is clamped to a year first, so a
  nonsense Deadline can't overflow. `UiCopy.timeLeft`, `UiCopy.expiresIn`; `FriendPagesTest` holds
  the boundaries.
- W13 A Game the Relay deleted ("Game deleted", GONE, C6) can never change again, so its row on the
  Play a friend page opens the Game's Menu, not its board: the Menu's first line says why to forget
  it, in the out-of-sync line's style (V13): "This game was deleted. Forget it to free its place."
  (the row keeps "Game deleted"; StripFitTest holds the Menu's stop lines to two lines each), and
  Forget game (second tap "Tap again to forget", W6, Y8) is on it with Moves and Rename. Before,
  Forget game was reachable only through the board's Menu button, and the list itself offered
  nothing. Forget is local: it removes the Game from `correspondence.json` and sends nothing
  (the Relay has nothing to delete), so it works offline. The other Stopped Games (Out of Sync,
  Update Chess, Seat lost) still open their board: the Game still exists on the Relay.
- Implementation: `FriendJobs.run` lets a `CancellationException` through (LightWork stopping the
  job ends it as cancelled), instead of logging it as a failed sync. `TimeoutCancellationException`
  is a subclass, so a future `withTimeout` around a request must catch its timeout as a failure
  (Retry, C8) before this catch.

## Relay limits and plain HTTP (v3 review follow-ups, 2026-09-29)
Implementation rulings for three follow-ups of the v3 review (LEDGER). Applied in relay/ and
docs/protocol.md; the Tool is unchanged (it speaks HTTPS only, RelayConfig.URL, W11).
- L1 The rate limits key on the client address, `CF-Connecting-IP`, as `clientKey`
  (relay/src/limits.ts) reads it: an IPv4 address whole; an IPv6 address by its /64, the first four
  hextets after expanding `::`, in lowercase hex without leading zeros (`2001:db8:0:0::/64`); an
  IPv4-mapped address (`::ffff:1.2.3.4`) as its IPv4 address; anything missing or unreadable under
  one shared key. Why the /64: a subscriber holds at least a whole /64, so the full address let one
  client pick a fresh budget per request. The /64 alone does not close that hole: a holder of a
  larger delegation still gets one budget per /64 in it, which L5 bounds. AMENDS F11 and H7 ("per
  client IP" is now per client address in this sense). The shared fallback key means a Cloudflare
  fault that drops the header would limit everyone together, which fails safe; the header is always
  set on the deployed Worker. Every limit is approximate: Cloudflare's binding counts per location
  and is eventually consistent.
- L2 `POST /v1/games` is limited like a redemption: its own binding `CREATE_LIMITER` (namespace
  1002), 10 per 60 s per client address (L1), counted before the body is read, `429 rate_limited`
  with `Retry-After: 60`. Why 10: a phone creates one Game per invite or rematch offer and holds at
  most 5 (E7, F9, V13), so 10 a minute covers all five at once plus a retry of each after lost
  responses (W9: a lost create leaves an unheld invite), while a script can no longer fill the
  Relay's storage with Games at request rate. Several phones behind one carrier NAT share an IPv4
  budget; creating a Game is rare enough that 10 a minute is still ample. The Tool already shows
  `rate_limited` as "Try again in a minute" on every request.
- L3 The Worker refuses plain HTTP: a request whose URL scheme is `http:` gets
  `426 upgrade_required` ("Use HTTPS: https://<host><path>") before any other check, on every
  endpoint, `/health` included. 426 is the status RFC 2817 defined for "switch to TLS", and reusing
  the existing code keeps the protocol's error table (and the Tool's `ErrorCode`, which
  ProtocolTest checks against it) unchanged; a new `https_required` code would need a Tool
  release to name it. No redirect: a 301/302 lets a client turn a POST into a GET and follow it
  silently, and whatever secret the request carried has already crossed the network in the clear,
  so the client should fail loudly. Local development is told apart by host, not by a variable:
  plain HTTP is served only when the host is `localhost`, `127.0.0.1`, `[::1]` or `10.0.2.2` (the
  emulator's alias for the host), the set the Tool's debug build may use (Y3, W8). The deployed
  Worker is routed only by its custom domain (W11), so those hosts never reach it, and there is no
  setting to forget or to leave on in production. The vitest pool uses `https://relay.test`.
  Complements, not replaces, Always Use HTTPS and HSTS on the zone, which remain the maintainer's
  infrastructure choice.
- L4 `/v1/sync` checks each `seatSecret` is 43 base64url characters, like redeem and join (W9);
  a malformed one is `400 bad_request` for the whole batch, since no phone can hold such a secret.
- L5 (code review of L1) Redeem and create are each also limited per IPv6 /48: bindings
  `REDEEM_WIDE_LIMITER` (namespace 1003) and `CREATE_WIDE_LIMITER` (1004), 100 per 60 s, keyed by
  `wideClientKey` (the first three hextets, `2001:db8:0::/48`). A request must pass both its /64
  limit and its /48 limit; the /64 is checked first, so a request it refuses is not charged to the
  /48, and one busy /64 spends at most 10 of its /48's 100 a minute. IPv4, IPv4-mapped and
  unreadable addresses key the wide limit exactly as L1 does: the per-client limit already counts
  the whole address, so the wide one never binds there, and one code path is simpler than a skip.
  Why: ISPs delegate a /56 or /48 by DHCPv6-PD and free tunnel brokers hand anyone a /48, so under
  L1 alone a /48 holder had 65,536 /64s, 655,360 redeem guesses a minute. Against the 2^40 Invite
  Codes that is about 1.9 billion guesses over an invite's 48 hours, 1 in 583 of hitting a given
  open invite. With L5 a /48 gets 100 guesses a minute, 288,000 in 48 hours, 1 in 3.8 million per
  open invite (a lone /64: 28,800, 1 in 38 million). The odds grow with the number of open invites
  and the Cloudflare locations an attacker reaches, and a holder of many /48s or many IPv4
  addresses is not bounded; that is accepted for a Relay with no accounts. Create gets the wide
  limit too although it is a storage-fill vector, not a guessing one: without it a /48 could create
  655,360 Games a minute, which undoes L2's "not at request rate"; with it, at most 288,000
  unredeemed Games per /48 are alive at once, each deleted after 48 hours. Why 100: ten /64s' worth,
  so a /48 that is one site (a household, an office) with several phones behind it is never the
  limit before each phone's own /64 is.

## Navigation D (owner, 2026-09-30)
The owner chose navigation model "D" after a UX review, a fresh-eyes diagnosis, a look at lichess,
chess.com and LightOS, and interactive mocks. The diagnosis: Chess had no fixed home. Its root screen
was whichever mode was used last (D6, R4.10, Y6), so system back from a Game against the computer
closed Chess. "Menu" meant four different lists that mixed actions, places and settings (B5, M1, M2,
M5, Y6). And the three activities were each built differently. The research: lichess and chess.com
keep a game's actions apart from the app's navigation; LightOS is a vertical list plus back; a
hidden gesture is found about half as often as a visible control; and a swipe on the board would
collide with drag Moves and with the system's edge back. The rule of D: LEFT always leaves (toward
Home), RIGHT always opens this board's actions, and a fixed Home list goes places. No gestures.
- N1 Home. SUPERSEDES D6's "open on the mode LAST USED" as the root, R4.10's and Y6's first screen,
  and A10's "visible Menu (rating/history, About)". RULING: the root screen is a list titled
  "Chess", with no back arrow; system back from it closes Chess. Its rows, in order: "Puzzles",
  "Player Rating · 1727?", "Missed · 3", "Play the computer", "Play a friend" (with "· Your move: 2"
  while that count is above 0, W6; absent while the Relay URL is empty, W8), "Games", "Pieces ·
  Geometric", "About". The rating has its own row, directly under Puzzles, as on the puzzle Menu
  before: the number shows once, on the row that opens it, the way a LightOS list puts a value on
  its own row. "Puzzles · 1727?" over "Player Rating · 1727?" would show it twice. Puzzles opens
  the Puzzle board. Player Rating, Missed, Games and About open their pages over Home. Play the
  computer keeps R4.11's behaviour: it returns to the Game in progress, else it opens the new-game
  page. Games is always there, Puzzles included, and so are Pieces (P2) and About. `HomeRows`
  holds the rows as data (`HomeTest`). (The question mark and the rating on Home: SUPERSEDED by Q1:
  a provisional rating reads "(1727)", and Home shows no rating.)
- N2 Launch and depth. KEEPS A10 and D6's resume. SUPERSEDES S3's "Back from the puzzle screen
  closes the Tool". RULING: Chess opens on the last-used place (`mode.txt`, R4.10's file and words),
  pushed on top of Home. A cold start in Puzzles opens straight into the current Puzzle, with Home
  underneath, and back from the Puzzle goes to Home. A cold start in the computer mode opens the
  Game's board (R4.11: the last finished Game at its Result when none is in progress), and the
  friend mode opens the Play a friend list. With the Relay URL empty it opens the Puzzle instead
  (Y6). Opening a place from Home writes its mode; the pages (Player Rating, Missed, Games,
  About) don't. A Missed replay and Reset rating write Puzzles. Every place is at most root, then
  place, then detail: Home, then the Puzzle board; Home, then the computer's board (the new-game
  page, when Home opens it, is replaced by the board on Start, so back from the board goes to Home,
  not to the form); Home, then Play a friend, then a Correspondence Game's board or an invite;
  Home, then Games, then a replayed Game; Home, then Missed, Player Rating or About. A Missed replay
  and Reset rating replace their page with the Puzzle board, as Start replaces the new-game page.
  Leaving the computer's board for Home stops its search until the board shows again (R4.11's
  "Puzzles" rule, which it replaces); the board's Menu and its pages don't stop it (contradiction 3).
  A page opened from Home, New game included, sits over no board, so it never starts the
  computer's search; only one opened from the board or from a page over it does (`MenuScreen`'s
  `overGame`). A Game Hint being found when the board leaves is dropped, and one on show goes, so the
  strip offers Hint again on return (`GameOwner.pause`). `Navigation` holds the launch stack and
  where each Home row leads, and `HomeNavigator` what opens over what and what replaces a page once
  done (`HomeTest`, `GameOwnerTest`).
- N3 The back arrow on every board. SUPERSEDES the Games replay's "Back" text button (v2 PR 4) and
  R1.8's "the strip is exactly as wide as the board". (The arrow's place in the strip SUPERSEDED by
  E1: every board's arrow is in LightOS's top bar. That every board has it, in every state, as
  `goBack` labelled "Back", holds.) RULING: every board's strip (a Puzzle, a Game
  against the computer, a Correspondence Game, a replayed Game) has LightOS's back arrow
  (`LightIcons.BACK`) at its left, in every state, drawn where LightOS's top bar draws it: one grid
  unit in from the screen's edge, two grid units square, so its ink covers pixels 48 to 82 of 1080
  on the LP3 (the last inked pixel is 82; its right edge is at x = 83 px, 27.7 dp), as measured on
  LightOS screenshots, centred on the strip's text line. It does what system back does (`goBack`),
  and its label is "Back". The strip now spans the screen: the status starts 2.8 grid units in
  (37 dp, 112 px), inside the board's content area. The target covers the strip's height and is 48
  dp wide from the screen's edge (`StripLayout.backTarget`), as the mark's is: it runs about 11 dp
  over the start of the status, which takes no touches, and the ink stays where it is. The Captured
  Pieces row (P3) stays aligned with the board.
- N4 The Menu mark. SUPERSEDES the strip's "Menu" text button (R1.8, contradiction 2, Y7). (On the
  boards, the mark's place in the strip, centred on its x-height, SUPERSEDED by E1: it is the top
  bar's right button, centred on the bar's middle line. Its squares, sizes, label and 16 dp ink end
  hold, and the invite page's strip keeps it as ruled here.) RULING:
  the Menu is three solid squares, LightOS's "more" mark as the Album tool draws it: each about 2.67
  by 2.33 dp (8 by 7 px on the LP3), 9.33 dp (28 px) apart centre to centre. They are drawn as
  shapes, not typed as a font's full stops, because the emulator (Roboto) and the LP3 (Akkurat)
  draw full stops differently. They are centred on the strip text's x-height, measured from the font
  in use, not on the baseline. The mark sits at the strip's right, its ink ending 16 dp from the
  screen's edge (the back arrow's mirror), with a 48 dp wide target the strip's full height. Its
  label stays `UiCopy.MENU_DESCRIPTION` ("Open the Menu"), so a script that taps "Menu" still finds
  it. It replaces every strip "Menu" button: the computer's board, a Correspondence Game's board,
  the invite page. Text buttons sit to its left, at most three (contradiction 2; Y7's four are now
  SAN, Send, Undo and the mark). The last one's label ends where the target starts, its right
  padding under the target, which takes those touches: "Rematch?" beside Accept and Decline needs
  those 8 dp (N9). Without the mark, the last label's ink ends 16 dp from the edge, where the
  mark's would.
- N5 A Menu holds only this board's actions. SUPERSEDES B5's, M1's, M2's, M5's and M7's Menu rows
  for places and settings, P2's and M1's Pieces row in every Menu (it is on Home), S1's Puzzle id
  row (N8), and Y6's and W6's Play a friend Menu. RULING: the computer's Menu: Offer draw, Resign,
  Takeback, Flip board, Moves, Think Time (Level 8), New game, each as before (G1's lines, the
  second taps). A Correspondence Game's Menu: why it stopped (the halt line, W13), Send and offer
  draw or Offer draw (or its lightened line), Resign, Moves, Rename, Forget game (over or stopped).
  An invite's Menu: the halt line, Rename, Forget game (stopped). None has Puzzles, Play the
  computer, Play a friend, Games, Pieces, About, Player Rating or Missed. The Puzzle board has no
  Menu: its strip is the arrow, the status and Hint, Solution, Next or Latest as before. (Since E1
  and E2: its top bar is the arrow and the status, its action row the buttons.) `GameMenu`
  and `FriendMenu` hold the rows as data (`MenuTest`).
- N6 S3 everywhere. FIXES M6's open issue. RULING: every Menu page is its own screen on the back
  stack, so system back pops one level: a Correspondence Game's Moves and Rename now open as screens
  over its Menu, as the computer's Moves and New game already did (M2). A second tap ("Tap again to
  resign", "Tap again to forget") is a row that changes in place, not a page, so it needs no screen.
  New game on the Play a friend list becomes its invite in place once the code is made: the invite
  replaces the form, so back from the invite goes to the list.
- N7 The Play a friend list. SUPERSEDES W6's and Y6's top-right "Menu". RULING: a LightOS top bar
  with the back arrow (to Home) and the title "Play a friend", and no Menu: Home has everything it
  offered. Its strip (New game, Enter code) is unchanged, and so is its order (E7). A deleted
  Game's row still opens that Game's Menu (W13).
- N8 About carries the Puzzle's id. SUPERSEDES S1's placement (the Menu's last row), keeps A9's
  intent. RULING: About ends with the Puzzle last shown: "Puzzle 00sHx" over
  "lichess.org/training/00sHx", as text (D5, D7). About is opened from Home, whose Puzzles row
  opens that Puzzle.
- N9 Copy. RULING: a draw offer's strip reads "Draw?" (`UiCopy.DRAW_QUESTION`). The Play a friend
  row keeps "Draw offered". The draw offer's and the rematch offer's strips gain the Menu mark:
  "Draw? · Accept · Decline · Menu" and "Rematch? · Accept · Decline · Menu". `StripFitTest`
  measures every strip with the arrow and the mark, at the LP3's width. (On the boards, E1 and E2:
  "Draw?" or "Rematch?" is the top bar's title beside the mark, Accept and Decline the action row.)
- N10 The wheel. KEEPS R1.9, F2, F3 and R4.17 on every board and page. RULING: Home is a list page.
  (Home's wheel SUPERSEDED by PV80: it always stays with LightOS.)
  While it scrolls (on the LP3 its eight rows under the top bar need more than the app area's 389
  dp), it takes the wheel one row per detent and takes every event, a click included (F3). If
  all its rows fit, the wheel stays with LightOS, as it did on the puzzle Menu (P2).

## Layout E (owner, 2026-09-30)
The owner tried a second board layout, "E", on the LP3 beside D's strip (N3, N4), and chose E (#17
was the trial). E changes only the board screens: a Puzzle, a Game against the computer, a
Correspondence Game and a replayed Game. N1, N2 and N5 to N10 hold as they are, and so do every
button's action, the second taps, the wheel's rules and the back stack. The invite page and the
list pages keep their top bars and strips. E1 to E4 SUPERSEDE N3's back arrow in the strip and N4's
placement of the mark in the strip, on every board; N4's mark itself (its squares, sizes, label and
ink end) holds, now in the top bar. The strip's back arrow and its captured-pieces band (P3's
place) are gone from the code; the strip is the invite page's and the Play a friend list's.
- E1 The top bar. SUPERSEDES N3's arrow in the strip and N4's mark in the strip, on the boards.
  RULING: every board opens with LightOS's top bar, light-sdk's own `LightTopBar`: 3 grid units tall (40 dp on the
  LP3), with `LightIcons.BACK` at its standard left place, as on every other page. The arrow's label
  is "Back" and it does what system back does (`goBack`). The status is the bar's title, in the
  SDK's title style (`Fine`, centred, at most `CENTER_MAX_WIDTH_UNITS`, 18 grid units, 240 dp). The
  right of the bar holds N4's three squares, as the SDK's right button, wherever D's strip had the
  mark: the computer's board and a Correspondence Game's board, but not in Review, not on the
  new-game status, not on the Puzzle board (N5) and not on a replay. The squares keep N4's sizes
  (8 by 7 px, 28 px apart) and its label ("Open the Menu"), and their ink still ends 16 dp from the
  screen's edge. They are centred on the bar's middle line, as the SDK centres the arrow, because
  the bar has no text line beside them. The target is the SDK's button box: the bar's height, 40 dp
  square, ending one grid unit in.
- E2 The board and the action row. SUPERSEDES N3's strip under the board (and R1.8's board 12 dp
  below the top of the app area). RULING: the 312 dp board sits directly under the bar (40 + 312 = 352 of the LP3's 389 dp). The rest, about 37 dp, is the
  action row: this moment's buttons, the same as D's (`PuzzleStrip`, `GameStrip`, `FriendStrip`, at
  most three, contradiction 2), at its right in LightOS `Copy`. Each button's target is the row's
  full height, and the last label's ink ends 16 dp from the edge, under the mark. (AMENDED by E13
  and E14: the buttons are centred as a group, on their own line under the Captured Pieces on a
  Game's board, each target that line's height; on the Puzzle board, in the row's middle.) The row has no
  back arrow, no Menu mark and no status. When every Puzzle is finished, the page is the top bar
  alone, saying so.
- E3 A long status. RULING: the title may take a second line at the same `Fine` size, since two lines
  are 37 dp, inside the bar's 40 dp. Measured in `StripFitTest`'s Akkurat stand-in, every status a
  board can show fits one line today; the widest, "Tap a piece, then a square", is 234 of 240 dp,
  and "Draw by the 50-move rule" and "You won by resignation" also take one line. The second line
  is a margin for Akkurat and for new copy. Rejected: a smaller size (the SDK's two-line `Detail`
  title, 13 dp), which every status would pay for although none needs it; and moving long Results
  into the action row, where they would compete with Next, Rematch and the Captured Pieces. R4.16's
  line counts were D's strip's and don't apply to the title (`GameStrip.statusLines` and
  `FriendStrip.statusLines` still carry them, for the invite page's strip and as a copy budget). `StripFitTest` checks every Puzzle,
  computer, Correspondence Game and replay state against the SDK's constants, read from its source.
- E4 The Captured Pieces. SUPERSEDES P3's place (the strip's top band) and its strip rules (the
  lowered text, the closer lines, the 4 dp button padding). RULING: on a Game's board the row
  shares the action row, at its left. Its room runs from the board's left edge to 4 dp
  before the first button, and never past the board's right edge. (AMENDED by E6: before the
  board's widest button set, not the one shown. The place SUPERSEDED by E12: the row is the action
  row's top line, across the board's width, and the buttons have a line of their own.) The bottom Side's end grows from
  the board's left edge, and the other Side's grows inwards from the room's right end, beside the
  buttons. Everything else in P3 holds: the order, the drawings, the Material Lead, every piece
  drawn, and the row never wraps. When the two ends would come closer than 4 dp, every step shrinks
  by one factor until they don't, as a fanned hand closes (`CapturedRowLayout.fit`). In the
  stand-in, eight pieces taken by each Side keep P3's own steps beside any one computer button, and
  so do fifteen a Side at the board's full width. Fifteen a Side close to 0.94 of the steps beside
  Hint and 0.70 beside Move now. Beside Accept and Decline, eight a Side close to 0.77 and fifteen a
  Side to 0.45. Rejected: showing the row only when no button is shown, because a computer board
  nearly always has one, so P3 would vanish there. E has no reserved band: the pieces and the
  buttons share one line.
- E5 Tests. (The action row's tests AMENDED by E15.) `StripFitTest`: `theTopBarIsLightOsTopBar` (the bar's height, padding, title width and
  `Fine` read from light-sdk's source), `everyBoardStatusFitsTheTopBarTitle`,
  `everyActionRowFitsUnderTheBoard`, `theCapturedPiecesShareTheActionRow`, and N9's offers in the
  top bar (`theOffersHoldOneLineWithTheMenu`). The strip tests now measure only the invite page's and
  the Play a friend list's strips (`everyStatusFitsNextToItsButtons`) and N4's mark
  (`theMarkSitsWhereLightOsDrawsIt`). D's tests for the arrow's place in the strip and
  `CapturedRowTest`'s tests of the strip's band are gone with the code they measured.
- E6 The Captured Pieces stay still as the buttons change (orchestrator, from #18's review;
  AMENDS E4's room). (SUPERSEDED by E12: the row no longer shares a line with the buttons, so it has
  no room beside them to keep; its aim, that only a capture or a Review step moves the row, holds.) Contradiction: E4 anchored the row's right end, and `fit`'s factor, to the room
  the buttons shown leave, so the top Side's pieces jumped sideways whenever the set changed (every
  Ply on the computer's board: Thinking · Move now, Your move · Hint, a Game Hint being found with no
  button, Next; about 120 dp when Send and Undo come and go), and in crowded rows the left end's
  spacing breathed too, against P3's "nothing moves". RULING: each board keeps one room for the
  Captured Pieces, from the board's left edge to 4 dp before the widest button set that board can
  show, at most the board's width; both ends and `fit`'s factor are computed in that room, so only a
  capture or a Review step changes the row. The buttons stay right-aligned. The sets are the strips'
  own lists (`GameStrip.BOARD_BUTTONS`, `GameStrip.REPLAY_BUTTONS`, `FriendStrip.BOARD_BUTTONS`),
  measured in `Copy` at run time (`BarLayout.capturedRoom`); the set shown is counted with them, so
  a set missing from a list can never overlap the row. In the stand-in: the computer's board keeps
  the room beside Move now, 207 dp (eight pieces a Side keep P3's steps, fifteen close to 0.70); a
  replay beside Latest, 245.5 dp (1 and 0.86); a Correspondence Game's board beside Accept and
  Decline, 148 dp, invite and Claim states included (0.77 and 0.45). The Puzzle board has no Captured
  Pieces (P3), so it keeps no room and its buttons sit as before. Rejected: a room per button set (E4
  as it was: the jump), and a fixed width for every board (the replay and the computer's board would
  pay for Accept and Decline, which they never show). Test: `StripFitTest.theCapturedPiecesStayStillAsTheButtonsChange`
  (each board's list holds every set its strips show; the room and the placed row are identical
  beside every set; the room clears every set; fifteen a Side still fit with the ends apart).

- (This section's E1 to E6 share their ids with Round 2B's E1 to E6 above; a citation from the v3
  rulings means Round 2B's. Its later rulings start at E12, after Round 2B's E11.)
- E12 The Captured Pieces from each edge, high and tight (owner, 2026-09-30, from mocks). SUPERSEDES
  E6 and E4's place (the action row's left, beside the buttons); AMENDS P3's place, returning its 3
  dp. RULING: on a Game's board the Captured Pieces are the action row's top line: their drawings 3
  dp under the board's bottom edge (P3's original placement), across the board's full 312 dp. The
  bottom Side's end files in from the board's left edge, the top Side's from its right edge, and the
  Material Lead sits after the leading Side's end, as P3 has it (AMENDED by J1: the bottom Side's
  end from the right edge, the top Side's from the left). The two ends tighten by `fit`'s one
  factor only when they would meet across the full width: fifteen a Side with a lead of 103 either
  way keep P3's steps there, with every piece drawn and the ends apart, so on the LP3 `fit` never
  acts; it stays for the extreme cases (a narrower board). The row no longer depends on the buttons,
  so it stays still by construction as they come and go: E6's room (`BarLayout.capturedRoom`,
  `CAPTURED_GAP`), `ActionRow`'s `buttonSets` and its `require`, and the button-set lists
  (`GameStrip.BOARD_BUTTONS`, `GameStrip.REPLAY_BUTTONS`, `FriendStrip.BOARD_BUTTONS`) and their
  guard test (`everyBoardButtonIsInItsBoardsButtonSets`) are deleted: nothing else read them, and
  `StripFitTest` still measures every set each board shows from the strips themselves. Also gone:
  `BarLayout.BUTTONS_END` (E2's 16 dp end, E13). `ActionRow` places the row with
  `CapturedRow(captured, POSITION_VIEW_SIZE, ...)`.
- E13 The buttons' line and the vertical budget. AMENDS E2 (the buttons at the right, the last
  label's ink 16 dp from the edge, each target the row's height) and P3's sizes. RULING: on a Game's
  board the buttons' labels have their own line at the bottom of the action row, under the Captured
  Pieces' line, CENTRED as a group horizontally on the screen (which centres them on the board). Each
  button's target is the row's full height, 37.33 dp, as E2 had it: the Captured Pieces take no
  touches, so a target reaches up over them (`fillMaxHeight` on each button's Box in `ActionRow`;
  `BarLayout.buttonLine` places only the label). Their labels, semantics labels
  and the Button role are as before. The budget, on the LP3: the app area is 1168 px, so the row is
  1168 - 120 - 936 = 112 px, 37.33 dp. The Captured Pieces' line is 3 dp plus the drawings. A label's
  ink in `Copy` (30 design px, 19.45 dp) runs from its tallest letter, 0.750 em above the baseline
  ("l", "d", "h"), to a descender, 0.214 em below ("p" in Accept, "y" in Retry): 0.964 em, 18.75 dp,
  measured on the emulator's Roboto. At P3's 17 dp the drawings' box and the ink would need 3 + 17 +
  18.75 = 38.75 dp, and at 16 dp 37.75: neither fits. The drawings are therefore 15 dp (45 px), the
  largest whole size whose box leaves room for the ink: the pieces' line is 18 dp. The drawings' own
  ink stops higher, 2.1 dp above their box (every piece stops at 38.7 of 45 units: its base plus half
  its outline, `CapturedRowLayout.INK_BOTTOM`, 15.9 dp from the board), and the labels' ink is
  centred between that and the row's bottom (`BarLayout.labelRoomTop`, placed by the text's first
  baseline, 31.83 dp from the row's top): about 1.34 dp clear of the drawings' ink above and of the
  app area's bottom edge below, so nothing overlaps and nothing is clipped. (Centred between the box
  and the row's bottom instead, the ink had only 0.3 dp either side.) The Material Lead's whole text
  box, Superfine centred on the drawings, ends at 16.7 dp, above the ink's 17.24. The steps keep the
  owner's mock-up's proportions (17 and 50 px beside its 52 px drawing), rounded to half a dp at 15
  dp: 5 dp within a kind, 14.5 dp to the next (P3's 5.5 and 16.5 at 17). The labels sit at the same
  baseline on every Game's board, before the first capture too, so they never move. Akkurat's ink on
  the LP3 is unmeasured (the emulator has Roboto), and the placement is fixed by Roboto's constants,
  so what matters is each side on its own, not the total: Akkurat's tallest letter would touch the
  drawings' ink only past 0.819 em above the baseline, and a descender would be clipped by the app
  area's bottom edge only past 0.283 em below. Check it on the LP3 with a descender label (Accept,
  Retry) beside crowded pieces.
- E14 The Puzzle board's buttons (orchestrator's choice). RULING: the Puzzle board has no Captured
  Pieces (P3), so its buttons' line is the whole action row: Hint, Solution, Next and Latest centred
  as a group horizontally, like a Game's board, and their ink centred vertically in the row, each
  target the row's height. Rejected: the bottom line, as on a Game's board, which would leave 18 dp
  of empty row between the board and the labels for pieces that never come; the labels would read
  as fallen away from the board. The horizontal centring is what the boards share.
- E15 Tests. `StripFitTest`: `everyActionRowFitsUnderTheBoard` (every board's buttons, centred on
  the screen, stay within the board's edges), `theLabelsBaselinesSitWhereTheirInkIsCentred` (the
  labels' baselines, 31.83 dp from the row's top on a Game's board and 23.88 dp on the Puzzle
  board), `thePiecesAndTheButtonsEachHaveTheirLine` (the row is 37.33
  dp; the pieces' line is 3 + 15 dp; the labels' ink is centred between the drawings' ink, 15.9 dp,
  and the app area's bottom, 1.34 dp clear of each, and the Material Lead's box ends above it;
  Akkurat's ascent may reach 0.819 em and its descent 0.283 em; a 16 dp box would not leave room for
  the ink; the Puzzle board's ink is centred in the whole row), `theCapturedPiecesRunFromEachEdgeOfTheBoard`
  (fifteen a Side, lead -103, 0 and 103, both Sides at the bottom: P3's steps, every piece inside the
  board, the bottom Side's end at the left edge, the top Side's at the right, the lead after the
  leading end; J1 swaps the edges). They replace `theCapturedPiecesShareTheActionRow`,
  `theCapturedPiecesStayStillAsTheButtonsChange` and `everyBoardButtonIsInItsBoardsButtonSets`.
  That the Captured Pieces stay still as the buttons change is by construction (`CapturedRow` takes
  no buttons), and no unit test sees it. Nor does one see each button's full-height target: it is by
  construction too (`fillMaxHeight` on each button's Box in `ActionRow`; the repo has no Compose UI
  test setup), and the orchestrator checks it on the emulator and the LP3.
  `CapturedRowTest.theDrawingsKeepTheOwnersMockUpsProportions` replaces `theDrawingsMatchTheOwnersMockUp`,
  and `CapturedRowTest.theDrawingsInkStopsAboveTheirBox` reads every drawing in `art/pieces` for
  its lowest ink (38.7 of 45 units): each path's lowest point plus half its stroke (1 when the width
  is unset), which bounds the ink only with round joins and round or butt caps, so it fails on a
  stroked path of more than one segment without `stroke-linejoin="round"`, a square cap, an element
  other than `<path>`, a group, a transform or a style. Accessibility is unchanged: the row's label
  (`CapturedRowTest.theRowsLabelReadsBothEndsAndTheLead`) and each button's label, role and
  full-height target are as before, the row read before the buttons.

## Puzzles page and Pieces (owner, 2026-09-30)
After an adversarial review of Navigation D. Home had eight rows and scrolled on the LP3, three of
them the Puzzles' own (the rating, Missed and the Puzzle board), and Pieces sat among places although
it is about how a board is drawn. The Puzzle board had no Menu, so the Puzzle's id moved to About,
far from the Puzzle it names. The rulings: Puzzles becomes a place of its own, a list page, with the
Puzzle board a step above it; Pieces moves into the Menu of every board, where its change shows.
- N11 Home, five rows. AMENDS N1 and, through it, N10. RULING: Home's rows, in order: "Puzzles ·
  1176?" (the Player Rating as shown today, "?" and all; "Puzzles" alone until `puzzles.json` is
  read), "Play the computer", "Play a friend" (with "· Your move: N" while that count is above 0, W6;
  absent while the Relay URL is empty, W8), "Games", "About". Player Rating, Missed and Pieces leave
  Home. The rating is on the Puzzles row, the one place it belongs to, and still shows once on Home.
  With five rows Home fits one screen, so by N10's measured rule the wheel stays with LightOS there
  (Home still measures it: were a row ever to overflow, it would take the wheel again). `HomeRows`
  and `HomeTest`. (The question mark and the rating on Home: SUPERSEDED by Q1: Home's row is just
  "Puzzles", always; the rating shows on the Puzzles page, "Player Rating · (1176)".)
- N12 The Puzzles page. NEW; AMENDS N1's "Puzzles opens the Puzzle board". RULING: Home's Puzzles row
  opens a list page with LightOS's top bar (the back arrow to Home, the title "Puzzles"), not the
  board. Its rows, in order:
  1. A first row that says what it will do, from the Puzzle flow's state, and never names a Puzzle:
     an Attempt under way on the rated Puzzle, Try Mode included, "Continue Puzzle" (opens the
     board); at a Result, "Next Puzzle" (advances to the next Puzzle, as the strip's Next does, then
     opens the board on it); during a Missed replay, "Back to the rated Puzzle" (ends the replay,
     whatever its stage, and opens the board on the rated Puzzle; the rated one's own state is
     untouched, since `attempt = replay ?: current` and only `replay` is cleared); before the seed
     screen is answered, or after Reset rating, "Start" (opens the board, which shows the seed
     screen as today, D4, F6); with the Pack used up, a plain line, not a button, "Every Puzzle is
     finished" (`UiCopy.PACK_FINISHED`, the strip's words). Before `puzzles.json` is read, "Continue
     Puzzle", as the board it opens waits for the file.
  2. "Missed · N" (N13).
  3. "Past Puzzles" (N14).
  4. "Player Rating · 1176?" (N15).
  `PuzzlesRows` holds the rows as data, `PuzzlesPageTest` the first row for every state and what
  each tap does.
- N13 Missed, from the Puzzles page. KEEPS D2 and F4; FIXES a silent no-op. RULING: "Missed · N"
  opens today's Missed page: its rows replay unrated (D2), and a clean replay leaves Missed (F4).
  The name stays Missed, the glossary's term. A row whose Puzzle the Pack no longer has is shown
  lightened and does nothing. F1's carry-over already drops such rows when a new Pack is noticed; the
  page checks again, on the background read it already makes (`prefetchMissed`), for a row the
  carry-over can't see. Before, `replayMissed` returned the state unchanged for such a row and the
  page still went back with a result, so the board opened on the rated Puzzle instead of the one
  tapped. Now a replay that doesn't start marks its row and stays on the page.
- N14 Past Puzzles. NEW; MOVES F11's rating-history rows off the Player Rating page. RULING: "Past
  Puzzles" opens a read-only list of the rated Attempts, newest first, in today's words ("1523 ·
  Solved +12", "1541 · Failed −9", "1500 · Solved, unrated" for a Hinted one): not tappable, since a
  Puzzle once finished is never served again (A7) and Missed is how one is played again. Empty:
  "No rated Puzzles yet". `PuzzleData.HISTORY_CAP` rises from 50 to 100, the same as Missed's.
  `decode` is lenient, so a file of 50 still reads, and grows to 100 as Attempts are scored; an older
  build that reads a file of 100 shows it whole and trims it to its 50 on its next result. The file
  stays small: a history row is about 90 bytes of JSON, so 100 rows add some 4.5 KB to a file that
  also holds 100 Missed rows and up to a few thousand finished ids. "Past Puzzles" is UI vocabulary
  (docs/domain-ignore.txt), the page's name, not a new domain concept: the rows are Attempts, and
  the list is the history `PuzzleData` already keeps. CONTEXT.md's _Avoid_ for Review ("history
  mode") is about stepping through Moves and doesn't collide.
- N15 The Player Rating page. AMENDS N1's page and F11's "Rating screen". KEEPS F5. RULING: the page
  shows the rating ("1176?"), while it is provisional a static line, "The ? goes after about 50
  rated Puzzles." (a countdown would lie: Glicko's deviation can rise between Puzzles, DESIGN.md "The
  puzzle flow" has the measured 48), and Reset rating with its second tap, "Tap again to reset" (F5).
  Reset replaces the page with the Puzzle board, which asks the seed question again (N16). The
  history rows are Past Puzzles' now (N14). (The question mark SUPERSEDED by Q1: the page shows
  "(1176)", and its line reads "The parentheses go after about 50 rated Puzzles."; N12's row too,
  "Player Rating · (1176)".)
- N16 Depth and launch. AMENDS N2. KEEPS A10's intent. RULING: the Puzzles page is a place, one
  step from Home; the Puzzle board is a step above it: back from the board goes to the Puzzles page,
  then to Home. A cold start in Puzzles pushes Home, then the Puzzles page, then the board, so it
  still opens straight onto the board (A10) and back walks down the levels. The Relay-less friend
  mode opens the same stack (Y6). A Missed replay replaces the Missed page with the board, Reset
  rating the Player Rating page, and the first row's tap pushes the board over the Puzzles page, so
  the stack is never deeper than root, place, page, detail: Home, the Puzzles page, Missed / Past
  Puzzles / Player Rating or the board, and nothing above the board but its Menu. The depth rule for
  every place: Home; a place (the Puzzles page, the computer's board, Play a friend, Games, About);
  a page or board over it; and a detail over that (a board's Menu and its pages, a replayed Game).
  The Puzzles page writes `mode.txt` as Puzzles when Home opens it, as the board did; its pages
  don't. `Navigation`/`HomeNavigator` (`HomeTest`).
- N17 Pieces in every board's Menu, and every board has one. AMENDS N4 and N5; SUPERSEDES N5's "The
  Puzzle board has no Menu" and its "never settings", and N1's and P2's placement of the Pieces row.
  RULING: N5's rule becomes "a Menu holds everything about this board: its actions and how it is
  drawn". Every board's strip has the Menu mark on the right, as N4 draws it, in every state but
  Review on the board of a Game in play (the computer's and a Correspondence Game's), whose Menu
  holds that Game's actions (N21). Under Layout E the mark is the board's top-bar right button (E1), and this SUPERSEDES
  E1's "not on the Puzzle board (N5) and not on a replay"; the fit is E's title and action-row
  measure (E3, E5), which the mark doesn't change. The Menus:
  - The Puzzle board: the mark in every state, Review included (`StripFitTest` measures each). The
    end of the Pack draws no board and has no mark. Its Menu: "Pieces · Geometric", then
    the Puzzle on screen as two grey lines (N18).
  - The computer's Game and a Correspondence Game: their actions as N5 lists them, then Pieces last,
    set apart by a gap as wide as the Menu's section spacing, so a fast wheel over-scroll to the end
    lands on Pieces and never on an action.
  - A replayed Game from Games: the mark too (it had none), in Review as well (N21); its Menu is
    Pieces alone. Flip board and Moves for a replay are out of scope.
  - The invite page and the list pages (Play a friend, Games, the Puzzles page) draw no board and have
    no Pieces row; a deleted Game's Menu, opened from the Play a friend list, has none either.
  A tap on Pieces still moves to the next set and stays on the Menu (P2), and the row waits for the
  Piece Set like before (M4). `PuzzleMenu`, `GameMenu`, `FriendMenu`, `GameReviewMenu` (`MenuTest`).
- N18 The Puzzle's id, in its board's Menu. AMENDS N8 (About no longer shows it) and returns S1's
  placement. RULING: the Puzzle board's Menu ends with "Puzzle 00sHx" over
  "lichess.org/training/00sHx", in grey, as text (D5, D7), for the Puzzle on screen: a Missed replay's
  Menu names the replay's Puzzle, never the rated one below it. About ends with the Tool's notices.
- N19 The Pieces row shows the set. NEW. RULING: the row draws the chosen set's white king, queen and
  knight beside its label, at the row text's height, from the same `PieceVectors` the board uses, so a
  tap shows the change without leaving the Menu. The row stays one line at the LP3's 360 dp with the
  widest set's name (`MenuTest`), and its semantics label is its text.

## The wheel on a board (owner, 2026-09-30)
Seen on the LP3: scrubbing the Moves with the wheel also changed LightOS's brightness. A board took a
turn only when it changed the Position shown: `Review.wheel` returned null for a clockwise turn at the
latest Position and a counter-clockwise one with no Moves, so the board's view model returned false
and LightActivity handed the turn to LightOS. A fast scrub back to the present overshoots the end, and
every detent past it changed the brightness.
- N20 A board takes every turn. AMENDS R1.9's "otherwise return false" for boards; KEEPS F2, F3,
  R4.17 and `TakenKeys` as they are. RULING: a board (a Puzzle, a Game against the computer, a
  Correspondence Game, a replayed Game) takes every counter-clockwise and clockwise turn, even one that
  moves nothing: at the latest Position, at Ply 0, and before any Move (the Puzzle's held start
  included), a turn is taken and changes nothing. The click keeps F2: in Review it returns to the
  latest Position; on the latest Position it goes to LightOS, for the flashlight. Pages that are not
  boards keep F3: one that scrolls takes the wheel, one that fits leaves it with LightOS (Home, a
  Menu that fits, the lists), so brightness still works there. The seed screen and the end of the
  Pack draw no board and leave the wheel with LightOS. `Review.wheel` holds the rule (`ReviewTest`).
  (Pages' F3 REVERSED by PV80; the boards' rule stands.)

## Puzzles page review follow-ups (orchestrator, 2026-09-30)
From the review of the Puzzles page PR (#20).
- N21 Which Menus hide in Review. AMENDS N17. Contradiction: N17 hid the mark in Review on every
  Game's board, the replay's included, for "R4.16's room", a reason from D's strip that E3 retired
  (the status is the top bar's title now, and the mark doesn't change its fit). RULING: a Menu that
  holds a Game's actions hides in Review, since Takeback, Resign, Offer draw and the rest act on the
  live Game, not on the Position shown: the computer's board and a Correspondence Game's board. A
  replayed Game's Menu holds only Pieces, which acts on no Game, so its mark stays in Review, as the
  Puzzle board's does. `GameStrip.replay` (now `gamesReview`), `MenuTest`.
- N22 The first row's edge cases. AMENDS N12. (a) A Missed replay started after Reset rating, before
  the seed is answered: the board shows the replay the tap asked for (a replay is unrated and needs no
  rating), and the seed screen follows when it ends (Next, or the first row). The first row reads
  "Start" while the seed is unanswered, replay or not, and its tap ends the replay, so the board it
  opens asks the seed; before, the board showed the seed screen and the tapped replay only after it,
  under a "Start" that didn't say so. `PuzzleState.seedScreen`. (b) With the Pack used up, the first
  row is the plain "Every Puzzle is finished" even over a Missed replay: "Back to the rated Puzzle"
  would open the finished line, and there is no rated Puzzle to go back to. The replay, never saved,
  is left as it is; a Missed tap replaces it. `PuzzlesRows.start`, `PuzzlesPageTest`.
- N23 The Missed check. AMENDS N13. RULING: the check reads each Band file at most once, for every
  Missed id at once (`Pack.prefetch`: the Bands the ratings name first, then, for ids still missing,
  the others), where it read every uncached Band once per lost id on each open. An id found gone is
  never looked for again in the process (the Pack is the Tool's own assets), and a Puzzle the last
  check found is kept without a read; each Band's Puzzles are found as soon as that Band is read. A
  tap never reads a file on the main thread. A lost row's tap starts nothing and the page stays. A
  tap on a row the check hasn't read yet starts nothing at once either, and is kept (the latest tap
  only): when the check ends, that Puzzle replays and the page goes to the board, as a tap on a read
  row does; if the check finds it gone, nothing starts and the row lightens; if the page was left
  first (back, or hidden), the kept tap is dropped and replays nothing. The check runs when the
  Puzzles page or Missed opens; one opened while a check on an older Missed list still runs (the
  list changed on the board meanwhile) makes it run again on the new list, and the kept tap lands
  after that run. "Missed · N" counts only the rows that replay. `PuzzleOwner.replayMissed`,
  `prefetchMissed`. Puzzle stays capitalised as the glossary term in the page's copy:
  "Continue Puzzle", "Next Puzzle", "Back to the rated Puzzle", "Past Puzzles", like "Every Puzzle is
  finished" and the strip's "Next Puzzle". `PuzzlesPageTest`, `PuzzleOwnerMissedTest`.

## Coordinates and marks (owner, 2026-09-30)
- K1 No coordinate on a marked square. AMENDS R1.7's "coordinates inside the edge squares".
  Contradiction: a coordinate sits in its square's corner, where the last Move's corner marks (A5)
  and the selection border cross it, and the check, Puzzle Hint, Game Hint and capture rings pass
  through it; the selection border, drawn after it, covers part of it. Mocks weighed moving the
  coordinates in (the pieces cover them there), rank numbers in the margin (the file letters still
  collide), and thinning the marks until they clear the coordinates (under the 2 dp stroke floor,
  and the selection no longer the heavy border R1.7 chose). RULING: a square whose mark crosses its
  coordinate draws no coordinate while the mark is there: the last Move's two squares, the selected
  square, the square under a dragged piece, the checked king, the piece to move under a Puzzle Hint
  or a Game Hint, the Game Hint's destination when it holds a piece, and every capture target.
  Target dots stay in the middle of their square and leave the coordinate. A drag along an edge
  hides and shows the coordinates it passes, as the outline moves. The marks keep their sizes. A
  rank or file stays readable from its neighbours, and at most a few edge squares go quiet at once.
  `markedSquares`, `MarkedSquaresTest`.

## Dependencies: the QR scanner's stack left out (orchestrator, 2026-10-03)
- T1 Every build leaves out ML Kit and what it pulls in (the exclude covers every configuration).
  Contradiction: Light's `sdk:ui` declares ML Kit barcode scanning and CameraX for
  `LightQrCodeScanner` alone, which Chess never shows, so every APK carried Google's proprietary
  barcode binary (`libbarhopper_v3.so`, about 20 MB of 29 MB, four ABIs) with Play services,
  Firebase components and Google's Data Transport, under Google's terms, beside GPLv3 Pirarucu: the
  "GPLv3 + ML Kit" question LEDGER held for Light's portal. RULING: `tool/build.gradle.kts`
  excludes, from every configuration, the groups `com.google.mlkit`, `com.google.android.gms`,
  `com.google.firebase`, `com.google.android.datatransport`, `com.google.android.odml` and
  `androidx.camera`, as the sibling Tool Reader does. Nothing else in Chess's graph needs them: no
  Chess source names the scanner or any excluded class, the SDK names them only in
  `LightQrCodeScanner.kt`, and OkHttp (the Relay) stays. The release APK goes from 29.4 MB to 7.4
  MB; its dex references none of the excluded classes, and its manifest loses ML Kit's and Data
  Transport's components (`MlKitInitProvider`, `MlKitComponentDiscoveryService`,
  `TransportBackendDiscovery`, `JobInfoSchedulerService`, `GoogleApiActivity`, CameraX's
  `MetadataHolderService`). The merged permission set is unchanged: CAMERA comes from `sdk:ui`'s own
  manifest and INTERNET from OkHttp, and a Tool can't edit its manifest. Light's builder takes
  `tool/build.gradle.kts` as committed, so its release build leaves them out too
  (`scripts/light-build.sh`). Calling `LightQrCodeScanner` would now crash: Chess must never call
  it, and a Tool that needs a scanner drops the exclude. NOTICE and About drop the Google's-terms
  line, CameraX, javax.inject and the AutoValue annotations, which only that stack brought.
  `ToolMetadataTest` and `scripts/release-check.sh apk` guard it. Upstream: lightphone/light-sdk#178
  asks for the scanner to be opt-in.

## The user's own Moves slide (owner, 2026-10-03)
- Z1 AMENDS F11's "user moves instant" and A5's user-Move timing. Contradiction: the opponent's
  Moves slide in (A5, F11) while the user's own appeared at once, so a Move made by tap-tap, with
  the finger nowhere near the piece, jumped. RULING (owner): the user's own Moves slide too, in
  Puzzles and in Games against the computer. Scope (orchestrator):
  - A Move made by tap-tap (select a piece, then tap a square) slides in from its origin at the
    speed of the opponent's slide on that board: 250 ms in a Puzzle (`Motion.MS`), 200 ms in a Game
    (`Motion.ENGINE_MS`). A press that lifted no piece and released counts as a tap.
  - A Move made by drag and drop lands at once where it was dropped: the piece was under the finger.
  - A promotion chosen in the picker slides when the pawn reached the picker by tap-tap, and lands
    when it was dropped there (`PromotionChoice.dropped`).
  - Castling slides the king and the rook jumps, as the opponent's castling does: `Motion` slides
    the piece on the Move's destination, and the castling Move is the king's.
  - `MoveInput.Step.slides` says which; the screen passes it to `PuzzleOwner.play` and
    `GameOwner.play` as `slide`.
  - "Lands" (A5) stays the moment the Move is played, not the slide's end: the Puzzle's reply
    (`Attempt.REPLY_MS`, 300 ms) and the computer's Move (`GameOwner.REPLY_MS`, 300 ms) both come
    after the user's 250 ms or 200 ms slide has ended, so the two never overlap. Tests pin both
    inequalities.
  - The slide follows V5 and #26: it is cleared once it has played (`SLIDE_KEPT_MS`), so a board
    back from its Menu doesn't replay it; the opponent's next slide supersedes it; a wrong Move in a
    Puzzle is never drawn, so it never slides (A3).
  - Games with a friend (`FriendOwner`) are out of scope here: their Moves get slides later, with
    the rewrite of that code.

## v3 PR 3: the live socket (owner and implementation, 2026-10-03)
The client side of `/live` (docs/protocol.md, C1, G3, W7); the Relay's side was built and tested in
v3 PR 2 and is unchanged. Code: `relay/Protocol.kt` (`LiveFrame`: presence, entry, error),
`relay/RelayTransport.kt` (the `LiveConnector` seam beside `RelayTransport`, `OkHttpLiveConnector`),
`correspondence/LiveConnection.kt` (the pure state machine), `correspondence/LiveOwner.kt` (the
process's one socket), `FriendOwner.watch` / `unwatch`, `FriendGameViewModel`. U1, U2 and U4 are the
owner's rulings of 2026-10-03; U3, U5 and U6 are the implementation's, each the reading most
consistent with the log.
- U1 A covered board keeps its socket 10 s. AMENDS W7 ("closed in onAppPause", "only while that
  Game's board is on screen"). Contradiction: the board's own Menu is a screen of its own (N6), so
  a strict reading closed the socket, and dropped Live on both phones, every time a player opened
  the Menu to offer a draw or read the Moves. RULING: onScreenHide keeps the socket for 10 s, the
  Relay's PRESENCE_TIMEOUT_MS, then closes it; showing the same Game again within that time cancels
  the close and keeps the same socket. onAppPause closes it at once. Watching another Game closes
  the first at once (one socket per process). `LiveOwner.unwatch`, `LiveOwnerTest`. LightActivity
  calls onAppPause only on the top screen, so every Play a friend screen calls `FriendOwner.pause()`
  in its own: the board, the pages over it (`FriendScreen`: its Menu, Moves, Rename) and the list,
  under which a board just left may still hold its 10 s. A pause closes whatever socket there is,
  whichever Play a friend screen is on top (`FriendOwnerTest`, BoundaryTest); from Home or
  Puzzles, a board left less than 10 s before keeps its socket out the rest of that grace.
- U2 Live's place in the strip. AMENDS W4 and G3. Contradiction: W4 lists "Live · Your move" and
  "Live · Their move" as lines of their own without saying what they give way to, while every other
  W4 line is the Game's state or the user's own pending action. RULING: they replace only the plain
  "Your move · 2d" and "Their move · 2d"; Draw?, Time is up, a chosen Move's SAN, Sending, Not sent,
  a notice, a stop, Review and the end keep their place. Time Left hides while Live (the Deadline
  still holds, and returns to the line when Live goes). Live shows only once the Relay reports both
  Seats here (`live: true`) and drops when it reports the opponent gone, that is 10 s after the
  Relay last heard from them, read at the next ping (so 10 to 15 s, G3). There is no Live line once
  the Game is over. `FriendStrip.of(live = …)`, `StripFitTest.liveReplacesOnlyThePlainStatusLines`.
- U3 Y12's poll is the fallback. SUPERSEDES Y12's "until v3 PR 3's live socket". The board's
  one-minute sync (Y12's conditions: on screen, awake, waiting on the opponent) runs only while the
  Game's socket isn't open (`FriendState.linked`); while it is, a pushed entry reads the Game at
  once. The hourly LightWork job (W7) is unchanged.
- U4 Presence in the privacy statement. AMENDS W1 and ADR 0004's privacy line. Contradiction: W1's
  line says what the Relay stores (Moves, for 30 days); the live socket tells each phone something
  new about the other, that its player has the Game open now. RULING: two sentences in About
  (`UiCopy.PRIVACY_FRIENDS`), README, DESIGN.md and docs/privacy.md (there with "relay"): "While
  both phones have the same Game open, the Relay tells each phone that the other has it open. The
  Relay keeps no record of when either phone had a Game open." Approved by the owner, 2026-10-03.
  The Relay holds presence only on the open socket (game.ts's socket attachment), never in storage.
- U5 The connection's rules (`LiveConnection`, pure, tested under virtual time). The phone pings
  every 5 s (W7; OkHttp's own ping is off). The socket keeps the HTTPS client's timeouts, which
  bound the TCP connect, the TLS handshake and the wait for the 101; once open, OkHttp 5 clears the
  socket timeout and its reader lifts the read timeout between frames, so they never judge a quiet
  socket. The Relay answers every ping, so 12 s without any message (two pings unanswered, and
  slack) drops the socket: a network can die without a close. A socket not open 15 s after it was
  asked for is abandoned too (a hung upgrade, the 15 s of the HTTPS client's connect timeout, so a
  slow handshake to a Relay waking up isn't cut short), and one closed before it opened is
  cancelled, not closed, so its call frees its thread and its Dispatcher slot. A socket that closes
  or fails comes back after 1 s, then 2, 4 ... up to 30 s, each wait between half and all of its
  step (jitter, at least 1 s), reset by the Relay's first presence on an open socket, not by the
  open: a Relay that accepts and drops at once (1011) still backs off further each time. The 1 s
  ticker runs only while there is something to time, and sleeps while the connection is Stopped.
  Close code 4001 stops it: another socket of this Seat replaced it, and reconnecting would make the
  two replace each other forever. Close code 4004, or an upgrade answered 400, 401, 404 or 409,
  stops it after one `Correspondence.sync`, so the Game's own state says why (Game deleted, Seat
  lost, Update Chess) as an HTTPS read would; 426, 429, a 5xx or no answer back off. Every open
  reads the Game (`GET events`), since a push may have been missed while it was down, and a pushed
  entry is read, never applied: every Game Event still enters through the rules core's checks (C5).
  Reads of one Game never overlap; one asked for during another runs once after it. A fresh show
  restarts a connection that stopped on 4001 or on leaving, not one the Relay refused.
- U6 Which boards open a socket. Only a Correspondence Game's board (`FriendGameViewModel`, the
  only caller BoundaryTest allows), and only for a Game that has started and isn't Stopped: one
  that is over too, so a rematch offer or answer arrives at once. A pushed rematch entry (offer,
  accept, decline) reads every Game (`Correspondence.syncAll`), not only that one: an accepted offer
  of ours starts its new Game here at once, without opening the list, and a declined one cancels
  it. The board stays on the old Game, and so does the socket, until the player opens the new Game
  from the list (or, accepting, is taken to it); its Moves arrive by push only once its board shows.
  Home, Puzzles, the Play a friend list and an invite open none (ADR 0004 rule 2). The connector
  is built only in `FriendOwner.of`, after the Relay URL check, on the HTTPS client itself, its
  pool and timeouts (BoundaryTest); `wss://` for the Relay, `ws://` only to a debug build's local
  Worker.

## Takeback at the Result (owner, 2026-10-03)
- X1 Takeback after the computer's own Move ended the Game. AMENDS "Takeback rule corrected" ("No
  Takeback ... after the Game is over") and the v2 PR 5 core's Takeback line; keeps B5's "takeback
  always (counted in PGN)" and contradiction 6. Contradiction: B5 says Takeback always, but a user
  mated (or stalemated, or drawn by repetition) by the computer's reply to a blunder could not take
  that blunder back, while the same blunder one Move earlier could be. RULING: in a Game against
  the computer, Takeback stays on at the Result when the computer's Move made it: checkmate,
  stalemate, or a draw by repetition, the 50-move rule or insufficient material that the
  computer's Move completed (`GameRecord.endedByComputersMove`). Not after the user resigns or a
  draw the user offered and the computer agreed (the user's own choice; draws are never claimed,
  contradiction 9), and not when the user's own Move ended the Game (the user mated or stalemated
  the computer: nothing of the computer's to undo). A Correspondence Game still has no Takeback (v3,
  contradiction 6, W10). The Takeback is the one "Takeback rule corrected" cuts: back to just
  before the user's latest Move, so the computer's ending reply goes too; the Takebacks counter in
  the PGN headers goes up by one; the user is to move and the Game is in play again.
  - The Games page: the finished Game went to the front of `finished` when it ended (B7). The
    Takeback takes it off and makes it the Game in progress, with its FEN checkpoint, in one save
    (`GameData.reopen`), so the list never holds it twice and keeps no orphan. Only the Game that
    ended last can be reopened (`GameData.endedLast`: nothing in progress, and it is the newest
    entry); the Result shown after a relaunch (R4.11) is that Game, so the Takeback works there too.
    A Game reviewed from the Games page never offers it (its Menu is Pieces alone, N17).
  - When the list was full (50, B7), ending the Game dropped the oldest entry; the Takeback doesn't
    bring it back, so the list holds 49 until the next Game ends.
  - The same Move again gets the same reply at Levels 1-7 (R4.8: the seed and a fresh engine).
  - Where (owner, 2026-10-03, SUPERSEDES this PR's first draft, which kept the action row to Next
    and rejected a Takeback button beside it): when X1 allows a Takeback, the Result's action row
    reads "Takeback · Next", Takeback first (`GameButton.TAKEBACK`, described "Take back your last
    Move", the same action as the Menu's row), and Takeback also stays the first row of the
    Result's Menu (then Flip board, Moves, Think Time at Level 8, New game). When it isn't allowed
    (Resign, an agreed draw, the user's own ending Move) the row keeps Next alone (R4.1). AMENDS
    R4.1 and R4.16's "Takeback leaves the strip": the Result is a moment at rest, where the
    Takeback is the one thing a user mated by a blunder reaches for. Two buttons stay within
    contradiction 2's three, and StripFitTest checks "Takeback · Next" with the Captured Pieces
    on every Result a Game's board can show (E13, E15). Review keeps Latest alone and hides the
    Menu, Takeback with it (N21).
  - `GameRecord.endedByComputersMove`, `GameState.canTakeBack`, `GameFlow.takeback`,
    `GameData.endedLast`/`reopen`, `GameMenu`. Tests: `GameFlowTest` (mate, relaunch, each
    automatic draw, resign, agreed draw, the user's own mate and stalemate, a Game not the newest),
    `GameStoreTest` (the round trip through the file), `GameOwnerTest` (the owner's Games page),
    `MenuTest` (the Result's Menu and action row), `StripFitTest` ("Takeback · Next" fits).

## Captured Pieces: the ends swapped (owner, 2026-10-03)
- J1 The bottom Side's end at the right. AMENDS P3's ends ("at the left end the pieces the Side at
  the bottom of the board has taken ... both ends read pawn ... queen from left to right") and E12's
  ("the bottom Side's end files in from the board's left edge"). RULING: the Captured Pieces the
  Side at the bottom of the board has taken (the user's, as a rule) file in from the board's RIGHT
  edge, the top Side's from its LEFT edge. The row still follows the board as drawn: a flipped board
  swaps the two ends, as P3 has it. Each end starts at its own edge with its pawns, then knights,
  bishops, rooks and queens going inwards, so the left end reads pawn to queen from left to right
  (as P3's left end did) and the right end queen to pawn, its pawns at the right edge (P3's right
  end mirrored). The fanned hand keeps "the inner piece over the outer" at both ends: each end is
  drawn from its edge inwards (`CapturedRowLayout.place`), so a later drawing lies nearer the
  middle. The Material Lead stays just inside the leading Side's end: at the right when the bottom
  Side leads. Sizes, steps, `fit`'s one factor and the crowded row (fifteen a Side, a lead of 103
  either way, ends apart at P3's steps) are unchanged; each end's geometry is the old one mirrored.
  - Accessibility (orchestrator's choice): the label keeps naming Sides and keeps the bottom Side
    first, "Captured by White: ... Captured by Black: ..." with White at the bottom, though its end
    is now the row's right one. The meaning is unchanged (the user's captures first); a screen
    reader reads the label, not the row's left-to-right order. Rejected: reading the left end
    first, which would put the opponent's captures first only because of where they are drawn.
  - Why: the owner reviewed mocks of both placements, a Lichess-style net difference, and the
    flipped and Black-at-the-bottom cases (2026-10-03). chess.com and Lichess show each player's
    captures beside that player's name and move them on a flip; over-the-board custom (no FIDE or
    US Chess rule covers it) keeps captured pieces beside the player who took them; nothing
    documented says where strong players put them. Left against right is the owner's preference.
  - Tests: `CapturedRowTest.theBottomSidesCapturesStartAtTheRightEdgeAndTheOthersAtTheLeft`
    (replaces `theBottomSidesCapturesStartAtTheLeftEdgeAndTheOthersAtTheRight`),
    `aFlippedBoardSwapsTheEnds`, `eachEndIsDrawnFromItsEdgeInwards` (new: pawns at each edge,
    queens innermost, each end drawn from its edge inwards, both Sides at the bottom),
    `noLeadWhenLevelAndALeadAtTheEdgeWhenItsSideTookNothing` (the lead at the left or the right
    edge by Side), `theWidestRowFitsTheBoardWithoutItsEndsMeeting`;
    `StripFitTest.theCapturedPiecesRunFromEachEdgeOfTheBoard` with the edges swapped.

## The Player Rating in parentheses, and off Home (owner, 2026-10-08)
- Q1 A provisional Player Rating shows in parentheses, and Home shows no rating. SUPERSEDES the
  question mark in A7 ("1500?" while RD > 75), N11, N15 and wherever this log quotes it ("1176?",
  "1727?", 'the "?" goes after about 48 Puzzles'); SUPERSEDES N11's rating on Home's Puzzles row
  (and the line "The rating is on the Puzzles row ... still shows once on Home"). RULING (owner,
  2026-10-08): while the Player Rating is provisional (RD > 75, A7's threshold, unchanged) it reads
  "(1500)", not "1500?"; settled, it is the bare number, as before. Home's Puzzles row is just
  "Puzzles", always: Home shows no rating at all. The rating still shows on the Puzzles page's last
  row, "Player Rating · (1176)" (N12), and on the Player Rating page (N15), whose line reads "The
  parentheses go after about 50 rated Puzzles." while it is provisional. N11's five rows, their
  order and the wheel rule are otherwise unchanged.
  - Why: the owner's call. A question mark after a number reads as doubt about the number, or as a
    typo; parentheses are the usual mark of a provisional rating. The rating belongs to Puzzles, and
    the Puzzles page is one tap from Home.
  - The save file is unchanged (the rating and its deviation, A7); only `Glicko.text` changes, so a
    v0.4.1 save shows "(1855)" where it showed "1855?". `scripts/release-drive.py state` reads both
    forms as one rating, so `release-check.sh upgrade` compares across them.
  - `Glicko.text`, `HomeRows.of(yourMove)`, `UiCopy.PROVISIONAL_NOTE`. Tests: `Glicko2Test`,
    `HomeTest` (no Home row shows the rating), `PuzzlesPageTest` ("Player Rating · (2999)" fits one
    line; the page's provisional line).

## Light's design note (Light, 2026-11-11; owner, 2026-11-21)
Light's Tool Library team reviewed the 0.5.0 submission (accepted as it was) and sent two notes on matching
LightOS, each with a mock-up. The owner asked for both.
- LD1 Home's rows at LightOS `Heading` size. AMENDS N11 (its five rows, order and wheel rule are
  unchanged). RULING: Home's rows use `LightTextVariant.Heading` (38 design px) instead of `Copy`
  (30), "the size of other lists in LightOS", with 16 dp more space above the first row, as the
  mock-up has it (`Rows.HOME_TOP`), and 10 dp above and below each row instead of 12
  (`Rows.HOME_ROW_PADDING`), for the mock-up's spacing. The Menu pages keep `Copy`.
  - Home's friend row: "Play a friend*" while a Game waits on the user's Move, LightOS's notification
    asterisk (its Home screen marks a Tool with a notification this way; the community Tools copy
    it), instead of "Play a friend · Your move: 2" (SUPERSEDES W6's and N11's Home copy). At
    `Heading` size the old copy wrapped to two lines, and the owner asked what the number meant.
    TalkBack still reads "Play a friend · Your move: 2" (`UiCopy.playFriendDescription`). The
    Play a friend list's rows keep their "Your move" status.
    (PV62, owner 2026-12-08, REPLACES this meaning: the asterisk now shows while any Play online
    row has Unseen News, and is read "Play online, new".)
  - `MenuRow(variant, description)`, `HomeScreen`, `HomeRow.description`. Tests:
    `ActionBarFitTest.homeRowsHoldOneHeadingLine` (every row holds one line), `HomeTest`,
    `FriendPagesTest`.
- LD2 Text buttons in LightOS's bottom bar, all caps. AMENDS W6/N7 (the Play a friend list's strip)
  and F7 (the new-game page's Start row). RULING: the Play a friend list's buttons are "NEW GAME" and
  "JOIN GAME" (which opens Enter code, unchanged) in the bottom bar, one at each end; the new-game
  page's Start row becomes "START GAME" alone in the bar, centred (F7's second tap went in LD4). "Join game" replaces "Enter code" everywhere, as Light's
  mock-up has it (owner, 2026-11-21): the list's button, the page's title (then "Sending" and the
  answers, unchanged), and the empty list's "Create a code for a friend, or join theirs." "Code"
  stays for the thing typed. `ActionBar` copies light-sdk
  `LightBottomBar`'s geometry and `Button` text and adds the lightened, inert state at the cap of
  five (W6), which the SDK's bar can't show. The copy stays in sentence case in `UiCopy`;
  `ActionBarLayout.label` puts it in caps.
  - Scope: the two screens Light's note showed. The boards' action row and the invite page's strip
    followed in LD3.
  - Tests: `ActionBarFitTest` (the bar's units match the SDK's source; caps; each label fits);
    `StripFitTest` no longer carries the list's strip.
- LD3 Every text button in caps, in the bottom bar where there is one (owner, 2026-11-21: "every text
  button, in this release"). AMENDS E13/E14 (the action row's text style), R1.8/N4/W6 (the invite
  page's strip) and W6 (the friend New game page's Create code row). RULING:
  - The boards' action row (Puzzle, computer, friend, Games Review): there is no room for LightOS's
    53 dp bottom bar under the board (the top bar's 40 dp and the board's 312 leave 37.33 dp), so the
    row keeps its place and layout E's geometry (centred group, 8 dp padding, each target the row's
    full height) and takes the bar's text: `LightTextVariant.Button`, all caps through
    `ActionBarLayout.label` ("HINT", "MOVE NOW", "CLAIM WIN"). TalkBack keeps the sentence-case
    descriptions. E13's ink is now the capitals': `BarLayout.BUTTON_INK_ASCENT` 0.711 em (Roboto
    Medium's cap height), no descent, centred as before between the Captured Pieces' ink and the
    row's bottom (about 3.8 dp clear of each on the LP3; on the emulator the ink measured 50 px above
    and 49 below, centred). The 15 dp drawings, sized for `Copy`'s taller ink, keep their size.
  - The invite page: no strip. The status ("Expires in 48h", "Tap again to cancel", "Not sent", a
    notice) is a lightened `Copy` line in the page under the code's note; the Menu mark moves to the
    top bar's right, the boards' painter (E1); "CANCEL" or "RETRY" sits alone in `ActionBar`,
    centred; a notice shows no button. `Strip` and the strip-only `StripLayout` measures are deleted.
  - The friend New game page: "CREATE CODE" alone in `ActionBar`, as the computer's New game page's
    "START GAME" (LD2); "SENDING" while it is sent; lightened and inert while sending or at the cap
    of five (W6). The cap's line stays in the page.
  - Join game: the SDK text editor's own bottom bar gets `ActionBarLayout.label(UiCopy.JOIN)`,
    "JOIN" (the SDK shows the label as given; it is not edited).
  - Menu rows (Resign, Offer draw, Reset rating, ...) are list items and stay `Copy`. Rename's "Save"
    (the same SDK editor as Join) shows "SAVE" (owner: every text button).
  - Tests: `StripFitTest` measures the action row's labels as `Button` caps with 0.15 em tracking
    (every combination still fits within the board's edges), the new baselines (33.53 dp on a Game's
    board, 25.58 on the Puzzle board) and each invite status in the page's 312 dp line;
    `ActionBarFitTest` adds Create code, Sending, Cancel, Retry and Join.
- LD4 One tap starts a new Game. AMENDS F7 for the new-game page (F7's second tap stays for the
  unbuilt "Play from here", where one stray tap in a Puzzle's Menu would end the Game against the
  computer). RULING (owner, 2026-11-21): START GAME starts the new Game at once, also while a Game is
  in progress; there is no second tap and no "Tap again to replace". The page's note, shown whenever
  a Game is in progress, now reads "Your current Game will be saved to Games as unfinished." (was
  "The Game in progress is saved as unfinished.").
  - Why: with a Game in progress the page is reached only deliberately (Home's Play the computer
    opens the board; the page is board, Menu, New game, then the choices), the note says what happens
    before the tap, and nothing is lost: `GameData.startNew` files the old Game at the top of Games,
    Unfinished, to replay (the list keeps the last 50). A first pass relabelled the second tap "START
    NEW GAME"; the owner asked why two taps at all.
  - The Menu rows' "Tap again to resign / reset / forget" and the invite page's "Tap again to cancel"
    status are list rows and a status line, not buttons, and keep their second tap and copy.
  - `Confirm.REPLACE` and `UiCopy.REPLACE_CONFIRM` are gone. Test: `GameFlowTest` "one Game at a
    time, Start replaces it at once and saves it unfinished (LD4)".

## Puzzle feedback and Difficulty (owner, 2026-11-22)
Two Lichess parities for Puzzles, in 0.6.0. A3's scoring and the result copy are unchanged.
- PD1 The wrong Move is shown, then taken back. AMENDS A3's "take it back" (when it goes back, not
  what it scores) and Z1's "a wrong Move in a Puzzle is never drawn, so it never slides". RULING
  (owner, 2026-11-22): a wrong Move lands on the board like any of the user's Moves (by tap-tap it
  slides in, dropped it lands at once), with its last-move marks and input locked, and is taken back
  550 ms after it is played (`Attempt.WRONG_MS`: Z1's 250 ms slide, then 300 ms at rest); the piece
  slides home over 250 ms, and a piece it took reappears. Lichess does the same (lila
  `ui/puzzle/src/ctrl.ts`: `applyProgress('fail')` calls `revertUserMove`, 300 ms).
  - Why: before, the piece just didn't move. After the first miss "Try again" didn't change, so a
    second wrong Move read as a missed tap.
  - Scoring as A3: the first wrong Move while Open fails the Attempt and is scored once, at that
    moment; later ones only count. The status reads "Try again" from the wrong Move on, with Hint and
    Solution as usual, so the strip doesn't flicker; either, tapped while the Move stands, takes it
    back first and then acts. A Missed replay behaves the same, unrated. Games are untouched.
  - The shape: `Stage.WRONG` in the Attempt's state machine, with `Attempt.wrong` set exactly in it
    (an init check); `positions` and `moves` include it, `played` never does. The stage clock takes
    it back (`advance`). `slideAfter` slides it home as the reversed Move, since `Motion` animates the
    piece on the Move's destination: after the take-back that is the wrong Move's origin.
  - Save: WRONG is transient. The file keeps `played` and "Try again" (`justWrong`), so a kill while
    the Move stands relaunches in Try Mode reading "Try again"; `Attempt.resume` never yields WRONG.
  - Tests: `AttemptTest`, `PuzzleOwnerTest` (the slide in and home, the clock), `PuzzleOwnerMissedTest`
    (the owner's clock takes it back), `MenuTest` (the strip during WRONG), `PuzzleFlowTest` (the
    kill, the replay).
- PD2 Puzzle Difficulty. AMENDS A7's window (it is now around the Player Rating plus an offset) and
  N17/N18's Puzzle board Menu. RULING (owner, 2026-11-22): Lichess's five steps (lila
  `modules/puzzle/src/main/PuzzleDifficulty.scala`): Easiest −600, Easier −300, Normal 0, Harder
  +300, Hardest +600, added to the Player Rating where `PuzzleFlow.pick` and `prefetchNext` look
  (`Pack.candidates` still widens by 100 while the window is empty, so the Pack's ends are covered).
  The default is Easier, for new and existing save files (`PuzzleData.difficulty`, no schemaVersion
  bump: it only adds a field, as P2's `pieceSet`; an unknown value reads as Easier).
  - The Puzzle board's Menu gains "Difficulty · Easier" first, above Pieces; each tap moves to the
    next value in place (Hardest wraps to Easiest), as the Pieces row does.
  - A change keeps the Puzzle on screen, whatever its stage, and clears the Puzzle chosen for Next
    (`upNext`), so Next chooses for the new Difficulty; the owner reads the new window ahead off the
    main thread (N23). Reset rating leaves it alone.
  - It never changes the Player Rating or the scoring: Glicko already weighs each result by the
    Puzzle Rating.
  - `PuzzleDifficulty`, `PuzzleFlow.nextDifficulty`, `PuzzleOwner.nextDifficulty`,
    `PuzzleMenu.of`, `UiCopy.difficultyRow`. Tests: `PuzzleFlowTest` (each step's target, the Pack's
    ends, the cycle, the save file), `MenuTest` (the row, first, and its fit), `PuzzleOwnerMissedTest`
    (the read ahead).
- PD3 Considered and left out (owner, 2026-11-22):
  - Softening the rating change by theme (lila `PuzzleFinisher` `ponder`): A7's Glicko-2 stays as it
    is.
  - Vibration on a wrong Move: no.
  - "Completed" in place of "Failed" (Lichess's wording after a fail): "Failed" stays (D1).
  - Backups (light-sdk docs/backups): deferred to the next milestone (LEDGER.md).

## Light's system keyboard (Light, 2026-12-02; owner, 2026-12-02)
Light asked every Tool to build on light-sdk v0.2.14 or newer before the Tool Library launches, and
to move text entry to `editText` (lightphone discussion #335): LightOS will ship one system-wide
keyboard app, and `editText` opens it when LightOS reports it, falling back to the embedded keyboard
otherwise. `LightTextInputEditor` used directly never opens the keyboard app. In 0.6.1, on v0.2.15.
- LD5 Join game and Rename through `editText`. AMENDS W6's "errors stay on the page" and LD3's JOIN
  for Join game. RULING (owner, 2026-12-02):
  - Join game opens the editor at once (title "Join game", JOIN). JOIN closes it; the Join game page
    behind it reads "Sending" while the Relay answers. A refusal (or a code that isn't a code) opens
    the editor again with W6's error copy as its title ("No such code", ...) and the typed code kept,
    so the outcome matches 0.5.1's in-place title. Back from the editor leaves Join game, as before.
  - Rename opens the editor straight from the Menu's Rename row (title "Rename", SAVE, the Opponent
    Label filled in); SAVE stores it, back leaves it unchanged. `FriendPage.RENAME` is gone.
  - Why: the email's "free upgrade" applies only to `editText`; the one-shot editor can't change its
    own title while open, so the error moves to a reopened editor (the owner chose this over an error
    line on the page with a retry, and over keeping the old editor).
  - Implementation: `JoinStep` (Editing, Open, Sending, Done) on `FriendViewModel`; the page opens the
    editor or leaves from composition. Found on the emulator: light-sdk v0.2.15's fallback editor
    (`TextEditorScreen.finish`) completes the result before it pops itself, so an editor reopened
    inside `onResult` was popped at once. Worth reporting to Light (the maintainer's to post).
  - Tests: `FriendOwnerTest` (Join game's steps against the fake Relay: not a code, no such code, a
    joined Game, back).

## Online Games are public (owner, 2026-12-04)
Chess will publish every finished online Game in a public log, so the stance ships before the log
does, in 0.6.2. AMENDS W1 and ADR 0004's privacy line ("nothing shared"); the design is in LEDGER.md
("Who sees a Game") and gets its own ADR with protocol v2.
- PV1 About line (`UiCopy.PRIVACY_FRIENDS`), RULING (owner, 2026-12-04): "Online games are public.
  Chess will publish each finished game's moves and result, without names or the time of day. Chess
  has no accounts and doesn't ask for your name, email or phone number. Puzzles and games against the
  computer are never sent anywhere." Why: the stance first; "never asks" only for what Chess never
  collects; "never publishes" only for what the Relay holds but keeps private.
- PV2 Dates, RULING (owner, 2026-12-04): the log shows no times of day but, because a Game appears
  the day after it ends, roughly which days it was played; docs/privacy.md says so rather than "never
  when you played" (three wording reviews found that claim false in effect).
- PV3 No cut-off, RULING (owner, 2026-12-04): Games played from 0.6.2 on may be published once the log
  exists; no version cut-off is stated.
- PV4 Private contact, RULING (owner, 2026-12-04): GitHub private vulnerability reporting is on, and
  docs/privacy.md points requests about a published Game there, not to public issues. AMENDED by
  PV38: privacy.md and the public page no longer name a channel for requests about a published
  Game; the Security tab is the place to report a security problem.

## Protocol v2 (overnight, 2026-12-04)
The choices behind docs/protocol.md v2.0, ADR 0005 (Play online and the Public Log) and ADR 0006
(losing on time). The owner's rulings they build on are in LEDGER.md ("Time running out",
"Live-ready", "Strangers", "Who sees a Game", "Open design, pairwise contacts") and PV1-PV4 above.
The owner asked for the ledger's default wherever a choice was open, so every entry below is
decided overnight, owner to confirm. PV5-PV15 come from the overnight design brief. PV16-PV31 are
details the brief left open or review raised, chosen while writing the spec (the simplest rule each
time).
- PV5 v1 Games are never published. Decided overnight, owner to confirm. NARROWS PV3: Games played
  on 0.6.2 speak v1 and stay out of the log. Why: a permanent log can't unpublish, and v1 carries no
  `result` or `ended`, so a v1 entry's Result would be the Relay's guess.
- PV6 Only v2 Games with at least one Move enter the Public Log. Decided overnight, owner to confirm.
  A Game resigned or lost on time before White's first Move has nothing to publish.
- PV7 A Log Entry's Log Day is the UTC date the Game ended (its end date, not its start). Decided
  overnight, owner to confirm.
- PV8 The entry's `result` is projected from the ending: resignation, the other side wins; time, the
  other side wins; agreement, a draw; final-move, the closing Move's `result`. Decided overnight,
  owner to confirm. AMENDED by PV36 for time: the stored `timeResult`'s `result`, and the projection
  only when none was stored within the wait (PV37).
- PV9 Fail-safe: if the latest Heartbeat is more than 15 minutes old (or the `Heartbeat` Durable
  Object, named so in code because "clock" is an Avoid word, can't be reached) when a time decision
  is due, the Deadline counts as not passed and the alarm is set again 15 minutes later. Decided
  overnight, owner to confirm. Why: the scheduler itself may be down, and an outage must never lose
  a Game.
- PV10 Contacts ship as protocol and Relay support only; the phone's Contact screens ("Play again
  sometime", Contact Invites) wait for the owner's design review. Decided overnight, owner to
  confirm. AMENDED by PV70: the phone now holds the core (offers, Contacts, Contact Invites) with
  no screens yet.
- PV11 Find an opponent pairs first in, first out among Tickets with an identical Time Control (the
  same canonical JSON). No rating, no region, no other preference. Decided overnight, owner to
  confirm.
- PV12 The Matchmaker holds at most 1,000 waiting Tickets; past that, `429 matchmaker_full`.
  Decided overnight, owner to confirm.
- PV13 A Ticket expires 7 days after it was opened, and a matched Ticket is kept 7 days for the
  waiting phone to read. Decided overnight, owner to confirm.
- PV14 The public page loads nothing from a third party (no web fonts, no CDN; system fonts only), so
  a visitor's address reaches only the Relay. Decided overnight, owner to confirm.
- PV15 A v2 loss on time has no lone-king exception: the side that ran out loses. Decided overnight,
  owner to confirm. AMENDS V4 (FIDE 6.9, a claimant with a lone king draws) for v2 Games only. The
  brief said this matched today's claim; V4 says otherwise. Why keep it: the Relay can't see material,
  so the Public Log's projected `result` (PV8) would disagree with the phones' Result for those
  Games. The alternative is to keep V4 on the phones and have the log record `ending: "time"` with
  the phones' Result sent on a later entry. SUPERSEDED by PV36 (owner, 2026-12-04): that alternative
  is the ruling.
- PV16 Order of checks on a v2 append: the seat secret, `game_not_started`, `v` and the body's
  format, idempotent re-append, then, for every kind except the rematch kinds and `contactOffer`,
  `game_closed` on a log closed by resignation, agreement or a final Move and `time_up` on a log
  closed by time or an open log past its Deadline, then `seq_conflict`, `ply`, `not_your_turn` and
  the rules for each kind. A Move stored before the Deadline whose answer was lost is never refused
  on retry, a late Move on a resigned Game gets `game_closed`, and a log closed by time keeps
  answering `time_up` (same `deadline` and `side`). Decided overnight, owner to confirm.
- PV17 A Game's end time is its closing entry's `serverTime`, or for a loss on time the moment the
  Relay closed the log. An entry whose Log Day is already sealed when it reaches the PublicLog (a
  late alarm, say) goes in the earliest unsealed day. Decided overnight, owner to confirm. Why: a
  sealed day can never change.
- PV18 `deadline` on reads is the unextended Deadline until it passes, then the extended one (the
  Relay reads `Heartbeat` only then). A phone's Time Left can grow once. The live socket sends
  nothing for a close by time; the phone reads `GET events` when the Deadline it shows passes.
  Decided overnight, owner to confirm.
- PV19 `contactOffer`: once per Seat per Game (a second gets the new `409 contact_already_offered`),
  only on a started Game (`game_not_started` otherwise), accepted on a closed log even after the
  rematch answer, exempt from `time_up` and the 2,000-entry cap, and compared on idempotent
  re-append. Decided overnight, owner to confirm.
- PV20 The Relay counts a Seat as having received an entry once a `GET events` or `/sync` answer to
  that Seat included it, or once that Seat reads with `since` at or past it (a read with `since = s`
  says the phone holds every entry up to `s`, its own appends included). An append's answer and a
  live push don't count. Decided overnight, owner to confirm. Why: only a read proves the phone
  stored what it got; the `since` rule was added after code review found that a phone never reads
  its own `contactOffer` back, so without it the halves would stay until the Game is deleted.
- PV21 Contact secret and invite ids: the secret is SHA-256 of the two halves sorted as ASCII and
  joined with `"."`; `id(n)` is the lowercase hex HMAC-SHA256 keyed by the secret over the ASCII
  decimal of `n`, from 1. `n` goes up only when a Game starts through `id(n)`, so an expired or
  cancelled invite leaves it unchanged. Decided overnight, owner to confirm.
- PV22 Contact Invite answers: `PUT` is `201`, then `200` with the same body for a retry with the
  same secret; `GET` answers only while the invite is open, `404 invite_not_found` otherwise; a
  malformed id is `400 bad_request`; the Game is stored in the Durable Object `contact:<id>`.
  Decided overnight, owner to confirm.
- PV23 Matchmaker details: a repeated `POST /v2/match` with a known secret answers the Ticket's
  state and ignores the body's Time Control; a matched Game is pinned to the older Ticket's `v`;
  `matchmaker_full` sends `Retry-After: 60`; `GET` and `DELETE /v2/match` are not rate-limited; a
  secret whose Ticket expired or was forgotten may open a new one; `GET` and `DELETE /v2/match` with
  a missing or malformed bearer get `401 bad_seat_secret`. Decided overnight, owner to confirm.
- PV24 A Game Durable Object retries sending its Log Entry from its alarm until the PublicLog
  acknowledges it; the PublicLog stores one entry per `game` hash. Decided overnight, owner to
  confirm.
- PV25 Log API: anything that isn't a sealed day gets `404 not_found`; `Cache-Control` is sent on
  `200` only; no CORS headers, deliberately (the page is same-origin, and a verifier needs no
  browser). A witness file holds the day's Fingerprint and a newline, and the workflow fails if a
  day's existing witness file disagrees. Decided overnight, owner to confirm.
- PV26 Analytics count v1 requests too, under major `"v1"`, with the route names listed in
  docs/protocol.md. AMENDS the spec's "The Relay logs nothing about requests" with a sentence on
  these counts; C6's "Workers Logs off" and H8's "observability off" stand. This is the note against
  C6 that LEDGER.md "Strangers" asked for. Decided overnight, owner to confirm.
- PV27 A v2 Game is deleted 30 days after its latest entry or its close by time, whichever is later,
  so both phones have 30 days to read a loss on time. AMENDS the 30-day rule in LEDGER.md ("Who sees
  a Game"), ADR 0004 rule 3 and C6, for v2 Games. Decided overnight, owner to confirm.
- PV28 While Find an opponent is on screen the phone reads its Ticket every 15 seconds; otherwise
  the hourly sync job reads it. Decided overnight, owner to confirm.
- PV29 A v2 Game also closes by time on a read after its Deadline and from the Game Durable Object's
  alarm, set at the Deadline. Decided overnight, owner to confirm. DEPARTS from LEDGER.md "Time
  running out" ("a check when the request arrives, no timer"). Why: an abandoned Game must end and
  enter the Public Log without any request. The `time_up` check on arrival is unchanged. The spot
  check that the Heartbeat sees real gaps is still open (ADR 0006).
- PV30 docs/privacy.md says Games started with Chess 0.6.2 or older (protocol 1) are never
  published. Decided overnight, owner to confirm. AMENDS PV3's "no version cut-off is stated": it
  narrows the approved wording in the safe direction, telling players what PV5 already rules.
- PV31 The Public Log's `first` day is the UTC date of the first heartbeat after the first v2
  deploy: the 5-minute cron asks the PublicLog to write its `log_meta` row if absent. Until then
  `GET /v2/log` answers `first: null`, and the PublicLog acknowledges no entry (the Game retries,
  PV24); an entry whose Log Day is before `first` goes in the earliest unsealed day. Decided
  overnight, owner to confirm.
- Kept: the term Correspondence Game, though a Live Time Control is reserved. If live play is ever
  built, the term needs a pass. Decided overnight, owner to confirm.
- PV32 A rematch of a v1 Game is created on v1, so an opponent still on 0.6.x can accept it; like
  every v1 Game it is never published (PV5). A rematch of a v2 Game stays v2. Decided overnight
  (orchestrator, PR 53 review), owner to confirm.
- PV33 A Game from Find an opponent has no Invite Code, so its Opponent Label is the first four
  characters of its gameId in upper case (`Correspondence.matchedLabel`). Decided overnight, owner to
  confirm or rename.
- PV34 The Witness is the orphan branch `log-witness`, written only by
  `.github/workflows/log-witness.yml` through GitHub's contents API, outside the PR flow (it is data,
  not code). Decided overnight, owner to confirm.
- PV35 The Relay runs without its Analytics Engine binding until the owner enables Analytics Engine
  on the Cloudflare account (an account setting); the code writes nothing without it, and
  re-enabling is one `analytics_engine_datasets` entry per environment in `relay/wrangler.jsonc`.
  Decided overnight. AMENDED (owner, 2026-12-05): Analytics Engine is enabled on the account and
  both datasets are bound in `relay/wrangler.jsonc` (PR 60); the binding stays optional in the code.

## V4 for v2: the Result of a Game lost on time (owner, 2026-12-04)
Protocol 2.0 is amended in place: no v2 phone has shipped and production's Public Log holds no Game.
- PV36 RULING (owner, 2026-12-04): restore V4 for v2. SUPERSEDES PV15; AMENDS PV8 for time and
  ADR 0006. The Relay still decides that time ran out; a phone supplies the Result, as ADR 0002
  intends. Rule (rules core, `LostOnTime`): if the side that did not run out has only its king, the
  Game is drawn (`DrawReason.INSUFFICIENT_MATERIAL`), else it wins on time; V4's exact case, no
  helpmate search, the same as a v1 Timeout Claim. Wire: a new kind `timeResult` (`result` and the
  current Position's `hash`), accepted only on a v2 Game closed by time, from either Seat, once per
  Game; the Game's state is checked before `result` (another `timeResult` gets `409 game_closed`
  whatever its `result`); `result` must be the win of the side that did not run out or a draw
  (`400 bad_request` otherwise); exempt from `time_up` and the 2,000-entry cap; no new error code.
  `ended` for time carries `result` once one is stored. The phone that first reads the close appends
  it through the pending entry (saved first, sent with retry); the other phone, or one whose own
  `timeResult` gets `game_closed`, compares the stored `result` with its own, and a mismatch is "Out
  of sync" (C5). Only `ended.result` and the log entry are compared, never the Public Log's entry.
  A draw on time shows the copy a v1 claimant with a lone king already gets ("Draw: dead position").
- PV37 A Game closed by time sends its Public Log entry when a `timeResult` is stored, or 3 days
  (`TIME_RESULT_WAIT_MS`, counted from the close by time) after the close if none is, whichever
  comes first; without a report the entry's `result` is the plain projection. A `timeResult` that
  comes later is still accepted and sets `ended.result`, but the entry already sent never changes.
  `endDay` is the close's day number and the Log Day follows PV17 (the close's UTC date, or the
  earliest unsealed day if that date is sealed), so a 3-day wait often lands the entry on a later
  Log Day. Decided by the orchestrator from the owner's "a few days"; confirmed by the owner,
  2026-12-04. Why: long enough for a phone that is off for a weekend to read the close and report;
  short enough that the log is not held open for long.
- PV38 RULING (owner, 2026-12-04): docs/privacy.md stops promising that published Games are kept
  indefinitely and stops pointing to a channel for requests about a published Game (AMENDS PV4; the
  Security tab stays, for security problems); a Game appears "as early as the day after it ends"
  (true for PV37's wait without naming it). It still says online Games are public and what a log
  entry shows. Why: the log is a technical display of the Relay's activity, not a record with
  removal terms, and the edge case does not need its own sentence. The in-Tool line
  (UiCopy.PRIVACY_FRIENDS) already said neither and is unchanged.

## Log codes (owner, 2026-12-04)
- PV39 RULING (owner, 2026-12-04; AMENDS N17, N21): log codes ship in 0.7.0. A finished v2 Game with
  at least one Move (PV5, PV6) shows a Log code, three words that find its entry in the Public Log,
  on the phone and on the public page (relay/public, its own PR). The words are the EFF short word
  list 1, verbatim, pinned by its SHA-256; the code is 3 words from the first 40 bits of the entry's
  `game` (docs/protocol.md "Log code", with the vectors). A presentation of `game`, not a wire
  field: no protocol version change. A label, not a secret (never called a key, password or secret),
  and never presented as a backup of the Game (PV38). Phone placement, decided in the PR (owner to
  confirm): the last line of the finished Game's Menu, grey and text only, after Pieces, as the
  Puzzle board's id lines (N18); and the same line in Games Review's Menu, since the Game leaves
  Play online 48 hours after it ends (V10), before its entry may appear. "Log code: ebay paper
  spout" fits one Menu line for nearly every code; the code's spaces are no-break spaces, so the
  rare code too wide breaks after "Log code:" and keeps its three words together. About and NOTICE
  credit the word list (EFF, CC BY 4.0).

## ChessFax (owner, 2026-12-05)
- PV40 RULING (owner, 2026-12-05; AMENDS W11): the service's name is ChessFax (one word), and its
  address is https://chessfax.com. Chess 0.7.0 ships it as `RelayConfig.URL`. The old address,
  https://chess-relay.yarosz.com, stays bound to the same Worker and served indefinitely: 0.6.x
  phones ship it, and old links name it. A Game's identity holds no host, so a Game started at one
  address continues at the other. "Relay" stays as the server's role (CONTEXT.md **Relay**, the
  ADRs, "the relay" in docs/privacy.md); "Chess Relay" as a product name goes. chessfax.com is a
  custom domain of the production Worker, bound through the Cloudflare API, with the same WAF
  rate-limiting rule as yarosz.com's (60 requests per 10 s per IP and data center, Block 10 s).
  The brief first kept the Worker script, Durable Object class, Analytics Engine dataset and branch
  names, because a renamed Worker script would start with empty Durable Objects; the owner then
  preferred to rename them ("I'd prefer to rename them if we can"), and a transfer migration moves
  the classes with their state. So: Workers `chess-relay` -> `chessfax` and `chess-relay-staging`
  -> `chessfax-staging`; Analytics Engine datasets `chess_relay` -> `chessfax` and
  `chess_relay_staging` -> `chessfax_staging`, started fresh (hours of history); classes
  CorrespondenceGame, Heartbeat, PublicLog and Matchmaker keep their names and move by a `v3`
  migration with `transferred_classes` from the old script. A new script's migrations list holds
  only `v3`: listing `v1` and `v2` again would create empty classes, and a transfer into an existing
  class is refused. Rate limiter `namespace_id`s stay (1001-1006, 2001-2006): bindings with the same
  id share counts across Workers, which carried the counts over. The `log-witness` branch and the
  repository keep their names. Staging was moved first, as a rehearsal, on 2026-12-05 (every
  namespace id, the Public Log and its Fingerprints unchanged); production moves by the runbook in
  relay/README.md "Renaming the Worker", never by a `relay-v*` tag.

## Outage wording (owner, 2026-12-05)
- PV41 RULING (owner, 2026-12-05; AMENDS W9, W10): during a ChessFax outage (a 5xx, Cloudflare's own
  429 for its daily limit, 1027, a timeout while the phone is online) nothing reads as the player's
  fault or as a loss. A Pending Entry (a Move, a draw offer, a resignation, a rematch answer, an
  invite cancel, a Ticket, a Seat) shows "Saved · sends when online" when the phone has no network,
  "Saved · sends when ChessFax answers" when the phone is online and ChessFax answered with something
  that isn't the protocol or didn't answer in time, and "Saved · will send" when the phone can't
  tell; Retry stays beside it, and sending is automatic either way. "Not sent" goes: no Pending
  Entry is left unsent without a retry (a Stopped Game shows its stop; a Seat refused for an update
  shows "Update Chess"); "Offer not sent", a draw offer the Game rolled back, stays. On a board the
  status is one title line (StripFitTest): "Saved · sends when ChessFax answers" doesn't fit, so the
  board shows "Saved · will send" for it, and the list, Find an opponent and the invite page show it
  whole. A request that needs an answer now (Find an opponent, Create code, Join game, an action on a
  Game) shows "No connection" with no network, "ChessFax can't be reached" when the phone is online,
  and "Couldn't reach ChessFax" when it can't tell (a request was tried; no cause named); a passed
  v2 Deadline the phone couldn't confirm shows the same words, never a loss. The phone tells the
  cases apart by whether a response arrived (`RelayClient.answered`: a 2xx JSON body or a 4xx in the
  error shape is an answer) and, with none, by light-sdk's `LightConnectivity` (Light's plugin
  blocks `getSystemService` and `Context`, but the SDK exposes the network state, and
  ACCESS_NETWORK_STATE is already merged into the APK by Light's SDK libraries: Chess declares no
  permission for it, and `ToolMetadataTest` still pins one, INTERNET). The network state only
  chooses words and is never sent. The public page's errors for a log it can't read add "Games in
  progress are safe; they continue when ChessFax is back." (not to "The log is not published yet.").
  Known limit (PR 63's review): `LightConnectivity`'s `isConnected` checks
  NET_CAPABILITY_INTERNET only, not that the network was validated, so on Wi-Fi without internet,
  or behind a captive portal that never answers, a request that times out reads as "ChessFax can't
  be reached" rather than "No connection". The words still promise nothing false (the Move is
  saved and sends), so it stays.

## Built to stand alone (owner, 2026-12-05)
- PV42 RULING (owner, 2026-12-05): ChessFax is built so that it could leave this repository, and the
  code shows it. Direction, not an ADR (owner's request): chessfax.com is the Commons, where any
  client that passes the vectors plays, the Tool being the first; `<name>.chessfax.com` may later
  host tenants, groups with their own Public Log, day chain and Matchmaker pool. No tenant or
  subdomain is ever named after Light (no permission). What changed:
  - `protocol/` holds what both sides read: the EFF word list (the single source; the phone's
    asset and the page's copy are checked byte-identical to it by `LogCodeTest`,
    `scripts/relay-page-test.mjs` and `scripts/boundary-check.sh`), the digest, Log Entry and Log
    code vectors as JSON, `limits.json` and `commons.json`. `docs/protocol.md` stays in `docs/`
    (about thirty files link to it there; `ProtocolTest` still reads its tables) and moves with
    `protocol/` if ChessFax moves.
  - `scripts/boundary-check.sh`: nothing under `relay/` (or the relay's scripts) reads `tool/`,
    nothing under `tool/` reads `relay/`. Two Tool tests read `relay/` before (`BoundaryTest` read
    `wrangler.jsonc` for the address, `ProtocolTest` read `src/protocol.ts` for two limits); both
    read `protocol/` now, and the Relay's tests hold `wrangler.jsonc` and `src/protocol.ts` to the
    same files. It runs in the `ci` and `relay` workflows and in `scripts/ci.sh`.
  - `community(url)` in relay/src/community.ts returns the Commons for every host. The PublicLog
    and Matchmaker Durable Object names come from it, and the Commons' are exactly `log` and
    `matchmaker`, the names stored data already lives under, so nothing moves (a test). The
    Heartbeat stays one for every community. A Game publishes to the Commons' log; a Game in a
    tenant would carry its community.
  - Reserved names: no tenant may be named play, www, api, staging, status, admin, mail, docs,
    help, blog, dev, test, app, cdn, assets, log, relay, light, or any name starting with
    "chessfax" (`RESERVED_NAMES`, with a test, and relay/README.md). A laptop web client's primary
    address would be chessfax.com/play, the API's origin (no CORS); play.chessfax.com may later
    redirect there.
  - docs/privacy.md (owner wording): "The relay may count totals, such as how many Games finished
    each day," becomes "The relay may count totals about how it is used, such as how many Games
    finished each day,"; nothing else in the sentence changes.

## A waiting Move on the board (owner, 2026-12-05)
- PV43 RULING (owner, 2026-12-05; AMENDS F11, PV41): on a Correspondence Game's board the user's
  Move that the Relay hasn't stored (chosen, "Sending", or a Pending Entry, "Saved · will send") is
  drawn as played: the Position after it, its capture in the Captured Pieces row, and the last
  Move's corner marks without the last-move shade (DESIGN.md "Marks"). Before it, a sent Move
  vanished from the board until the Relay stored it, which during an outage looked like a lost
  Move. The least-new mark was chosen over a dashed or lighter mark (new strokes or a new shade
  for `ShadesTest`) and over the selection's border (it would read as a piece picked up): the
  corners alone read as the last Move, not yet filled in, and every floor they need already holds
  (MARKER on the light and dark squares). A chosen Move takes the same mark, so every Move not yet
  stored looks one way; the strip's title tells them apart (its SAN with Send, "Sending", PV41's
  "Saved" words). Once stored, the shade comes in; a refusal (rolled back, `time_up`) returns the
  board to the Relay's Position, as before. The board takes no second Move while one waits (the
  Game is not the user's Move until the Relay stores it). A Stopped Game's board shows the
  Relay's Position, since it sends nothing. Undo is the chosen Move's only (F11); a Pending Entry
  has Retry, as before. Two smaller findings from PR 63's review: a rematch tapped while the
  phone's own `timeResult` (PV36) waits sends that entry first, and the refusal's words are that
  request's (PV41), so the copy is honest as it is (a test holds it); and no Relay route
  rate-limits an append (`rate_limited` comes from creating, redeeming and matching only; a WAF 429
  is Cloudflare's page, read as no answer and kept pending), so `flush`'s roll-back of a refusal
  the log doesn't explain has no retryable case to spare today.
  Confirmed (owner, 2026-12-05): the corner marks alone for a chosen Move that the Relay hasn't
  stored, after comparing screenshots of the same Move (1.d4 e5) in the build before PR 64 and the
  build after it. A unit test in `FriendOwnerTest` holds that a sent Move stays on the board
  in every state the owner publishes, from Send through "Sending", a failed send, "Saved · will
  send" and Retry to stored.

## "Update Chess" is lifted by an updated Tool (2026-12-05)
- PV44 (2026-12-05; AMENDS V6; from PR 67's review): a Correspondence Game stopped as "Update Chess
  to continue this game" (HaltReason NEEDS_UPDATE) kept its Pending Entry, but nothing ever cleared
  the stop, so after the user updated Chess the Game stayed Stopped and the entry never sent. Now
  the stop records the Tool's version that made it (`Halt.toolVersion`, `UiCopy.VERSION`, which
  `ToolMetadataTest` holds equal to `versionName` in `tool/lighttool.toml`). When `Correspondence`
  loads `correspondence.json`, it lifts every NEEDS_UPDATE stop whose version differs from its own;
  the next sync then sends the Pending Entry and reads the Game as for any other Game (V7 conflict
  recovery applies), and a Game this version still can't read stops again, recorded with this
  version. The same version opening again sends nothing and makes no request. Out of Sync, Gone and
  Seat lost stops are never lifted. A NEEDS_UPDATE stop saved before the field existed has no
  version, which counts as another version, so it is read again once. The Tool's version was chosen
  over the protocol majors it speaks: a release that learns a new entry kind or error code may keep
  the same majors. A rebuild with the same `versionName` does not lift the stop.

## The Public Log page: no hover text over the Games, one search box (2026-12-05)
- PV45 RULING (owner, 2026-12-05): on the ChessFax page, hover text covered too much of each Game
  and elsewhere repeated what was on screen (a review of every tooltip, at 1280 and 390 wide, with
  touch). Now:
  - Tooltips show for the mouse and the keyboard only, never after a tap. Game rows, calendar days,
    the strip's figures and the Games-per-day chart have none, and the figures are no longer Tab
    stops. The panel's chips keep theirs.
  - A Game row shows its Move count beside its days ("4 Moves · 2 days"). The time control and the
    Log code, labelled "Log code", show under the board.
  - "verified" (or "does not match", with its reason in words) in a day's heading goes to that
    day's Fingerprint chip. The day shown has its chip outlined, and a line under the row spells out
    its Fingerprint and the day before's in full. A chip opens its day.
  - In the search box one letter changes nothing yet ("N" may start Nf3 or a word).
  - One search box takes first Moves or a Log code. Text with a digit or castling is Moves; other
    text is a Log code. `?q=` and the older `?code=` both fill it. A search's heading is the number
    found ("1 Game"), not the typed text again.
  - The privacy note on the search boxes is gone; the panel says the search runs in the browser.
  - The strip's figure reads "70 days"; "Days sealed" stays the calendar's label (owner's).
  - The Games-per-day chart at the top right stays (owner: "I like it"), with no hover text.
  - Big numbers have a thousands separator; the calendar and the Fingerprints row fade at an edge
    with more beyond it; a tap shows no highlight flash.
  - The samples: a Game that ends on its last Move ends that day (it read one day later).

## The Public Log page: Games listed while a Log code is typed; search at scale (2026-12-05)
- PV46 RULING (owner, 2026-12-05): a Log code found nothing until all three words were typed, so
  after "tint" the page looked empty and gave no reason to type the rest. The owner: every start
  must work ("t", "ti", "tin", ...), and a start that a first Move also has ("e", "n") shows both kinds
  of match. Now:
  - A Log code search lists the Games whose code starts with what is typed, from the first letter
    on, and narrows as more is typed. A word ends at a separator; "yo" stays open for "yo-yo". A start
    that no listed word has turns the box red and names it ("not in the word list: zzz").
  - One word with no digit that can start a first Move (a file or a piece letter, then perhaps "x"
    and a file: "e", "n", "exd") lists two groups, labelled with their counts: "First Move" (any
    case: "n" finds Nf3 and Nc3), then "Log code". Each group shows at most 50 rows, so a common
    first Move cannot hide the codes, and a Game in both groups counts once in the heading. Text
    that is only separators ("-") searches nothing. This replaces PV45's one-letter wait.
  - The search box turns off autocorrect and auto-capitalisation, which on a phone changed list
    words ("ritzy") into other words.
  - Search by Moves replays only the typed number of Moves instead of every whole Game, and keeps
    openings of up to 8 plies (4 Moves) by their UCI; a longer typed opening is replayed for each
    Game, which past about 100,000 Games makes such a search take seconds (see Open below). A Game
    whose replay stops before the typed Moves no longer matches them; the browser gets a turn about every 50 ms instead of after every 1,000 entries.
  - `?sample=huge&times=N` (N up to 40) builds the stress sample with N times as many Games.
- Measured (headless Chrome on a Mac, `?sample=huge&times=N`):

  | Games | First search (reads the log) | Each later search | First-Move search, before | Memory |
  |---|---|---|---|---|
  | 25,350 | 0.4 s | 0.14 s | 5.8 s | 148 MB before |
  | 101,400 | 0.9 s | 0.07-0.11 s | 22.6 s | 220 MB (548 MB before) |
  | 1,014,000 | 9 s | 0.65-0.83 s | (not run) | 1.6 GB |

- Open: past about 100,000 Games the page should not read the whole log. The plan when the log
  nears that size: the Relay publishes, per sealed day, small search files derived from the day
  (Log code number and entry hash, grouped by the code's first word; first Moves with their counts),
  which anyone can rebuild from the log to check them. The page then reads one group's file and the
  days it names, never every day.

## Merkle day records and a restarted Public Log (owner, 2026-12-06)
- PV47 RULING (owner, 2026-12-06), ADR 0007: a day record listed every Entry Hash of its day, so
  showing that one Game is in a day needed the whole day (about 2 MB at 30,000 Games a day), and
  search read the whole log (PV46's Open). The owner approved ADR 0007: "we could essentially
  'start' the relay after we establish the merkle root... we dont ever need to show the old one".
  Resolves PV46's Open together with `/v2/find` (ADR 0007 section 3, the next PR). Now:
  - A day record is `{"day","prev","count","root"}`. `root` is the RFC 6962 Merkle Tree Hash
    (SHA-256) of the day's Entry Hashes in ascending order; `count` includes redacted entries. The
    Fingerprint is still `sha256hex` of the canonical record, and `prev` still chains the days.
  - An inclusion proof (RFC 6962's audit path, about log2(count) hashes) shows one entry is in a
    day without the rest of it. `GET /v2/log/{day}/{h}` serves one entry with its position, proof
    and the day's record and Fingerprint. `GET /v2/log` gives each day's `prev` and `root`, so the
    chain is checked with no entries.
  - RFC 6962 is used unchanged, so its published test vectors check the code, and its split rule
    duplicates no leaf.
  - The log restarts: the Commons' `PublicLog` is the Durable Object `log-2`, whose first day is
    the deploy's UTC day. The first log (Durable Object `log`, 2026-12-04 and 2026-12-05, no
    entries) is never served or sealed again; its witness files stay on `log-witness`. This was
    possible only because no Game had entered the log; once one has, a format change starts at a
    cutover day instead (ADR 0005: the log is permanent).
  - The page, the Worker and `scripts/verify-log.mjs` share one Merkle implementation,
    `relay/public/merkle.js`. The witness workflow still writes one Fingerprint per day.

## The 3-day wait in the privacy statement (owner, 2026-12-06)
- PV48 RULING (owner, 2026-12-06; AMENDS PV38): docs/privacy.md names PV37's wait. Its sentence
  "Because a Game appears after it ends, the log shows roughly when it was played." becomes "A Game
  appears in the log the day after it ends, or up to 3 days later if a player ran out of time, so the
  log shows roughly when it was played." Ships in 0.7.0. Why: the statement and the page said "the
  day after it ends", and a Game lost on time with no `timeResult` appears up to 3 days later; the
  owner accepted naming it ("That's fine honestly").

## About names ChessFax (owner, 2026-12-06)
- PV49 RULING (owner, 2026-12-06; AMENDS PV1): the privacy line (`UiCopy.PRIVACY_FRIENDS`, on About
  and in Play online's Menu) says where Games are published: "Chess will publish each finished game's
  moves and result on ChessFax (chessfax.com), without names or the time of day." The rest of PV1's
  wording is unchanged. Ships in 0.7.0. Why: since the service was named (PV40) only
  docs/privacy.md said where the log is; the phone said Games are published but not where.

## Notifications (owner, 2026-12-03 and 2026-12-06; coordinator, 2026-12-06)
- PV52 RULING (owner's rulings of 2026-12-03 in LEDGER.md's NEXT MILESTONE, and 2026-12-06 for Match
  found, the Notifications page after the notice and the notice on one page; AMENDS F1, C2, W7): Chess 0.7.0 synced online Games in the background but never said so, so
  a player learned of the opponent's Move only by opening Chess, and with strangers at 1 to 7 days per
  Move Games would be lost to forgetfulness. Since light-sdk v0.2.1 a Tool can post a notification,
  and LightOS 600+ shows it (the Tool gets an asterisk in the toolbox), so F1's "a Tool cannot alert
  the user" no longer holds. Now:
  - One notification for Chess, through light-sdk `notifications.post` and `cancel` (one per Tool),
    posted only by the background sync (the LightWork jobs), never by a screen. Never `schedule`:
    the `alerts` capability's alerts wake the screen and bring the Tool forward. Chess declares
    POST_NOTIFICATIONS in `tool/lighttool.toml` (allowlisted in light-sdk's `LightToolMetadata`, and
    declarable without a capability); `ToolMetadataTest` and `scripts/release-check.sh apk` pin it,
    and the test also pins `capabilities = []`.
  - Copy (owner): one Game "Your move" over "ABCD played Nf3"; several Games "Your move" over
    "N games". The coordinator's copy for the other events of one Game: "Draw offered" over "ABCD
    offered a draw"; "Rematch offered" over "ABCD offered a rematch"; "Your move" (or "Game started"
    when the opponent moves first) over "ABCD joined"; "Match found" over "ABCD · You play Black";
    "Game over" over "ABCD · You won by resignation" (the strip's Result copy); "Your move" over
    "ABCD · 4h left" for a Deadline Reminder. Each Game shows only its newest news.
  - Events (owner): the opponent's Move, a draw offer, a rematch offer, a code joined, and a Game the
    user didn't end (the opponent resigned or mated, or time ran out). Match found (owner,
    2026-12-06): a Ticket the Matchmaker paired while Find an opponent was closed. The phone learns of
    a pairing only by reading its Ticket (`GET /v2/match/{secret}`, PV28), which `syncAll` already
    did for an open Ticket; a Game that appears holding the Ticket's secret is Match found. Nothing
    changed in the Relay or in the request flow. Nothing the user did themselves is news (their own
    Move, resignation, claim or typed code), nor anything about a Stopped Game.
  - Seen: the Play online list or a Game's board on screen, the Tool in front, clears every Game's
    news and cancels the notification; news that arrives while one is on screen is seen there. The
    news, the reminders given and the switches are kept in `notifications.json` in `no_backup`
    beside the Games (a restored backup must not replay old news); it holds no secret. (PV62
    amends this: that clears the notification's news; each row's Unseen News waits for its board.)
  - Deadline Reminders (approved as recommended by the owner; times decided by the coordinator,
    owner to confirm): on the user's Move, when a quarter of the time is left and 4 hours before the
    Deadline, once each per Move; the quarter is left out when it falls within 8 hours of the
    Deadline (1 day per Move: only the 4-hour one). After a gap with no sync only the latest step is
    given. Why 4 hours: LightWork runs late in Doze, so the last reminder needs a margin, and it is
    still "the last few hours".
  - Adaptive cadence (owner): the periodic job runs every 15 minutes, 30, 1 hour or 3 by how long
    ago the opponent last added to the log (under 1 hour, 6 hours, 24 hours, more), the fastest any
    Game asks for; a waiting Ticket asks for 15 minutes. `enqueuePeriodic` changes the interval in
    place (WorkManager's UPDATE policy). AMENDS W7 and C2 ("every 1 h, only while some Game waits on
    the opponent"): with Deadline Reminders on, a Game on the user's Move also keeps the job, at the
    interval for the time until its next reminder (54 hours away runs every 3 hours, under 1 hour
    every 15 minutes). That run sends nothing unless something is to send or read (W1 holds).
  - Switches (owner: Chess's own, LightOS has none per Tool): one per group, on a Notifications page
    at the end of Play online. Moves (the opponent's Move, a code joined, Match found), Offers
    (draw, rematch), Game over, Reminders. The open question was which start off; the coordinator
    chose all on but Game over (owner to confirm). Why, from "attention is a precious commodity":
    notify when the user has something to do, or something to lose. Moves and Offers ask for an
    answer; a Deadline Reminder guards against the very loss this milestone exists to prevent, and
    gives at most two a Move. A Game over asks nothing (the Result waits in the list), so it is opt-in.
  - Asking for notifications (owner, 2026-12-06; replaces asking on the first Create code, Join game
    or Find an opponent): right after Play online's notice (PV1) is OK'd, a one-time Notifications
    page shows the four switches at their defaults under "Chess can tell you when it's your move or
    you get an offer, and before your time runs out." (the coordinator's line, owner to confirm), and
    Continue alone in the bar. Continue saves the switches, marks the page shown (`setupShown` in
    `notifications.json`), and asks for POST_NOTIFICATIONS if some switch is on and it isn't granted;
    with all off it never asks. LightOS shows its own question over Chess. Back leaves the page
    unsaved, to show again next time. A 0.7.0 user who accepted the notice has no
    `notifications.json`, so sees the page once on next opening Play online. The old path is removed,
    with no fallback: Create code, Join game and Find an opponent are reached only from the Play
    online list, which shows only after Continue. Chess never asks again by itself; the Notifications
    row at the end of Play online keeps the same switches and "Allow notifications" while it isn't
    granted, which asks again. Without it nothing is posted, and the news waits until it is granted.
  - The notice fits one page (owner, 2026-12-06): on the LP3 (1080 x 1240 px, 480 dpi; the app area
    is 360 x 389 dp) it scrolled: 11 lines of `Copy` (19.45 sp, lines 29.2 dp) took 337 dp of the
    296 dp between the top bar and the bottom bar. Layout only, the wording being PV1 and PV49's:
    `Copy` at its size and the page's 24 dp margins, with lines 1.25 em apart (24.3 dp, LightOS's own
    spacing for `Paragraph`), 283 dp; OK stays in the bottom bar. The Notifications page uses the
    same spacing, so its line and four switches show above Continue (281 dp). `OnlinePagesFitTest`
    measures both with `StripFitTest`'s Akkurat proxy. The other option, LightOS `Paragraph` (15.9
    sp), would leave 100 dp spare but set the notice smaller than every other page's text.

## Unseen News on the Play online rows (owner, 2026-12-08)
- PV62 RULING (owner, 2026-12-08, option A; REPLACES LD1's and W6's meaning of Home's asterisk,
  AMENDS PV52's "Seen"): every asterisk means one thing, from LightOS down: news the user hasn't
  seen (CONTEXT.md "Unseen News"). Before, Home's "Play online*" meant "a Game waits on your Move"
  while LightOS's asterisks meant a notification, so the two disagreed, and nothing on Play online
  said which Game had the news.
  - A Play online row has an asterisk after its code while its Game has Unseen News: "4576* · Your
    move · 3d". News is what the notification tells of (PV52): the opponent's Move, a draw or rematch
    offer, a code joined, Match found, a Game the user didn't end, a Deadline Reminder. Only that
    Game's board on screen clears it, however it was opened (a row, a code just joined, a rematch).
    News that arrives while a Game's board is on screen is seen there; on the list it marks the row.
  - Home's "Play online*" shows while any row of Play online has Unseen News, and goes once every
    one is seen. "Your move" on the rows and the Deadline Reminders say whose Move it is.
  - Opening the Play online list still cancels the notification (LightOS's clock and toolbox
    asterisks) and clears the notification's news, as PV52 had it, so the notification's text rules
    are unchanged: it tells of news since it was last seen. The list no longer clears the rows'
    asterisks.
  - Spoken labels read the asterisk as "new", and Time Left in words: "4576, new · Your move · 3
    days", "Play online, new".
  - Proposed by the implementer, confirmed by the owner (2026-12-08): Unseen News counts every
    Notification Group, switched on or off, Game over included. The switches choose what LightOS
    is told; an asterisk inside Chess interrupts no one, and a Game the opponent resigned is still
    news on its row. It is Chess's own record (`notifications.json`, `unseenGames`), so it works with the permission denied.
    A Stopped Game has none (as PV52), and a Game that left the list (forgotten, or over and past
    the rematch window) keeps none Home could show. With Reminders off, the background sync keeps
    its cadence without the reminder times, so a Deadline Reminder's asterisk comes with the next
    sync rather than at the reminder's time (no extra wake for an asterisk nobody is told of).
    Upgrading from 0.7.2, the Games the notification already tells of start with Unseen News, so
    the rows agree with LightOS's asterisk.
  - Code: `NotificationData.unseenGames`, `NotificationCenter.record` and `attend(key, on, gameId)`,
    `FriendRows.of(unseen)` and `anyUnseen`, `UiCopy.friendRow`, `friendRowDescription`,
    `playOnline(unseen)`. Tests: `NotificationsTest` (the rows, Home, the list, a board, a code, a reminder, a 0.7.2 file,
    notifications off), `FriendPagesTest`, `HomeTest`.

## What's new after an update (owner, 2026-12-08)
- PV63 RULING (owner, 2026-12-08; the row moved into Settings, PV75): after an update, Home shows a last row, "What's new*", after
  About. Its asterisk keeps PV62's one meaning, news the user hasn't seen. Before, an update said
  nothing inside Chess: the release notes lived only on Light's dashboard.
  - Opening the row shows this release's two or three short lines on one page, in Play online's
    notice spacing (`NoticeLine`, `OnlinePagesFitTest`), with no scrolling; back returns to Home. It
    is a page like About: it writes no mode to `mode.txt`.
  - Once opened, the row is gone until the next update. Never opened, it stays until the next update
    replaces its lines. It never shows an older release's lines: `UiCopy.WHATS_NEW_VERSION` names the
    release the lines are for, and the row shows only while it equals `UiCopy.VERSION` and that
    version's page hasn't been opened (`WhatsNewOwner.shows`).
  - The seen record is `whats_new.txt` in filesDir, the last version whose page was opened, saved
    through `SaveFile` (synced temp file, then rename, with a `.bak`). Not Android preferences: Chess
    keeps none.
  - A fresh install shows no row; an upgrade from a version that stored nothing (0.7.2 and older)
    does. With no record, the first read decides once: any file an earlier version left (in filesDir
    `puzzles.json`, `games.json`, `mode.txt`; in `no_backup` `correspondence.json`,
    `notifications.json`; each SaveFile's `.bak` too) means an upgrade, so nothing is seen and nothing
    is written; none means a fresh install, which has seen this version. The union, because no one
    file is promised: `mode.txt` is written only once the mode changes, the online files only with
    Play online; `puzzles.json` is saved as soon as PuzzleOwner loads, so it is nearly always there,
    but it is one file. Files, not directories: `no_backup` is made eagerly. The list is fixed
    history, written out by name in `WhatsNewOwner`, not the stores' constants: a file a later
    version adds must not count.
  - The order is structural: `PuzzleOwner.of`, `GameOwner.of`, `ModeOwner.of` and `FriendOwner.of`
    (the only maker of the online stores, the background sync included) each ask for
    `WhatsNewOwner.of` before making their store, so the first read precedes every file this install
    writes, whichever owner a screen or job asks for first. Else `puzzles.json`, which PuzzleOwner
    saves as soon as it loads, would turn every fresh install into an upgrade.
  - A fresh install whose record fails to save (a full disk) reads as an upgrade on its next launch,
    since its own `puzzles.json` is there by then, and shows the row once. Accepted: rare, and harmless.
  - Android Auto Backup restores filesDir (not `no_backup`). A new phone restored from a backup made
    by 0.7.2 or older carries that version's files and no record, so it shows the row: its data is an
    earlier version's. A restored record carries over as it was. Both are intended.
  - The lines are the release notes users see on Light's dashboard (RELEASING.md). `WhatsNewTest`
    fails when `docs/release-notes/<WHATS_NEW_VERSION>.md` is missing, when its non-blank lines
    differ from `UiCopy.WHATS_NEW` or are not two or three, when they pass the dashboard's 255
    characters, or when `VERSION` is later than `WHATS_NEW_VERSION` (a release with no lines),
    compared by number. A `VERSION` before `WHATS_NEW_VERSION` is a release PR's draft and passes. A
    release PR bumps `VERSION` and writes both together.
  - Spoken label: "What's new in this update"; the page's title is "What's new".
  - Nothing goes in About. GitHub Releases keep the history.
  - Code: `WhatsNewOwner`, `HomeRows.of(unseen, whatsNew)`, `HomeEntry.WHATS_NEW`,
    `Place.WHATS_NEW`, `MenuPage.WHATS_NEW`, `UiCopy.WHATS_NEW`. Tests: `WhatsNewTest`, `HomeTest`,
    `OnlinePagesFitTest`, `ActionBarFitTest`.
- PV69 RULING (owner, 2026-12-08; AMENDS PV63): What's new collects. Before, only the current
  release's lines showed (`WHATS_NEW_VERSION` had to equal `VERSION`), so a user who skipped an update
  never saw its lines. The owner: "What's new shows what's new in both on the first app opening",
  for 0.7.5, which is not submitted to Light, and 0.7.6, which ships instead.
  - The page shows every release's lines newer than the last version opened (`whats_new.txt`, as in
    PV63) and not newer than `VERSION`, newest release first, each release's lines together under a
    lightened "Chess 0.7.6" label (coordinator default). The row shows while any are unseen.
  - The page scrolls when the releases pass one screen, with the wheel (F3): PV63's no-scroll rule is
    amended. One release's lines still fit one screen (`OnlinePagesFitTest`).
  - A first install keeps PV63's rule: no row, the current release counts as seen, so only later
    releases ever show (coordinator default).
  - An upgrade with no record (from 0.7.2 or older, or a 0.7.3 or 0.7.4 that never opened its page)
    has opened no page, so it shows every release in the table (coordinator default). The table
    starts at 0.7.3, the first release with What's new.
  - The lines live in one table, `UiCopy.WHATS_NEW`, a `ReleaseNotes` per release, newest first.
    `WhatsNewTest` holds each to `docs/release-notes/<version>.md` and fails when `VERSION` is later
    than the table's newest release. A release that never ships leaves the table, and the next
    release's notes carry its changes (0.7.5 into 0.7.6, coordinator default). Versions compare by
    number (`ReleaseVersions`), so a record naming a release outside the table still counts.
  - Opened, the row goes at once and the record becomes `VERSION`; the page keeps the releases it
    showed for the rest of the process (a new process starts at Home). A record that is not a
    version ("0.7.", a torn write) reads as no record, never a crash.
  - Copy (owner): a bug fix's line starts "Fixed a bug where ...". A privacy win goes in What's new
    even when the in-app privacy notice doesn't change. RELEASING.md carries both.
  - Code: `ReleaseNotes`, `ReleaseVersions` (`parse` guards the record), `WhatsNewOwner.unseen`,
    `UiCopy.whatsNewRelease`, `MenuPage.WHATS_NEW` (now scrolls). Tests: `WhatsNewTest` (a skipped
    release, never opened, a first install, an upgrade from 0.7.4 with or without a record),
    `OnlinePagesFitTest`.

## Staging behind Cloudflare Access (owner, 2026-12-08)
- PV83 RULING (renumbered from PV64, which main gave the User-Agent) (owner, 2026-12-08; AMENDS PV58): staging.chessfax.com is visible only to the owner.
  The owner: "can we make staging visible only to me over a vpn like tailscale and or cloudflare
  while still keeping full functionality?" Cloudflare Access, not Tailscale: the LP3 cannot join a
  tailnet, and a Worker is not a host Tailscale can front. People sign in; machines send an Access
  service token as two headers, `CF-Access-Client-Id` and `CF-Access-Client-Secret`. Production
  (chessfax.com, chess-relay.yarosz.com) is not behind Access and never receives them.
  - Debug and benchmark builds carry the token only when the machine that builds them supplies it:
    the Gradle properties `relay.accessId` and `relay.accessSecret` (`-P` or
    `~/.gradle/gradle.properties`), else the environment's `CF_ACCESS_CLIENT_ID` and
    `CF_ACCESS_CLIENT_SECRET`. Both or neither: Gradle refuses one alone. They become
    `BuildConfig.RELAY_ACCESS_ID` and `RELAY_ACCESS_SECRET`. Release keeps defaultConfig's empty
    strings, whatever properties exist, and Light's builder, which builds from committed files, never
    sees a value. `BoundaryTest` holds the build script to it: only `stagingAccess()` reads the token,
    only debug and benchmark call it, release names none of it, and no committed
    `gradle.properties` names it.
  - In the app the token is a value, `RelayConfig.access: StagingAccess?`, null without one.
    `OkHttpTransport.defaultClient` adds its interceptor, which stamps both headers on a request
    whose host is `staging.chessfax.com` and strips them from any other. It is an application
    interceptor, because OkHttp skips network interceptors on a WebSocket's upgrade, and a client
    with a token follows no redirect, because OkHttp copies headers into a redirected request on any
    host. Access answers a refused token with a redirect to its login page, so a test build with a
    wrong token sees a 302 rather than a login page. A release has no token, so its client is
    unchanged. `StagingAccessTest` checks the headers over a real OkHttp client, for HTTP and the
    live socket's upgrade.
  - The scripts that talk to staging (`play-games.mjs`, `relay-smoke.mjs`) live in chessfax/relay
    since it left this repository, and get the same headers there.
  - The token never enters the repo, a commit, a PR, CI logs or a release APK (coordinator, 2026-12-09).
    It is read at build time from the local environment only, for debug and benchmark only; agents
    run builds under `op run --env-file` with 1Password references and never print the values.
    `scripts/release-check.sh apk` proves a release carries none: it fails on a
    `BuildConfig.RELAY_ACCESS_ID` or `RELAY_ACCESS_SECRET` with a value (dexdump), on a dex string
    shaped like an Access client id (`<32 hex>.access`), and on the header names, which R8 drops from a
    release with empty fields; under the token's environment it also fails if either value is in any
    file of the APK. Checked failing on a debug APK and a deliberately tokened release made locally,
    and passing on a release built with the token in its environment.

## The Public Log page: who makes this, in the panel (2026-12-06)
- PV50 RULING (owner, 2026-12-06): the footer's two lines (ChessFax is independent of Light; the
  coffee link) ran together with the page above them. They move to the end of "What is this?",
  under "Who makes this", and the second line names the Tool "LightChess" with a link to its
  repository: "LightChess is free. If you enjoy it, you can buy me a coffee." The footer stays empty
  and hidden, and shows only on staging and local hosts, where it holds the sample switch. The owner
  chose "LightChess" after being told the name puts Light's name in the product's name beside the
  notice that Light does not make or endorse it; the notice's wording is unchanged.

## Test Games go to staging, at staging.chessfax.com (owner, 2026-12-06)
- PV58 RULING (owner, 2026-12-06; AMENDS W11, Y3): every test Game goes to the staging Relay. The
  owner: "can we make that the default for all testing? game logs go to staging with the exception
  of our famous games easter egg?" Production's Public Log on chessfax.com is permanent (ADR 0005),
  so it gets only real players' Games and the famous Games the owner plays on purpose, on Light-signed
  release builds.
  - Staging's address is `https://staging.chessfax.com`, a custom domain bound in the Cloudflare
    dashboard to the `chessfax-staging` Worker, like chessfax.com (wrangler.jsonc keeps no routes).
    The owner chose it over committing the workers.dev address, which carries the account name, and
    over a setting kept on each machine. "staging" is a reserved name (PV42), so no tenant can take it.
  - Only release, the build Light makes, talks to `RelayConfig.URL` (`https://chessfax.com`): its
    `BuildConfig.RELAY_URL` stays defaultConfig's `""`. Debug builds default to staging, and their
    `-Prelay.url` may name a local Worker; Gradle refuses any other URL, production included
    (chessfax.com, any `<name>.chessfax.com` but staging, chess-relay.yarosz.com). Benchmark builds
    use staging.
    One rule, the narrow one (review of PR 82): a test build's Relay is staging or a local Worker
    (`http://` to 127.0.0.1, localhost or 10.0.2.2, with an optional port), nothing else. It lives
    once, as `testRelayPattern` and `isTestRelay` in `tool/build.gradle.kts`, which travels with
    `tool/` into Light's builder (a root `buildSrc` would not); `isTestRelay` also requires a host
    that `java.net.URI` parses, so `https:///chessfax.com` is refused. The tests read that line and
    run it (`TestRelay` in tool/src/test): `BoundaryTest` runs the script's own pattern over
    production, look-alike and three-slash URLs, finds the script's `isTestRelay` word for word, and
    checks that a debug build resolves to a URL the rule allows and that the build script gives release
    no `RELAY_URL` of its own (the debug check is skipped under `testReleaseUnitTest`).
    `RelayEndToEndTest` (`-Drelay.e2e`) and `SecondPhoneTest` (`-Drelay.phone`), which play real
    Games, refuse any URL the rule refuses. `ToolMetadataTest` and
    `scripts/release-check.sh relay` (W8) still read the committed `RelayConfig.URL`, unchanged.
  - `relay/scripts/play-games.mjs` and `scripts/relay-smoke.mjs` default to staging, and still refuse
    production (relay-smoke without `--full` creates and cancels one v1 Game, which never enters the
    log, so it stays allowed there). `--full` now accepts staging.chessfax.com. The relay workflow's
    post-deploy check uses staging.chessfax.com instead of the workers.dev address it read from
    wrangler's output.
  - Not changed: the Relay itself. The page's sample switch still shows only on hostnames starting
    `chessfax-staging.` and on localhost, so not on staging.chessfax.com.

## Find an opponent: a Switch to another Time Control (owner, 2026-12-06; coordinator, 2026-12-07; owner, 2026-12-08)
- PV61 RULING (owner's feature request 2026-12-06, LEDGER "Owner's list, after 0.7.0" item 4; design
  settled by the coordinator 2026-12-07 as protocol 2.1, chessfax/relay ADR 0008 "Cross-match in Find
  an opponent"; offer order by the owner, 2026-12-08; SUPERSEDES PV51 of draft PR 74, which never
  merged, keeping its owner-confirmed copy).
  Find an opponent split a sparse pool three ways (1, 3 or 7 days per Move), so two people waiting at
  different days never met. Now the phone's side of protocol 2.1 ("Switching Time Control (v2.1)"):
  - Only the arriving player is asked. A waiting answer of `POST` or `GET /v2/match` may carry
    `waitingTimeControls`, the other Time Controls at which a Ticket opened before this one waits. The
    phone keeps the days it lists (`OpenTicket.waitingDays`, replaced on every read) and proposes one
    Switch under the waiting Ticket. The Ticket that waited first never hears of a later one, so a
    released 0.7.x phone that waits is paired as by a new Ticket at its own days.
  - One proposal at a time, in the Relay's order (owner, 2026-12-08: "prioritize waited longest
    followed by nearest if two are waiting a similar amount of time"). The Relay, which alone knows
    when each Ticket was opened, sends `waitingTimeControls` in offer order: the longest wait first;
    Time Controls whose oldest Tickets were opened within an hour of their group's first are a similar
    wait, the nearest days to the Ticket's own first, then the shorter (protocol.md "Offer order",
    ADR 0008 section 5). The phone proposes the first listed (`OpenTicket.switchDays`) and keeps no
    order of its own: this replaces the draft's nearest-first choice, and settles the open question of
    light-chess#74 (PV51's "the oldest waiting Ticket first" against a list that carried no age).
    Saying no to one is "not now" and sends nothing (owner, 2026-12-08, below): the first listed stays
    the one proposed while the Relay lists it.
  - Accepting sends `POST /v2/match/switch` with the Ticket's secret as bearer and `{"v": "2.1",
    "timeControl": ...}`. The Switch is saved before it is sent (W9) and sent again until answered
    (`OpenTicket.switchingTo`), shown as "Saved · will send" meanwhile. `v` is "2.1" only on this
    request, the one 2.1 adds; Tickets and Games stay on "2.0" (the Relay stores no `v` from a Switch,
    and pins the Game to the older Ticket's `v`).
  - The answers: `matched` becomes the Game, at the switched days, and Find an opponent opens its
    board as for any pairing. `409 no_ticket_waiting` shows "No one is waiting there now" and the
    Ticket keeps waiting at its own days with the same expiry; that day leaves `waitingDays` until a
    read lists it again. `ticket_matched` (paired at its own days first, or by this Switch whose answer
    was lost) is read with `GET` and becomes the Game. A cancel while a Switch waits to send still
    takes the Game the Switch may have made.
  - `matched` accepts exactly the Ticket's own Time Control and the one the phone is switching to;
    any other is still refused as "Update Chess to continue this game" (Correspondence.matched).
  - Copy (PV51, owner-confirmed): under the waiting lines, "No one else is waiting at 1 day per move.
    Someone is waiting at 3 days." with two rows, "Play at 3 days per move" and "Keep waiting at 1
    day". The late answer reads "No one is waiting there now" rather than the ledger's "That player was
    just matched": the Ticket there may also have been cancelled or expired. The message and the rows were
    replaced by the bar's choices (owner, 2026-12-08, below).
  - RULING (owner, 2026-12-08): the offer screen was hard to read, its message and both choices plain
    white text. By DESIGN.md's rule (actions in the bottom bar in capitals, status and notes as
    lightened lines, plain rows only for lists to pick from) the message is two lightened lines, "No
    one else is waiting at 3 days." and "Someone is waiting at 1 day.", and nothing in the page is
    tapped: while a Switch is offered the bar holds its two choices in place of CANCEL. The declining
    one sends nothing, as before, and brings CANCEL back. "No one is waiting there now" stays a
    lightened line and the pending "Switching to 1 day per move" stays as it was. The owner approved
    PLAY 1 DAY and KEEP WAITING (a mock set in Arial), and asked `ActionBarFitTest` to hold both at
    every speed: by its Akkurat stand-in PLAY 1 DAY is 156 dp, PLAY 3 DAYS and PLAY 7 DAYS 174, KEEP
    WAITING 195, against 153 for half the bar, so on the LP3 they would be cut short. The bar reads
    ACCEPT and DECLINE (the draw and rematch offers' words, N9), 107 and 117 dp, spoken with the days,
    "Play at 1 day per move" and "Keep waiting at 3 days per move" (implementer, 2026-12-08; the owner
    to confirm or choose other words that fit). The owner did not: replaced by the question below.
  - RULING (owner, 2026-12-08): question screen chosen over ACCEPT/DECLINE and PLAY/KEEP WAITING,
    which did not fit. With ACCEPT and DECLINE you couldn't tell what you accept or decline; of ten
    mocks the owner chose a yes/no question. While the page asks, it shows only "Play someone waiting
    at 1 day per move?" in LightOS `Heading` (the size of Home's rows, white, centred) with "You are
    waiting at 3 days." lightened under it, set a third of the way down the body as in the mock, and
    YES and NO in the bar, spoken "Yes, play at 1 day per move" and "No, keep waiting at 3 days per
    move". No Expires line and no CANCEL on the question. YES sends the Switch as before.
    `ActionBarFitTest` holds YES and NO, and `OnlinePagesFitTest` the question (two `Heading` lines at
    most) and its note for every pair of 1, 3 and 7 days; the longest, at 7 days, was checked by
    screenshot on the Chess emulator.
  - RULING (owner addendum, 2026-12-08): NO and Back are the same, "not now". Neither declines for
    good, so a declined speed no longer exists: `OpenTicket.declinedDays` and `declineSwitch` are gone,
    `switchDays` is the head of the Relay's list, and a Ticket saved by round 2 with `declinedDays`
    still loads (the field is ignored, so that speed is offered again). The offer counts as seen. After
    NO or Back the waiting page shows a plain white row, "Someone is waiting at 1 day ›" (spoken
    "Someone is waiting at 1 day per move, open"), after the status lines and before any refusal, for
    the head offer while the Relay lists it and no Switch waits to send; tapping it asks the question
    again, and it goes when the offer does. A plain row, because DESIGN.md keeps plain white rows for
    things you pick, and this one is picked. The page asks straight away on opening with an unseen
    offer; reopened with a seen one, it shows the row. CANCEL (owner, 2026-12-08: consistency; the row
    opens the question, CANCEL withdraws the Ticket) stays in the waiting page's bar with the row
    above it.
    Coordinator's choices, implemented: the question is page-local, never saved. One function,
    `FriendViewModel.question`, decides it: the open Ticket's head offer, while the user opened its
    question (the page displayed it unseen, or the row was tapped) or while it is unseen and they
    haven't said "not now" to it here. So the first frame with an unseen offer is already the
    question, and NO wins even before the page has saved the offer as seen. An answer about another
    Ticket or other days counts for nothing; one left open on an offer that went is forgotten, so the
    offer never comes back as the question unasked, and a tap on a gone offer's row does nothing.
    `WaitingPage.of` builds the question or the waiting page from that decision. YES plays at the days
    its `Question` shows, and the question stays until the Switch is answered (a pairing opens the
    board; a refusal brings the waiting page back with its line). Back is the top arrow only: its
    onClick says "not now" on the question and otherwise leaves. The page never overrides
    `onBackPressed`, because light-sdk's `LightScreen.goBack` asks it first on every exit, the page's
    own exit on a pairing included (round 3 interrogate: a pairing while the question showed was
    swallowed). Android's system back key reaches light-sdk `LightActivity` without asking the page,
    and Light's build blocks `BackHandler`, so that key leaves the page from the question; the offer
    is still seen and not declined, and the row shows next time.
    Implementer's choice: after a lost race ("No one is waiting there now") with another offer queued,
    the next offer is new at the head and is asked at once; the refusal line shows only on the waiting
    page, where it reads under the Ticket as before. The question explains itself.
    Code: `WaitingPage`, `FriendViewModel.question`, `ActionBarFitTest`, `OnlinePagesFitTest`,
    `SwitchTest`, `NotificationsTest`.
  - RULING (owner, 2026-12-08): news for an offer the user hasn't seen, since someone else may take it
    first. A read (the page's, or the background job's every 15 minutes while a Ticket waits) whose
    Switch to propose (the first the Relay lists) this Ticket hasn't
    shown on Find an opponent is Unseen News (CONTEXT.md), through PV62's own record:
    `OpenTicket.newOffer`, under the key `NotificationData.TICKET` in `unseen` and `unseenGames`. It notifies in the Offers group,
    "Someone is waiting" over "at 1 day per move", and marks "Find an opponent* · Waiting" and Home's
    "Play online*" in every group, Offers off included. Showing the offer on the page clears it; so
    does the Relay no longer listing it (the other player was paired or left), after
    which the notification is cancelled if nothing else is unseen. Opening the Play online list cancels
    LightOS's notification and keeps the row's asterisk, as for a Game. With a Game's news, several
    read "Your move" over "1 game · Someone is waiting".
    Implementer's choices: only the offer the page shows is news, and only it is marked shown
    (`OpenTicket.shownDays`); one listed behind it becomes news when it comes to the head unseen
    (the one shown left, say), with its own text, so a notification never names days no longer on
    offer. Find an opponent attends like a board (`NotificationCenter.attend` with the Ticket's key,
    on screen with the Tool in front): it cancels the notification and its own asterisk, the
    background job posts nothing while it shows, and it marks the offer shown only then, for the
    Ticket it displayed. `FriendOwner.publish` reads the Ticket and records it under one lock, so a
    stale read can't follow a fresh one and raise a shown offer again. A Ticket with a Switch or a
    cancel waiting to send has no new offer, as it proposes none. The Notifications page's note for Offers reads "A
    draw or a rematch is offered, or someone waits at other days." Not done: offering a waiting
    player the people who arrive after it, which needs protocol 2.2.
  - The protocol copy in `protocol/` stays at v2.0.0 until chessfax/protocol tags v2.1.0, and
    `ProtocolTest` adds `no_ticket_waiting` to the pinned Errors table meanwhile. v2.1.0 also carries
    v3.0's prose (merged there before 2.1), whose new codes this phone doesn't speak, so moving
    `PROTOCOL_VERSION` is a PR of its own, where a test can also replay `vectors/match-v2.1.json`. No ADR here: the
    decision is chessfax/relay's ADR 0008; this side is an optional field and a request a later Chess
    could stop sending.

## Play online on protocol v3 (2026-12-07)
- PV65 RULING (builder, 2026-12-08, for the coordinator's review; protocol v3.0, chessfax/protocol `protocol.md` "v3.0" to
  "What the phone does with this (v3)" and `migration-v3.md` "The Light Phone Tool"; AMENDS E9 and
  PV32 for this phone, and G3's and W7's live socket). The Tool sends only v3, keeps each Game's
  pin, rematches by the pin rule, and follows the live ticket's close rules.
  - Only v3. Every request goes to a fixed `/v3/` path, with every id in the body and the seat
    secret as the bearer, never in a path or a query string ("Request shapes (v3)"). One registry,
    `Route` in `relay/`, holds each request's method and path under its name in
    `vectors/requests-v3.json`; `RelayClient` sends through nothing else. A read of one Game is a
    `/v3/sync` of one; an invite's and a Ticket's cancel are `POST`. Every body but an append carries
    `v` `"3.0"` (`Protocol.REQUEST_VERSION`).
  - The Pin (CONTEXT.md) is the Game's, for its whole life ("Versions in v3"). `Major` now means
    only the pin and gains `V3`, read with v2's entries and rules. An append carries the pin, a
    Pending Entry an older Chess saved included. The phone never chooses a new Game's pin: a new
    Game, a code and a pairing get the Relay's default, and the answer's `v` is kept. `Major.CURRENT`,
    `Major.path` and Correspondence's `newGames` are gone. A redeem or a join seats a Game of any pin
    at once, so the retry on `version_mismatch` went. One background `/v3/sync` reads Games of any
    pins together.
  - The pin rule for a rematch (PV32): a rematch asks for its old Game's pin in `gameV`, so a
    `"2.0"` Game's rematch stays `"2.0"` after the default flips. A v1 Game's rematch asks for none,
    since the Relay creates no v1 Game; Chess 0.6.x then shows "Update Chess" on it, and its own
    rematch is joined through `POST /v3/games/join`. Implementer's choice: a v1 Game's rematch keeps
    whatever pin the Relay gives; any other rematch whose answer is not the pin it asked for stops as
    "Update Chess", as before.
  - The live socket ("The live socket (v3)", "What a client does when the socket closes or
    fails"): before each upgrade, `POST /v3/live/ticket`; the upgrade is `GET /v3/live`, offering
    exactly `chessfax.v3` and `ticket.<ticket>` in `Sec-WebSocket-Protocol`, with no `Authorization`.
    Close code 4001: no new socket until the player acts. A refused or failed open: one new ticket at
    once, then a read of the Game (the poll) and a retry after 5 s, doubling to 60 s, reset when a
    socket opens. Any other close: a read through `/v3/sync`, then a new ticket. `expiresAt` is never
    compared with the phone's clock: a ticket is used at once. Implementer's choices: a socket counts
    as open at the Relay's first presence, so one that is accepted and dropped at once is a failed
    open; close code 4004, and a ticket refused for the Game or the Seat, stop the socket after one
    read, whose refusal stops the Game as before; v2's jitter on the wait is gone, as the rules give
    exact waits.
  - Refined after review (2026-12-08): only a ticket refused as `game_not_found`, `bad_seat_secret`,
    `game_not_started` or a refusal that needs an update stops the socket; any other (400, 404
    `not_found`, 405, 413, 429, ...) is a failed open. A socket counts as open once it heard the
    Relay's presence and stayed open 5 s (one ping's interval), so a Relay that accepts and drops
    each socket gets a failed open's waits, up to 60 s, not a new ticket at once in a loop.
  - Find an opponent: `POST /v3/match`, `GET /v3/match`, `POST /v3/match/cancel`; the Switch is
    `POST /v3/match/switch` with the Ticket's bearer and `{ v, timeControl }`, chessfax/relay PR 18's
    shape, which chessfax/protocol v3.0.0 lists (the protocol copy here is v3.0.0). A `matched` answer's `v` is the pin.
    A `409 ticket_matched` to a cancel or a Switch is followed by a read of the Ticket, whose
    `matched` answer carries the pin, so v3.0.0's `v` inside that error needs nothing of the Tool.
    On the rate-limited requests the Tool sends, a `429 rate_limited` to a redeem, a match or a
    rematch's create keeps the saved request and retries, and to a code's create shows "Try again
    in a minute". The Tool counts none of its own requests, as v3.0.0's "Rate limits are
    approximate" asks. A Switch and a cancel are not rate-limited.
  - Not sent, and not added: Contact Invite and Public Log requests (the Tool had none). The Tool
    reads no `/health` `majors`.
  - Tests: the fake Relay serves `/v3/` for Games of pins 1, 2 and 3, and refuses at its door, with a
    failing test, any Tool request that is not a method and path of `vectors/requests-v3.json` or has
    a query string. `OlderChess` plays an Opponent on Chess 0.6.x or 0.7.0 through the old paths, so
    the rows of "Versions in v3" that involve this phone are played both ways.
- PV66 RULING (owner, 2026-12-08; the privacy plan's phase 3, "tell players"): owner: no change. Play
  online's first-open notice (`UiCopy.PRIVACY_FRIENDS`) keeps 0.7.1's text, and its version stays 2, so
  nobody sees it again. A reworded notice for protocol v3 was drafted and not adopted.

## The Relay's Referee (protocol v3.1; coordinator defaults, 2026-12-08; owner may override)
- PV67 RULING (coordinator default, 2026-12-08; AMENDS ADR 0002; chessfax/relay decision log PV67
  holds the Relay's side): the Relay judges every append before it stores it, through a rules module
  it does not contain, and refuses an illegal Move, a Result the rules don't give, or a wrong digest
  with `422 illegal_move`, `wrong_result` or `wrong_hash`. A refused entry is not stored, the clock
  keeps running, there is no other penalty, and the Game goes on. On the Tool:
  1. A refused entry is rolled back at once, with no read and no resend (`Refusal.REFEREE`,
     `CorrespondenceGame.refused`); a held draw offer goes with it. The `result` and `hash` the refusal
     returns are never sent back.
  2. A refused Move shows "ChessFax refused that move" on the strip for 5 s, then "Your move" again;
     any other refused entry reads "ChessFax refused it".
  3. A refused `timeResult` is dropped and never drafted again for that Game (`timeResultRefused`,
     saved), so a rematch no longer waits behind it; the Game stays closed by time.
  4. The C8 roll-back after a read also drops a held draw offer.
  Why: a public protocol invites hand-written clients; the Referee is a first line, the Tool's own
  checks the second. For this Tool a refusal means its rules core and the Relay's disagree, a bug on
  one side, so it must not loop.
- PV71 RULING (owner's yes, 2026-12-08; chessfax/relay decision log PV71): the Relay's chess rules
  are chessfax/protocol's `rules/chess.js`, under MIT. The Tool tests its rules core against them on
  fresh random Games: `RandomGameLines` writes 200 Games per unit-test run (seed 1), leaning toward
  castling, en passant, promotions, checks and repetitions, and `scripts/random-games.sh` replays
  them through `protocol/rules/chess.js` and fails on the first disagreement in legal Moves, digest,
  Result or the time rule. CI runs it on every PR; the `random-games` workflow runs 50,000 nightly
  with a fresh seed and prints the seed and the shortest Game on a failure. A disagreement found
  becomes a conformance vector (`protocol/rules/README.md` "When a run disagrees").
  Why: the conformance vectors cover only the Positions someone wrote down; a disagreement in any
  other Position makes the referee refuse this phone's legal Move.

## The Tool's version in User-Agent (coordinator, 2026-12-08)
- PV64 Every request Chess sends to the Relay, the live socket's upgrade included, carries
  `User-Agent: Chess/<versionName>`, the versionName of `tool/lighttool.toml` through the build
  (`BuildConfig.VERSION_NAME`), in place of OkHttp's own. Before, the Relay saw `okhttp/<version>`
  and could not tell which Chess releases still talk to it. The Relay's side is chessfax/relay PV64:
  it counts requests per version under its privacy statement's "count totals" clause ("A total
  never includes an IP address, a Game or a side"); C6's "Workers Logs off" and H8's
  "observability off" stand. The header names a release that every copy of it shares, so it adds
  nothing that tells one phone from another, and this repository's privacy statement is unchanged.
  - Code: `OkHttpTransport.USER_AGENT`, set by an interceptor in `OkHttpTransport.defaultClient`,
    the one client `FriendOwner` gives both the transport and `OkHttpLiveConnector`. Test:
    `RelayUserAgentTest` (a request and the live socket's upgrade, against the Relay's
    pattern `^Chess/(\d{1,3})\.(\d{1,3})\.(\d{1,3})(?: |$)`).

## Settings on Home (owner, 2026-12-08)
- PV72 RULING (owner, 2026-12-08: "ship the new home settings as mocked"; AMENDS N11, N7 and PV52's
  Notifications row): Home's row "About" becomes "Settings", in the same place ("What's new*" stays
  last while it shows). Settings is a place under Home, a page with LightOS's top bar (the back arrow
  to Home, the title "Settings") and three rows: "Pieces · Geometric", the board Menus' Pieces row
  (N17, N19: its set drawn beside it, a tap moves to the next set and the page stays); "Notifications",
  which opens PV52's Notifications page (only while Play online is on and Chess can notify); and
  "About", which opens About, now a page under Settings. Play online loses its last row,
  "Notifications", and gets no Menu. Pieces stays in every board's Menu. The one-time Notifications
  page after Play online's notice is unchanged. `SettingsMenu`, `SettingsTest`.
  Why: one place for settings. A Menu holds only its board's actions (N5), so Notifications could not
  go into a Play online Menu, which the owner rejected anyway. "Settings" is the phone's own word, not
  "Preferences".

## History on Home (owner, 2026-12-08)
- PV73 RULING (owner, 2026-12-08; AMENDS N11 and the Games page's title): Home's row "Games" and the
  page it opens are "History"; the row's spoken label matches. UI wording only: the domain keeps
  "Game" (CONTEXT.md), and the code keeps `HomeEntry.GAMES`, `Place.GAMES` and `MenuPage.GAMES`. The
  new-game page's note says the current Game "will be saved to History as unfinished", naming the
  page by its new title; "No finished Games yet" and the rows' text are unchanged. `HomeTest`.
- PV75 RULING (owner, 2026-12-08, on PR 109's mock; AMENDS PV63, PV69 and PV72): What's new moves
  into Settings. Contradiction: PV63 put "What's new*" as Home's last row, PV72 made Settings the
  place for everything that isn't play; two rows of housekeeping on Home after every update.
  - The name stays "What's new", not "Changelog".
  - Home loses its What's new row. After an update Home's Settings row reads "Settings*" (spoken
    "Settings, new"), PV62's asterisk, until What's new is opened.
  - Settings' rows: "Pieces · Geometric", "Notifications", "What's new" ("What's new*" while unseen),
    "About". What's new sits above About. Four rows still fit one screen (`SettingsTest`).
  - The page is the whole changelog, newest first: every release in `UiCopy.WHATS_NEW` up to
    `UiCopy.VERSION`, each under "Chess 0.7.x" (`WhatsNewOwner.releases`). On the first view after an
    update every release not yet opened (all of them since the last one opened, not only the newest:
    0.7.4 to 0.7.7 marks 0.7.6 and 0.7.7) is white with its heading "Chess 0.7.7 · New"; the rest are
    grey. Opening the page records this version (`WhatsNewOwner.open()` returns the versions new on
    that view); the next view is all grey and both asterisks are gone. PV63's seen record, fresh-
    install rule and earlier-files union are unchanged: a fresh install marks nothing new.
  - 0.7.7's release note says Settings has "Pieces, Notifications, What's new and About".
  - Code: `HomeRows.of(whatsNew)`, `SettingsMenu.of(whatsNew)`, `SettingsEntry.WHATS_NEW`,
    `UiCopy.settings`, `whatsNew`, `whatsNewRelease(version, new)`; `HomeEntry.WHATS_NEW` and
    `Place.WHATS_NEW` are gone. Tests: `HomeTest`, `SettingsTest`, `WhatsNewTest`.

## Play online's cap of five and the bottom bar (owner, 2026-12-08)
- PV77 RULING (owner, 2026-12-08, final: picked Fable 1, "Count in the title", then the bar's labels
  and the empty page on the coordinator's mocks; AMENDS W6, LD2 (the bar's two ends come back), the
  Play online page of 2026-12-04 and E7's copy). Contradiction: at the cap of five "Finish a game first"
  showed in four places (Play online under its lightened rows, Share or enter a code with both rows
  lightened, Find an opponent and New game each with a disabled button), and the lightened rows and the
  grey line looked alike, so the line read as one more disabled button.
  - Title: "Play online · 3 of 5", the slots in use; none at 0, just "Play online". The count is the
    cap's own: `Correspondence.slotsUsed` (Games not over, open invites, an unused code or the user's
    rematch offer included, Seats being taken, a waiting Ticket) is what the title shows,
    `FriendState.full` and the cap's refusal both compare it with `MAX_GAMES`. A rematch the other
    Seat offered takes no slot until it is accepted.
  - The ways to start move into LightOS's bottom bar: left "FIND GAME" (opens Find an opponent), right
    "CODE" (opens Share or enter a code), exactly these words (labels over about nine letters truncate
    on the LP3). The rows "Find an opponent" and "Share or enter a code" are gone; a waiting Ticket is
    a row like a Game's, "Find an opponent · Waiting", first. The corners are one table,
    `OnlineCorner`, so fax numbers exchange the right one for "FAX #" (spoken "Fax numbers") in one
    entry.
  - No rows: "No games yet.", then "FIND GAME plays whoever else is looking, at the days per move you
    choose." and "CODE plays someone you know: give them a code, or enter theirs." Once anything is
    on the page (a finished Game in its rematch window included) the rows are the whole page.
  - At five the bar is empty and one lightened line comes first: "Five is the most at once. Finish a
    game or cancel a code to start another." It is set with a row's padding, so the rows keep their
    rhythm: before, the line's 8 dp margins made it 16 px shorter than a row on the LP3 ("the spacing
    is off", owner). Nothing lightened on the page is tappable. Unused codes, rematch offers and the
    waiting Ticket stay rows that open their page with Cancel; a Seat being taken resends on a tap.
  - The inner pages lose the cap: no "Finish a game first", no lightened rows, no button disabled at
    five, since they open only from the corners. A request the cap refuses anyway, from a page opened
    just before the fifth slot filled, shows the Refusal's copy, now "Five is the most at once" (it
    fits a board's top bar, where a refused rematch shows it). The Relay's and `Correspondence`'s
    refusals stay.
  - A Ticket that expired stays a row, "Find an opponent · No opponent found", until Find an opponent
    shows it and drops it; it takes no slot.
  - At five the bar is gone, not an empty strip, so the five rows and the line fit the LP3 without
    scrolling.
  - Unchanged: the one-time privacy notice comes first, then the one-time Notifications page.
  - Code: `OnlineList.of(state, now, unseen)`, `OnlineCorner`, `Correspondence.slotsUsed`,
    `FriendState.slotsUsed`, `UiCopy.playOnlineTitle`, `AT_FIVE`, `FIVE_AT_ONCE`; `findRow` is null
    without a waiting Ticket. Test: `OnlineListTest`.

## The wheel sets brightness off the board (owner, 2026-12-08)
- PV80 RULING (owner, 2026-12-08; REVERSES F3, NARROWS R1.9, SUPERSEDES N10's Home wheel and N20's
  "pages keep F3"): Chess takes the wheel only while a board is in view. Contradiction: on the LP3
  the wheel is LightOS's brightness control, and it worked on some screens and not others; F3 took
  it wherever a page could scroll (About, Past Puzzles, the Moves list, a board's Menu, Play online's
  pages), N20 left it with LightOS where a page fit.
  - A board in view (a Puzzle, a Game against the computer, a Correspondence Game, a Game's Review)
    keeps R1.9, F2 and N20: turns step through the Moves, the click returns to the latest Position.
  - Everywhere else the wheel goes to LightOS whole (R4.17): Home, Settings, About, What's new,
    Notifications, Play online and its pages, the Puzzles pages, History, New game, the Moves list,
    a board's Menu and every page under it (the board is not in view there), the seed screen and
    the end of the Pack. Lists scroll by touch only.
  - Brightness set anywhere sticks. Chess never reads, saves or restores it and sets no window
    brightness, so a return to a board doesn't change it.
  - Code: only a board's view model extends `BoardViewModel` (was `WheelViewModel`); every other
    screen extends `LightViewModel`, whose keys all go to LightOS, so a new screen leaves the wheel
    alone unless it draws a board. `MenuPage.scrolls`, `FriendPage.scrolls` and Home's measured
    `scrolls` are gone. Tests: `GameOwnerTest` (Home, every Menu page over or off the board,
    Notifications, the seed screen; the boards take it) and `FriendOwnerTest` (every Play online page
    and the list).

## The beta switch and Beta feedback (owner, 2026-12-08; plan 2 spec sections 2 and 3)
- PV76 RULING (owner, 2026-12-08: "a dark launch: 7 taps on the version number; Beta feedback goes to
  the relay"; AMENDS PV72's About and N11's Home rows): Chess gets a beta switch and, while it is on, a
  way to tell the owner what went wrong. Contradiction: beta features (fax numbers, PV79) need real
  players before they are public, and those players need a channel back, but Chess keeps no
  accounts and the Relay must not learn who plays whom, or who is in the beta.
  - The switch: seven taps on About's version line ("Chess 0.7.x") ask "Turn on beta features? They
    may change or break, and you can send feedback from Home." YES / NO in the bar. Seven more taps
    while on ask "Turn off beta features?" (coordinator's words, for the owner). NO, or the back
    arrow, leaves it as it was. The line looks like the others; anyone can find it. Not a secret and
    not a security boundary.
  - Stored on the phone only: `beta.txt` in filesDir ("on" or "off"), through `SaveFile`. The Relay is
    never told who is in the beta: the only time the switch leaves the phone is inside a Beta feedback
    message the player chose to send, as its features list.
  - One switch for a registry: `BetaFeature` (one entry now, `FAX_NUMBERS`, wire "fax-numbers"); beta
    on turns every entry on (`BetaOwner.isOn`, `features`). A release turns the whole beta off with
    `Beta.AVAILABLE = false`: then nothing is on and the taps offer nothing, whatever `beta.txt` says,
    and the file stays for a later build.
  - Home: "Beta feedback" while beta is on (and Play online exists), the last row before Settings
    (coordinator's default; six rows still fit one screen, `HomeTest`). It writes no mode.
  - Beta feedback: LightOS's editor ("Beta feedback", NEXT), then a review page, "Chess will send
    this" (no colon, owner), with the message, then grey context: "With it, so we know what you were
    using:", "Chess 0.7.x" and "Beta: Fax numbers, How to play", the betas on by display name (never
    the wire name, which only the body carries), no Beta line with none on; exactly the body's three
    fields. Amended 2026-12-09 (owner): "Fax numbers (beta)" read as if Chess would send the fax
    number. SEND alone sends. Back from the review page, the arrow or the system's, reopens the
    editor on the same words (the review page is a screen of its own for this, and its view model
    tells the flow when it is popped); cancelling the editor leaves Beta feedback. A message is
    trimmed, 1 to 2,000 characters; a longer one shows "Too long" and SEND greyed. Sent: "Sent. Thank
    you." Refused or unanswered: one grey line under the review ("Too many messages for now. Try
    again later." for `rate_limited`, "ChessFax couldn't take this message." for any other refusal,
    PV41's words plus "Not sent." with no network, else "It may not have arrived."); no retry of its
    own, SEND again is the player's.
  - The request: `POST /v3/feedback`, `{"message", "version", "features"}`, no bearer, the usual
    User-Agent (PV64). Only 204 is kept: another 2xx is no answer, as staging's Cloudflare Access
    redirect showed (a 302 that OkHttp follows to a 200 login page). `RelayClient.answered` counts a
    204 as the Relay answering, so Play online's words (PV41) stay right after a send. OkHttp's
    retry on a dropped pooled connection may deliver a message twice; accepted. Not a protocol route, so not a `Route` (relay side PV78). No device
    data, no Seat, no Game id, no key. Only `FriendOwner` makes the Relay's client (BoundaryTest), so
    the request goes through `FriendOwner.sendFeedback`; test builds talk to staging (PV58).
  - Code: `Beta.kt` (`BetaFeature`, `Beta`, `BetaOwner`, `VersionTaps`), `BetaFeedback.kt`
    (`FeedbackFlow`, `FeedbackStep`, `FeedbackResult`, `FeedbackReview`, the two screens),
    `relay/Feedback.kt`, `RelayClient.feedback`. Tests: `BetaTest`, `BetaFeedbackTest`, `BetaHomeTest`,
    `HomeTest`.
  Why: the owner's dark launch. Kept on the phone so the Relay holds no list of testers; one registry
  so a feature joins the beta by adding an entry, and a release can drop the whole beta in one line.
  - Too long (owner, 2026-12-09): the review page counts what to cut, "1 character too long. Go back
    to shorten it." or "N characters too long. Go back to shorten it.", N being the length less
    `Feedback.MAX_CHARS`. `UiCopy.feedbackTooLong`, tested in `BetaFeedbackTest`.

## How to play: onboarding on Morphy's Opera Game, beta only (owner, 2026-12-09)
- PV82 RULING (owner, 2026-12-09: the onboarding mock approved, "ship it inside tonight's work onto the
  current beta"; then "beta only in 0.7.7"; AMENDS PV72's Settings rows and PV76's registry): Chess
  gets a guided first Game, How to play. Contradiction: a new player meets a board, a wheel that steps
  through Moves only on a board (PV80) and a back arrow, and nothing says so; but the wheel's
  direction and the tab's place beside it can only be checked on the LP3, which has not happened.
  - The Game: Morphy's Opera Game (Paris, 1858), 33 Plies, replayed through the rules core
    (`OperaGame`). The board opens at Ply 32, White to move, titled "Your move", with the lightened
    caption "Paul Morphy, Paris, 1858" under the board for the whole run. Titles and the caption are
    roman; every instruction is italic. No copy has a colon (owner).
  - The steps (`OnboardingStep`): MATE, "Tap a piece, then a square", a marker bobbing over the rook on
    d1. The real board's tap-select, but only Rd8 is accepted: any other target keeps the rook
    selected and pulses d8. Rd8# turns the title to "Checkmate"; 1.8 s later the wheel tab slides in
    at the left edge beside the wheel, "Turn the wheel back to see the game". The board's own Review
    (`Review.wheel`, one notch one Ply, "Review · N of 33"). Three Plies back: "Now turn it forward".
    One forward notch: Latest pulses, with no words. Latest tapped (or the wheel's click, which is
    Latest in Review): the back arrow pulses, with no words. The arrow at any step skips the rest and
    goes Home. System back pops to Settings, as on every page: light-sdk's system back pops without
    asking the screen or handing Settings a result. At the end before Latest, "Turn the wheel back" until in Review
    again. Hints never return once Latest has pulsed.
  - No brightness step: since PV80 Chess no longer sees the wheel off a board.
  - The wheel keeps the board's mapping: back is KEYCODE_WHEEL_CCW (317), forward CW (318); the owner
    ruled the direction is not to change. The tab's arrow points down to step back, inferred from the
    keycode's name (counter-clockwise, seen from the screen, moves the rim of a wheel on the left edge
    down), one constant in `OnboardingScreen.kt`. LP3 check pending.
  - Beta only in 0.7.7: Settings shows "How to play", before About, while beta is on
    (`BetaFeature.ONBOARDING`, wire "onboarding", shown as "How to play" in Beta feedback). Done or
    skipped, it returns Home. Chess does not open on it at launch for anyone
    (`Onboarding.offeredAtLaunch()` is false): a later release turns it on for new players, with
    what it needs to tell who is new, after the LP3 check. OPEN: whether that later release offers it
    to everyone new or keeps it behind beta.
  - No What's new line and no release note for it in 0.7.7.
  - Code: `Onboarding.kt` (`OperaGame`, `OnboardingStep`, `OnboardingPulse`, `Onboarding`, the two
    gates `Onboarding.offeredAtLaunch` and `offeredInSettings`), `OnboardingScreen.kt`
    (`OnboardingViewModel`, a `BoardViewModel`), `SettingsEntry.HOW_TO_PLAY`. Tests: `OnboardingTest`,
    `SettingsTest`, `BetaTest`.
  Why: the owner's mock, kept to a board and a wheel the player already has; the wheel's direction
  waits for the phone before anyone is shown it unasked.
## How to play: no rings, one thing at a time (owner, 2026-12-11)
- PV87 RULING (owner, 2026-12-11, from the LP3 screenshots of 0.7.7; AMENDS PV82's pulses): "I would
  rather not draw any circles but instead have the text/icon/piece itself swell in size", and "having
  two things drawn attention to is gonna confuse the player about what to press". Contradiction: on
  the LP3, Light's signed 0.7.7, in Review ("Review · 17 of 33") the oval drawn round Latest crossed
  the caption "Paul Morphy, Paris, 1858" (backlog 9); the ring round the back arrow, off its centre
  and nearly the bar's height, read as a fault; and the board's check ring on the mated king drew the
  eye beside the wheel tab, Latest or the arrow.
  - Latest has no outline. It is the board's plain LightOS `Button` label in caps (E14), its target
    the room's full height, and it RIPPLES while it is asked for (the owner's pick, 2026-12-11): its
    letters lift in turn, left to right, 90 ms apart, each up and down in 0.45 s, then all rest 1 s.
  - The row under the board: the caption on its top line (`Fine`, as before), where a Game's board has
    its Captured Pieces (E12); below it the instruction or Latest. Latest's whole travel, its ink at
    rest plus the lift, is centred in the room under the caption. The owner's mock lifts 14 px at 1080
    wide; the LP3's room holds 3.6 dp (about 11 px) with 0.5 dp clear of the caption above and of the
    app area's bottom below, so the lift is 3.6 dp (`OnboardingLayout.RIPPLE_LIFT`).
  - The back arrow on the ARROW step swells to 1.3 and back (the owner's mock), LightOS's own icon in
    the SDK's own place and target, with no ring (`SwellPainter`). d8's target dot after a miss swells
    to 1.5 (at 1.15 a dot that small hardly reads), with no ring. One beat is 0.6 s each way
    (`Swell`). The marker over the rook is unchanged.
  - Exactly one thing points at a time, the next thing to touch: the marker over the rook, d8's dot
    after a miss, the wheel tab while it asks to turn, Latest's ripple (the tab steps aside while it
    ripples), the arrow's swell. How to play's board draws the check ring only while nothing points:
    for the moment of mate, before the tab slides in (`Onboarding.checkRingShows`).
  - Unchanged, and out of this ruling: the check ring, the Hint ring, the capture rings and the
    target dots on every other board (coordinator's scope correction, 2026-12-11: whether the board's
    check ring changes is a separate owner call); the last-move corner marks, in How to play too; the
    wheel's direction and the tab's arrow (a separate brief).
  - Tests: `StripFitTest.howToPlaysLatestNeverReachesTheCaption` (the lifted ink 0.5 dp under the
    caption's line, the ink at rest 0.5 dp over the row's bottom, a lift of at least 10 px, the
    swollen arrow inside the top bar) and `latestRipplesLeftToRightThenRests`; `OnboardingTest` (d8's
    dot, the tab stepping aside, no check ring beside Latest).
  Why: the oval was the only outlined button in Chess and in LightOS, and it was what crossed the
  caption; a thing that moves says "touch me" without a second shape beside it.
## How to play leaves beta (owner, 2026-12-12)
- PV88 RULING (owner, 2026-12-12; AMENDS PV82's "Beta only in 0.7.7" and answers its OPEN on who is
  offered it): "that lift is enough for the how to play and we should graduate it out of beta with
  .78". Contradiction: PV82 kept How to play behind the beta switch until an LP3 check; the owner's
  word on PV87's lift closes that check for Settings' row.
  - Settings shows "How to play", before About, to everyone, beta on or off (`SettingsMenu.of` has no
    gate). `BetaFeature.ONBOARDING` is gone: Beta feedback no longer lists it, and nothing else read it.
    `beta.txt` holds only on or off, so a phone that saved beta on still has Fax numbers, and Beta
    feedback's Beta line reads "Fax numbers" alone.
  - Still nobody is offered it at launch (`Onboarding.offeredAtLaunch()` stays false), new installs
    and players updating alike: 0.7.7 had no first-run entry for anyone, beta testers included, and
    telling a new player from an updating one needs state Chess does not keep yet. A first-run offer
    stays a later owner call.
  - What's new: the release PR for 0.7.8 writes the line (RELEASING.md); proposed "Settings now has How
    to play, a short game that shows the board and the wheel."
  Why: the owner judged the LP3 check done; a row in Settings surprises nobody, while opening on it
  unasked after an update would.
## The wheel's direction: CW and CCW, and How to play's arrow and click (owner, 2026-12-11 and 2026-12-12)
- PV89 RULING (owner, 2026-12-11 and 2026-12-12; AMENDS PV82's wheel tab and its steps): the wheel's
  two turns are named as Light names them, and How to play's arrow follows the LP3, not the keycode's
  name. Contradiction: PV82's tab drew its arrow down for a turn back, inferred from
  `KEYCODE_WHEEL_CCW` and "not yet checked by hand"; on the LP3 the owner found it backwards, while
  stepping itself was right.
  - Vocabulary (owner, 2026-12-11 ~20:35Z): "We can internally use clockwise and counterclockwise as
    Light reports, because it safely assumes you look at the wheel from the outside of the phone, not
    from the inside of it." CW is `KEYCODE_WHEEL_CW` (318), CCW is `KEYCODE_WHEEL_CCW` (317), seen
    from outside the phone, as a clock's hands are (CW is time going forward). Code, tests and docs
    use CW and CCW for the hardware; the screen does not (its word stays open: Light's own copy may say
    "brighten" and "dim", unconfirmed). CONTEXT.md has the entry.
  - Settled (owner, 2026-12-12 ~16:10Z, on the LP3): "I can confirm the current behavior of CCW and CW
    matches both in game and in how to play. The arrow is wrong in how to play." Stepping stays as
    shipped: CCW steps back, CW forward, a click goes to the latest Position (`Wheel.of`, `Review`).
    Only the tab flips: `WHEEL_BACK_TURNS_DOWN` is false, so the arrow points up for a turn back and
    down for a turn forward. Its ridges roll with it, a third of a pitch per Ply
    (`OnboardingLayout.ridgePhase`): the old roll was half a pitch, which looks the same whichever way
    it moves, so it never showed a direction.
  - The click (owner, 2026-12-12: "TIL about clicking the wheel, we should teach that in the how to
    play"): a CLICK step after FORWARD, before LATEST. Its hint is "Click the wheel for the latest
    move" and the tab's arrow points left, at the wheel, bobbing toward it. Only the wheel's click
    completes it; turns move the board and ask again, and a turn to the end asks to turn back first,
    as FORWARD does. The click lands on the latest Position, so LATEST then asks "Turn the wheel back"
    with the tab before Latest ripples, the state LATEST already had for a player who reached the end.
    One thing points at a time (PV87): the tab during CLICK, then Latest alone.
  - Why before LATEST, not after or instead (builder's pick, for the owner to confirm): the wheel's
    three gestures come together while the tab is out, and the screen's Latest follows them. After
    LATEST, the player would be at the latest Position already and would turn back only to click their
    way back to it, the same length with the tab leaving and returning. Instead of LATEST would drop
    the button PV87 just tuned; Latest stays the way for a player who doesn't know the click.
  - Tests: `OnboardingTest` (the whole run, the click step's order, only the click completes it, the
    ridges' direction), `StripFitTest.howToPlaysHintsFitOneLine`.
  Why: a direction a tutorial gets wrong teaches the wrong hand; CW and CCW as Light reports them are
  the one naming that does not change with where the wheel is seen from.
## How to play: the last nine Plies, every Move guided (owner, 2026-12-12)
- PV90 RULING (owner, 2026-12-12; AMENDS PV82's opening Position and its first step, and PV87's d8
  pulse): "open the how to play animation with 24 of 33 and guide the player through the final 9
  moves from there", and, after trying the preview, "the preview needs to hold their hand through
  each move. not make them guess". Contradiction: PV82 opened one Move before mate with "Tap a piece,
  then a square" and a marker on the rook only, and PV87 swelled d8 only after a miss, so the player
  had to guess the target.
  - How to play opens on the Position after 12...Rd8 (Ply 24, White to move). The player plays
    White's five Moves, 13.Rxd7 14.Rd1 15.Bxd7+ 16.Qb8+ 17.Rd8#; Chess plays Black's four, 13...Rxd7
    14...Qe6 15...Nxd7 16...Nxb8, each after `Onboarding.REPLY_MS` (1 s), the title "Thinking" as
    in a Game against the computer, and every Move slides in. Then the wheel steps as PV89 has them.
  - Every one of the player's Moves: the marker points at the piece to tap; once it is selected the
    marker goes and its one target is the only mark drawn, swelling (PV87): a dot, or for a capture
    the piece to take, with no ring. The line under the caption says what to do in plain words, in
    `UiCopy` ("Tap your rook", then "Tap the knight to take it"). A tap anywhere else changes nothing,
    so the pointer stays on what to tap; tapping the selected piece lets it go and the marker returns.
  - The lines name the piece, not the Move (builder's pick, for the owner to confirm): a new player
    reads "Tap your bishop", not "Bxd7+"; the marker and the swell say which square.
  - The reply rule lives in one place, `OperaGame.PLAYER` (White). Playing Black too adds Black to
    it and four lines to `OperaGame`'s table.
  - Tests: `OnboardingTest` (the nine Plies, each Move's two pointers and lines, wrong taps, drags,
    Chess's replies), `StripFitTest.howToPlaysHintsFitOneLine`.
  Why: a tutorial that makes the player guess teaches guessing; pointing at the exact square each
  time teaches the gesture.

## How to play: the click, then the back arrow, no Latest step (owner, 2026-12-12)
- PV91 RULING (owner, 2026-12-12 ~17:05Z, after playing #139 on the LP3 preview; AMENDS PV87's
  Latest step and ripple and PV89's order): "the sequencing still keeps another step + Latest. Can we
  pick whether we choose latest or the clickwheel?" The owner picked the click. And: "we should
  include an instruction line at the base to remind them to press the back arrow that's pulsing."
  Contradiction: PV89 taught the click and then still asked for Latest, two ways to the same
  Position, and PV87's arrow step had no line saying what the pulse wanted.
  - The steps after mate: back, forward, CLICK, then ARROW. The LATEST step is gone. Latest still
    shows in Review as on every board, in the line under the caption, when no instruction holds it.
  - ARROW's line, under the caption where the others sit: "Tap the back arrow to finish" (`UiCopy`,
    owner may adjust). In Review it gives way to Latest; the arrow keeps swelling either way.
  - Latest no longer ripples, since nothing asks for it (builder's call, offered by the owner): the
    ripple's code and test are removed rather than left unused, and Latest's ink is centred in the
    room under the caption (`StripFitTest` still checks it clears the caption and the app area's
    bottom).
  - Tests: `OnboardingTest` (the whole run, CLICK straight to ARROW, ARROW's line and Latest in
    Review), `StripFitTest.howToPlaysHintsFitOneLine`.
  Why: one gesture taught once is clearer than two ways to the same place, and a pulse with no words
  left the player wondering what it wanted.

## How to play is a new player's first launch (owner, 2026-12-12)
- PV92 RULING (owner, 2026-12-12 ~17:40Z, after a fresh preview install met the Puzzles strength
  question first; AMENDS PV82 and PV88, which offered How to play to nobody at launch): "we are
  talking about replacing the opening with how to play. like as the first thing a player plays.
  Maybe yes we still ask for experience or we drop that question."
  - A new player's first launch opens How to play instead of the place last used; its back arrow,
    which skips the rest at any step, lands on Home. Nobody else is offered it at launch; Settings
    keeps it for everyone (PV88).
  - New means Chess had never been opened on this phone: on this process's first read
    (`WhatsNewOwner.freshInstall`, made before any store writes, PV63) there is no `whats_new.txt`
    (any version since 0.7.3 writes it the first time it opens, even if it no longer reads) and none
    of the files 0.7.2 and older left (puzzles.json, games.json, mode.txt, and correspondence.json
    and notifications.json in `no_backup`, with their `.bak`s). Files Light's SDK or this launch
    writes do not count. So a player updating from any 0.7.x they opened once keeps landing where
    they did.
  - The offer is recorded as `how_to_play.txt` in filesDir the moment How to play opens, not when it
    ends, so a kill midway never offers it twice (`OnboardingOffer`). The record is not an earlier
    version's file, so it changes nothing else on the next launch.
  - What's new: a fresh install has seen this version's notes already (PV63, unchanged), so a new
    player never meets "What's new*" for releases they never had.
  - The strength question (coordinator's default, for the owner to overturn): kept where it is, the
    first time Puzzles opens, since it seeds the Puzzle rating; dropping it starts everyone at 1500.
  - At launch Light's splash covers the first frames (`LightActivity` cancels draws for 1 s at
    least), so Chess's opening Move, 12...Rd8 (PV93), waits for How to play's first real draw:
    without that, a fresh install met "Your move" with Rd8 already played. On the emulator a fresh
    install now shows "Thinking", then the rook sliding to d8.
  - After How to play, the next launch opens where Chess always opens first, Puzzles, so the
    strength question comes on the second launch.
  - Tests: `OnboardingOfferTest` (never opened, opened once on 0.7.3 or later and on 0.7.2 or older,
    a Puzzle solved, a Game, an online Game, a kill midway, What's new on a fresh install).
  Why: the first thing a new player meets should be a game of chess, not a form.
## How to play opens on the opponent's Move (owner, 2026-12-12)
- PV93 RULING (owner, 2026-12-12 ~17:55Z; AMENDS PV90's opening Position): "for the how to play, it
  should show the opening animation for the opponent moving that rd4". Read as 12...Rd8: the Opera
  Game has no ...Rd4, and Rd8 is the opponent's Move just before the player's first (the owner may
  correct the reading). Contradiction: PV90 opened after 12...Rd8, so the player never saw the
  opponent move and the board was simply theirs to play.
  - How to play opens on the Position after Ply 23, Black to move, titled "Thinking". After
    `Onboarding.REPLY_MS` Chess plays 12...Rd8, the rook sliding a8 to d8 with the board's own Move
    animation, as every reply of Chess's does. Only then is it "Your move", and the first pointer
    shows, on Rxd7's rook. Nothing points and touches do nothing until Rd8 has played (PV87: one
    thing at a time).
  - The run is now ten Plies: Black's five (Chess) and White's five (the player). Review's count and
    the wheel steps are unchanged.
  - Tests: `OnboardingTest` (the opponent moves first, nothing points until it has played).
  Why: seeing the opponent move first makes the board a game in progress, and makes the player's
  first Move an answer.

## How to play opens on ...Nbd7, names the square, and never rings the king (owner, 2026-12-12)
- PV95 RULING (owner, 2026-12-12 ~18:30Z, after playing main 3d1732e on the LP3 preview; AMENDS PV90's
  target lines and its five Moves, PV93's opening Position, and PV87's check ring at mate): "tap the
  dot to move there isn't that great", "start with kd7 and dont show the bishops previous move
  highlights", and "when you press back for a split second you see the circle around the king for
  checkmate. should that be fixed?" (yes). The owner picked square names for the target lines and
  confirmed the start. Contradictions: PV90's "Tap the dot" named a mark, not a place; PV93 opened
  after 12.O-O-O, so the player never castled; PV87 drew the ring at mate, so it showed again for the
  frames the screen took to leave after the back arrow.
  - How to play opens on the Position after 11.Bxb5+ (Ply 21, Black to move) with no last-Move marks:
    the player never saw Bxb5+ played. "Thinking", then Chess plays 11...Nbd7, sliding in, behind
    PV92's first-draw gate. The player castles, 12.O-O-O: "Tap your king", then "Move it to c1"; the
    king's two-square Move is the castling tap (or drag), and the rook comes with it. Then Chess plays
    12...Rd8 and the player's five Moves follow as in PV90. Twelve Plies: Chess's six, the player's
    six. Review and the wheel steps are unchanged; Review walks the whole Game, these Plies included.
  - The target line names the square: "Move it to d1"; a capture names the piece taken, "Take the
    knight on d7" (owner may adjust "take"); mate, "Move it to d8 for checkmate". The lines come from
    each Move (`OperaGame`'s `targetLine`), so only the piece lines ("Tap your king", ...) are listed.
    Every line fits one line (`StripFitTest.howToPlaysHintsFitOneLine`).
  - How to play draws no check ring at any step (builder's call on "never once the player has
    moved": before the player's first Move the only check is Bxb5+'s, which the start no longer
    marks). The owner could ask for the ring back on the opening Position only.
  - Tests: `OnboardingTest` (the start and its six guided Moves with their lines, no last Move on the
    opening Position, castling by tap and by drag), `StripFitTest.howToPlaysHintsFitOneLine`; on the
    emulator, frames recorded while the back arrow leaves show no ring.
  Why: a square's name is something a new player can find on the board and will need in every Game
  after this one; castling is a Move they cannot guess; and a mark nobody asked for is noise.

## A declined rematch says so, a rematch is one row, and Hide game keeps History (backlog coordinator and owner, 2026-12-12)
- PV96 RULING (backlog coordinator, 2026-12-12, on the owner's report from two LP3s on 0.7.7, and the
  owner's ruling on History the same day; AMENDS E8's rematch strip, V10's rows and W13's Forget game;
  W5's and B7's caps of 50 stay until History is compacted, see the follow-up below): after a declined rematch the offering board
  went back to the Result with no word of the decline, and Play online listed one unanswered offer as
  two "Rematch sent" rows, one of which could be removed only with Forget game. Contradictions: E8
  showed a declined offer as if none had been answered; V10 kept the finished Game on the page beside
  its rematch's invite, so one offer was two rows; Forget game said nothing of what it removes.
  - A decline is an answer. The board of the finished Game whose offer was declined says "Rematch
    declined" in its status line, with no buttons: that Game offers no other rematch. The Seat that
    declined sees the Result. Find game and Code stay on Play online. The finished Game leaves Play
    online once the answer is read, as before, and the declined rematch's Game is cancelled.
  - One rematch is one row. Sent, it is its new Game's invite row ("Rematch sent", which opens the
    invite page with CANCEL); the finished Game is not listed beside it. Saved and not yet sent, it is
    the finished Game's "Saved" row (RETRY on its board), and the new Game is not listed. Expired or
    cancelled, the row goes.
  - History keeps every Game (owner, 2026-12-12: "History keeps ALL Games for now", until backup and
    restore are settled; there is no Remove from History yet). That is the goal; until the stacked PR
    that compacts History lands, the caps of 50 hold (follow-up below). History lists the finished Games
    the phone holds, and Forget game dropped one, so it left History too. Now:
    - "Hide game" replaces Forget game in a finished or stopped Game's Menu. It takes the Game off Play
      online before it would leave by itself (48 h after the Result, or when its rematch offer is
      answered). The Game's data stays, marked hidden (`CorrespondenceGame.hidden`): History keeps a
      finished one, through a relaunch. A hidden Game holds no slot, and is read for no rematch and no
      Contact offer from the other Seat; an offer of the user's own still waits for its answer.
    - The second tap's line, lightened, under "Tap again to hide": "Takes it off Play online. History
      keeps it." for a finished Game, "Takes it off Play online." for one stopped before its end, which
      was never in History. A deleted Game's note reads "Hide it to free its place."
    - Nothing but the cap drops a finished Game: `CorrespondenceData.without` keeps one. Until the
      stacked PR lands, the 51st finished Game drops the oldest, hidden or not: 50 online
      (`CorrespondenceData.OVER_CAP`, W5) and 50 against the computer (`GameData.FINISHED_CAP`, B7).
      "History keeps it" is true of every Game the cap keeps.
    - Contacts see a hidden Game as before: an offer it made still makes a Contact.
  - Once Accept is tapped, the answer is accept: Decline is refused while the new Game's Seat is still
    being taken. Before, a join whose answer was lost could be followed by a stored decline, and then
    the join completed: a started rematch whose old log said declined.
  - Code: `FriendStrip.of` (closed log), `FriendRows.of` and `ownRematch`, `FriendMenu.of`,
    `UiCopy.REMATCH_DECLINED`, `UiCopy.hideGameNote`, `Correspondence.declineRematch`,
    `Correspondence.hide`, `CorrespondenceGame.hidden`, `CorrespondenceData.without`, `GameData`.
    Tests: `FriendPagesTest` (one row sent, one row saved, the declined board), `MenuTest` (Hide game's
    line), `StripFitTest`, `CorrespondenceTest` (Accept then Decline), `HistoryKeepsTest` (a hidden
    Game stays in History through a relaunch; a Game the Relay deletes stays; 120 finished Games all
    stay; `without` drops none), `FriendOwnerTest` (Hide game offline frees the slot), `GameStoreTest`
    (every Game against the computer), `ContactsTest`, and the properties in
    `CorrespondencePropertyTest`: the set of finished Games on a phone never shrinks at any step, and
    the rematch property (either phone offers, the other answers, either hides, through bad weather:
    the Relay's one answer reaches both, a decline leaves no rematch Game anywhere, an unanswered offer
    is one row, every answer tapped is stored).
  - The Relay already allows one offer per Game and one answer (protocol.md "After the end"); the
    report's second offer was the one unanswered offer drawn twice.
  Why: an answer the player never sees reads as a lost message, and a second row for the same offer
  reads as a second offer. History is the player's record, and until a backup can restore it, nothing
  on the phone should shorten it.

- PV96 FOLLOW-UP, OWNER RULING (owner, 2026-12-12, through the backlog coordinator): "History keeps
  ALL Games." That stands as the goal. Gate for lifting the caps of 50 (online, W5; against the
  computer, B7): what an uncapped History costs, measured.
  - Decision (main coordinator, 2026-12-12: SPLIT): #144 keeps both caps and ships the rematch fixes and
    Hide game. Uncapping is deferred to a stacked PR that compacts History first, and lifts the caps
    only once the gate passes on the JVM and an emulator at 500, 2000 and 3650 Games. Its aim at 3650
    Games: History opens, and the hourly sync runs, within a few hundred ms on the LP3 (the emulator is
    the proxy). Until it lands, the 51st finished Game drops the oldest, hidden or not.
  - Measured on the JVM (`mise run bench-history-jvm`, `HistoryBench`; Apple M3 Pro, JDK 17; 2 warm-up
    runs, then the median and P90 of 15). Games are random legal Games of about 90 plies; an online one
    is logged through `GameLog` as the Relay serves it, so it is the file's real shape: about 30 KB a
    Game (86 entries of about 350 bytes; each entry repeats the Game's id and a hash, and writes its
    nulls). The 50 row ran alone, in a JVM less warmed up than the others.

    | Games | online file | save | load | History, cold | syncAll, cold | syncAll, warm | computer file | save | History, cold |
    |---|---|---|---|---|---|---|---|---|---|
    | 50 (the old cap) | 1.7 MB | 73 ms | 28 ms | 208 ms | 195 ms | 0.6 ms | 39 KB | 12 ms | 76 ms |
    | 500 | 16 MB | 153 ms | 60 ms | 1.1 s | 1.1 s | 5.6 ms | 0.4 MB | 3 ms | 0.57 s |
    | 2000 | 64 MB | 540 ms | 237 ms | 4.4 s | 4.6 s | 111 ms | 1.6 MB | 10 ms | 2.3 s |
    | 3650 | 116 MB | 825 ms (P90 919) | 432 ms | 8.2 s | 8.7 s (P90 17 s) | 728 ms | 2.9 MB | 77 ms (P90 124) | 7.2 s |

    "cold" is a fresh process: the file loaded, then the first use, which replays every log (or parses
    every PGN). `syncAll` read nothing (every Game past its rematch window, 0 requests), so its time is
    the phone's own work. The emulator's numbers follow on the coordinator's grant.
  - What a heavy player sees (5 Games a day for 2 years, 3650 Games), from the JVM numbers; the phone is
    slower still: a 116 MB file, written whole after every Move (825 ms here), 8 s before the first
    sync or History after a relaunch, and 0.7 s for each hourly sync even in a warm process. Against the
    computer, the 2.9 MB file saves in 77 ms, but History takes 7 s to open cold. Both are far over the
    gate (a save over about 100 ms on the emulator, a file over about 5 MB at 3650): NOT ACCEPTABLE AS
    IS. The cap of 50 already cost 1.7 MB and about 73 ms a save.
  - Why: a finished Game keeps its whole wire log, replayed whenever it is first touched, in the same
    file as the Games being played, which is written whole on every entry. Warm sync grows faster than
    the Games (5.6, 111, 728 ms). Traced at 2000 Games: 87% of it is `Contacts.settle`, which runs in every
    save and every sync. Each finished Game is its own chain, and for each chain `settle` filters all
    Games twice and calls `graceOver`, `deadline` and `mayOffer`, which filter all Games again: n². A
    further 10% is the sync report's `before.game(id)`, a linear lookup per Game. Each save also
    reads and decodes the old file before writing the backup (`SaveFile.save`).
  - The fix, for the stacked PR:
    - Finished Games move out of `correspondence.json` into their own History file once nothing more
      can come (past the rematch window, its offer answered, or hidden), as a compact record: id, Seat,
      label, origin and chain, closedAt, Result, and the Moves as UCI. About 1 KB a Game, written when a
      Game finishes, never per Move, so a Move's save stays the size of the Games in play.
    - History's rows come from stored fields (date, Result, side, label, Level), not from a replay; a
      Game is replayed only when opened. The same for `games.json`: a small header beside each PGN.
    - `Contacts.settle` groups the Games by chain once; the sync report compares by a map. And the
      decode in `SaveFile.save`.
    - Re-run this benchmark: the gate is a save under 100 ms and a file under 5 MB at 3650 Games, on the
      emulator.

## Play in person: In-person Games, Facing, Takeback and History (owner and backlog coordinator, 2026-12-12)
- PV98 RULING (owner, 2026-12-08 grilling, settled through the backlog coordinator 2026-12-12; AMENDS
  the couch-mode grilling's Q2, Q4, Q9, Q11 and Q15): two people can play one Game on one phone.
  Home's row is "Play in person", after Play the computer: Puzzles, Play the computer, Play in person,
  Play online, History, Beta feedback (beta only), Settings. The grilling's "What's new*" row moved
  into Settings with PV75. The domain term is **In-person Game** (CONTEXT.md). "IRL" is dropped, after
  a blind three-model review found it internet slang.
  - It has no clock, no colour choice (White moves first), no names, no Level, no Game Hint and no
    Seat. It is never rated, never online and never in the Public Log, and it opens no connection.
  - It has its own save file, `in-person.json`, with one Game in progress and its own cap of 50
    finished Games (D6: one file per mode; W5: each kind keeps its own cap). So an In-person Game
    never replaces the Game against the computer, and both can be resumed. Starting a new one files
    the Game in progress as unfinished with one tap, as LD4 does. #146 (PV97) lifts the cap of 50
    with the others, because the owner's goal is that History keeps every Game, so `in-person.json`
    falls under #146's compaction and size gate.
  - Its record has only the Game, its Takebacks and its date: no user Side, Level, seed or evals. PGN:
    Event "Game in person", White "White", Black "Black", the `Takebacks` tag, no `Level`.
  - No Gyroscope mode. Light's SDK has no sensor API, neither v0.4.2 (what Light's builder used for
    0.7.8, RELEASING.md) nor v0.4.4 (our pin and upstream's newest tag), and its plugin refuses
    `getSystemService(`. The grilling's sensor rulings (Q2's third mode, Q11, Q15) wait for a Light
    API. No route around the SDK is used.
  - Names (the grilling's Q18, "Rename later") are not in this build.
  Why: a quiet Game across a table is the oldest way to play, and the phone should not need a
  network, an account or a second phone for it.
- PV99 RULING (owner, grilling Q12-Q14, and the owner on the open Pass question, 2026-12-12, through
  the backlog coordinator: "ship both with a"): the board's **Facing** has three values. It is chosen
  on the new-game page, remembered for the next Game, and changeable in the Menu. It is UI state in
  `in-person.json`, never recorded with the Game.
  - "Pass", the default: the phone is handed over. After each Move the Side to move is at the bottom,
    as Flip board draws it, pieces upright.
  - "Across the table": the phone lies between the players. White is at the bottom, and while Black
    is to move the whole board drawing, pieces included, is turned 180 degrees for the player across.
    Light's bars stay put (grilling Q10). The IRL probe found touch lands on the right square on the
    LP3 with the board turned. The name is the main coordinator's; the owner may change it.
  - "Fixed": the board stays where it is, and the Menu's Flip board turns it. This flip is the
    In-person Game's own; the computer's (D10) is not shared.
  - Pass and Across the table read the Side to move from the latest Position, so Review stepping back
    never turns the board. Switching to Fixed keeps the board as it is drawn at that moment.
  - One function decides how the board is drawn for a Facing. A save file from before Across the
    table (Pass or Fixed) reads as it was, and an unknown value reads as Pass.
  Why: a phone handed over and a phone on the table are both how two people play one phone; Fixed
  serves two players who would rather read one board.
- PV99 AMENDMENT, OWNER RULING (owner, voice memos 20261217-082023, 20261217-082206 and
  20261217-082301 on the 0.7.9 preview, 2026-12-17, through the coordinator; AMENDS PV99's new-game row
  and Menu row): the owner was "perplexed on what board pass means" and asked for "a better
  descriptor", asked "Why is across the table flipping the board?", and found that cycling the Menu's
  Board row to Fixed put Flip board above it, so the next tap landed on Flip board ("the board fixed
  pass flip could be something that doesn't move"). Contradictions: PV99 named three Facings but never
  said what each does, and its Menu row moved under the finger.
  - The new-game page shows the three Facings as rows, each with one line saying what it does
    ("Pass the phone after a Move.", "Lay the phone between you. The board turns to each player.",
    "Flip board in the Menu turns it."), worded to fit one screen above Start game even with the note
    that replaces a Game in progress (1, 2 and 1 lines; longer drafts scrolled). The chosen one is
    marked as the computer's new-game choices are: its name underlined, the others lightened.
  - The Menu's Board row opens the same list on its own page instead of cycling. A tap there sets the
    Facing and the page stays; Back shows the Menu with the new Facing.
  - Flip board (Fixed only) sits below the Board row, so nothing moves under the finger.
  - Across the table draws as PV99 says; a redesign is a separate owner question.
  - Code: `UiCopy.facingNote`, `FacingChoices`, `MenuPage.IN_PERSON_FACING`, `InPersonMenu.of`. Tests:
    `MenuTest`, `FacingPagesFitTest`.
  Why: a choice the player can't read is no choice, and a row that moves under the finger takes the
  next tap somewhere else.
- PV99 SECOND AMENDMENT, OWNER RULING (owner, on the same memos 20261217-082023 and 20261217-082206,
  2026-12-17, through the coordinator; AMENDS the PV99 amendment's names and notes): the trouble is the
  names, which should say what you do with the phone. "Across the table" covered two motions: turning
  the phone around, which is Pass, and sliding it across without turning it, which is Across.
  Contradiction: a name that fits two motions can't tell the players which Facing they want.
  - The Facings are "Pass to the next player" (`Facing.PASS`), "Slide it across" (`Facing.ACROSS`) and
    "Keep it still" (`Facing.FIXED`), in UI copy only. The coordinator's first name for PASS, "Turn it
    around", went to the owner on the preview, who renamed it "pass to next player" (2026-12-18; "the"
    added for the sentence). The enum and `in-person.json` keep PASS, ACROSS and FIXED,
    so saved Facings read as before.
  - The notes say what the board does, since the name now says what the players do: "Your pieces are
    at the bottom.", "The pieces turn to face the player to move." (from the fourth amendment) and "Flip
    board in the Menu turns it." The owner's drafts ran 3, 4 and 2 lines; over a Game in progress the page has room for
    4 note lines above Start game (`FacingPagesFitTest`), so each keeps the draft's board sentence and
    drops the motion sentence the name now carries (1, 2 and 1 lines).
  - The replace note under them is set in the notes' closer lines (`NoticeLine`), not a `MenuLine`'s
    looser ones, which read as a spacing slip under the Facings (coordinator, on the preview).
  - Code: `UiCopy.facingName`, `UiCopy.facingNote`. Tests: `StripFitTest`, `MenuTest`,
    `FacingPagesFitTest`.
  Why: the players choose by what they will do with the phone, so the name says that, and the note
  says what the board does in answer.
- PV99 THIRD AMENDMENT, COORDINATOR RULING FOR THE OWNER TO REVIEW (owner memo 20261217-082206, "Why
  is across the table flipping the board?", and the owner's report on the 66b5522 preview, 2026-12-18,
  through the coordinator; AMENDS PV99's Across and the first amendment's "Across the table draws as
  PV99 says"): turning the whole drawing 180 degrees while Black is to move put Black's pieces at the
  physical bottom, the White end, so Black had to reach over White's pieces. Contradiction: a Facing
  for a phone that lies still between the players moved the board under them.
  - Slide it across never moves the board. White is at the physical bottom whoever is to move. White's
    pieces are upright, and Black's are each drawn turned 180 degrees on their own squares, so they
    face Black at the top. Nothing changes between Moves.
  - The squares stay put, so touch maps as for any board with White at the bottom. The lifted piece
    of a drag shows one square beyond the finger as its player sees it: above for White, below for
    Black. Black's promotion picker shows its pieces upside down too.
  - The edge labels stay as White reads them, for now.
  - Switching to Keep it still from Slide it across keeps White at the bottom.
  - Note: "Each player's pieces face them."
  - Code: `FacingView.upsideDown`, `Facing.view`, `PositionView`'s `upsideDown`. Tests:
    `InPersonFlowTest`.
  Why: two people across a table each read their own pieces from their own side, and a board that
  never moves never makes either of them reach across.
- PV99 FOURTH AMENDMENT, OWNER RULING (owner, on a top-down mock of the Facings, 2026-12-21, through the
  coordinator; AMENDS the third amendment's pieces and note): with each Side's pieces always facing
  their own player, it "looks very odd when viewing the opponent's pieces during their turn".
  Contradiction: the player to move reads the whole Position, and half of it was upside down.
  - In Slide it across every piece faces the player to move: upright while White is to move, each turned
    180 degrees on its own square while Black is. They turn as the Move is played or taken back.
  - The board and squares still never move, White at the physical bottom, so touch maps as before, and
    the edge labels stay as White reads them.
  - The lifted piece of a drag and the promotion picker face the Side to move, as the other pieces do.
  - Review stepping back keeps the latest Position's Side to move, as PV99 says for the board.
  - Note: "The pieces turn to face the player to move."
  - Code: `FacingView.upsideDown` and `PositionView`'s `upsideDown` are now true or false for every
    piece, no longer a Side. Tests: `InPersonFlowTest`, `FacingPagesFitTest`.
  Why: the player to move is the one who has to read the board, all of it.
- PV99 FIFTH AMENDMENT, OWNER RULING (owner, 2026-12-21, through the coordinator, after the
  whole-screen probe; AMENDS PV99's three Facings and the earlier amendments' names, notes and Menu rows;
  SUPERSEDES the third and fourth amendments' drawing of Slide it across): turning pieces on a still
  board left the status, the buttons, the Menu and the edge labels upside down for Black.
  Contradiction: a screen that faces the player to move only in part.
  - There are two Facings. "Keep it still" (`Facing.FIXED`) and the In-person Menu's Flip board are
    removed. A saved FIXED reads as PASS, as any unknown Facing does, and `flipped` is ignored. The
    computer's Flip board (D10) stays.
  - PASS is "Hand it over", noted "Your pieces are at the bottom." ACROSS stays "Slide it across", noted
    "The screen rotates to face the player to move." (owner, 2026-12-25; first "turns"). The Menu row reads "Phone · <name>" and opens the
    page titled "Phone".
  - Slide it across turns the whole screen 180 degrees while Black is to move, Light's bars included, and
    draws the board as Hand it over does. It is one `graphicsLayer` at the root of our screen. Light's
    plugin refuses `requestedOrientation`.
  - The board is centred in the app area for both Sides to move, so no square moves on the glass. On
    lp3-b the app window is the full 1080 x 1240 px, as on the emulator (measured 2026-12-21), so the
    board's top is at 152 px, 50.67 dp: 10.67 dp below the 40 dp top bar.
  - The board, the Menu and every page under it (Phone, Moves, New game) follow the Side to move in the
    latest Position, so Back from a page to the Menu stays turned, and Review and Moves never turn
    anything. Home and every page outside the Game is upright; the board opened again on Black's Move is
    turned.
  - The screen is upright for a new Game, at once on switching to Hand it over, and once the Game ends
    (checkmate, stalemate, resignation or draw), with White at the bottom. A Takeback follows the new Side
    to move, also when it reopens an ended Game.
  - While the screen is turned the wheel's directions swap, so back in Review feels the same to both
    players. On the Menu's pages the wheel stays LightOS's, for brightness (PV80).
  - Code: `Facing.view`, `FacingView.turned`, `Modifier.turned`, `MenuPage.turned`, `Wheel.turned`,
    `BarLayout.centredBoardTop`. Tests: `InPersonFlowTest`, `MenuTest`, `ReviewTest`, `StripFitTest`,
    `FacingPagesFitTest`.
  Why: the player to move reads and touches the whole screen, not only the pieces.
- PV100 RULING (owner, grilling Q5, Q6 and Q4; backlog coordinator 2026-12-12; EXTENDS X1 and B5 to
  In-person Games):
  - Takeback takes back one Move, whichever Side played it, from the action row, with no asking. It
    is allowed while the Game goes on, and at a Result a Move made (checkmate, stalemate, an automatic
    draw), as X1 allows against the computer. It is not allowed after a resignation or an agreed draw.
    It is counted in the `Takebacks` tag.
  - The Menu's "Agree to a draw" ends the Game at once with one tap: the Side to move offers and the
    other accepts, so the Result is a draw by agreement. Resign resigns the Side to move, with B5's
    second tap. The rules core is unchanged.
  - The status and the Result name Sides, not "you": "White to move", "Black resigned", "White won by
    checkmate", "Draw agreed".
  - History lists finished In-person Games with "In person" where the Level goes, newest first among
    the other kinds: "2026.12.12 · In person · White won" (Black won, Draw, Unfinished). Review opens
    with White at the bottom.
  Why: two people at one table can settle a slip by talking, so neither a takeback nor a draw needs
  the phone's permission; a resignation is the one end that must not happen by accident.

## Stopped Games: Remove game, removed 48 h after the stop (owner, 2026-12-12)
- PV101 OWNER RULING (owner, 2026-12-12, through the backlog coordinator, with mocks the owner
  approved; folds in backlog item 20, a bug on main since #144; AMENDS PV96's Hide game and W13's
  deleted Game): Hide game was offered on every stopped Game, a Game stopped as "Update Chess"
  (NEEDS_UPDATE, E9) included. That is the one stop that clears: a Tool of another version lifts it when
  it opens (V6). The Game was then live again but still hidden: off Play online, in no slot, its
  opponent's Moves never shown. Every other stop (OUT_OF_SYNC, GONE, SEAT_LOST, CANCELLED) is final:
  nothing on the phone clears it. A Stopped Game here is one stopped before its end; a finished Game
  that stops later (ChessFax deletes it after 30 days) stays under PV96: Hide game, History keeps it,
  and it has no countdown and is never removed (main coordinator, 2026-12-12).
  - The Play online row is unchanged ("ABCD · Out of sync", "ABCD · Game deleted", ...).
  - A Game that can never continue holds no slot (main coordinator, 2026-12-12; AMENDS V13's "a stopped
    Game counts until the user forgets it"). Of the stopped Games, only "Update Chess" counts toward the
    cap of five; Out of Sync and a lost Seat no longer do, so they never block a new Game for their 48 h.
    Deleted and cancelled Games held none already (W13, PV81).
  - The Game's Menu: the reason line, then, for every stop but "Update Chess", the owner's countdown
    "Removed in 48h." in Time Left's units. The owner picked the phrase, and 48h was an example (main
    coordinator, 2026-12-12): `UiCopy.timeLeft` gives "Removed in 2d." when it has just stopped, then
    "Removed in 47h." down to minutes, from `Halt.stoppedAt`, in Relay time. A stop
    saved before that field counts from when this version first loads it, saved at once, so a relaunch
    never restarts the clock.
  - "Remove game" / "Tap again to remove", with "Removes it from Chess now." under the second tap,
    replaces Hide game on a Stopped Game: it deletes the Game at once (`Correspondence.remove`). A
    Stopped Game not removed is deleted by itself 48 h after it stopped (`STOPPED_KEPT_MS`): gone from
    the list at once, and from the file at the next launch or sync. A Stopped Game is never in History,
    which lists finished Games only.
  - "Update Chess": no countdown, no Remove game, no Hide game, never deleted. When an update lifts the
    stop, the Game is no longer hidden, so a Game hidden before this fix comes back to Play online.
  - The owner's reason lines: GONE "ChessFax stopped keeping this game: it went 30 days without a
    move." (not "deleted": the Public Log never loses a Game); SEAT_LOST "This phone lost its seat in
    this game. It can't be played here again." The other lines are unchanged. Both new lines take
    three Menu lines; the others two (`StripFitTest`).
  - A Stopped Game that #144's Hide game already hid (hidden, stopped, not "Update Chess") stays
    hidden, off Play online, and is deleted 48 h after this version first loads it. It was never in
    History, so nothing the player sees changes.
  - Code: `Halt.stoppedAt`, `CorrespondenceGame.hideable`, `removable`, `leavesAt`, `STOPPED_KEPT_MS`,
    `Correspondence.remove` and its load, `games` and `syncAll`, `FriendMenu.of`, `FriendConfirm.REMOVE`,
    `UiCopy.removedIn`, `REMOVE_GAME`, `GAME_DELETED_ROW`, `SEAT_LOST_ROW`. Tests: `MenuTest` (each
    stop's lines, countdown or none, Remove game or none; a finished deleted Game keeps Hide game; the
    countdown is Time Left's), `StoppedGamesTest` (Remove game deletes at once and only a Stopped
    Game; the 48 h with a fake clock, across a relaunch; the first-seen start, hidden or not; never in
    History), `UpdateChessTest` (no Remove or Hide on "Update Chess", never deleted; a hidden one comes
    back when lifted, listed, in its slot, the opponent's Move shown), `StripFitTest`.
  Why: a Game that can go on must never be out of sight, and one that can't should not linger: the
  player sees when it goes, and can send it sooner.
## The Unseen Move: the opponent's Move plays on the board (owner and main coordinator, 2026-12-13)
- PV103 OWNER RULING (owner, 2026-12-12, backlog item 14; decisions by the main coordinator,
  2026-12-13, reported to the owner, who may overrule; for the release after 0.7.9). The owner: "should
  we do that for all moves where a player is actually not there when the move plays ... they reopen the
  app or go back to the board, and it 'replays' that last move for them to see, beyond just the solid
  outline and dotted outline". Before this, an online board never slid the opponent's Move, watched or
  not: the new Position simply appeared.
  - The rule: when a board shows its latest Position and its last Move is the opponent's, a Move this
    phone's board hasn't drawn there yet (an Unseen Move, CONTEXT.md), the board holds the Position before
    it for 500 ms (`UnseenMove.HOLD_MS`, the owner may tune it), with the previous Move's marks, then
    slides the Move in over 250 ms and leaves the usual last-Move marks. Once per Move.
  - Where: `onScreenShow`, which light-sdk calls on opening the board, on its return from the Menu, on
    the Tool's return and on the screen coming back on (`LightActivity.onResume` calls
    `notifyWillShow`, the same in v0.4.2, which Light builds releases with, and v0.4.4, our pin: the
    three files are byte-identical). So a Move that arrived while the screen was off plays when it is
    back on (main: yes, the same rule).
  - Live: a Move that arrives while the board is on screen slides at once, 250 ms, with no hold (main:
    "the owner asked for the opponent's Move to be shown moving, and a jump while you watch is the same
    miss").
  - Kept: `correspondence.json`'s `animatedPly`, per Game the highest Ply its board has drawn at its
    latest Position; a Game leaving the file takes its entry with it (every save). A Game this build
    hasn't drawn yet (as after the update that brings this) replays only while its Unseen News (PV62)
    includes that Move (`NotificationData.moveGames`): a Move seen on the build before doesn't play
    again, even when an offer, a fax-number ask, a Result or a Reminder that came after it is unseen.
  - A Game the Move ended (checkmate, or a Result after it) plays that Move too, and its status shows
    the Result once the Move lands. The status is still spoken from the start: only its drawing is
    skipped, so TalkBack reads the same text with or without the hold. Not an alpha of 0: Compose leaves
    a node of alpha 0 out of accessibility (the emulator's tree lost "You lost by
    checkmate" mid-slide). The check ring of a
    checking Move waits for it to land too.
  - The wheel, a touch on the board or any of its buttons (the Menu and the arrow included) during the
    hold or the slide land it at the latest Position; it counts as seen and never plays again. The
    wheel only lands it. A Ply counts as seen only when the board shows it: the slide lands, the user
    cuts it, or the board shows its latest Position with nothing to play. A pause, the screen going
    off, or a page Chess opens over the board by itself (the fax-number ask) stops it unseen, and it
    plays again when the board shows (amended 2026-12-25, after #152's second review).
  - One state machine per board holds it (`UnseenMoves`: none, holding, sliding, landed), derived from
    the latest Move, the Ply drawn, Review and whether the board is visible; the board draws only what
    it says, and its input asks it first. Play the computer's live reply slides through it too.
  - Nothing plays in Review, nor over a Move of the user's not yet stored (PV43). A Move that arrives
    during Review counts as seen as it arrives: leaving Review shows it where it landed, and it never
    plays later, even if the board is left in Review.
  - With the phone's animations off (animator duration scale 0): no hold and no slide, the board is at
    the latest Position at once.
  - The hold counts from when the window has focus, so a return to Chess doesn't spend it while the
    window comes in. On a return, the phone usually learns the Move from the sync the board starts
    itself: that Move arrives on a watched board and slides with no hold, after the old Position has
    shown for the sync's time (emulator, light-sdk v0.4.2 build). The hold plays when the phone already
    held the Move: the background job, or the Play online list's sync before the board opens.
  - Found with it on the emulator and shipped on its own in 0.7.9 (#154): a slide's first frame draws its
    piece at its start; before, the landed Position showed for one frame before every slide.
  - Play the computer: it slides its reply live (F11), and stops thinking when the board leaves or the
    Tool pauses (B6). The one reply that lands unseen is the one under its own Menu (contradiction 3: it
    thinks behind it): that reply plays the same way when the board shows again, and only then: nothing
    slides under the Menu. Kept in memory only.
  - Not affected: Puzzles (the setup Move already slides, A5), In-person Games (both players are there),
    Games Review.
  - Code: `board/UnseenMove.kt` (`UnseenMoves`, the state machine; `UnseenMove`, `LatestMove`,
    `UnseenMoveClock`), `FriendGameViewModel` and `GameViewModel` (`arrived`, `moved`, `cut`),
    `FriendOwner.animatedPly` and `animated` (in memory at once, then `Correspondence.animated` to
    `CorrespondenceData.animatedPly`), `GameOwner.drawnPly` and `drew` (in memory, per Game seed),
    `FriendOwner.unseen`, `BoardTopBar`'s `quiet`. Tests: `UnseenMovesTest`, `UnseenMoveOnlineTest`,
    `GameOwnerTest`.
  - The Ply drawn is unknown until the board's first loaded state, which seeds it without playing
    (from the owner's Ply, else one short of the latest only while the Unseen News includes that Move, else the latest; a new
    Game in the same board starts at Ply 0). The owner keeps it in memory at once and the file catches
    up, so a reopen during a slow sync knows it (amended 2026-12-25, after #152's third review).

## History in its own files, behind the gate (backlog coordinator, 2026-12-12)
- PV97 RULING (main coordinator's decision SPLIT on PV96's follow-up, 2026-12-12; the owner's goal
  "History keeps ALL Games"; AMENDS W5, B7 and PV96: where finished Games are kept, and that all of them are):
  a finished Game leaves the file written on every Move once nothing more can happen to it, into a
  History file that is written only when a Game finishes. History's rows come from that file's stored
  fields; a Game is replayed, or its PGN read, only when it is opened.
  - Online: once a Game's chain is settled (every Game of it finished, its deadline and the Contact
    exchange's grace past, no entry waiting, no key held, no read for a rematch, no Seat of it being
    taken), `Correspondence` writes each Game of the chain to `history.json` as a `HistoryRecord`
    (kind, id, Seat side, label, origin, chain, startedAt, endedAt, winner, and the Game's events: a
    Move as UCI, anything else as `<kind>:<side>`; about 700 bytes, against about 30 KB as a
    `CorrespondenceGame`), then saves `correspondence.json` without it. A chain moves whole.
  - Against the computer: `GameOwner` writes every finished Game but the newest (X1's Takeback can
    reopen that one) to `history-computer.json` as a `PgnRecord` (kind, id = the PGN's SHA-256, date,
    side, winner, unfinished, Level, PGN), then saves `games.json` without it.
  - In person (PV98): `InPersonOwner` does the same with `history-in-person.json` and `in-person.json`
    (the same `PgnRecord`, kind `inPerson`, no side), keeping the newest for PV100's Takeback at the
    Result. Its row is built from the stored fields, by colour, and its Review opens with White at the
    bottom and words the Result by Side, as before.
  - History's file is written first. A stop between the two saves leaves a Game in both, which is
    History's (the live copy goes at the next start or move); it is never in neither. Two Games
    against the computer with byte-identical PGNs (same date, Moves, Level, takebacks, hints, and no
    seed) are one record.
  - Migration: at the first start, today's settled online Games and all but the newest finished Game
    against the computer move. An older Chess reads none of the new files: it shows a shorter History
    and loses nothing.
  - `Contacts.settle`, which every save and every sync runs, looks Games up by chain and by id (lazy
    indexes on `CorrespondenceData`), in time linear in the Games; it was quadratic (PV96 follow-up).
  - No cap: every finished Game is kept, in every file (`correspondence.json`'s cap of 50, PV96, and
    B7's in `games.json` are gone). The caps lifted together once the gate below passed on an emulator.
  - Stopped Games (never in History) are unchanged here: decided in PV101, built in item 20's PR.
  - The gate on the JVM (`mise run bench-history-jvm`, `HistoryBench`; Apple M3 Pro, JDK 17; 2 warm-up
    runs, then the median of 15). Each source at the size given, so 3650 is 10,950 Games in History.
    The files are written whole, past the caps.

    | Games per source | online file | computer file | in-person file | a Move's save (online, computer) | save at a finish (slowest file) | History open, cold | opening one Game | syncAll, cold |
    |---|---|---|---|---|---|---|---|---|
    | 500 | 0.35 MB | 0.48 MB | 0.48 MB | 1.0 ms, 0.4 ms | 5.4 ms | 8.6 ms | 0.3 ms | 5.0 ms |
    | 2000 | 1.4 MB | 1.9 MB | 1.9 MB | 1.0 ms, 0.4 ms | 10.9 ms | 17.7 ms | 0.8 ms | 6.9 ms |
    | 3650 | 2.6 MB | 3.5 MB | 3.5 MB | 0.9 ms, 0.5 ms | 20.3 ms | 26.8 ms | 0.5 ms | 9.3 ms |

    Before (PV96 follow-up, online Games at 3650): a 116 MB file, 825 ms a Move, 8.2 s for History cold,
    8.7 s for a cold sync.
    A Move's save no longer grows with History. `syncAll` runs against a Relay that never answers (one
    batched read of the live Games, refused), so it measures the phone's own work. Every file is under
    5 MB at 3650.
  - The gate on an emulator (`mise run bench-history`, LightPhone3-chess on an Apple M3 Pro, 2026-12-13;
    2 warm-ups, then 10 runs; median, P90 in brackets), and the LP3 by extrapolation:

    | Games per source | a Move's save (online, computer) | save at a finish (slowest file) | History open, cold | opening one Game | syncAll, cold |
    |---|---|---|---|---|---|
    | 500 | 4.3, 1.8 ms | 8.3 ms | 22 ms | 1.4 ms | 12.5 ms |
    | 2000 | 3.7, 1.7 ms | 24.7 ms | 52 ms | 2.2 ms | 20.7 ms |
    | 3650 | 3.6 (5.0), 2.1 (3.1) ms | 51.5 (63.7) ms | 85 (86) ms | 1.5 ms | 28 (29) ms |
    | 3650, LP3 (x3.2) | 12, 7 ms | 165 (204) ms | 270 (276) ms | 5 ms | 91 (92) ms |

    The LP3 row multiplies the emulator's by 3.2: the engine suite on the same emulator in the same
    session searched 1.79M nodes per second (P50; depth 14 in 223 ms) against the LP3's 558K (693 ms),
    a ratio of 3.2 by speed and 3.1 by time. That ratio is CPU work. Saves also write to the LP3's flash,
    which no run here measured; a guess of +70 ms for the largest file (3.5 MB at about 50 MB/s) keeps a
    save at a finish under 300 ms, once per Game, off the main thread.
  - Verdict: PASSES. At 3650 Games of each source on the LP3, History opens in about 270 ms and the
    hourly sync runs in about 90 ms (the aim: a few hundred ms); every save on the emulator is under the
    100 ms bar (64 ms at P90, at a finish); every file is under 5 MB (3.5 MB).
  - The Games page (`mise run bench-games-page`, `scripts/bench.sh -s games-page`; LightPhone3-chess,
    2026-12-13; 3650 Games of each source, 10,951 rows; a warm-up, then 10 runs; median, P90 in
    brackets): History opened from Home in a fresh process ("cold") and again straight after ("warm"),
    timed to the page's first frame. "Before" is the lazy page alone (head 8d7a0ef); "after" adds the
    kept merge and the Log code worked out on tap (#146's head 0833981).

    | Games page | merge | first frame | first frame on the LP3 (x3.2) |
    |---|---|---|---|
    | cold, before | 116 (125) ms | 135 (144) ms | about 430 ms |
    | warm, before | 104 (115) ms | 118 (132) ms | about 380 ms |
    | cold, after | 18 (20) ms | 35 (37) ms | about 110 ms |
    | warm, after | 0 ms (kept) | 16 (16) ms | about 50 ms |

    The warm merge is 0 because the last merge is kept while History's lists are the same. The cold
    drop is inferred, not profiled: before, every online row split its stored events and took a SHA-256
    for its Log code at open; the kept merge can't help a fresh process, and nothing else that run
    changed costs a fresh process more or less. Verdict: PASSES, about a tenth of a second on the LP3.
  - Code: `HistoryRecord`, `HistoryData`, `HistoryStore` (correspondence/History.kt),
    `Correspondence.compact`, `PgnRecord`, `PgnHistoryData`, `PgnHistoryStore` (games/PgnHistory.kt),
    `GameOwner.moveFinished`, `FinishedGames.merge`, `FinishedRow` (record built on first read),
    `CorrespondenceData.chain`. Tests: `HistoryCompactionTest`, `ComputerHistoryTest`,
    `CorrespondencePropertyTest` (each Game moved is the Relay's Game; finished Games never shrink, in
    either file), `HistoryBenchJvmTest`.
  Why: History is the player's record, and the owner wants all of it kept. Kept in the file every Move
  rewrites, it cost a heavy player a 116 MB rewrite per Move; kept apart, as only the rows need it,
  it costs nothing per Move and tens of milliseconds to open.

## Contacts by Diffie-Hellman (protocol v3.2; coordinator defaults, 2026-12-08; owner may override)
- PV70 RULING (coordinator default, 2026-12-08; owner may override; AMENDS PV10 and PV21 for this
  phone; chessfax/protocol `protocol.md` "v3.2", tag v3.2.0-rc.1): a Contact's secret comes from an
  ECDH exchange on P-256, not from two halves. Each Seat that offers sends a fresh Contact key (SEC1
  uncompressed, 87 base64url characters) in its `contactOffer`; the secret is HKDF-SHA256 of the
  shared X coordinate `z` (32 bytes, no salt, info `chessfax-contact-3.2.<lower key>.<higher key>`,
  the keys compared as ASCII). The Contact Invite ids, id(n), are PV21's, from this secret. On the
  Tool:
  1. Crypto on the platform's JCA only (`EC` secp256r1, `ECDH`, `HmacSHA256`), no Bouncy Castle and
     no new dependency. The phone checks the other Seat's key itself: canonical form, X and Y below p,
     on the curve, not its own (`ContactCrypto.parse`). Held to every vector of
     `contacts-v3.2.json`, from both Seats.
  2. The key pair is saved with the Contact Offer, before the first send, in `correspondence.json`
     in `no_backup` with the seat secrets (C3, F10); a retry sends the same key. The other Seat's key
     is saved on first read, in the save that records the entry, while this phone could still use
     it. The log keeps no Contact key. Holding both keys, with its own offer stored, the phone makes
     the Contact and deletes both keys in one save. A refused key deletes this Seat's private key at
     once. `contact_already_offered` makes no Contact from that Game. A `400` (a Relay before 3.2)
     is an offer not sent: the key pair goes and the player may offer again.
  3. One offer per chain (a Game and its rematches), by Origin: an Invite Code's first Game offers
     once started, by itself; its rematches don't. After Find an opponent only on "Play again
     sometime". Never in a Game from a Contact Invite or its rematches. A Game saved before Contacts
     has Origin unknown: it never offers by itself, and its player may offer on a tap (no Contact
     Invite existed before, so it can't be one's). A chain that offered is remembered after its Game
     is dropped, and a rematch Seat being taken keeps its old Game's origin and chain. A code's first
     Game decides its automatic offer once, in the save that first finds it started, and records it:
     turning the automatic offer on later never offers in a Game already started. It ships off
     (`Correspondence`'s default) until the screens do.
     Within a chain, this Seat's stored offer pairs with the other Seat's key wherever each sits (an
     offer in the first Game, the answer in a rematch): one Contact per chain, and both phones get
     the same secret since it depends only on the two keys. "Play again sometime" shows the other
     Seat's offer in every Game of the chain. A phone that has not offered sees that offer only while
     it still reads the Game holding it, which for a finished Game is the rematch window; its tap still
     works later, since its append gets `seq_conflict` and the read that follows brings the other key.
  4. A Contact offer is the Pending Entry only while no other entry waits, and yields to any the
     player makes (a Move, a resignation, a rematch, the phone's `timeResult`), which go first. It
     never hides "Your move".
  5. Each sync reads each Contact's id(n), except while this phone's own invite is there. A found
     invite starts a Game only on the player's yes, redeemed with a seat secret saved first (W9);
     `n` moves in the save that stores the Game started through id(n), on both phones. The opener's
     seat secret is saved before the open (W9). If the other phone opened id(n) first
     (`invite_used`), its invite shows instead.
  6. Deleting a Contact deletes its secret and `n` and cancels this phone's open invite; an open
     still unanswered is sent first, and with no answer nothing is deleted. The other phone is never
     told.
  7. A Game's offer lapses (both keys deleted) when the Relay deleted it or its Seat is lost, or when
     the phone drops it. An offer stored and waiting for the other Seat's key keeps its Game read,
     however long ago it ended, and so does any offer in the log until a read has been sent with
     `since` at or past it, so that the Relay forgets both keys. The other Seat's key goes as soon
     as its chain can make no Contact (one made, or no key pair of this Seat's and no Game that may
     still offer). An offer forgotten before it was read, or an old client's half, deletes this
     Seat's key pair at once, and an offer of this Seat's still unsent is not sent. A stopped Contact
     Invite still waiting is cancelled at the next sync, so its Contact can read and open id(n) again;
     if the other phone took it, the read that follows starts it and moves `n`.
  8. Games whose chain began with a Contact Invite are marked never rated (`Origin.CONTACT`,
     `CorrespondenceGame.mayBeRated`); there is no online rating yet.
  Implementer's choices: every save runs `Contacts.settle`, which makes each rule above a function
  of the file, so a save interrupted anywhere is finished by the next one; an auto offer to a Relay
  before 3.2 shows no notice (the Game's Play again shows it can be offered again).
  Why: from what the Relay stores, two public keys, it can't compute the secret, then or later
  (protocol.md "What the Relay can and cannot learn (v3.2)").
- Coordinator decision 6 (coordinator default, 2026-12-08; owner may override): the Contacts
  screens ("Play again sometime", the Contacts list, an invite and its answer) are designed with mocks
  and reviewed by the coordinator before they are built; until then the Tool has the core and the
  owner API only. Games between Contacts stay unrated.
- Owner rulings on the Contacts screens (2026-12-08, after the v2 mocks; AMENDS decision 6's
  "Play again sometime"): players "swap fax numbers"; a Contact is a fax number on screen, and the list
  is "Fax numbers". A finished board keeps only Rematch. Leaving a finished Find-an-opponent board with
  the back arrow asks "Swap fax numbers with 6RSV?" once ever for that Game; Home skips it; no pending
  row on Play online; the Game's Menu keeps "Swap fax numbers" any time later. The question pages'
  copy is the owner's (DESIGN.md "Fax numbers"). Code Games make no automatic offer until PV70.3 is
  ruled: both players say yes. No copy about ratings. Coordinator default (owner may override): the
  other phone hears of an ask by a notification and the Unseen News asterisk on that Game's row, and
  opening the Game, once, or its Menu row, asks the same question.
  Implementer's choices: a code's first Game gets the Menu row but never the ask on leaving (core
  `mayOffer` allows it with the automatic offer off); the Menu row shows only once a Game is over;
  "Name them" names the Game, which the Contact takes when it is made; this phone's invite to a
  Contact shows on Fax numbers, not among Play online's Games; NO to an invite hides it on this phone
  (`Contact.declined`); a lapsed invite is said once on the Contact's page (`Contact.unanswered`);
  "First played" is the day the swap was made (`Contact.madeAt`); the phone that answered the ask gets
  no "said yes" news, since its own YES made the Contact.
  After the review (Opus and Sonnet, 2026-12-08), the implementer's fixes: the ask is recorded per
  chain (`CorrespondenceData.swapAsked`), so a chain asks once on leaving (the question opened from
  the Menu counts) and once on opening; a finished Game is read for the whole rematch window while
  its chain may still offer, whatever came of the rematch, and every Game of a chain is read while
  this phone's offer in it waits for the other key, so one phone can't make a Contact the other never
  makes; a first ask is open only within that window (`Contacts.playAgain`, `offerContact`), an answer
  any time; only a Contact's own page clears its asterisk (PV62); NO to an invite leaves "Mira's
  invite ends in 47h" in place of Invite until it ends; the Sent page reads its invite alone, on
  screen and awake only (PV28's rule); the list's note says "ChessFax never sees your fax numbers"
  (the Relay holds both offers of a Game, so "can't tell who you swap with" overstated v3.2).
  Not changed: the background job still runs only while a Game waits on the opponent (W7), so an
  idle phone hears of an ask, like a rematch offer, at its next sync, and an ask made late in the
  window can lapse unread.
  Coordinator ruling, 2026-12-08 (fix round 2; owner may override): one swap deadline for both phones,
  the rematch window of the chain's latest finished Game (`Contacts.deadline`; a rematch started
  before it moves it, one started after it doesn't). Before it, as above. From it, neither phone may
  ask or answer (`mayOffer`), so a late yes can't make a one-sided Contact; an offer saved and not yet
  stored is dropped, and the other phone's unanswered ask goes: its question, Menu row, asterisk and
  saved key. The asker reads for a grace of 24 hours more (`Contacts.SWAP_GRACE_MS`) to collect a yes
  sent just before the deadline; "Waiting for 6RSV to say yes" shows until the grace ends. Then the
  offer lapses per protocol.md "Expiry (v3.2)": once a read at or past the grace's end finds no key,
  its private key is deleted and the Game is read no more for it (a phone off through the whole grace
  reads once more, so a yes stored in time still pairs). The coordinator asked for the Menu row back
  after the window; it is not offered, because the chain can't ask again: the Relay keeps one
  `contactOffer` per Seat per Game (`409 contact_already_offered`) and the phone one offer per chain,
  and a first ask after the window is refused by the rule above. The Menu shows no swap row for that
  chain and no line about it: the asker is never told whether the other player said no or never saw
  the ask.
- Coordinator decision 7 (coordinator default, 2026-12-08; owner may override): new protocol
  requests and fields ship as additive minors (3.1, 3.2, ...): no new major, path or pin, and a phone
  of an older minor keeps working.

## Fax numbers behind the beta switch (owner, 2026-12-08)
- PV79 RULING (owner, 2026-12-08, spec "a beta channel, Beta feedback and fax numbers", section 4 and
  its "Decided" list; AMENDS PV70, PV70.3 and the owner rulings on the Contacts screens): fax numbers
  ship as a beta feature, behind the beta switch (PV76, `BetaFeature.FAX_NUMBERS`), in the design of
  the hybrid storyboard. Contradiction: PV70's screens were to land for everyone, with Contacts read
  on every sync; the owner wants real players to try them first, and a release with beta off must not
  change what a phone sends.
  1. Off (the default, and every phone outside the beta): the phone sends exactly what it sent before
     Contacts. No Contact Offer is a Pending Entry or sent (one saved stays saved), no Contact Invite
     is read, opened or redeemed, this phone's own open Contact Invite is not read, no finished Game is read longer for an
     exchange, and no fax-number news is recorded (news already shown is cleared). Play online keeps "Share or enter a code" and shows no Fax numbers, ask or Menu row.
     `Correspondence(faxNumbers = ...)` asks the switch at each use. Test: `BetaOffWireTest` compares
     every request of two phones (code Games, a declined and an accepted rematch, Find an opponent,
     syncs through the rematch window) with the requests the Chess before Contacts sent
     (`beta-off-wire.txt`, recorded from feat/beta 6bb367d with the same test).
  2. Turning beta off after Contacts exist hides them and stops their reads; the file keeps them, so
     turning it on again shows them and reads resume (`FaxNumbersTest`). A Game already started with a
     Contact goes on as any Game. Coordinator default (2026-12-09, after the code review; owner may
     override): off also withdraws what fax numbers have pending, once per time off (marked in the
     file, at the switch or else at the next sync: `Correspondence.withdrawFaxNumbers`), so nothing
     hidden holds or later adds a slot. This phone's
     waiting Contact Invites are cancelled on the Relay. An open or a yes saved without an answer may
     have reached the Relay (W9), so it is not dropped blind: an open is taken back by cancelling id(n)
     with its secret (gone or another phone's: it never landed); a yes by reading id(n) first (still
     open: it never landed, and goes; gone: the redeem is sent again with the same secret, and gets
     the Seat it already took or is refused). An open the other phone took first is sent again to get
     its Game, which is then read like any Game, beta or not. These cancels and reads are the only fax-number requests
     a phone with beta off sends, kept for the next sync if offline. Past the cap, a deferred open or
     yes is taken back the same way before it is sent. While an own
     invite waits, "Turn off beta features?" adds one line (coordinator addendum, same day): "Your invite to ABCD will
     be cancelled.", "Your invites to ABCD and EFGH will be cancelled.", or "Your 3 invites will be
     cancelled."; nothing with none. Also: a Contact Invite whose Seat was lost holds no slot and its
     row opens the Game's Menu with Forget game, and an open the Relay answers at an unknown version is
     cancelled at once (the player sees "Update Chess"), so it is never read back as theirs. Code: `Correspondence.withdrawFaxNumbers`, `UiCopy.betaOffCancels`, `FaxNumbers.withdrawnBy`.
     Tests: `FaxNumbersTest`, `BetaOffWireTest` (a phone turned off after an exchange sends only the
     withdrawal's cancel and read, and no other fax-number request), `OnlineListTest`.
  3. On: Play online's right corner is FAX # (below); its rows are each Contact's invite, then the Games. Fax
     numbers starts with "Add someone" (Share or enter a code's page, retitled, with "Give them a code",
     "Enter their code" and "A code works once, for 48 hours. When they join, you exchange fax numbers
     and play your first game."), then the Contacts and the note, or "Nobody yet. Add someone you know, or
     exchange with an opponent after a game." with nobody yet.
  4. PV70.3 ruled: a code's first Game exchanges fax numbers by itself once it starts, with no question
     (adding them is the code's stated purpose); its rematches offer nothing. Turning beta on never
     offers in a code Game already started (its automatic offer is decided once, PV70.3's rule).
  5. Unchanged from PV70 and its rounds: the exchange after a Find an opponent Game, one exchange deadline
     per chain, Name them, the list, inviting, Forget, and no copy about ratings (Games between Contacts
     stay unrated). At the cap of five, Contacts stay rows that open; a refused invite says the
     Refusal's copy, "Five is the most at once" (PV77).
  6. Fax numbers get no What's new line while they are a beta feature.
  With Play online's bottom bar (PV77; owner, 2026-12-08, later) the right corner reads "FAX #", in
  the beta and after, spoken "Fax numbers" so TalkBack never says "number sign", and opens Fax
  numbers (no "Fax numbers" row); the empty state's line is "FAX # plays someone you know: add them
  once, then invite them anytime."; at five FAX # stays while FIND GAME goes. The cap counts a
  Contact Invite still being opened (`Correspondence.slotsUsed`).
  Coordinator, on the shots (2026-12-09): this phone's invite to a Contact is a row on Play online like
  an unused code, "Invite to Ben · Expires in 48h" ("· Saved · will send" while it is being sent), that
  opens its page with CANCEL, so "5 of 5" always shows five things; at five Play online says the
  owner's line, "Five is the most at once. Finish a game or cancel a code to start another." (the
  "Finish a game first. Your invite to $name counts as one." variant is gone), and Fax numbers shows
  that line in Add someone's place, then the list: nothing grey looks like a button. With fax numbers off, such an invite and a yes to one saved offline are
  hidden with their Contacts and take no slot (`Correspondence.games`, `.seats`). Code: `OnlineCorner.FAX`, `OnlineCorner.of`, `UiCopy.FAX_CORNER`.
  Test: `OnlineListTest`.
  Owner, 2026-12-08, later: players "exchange" fax numbers, never "swap", in every user-visible string
  (menus, the back arrow's question, notifications, help, empty states, CONTEXT.md, DESIGN.md);
  `FaxCopyTest` holds UiCopy to it. PV70's text above PV79 keeps its words as history. The rematch's
  "Sides swapped" is about colours and stays.

## Cancel game (owner, 2026-12-09)
- PV81 RULING (owner, 2026-12-09; protocol v3.5): "Either player can use it, it frees the slot for both,
  and neither gets a win or a loss." Contradiction: the cap of five (E7, PV77) held a Game in which
  White, the Opponent, never moved, and the only way to free that slot was to resign and take a loss.
  - Before White's first Move, a Game's Menu shows "Cancel game" to both players, with a second tap
    "Tap again to cancel". After the first Move it is gone, and Resign is the only way out.
  - A cancel ends the Game for both with no Result: no win, no loss, no draw. It is never in the Public
    Log (no Move, PV6), never rated, and not in History. The canceller's phone drops the Game; the
    Opponent's phone stops it as "Game cancelled", says "Your opponent cancelled this game before the
    first move. No one won or lost." as a lightened note in the Menu (only tappable rows are white;
    owner, on #120), and offers Forget game. Both phones free the slot at once
    (`Correspondence.slotsUsed`). Never the words "Game deleted" for a cancelled Game on this phone.
  - The cancel is saved before it is sent and sent again until the Relay answers (W9); the slot stays
    taken and no Move is taken until then.
  - A race with White's first Move: the Relay takes whichever comes first. A cancel that loses gets
    `409 move_played`, rolls back as a refused entry does (PV67), and the board says "Your opponent
    moved first" (one strip line; the Move on the board says the rest). A first Move that loses is never stored; that phone stops the
    Game as cancelled and says "Your opponent cancelled this game before your move arrived."
  - Cancel game shows only while the Relay's `/health` says `protocol` 3.5 or later, compared as a
    version (coordinator 2c4330, 2026-12-09, Addendum 3, REVERSES the earlier "no `/health` gate").
    The phone keeps the last answer (`CorrespondenceData.relayProtocol`, kept across a restart) and
    reads `/health` again on the usual sync while one of its Games could be cancelled. While no answer
    has come, the row is hidden. A Relay that rolls back below 3.5 hides it again, and the rated
    "You can cancel in" line goes with it. With the gate, this Chess may ship before the production
    Relay serves 3.5.
  - A cancel already saved when the Relay turns out older than 3.5 gets `404 not_found`: the Game
    stays, and the line is "ChessFax can't cancel yet".
  - A cancel waiting to send shows "Saved" on the board and on Play online, as a waiting Move does
    (`CorrespondenceGame.unsent`).
  - Rated Games (owner, 2026-12-09, via the coordinator): White, who moves first, can't cancel
    (`403 cancel_not_allowed`). Black can cancel once White has gone min(24 h, half the first-move
    time) without moving, counted from the Game's start: 12 h at 1 day per move, 24 h at 3 or 7 days.
    Before that the Relay answers `409 cancel_too_early` with `opensAt` (the start plus that wait), and
    the Menu shows a grey "You can cancel in 9h" (Time Left's one unit). Unrated Games keep the rule above. This Chess
    sends no rating note yet, so all its Games are unrated; it reads the Game's `rating` to apply the
    rule when they are.
  - Old phones (0.7.7 and before) see the cancel as a deleted Game, as protocol v3.5's "What an old
    phone sees" says.
  - Code: `Correspondence.cancelGame`, `CorrespondenceGame.cancelling`, `cancelOpensAt`, `canCancel`,
    `rated`, `HaltReason.CANCELLED`, `Halt.pendingDropped`, `FriendMenuEntry.CANCEL_GAME`,
    `Route.GAME_CANCEL`, `ErrorCode.MOVE_PLAYED`, `CANCEL_TOO_EARLY`, `CANCEL_NOT_ALLOWED`,
    `Correspondence.cancelServed`, `Protocol.atLeast`, `CorrespondenceGame.cancelLost`. Tests:
    `CancelGameTest`, `MenuTest`, `RequestsV3Test`.

## The invite page opens the board (owner, 2026-12-25)
- PV104 RULING (owner, 2026-12-25): "If someone joins while the invite screen is up, it should allow them
  to jump right in." AMENDS W6 and N6. The invite page was meant to open the board once the friend took the
  Seat, but nothing read the Relay while it stayed on screen. A friend who joined was seen only at the next
  sync (another screen, a resume, the background job), so the page kept waiting.
  - The invite page reads its invite alone every 15 seconds, by PV28's rule and as the Sent page does
    (PV79): on screen, the Tool in front, and 5 minutes from the last touch at most (contradiction 4). One read
    at a time: a slow one is not joined by the next, so Cancel waits for one at most. A rematch offer's invite page does the same.
  - Once the read finds the Game started, the board opens by itself, at the user's Move if they have White.
    Back from it goes to Play online.
  - A player who left the page is taken nowhere: the page's reads stop, and the Game is a row on Play online.
    An invite that ended meanwhile (48 hours) closes its page, as before.
    Under the invite's Menu the reads stop too; back on the page, it reads at once and opens the board.
  - An invite whose cancel waits to send isn't read by the page: the sync sends the cancel (V12).
  - No socket: U6 and ADR 0004 rule 2 stand, an invite opens none.
  - Code: `FriendViewModel.joined`, `poll`, `FriendOwner.readInvite`. Tests: `FriendOwnerTest`.

## The wheel's steps glide (owner, 2026-12-25)
- PV105 RULING (owner, 2026-12-25): "yes, add wheel animation". EXTENDS Z1 and F11 to Review, by the rules
  the Relay page's replay already follows (chessfax/relay PV102). Contradiction: a Move slides when it is
  played (A5, F11, Z1, PV103), but stepping over the same Move with the wheel jumped, and so did the phone
  next to chessfax.com, which glides.
  - A step of one Ply in Review glides the moved piece from its old square in 120 ms, ease-out (`Glide.MS`;
    PV102 has the reason for 120 ms). A step back runs it the other way. The rook glides too when the king
    castles: a played castling still slides the king alone (Z1).
  - A captured piece, en passant too, just goes or comes back. A promoted piece glides from the pawn's square.
  - A step within 120 ms of the last lands at once, and so does a jump of more than one Ply, so a fast
    scrub never waits. With the phone's animations off (animator duration scale 0) nothing glides.
  - Every step of Review counts, not the wheel's turns alone: a click, Latest or a tap on the board from
    one Ply back glides too, as on the Relay page.
  - Every board that takes the wheel (PV80): Puzzles, Play the computer, Play in person (turned too, PV99),
    Play online, Games Review and How to play.
  - An Unseen Move (PV103) stays with `UnseenMoves`: the wheel lands it there and that press steps nowhere, so
    nothing glides. The Glide follows the Ply Review is at, never the Ply drawn, so a hold isn't a step.
    A Move played, taken back or arriving is not a step either.
  - A board draws one source of motion, `BoardSlides`: the played Move's or the step's. A played Move the
    board has moved on from, by a step or by the next Move, never slides again: its owner holds it for up to
    half a second, and a quick step or a click back to the latest Position used to play it twice.
    Nor does it slide before the board has its Move: the owners publish the Move first, and `BoardSlides` waits
    for it (a wrong Move going home, PD1, waits for it to be off the board).
  - A moving piece is drawn over the others, a played Move's slide included: before, a knight could pass
    under a piece. The check ring waits for a Glide to land, as for a slide.
  - Code: `board/Glide.kt` (`glides`, `BoardSlides`, `rememberSlide`), `PositionView`'s `motion`, one
    `Slide`: a `Motion` or a `Glide`, never both. Tests: `GlideTest`.
