# Ledger

## Release 0.8.0, 2026-12-25 (versionCode 21; draft release PR #158, branch release/0.7.9; not tagged, not submitted)

The owner named it 0.8.0, not 0.7.9 (2026-12-25). Since v0.7.8 it carries: Play in person (PR 147, 148)
with its two Facings, Hand it over and Slide it across, which turns the whole screen (PR 165; PV98-PV100),
History keeping every finished Game (PR 146, 150, 153, 155; PV97), Stopped Games' Remove game and "Removed
in ..." (PR 149; PV101), a declined rematch saying so and Hide game (PR 144; PV96), a slide's first frame
drawn at its start (PR 154), the domain pass (PR 151), release-check fixes (PR 159, 163, 164), the
opponent's Move playing on the board, live or Unseen (PR 152; PV103), the invite page opening the board
when the friend joins (PR 166; PV104), and the wheel's steps gliding the pieces (PR 167; PV105).
`docs/release-notes/0.8.0.md` has the owner's three lines (252 characters). `OnlinePagesFitTest`'s proxy
wraps them to 11 lines, one more than a screen; the emulator draws 8 with room, so the test pins 0.8.0's
measured 8, as the notice test pins its 11, and checks the proxy never counts fewer. versionCode 21: 0.7.8
is 20, and 0.7.9 was never tagged. light-sdk moves from v0.4.4 to v0.4.8, Light's newest tag: v0.4.6
declares `android:configChanges` on LightActivity (light-sdk #421), v0.4.7 adds Bluetooth settings, v0.4.5
and v0.4.8 change audio, which Chess doesn't play. No allowlist, permission or SDK level changed.
The owner added #152 on 2026-12-25 after trying it on lp3-b; the release was rebased on main 6cc3968.

## The wheel's steps glide the pieces, 2026-12-25 (decision log PV105; branch feat/wheel-glide, for 0.8.0)

A one-Ply step of Review glides the moved piece in 120 ms on every board that takes the wheel, by the rules
of the Relay page's replay (chessfax/relay PV102). `board/Glide.kt`; tests in `GlideTest`.

## The invite page opens the board when the friend joins, 2026-12-25 (decision log PV104; branch fix/invite-join, for 0.8.0)

The owner stayed on the Invite Code and never saw the friend join: nothing read the Relay while the page was up.
It now reads its invite every 15 s by PV28's rule, and the board opens. Seen on staging with a script as the
friend: before, still "Expires in 48h" after 25 s; after, the board opens within one read. Open, all older than
this change: a friend who joins and cancels between two reads leaves the page saying "Rematch sent"; a declined
rematch shows there only after a full sync; the Ticket's and the Sent page's reads can still queue on a slow network.

## The opponent's Move plays on the board, 2026-12-13, redesigned 2026-12-25 (decision log PV103; backlog 14; draft PR #152, branch feat/replay-missed-move)

An online board now slides the opponent's Move in (250 ms) when it arrives while watched, and plays an
Unseen Move (CONTEXT.md) when the board shows: the Position before it holds 500 ms, then the slide. Once
per Move, kept per Game in `correspondence.json`'s `animatedPly`; after the update, a Game not drawn yet
plays only with Unseen News. The computer's reply under its Menu plays the same way. A Game the Move
ended shows its Result after it lands (spoken from the start). Animations off: no hold, no slide. JVM
tests: `UnseenMoveOnlineTest`, `GameOwnerTest`. Emulator (chess-2, staging opponent): the light-sdk
v0.4.2 build reached `onScreenShow` on a return and on screen on; shots and the return GIF are in the PR.
The one-frame slide flash it found shipped alone in #154; this branch is rebased onto it.
2026-12-25: the owner approved it in Chess preview on lp3-b. Two code reviews found six bugs with one
premise (the state in two places, counted as drawn at its start); `UnseenMoves` is now each board's one
state machine, and a Ply counts as drawn only once shown. Next: `mise run ci` on the emulator, then merge.

## Domain pass after tonight's work, 2026-12-13 (#144, #146 to #150; AGENTS.md "Domain pass")

domain-drift reported 0 unresolved before and after. The grilling pass, answered by an Opus agent from
CONTEXT.md, the ADRs, the decision log and the code, found the glossary behind PV101 and PV97:
- "Stopped" is now "Stopped Game". It holds a slot only when stopped as "Update Chess", and it stays
  until Remove game or 48 h after the stop (PV101). Cancelled Game says the same. "forget" is an
  _Avoid_ for a Stopped Game.
- "History" is now a term: Home's page of finished Games (PV73). Its ignore entry is gone, and the Public
  Log's _Avoid_ "history" points to it. "History file" lists `history-in-person.json` and when each
  source's Games move. The In-person Game entry says it is kept in History.
- A slot is "held": Cap of five says "each holding one slot", as Hide game and PV101 do.
- DESIGN.md: History lists every finished Game (no cap of 50, PV97); "Rematch declined" is quoted;
  "like Forget game" now says Hide game. An ignore line for copy #149 removed is gone.
- Kept as they are: Facing (Pass, Across the table, Fixed) is UI vocabulary, quoted in DESIGN.md,
  because it is not recorded with a Game (PV99). "settled" and `compact()` are implementation, which
  "History file" covers. `stoppedAt` fits the term. No ADR: every change is wording.
- Follow-ups for a code PR, not done here: `Correspondence.settled(chain, ...)` (PV97's move) shares its
  name with `settled(next)` (PV70's Contacts.settle); rename the first `movesToHistory`.
  `takesASlot` could read `holdsASlot`.

## Play in person: the Facings, 2026-12-21 (decision log PV99, five amendments; draft PR #165, branch ui/facing-choice)

Two Facings, named for what the players do with the phone: Hand it over and Slide it across. Keep it still
and the In-person Flip board are gone; a saved FIXED reads as Hand it over. Slide it across turns the whole
screen for Black's Move, Light's bars included, with one `graphicsLayer` at the root of the board and of its
Menu's pages (`Turned.kt`; proven on the local branch probe/whole-screen-flip). The board is centred from the
app window's real height: 1240 px on lp3-b, as on the emulator (measured 2026-12-21), where the squares stay on
the same pixels for both Sides. Open, on the LP3: turning the physical wheel for each Side, and LightOS's volume,
notification and call overlays (brightness draws none). DESIGN.md and the other fit tests still assume a 1168 px
app area; that figure was not seen on lp3-b and is worth rechecking.

## Play in person, 2026-12-12 (decision log PV98-PV100; backlog 19; PR A docs, PR B feature stacked on it)

Two people, one phone: the In-person Game (CONTEXT.md). PR A is the domain pass: the glossary term, Takeback and
Play online reworded, the ignore entries, a `domain-drift.sh` fix (a hyphenated term like "In-person" now
matches `InPerson*` types) and Rematch's Avoid line moved back from Hide game. Light's SDK has no sensor
API in v0.4.2 or v0.4.4, so there is no Gyroscope mode (PV98). Facing has three values (PV99, the
owner: "ship both with a"): Pass (handed over, the default), Across the table (the drawing turned 180
degrees for Black) and Fixed. PR B (#148) builds it: `InPersonGame`, `in-person.json`, `InPersonFlow`, `Facing.view`, `InPersonOwner`,
`InPersonScreen`, its Menu and New game page, the Home row, History. Seen on the emulator in each
Facing (PR shots and GIF). Preview APK: `chess-preview-lp3-df6d288.apk`. Open for the owner: with beta
on, Home's seven rows overflow one screen by about 40 dp.


## History in its own files, behind the gate, 2026-12-12 (decision log PV97; draft PR #146, branch history-compaction)

The owner's goal "History keeps ALL Games" (PV96 follow-up, decision SPLIT). Finished Games leave the
file written every Move: online ones to `history.json` once their chain is settled, those against the
computer and in person (all but the newest) to `history-computer.json` and `history-in-person.json`.
Rows come from stored fields. `Contacts.settle` is linear. The gate passed on the JVM and on
LightPhone3-chess at 3650 Games per source: on the LP3 by extrapolation (x3.2 by engine speed),
History opens in about 270 ms and the sync runs in about 90 ms; files are at most 3.5 MB. The Games page
(lazy, its merge kept, Log codes on tap) draws its first frame in 35 ms cold and 16 ms warm on the
emulator, about 110 ms and 50 ms on the LP3 (was about 430 and 380; the cold drop's cause is inferred,
not profiled; PV97). The caps of 50 are lifted in every file. Stopped Games: PV101, item 20's PR.

## A declined rematch says so, one row per rematch, Hide game keeps History (up to 50), 2026-12-12 (decision log PV96; backlog 18, draft PR #144, branch fix/rematch-decline)

From the owner's report on two LP3s (0.7.7). The offering board says "Rematch declined" and offers no
other; an unanswered rematch is one row, its invite. Owner ruling the same day: History keeps all
Games for now (until backup and restore), so "Hide game" replaces Forget game. It only marks the Game
hidden (off Play online, no slot, no rematch reads); `CorrespondenceData.without` never drops a
finished Game, and only the caps of 50 (online and against the computer) do. Decline is refused while
an Accept's join is still being taken. The relay needs no change. Not in 0.7.8. Tests:
`HistoryKeepsTest`, `FriendPagesTest`, `MenuTest`, `StripFitTest`, `CorrespondenceTest`,
`ContactsTest`, `GameStoreTest`, `CorrespondencePropertyTest` (finished Games never shrink; the rematch
property). Still to run: two phones on staging, once the emulators are granted. Owner ruling (PV96 follow-up): History
keeps ALL Games, as the goal; the gate is a measurement. Decision SPLIT: #144 keeps the caps; a stacked
PR compacts History and lifts them once the gate passes. `mise run bench-history-jvm` (HistoryBench) on an M3 at
3650 Games: an online file of 116 MB saved whole after every Move in 825 ms, 8 s for the first sync or
History after a relaunch; against the computer 2.9 MB, 77 ms, but 7 s for History cold. Over the gate.
The warm sync's n² is `Contacts.settle` (87% at 2000 Games). Next: the stacked PR (compaction, History
rows from stored fields, settle by chain), then `mise run bench-history <emulator>` on the grant.

## Release 0.7.8, 2026-12-12 (versionCode 20; PR 143, tag v0.7.8 on 2433b95; Light build 0c6419d7, Version 20 pending approval)

The owner's "yes cut it" (2026-12-12): 0.7.8 is main e35e943. It ships How to play in Settings for
everyone (PR 136, PV88), the wheel tab's arrow and the click step (PR 137, PV89), the nine guided Plies
with Chess playing Black, back, forward, click and the arrow (PR 139, PV90, PV91, PV93), How to play as a
new player's first launch, once (PR 140, PV92), and the start at 11...Nbd7 with castling guided, the
square-name lines and no check ring (PR 142, PV95). `scripts/preview-build.sh` (PR 138) changes no app
code. `docs/release-notes/0.7.8.md` has three lines (195 characters), main's approved draft from PV88's
proposed line, word for word. versionCode 20: Light's dashboard lists 19 (0.7.7) as its newest Version.
light-sdk moves from v0.4.2 to v0.4.4, Light's newest tag (toolmanager 0.0.25 and audio stream
metadata; the dependency allowlist and LightToolMetadata are unchanged between the tags). Still to do
after release, on Light's signed build on an LP3: Settings shows How to play to everyone; a fresh
install opens How to play once, and an update from 0.7.7 lands where it did; What's new shows 0.7.8 New,
gone once opened; How to play's wheel steps (turn back three, forward one, click for the latest). `scripts/release-drive.py skip` now leaves How to play
on a fresh install (PV92) and opens Puzzles' Start, where the seed screen is asked (D4).

Light's build of v0.7.8 (0c6419d7, 6 min 28 s) matches a local `light-build` of the tag entry for entry,
every dex and resource byte-identical, except the manifest's SDK_VERSION: Light's says 0.4.2, ours 0.4.4,
and Light's `META-INF/light-trust.json` names `sdkGitRef` f43c5f5 (v0.4.2) although the tag pins light-sdk
at 24301e9 (v0.4.4). Light's builder builds with its own SDK, whatever the submodule pins. The app code is
the same here; a feature that needs a newer SDK must be checked against the SDK Light builds with
(`sdkGitRef` in a Light build's `light-trust.json`) before we rely on it (RELEASING.md).

## How to play opens on ...Nbd7 and castles, square names, no check ring, 2026-12-12 (decision log PV95; backlog 16, draft PR, branch howtoplay-castle-start)

Owner, on the 3d1732e preview: start at "kd7" with no Bxb5+ marks, name the square instead of "tap the
dot", and no ring flashing on the mated king as the back arrow leaves. How to play now opens at Ply 21,
Chess plays 11...Nbd7, the player castles 12.O-O-O ("Tap your king", "Move it to c1"), then as PV90.
Target lines come from each Move ("Take the knight on d7", "Move it to d8 for checkmate"). No check ring
at any step. For 0.7.8. Tests: `OnboardingTest`, `StripFitTest.howToPlaysHintsFitOneLine`.

## How to play leaves beta, 2026-12-12 (decision log PV88; backlog 11, draft PR, branch feat/howtoplay-out-of-beta)

Owner: "graduate it out of beta with .78". Settings has How to play for everyone; `BetaFeature.ONBOARDING`
and `Onboarding.offeredInSettings` are gone. Nobody is offered it at launch, new or updating. For 0.7.8;
its release PR adds the What's new line (proposed in PV88). Tests: `SettingsTest`, `OnboardingTest`,
`BetaTest`, `BetaFeedbackTest`.

## How to play: no rings, one thing at a time, 2026-12-11 (decision log PV87; backlog 9, draft PR, branch fix/howtoplay-latest-overlap)

On the owner's LP3 (0.7.7) Latest's oval crossed the caption in Review. Now Latest is a plain label
that ripples under the caption, the back arrow swells (1.3), d8's dot after a miss swells (1.5), the
wheel tab steps aside while Latest ripples, and How to play's board shows the check ring only while
nothing else points. Every other board's marks are unchanged. Code: `OnboardingScreen.kt`
(`OnboardingLayout`, `LatestButton`), `board/Swell.kt`, `BoardTopBar(backSwell)`,
`PositionView(checkRing, swellTarget)`, `Onboarding.swellTarget`/`checkRingShows`. Tests:
`StripFitTest` (Latest clear of the caption, the ripple's timing), `OnboardingTest`. The emulator
sends no wheel keys: the Review shots used a local build that mapped F1/F2 to the wheel, never
committed. For 0.7.8. Still open (owner): whether the board's own check ring changes (out of scope
here); the LP3 look of the ripple's 3.6 dp lift, less than the mock's 14 px because the row is full.

## Back up and restore Chess's data on an emulator, 2026-12-09 (B2 unit D1; draft PR, branch tools/chess-data)

`scripts/emulator/chess-data.sh backup|restore|diff <dir>` (`mise run chess-data`) saves all of
Chess's data on a Chess emulator, as root (`adb root` or `su 0`), so it covers debug, benchmark and
release builds alike: everything in the app's data dir and user_de dir but cache/ and code_cache/.
WorkManager's `androidx.work.workdb` (in no_backup/) is saved: after the force-stop that ends a
restore, WorkManager reconciles JobScheduler with it at the next launch. Restore removes what the run
created, chowns to the app's current uid, copies the data dir's SELinux label onto every restored
file (toybox restorecon drops the app's MLS categories, seen on the emulator), and checks a sha256
list ("restored N files, matches backup").
It never reinstalls; it warns when the installed APK differs from the backup's. Refuses any serial
but emulator-* running a Chess AVD, and emulator-5554; a backup restores only onto its own AVD, backup
never writes over an earlier one, and backup checks the pulled archive against the device's sums.
`scripts/ci.sh` backs up just before the round trip and restores after, also on failure; when Chess
was not installed before the run, it uninstalls it again. Not covered: runtime permission grants
(POST_NOTIFICATIONS), which live in system_server, not the app's data. `scripts/emulator/chess-data-test.sh` checks
it against a fake adb (GitHub CI and `mise run ci`). Asked for after a restore missed `no_backup/`.

## Cancel game before White's first Move, 2026-12-09 (decision log PV81; draft PR #120, branch feat/cancel-game)

Either player cancels a started Game whose log holds no Move (protocol v3.5, `protocol/` at
v3.5.0-rc.1). No Result, no History, the slot frees on both phones; the Opponent's phone stops the
Game as "Game cancelled" with a grey note and Forget game. Rated Games (owner ruling): White never,
Black after min(24 h, half the first-move time). A cancel that loses the race to White's first Move
says "Your opponent moved first", also when the background sync sent it (`cancelLost`). Tests:
`CancelGameTest`, `MenuTest`, `RequestsV3Test`. Verified on staging (relay f591303) with two players:
cancel as White and as Black, the Opponent's cancel on an open board (live 4004), the lost race.
Cancel game shows only while the Relay's `/health` says 3.5 or later (Addendum 3), so #120 may merge
once green; ships in 0.7.8 (no `docs/release-notes/0.7.8.md` yet). A waiting cancel shows "Saved" in
the list too.

## Release 0.7.7, 2026-12-09 (versionCode 19; PR 114, tag v0.7.7 on a134dce; Light build 2178939b, Version 19 available)

The owner's "cut 0.7.7 and submit it" (2026-12-09), after PR 112. 0.7.7 ships Settings and History on
Home (PR 109, PV72, PV73, PV75), Play online's count of five and its bottom bar (PR 111, PV77), the
wheel on every page but a board going to LightOS (PR 110, PV80), the beta switch and Beta feedback
(PR 112, PV76), How to play for beta testers only (PR 121, PV82, no What's new line), and the User-Agent `Chess/<versionName>` (PR 99, PV64), which gets no line.
`docs/release-notes/0.7.7.md` has three lines (235 characters): "Home's new Settings page has
Pieces, Notifications, What's new and About." (PV75's four rows, reworded so one release fits one
screen, `OnlinePagesFitTest`), the coordinator's wheel line word for word, and "Games is now History.
Play online counts your games out of five." (PV73's line shortened, with PV77's). versionCode 19: Light's dashboard lists 18
(0.7.6) as its newest Version. light-sdk stays at v0.4.2, Light's newest tag. Beta feedback sends
to production's `POST /v3/feedback` (chessfax/relay PR 40, PV78). The coordinator's gates for the
cut: PR 110 and PR 112 on main, production answering that route, and the privacy statement's Beta
feedback sections merged. `Beta.AVAILABLE` stays as PR 112 has it. Released 2026-12-09: PR 114
squash-merged as a134dce, signed tag `v0.7.7`, GitHub Release with the notes file. Checks on the
release head (13250b8, the merged tree): `mise run ci` on the second Chess emulator, 860 tests;
`release-check` relay, apk, run and upgrade v0.7.6 OK; domain-drift 0; the scan adds nothing new.
`release-drive.py`'s `about` now reaches About through Settings (PV72). Submitted to Light on
2026-12-09 with a134dce's full SHA and `docs/release-notes/0.7.7.md` unshortened: build 2178939b
succeeded in 7 min 4 s, and Version 19 is available on the dashboard (sdk 0.4.2, LightOS 608 and
up). Light's signed APK checked: `aapt2 dump badging` gives versionCode 19 and 0.7.7 with the local
build's permissions; signed v3 only by Light's per-Tool cert, with Light's source stamp;
`light-trust.json` names that build, gitCommit a134dce and light-sdk v0.4.2's commit; arm64-v8a only;
all 707 shared non-META-INF entries CRC-identical to `mise run light-build` of a134dce. Still to do:
the README's Home screenshot (PV73), and an LP3 check of Light's signed build once the owner installs
it from the Tool Library: Settings* on Home, What's new* in Settings, 0.7.7 New, gone once opened; the
wheel sets brightness on Home and steps Moves on a board.

## How to play (onboarding), beta only, 2026-12-09 (decision log PV82; PR 121, on main for 0.7.7)

Settings has "How to play" while beta is on. It plays the last Move of Morphy's Opera Game, then
steps the wheel back through the Game and forward, then Latest and the arrow. Nobody gets it at
launch (`Onboarding.offeredAtLaunch()` is false). Code: `Onboarding.kt`, `OnboardingScreen.kt`. The
emulator sends no wheel keys, so the wheel steps are unit-tested only (`OnboardingTest`). System back
pops to Settings, not Home: light-sdk pops without asking the screen. Next: the LP3 checks under Next.

## Staging behind Cloudflare Access, 2026-12-08 (decision log PV83; draft PR)

staging.chessfax.com goes behind Cloudflare Access (the coordinator does the account and the Relay).
Test builds send the Access service token's two headers to staging only, from
`CF_ACCESS_CLIENT_ID`/`CF_ACCESS_CLIENT_SECRET` or `-Prelay.accessId`/`-Prelay.accessSecret` on the
machine that builds; release carries none (`BoundaryTest`). Code: `relay/StagingAccess.kt`,
`RelayConfig.access`, `OkHttpTransport.defaultClient`, `tool/build.gradle.kts` `stagingAccess()`.
Access is live on staging (2026-12-08). With the token exported: `mise run ci` passed on the
emulator; `RelayEndToEndTest` (`-Drelay.e2e=https://staging.chessfax.com`) passed 3 of 3; a debug
build on the emulator created an Invite Code on staging and synced the redemption. Not yet seen: a
Move sent from the emulator reaching staging (another session reinstalled the app mid-Game).

## Battery cost of the background sync, plan only, 2026-12-10 (#117, #125, #130 to #132; owner's option 2, branch docs/battery-fit)

`docs/battery-plan.md`: what one check of `friend-sync` costs on the LP3, on Light's signed 0.7.7
(production), and from it the 15-minute worst case, INFERRED. No arms (owner, 2026-12-10): the first
start of option (e) stopped before its first window when the owner's own Games held Chess on an hourly
ask without any code of the run's. Six 4 h windows with Chess as the owner left it, never opened by
the run; each counts Chess's job runs (batterystats checkin `jb`, proven on the emulator) and the
Charge counter's drop; `scripts/battery-run.sh --fit` fits one against the other (slope = cost per
check, with its 95 % interval; 15-minute case = slope x 96, INFERRED; the spread of runs it needed when
it does not resolve). Deadline Reminders off by the owner, confirmed by the coordinator, never changed
by the script. Pass mark: 2 % of capacity per day at 15 minutes (owner, 2026-12-09). The lease and its
mirror on the second Mac are renewed and released by the script, also on any stop. Not run: it needs
the main coordinator's go.

## Play online's cap of five and the bottom bar, 2026-12-08 (decision log PV77; draft PR, branch ui/limit-five)

The owner's pick (Fable 1 plus the bar mocks): Play online's title counts the slots in use, "Play
online · 3 of 5" (none at 0); its bottom bar has "FIND GAME" and "CODE" (`OnlineCorner`, one entry
each, so fax numbers exchange CODE for "FAX #", spoken "Fax numbers"); with no rows the page says what
each corner does; at five the bar empties and one grey line, set with a row's padding, comes first. The count and the cap are
one function, `Correspondence.slotsUsed`. The inner pages lose "Finish a game first" and their
disabled states; the cap's refusal now reads "Five is the most at once". `OnlineListTest`. Not in
What's new yet: the release PR adds the line. Screenshots: before and after, in the PR.

## The wheel sets brightness off the board, 2026-12-08 (decision log PV80; draft PR, branch fix/wheel-brightness)

The owner found screens where the wheel changed brightness and others where Chess ate it to scroll
(About, Past Puzzles, the Moves list, a board's Menu, Play online's pages). PV80 reverses F3: Chess
takes the wheel only while a board is in view; every other screen leaves it with LightOS and
scrolls by touch. Code: `WheelViewModel` is now `BoardViewModel`, extended only by the four boards;
every other view model extends `LightViewModel`, so a new screen passes the wheel through. The
pages' `scrolls` flags and wheel scroll steps are gone. Chess never touches brightness (no
`screenBrightness`, no `Settings.System` write). Tests: `GameOwnerTest`, `FriendOwnerTest`.
Emulator: walked with raw 317/318 injected through `app_process` (`input keyevent` sends keycode 0
for them). Still to do: the owner's check on the LP3 that brightness changes on every page and
stays when a board returns. What's new 0.7.7 has a line for it.

## The beta switch and Beta feedback, app side, 2026-12-08 (decision log PV76; draft PR, branch feat/beta)

Seven taps on About's version line ask to turn beta features on (YES / NO), seven more to turn them
off; kept in `beta.txt` in filesDir, never sent except inside a Beta feedback message. While on, Home
has "Beta feedback" before Settings: LightOS's editor, a review page with exactly the body's fields,
SEND to `POST /v3/feedback` (204 only). Code: `Beta.kt` (`BetaFeature.FAX_NUMBERS`, `Beta.AVAILABLE`,
`BetaOwner.isOn`, which fax numbers (PV79) reads), `BetaFeedback.kt`, `relay/Feedback.kt`,
`RelayClient.feedback`, `FriendOwner.sendFeedback`. Tests: `BetaTest`, `BetaFeedbackTest`, `HomeTest`.
Checked on the emulator against a local stub answering 204; the end-to-end check on staging waits
for the Relay's route (chessfax/relay, PV78). Still to do: `Beta.AVAILABLE` stays true for the
release that carries fax numbers in beta (owner's call per release); the privacy statement's line on
Beta feedback is the owner's words, before release.

## Fax numbers behind the beta switch, 2026-12-08 (decision log PV79; draft PR, supersedes 107 and 108)

#107 (Contacts core) and #108 (the fax-number screens) carried onto feat/beta as one change, every
fax-number behaviour behind `BetaFeature.FAX_NUMBERS` (`Correspondence(faxNumbers = ...)`, asked at
each use; `FriendOwner` republishes on the switch). Beta off sends exactly what Chess sent before
Contacts: `BetaOffWireTest` against `beta-off-wire.txt`, recorded from feat/beta 6bb367d. Turning it
off hides Contacts and withdraws what they have pending, once per time off
(`Correspondence.withdrawFaxNumbers`, coordinator 2026-12-09): own waiting invites cancelled, an
open or yes without an answer taken back by a cancel or read of its id, never dropped blind (W9);
the off prompt names the invites it cancels. On again shows the Contacts (`FaxNumbersTest`). With it on: Play online is Find an opponent, Fax
numbers, the Contacts' invites, the Games; Fax numbers starts with Add someone (Share or enter a
code's page, retitled); a code's first Game exchanges fax numbers by itself (PV70.3 ruled). On main after
#110, #111 and #112: the bar's right corner is "FAX #" (spoken "Fax numbers"), at five it stays while
FIND GAME goes, and the cap counts a Contact Invite being opened (`OnlineListTest`). After the
coordinator's shots and the code review: an own invite to a Contact is a Play online row (opens
its Sent page), at five both pages show the owner's line and nothing grey.

## Settings and History on Home, 2026-12-08 (decision log PV72, PV73; draft PR 109, branch ui/settings)

The owner's "ship the new home settings as mocked": Home's "About" row is now "Settings", a page with
"Pieces · Geometric" (the board Menus' row), "Notifications" (PV52's page, while Play online can
notify) and "About". Play online loses its "Notifications" row and gets no Menu; Pieces stays in
every board's Menu. Code: `SettingsMenu` and `SettingsEntry` (`Navigation.kt`), `MenuPage.SETTINGS`,
`Place.SETTINGS` (`Place.ABOUT` is gone: About is a page under Settings). What's new 0.7.7 has one
line for it; PR 108 also adds a 0.7.7 line, and the later PR to land merges both. Tests:
`SettingsTest` (rows, Home's row, fit), `HomeTest`, `MenuTest`, `WhatsNewTest`.
PV73 (owner, same day): Home's "Games" row and its page read "History"; UI wording only, the code
and CONTEXT.md keep "Game". What's new 0.7.7 says so. Still to do: the README's Home screenshot
(it still shows Games and About), at the next release.
PV75 (owner, same day, on this PR's mock): What's new moves into Settings, above About; Home loses its
row and shows "Settings*" until What's new is opened. The page is the whole changelog, newest first,
the releases not yet opened white with "· New" on that first view, the rest grey. The 0.7.7 line
names What's new among Settings' rows. Tests: `HomeTest`, `SettingsTest`, `WhatsNewTest`. The LP3
check after release becomes: Settings* on Home, What's new* in Settings, 0.7.7 New, gone once opened.

## User-Agent `Chess/<versionName>`, 2026-12-08 (decision log PV64; ships in the next release)

Every request to the Relay, the live socket included, now says `User-Agent: Chess/<versionName>`,
the versionName of `tool/lighttool.toml` through `BuildConfig` (`Chess/0.7.6` on main today), so the
Relay can count requests per release (chessfax/relay PV64). No other behaviour changes. Not in 0.7.6; it ships with
the next release. Until then the Relay counts Chess as `chess-unversioned`.

## Random Games against the Relay's rules, 2026-12-08 (decision log PV71)

`protocol/` moves from v3.0.0 to chessfax/protocol v3.2.0-rc.2 (e556c8e), the first tag with
`rules/`. `RandomGameLines` (unit tests) writes 200 random Games of the rules core, and
`scripts/random-games.sh` replays them through `protocol/rules/chess.js`; the `random-games`
workflow runs 50,000 nightly. Kotlin writes about 490 Games/s and chess.js checks about 300 Games/s
(a laptop). No disagreement in over 7,000 Games. `ProtocolTest` now reads the v3.1 Errors table (39 rows).

## Release 0.7.6, 2026-12-08 (versionCode 18; release PR, draft, on the What's new PR)

0.7.5 (tag v0.7.5, 97af2d6) is not submitted to Light (owner, 2026-12-08); 0.7.6 ships instead, main
at a9e1f19 with What's new collecting every release not yet opened (PV69). It carries 0.7.5's changes
(Play online on protocol v3, PV65; the Find opponent first-tap fix; the pooled-connection retry) and
the Referee's refusals (PR 101, PV67), which gets no What's new line. `docs/release-notes/0.7.6.md`
holds three lines, the coordinator's word for word, and replaces 0.7.5's in `UiCopy.WHATS_NEW`.
versionCode 18: 17 went to the unsubmitted 0.7.5, and Light's dashboard lists 16 (0.7.4) as its
newest Version. light-sdk stays at v0.4.2. The checks and the upgrade paths from v0.7.4 and v0.7.5,
each with a Play online Game kept, are in the release PR. Still to do, by the maintainer: merge the
What's new PR, then this one, tag `v0.7.6` on the merge commit, the GitHub Release, and "submit
build" with `docs/release-notes/0.7.6.md` unshortened. Then an LP3 check of Light's signed build:
What's new* after About, the page shows 0.7.6 (and 0.7.4 and 0.7.3 for a phone that never opened
one), gone once opened.

## The Referee's refusals, 2026-12-08 (protocol v3.1; PR 101, on main with 0.7.5; decision log PV67)

The Tool handles protocol 3.1's `422` `illegal_move`, `wrong_result` and `wrong_hash` on every append:
the Pending Entry rolls back at once, with no read and no resend (`Refusal.REFEREE`,
`CorrespondenceGame.refused`), a held draw offer goes with it, and the board's strip says "ChessFax
refused that move" ("ChessFax refused it" for another entry) for 5 s, from the request or from a sync
that found it. A refused `timeResult` is dropped and never drafted again for that Game
(`timeResultRefused`, saved), so a rematch is not held behind it. The C8 rollback after a read now
also drops a held draw offer. `protocol/` stays v3.0.0: `ProtocolTest` adds the three codes to the
pinned Errors table meanwhile. Tests: `RefereeTest`, `ErrorCodeTest`. Not run on the emulator.

## Release 0.7.5, 2026-12-08 (versionCode 17; release PR, draft, on PR 95)

0.7.5 ships Play online on protocol v3 (PR 95, PV65: no id in any request path), with the Find
opponent first-tap fix (PR 97) and the pooled-connection retry (PR 98). Its What's new line is the
coordinator's, in `docs/release-notes/0.7.5.md` and `UiCopy.WHATS_NEW`. versionCode 17: Light's
dashboard lists 16 (0.7.4, a31aa5c) as its newest Version. light-sdk stays at v0.4.2, Light's newest
tag. Production serves protocol 3.0 since 2026-12-08 (`/health` majors [1, 2, 3]), the manual step
`release-check.sh relay` prints. The checks
and the upgrade path from v0.7.4 (a Play online Game kept and played on after the update) are in the
release PR. Still to do, by the maintainer: merge PR 95, then this PR, tag `v0.7.5` on the merge
commit, the GitHub Release, and "submit build" with `docs/release-notes/0.7.5.md` unshortened (PV63).
Then an LP3 check of Light's signed build: What's new* after About, gone once opened.

## Play online on protocol v3, 2026-12-08 (decision log PV65; PR 95, on main with 0.7.4, #97, #98)

Every request the Tool sends goes to a fixed `/v3/` path with its ids in the body, for a Game of any
pin; a Game keeps its pin (v1, v2, v3), a rematch asks for its old Game's (a v1 Game's gets the
default), and the live socket opens with a one-use live ticket and follows protocol.md's close
rules. Code: `relay/Route.kt` (the registry), `RelayClient`, `Protocol` (`Major` is only the pin),
`Correspondence`, `LiveConnection`, `LiveOwner`, `OkHttpLiveConnector`. Tests: the fake Relay's door
fails any Tool request whose method, path or bearer isn't in `protocol/vectors/requests-v3.json`;
`RequestsV3Test`, `ProtocolV3Test`, and `OlderChess` for an Opponent on 0.6.x or 0.7.0. The protocol
copy is v3.0.0, which production serves since 2026-12-08. Play online's notice does not change
(owner, PV66). Checked against a local Worker of chessfax/relay main (`RelayEndToEndTest`, a Switch
included) and on the Chess emulator against it: a code created and joined from the JVM second phone
(`SecondPhoneTest`, which now also has `match DAYS` and `ticket`), a Move each way (the Opponent's
pushed to the open board), Find an opponent paired on its first tap, and a Switch to 7 days. Ships
as 0.7.5.

## Release 0.7.4, 2026-12-08 (versionCode 16; release PR, draft)

0.7.4 ships main at fd470e9: the cross-match switch (PR 90, PV61, protocol 2.1). Its What's new line is
already on main in `docs/release-notes/0.7.4.md` and `UiCopy.WHATS_NEW`, unchanged. versionCode 16:
Light's dashboard lists 15 (0.7.3, 8379f62) as its newest Version. light-sdk stays at v0.4.2, Light's
newest tag. The checks and the upgrade path from v0.7.3 are in the release PR. Still to do, by the
maintainer: merge, tag `v0.7.4` on the merge commit, the GitHub Release, and "submit build" with the
lines of `docs/release-notes/0.7.4.md` unshortened (PV63). The deployed Relay must serve protocol
major 2 first (`release-check.sh relay`). Then an LP3 check of Light's signed build: What's new*
after About, gone once opened.

## Release 0.7.3, 2026-12-08 (versionCode 15; release PR, draft)

0.7.3 ships main at 51f435e (owner, 2026-12-08): the rows' asterisks (PR 91, PV62) and What's new
(PR 92, PV63). The cross-match switch (PR 90) is not in it and becomes 0.7.4. versionCode 15: Light's
dashboard lists 14 (0.7.2, 1e70e5f) as its newest Version. light-sdk stays at v0.4.2, Light's
newest tag. The checks and the upgrade path from v0.7.2 are in the release PR. Still to do, by the
maintainer: merge, tag `v0.7.3` on the merge commit, the GitHub Release, and "submit build" with
the lines of `docs/release-notes/0.7.3.md` unshortened (PV63). Then an LP3 check of Light's signed
build: What's new* after About, gone once opened.

## Unseen News on the rows, 2026-12-08 (decision log PV62; in 0.7.3)

Every asterisk means news the user hasn't seen (owner, option A): a Play online row reads "4576* ·
Your move · 3d" until that Game's board shows, and Home's "Play online*" shows while any row has
some (it no longer means "your Move", LD1). Opening the list still cancels LightOS's notification but
leaves the rows' asterisks. Kept in `notifications.json` `unseenGames`, in every Notification Group
(switched off or not; owner to confirm). Ships in 0.7.3; the cross-match switch (PR 90) waits for
0.7.4.

## Rules conformance vectors, 2026-12-07

chessfax/protocol now holds a rules conformance suite: `vectors/perft.json`, `moves.json`,
`results.json`, `games.json`, `refusals.json` and `manifest.json`, with the format and the rules in
`vectors/README.md`. This repository's rules core is the reference. `ConformanceVectors.kt`
(tool/src/test, rules package) holds the chosen inputs, asserts that each case shows what its name
says, and writes every expected value (`scripts/conformance-vectors.sh <protocol checkout>`). The
random Games' Moves are frozen in `tool/src/test/resources/conformance/random-games.txt`.
`ConformanceTest` holds the rules core to the copy in `protocol/` and checks that the generator still
writes exactly those files. chessfax/relay PR 10 holds the relay's page (`public/chess.js`) to the same
files.

`Position.moveFromUci` is now strict: it refuses castling written as the king onto its own rook
(`e1h1`), as the protocol requires of a Move from the wire. `moveFromLenientUci` keeps the old
reading for the board's tap input, the opening book, the engine, the Hint and puzzles.

`protocol/` here is chessfax/protocol PR 3's tree, on top of protocol v2.1.0, so it also brings the
v2.1 and v3.0 documents; the Tool's requests stay v2.0's until PR 90. `PROTOCOL_VERSION` names the proposed tag
`v2.1.1` and that PR's head commit, and `scripts/protocol-check.sh` fails until the coordinator tags
it. If PR 3 is the next merge on chessfax/protocol main, the tag holds these files byte for byte and only
the commit in `PROTOCOL_VERSION` may change. If anything else lands there first (PR 5, v3.0.0-rc.2,
or PR 1), `protocol/` is copied again from the tagged commit.

## Notifications, 2026-12-06 (decision log PV52; PR 75, draft)

The background sync posts Chess's one notification (light-sdk `notifications.post`/`cancel`) for the
opponent's Move, a draw or rematch offer, a code joined, Match found, a Game the user didn't end, and
Deadline Reminders; the periodic job runs every 15 min to 3 h by the opponent's last Move (15 min
while a Ticket waits, and on the user's Move while a reminder is still to give). Chess declares
POST_NOTIFICATIONS, asked on Continue of a one-time Notifications page right after Play online's
notice (owner, 2026-12-06; a 0.7.0 user sees it once), only with a switch on; the same switches stay
on a Notifications page at the end of Play online. The notice now fits one LP3 page (lines 1.25 em
apart, `NoticeLayout`, `OnlinePagesFitTest`). Code: `Notifications.kt`,
`NotificationsScreen.kt`, `FriendOwner` (cadence, `attend`, the jobs post). Not yet on a phone or
the emulator: check the permission prompt, the toolbox asterisk and a post from the job on LightOS.
Owner to confirm: the reminder times (a quarter left and 4 hours before), the defaults (all on but
Game over), the coordinator's copy for the events other than a Move, and the Notifications page's
line. Device check still owed: both one-time pages on the LP3 without scrolling.

## ChessFax leaves light-chess, 2026-12-06

ChessFax now lives in https://github.com/chessfax: `relay` (the Worker, its page, its scripts and
workflows, ADRs 0002 and 0004 to 0007, its rulings and its privacy statement, AGPL-3.0-or-later)
and `protocol` (the protocol and vectors, MIT). This repository keeps a copy of chessfax/protocol in
`protocol/` at the tag in `PROTOCOL_VERSION`, checked by `scripts/protocol-check.sh` in place of the
boundary check, and keeps stubs where the ADRs and docs/protocol.md were. The `log-witness` branch
here stays as the record of the days witnessed before the move; chessfax/relay carries the same
history on its own `log-witness` branch and continues it. Production runs chessfax/relay 55cff23
since 2026-12-07 04:23 UTC (deployed by hand, staging first), at both addresses: it carries phase 1
of the address privacy work (chessfax/relay#1) and serves the page from chessfax/relay#3, whose
witness-branch link points at chessfax/relay. That deploy was the condition for removing this
repository's `log-witness` workflow. The decision log's header lists exactly which rulings were
copied.

## No `spikes/` folder, 2026-12-06

The Pirarucu spike and the Karballo engine comparison are deleted. The Level calibration's Karballo
line server is now `scripts/karballo-anchor/` (its README has the build commands).

## Built to stand alone, 2026-12-05 (decision log PV42)

`protocol/` holds what the Tool and the relay both read (the EFF word list, the digest, Log Entry
and Log code vectors, two limits and the Commons' address); `scripts/boundary-check.sh` (`mise run
boundary`, in both workflows and `scripts/ci.sh`) keeps `relay/` from reading `tool/` and the
reverse. `community(url)` in relay/src/community.ts returns the Commons for every host, under the
Durable Object names `log` and `matchmaker`, so nothing was redeployed or moved for it; the next
`relay-v*` deploy carries it. Tenants and the web client at chessfax.com/play are a direction
only (relay/README.md "Built to stand alone"). `docs/protocol.md` stayed in `docs/`.

## ChessFax, 2026-12-05 (read first; decision log PV40)

The service's name is ChessFax, and its address is https://chessfax.com. Chess 0.7.0 ships it
(`RelayConfig.URL`). https://chess-relay.yarosz.com stays bound and served indefinitely for 0.6.x
phones and old links. The page's "What is this?" panel ends with "Who makes this": ChessFax is an
independent project, not made or endorsed by Light (owner wording), and LightChess, linked to the
repository, is free, with the owner's "buy me a coffee" (PV50); the panel opens with the
owner's three paragraphs (ChessFax is a relay and public archive; LightChess has no accounts; what
enters the log) and links the repository.

LIVE ADDRESSES
- https://chessfax.com and https://chess-relay.yarosz.com: both custom domains of the production
  Worker `chessfax`. The production move is DONE (2026-12-05, about 14:00 UTC): `chessfax` deployed
  from d6a0b55 by relay/README.md "Renaming the Worker", both domains moved to it, and the old
  `chess-relay` deleted. Moving a custom domain that is already attached to another Worker needs
  `override_existing_origin: true` in the PUT (now in the README's runbook). chessfax.com was bound through the Cloudflare API on 2026-12-05 and serves the same Relay (health,
  page, 426 on plain HTTP and the v1 smoke check passed).
- Staging: https://staging.chessfax.com, a custom domain bound in the dashboard to the Worker
  `chessfax-staging` (2026-12-06, PV58); it also answers on the account's workers.dev subdomain, not
  written here because it carries the account name. Every test Game goes there: debug and benchmark
  builds default to it (a debug build's `-Prelay.url` may name a local Worker, nothing else),
  and so do `play-games.mjs` and `relay-smoke.mjs`. Production gets only real players' Games and
  the owner's famous Games, on Light-signed release builds. Its page's sample switch still keys on a
  `chessfax-staging.` hostname, so it doesn't show on staging.chessfax.com (a Relay change, not made).
  The Worker was moved from `chess-relay-staging` on 2026-12-05 by the v3 transfer migration, as the rehearsal for production:
  every Durable Object namespace id unchanged, `/v2/log` and the 2026-12-04 Log Day byte-identical
  before and after (Fingerprint 32d1646c...), `verify-log.mjs` and `relay-smoke.mjs --full` passed,
  and its cron ran every 5 minutes. `chess-relay-staging` was then deleted (it owned nothing).

NEXT (the coordinator, by hand)
- Production rename: DONE (above). `chess-relay.yarosz.com` is bound by the maintainer's
  infrastructure code, which must name the `chessfax` Worker, or it will put the domain back on a
  Worker that no longer exists.
- Analytics Engine datasets are now `chessfax` and `chessfax_staging`, started fresh; `chess_relay`
  and `chess_relay_staging` hold only the hours before and expire after 3 months.

PAGE SAMPLES (owner, 2026-12-05): `?sample` (full), `=short`, `=empty`, `=lone-king` and `=huge`
(730 days, about 25,000 Games, built in the browser) show the page over sample data with a banner and
no Relay request. Staging and localhost show a switch in the footer; production only answers the
unlisted parameter (relay/README.md "Sample data on the page").

ACCOUNT GUARDS (recorded from the coordinator, 2026-12-05)
- WAF rate-limiting rules: on yarosz.com for host chess-relay.yarosz.com (parked item 3 below) and the
  same on the chessfax.com zone for host chessfax.com: per IP and data center, 60 requests per 10 s,
  Block 10 s; checked with a 90-request burst. Since 2026-12-05 (owner) both rules match only the
  API paths: `/v*` except `/v2/log*`, and `/health`. The page's files and log reads are not limited
  at the WAF.
- HTTP to HTTPS: a dynamic redirect rule on both zones (2026-12-05) sends plain HTTP for a page path
  to https (301). API paths are left alone and keep their 426 from the Worker, which
  `relay-smoke.mjs` checks. The page also sends `Strict-Transport-Security: max-age=31536000` (no
  includeSubDomains, no preload). Separately, the yarosz.com zone has Cloudflare's own HSTS setting on
  (`max-age=31536000; includeSubDomains`), so chess-relay.yarosz.com already gets that header from the
  edge for every yarosz.com host; that zone setting is not in this repo. All of these rules live in the
  dashboard, not in this repo.
- Request alerts on the whole account (custom_analytics on events.workersInvocations), email only:
  one over a rolling 24 hours (checked hourly) and one per hour (checked every 5 minutes). Plus
  Cloudflare's $10 budget alert. The account is on Workers Free. Since 2026-12-10 (owner) the
  thresholds are 20,000 per 24 hours ("over 20K in 24h", raised from 10,000) and 2,000 per hour
  (unchanged). Over the 7 days before, the account's peak was 10,723 requests in a rolling 24 hours
  and 1,314 in an hour, so the 10,000 alert would have fired at that peak. The 25K and 5K recorded
  here on 2026-12-05 were already out of date; nothing in this repo records when they changed. The
  API token that changes these alerts has Notifications Write and Account Analytics Read on the
  chessfax account only, and expires 2027-01-09. Cloudflare checks a custom_analytics alert update
  against the token's own analytics access, so Notifications Write alone is refused (code 17203).
- Cron Triggers: the account allows 5. On 2026-12-05 another Worker's cron was removed, and the
  Relay uses 4 (2 production, 2 staging); a renamed Worker's crons are added only after the old
  one's are removed.

## MORNING, 2026-12-05: protocol v2 is live (read first)

Built, merged and deployed on the night of 2026-12-04 under the owner's instruction to finish without
waiting. Every choice the owner had not made is in the decision log as "decided overnight, owner to
confirm" (PV5-PV35; PV36 and PV38 are owner rulings, PV37 is confirmed); the list to confirm is below.

LIVE NOW
- Update (owner OK, 2026-12-04, later that day): production runs main 591d2a2 (PR 57's privacy
  wording on the page, over 7363292's PR 55 `timeResult` and the 3-day wait and PR 54's page fix),
  deployed with wrangler from this Mac after staging; the smoke checks passed on both and
  https://chess-relay.yarosz.com/health shows the commit. The items below that say production runs
  05fee8d or 7363292 describe earlier states.
- The page redesign is an open PR, "Relay page: show more than it says; find a Game by its moves or
  its Log code": variant F of the mock-ups (strip of figures, calendar and a day's Games, replay,
  find by first moves, find by Log code, every Game's Log code under the replay, Fingerprints row with Check), all explanation in the "What
  is this?" panel. Deployed to staging only; production waits for the owner's review and merge.
  Production still runs 591d2a2, so its page has neither the redesign nor the Log code finder.
- Log codes are merged (PR 58, e013e92, PV39): a finished v2 Game shows three words on the phone
  (`LogCode.kt`, docs/protocol.md "Log code"). The phone only produces them; the page redesign PR
  is the side that finds a Game by one.
  Days per Game counts correspondence Games only (owner); a live Game is counted, never timed.
- https://chess-relay.yarosz.com serves protocol 1.0 and 2.0 from main 05fee8d (signed tag
  `relay-v2.0.0`), deployed with wrangler from this Mac; Cloudflare records production Worker
  version 13e1ca9b as created at 14:34:57 UTC on 2026-12-04; the version before it, 23b28619 (protocol 1.0, 2026-09-29), is the
  rollback target (`npx wrangler rollback 23b28619-af19-4b48-9334-ea688457f5a0`, untested, and it
  may be refused because the v2 Durable Object classes were added by migration `v2`).
- https://chess-relay.yarosz.com/ is the public page (the Public Log: calendar, a day's Games,
  replay on the Tool's board, Fingerprint checks in the browser). The deployed commit shows at the top
  and in https://chess-relay.yarosz.com/health. Production's log is empty on purpose: its first day
  is 2026-12-04, due to be sealed by the cron at 00:05 UTC on 2026-12-05 with no Games, and only real
  v2 Games will enter it. The real cron seal had not run when this was written (only the heartbeat
  cron was seen firing); check that https://chess-relay.yarosz.com/v2/log lists 2026-12-04.
- Staging (renamed `chessfax-staging` on 2026-12-05, ChessFax above): the Worker
  `chess-relay-staging` on the account's workers.dev subdomain (since 2026-12-06 also
  https://staging.chessfax.com, PV58 and LIVE ADDRESSES above; the workers.dev URL is not written
  here because the subdomain carries the account name). It runs the same commit and holds 10 v2 Games played by
  `relay/scripts/play-games.mjs` (checkmates, a resignation, draws by agreement; half by code, half by
  Find an opponent), due to be sealed into its 2026-12-04 day at 00:05 UTC on 2026-12-05: the page
  to review with data, once that seal has run.
- After this PR merges, main is ahead of production: its page fix (the state before the first
  heartbeat, which production has already passed) goes live with the next deploy: a `relay-v*` tag
  once parked step 2 has set the CI secrets, or a deploy by hand (parked step 1 gives the commands).
  That deploy happened later on 2026-12-04 (the Update bullet above): production runs 591d2a2, with
  PR 55's Relay change (the `timeResult` kind and the Public Log's 3-day wait for it).
- Main also holds the phone side (#53): Play online with Find an opponent and Share or enter a code,
  typed Time Control, losing on time, the one-time notice. It is not released and not submitted to
  Light.

MERGED TONIGHT: #51 ADRs 0005 and 0006, the v2 spec, glossary (ca1c4f7); #52 Relay v2 (6d4f2fa);
#50 the page with the Tool's board (35ba735); #53 the phone side (72cae9d); #48 the deploy and
witness workflows and `scripts/verify-log.mjs`, `scripts/relay-smoke.mjs` (05fee8d). Each passed
`mise run ci`, the GitHub build check and a reviewer agent on a different model from its builder,
after one or two fix rounds; the review trail is in each PR's comments.

HOW IT WAS VERIFIED
- Production before the change (baseline): `node scripts/relay-smoke.mjs https://chess-relay.yarosz.com`,
  7 of 7 v1 checks. After the deploy: the same script with `--commit 05fee8d...`, 9 of 9 (the 7 plus
  the commit and major 1 listed in /health), plain HTTP refused with 426, the page served with its
  Content-Security-Policy, `verify-log.mjs` on an empty log.
- v1 for installed 0.6.x phones: the 123 v1 Relay tests still pass; two of their assertions changed
  on purpose (the /health body, and the unserved major now /v3); `relay-smoke.mjs --full` (a whole v1 Game) on a local Relay
  and on staging; the 0.6.x Kotlin client's `RelayEndToEndTest` (sync and live sockets) against the
  v2 Relay locally and on staging over HTTPS. Its one assertion on the /health protocol string was
  relaxed for that run only; the app never calls /health, and #53 changed the assertion.
- The Public Log: a second implementation of the hashing (`scripts/verify-log.mjs`, written apart
  from the Relay) matched every Entry Hash and Fingerprint of 6 Games played and sealed on a local
  Relay, and the spec's test vector; a v1 Game played beside them stayed out of the log.
- Relay tests: 225 (v1 123, v2 102). Phone tests: 619. Page tests: 19 then (34 with the redesign PR,
  8 of them in headless Chrome). Relay tests are 235 on main after PR 58. The Light-builder simulation passed
  in `mise run ci` on every merged PR (the signoff/emulator status on each).
- Staging took the Relay code three times over the same live state (the first build, the review
  fixes, then the tagged commit), and its real heartbeat cron fired.

PARKED FOR THE OWNER (outside tonight's authority; exact steps)
1. Analytics Engine (PV35): the owner enabled it on the account on 2026-12-05, and PR 60 binds the
   datasets `chess_relay` and `chess_relay_staging` in `relay/wrangler.jsonc`. Staging runs with it
   (counts seen arriving); production gets it with its next deploy after PR 60 merges. On Workers
   Free, Analytics Engine is free up to 100,000 data points a day. (Renamed `chessfax` and
   `chessfax_staging` on 2026-12-05: ChessFax above.)
2. Deploys from CI: create a Cloudflare API token (dashboard, My Profile, API Tokens, template "Edit
   Cloudflare Workers", scoped to this one account), then `gh secret set CLOUDFLARE_API_TOKEN` and
   `gh secret set CLOUDFLARE_ACCOUNT_ID` in https://github.com/chessfax/relay (since 2026-12-06 the
   Relay and its `relay` workflow live there, not here). A signed tag `relay-v*` on chessfax/relay's
   main then deploys staging, checks it, deploys production and checks it
   (chessfax/relay `.github/workflows/relay.yml`). Without the
   secrets the tag's deploy job warns and deploys nothing (seen on `relay-v2.0.0`). Each deploy needs
   a new tag name.
3. Abuse protection from "Strangers": DONE 2026-12-05 (owner OK, set through the Cloudflare API; it
   lives in the dashboard, Security, WAF, Rate limiting rules, not in this repo). A WAF rate-
   limiting rule on the yarosz.com zone (the zone's plan is Free): host `chess-relay.yarosz.com`,
   per IP and data center, 60 requests per 10 seconds, Block for 10 seconds; checked with a burst of
   90 requests from one address (the excess got 429, normal requests passed 10 s later). The account
   already has Cloudflare's auto-created $10 budget alert by email. The account is on Workers Free,
   so it is never billed: past a daily limit (100,000 Worker requests, 100,000 Durable Object
   requests, 100,000 SQL rows written, 10 ms CPU per request) requests fail until 00:00 UTC, so the
   risk is an outage, not a bill. Watch: a very large Log Day could exceed 10 ms of CPU when sealed
   (a per-day publish cap would bound it), and the account's 5 Cron Triggers are all in use (4 by
   the Relay, 1 by another Worker; that one was removed on 2026-12-05). The same rule now guards
   chessfax.com (ChessFax above).
4. Light: DONE 2026-12-06. 0.7.0 (Play online, protocol v2) was submitted as Version 12 from
   592061e on light-sdk v0.4.2 and was in beta the same day (SUBMITTED: 0.7.0 below). 0.6.2
   (Version 11, fda93c1) was never moved to beta: Version 12 replaced it before Light acted on it.
5. HTTPS: DONE 2026-12-05 without "Always Use HTTPS": a redirect rule on both zones for page paths
   only, and HSTS on the page's files (ChessFax above). Plain HTTP to an API path still reaches the
   Worker and gets 426, which `relay-smoke.mjs` checks.

TO CONFIRM (decided overnight; each with its reason in the decision log). The list below is the
part with product weight; every one of PV5-PV35 is marked "owner to confirm" in the decision log,
including the protocol details PV16-PV22, PV24-PV26, PV28 and PV31.
- PV5 v1 Games are never published (narrows PV3; PV30 says so in docs/privacy.md). PV6 at least one
  Move to enter the log. PV7 Log Day = UTC end date. PV8 the log's result projected from the ending.
- PV36 is now an owner ruling (2026-12-04), not an item to confirm: V4 holds for v2, so running out
  of time against a lone king draws. The phone that first reads the close reports the Result in a
  new `timeResult` entry; PV15 is superseded and PV8 amended for time. Spec and phone: PR
  "V4 for v2: the phone supplies the Result of a Game lost on time (spec, phone)"; the Relay side is
  PR 55.
- PV37 (the 3-day wait for a `timeResult`) is confirmed by the owner (2026-12-04).
- PV38 the privacy text (owner, 2026-12-04): docs/privacy.md says a Game appears "as early as the day
  after it ends", no longer promises that published Games are kept indefinitely, and no longer points
  to the Security tab for requests about a published Game (the Security tab stays, for security
  problems). The live public page drops its sentence about removing a published Game's Moves, and
  says a Game enters the log "after it ends"; the redesign below replaces the rest.
- PV29 the Deadline alarm and close-on-read, a departure from "no timer", so abandoned Games end and
  enter the log. PV9 the stale-heartbeat fail-safe. PV27 retention counted from the close by time.
- PV10 Contacts: protocol and Relay only; the phone screens wait for a design review. PV11-PV13 and
  PV23 matchmaking rules. PV32 a rematch of a v1 Game stays v1. PV33 the matched Game's label.
  PV34 the witness branch. PV14 no third-party loads on the page.
- New phone copy (UiCopy, #53): "Play online", "Find an opponent", "Share or enter a code", "FIND
  OPPONENT", "You play whoever else asks for the same days per move.", "Waiting for an opponent",
  "Expires in 7d", "No opponent found", "Opponent found", "OK" on the one-time notice (PV1's text).
- The page's copy (relay/public/index.html), reviewed against PV1-PV4 but not by the owner.

OPEN, NOT BLOCKING
- Owner's list, after 0.7.0 (owner, 2026-12-06). Today a Game whose opponent vanished just ends on
  time after its Days per Move, and nothing reaches the owner about it, or about Relay errors:
  1. An Analytics Engine event of its own for a Game closed by time with no Move (today it counts
     as an ordinary `game_ended:time`).
  2. A Cloudflare email alert on the Worker's errors (a rise in 5xx answers); today's alerts watch
     only request volume and the $10 budget.
  3. A contact line on the ChessFax page, so players can report a problem; today only GitHub
     issues exist.
  4. Feature request (owner, 2026-12-06): Find an opponent splits a sparse pool three ways (1, 3 or
     7 days per Move), so two waiting players with different choices never meet. Offer a cross-match.
     Suggested shape: offer it only to the arriving player ("No one is waiting at 1 day per Move.
     Someone is waiting at 3 days. Play at 3 days?"); accepting takes the waiting Ticket, whose
     player gets exactly what they chose and is never asked. Two arrivals accepting one Ticket: the
     Matchmaker Durable Object serializes them, one wins, the other sees "That player was just
     matched" and keeps waiting at their own choice. Offering to both players instead leaves the
     slower one with a vanished offer to explain. Needs a protocol change (the Matchmaker's answer
     names another waiting time control) and an ADR-sized look at C6/matchmaking.
     In progress (2026-12-07): protocol 2.1 (chessfax/protocol#4, `waitingTimeControls` and
     `POST /v2/match/switch`), the relay (chessfax/relay#18, ADR 0008), and the phone (branch
     `cross-match-app`, decision log PV61; supersedes draft PR 74). The phone offers the days in the
     Relay's offer order (owner, 2026-12-08: the longest wait first, within an hour the nearest). Not released: no version bump
     yet. Once chessfax/protocol tags v2.1.0, move `protocol/` and `PROTOCOL_VERSION` to it (its own PR:
     the tag also carries v3.0's prose; see PV61).
  Also: relay/README.md's dev instructions say `/__scheduled` triggers the seal, but it ignores a
  time; `cdn-cgi/handler/scheduled?cron=5+0+*+*+*&time=<ms>` seals as of that time (checked
  2026-12-06 in a local rehearsal of the first Game).
- Heartbeat spot check (ADR 0006): an abandoned 1-day v2 Game on staging has its Deadline at
  13:36 UTC on 2026-12-05. It should close by time from its alarm and appear in staging's
  2026-12-05 day (sealed 00:05 UTC on 2026-12-06) with ending "time".
- The first request after about a minute idle sometimes failed on the emulator. Suspected, not
  confirmed: OkHttp's `retryOnConnectionFailure(false)` (the same in 0.6.x) meeting a dropped idle
  connection; one retry for idempotent requests is the likely fix, untested. #53 only clears the
  stale "No connection" on the next answered read.
- Not yet observed for real (tested locally or in workerd only): the 00:05 UTC seal cron, the
  01:00 UTC witness workflow (its first run writes witness/2026-12-04.txt on the branch log-witness),
  and a rollback.
- The milestone's domain pass (AGENTS.md): domain-drift reports 0 unresolved after #53, but the
  grilling and domain-modeling pass and the `domain-pass/protocol-v2` tag were not done.
- `PuzzleOwnerMissedTest` ("it slides home") failed once and passed on rerun (FOLLOW-UPS #21).
- DESIGN.md still has the heading "Play a friend (v3 PR 2)" (history; rename if wanted).
- The decision trail of the night: docs/design/overnight-2026-12-04.tsv (one row per decision); the
  brief the builders worked from: docs/design/protocol-v2-brief.md ("BRIEF.md" in the trail). Trail
  evidence named shots/, ci-*.log, release-check.log, staging-*.txt, EMULATOR.lock, tv.mjs or
  lc-wt-*, and command output, builder reports and review reports, is on the build Mac or in the
  session only; each review's outcome is summarised in its PR's comments. Rows marked VERIFIED by eye
  or citing a builder report had no second check. Row times are when the row was written, a few
  minutes after the event.

STATUS: 0.6.2 submitted to Light as Version 11 from fda93c1 (2026-12-04, pending Light's approval); released v0.6.1 (#44, Version 10 pending Light's approval) and before it v0.1.0 (Puzzles), v0.2.0 (the computer), v0.3.0 (Play a friend), v0.3.1 (the v3
review follow-ups, L1-L5, W12/W13), v0.4.0 (#29: Navigation D and layout E, N1-N23 and E1-E15;
the Puzzles page; Captured Pieces from each edge; no coordinate on a marked square, K1; the
computer's Move slides in once), v0.4.1 (#32: ML Kit and its Google dependencies left out of the
APK, T1) and v0.5.0 (#36, versionCode 7, on light-sdk v0.2.0), each a tagged commit on main with a
notes-only GitHub Release. v0.4.1 was the first tag free of the GPLv3 + ML Kit question. The Relay
is live at `https://chess-relay.yarosz.com` (W11, protocol 1.0). In 0.5.0, merged since v0.4.1:
#31 the live WebSocket (v3 PR 3, decision log U1-U6: "Live · Your move" / "Live · Their move" while
both phones have a friend Game open, pushed Moves, presence; the Relay's `/live` unchanged), #33
Takeback at a Result the computer's own Move made, "Takeback · Next" (X1), #34 the user's own
tap-tap Moves slide and a drop lands at once (Z1), #35 Captured Pieces: the bottom Side's end at the
board's right edge, the top Side's at the left, a flip swaps them (J1).
0.5.0 is built on light-sdk v0.2.0, which Light tagged on 2026-10-08 (builder Maven proxy and native-library checks, a resolved-dependency check, tool
manager jobs, Tool signing policy, TOOL_GUIDELINES.md); Light's submission steps ask for the latest
SDK. The bump changed no permission and made one small visible change: the keyboard on Play a
friend's text fields (Enter code, Rename) no longer shows a dictation key (`rememberKeyboardOptions`).
`LightJobResult.Success` takes two more arguments, the SDK's exported file provider left the APK
(opt-in capability now), and the Tool targets SDK 34, as Light's builds now do.
0.5.1 (versionCode 8, on light-sdk v0.2.10): #38, Light's design note (decision log LD1-LD4): Home's
rows at LightOS Heading size with "Play a friend*" (LightOS's notification asterisk) while a friend
Game waits on the user; every text button in caps, in LightOS's bottom bar where it fits (START
GAME, NEW GAME / JOIN GAME, CANCEL, CREATE CODE) and in place under the boards; "Join game" replaces
"Enter code"; one tap starts a new Game against the computer. The SDK bump from v0.2.0 to v0.2.10
renamed the text editor's `initialCaps` to `autoCapitalize`; `gradle.properties` `sdkVersion`
selects Light's builder image. The SDK also offers notifications and push (since v0.2.1; push is
undocumented) and backups (v0.2.3); scheduled alerts are on its `main`, in no tag yet:
FOLLOW-UPS below.
0.6.0 (versionCode 9, on light-sdk v0.2.10; #42, tag v0.6.0 on 5827770):
decision log PD1-PD3. A wrong Move in a Puzzle shows for 550 ms (its tap-tap slide, then 300 ms at
rest), then slides home, as on Lichess; scoring unchanged (A3). Puzzle Difficulty, Lichess's five
steps (Easiest −600 to Hardest +600, default Easier), offsets the Player Rating where the next
Puzzle is chosen: "Difficulty · Easier" first on the Puzzle board's Menu, kept in `puzzles.json`
with no schemaVersion bump. Left out: rating softening by theme, vibration, "Completed", backups.
0.6.1 (versionCode 10, on light-sdk v0.2.15; #44, tag v0.6.1 on fc7a23c): decision log LD5. Light
asked every Tool (email, 2026-12-02; lightphone discussion #335) to build on SDK v0.2.14 or newer
and to move text entry to `editText`, which opens LightOS's coming system keyboard app and falls back
to the embedded keyboard. Join game and Rename use it; Join game is a `JoinStep` machine whose error
reopens the editor with the code kept. Found on the emulator: v0.2.15's fallback editor reports its
result before it pops itself, so nothing may navigate inside `onResult` (worth telling Light; the
maintainer's to post). Checked on two emulators over the deployed Relay: a code joined through the
new editor, then 1. f3 e5 2. g4 Qh4#, every Move pushed live, both Results right.
SUBMITTED: 0.7.0 went to Light's Tool Library on 2026-12-06: build 88c35aff from 592061e (#73, signed
tag v0.7.0, GitHub Release) succeeded in 6 min 11 s (08:12:52 to 08:19:03 UTC) as Version 12 on SDK
0.4.2 (min LightOS 568). The changelog is one line: Play a friend is now Play online; Find an opponent
at 1, 3 or 7 days per Move, or a code; a finished online Game shows a Log code that finds it at
chessfax.com. Light's signed APK (v3 signature, O=Light, CN=com.yarosz.chess, plus a source stamp):
light-trust.json gitCommit 592061e, versionCode 12, buildId 88c35aff, sdkGitRef f43c5f5 (v0.4.2); its
707 shared entries are byte-identical to `mise run light-build`'s APK of the same commit. By the
same day Light had moved Version 12 to beta (the Tool stays "beta", approved), replacing Version 11
(0.6.2, fda93c1) before Light acted on it. Both test LP3s run Light's signed 0.7.0; the Immortal
Game, played on them through Find an opponent, is the first entry of production's Public Log (Log
Day 2026-12-06, sealed 2026-12-07 00:05 UTC, `verify-log.mjs` OK).
SUBMITTED: 0.6.1 went to Light's Tool Library on 2026-12-03: build db7d3d48 from fc7a23c (tag
v0.6.1) succeeded in 6 min 34 s as Version 10 (SDK 0.2.15, pending Light's approval), changelog =
docs/release-notes/0.6.1.md (210 characters). Light's signed APK matches our build entry for entry
(705 shared files identical; the manifest differs only in our local build's emulator serverPackage);
light-trust.json gitCommit fc7a23c, buildId db7d3d48, sdkGitRef caf6f41 (v0.2.15). By then Light had
approved Chess: the Tool is "beta" and Version 9 (0.6.0) is in beta.
SUBMITTED: 0.6.0 went to Light's Tool Library on 2026-11-22: build 453d2f62 from 5827770 (tag
v0.6.0) succeeded in 5 min 44 s as Version 9 (SDK 0.2.10, pending Light's approval), changelog =
docs/release-notes/0.6.0.md (240 characters). Light's signed APK matches our unsigned build entry for
entry (706 shared files identical; light-trust.json gitCommit, buildId and sdkGitRef match). Listing
images and description unchanged. Versions 7 and 8 stayed unpublished; Version 9 went to beta.
SUBMITTED: 0.5.1 went to Light's Tool Library on 2026-11-21: build ff88d0a7 from d49ad52 (tag
v0.5.1) succeeded in 6 min 28 s as Version 8 (SDK 0.2.10, pending Light's approval). Light's signed
APK matches our unsigned build entry for entry (706 shared files identical; Light drops the
non-arm64 libraries and adds its signing files and `light-trust.json`, whose gitCommit, buildId and
sdkGitRef match). The listing images are now the README's three LP3 shots (Home, a Puzzle with its
Hint, a live Game with a friend). The changelog went in shortened to 227 characters (RELEASING.md).
0.5.0 (Version 7, from a9fd300, 2026-10-09): Light accepted it, and its Tool Library team sent the
design note that 0.5.1 answers (2026-11-11).
FOR THE OWNER (none blocks development): Light's build can't install over a dev-signed build (the
signatures differ), and uninstalling deletes the Player Rating, Missed and the Games, so switching
the owner's LP3 to Light's build needs a plan first (carry the files over, or accept the loss).
Like v0.4.1, 0.5.0 carries no ML Kit (T1), so the GPLv3 + ML Kit question doesn't apply to it. The
tags before v0.4.1 all
carry ML Kit; v0.1.0 has no GPL engine, while v0.2.0-v0.4.0 pair GPLv3 Pirarucu with ML Kit.
What remains for Light is whether it signs a GPLv3 Tool; the owner decides what to tell Light.
The listing text should answer TOOL_GUIDELINES.md: Puzzles and the computer are fully offline;
Games with a friend send Moves through the Relay, whose code is in this repo and runs on Cloudflare;
the privacy disclosure is UiCopy.PRIVACY_FRIENDS. The listing images (and the README's
screenshots) were taken on the LP3: for 0.5.0 a Puzzle with its Hint, a live Game with a friend, a won
Game; the README's since 0.5.1: Home, a Puzzle with its Hint, a live Game with a friend.
Optional: Always Use HTTPS/HSTS on the Relay's zone (the Worker already refuses plain HTTP, L3).
NEXT MILESTONE (owner, 2026-11-21): notifications ("Your move" in a friend Game while Chess is
closed: a periodic sync job or Relay push, `POST_NOTIFICATIONS`; light-sdk `notifications`, since v0.2.1)
and backups (light-sdk docs/backups: Tool Manager `canBeBackedUp` for the save files).
  Notifications design, owner rulings so far (2026-12-03): LightOS 600 supports SDK notifications, and
  a Tool with an active one gets an asterisk in the toolbox. Use `notifications.post`/`cancel` (one
  per Tool), not `schedule` alerts (they wake the screen); push is still undocumented. Copy: one Game
  "Your move" / "<Opponent Label> played <SAN>", several "Your move" / "N games". Events: the user's
  Move, a draw offer, a rematch offer, a code joined, and a Game the opponent ended (resigned or timed
  out). Ask POST_NOTIFICATIONS the first time a friend Game is created or joined. Adaptive sync
  cadence approved: 15 min, 30 min, 1 h or 3 h by the opponent's last Move (`enqueuePeriodic`
  replaces the schedule). Deadline reminders before a Game times out: approved as recommended. Chess
  gets its own switches, at least one and possibly one per group of events, since LightOS has no
  per-Tool notification settings ("attention is a precious commodity"). Open: which groups start
  off, and the reminder times. BUILT in PR 75 (PV52, 2026-12-06), with Match found (owner,
  2026-12-06); the open two are decided there, owner to confirm.
  Time running out (owner, 2026-12-03; option B chosen 2026-12-04): a Game ends for both players
  when the Deadline passes, lost by whoever ran out, with no claim. Today a late Move is accepted
  and only a tapped claim ends the Game (R3). Decided: the Relay refuses a Move after the Deadline
  with `time_up` (a check when the request arrives, no timer) and both phones derive the loss, so
  the Relay still writes no Result (ADR 0002 holds). Outage grace: the Relay records a heartbeat
  every few minutes from a scheduled trigger and extends any Deadline that falls in or near a gap by
  the gap's length, so an outage never loses a Game; a phone that can't reach the Relay shows that,
  never a loss. Needs protocol v2 for new Games, a spot check that the heartbeat sees real gaps, and
  an ADR.
  Live-ready (owner, 2026-12-04; live play itself is not planned): protocol v2 replaces Days per
  Move with a typed time control, `{kind: "correspondence", days}` now and room for `{kind: "live",
  base, increment}`, on Games, matchmaking tickets and log entries; a phone refuses a Game whose
  kind it doesn't know. The time ADR states the Relay is the authority on time, never on Results (a
  live flag would be a `time_up` fact from the Game's alarm; phones derive the Result, ADR 0002
  holds). The log carries no per-move timing for any kind: an entry names its time control and day
  numbers, and clock times stay on the Relay under RETENTION_MS.
  Strangers (matchmaking, still parked behind C6; owner, 2026-12-03): the owner ruled LP3-only proof
  is not needed; abuse protection is layered instead: a WAF rate-limit rule per IP, Workers rate-
  limit bindings per IP and per Seat (a ticket weighted above a sync), hard caps in a Matchmaker
  Durable Object (one open ticket per Seat), Cloudflare spending limits with email alerts on Workers
  and Durable Objects, and losing on time to clear abandoned Games. Analytics (owner, 2026-12-04):
  counts per event and route in Workers Analytics Engine (no address, Seat or Game; 3-month
  retention), plus one daily summary the Matchmaker computes inside the Relay (distinct sources,
  top-source share); per-source counters never leave the Relay and are keyed so the IP is never
  stored. Needs a note against C6. Findings behind it (2026-12-03): Android key attestation works on
  one LP3 (Google RKP chain, app id = package + signing cert) but a second retail LP3 is refused by
  Google ("Device not registered", RKP 444), so it can't gate every owner; the LightOS service token
  is a local random id (light-sdk `LightSdkService`), not verifiable off the phone. The owner asked
  Light whether it can issue a token a server can verify; LP3-only stays optional on that answer.
  Who sees a Game (owner, 2026-12-04; revised the same day, superseding "Play a friend stays
  private"): Puzzles and Play the computer never leave the phone; every Correspondence Game, however
  its players met, goes into a public log the next day. "Friend" and "stranger" name how players
  met, not a policy. Online play becomes one path (owner, locked 2026-12-04): Play online, then Find
  an opponent (the Relay pairs two waiting phones) or Share or enter a code (an Invite Code, one
  use, 48 hours). No per-Game choice: privacy comes from a Puzzle, the computer or a real board. The
  stance ships first, in 0.6.2 (owner, 2026-12-04): its About line and docs/privacy.md say online
  Games are public and will be published (moves and result, never names or times of day; the log
  shows roughly which days a Game was played), so every Game from 0.6.2 on may enter the log; no
  cut-off is stated. The log: one batch per day, chained by day (each fingerprint covers the day
  before) and witnessed daily on GitHub; entries ordered by hash within a day; an entry holds the
  moves, the result, day numbers counted from the first move and a hash of the Game ID, never a time
  of day, the pairing, Seats or a rematch link; entries are never deleted. The Relay's own copy of a
  Game (Seats, times, rematch link) is still deleted within 30 days of the last thing either phone
  sent it (RETENTION_MS). A one-time notice when Play online first opens. Rule: nothing finer than a
  whole day and never a time of day, in the log or on the public page. The phone checks the next
  day's log for its Game (a signed inclusion receipt is proposed). Before Play online ships: new
  privacy wording (About, README, docs/privacy.md: draft copy "Online games appear in a public log
  the next day, without names or times"; "never stores" the IP stays) and an ADR. No user-facing
  removal (owner, 2026-12-04). Redaction (owner, 2026-12-04): the log is promised permanent;
  architecturally, each entry chains a hash of the Game and the moves are stored beside it, so the
  operator alone could delete the moves and keep the hash (the chain still verifies) for a Game
  published by mistake or a legal order. Privacy wording (owner, 2026-12-04): drafted with the ADR,
  approved there, shipped with Play online.
  Open design, pairwise contacts (owner asked for it, 2026-12-04): any two players can play again
  after any gap with no global identity. A contact is a random secret held only by the two phones,
  stored with the Seat secrets outside every backup path. It is created when a code is entered
  (automatic) or after a matched Game when both phones tap "Play again sometime" (mutual only; the
  Relay passes the secret through the finished Game and forgets it). Later invites open at an id
  each phone derives from the secret (an HMAC with a counter), which looks to the Relay like any
  invite with a 48-hour expiry; the other phone checks its contacts' next ids on each sync. One open
  invite per contact; deleting a contact forgets the secret and the other side is never told. The
  contact's name stays on the phone, like the Opponent Label. Pairwise pseudonymous: the two can
  recognise each other, no one else can, the Relay included. Needs a protocol v2 endpoint (invite at
  a derived id), with the Time running out change above.
  0.6.1 on an LP3 (LightOS 606, 2026-12-03): Join game reopens on a refused code with the text kept,
  back leaves, Rename opens prefilled with SAVE; LightOS 606 has no keyboard app, so the SDK's
  embedded keyboard shows, as designed.
FOLLOW-UPS (low, from code review; none blocking):
- LightOS's "Allowed Tools" setting has four values: Default Only, Community Tools (Light-approved),
  Built with SDK (Light-signed) and All Tools. The SDK v0.2.0 emulator's LightOS defaults to
  Community Tools, which hides unapproved or dev-signed Tools in the Tool Manager and rejects their
  LightOS service token ("Rejected GetToken from unverified caller"). Chess's emulator still runs
  the LightOS app from before v0.2.0; if it is ever upgraded to v0.2.0's, set Settings > Allowed
  Tools > Built with SDK (or All Tools, for a dev-signed build).
- Later: Light's backups (discussion #255), once its SDK side ships.
- Games with a friend don't slide Moves yet (Z1 left `FriendOwner` out; slides come when that code
  is rewritten).
- `EngineTest` "every attach gets the same engine thread" flaked once; passes on a rerun.
- Nits left in the #21, #22 and #26 PR comments, below.
- #21: drop a kept Missed tap on `onAppPause` too; a single-threaded main dispatcher in
  `PuzzleOwnerMissedTest`; tests for two taps, leave-return-tap and a failing check; make
  `replayMissed`'s `whenLanded` non-null.
- #22: measured by ink rather than box, a 16 dp Captured Pieces drawing might fit (0.9 dp either
  side); the size stays 15 dp by E13's box rule.
- #26: define the slide's kept time once on `Motion`, so `PuzzleOwner`'s and `GameOwner`'s
  `SLIDE_KEPT_MS` can't drift; test that the slide stays published at least its minimum.
- v3 review: `localhost` is accepted by `RelayConfig.allowed` but not by the debug network security
  config; a cold-started `friend-send` job REPLACEs itself once (FriendOwner init).
- Navigation D: `Rows.HEIGHT` (48 dp) is the wheel step while Home's and the pages' rows measure
  about 53 dp, so a detent scrolls slightly under a row (predates Navigation D).
LP3 CHECKS. Done for 0.5.1 on 2026-11-21, in Akkurat on LightOS 592: Home at Heading size and
"Play a friend*"; the caps action rows and bottom bars against Light's mock-ups; About "Chess
0.5.1"; on SDK v0.2.10's text editor (no external keyboard app on 592, so the built-in keyboard),
Join game answers "No such code" in its title and keeps the field, and Rename's SAVE stores the label.
Done on the LP3 on 2026-10-03, in Akkurat: the arrow's ink at pixels 48-82, with the
Menu mark level with it; Home's first view (five rows fit); the Pieces preview in a board's Menu; a
fast scrub back past a Review's start leaves the brightness alone (N20); each button's target is the
whole row (#22: Hint and Solution span 1056-1240 px). Still open, to confirm or drop: the widest
top-bar title ("Tap a piece, then a square", 234 of 240 dp in the stand-in; it shows only on a first
Puzzle); the click on the live Position still toggles the flashlight (owner); Akkurat's label ink
under a crowded Captured Pieces row with a descender label (Accept, Retry), no clipping at the
bottom edge (E13-E15; needs a Correspondence Game); a Correspondence Game's Menu under Navigation D,
and the rounded Piece Set on a Correspondence Game (need a second phone); in play, the computer's
Move doesn't slide again after the Menu (#26) and a Missed replay opens at once (#21); a Result's
two lines and "Rematch · Accept · Decline" fitting the action row. From v1: the greys and both Piece
Sets on the physical panel (owner's eyes or photos), and Hint taps during a reply don't delay it.
Done for 0.5.0 on 2026-10-09: installed over the dev build with its data kept; the Player Rating in
parentheses, Home's row plain "Puzzles", About "Chess 0.5.0".
DONE (details in the PRs and the decision log): the v1 stack and 0.1.0 (LP3-checked 2026-09-29),
the v2 forward merge (M1-M7) and 0.2.0, the Relay deploy and v3 (#3, #10 P3) and 0.3.0, 0.3.1, then
#16-#26 above.
LAST SESSION: 2026-12-04, night (protocol v2 built, merged and deployed; MORNING above). Before it, 2026-12-04 (the visibility ruling and log design, 2026-12-04; before that, 2026-12-03: 0.6.1: Light's system keyboard through editText, SDK v0.2.15, LD5; then the
"Your move" notification design, in progress)

## HANDOFF (read first when resuming)
- Every feature branch (the v1 stack, v2's engine, Levels, record, Book and game screen, v3's
  Relay, client and Play a friend) is merged to main and released. Rulings: decision log "v2 PR 4"
  (R4.1-R4.17), "v3 PR 1" (V1-V15), "v3 PR 2" (W1-W10, Y1-Y14), "v3 PR 3" (U1-U6), X1, Z1, J1;
  screens: DESIGN.md.
- Merged (#31, in 0.5.0): v3 PR 3, the live WebSocket (`/live`, G3; decision log U1-U6): a
  socket per process for the board on screen (`LiveOwner`, `LiveConnection`), "Live · Your move" /
  "Live · Their move", and Y12's one-minute board sync only while the socket is down (U3).
  Checked on an LP3 against the emulator on the deployed Relay (#31's comments: Live on both,
  Moves pushed both ways, U1's grace, pause). Earlier, on the LP3 (2026-09-29): LightOS disables
  Doze. A one-off friend-send job delivered a Move that had failed to send once a local Relay was
  back (via adb reverse), with no user action, and a second phone on the JVM saw it.
- For the maintainer: the privacy wording is approved (UiCopy.PRIVACY_FRIENDS, docs/privacy.md,
  ADR 0004), with v3 PR 3's presence sentences (U4) approved on 2026-10-03; still ask Light whether
  a privacy statement is needed. That wording is due to be replaced before Play online ships (see
  "Who sees a Game" above).
- Deferred from PR 4: "Play from here" (F7) from a Puzzle's start (R4.15: its own entry on the
  puzzle screen, a decided-Position test, "Ends your current game"); a draw offer while the computer
  thinks (R4.5: on the user's Move only); exact replay at Level 8 (clock-bound). Not measured: the
  strength effect of clearing the engine's table before each Move at Levels 1-7 (R4.8), so a rerun
  of LevelCalibrationTest with the same clearing would confirm the Level gaps.
- Parked (2026-09-28): a standalone CC0 Polyglot book repo. A CC0 book already exists (the jja
  books, CC0 by their author, built from the Lichess database; no checksums, 50 KB-339 MB). Ours
  would add a small reproducible book with a published checksum, but its builder compiles the rules
  core and Book reader, so publishing it means relicensing those to MIT. Revisit only if asked.
- Slated for a follow-up, not scheduled (maintainer, 2026-09-28):
  - "Play a stranger" (now Find an opponent, under Play online), v3.x after friend play ships. It is
    anonymous matchmaking with no accounts and no visible lobby: the Relay's matchmaker hands a
    waiting ticket to the next phone that asks, and both get seats as if a code were redeemed. It
    reopens C6 ("friends only"), so it gets an ADR. Open: ticket expiry (about 7 days), matching on
    Days per Move only, an optional coarse strength band, one ticket per phone, and the brief IP
    rate limit. No chat keeps harassment out; timeouts handle stalling.
  - LP3-only play can only be an honour rule, because the Relay can't tell an LP3 from a sideloaded
    APK.
- Working rules learned:
  - Builders run with `isolation: worktree`. The orchestrator must not EnterWorktree while a
    non-isolated agent works in its worktree: that moves the harness pin and blocks the agent.
  - 1Password signing sometimes needs the maintainer at Touch ID: on "agent returned an error",
    leave work staged and ask; never commit unsigned.
  - Long gradle and light-build runs go in the background (the maintainer backgrounds long blocking
    commands).
  - The LP3's serial is in the umbrella PLATFORM.md (never in this public repo). Take the lease with
    noclobber and message the Reader session before and after (Doom is finished, 2026-09-28). The
    chess emulator is LightPhone3-chess on emulator-5556; never touch 5554.
- Waiting on the maintainer (none blocks development):
  - Light: a GPLv3 Tool (ML Kit is out of the APK since T1); production push; an
    alert/badge method; a privacy statement; listing requirements; the SDK's 1 s splash; and the
    scanner's bare-`javaClass` gap (light-sdk).
  - The submission through Light's dashboard: 0.5.0 (SDK v0.2.0, no ML Kit) submitted on
    2026-10-09, awaiting Light's approval (STATUS); whether Light signs a GPLv3 Tool is the owner's
    to raise with Light.
  - Maybe: release the CC0 opening Book as its own repo (builder MIT, book.bin CC0) after checking
    whether a CC0 Polyglot book already exists.
  - Stockfish: installed (Homebrew, 19) and run on 2026-09-29; the UCI_Elo fit was not consistent,
    so still no Elo labels (decision log "Stockfish calibration (2026-09-29)"). Next try, if wanted:
    a 3M-node gauntlet, about 15 hours of the Mac with 8 threads.

## Where things are
- Design: `CONTEXT.md` (glossary), `docs/adr/0001-0004`, `docs/design/decision-log.md`. The log
  holds every ruling and each contradiction it resolved; read it before reopening a decision.
- Repo: the light-reader template (`AGENTS.md`, `mise.toml`, `scripts/ci.sh`, `light-build.sh`,
  `emulator-build.sh`, `domain-drift.sh`), light-sdk submodule at v0.2.0, `tool/lighttool.toml`
  (com.yarosz.chess, portrait, serverPackage com.lightos, INTERNET only for the Relay: W1).
- Rules core: `tool/src/main/kotlin/com/yarosz/chess/rules/` (pure Kotlin). Perft exact on the start
  position, Kiwipete and positions 3-6; property tests over 400 random Games. `-Dperft.deep=true`
  adds Kiwipete d5 and position 6 d5.
- Board: `tool/src/main/kotlin/com/yarosz/chess/board/`. `PositionView` (Compose Canvas),
  `MoveInput` (pure input state machine), `Review` (wheel), `Shades`/`Marks` (constants,
  `ShadesTest` enforces D10), `Strip`, and `PieceVectors`, generated by `scripts/build-pieces.py`
  from `art/pieces/geometric` and `art/pieces/rounded` (original drawings, CC0; the Piece Set picks
  one; CI runs `--check`). `DESIGN.md` holds the values, the marker readability rule and the input
  decisions; copy lives in `UiCopy`.
- Puzzle flow: `puzzles/Attempt.kt` (pure state machine: A3-A6), `PuzzleFlow.kt` (scoring,
  selection, Missed, Reset rating, the F1 carry-over), `Glicko2.kt` (checked against Glickman's
  worked example), `PuzzleData`/`PuzzleStore` (`puzzles.json`: temp + rename, `.bak`, lenient read).
  `PuzzleOwner` is the process-wide owner (clock, file, keep-screen-on); `PuzzleScreen` and
  `MenuScreen` are views onto it (`ChessScreen` split into `PuzzleScreen` and `GameScreen` under
  Navigation D, N1-N10). DESIGN.md "The puzzle flow" lists the choices the log doesn't make.
- Pack: `scripts/build-pack.py` builds `tool/src/main/assets/pack/` (25 Band files + manifest.json,
  46,971 Puzzles, 6.5 MB) from the pinned 2026-09-09 dump; `docs/pack.md` says how and why. Bands
  the A1 filter leaves short are filled from R1.4's filter (13,264 Puzzles, counted per Band in the
  manifest): a ruling for the next product review. Loader: `tool/src/main/kotlin/com/yarosz/chess/
  puzzles/` (`Pack`, `Puzzle`); `CommittedPackTest` parses every Puzzle with the rules core.
- Engine spikes (deleted 2026-12-06; in the git history under `spikes/`, results in the decision
  log): Pirarucu (viable, ~3050 CCRL, 1.85M nps on a Mac core) and Karballo (viable, ~400 Elo
  weaker, 1.5/20 head-to-head). Pirarucu is the v2 engine; Karballo is the fallback for a fully MIT
  Tool. What the Level calibration uses of the Karballo spike is now `scripts/karballo-anchor/`.
- Release: `RELEASING.md` (checklist), `scripts/release-check.sh` (`scan`, `apk`, `run`,
  `upgrade REF`) driving the emulator through `scripts/release-drive.py`, `docs/release-notes/`.
  The scan takes private patterns from a file outside the repo (`RELEASE_SCAN_PRIVATE`). About's
  copy is `UiCopy.about`; NOTICE carries the same library list.

- Engine (feat/v2-engine): `tool/src/main/kotlin/vendor/pirarucu/` from `scripts/vendor-pirarucu.py`
  (`--check`, `--parity`; provenance and changes in `vendor/pirarucu/README.md`); `engine/` holds
  `Engine`, `PirarucuEngine` and `EngineHost.shared`. `ParityTest` pins upstream's fixed-depth node
  counts. Benchmark: `src/benchmark/.../bench/` (the `benchmark` build type only), `mise run bench
  <serial>` (`-d`: debuggable twin), `mise run bench-jvm` (Mac: ~1.9M nps, depth 14 in 195 ms P50),
  `scripts/bench-test.sh`. LP3 (non-debuggable): 558K nps P50 / 862K P90, depth 14 in 693 / 1,151
  ms, 3 s reaches depth 18 / 22, A78 cores 6-7, heap limit 128 MB, thermal 0; 3.6x the debuggable
  build. Facts and choices: decision log, "v2 PR 1" and "v2 PR 2".
- Game record (v2 PR 5 core, feat/v2-record): `tool/src/main/kotlin/com/yarosz/chess/games/`.
  `GameRecord` (Game + Side, Level, ThinkTime, Takebacks, Game Hints), `Pgn` (writer + reader; tags
  and comment commands in its KDoc), `GameData`/`GameStore` (`games.json`: the Game in progress as
  PGN + FEN checkpoint, the last 50 finished). Shared save pattern in `SaveFile` (PuzzleStore uses
  it too). The game screen (feat/v2-game) wires it; the record also keeps the Game's seed and the
  computer's evals. Choices: decision log, "v2 PR 5 core".

- Book (feat/v2-book): `tool/src/main/assets/book/` (`book.bin`, Polyglot, 7,082 entries, 113,312
  bytes, + `book-manifest.json`) from the pinned CC0 Lichess 2018-01 dump, streamed by
  `scripts/build-book.sh` (`mise run book`) through `scripts/book-build/` (Kotlin, our core).
  `Position.polyglotKey` (`rules/`, table from `scripts/polyglot-random64.sh`), `book/Book` (reader,
  shared with the build) and `book/BookPolicy` (per Level, pure, seeded). `docs/book.md`; decision
  log "Opening book rulings" and "v2 PR 6". The game screen (feat/v2-game) calls BookPolicy first
  and stores the seed with the Game (PGN tag `Seed`).
- Game screen (feat/v2-game, v2 PR 4): `games/GameFlow.kt` (pure: `GameState`, `GameFlow`,
  `DrawJudge`, `ComputerReply`; `GameFlowTest`), `GameOwner` (process-wide: the computer on
  `EngineHost.shared`, Game Hints, the clock, `games.json`), `ModeOwner` (`mode.txt`: the mode last
  used), `GameStrip` (the strip by context; StripFitTest), `GameScreen`, `MenuScreen` (game Menu,
  new-game page, Games, Moves), `GameReviewScreen` (a finished Game). DESIGN.md "The game screen";
  decision log "v2 PR 4".
- Levels (feat/v2-levels): `engine/Level.kt` (Level -> node budget, depth cap, N, margin;
  ThinkTime), `engine/LevelPlayer.kt` (the pick, seeded per Game and Ply; MoveNow;
  `LevelMove.trueScore` for G1), `EngineHost.play`. Calibration: `LevelCalibrationTest`
  (`-Dcalibrate=blunders,random,ladder,anchor`), `scripts/level-elo.py`, Karballo line server
  `scripts/karballo-anchor/flat/serve`. Values, tables and method: `docs/levels.md` and decision log
  "v2 PR 3". No Elo labels: neither Karballo nor Stockfish's UCI_Elo (`-Dcalibrate=stockfish`,
  decision log "Stockfish calibration (2026-09-29)") gives a consistent fit.
- Licence: GPL-3.0-or-later, relicensable later. Outside code needs a copyright assignment
  (CONTRIBUTING.md).
- Emulator: AVD `LightPhone3-chess` on emulator-5556 (`scripts/emulator/RECIPE.md`). Scripts find it
  by AVD name (`scripts/chess-emu.sh`, `CHESS_AVD`). Never use emulator-5554, which belongs to the
  Reader. On a fresh boot, dismiss the ImmersiveModeConfirmation dialog
  (`mise run ui tap "GOT IT"`). The LP3 is shared through the lease in the umbrella PLATFORM.md.
- Correspondence client (v3 PR 1, feat/v3-client): `tool/src/main/kotlin/com/yarosz/chess/relay/`
  and `correspondence/`; tests in the same packages under `tool/src/test/` (`FakeRelay`,
  `FlakyTransport`, `Phones.kt`). Decision log "v3 PR 1". The live socket (v3 PR 3):
  `correspondence/LiveConnection.kt` (pure) and `LiveOwner.kt`, the `LiveConnector` seam in
  `relay/RelayTransport.kt`, FakeRelay's live sockets; decision log "v3 PR 3".
- Relay (v3): `docs/protocol.md` v1.0 is the wire contract; `relay/` is the Worker +
  `CorrespondenceGame` Durable Object (`cd relay && npm test`, Node >= 22), deployed and live at the
  W11 URL (relay/README.md "Deploying").

## Next
After 0.5.0: the follow-ups in STATUS. Also open, unscheduled:
1. On the LP3: a photo of the shades through the grayscale filter (D10), and `signoff/lp3` in
   `ci.sh`. Time to the first Puzzle on resume was about 1,035 ms (2026-09-28, debug build), just
   after LightActivity's 1 s splash (target <= 1.5 s, decision log "v1 PR 4 rulings").
2. For the next product review: with RD 500, volatility 0.09 and one Puzzle per rating period, the
   deviation settles near 73-74 (about 48 Puzzles to lose the parentheses), so the 45 floor is never
   reached.
3. v2.x: "Play from here" (F7, decision log R4.15).
4. Licence: settled for ML Kit by T1. Light's SDK pulls in Google's proprietary ML Kit barcode
   library (~20 MB) for its QR scanner, which Chess never shows; `tool/build.gradle.kts` excludes it
   with Play services, Firebase, Data Transport and CameraX (lightphone/light-sdk#178), so a GPLv3
   Pirarucu no longer shares the APK with it. Open for Light: will it sign a GPLv3 Tool. Karballo
   (MIT) stays the fallback.
5. DONE (2026-12-05, decision log PV44): "Update Chess" and the waiting Move. A NEEDS_UPDATE stop
   now records the Tool's version (`Halt.toolVersion`); a Tool of another version lifts it on load,
   reads the Game again and sends its Pending Entry (`UpdateChessTest`). Checked on the emulator
   against a local Relay: stopped, still stopped after a relaunch of the same version with no request,
   and resumed with the Move stored after an install with another version.
6. On the LP3, before How to play opens at launch (PV82): which way the wheel's rim moves for
   KEYCODE_WHEEL_CCW (317, back on the board), so the tab's arrow points the way to turn
   (`WHEEL_BACK_TURNS_DOWN` in `OnboardingScreen.kt` says down; inferred, not seen); and whether the
   tab's height and place sit beside the wheel. Then the launch gate and how to tell a new player.

## Open outside questions (none blocks development)
- Light: will they sign a GPLv3 Tool; is production push live for Tools; is an alert or badge method
  planned; is a privacy statement needed; what does a listing need?
- light-sdk: the reflection scan misses a bare `javaClass` call (`LightSdkPlugin.kt:156` at
  v0.2.0). Under Light's AI policy, the maintainer must report it personally.
- light-sdk: every Tool's APK gets INTERNET, CAMERA and six more permissions merged in from the
  SDK and its libraries (OkHttp, `sdk:ui`'s own manifest, WorkManager, Media3), whatever
  `lighttool.toml` declares. So About says "Chess never uses the network" rather than "No network
  permission" (D5 holds for what the Tool declares). The SDK also brings Google's proprietary ML
  Kit barcode binary (`libbarhopper_v3.so`, about 20 MB across four ABIs) for its QR scanner; Chess
  excludes it (T1: the release APK went from 29.4 MB to 7.4 MB). lightphone/light-sdk#178 asks for
  the scanner to be opt-in; the CAMERA permission stays until it is, since `sdk:ui` declares it.
