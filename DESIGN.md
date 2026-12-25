# Design notes

Tunable values and the rules behind them. Rulings live in `docs/design/decision-log.md` (cited by id);
this file holds the constants we expect to adjust from measurements on the Light Phone III, and the
small decisions v1 PRs 3 and 4 made that the log doesn't cover.

## Navigation (N1-N20)

LEFT always leaves (toward Home), RIGHT always opens this board's Menu, and a fixed Home list goes
places. No gestures. Rulings: decision log "Navigation D" and "Puzzles page and Pieces".

- Home (`HomeScreen`, the `@InitialScreen`): LightOS's top bar titled "Chess" with no back arrow, then
  the rows `HomeRows` gives (N11): "Puzzles", "Play the computer", "Play online"
  ("Play online*" while a row of Play online has Unseen News, PV62; only with the Relay URL set), "History" (PV73: the page of finished Games), "Settings"
  (PV72; "Settings*" after an update until What's new is opened, PV75). Home shows no
  Player Rating (Q1): the Puzzles page does. System back from Home closes Chess.
- The Puzzles page (`MenuPage.PUZZLES`, rows from `PuzzlesRows`, N12): the top bar with the back
  arrow and the title "Puzzles", then a first row that says what it does, "Missed · 3", "Past
  Puzzles" and "Player Rating · (1176)" (in parentheses while provisional, Q1). The first row, from the Puzzle flow's state
  (`PuzzlesRows.start`, then `PuzzleFlow.toRated` on a tap):

  | State | Row | A tap |
  |---|---|---|
  | An Attempt under way, Try Mode included | "Continue Puzzle" | opens the board |
  | The rated Attempt at its Result | "Next Puzzle" | the next Puzzle, then the board |
  | A Missed replay on screen | "Back to the rated Puzzle" | ends the replay, then the board |
  | Before the seed, or after Reset rating | "Start" | ends a Missed replay, then the board, which asks the seed (D4, N22) |
  | The Pack used up, a Missed replay or not | "Every Puzzle is finished" | nothing: a plain line (N22) |
  | `puzzles.json` not read yet | "Continue Puzzle" | the board, which waits for it |

  "Missed · 3" counts only the rows that replay: a Puzzle the Pack lost is left out (N13, N23).

- Missed (N13, N23): as before, but a row whose Puzzle the Pack no longer has is a lightened line.
  The background read (`PuzzleOwner.prefetchMissed`, when the Puzzles page or Missed opens) finds
  such rows, reading each Band file at most once, and never looks for one again in the process. A
  tap reads no file: on a lost row, or one the read hasn't reached yet, it starts nothing and the
  page stays.
- Past Puzzles (N14): the rated Attempts, newest first, read-only, up to 100 (`HISTORY_CAP`).
- Player Rating (N15): the rating, "The parentheses go after about 50 rated Puzzles." while it is
  provisional, and Reset rating ("Tap again to reset").
- Settings (`MenuPage.SETTINGS`, rows from `SettingsMenu`, PV72): the top bar with the back arrow
  and the title "Settings", then "Pieces · Geometric" (the board Menus' row with its set drawn, N17,
  N19; a tap moves to the next set and the page stays), "Notifications" (only while Play online is on
  and Chess can notify; opens the Notifications page, PV52) and "About" (opens About). Pieces stays
  in every board's Menu too.
- Launch (`Navigation.launch`, N16): the place last used (`mode.txt`) is pushed over Home on the
  activity's first show, before Home is drawn: for Puzzles the Puzzles page and the board over it
  (so Chess opens on the board and back walks down the levels), else the computer's board or the Play
  online page (the Puzzle when the Relay URL is empty). The launch doesn't write `mode.txt`; opening
  the Puzzles page, the board, the computer's board or Play online does.
- Depth (N16): Home; a place (the Puzzles page, the computer's board, Play online, History, Settings,
  What's new); a
  page or board over it (the Puzzle board, Missed, Past Puzzles, Player Rating, a Correspondence
  Game's board or an invite, Games Review, About and Notifications under Settings); a detail over that (a board's Menu and its pages).
  Play the computer with no Game in progress opens the new-game page, and Start replaces it with the
  board; Reset rating and a Missed replay replace their page with the Puzzle board, over the Puzzles
  page. Home and the Puzzles page each open places through a `HomeNavigator`, whose pushes never sit
  over a board (`overGame` false), so nothing they open lets the computer think.
- Every Menu page is its own screen (S3, N6): the computer's Moves and New game, a Correspondence
  Game's Moves and Rename. A second tap ("Tap again to resign") changes its row in place.
- The wheel (PV80): every page leaves it with LightOS, for brightness, and scrolls by touch only.
  Home's rows fit the LP3 (40 dp top bar, 16 dp, then up to six 53 dp `Heading` rows, LD1,
  `HomeTest`; with beta on, its seventh row, Beta feedback, sets every row's padding to 7 dp in place
  of 10 dp, 47 dp rows, until the owner rules, PV98), as do the Puzzles page, the Player Rating page, Settings (`SettingsTest`) and the
  Puzzle board's and Games Review's Menus; Missed, Past Puzzles and the Game Menus may scroll.

## Layout (R1.8, layout E: E1-E3, E12-E14)

The LP3's app area is 1080 × 1168 px at 480 dpi: 360 dp wide, about 389 dp tall. Every board (a
Puzzle, the computer's Game, a Correspondence Game, Games Review) is laid out the same way, top
to bottom (decision log "Layout E"):

- Top bar (E1, `BoardTopBar`): light-sdk's `LightTopBar`, 3 grid units (40 dp) tall. It has
  `LightIcons.BACK` at the left ("Back", `goBack`, in every state), the status as its title (`Fine`,
  centred, at most 18 grid units, 240 dp, on up to two lines, E3), and at the right N4's three
  squares where the board has a Menu (`PuzzleStrip.menu`, `GameStrip.menu`, `FriendStrip.menu`;
  N17: every board, but not in a Game's Review). The squares are drawn by a painter as the SDK's right
  button, in a 40 dp square box ending one grid unit in, centred on the
  bar's middle, their ink ending 16 dp from the edge.
- Board: 312 dp square (8 × 39 dp, 117 px squares), centred with 24 dp either side, directly under
  the bar (40 + 312 = 352 dp of 389).
- Action row (E2, E12, E13, `ActionRow`): the rest, 112 px (37.33 dp) of the 1168 px app area. It has
  no arrow, mark or status. On a Game's board it has two lines:
  - The Captured Pieces' line (E12, P3), 18 dp: the drawings 3 dp under the board's bottom edge, 15 dp
    tall (`BarLayout.PIECES_LINE`), across the board's full width. The bottom Side's end files in
    from the board's right edge, the top Side's from its left edge (J1). It depends on nothing but
    the captures and the Ply shown, so it moves only when a piece is taken or Review steps.
  - The buttons' line (E13, LD3), under it: this moment's buttons (the tables below), in LightOS
    `Button` text, all caps ("HINT", "TAKEBACK", "SEND"), centred as a group on the screen, each
    target the row's full height (the pieces take no touches). The labels' ink, 0.711 em (19.45 dp
    `Button`: the capitals' height on Roboto Medium, and no descenders), is centred between the
    drawings' own ink, which stops 2.1 dp above their box (every piece at 38.7 of its 45 units,
    `CapturedRowLayout.INK_BOTTOM`), and the app area's bottom edge (`BarLayout.buttonLine`): about
    3.8 dp clear of each. Akkurat touches only with capitals past 0.906 em or an overshoot past
    0.195 em below the baseline.
  On the Puzzle board, which has no Captured Pieces, the buttons' line is the whole row: the same
  centred group, the ink in the row's middle, each target the row's height (E14).
- When every Puzzle is finished: the top bar alone.

`StripFitTest` measures every board state in the bar and the row, and the two lines' vertical budget
(E5, E15). The emulator's window runs to 1240 px under its gesture area, so its action row is 61 dp,
not the LP3's 37.33: the vertical budget is checked on the LP3 or by the test, not on the emulator. The pages
without a board have LightOS's top bar and, for their text buttons, LightOS's bottom bar (LD2, LD3).

The Side at the bottom is a parameter of the board view (`PositionView(bottom = ...)`). The puzzle
flow puts the side to move after the setup Move at the bottom (A5). The game screen puts the user's
Side at the bottom; "Flip board" in the Menu turns it (D10, v2), and the flip is kept in `games.json`.
The Captured Pieces row follows the board as drawn: a flip swaps its two ends (P3, J1).

## Palette (D10)

Every colour is a gray level, so a screencap, taken before LightOS's grayscale filter, shows what the
panel shows. The constants live in `tool/src/main/kotlin/com/yarosz/chess/board/Shades.kt`, and
`ShadesTest` enforces every floor below. All values are starting points to tune on the LP3, with one
photo of the panel as the final check.

| Constant | Level | Hex | Used for |
|---|---|---|---|
| `LIGHT_SQUARE` | 216 | `#D8D8D8` | light squares (R1.7) |
| `DARK_SQUARE` | 140 | `#8C8C8C` | dark squares (R1.7) |
| `LAST_MOVE` | 178 | `#B2B2B2` | both squares of the last Move (A5) |
| `MARKER` | 30 | `#1E1E1E` | dots, capture rings, check ring, selection border, corner marks, drag outline |
| `COORDINATE_ON_LIGHT` | 90 | `#5A5A5A` | coordinates on light squares |
| `COORDINATE_ON_DARK` | 240 | `#F0F0F0` | coordinates on dark squares |
| `PICKER` | 240 | `#F0F0F0` | promotion picker cells; the rest of the board is dimmed with `MARKER` at 60% |
| `CAPTURED_BLACK_BODY` | 150 | `#969696` | the body of a captured black piece in the Captured Pieces row (P3), at least 60 from the black ground and from white |

Floors, in gray levels:

- The two squares are at least 60 apart (76).
- The last-move shade is at least 25 from both squares (38 from each). One shade serves both
  squares, halfway between them, and the corner marks carry the rest.
- Marker readability, the rule `ShadesTest` checks: a marker's level is at least 60 (the squares'
  own floor) from every ground it can be drawn on, which is the light square, the dark square and the
  last-move shade (186, 110 and 148 here); every marker stroke is at least 2 dp thick; a dot is at
  least 8 dp across (12.5 dp here).
- Coordinates follow the same 60-level rule against their own square (126 on light squares, 100 on
  dark ones); since K1 none is drawn on a last-move square.
- The picker cells are at least 60 above the dimmed board under them.

## Pieces (P1, P2, N17, N19)

Chess's own two sets, original CC0 drawings in `art/pieces/geometric/` and `art/pieces/rounded/` (the
README there has the design rules), converted to ImageVector code at build time by
`scripts/build-pieces.py` (R1.7). Black pieces are solid silhouettes; a white piece is the same
silhouette in white over a wider black outline, so it keeps an edge on the light square (216) as well
as the dark one. Each piece is drawn in its square with a small inset.

The player's Piece Set is geometric until changed. Every board's Menu has a "Pieces · Geometric" row
(N17): second on the Puzzle board's Menu, under Difficulty (PD2), alone on Games Review's, and last
on the computer's and a Correspondence Game's, 16 dp below their actions (`Rows.GAP`), so a wheel
over-scroll to the end lands on Pieces and never on an action. The invite page and the list pages
draw no board and have none. A tap moves to the next set ("Pieces · Rounded", then back) and stays
on the Menu, and every board and its promotion picker draw it from then on: the Puzzle, the Game
with the computer, a Correspondence Game and a finished Game from Games (M1). The row draws the
chosen set's white king, queen and knight beside its label, 24 dp square (`Rows.PIECE`, the height
of a `Copy` line), from the board's own `PieceVectors` (N19), so the change shows on the Menu. The
choice is saved once, in `puzzles.json` (`pieceSet`), so it outlasts a relaunch and Reset rating; a
set this build doesn't know reads as geometric. The puzzle owner reads it from the file before any
Band (M4): a cold start into a Game draws its first frame in the chosen set, and the row waits for
it.

## Marks (R1.6, R1.7, A5)

Sizes are fractions of a square (39 dp), in `Marks` next to the shades.

- Legal target, empty square: a dot, radius 0.16 (12.5 dp across).
- Legal target, capture (en passant included): a ring hugging the square, radius 0.46, stroke 0.08
  (3.1 dp), drawn over the piece.
- Check: a ring on the king, radius 0.40, stroke 0.11 (4.3 dp): heavier and smaller than a capture
  ring. The two never share a square, since a king in check can't be captured.
- Selection: a heavy square border, 0.11 (4.3 dp).
- Puzzle Hint (A6): a heavy ring hugging the piece to move, radius 0.45, stroke 0.11 (4.3 dp): as heavy
  as the check ring and as wide as a capture ring, drawn over the piece until the next Move.
- Last Move: the last-move shade plus four L-shaped corner marks (0.28 long, 0.08 thick), chosen over
  an outline so it can't be mistaken for the selection border.
- An unsent Move (PV43): on a Correspondence Game's board, the user's Move that the Relay hasn't
  stored yet (chosen and not sent, "Sending", or saved and waiting to send) is drawn as played, the
  Position after it and its capture in the Captured Pieces row, with the last Move's corner marks
  alone: no last-move shade, so its squares keep their own. Nothing new is drawn: the same marks
  and shades, one of them left out (`LastMoveMark.UNSENT`). Once the Relay stores it, the shade
  comes in and it is the last Move like any other; when the Relay refuses it (rolled back,
  "The game moved on", `time_up`, the Referee's "ChessFax refused that move"), the board returns to
  the Relay's Position. A Stopped Game's board shows the Relay's Position. Review steps through the
  Relay's log; the latest Position shows the unsent Move again.
- The opponent's Move slides in (PV103): on a Correspondence Game's board, the opponent's Move slides
  in over 250 ms when it arrives while the board is watched. One the board hasn't drawn yet, an Unseen
  Move, plays when the board shows: on opening it, back from its Menu, back in Chess or with the screen
  back on, the Position before it holds 500 ms, then the Move slides in. Once per Move. A Game that Move
  ended shows its Result once it lands (spoken from the start). The wheel, a touch or the Menu lands it at
  once; with the phone's animations off it isn't played.
- Drag: the square under the finger gets a thin outline (0.06, 2.3 dp).
- Coordinates: inside the edge squares, rank numbers top-left of the left column, file letters
  bottom-right of the bottom row, 0.26 of a square high, drawn under the pieces. None on a square
  whose mark crosses it (K1): the last Move's corners, the selection border, the drag outline, the
  check ring, the Puzzle Hint or Game Hint ring, and capture rings. Target dots leave them.

## Input (R1.6, A4)

The rules are in `MoveInput`, a pure-Kotlin state machine with its own unit tests; the board view only
maps touches to squares. Every legality question goes to the rules core.

- Tap-tap: tap a piece of the side to move, then a target. Tapping another of that side's pieces
  reselects. Tapping the selected piece, an empty square that is no target, or an opponent's piece
  that can't be taken deselects. An illegal target plays nothing.
- Drag: a press that moves past the system touch slop lifts the piece. It is drawn one square above
  the finger, and it drops on the square under the finger, which gets the drag outline. Dropping
  anywhere that isn't a target (its own square, an illegal square, off the board) puts the piece back
  and leaves it selected, so its dots stay visible. A press that lifts nothing counts as a tap.
- Castling: the king's two-square step, or the king onto its own rook, by tap or drop (A4). Only the
  king's destination shows a dot; the rook square takes the tap without a mark of its own.
- Promotion: a pawn Move to the last rank opens the picker over the promotion file, from the
  promotion square inward: queen, rook, bishop, knight. The next tap picks a piece; a tap anywhere
  else cancels and deselects. Underpromotion is one tap, like the queen.

## Wheel and Review (R1.9, F2, N20)

- Counter-clockwise enters Review one Ply back, then steps back to the start. Clockwise steps forward;
  reaching the latest Position leaves Review. A click returns to the latest Position.
- A step of one Ply glides the moved piece in 120 ms, ease-out, forward or back, and the rook with a
  castling king (PV105). A step within 120 ms of the last lands at once, as does a longer jump. A captured
  piece just goes or comes back. With the phone's animations off nothing glides.
- Only a board in view takes the wheel (PV80); every other screen, a board's Menu and its pages
  included, leaves it with LightOS, which sets the brightness. Chess never touches the brightness.
- A board takes every turn (N20), even one that moves nothing: clockwise at the latest Position,
  counter-clockwise at Ply 0 or before any Move. A fast scrub back to the present overshoots the end,
  and each detent past it used to change LightOS's brightness. The click outside Review returns false,
  so LightOS keeps the flashlight. The seed screen and the end of the Pack draw no board and leave
  the wheel with LightOS.
- A key's up and repeats go where its down went (R4.17): LightActivity asks the screen about each
  separately and hands LightOS every wheel event the screen doesn't take, so a screen that took only
  the down turned the flashlight on with the up of a click it had used (seen on the LP3). Every view
  model that takes the wheel extends `BoardViewModel`, which records the taken presses (`TakenKeys`);
  only boards extend it, and every other view model extends `LightViewModel`.
- A tap on the board during Review returns to the latest Position (the "live" tap of R1.9); the
  action row shows a Latest button while Review is on.
- The emulator's Android build doesn't know Light's wheel keycodes: `adb shell input keyevent`
  turns 317-319 into keycode 0. A raw `KeyEvent` injected through `InputManagerGlobal` from
  `app_process` arrives intact; the emulator's LightOS ignores the wheel, so brightness itself must
  be checked on the LP3.

## Buttons, the title and the strip (R1.8, F11, contradiction 2, E1-E3)

A board's status is its top bar's title and its buttons sit in the action row (Layout, above). Up to
three text buttons by context, in LightOS `Button` text, all caps, and the content colour (LD3), with
LightOS's press without a ripple, 8 dp padding either side of each label, edge to edge. The row has no
room for LightOS's 53 dp bottom bar (40 + 312 dp leave 37.33), so it keeps layout E's place and
geometry and takes the bar's text only. The copy stays in sentence case in `UiCopy`
(`ActionBarLayout.label` puts it in caps) and the accessibility labels read it so. Every
button carries a semantics label and the Button role (F11). The back arrow ("Back") and the Menu
mark ("Open the Menu") carry their labels too; on the boards they are the SDK's `LightBarButton`s in
`LightTopBar`, which set no role, the same as on every LightOS page (we keep SDK parity and don't
change the SDK). The buttons are centred as a group, on their own line under the Captured Pieces on a
Game's board and in the middle of the row on the Puzzle board (E13, E14).

The pages without a board put their text buttons in LightOS's bottom bar (`ActionBar`, LD2, LD3):
light-sdk `LightBottomBar`'s geometry (4 grid units tall, one button centred, two at its ends inside
2 units of padding) and its `Button` text, all caps: Play online's one-time notice's "OK" and its Notifications page's "CONTINUE", Find an
opponent's "FIND OPPONENT" ("SENDING" while it is sent) or, while its Ticket waits, "CANCEL" (with
"RETRY" while it is not sent), the computer's new-game page's "START GAME", the New game page's
"CREATE CODE" ("SENDING" while it is sent), the invite page's "CANCEL" or "RETRY", and the Play online
page's corners, "FIND GAME" and "CODE", gone at the cap of five (PV77). A button that can't act now
is lightened, which the SDK's bar can't show. Join game's "JOIN" is the SDK text editor's own bar,
given the caps label. Menu rows (Resign, Offer draw, Reset rating, ...) are list items and stay
`Copy`.

The invite page (LD3) has the Menu mark at its top bar's right, the boards' painter (E1, N4): three
solid squares, 8 by 7 px, 28 px apart centre to centre, ink ending 16 dp (48 px) from the right edge.
Its status ("Expires in 48h", "Tap again to cancel", "Saved · will send", a notice) is a lightened `Copy` line
in the page, centred under the code's note, and wraps rather than being cut short.

Superseded: D's strip (N3 and N4 on the boards, before layout E) had the back arrow at its left (ink
at pixels 48 to 82, a 48 dp target, the status from 112 px) and the Captured Pieces in its top band;
E1 and E2 replaced it. The invite page and the Play a friend list (now the Play online page) kept it at their foot, a status
beside up to three `Copy` buttons and the mark, until LD2 and LD3 moved their buttons into the bottom
bar; no strip is drawn now.

`StripFitTest` checks every state the boards and pages can show, from their own strip functions
(`PuzzleStrip`, `GameStrip`, `FriendStrip`), with the widest numbers ("Failed −999", "Review · 99 of
99", "Review · 9999 of 9999"): each board status in the top bar's 240 dp `Fine` title in at most two
lines (E3), each board's buttons centred on their line of the action row, under the Captured Pieces
(E13) in `Button` caps with its 0.15 em letter spacing (LD3), and each invite page status in the page's
312 dp line; `ActionBarFitTest` fits the bottom bars' labels. Akkurat can't
ship with the repo, so the test measures with a stand-in: Helvetica's advance widths with the narrow
letters widened (i and j to 280/1000 em, t to 325), scaled by 1.14, at `Copy` size for a 389 dp tall
screen (19.45 sp), and at `Fine` size with its 0.03 em letter spacing for a title. It is calibrated
on LP3 screencaps of v1 and v2 (1080 px wide, 3 px per dp, the strip from x 72 to 1008), three ways:
twelve strings measured there (ink plus 3 dp of side bearings) are each at least 1 dp narrower than
the stand-in; the room before the first button, from where its ink starts, is wider than the
stand-in's for five button sets; and the stand-in wraps "Your move" next to Takeback, Hint and Menu
and "Computer thinking" next to Move now and Menu, as the LP3 did, and keeps "Your move" next to Hint
and Menu and "Review · 4 of 6" next to Latest and Menu on one line, as the LP3 did. The v1 stand-in
(Helvetica × 1.15) fell short on "Hint" and "Latest" (Akkurat's i and t are wider). The calibration
is in the layout those screencaps show (the strip as wide as the board, "Menu" as text). A new
string or state goes into the test.

The Puzzle board's buttons by context (`PuzzleStrip`), in the action row, and the Menu mark in the
top bar in every state but the end of the Pack, which draws no board (N17, E1). Its Menu:
"Difficulty · Easier" (PD2; a tap moves to the next value), "Pieces · Geometric", then "Puzzle
00sHx" over "lichess.org/training/00sHx" in grey, for the Puzzle on screen, a Missed replay's own
(N18). Games Review's top bar has the mark, in Review too, and its Menu is Pieces (N21), then, for a
finished v2 online Game, its Log code line in grey (PV39). A Missed replay started before the seed
shows first; the seed screen follows it (N22).

| When | Buttons |
|---|---|
| The user's Move, the Solution's reply pending | Hint, Solution |
| The very first Puzzle, before its first Move (F6) | none |
| The Solution playing | none |
| The result (D1) | Next |
| Review | Latest, then Next at the result |
| Every Puzzle is finished | none |

## The puzzle flow (A3-A8, D1-D4, F1-F6)

The rules are pure Kotlin: `Attempt` (one try at one Puzzle) and `PuzzleFlow` (scoring, selection,
Missed, Reset rating, the save file and the Pack carry-over), each with unit tests. `PuzzleOwner` is
the process-wide owner (PLATFORM.md: a relaunch keeps the old view model alive) that runs the clock
and writes the file; the two screens' view models are views onto it.

- Timing (A5): hold the Position 500 ms, slide the setup Move in 250 ms, reply 300 ms after the user's
  Move lands. The Solution plays one Move every 600 ms (our choice). Every Move that plays itself
  (setup, reply, Solution) slides in over 250 ms, and so does the user's own Move made by tap-tap; a
  dropped Move lands at once where the finger left it (Z1). "Lands" is the moment the Move is
  played, so the reply starts 50 ms after the user's slide ends.
- A wrong Move is shown, then taken back (PD1): it stands on the board for 550 ms from the moment it
  is played (`Attempt.WRONG_MS`: a tap-tap slide's 250 ms, then 300 ms at rest, as Lichess's
  `revertUserMove`), input locked, then slides home. The status reads "Try again" from the wrong
  Move until the next correct Move, with Hint and Solution as usual; either, tapped while the Move
  stands, takes it back first. The save file never holds it: a kill meanwhile relaunches in Try
  Mode, reading "Try again".
- Selection (A7, PD2) looks around the Player Rating plus the Puzzle Difficulty's offset (Easiest
  −600, Easier −300, the default, Normal 0, Harder +300, Hardest +600). Changing it keeps the Puzzle
  on screen and drops the one chosen for Next.
- Scoring: a Failed Attempt is scored at the wrong Move or at Solution, once; a Solved one when its
  last Move lands; a Hinted one ends unrated. Each scored Attempt adds a history row, marks the Puzzle
  finished, and (Failed or Hinted) puts it at the top of Missed. The next Puzzle is chosen and parsed
  in the background at that moment (D1).
- Glicko-2 uses τ = 0.75, Lichess's value for puzzles; the log doesn't fix τ. A measured consequence
  of RD 500 and volatility 0.09 with one Puzzle per rating period: the deviation settles near 73-74
  after about 48 Puzzles, just under the 75 that ends the parentheses of "(1500)", and the 45 floor is never reached in practice.
- Selection picks at random among the candidates `Pack.candidates` returns.
- A Missed replay sits on top of the rated Puzzle: Next after it returns to the rated one. The save
  file doesn't keep a replay; a relaunch returns to the rated Puzzle.
- Reset rating drops a rated Attempt that is still Open or already at its result, so the next Puzzle
  suits the new seed; one scored and still in Try Mode stays.
- Keep the screen on (D3) while the Attempt on screen is under way (Open, or Failed/Hinted in Try Mode,
  up to its result) and the last touch or wheel event was under 5 minutes ago.
- The save file, `puzzles.json` in filesDir, is written on a background thread after every change to
  what it keeps (results, seed, Next, reset, Missed), and on the main thread in onAppPause, which also
  saves the Moves played so far. It writes this build's schemaVersion; unknown fields are dropped.
  "What it keeps" is everything but those Moves (`PuzzleState.kept`): the Attempt's state, `done`,
  `solutionShown` and "Try again" (`justWrong`) included. So a Failed Attempt's result, a Puzzle Hint,
  Solution and each wrong Move in Try Mode are written at once, and a kill at any of them relaunches
  into it, never scoring twice (v1 smoke fixes). Before, a Failed result reached the file only in
  onAppPause, which a kill skips.
- Band files are read ahead on a background thread (v1 review follow-ups), so the main thread reads
  none in the usual case: when a rated Attempt starts, the Bands for the Player Rating after a win, a
  loss and no change (`PuzzleFlow.prefetchNext`), and when the Missed page opens, the Band lines of
  every Missed Puzzle (`prefetchMissed`). The choice itself still happens at the result (D1). A tap
  that outruns the read ahead reads the file itself, as before.
- The stage clock (A5) starts again only when the Attempt on screen changed, so a tap that changes
  nothing (Hint while the reply is pending) doesn't delay the reply. A slide (setup, reply,
  Solution, the user's tap-tap Move, a wrong Move going home) is cleared once it has played, and
  whenever its Move is no longer the latest, so a return to the Puzzle board from Home doesn't play
  it again.
- The owner reads assets through the latest screen that asked for it (`PuzzleOwner.of`): the SDK
  reads them only through a screen's activity, so keeping the first screen's reader kept the first
  activity alive after a relaunch.
- Cold start: `ChessPerf` logs "session loaded ms=" and, once per process, "first puzzle drawn ms=...
  since process start". LightActivity keeps its splash screen up for at least 1 s after onCreate
  (light-sdk `LightActivity.kt`), so what the user sees first can't come sooner than that.

## Copy (F11: English, one strings object)

All copy lives in `UiCopy`. The board's accessibility label is "Chess board"; "board" is fine in UI
copy for the object on screen, while code names the chess state a Position.

- The status (the top bar's title, E1): "White to move" or "Black to move" (A5); "Tap a piece, then a square" on the very first
  Puzzle until its first Move (F6); "Try again" after a wrong Move; "Correct" while the reply is
  pending; "Solution" while it plays; "Review · $ply of $latest" in Review.
- Results (D1): "Solved +12", "Failed −9" (a real minus sign), "Solved, unrated" for a Hinted Attempt,
  "Hinted, unrated" for a Hinted one whose Solution was shown, and for a Missed replay "Solved,
  unrated" or "Failed, unrated". "Every Puzzle is finished" when the Pack runs out.
- Buttons and their labels: "Hint" ("Puzzle Hint: mark the piece to move"), "Solution" ("Play the
  Solution"), "Next" ("Next Puzzle"), "Latest" ("Back to the latest position"); the back arrow
  ("Back") and the Menu mark ("Open the Menu") have no text (N3, N4).
- The seed screen (D4): "How well do you play chess?", then "I'm new to chess" (800), "I play now and
  then" (1200), "I play often and study the game" (1600), "I play in a club or in tournaments" (2000),
  and "Skip" (1500).
- Home (N11, Q1): the title "Chess", then "Puzzles", "Play the computer", "Play online" (or
  "Play online*"), "History" (PV73), "Settings" (PV72; "Settings*", spoken "Settings, new", after an update until What's new is opened, PV75). The rows are LightOS `Heading` size (LD1), each on one line (`ActionBarFitTest`); "Play
  online*" carries LightOS's asterisk while a row of Play online has Unseen News (PV62). Each page is its own
  screen, so Back, the arrow or the system's, goes from a page one level down (N16); Reset rating
  and a Missed replay go straight to the Puzzle board, over the Puzzles page.
- The Puzzles page (N12): the title "Puzzles", then "Continue Puzzle", "Next Puzzle", "Back to the
  rated Puzzle", "Start" or "Every Puzzle is finished" (a plain line), then "Missed · 3", "Past
  Puzzles", "Player Rating · (1500)". The Player Rating page: the rating, "The parentheses go after
  about 50 rated Puzzles." while it is in parentheses, "Reset rating" then "Tap again to reset" (F5). Past Puzzles:
  rows "1523 · Solved +12", "1541 · Failed −9"; "No rated Puzzles yet" when empty. Missed: rows
  "1541 · Failed" or "1541 · Hinted", lightened for a Puzzle the Pack lost; "Nothing missed yet".
- A board's Menu (N17-N19): "Pieces · Geometric" or "Pieces · Rounded" with the set drawn beside it
  (P2, M1; a tap moves to the next set and stays on the Menu); on the Puzzle board, first
  "Difficulty · Easier" (PD2: Easiest, Easier, Normal, Harder, Hardest, a tap moves to the next and
  stays on the Menu), and last "Puzzle 00sHx" over "lichess.org/training/00sHx".
- Settings (PV72): the title "Settings", then "Pieces · Geometric", "Notifications" and "About".
- About (D7; a page under Settings, PV72): plain text, one paragraph per line below, that scrolls by touch (PV80).
  - "Chess $VERSION" (0.6.0, equal to `versionName`)
  - "Copyright 2026 Nicolas Yarosz."
  - "Free software under the GNU General Public License, version 3 or later, with no warranty."
  - "Source: $SOURCE" (github.com/yarosz/light-chess, as text: the phone has no browser)
  - "Chess never uses the network. Nothing leaves this phone." Not "No network permission": the
    Tool declares none, but Light's SDK libraries merge INTERNET, CAMERA and six more into every
    Tool's manifest, which `scripts/release-check.sh apk` pins.
  - "Puzzles: the Lichess puzzle database (lichess.org), CC0, from the dump of $packDate." with the
    Pack manifest's `source.date` ("Puzzles: the Lichess puzzle database (lichess.org), CC0." if a
    manifest has none).
  - "Opening book: the Lichess games database (lichess.org), CC0, January 2018." (v2 PR 6, M4,
    docs/book.md; the Book's dump is fixed, so its month is copy, not read from its manifest).
  - Then `tool/src/main/assets/about/notices.txt`, verbatim legal text kept out of code: "Pieces:
    original drawings made for Chess (two sets), released under CC0 1.0 (no rights reserved)." (P1,
    P2; NOTICE and the README carry the same line, `ToolMetadataTest` checks all three), Light's SDK
    (MIT) and the libraries of the release APK's runtime classpath by licence, with the Apache-2.0
    notice. NOTICE names the same libraries.
  - "Engine: Pirarucu by Raoni Campos (ratosh), GPL-3.0." (D7, v2 PR 4), before the Book's line.
    NOTICE carries the longer credit.
  - No Puzzle id since N18: "Puzzle 00sHx" over "lichess.org/training/00sHx" is the Puzzle board's
    Menu's (A9 with D7, S1). The address has its own line, since Android breaks it at a slash;
    `StripFitTest` checks that each line fits 360 dp.
- What's new (PV63, PV69): the title "What's new", then every release the user hasn't opened, newest
  first: a lightened "Chess 0.7.6" label (`MenuLine`), then that release's lines in Play online's
  notice spacing (`NoticeLine`). One release fits one screen (`OnlinePagesFitTest`); several scroll,
  with the wheel. The lines live in `docs/release-notes/<version>.md` and the table
  `UiCopy.WHATS_NEW`, which `WhatsNewTest` holds equal.

## The game screen (v2 PR 4)

The rules are pure Kotlin in `games/GameFlow.kt`: `GameState` (the file, the Game on screen, a Game
Hint, the draw response, a pending second tap) and `GameFlow` (start, the turn flow, Takeback, Game
Hints, draw offers, Resign, what the computer does next), with `GameFlowTest`. `GameOwner` is the
process-wide owner that runs the computer on `EngineHost.shared`, the clock and `games.json`;
`GameStrip` picks the strip. Rulings: decision log "v2 PR 4".

- The Tool opens on the mode last used (D6, N2), kept in `mode.txt`, over Home. "Play the computer"
  on Home returns to the Game in progress, or opens the new-game page, which Start replaces with the
  board. Leaving the board for Home stops the computer's search until the board shows again
  (`GameScreen.onScreenDestroy`); its Menu and the Menu's pages don't. A page opened from Home, New
  game included, sits over no board and never starts a search (`MenuScreen`'s `overGame`). A Game
  Hint being found when the board leaves is dropped, and one on show goes, so the action row offers
  Hint again on return (`GameOwner.pause`, `GameOwnerTest`).
- The new-game page: "Level" with 1 to 8 on one line, "Play as" with "White", "Black" and "Random",
  and "Think Time" with "3 s", "10 s" and "30 s" at Level 8 only. The chosen option is in the content
  colour, the others lightened. "START GAME", in the bottom bar (LD2), starts; with a Game in
  progress it still starts at once, one tap (LD4), and the page says "Your current Game will be
  saved to History as unfinished." The choices are remembered
  (Level 1, White, 3 s the first time).
- The computer's Move lands no sooner than 300 ms after the user's (A5's reply delay), so a book Move
  or a quick Level doesn't land with the user's own, and slides in over 200 ms (F11). The user's
  Move made by tap-tap slides in over the same 200 ms, so it has ended before the computer's starts;
  a dropped Move lands at once (Z1). Each slide plays once and the next supersedes it. The board
  takes no Move while the computer thinks (contradiction 3); the wheel still reviews. A reply that
  lands while the board's Menu covers it is an Unseen Move (PV103): back on the board, the Position
  before it holds 500 ms, then it slides in.
- Game Hint: a Level 8 search at the default Think Time (3 s); the title reads "Finding a Game Hint"
  with the mark while it runs, and the board stays live (a Move stops the search, uncounted). Then the
  Puzzle Hint's ring on the piece and a target mark on its square (the dot, or the capture ring over a
  piece) show for 5 s or until the user's Move. It counts once shown.
- Keep the screen on while the computer thinks, and on the user's Move while the last touch or wheel
  event was under 5 minutes ago (contradiction 4), in the Menu too.

The top bar's title and the action row's buttons by context (contradiction 2, E1, E2); the back
arrow is always in the top bar, and "the mark" is the Menu mark at its right (N4):

| When | Status | Buttons |
|---|---|---|
| The user's Move | "Your move" | Hint, the mark |
| A Game Hint being found | "Finding a Game Hint" | the mark |
| The computer thinking | "Thinking" | Move now, the mark |
| The Result | the Result | Next, the mark; Takeback, Next, the mark when X1 allows a Takeback |
| Review | "Review · 12 of 40" | Latest (no mark: the Menu's actions act on the live Game, N21) |
| A finished Game from Games | the Result, or Review | the mark, and Latest in Review (N21) |

The Captured Pieces (P3), on every board in a Game (this screen, a Correspondence Game's board and
Games Review), never on a Puzzle's. `CapturedPieces` (rules core) reads them from the Moves up to the
Ply on screen, en passant included, a promoted pawn taken later as the piece it became; `CapturedRow`
draws them and `CapturedRowTest` checks the layout:

- One row, the action row's top line (E12): the drawings 3 dp under the board, across its full 312
  dp. Right end: what the Side at the bottom (the user, as a rule) has taken, from the board's right
  edge; left end: the other Side's, from the board's left edge (J1, amending P3 and E12). Each end
  starts at its edge with its pawns, then knights, bishops, rooks and queens going inwards: the left
  end reads pawn to queen from left to right, the right end queen to pawn. One kind fans out, 5 dp
  a piece; the next kind starts 14.5 dp on; drawings are 15 dp (E13: the mock-up's proportions, 52,
  17 and 50 px, at 45 px). The widest row (fifteen a side, "+103") fits the board's width with
  P3's steps and its ends apart; `CapturedRowLayout.fit` stays for anything wider (one factor on
  every step until the ends are 4 dp apart, so every piece is still drawn), and never acts on the
  LP3. Each end is drawn from its edge inwards, so in a fanned kind the inner piece lies over the
  outer at both ends.
- The row doesn't depend on the buttons (E12, superseding E6's room): it is placed at the board's
  width whatever is shown, and the buttons have their own line below it.
- The Material Lead, "+7", in Superfine and the secondary content colour just inside the leading
  Side's end; nothing when even. From the material on the board, so a promotion counts.
- A captured white piece is its board drawing; a captured black one the white drawing with a gray
  body (`CAPTURED_BLACK_BODY`), generated for both Piece Sets by `scripts/build-pieces.py`.
- The buttons stay on their line under the pieces' line whether or not it holds pieces yet, so
  nothing moves when the first piece is taken or when Review steps across it (E13). (P3's band in D's
  strip, with the text lowered below it, was superseded by E4; E4's and E6's place beside the
  buttons by E12.)
- Its label: "Captured by White: two pawns, a queen. Captured by Black: a knight. White is ahead by
  7.", the bottom Side first (its end is the right one since J1); "Material is even." when
  neither leads.

Every game status holds one line of the top bar's title in the stand-in, Results included (E3).
R4.16 set the copy when the status shared D's strip with the buttons: in Akkurat, "Your move"
wrapped next to Takeback, Hint and Menu, and "Computer thinking" next to Move now and Menu. So Takeback is in the Menu only (except at a Result the computer's own Move made, "Takeback · Next", X1), the computer's think reads "Thinking", and
Review keeps Latest alone, which leaves room for "Review · 9999 of 9999".

"Game Hint" and "New game" don't fit as labels: next to Takeback and Menu, "Game Hint" leaves no
room for any status, and "New game" leaves too little for a Result. The labels are "Hint" and "Next";
their semantics labels are "Game Hint: show the computer's best Move" and "Start a new game". The
others: "Move now: the computer plays at once". Next opens the new-game page. Games Review's
arrow returns to History (N3, in the top bar since E1: it replaces the old "Back" button).

Results, from the user's view: "You won by checkmate", "You lost by checkmate", "You resigned", "You
won by resignation" (never, since the computer never resigns, F8, but a hand-edited file can say so),
"Draw agreed", "Draw by stalemate", "Draw by repetition", "Draw by the 50-move rule" and "Draw:
insufficient material" ("Draw by insufficient material" needs three lines next to Next and Menu).
A Game replaced before its end shows "Unfinished".

The Menu while a Game shows, top to bottom (`GameMenu`; only this board's actions, N5):

- "Offer draw" on the user's Move. The answer comes at once, in place: "Draw declined", or back to the
  board with "Draw agreed". While the computer thinks it reads "Offer draw on your move"; after an
  offer, "Offer draw again at move 41" (G1's 10 more Moves), both lightened.
- "Resign", then "Tap again to resign"; the second tap returns to the board with the Result.
- "Takeback" (both while the computer thinks and on the user's Move, once the user has moved), then
  back to the board. At the Result it is the Menu's first row when the computer's own Move ended the
  Game (checkmate, stalemate, or a draw by repetition, the 50-move rule or insufficient material),
  never after Resign, an agreed draw or the user's own ending Move (X1); the action row then reads
  "Takeback · Next", the same action (its description "Take back your last Move"). It cuts back to
  before the user's latest Move, takes the Game off the History page, and the Game is in play again.
  A Result's Menu holds Takeback (when allowed), Flip board, Moves, "Think Time" at Level 8 and New
  game; Offer draw and Resign are not in it.
- "Flip board", then back to the board.
- "Moves": the Game's SAN in two columns, "12." then White's Move then Black's (… for a Game whose
  first Move is Black's), one row per Move number, scrolled by touch (F11, PV80). "No Moves yet"
  before the first.
- "Think Time · 3 s" at Level 8: each tap goes to the next of 3, 10 and 30 s, for the computer's next
  Move and the next Games.
- "New game": the new-game page, its own screen over the Menu; "START GAME" in its bottom bar (LD2)
  returns to the board. The page scrolls by touch; the wheel stays with LightOS (PV80).

History, on Home, lists every finished Game, newest first (PV97): "2026.09.28 · Level 3 · Won"
(Won, Lost, Draw or Unfinished); "No finished Games yet" when empty. A tap opens the Game at its
Result; the wheel reviews its Moves, and Back (the top bar's arrow or the system's) returns to the list.
An In-person Game's row has "In person" where the Level goes and names the Result by colour (PV100):
"2026.12.12 · In person · White won" ("White won", "Black won", "Draw" or "Unfinished"). Its Review opens
with White at the bottom.

An In-person Game has a Facing (PV99, amended five times, last on 2026-12-21). Each name says what the
players do with the phone:
- "Hand it over" (the default): the Side to move is at the bottom, for a phone handed or turned to face
  the next player.
- "Slide it across": for a phone slid across the table unturned. While Black is to move, the whole screen
  is turned 180 degrees, Light's bars included, and drawn as in Hand it over. The board is centred in the
  app area, so its squares never move on the glass.

Slide it across turns the board, its Menu and every page under it (Phone, Moves, New game) for the Side to
move in the latest Position; Review never turns anything. The screen is upright once the Game ends, for a
new Game, and at once on switching to Hand it over. Home and everything outside the Game is never turned.
While the screen is turned, the wheel's directions swap in Review; on the Menu's pages the wheel is
LightOS's (PV80) and does not swap.

The new-game page and the Facing page list both, each name over a lightened line saying what the screen
does:
- "Hand it over": "Your pieces are at the bottom."
- "Slide it across": "The screen rotates to face the player to move."

The chosen name is underlined and the other lightened, as on the computer's new-game page; name and
line are one tap target, and a tap changes only the marks. The line is `Copy` in the one-time pages'
closer lines, as is the replace note below them over a Game in progress, so all of it fits above
"START GAME" (`FacingPagesFitTest`). The Menu shows the Facing as
one row, "Phone · Hand it over", which opens the Facing page (titled "Phone"); a tap there sets the Facing and
the page stays.

"Play in person", Home's row after Play the computer (PV98), returns to the In-person Game in progress,
else opens its new-game page: the two Facings and "START GAME" in its bottom bar (LD2), no colour and no
Level. Its board reads "White to move" or "Black to move", with Takeback in the action row once a Move
is on the board (PV100), spoken "Take back the last Move": two people share the phone, so no "you"; at a Result it names the Side ("White won by checkmate", "Black resigned",
"Draw agreed", the other draws as against the computer), with Takeback where a Move made the Result,
then Next. Its Menu: "Agree to a draw" and Resign while the Game goes on, Takeback, the Phone row (it opens the
Facing page), Moves, New game, then Pieces. It has no Flip board.

## Play a friend (v3 PR 2)

Rulings: decision log "v3 PR 2 (expert rulings)" (W1-W10), "v3 PR 2 (implementation)" and W12-W13.
The pure parts are `FriendStrip` (the board's and the invite's strips), `FriendRows` (the page's order)
and `FinishedGames` (the Games page's merge), each checked by StripFitTest or FriendPagesTest.
`FriendOwner` is the process-wide owner over the sync engine; it exists only once the Relay URL is
set (`RelayConfig`, W8).

- Home's row: "Play online", or "Play online*" while a row of Play online has Unseen News (PV62;
  TalkBack reads "Play online, new"). It sets the friend mode: the Tool
  then opens on the Play online page, over Home (mode.txt `FRIEND`, N2).
- The first time Play online opens, it shows the one-time notice instead of the page: the About
  line "Online games are public. ..." (PV1, PV49) and "OK" alone in the bottom bar. OK stores that it was
  shown (`correspondence.json` `noticeShown`). The notice fits the LP3 without scrolling (owner,
  2026-12-06): `Copy` at its size and the page's 24 dp margins, with lines 1.25 em apart instead of
  1.5 (`NoticeLayout`, LightOS's own spacing for `Paragraph`): 11 lines, 283 of the 296 dp between the
  top bar and the bottom bar (`OnlinePagesFitTest`).
- Then, once, the Notifications page (PV52, owner 2026-12-06): LightOS's top bar with the back arrow
  (to Home) and the title "Notifications"; "Chess can tell you when it's your move or you get an
  offer, and before your time runs out." in the notice's spacing; the four switches with their
  defaults, "Moves · On", "Offers · On", "Game over · Off", "Reminders · On" (a tap turns one over);
  "CONTINUE" alone in the bottom bar. Continue saves the switches and stores that the page was shown
  (`notifications.json` `setupShown`), and asks LightOS for POST_NOTIFICATIONS when a switch is on
  and Chess may not post yet; with all off it never asks. Back leaves the switches unsaved, and the
  page shows again next time. A 0.7.0 user who accepted the notice sees it once. Then the page
  follows.
- The Play online page (`FriendListScreen`, N7; owner 2026-12-04, one path; PV77): LightOS's top bar
  with the back arrow (to Home) and the title, "Play online · 3 of 5" counting the slots of the cap of
  five in use (no count at 0: "Play online"), and no Menu. LightOS's bottom bar has two corners, "FIND
  GAME" (opens Find an opponent) and "CODE" (opens Share or enter a code), one entry each in
  `OnlineCorner`. With nothing on the page: "No games yet.", "FIND GAME plays whoever else is looking,
  at the days per move you choose." and "CODE plays someone you know: give them a code, or enter
  theirs." Otherwise the rows are the whole page: "Find an opponent · Waiting" while its Ticket waits
  ("Find an opponent · Saved · will send" (PV41) before the Relay has answered, "Find an opponent · No
  opponent found" once it expired, until Find an opponent shows it), then the Games in E7's
  order ("ABCD · Your move · 2d", "ABCD · Their move · 2d", "ABCD-EFGH · Expires in 47h", "ABCD ·
  Rematch sent", "ABCD · Won", "ABCD · Out of sync", a Seat being taken as "ABCD-EFGH · Saved · will
  send"). A Game with Unseen News has an asterisk after its code, "ABCD* · Your move · 2d" (TalkBack:
  "ABCD, new · Your move · 2 days"), until its board shows (PV62). Find an opponent's row has one after
  its name while the Switch its page would propose hasn't been shown there, "Find an opponent* ·
  Waiting" (TalkBack: "Find an opponent, new · Waiting"), until the page shows it or the Relay stops
  listing it (PV61). At the cap of five the bar is gone and one lightened line comes first, spaced
  like a row: "Five is the most at once. Finish a game or cancel a code to start another." Every row
  still opens: an unused code or a rematch offer opens its invite page with Cancel, the waiting
  Ticket opens Find an opponent with Cancel. A row opens the Game's board, or its invite; an "ABCD ·
  Game deleted" row opens the Game's Menu, which starts "ChessFax stopped keeping this game: it went 30
  days without a move.", then "Removed in 2d." (Time Left's units), and has "Remove game" (W13, PV101). The Notifications row moved to Settings (PV72).
- Find an opponent (v2, `/v2/match`): "Days per move" (1, 3, 7), the note "You play whoever else
  asks for the same days per move.", and "FIND OPPONENT" alone in the bottom bar ("SENDING" while it
  is sent). While the Ticket waits: "Waiting for an opponent", then "Days per move · 3" and "Expires
  in 7d" (the Ticket's expiry, in the invite's one unit, days from 48 hours), lightened, with "CANCEL"
  in the bar; a Ticket not yet sent adds "RETRY". The page reads the Ticket every 15 seconds while it is on
  screen and the screen is awake (5 minutes after the last touch, contradiction 4), and stops on
  pause; otherwise the periodic job reads it (PV28), every 15 minutes, and a pairing it finds posts
  "Match found" (PV52). The read never opens a Ticket, and while a cancel
  waits to send it sends the cancel. When an older Ticket waits at other days (protocol 2.1, PV61),
  one Switch is offered, for the first days the Relay lists (its offer order: the longest wait first,
  within an hour the nearest days; owner, 2026-12-08), as a yes/no question (owner, 2026-12-08;
  ACCEPT/DECLINE and PLAY/KEEP WAITING did not fit or did not say what they answer). The page then
  shows only "Play someone waiting at 3 days per move?" in `Heading`, white and centred, with "You
  are waiting at 1 day." lightened under it, a third of the way down the body, and "YES" and "NO" in
  the bar (no "CANCEL"), spoken "Yes, play at 3 days per move" and "No, keep waiting at 1 day per
  move". It asks straight away when the page opens with an offer not yet seen. NO and Back (the top
  arrow) are both "not now": nothing is sent or declined, the offer counts as seen, and the waiting
  page comes back with a plain row after its lines, "Someone is waiting at 3 days ›" (TalkBack:
  "Someone is waiting at 3 days per move, open"), above "CANCEL" in the bar (owner, 2026-12-08:
  consistency; the row opens the question, CANCEL withdraws the Ticket). Tapping the row asks again;
  the row goes when the Relay stops listing that offer, and a page reopened with a seen offer shows
  the row. The system back key leaves the page from the question too, with the offer seen. YES
  keeps the question until the Switch is answered, then opens the Game's board once paired
  ("Switching to 3 days per move" while it waits to send), or shows "No one is waiting there now",
  lightened, under the Ticket, which keeps waiting. The page on screen cancels Chess's notification; showing a Switch here clears its Unseen
  News. The Switch it would propose, not yet shown here, notifies in Offers, "Someone is waiting" over
  "at 3 days per move"; one behind it does once it comes first (PV61). A pairing opens the Game's board only if this page showed the
  Ticket waiting; a Ticket paired while the page was closed just becomes the Game's row. A Ticket
  that expired shows "No opponent found" under the choices.
  A Game Find an opponent paired is named by the first four characters of its id, in capitals.
- Share or enter a code: two rows, "Create code" (the New game page below) and "Join game". It and
  Find an opponent open only from Play online's corners, which are gone at the cap of five (PV77), so
  neither page shows the cap; a request the cap refuses anyway (the fifth slot filled while the page
  was open) shows "Five is the most at once" where the page shows its errors.
- A v2 Game has no claim: once its Deadline passes the board reads "Time is up" with no button, or
  the unanswered request's words (PV41: "No connection", "ChessFax can't be reached", "Couldn't
  reach ChessFax") when the Relay can't be reached, and the next read ends it "You lost on time" or
  "You won on time" for both phones. A v1 Game (created by Chess 0.6.x) keeps "CLAIM WIN".
- Time Left and an invite's expiry show one unit: hours to the nearest while under 48 are left, days
  to the nearest above (from 47h 30m), the last hour in minutes rounded up. A fresh 1-day Game reads
  "24h" and a fresh 3-day Game "3d" on both phones, a fresh invite "Expires in 48h", and "0m" comes
  with "Time is up" (W12).
- New game: "Play as" (White, Black, Random), "Days per move" (1, 3, 7), and "CREATE CODE" alone in
  the bottom bar (LD3), "SENDING" and lightened while it is sent. The
  invite page shows the code in LightOS Subtitle, alone on its line, then "Tell your friend this
  code. It works once, for 48 hours." and its status, lightened (LD3). Once the code is made the
  invite replaces New game, so back from it goes to the list (N6). The page reads its invite every 15
  seconds by Find an opponent's rule (PV28), and once the friend joins, the board opens (PV104). The invite page's top bar has the back arrow
  and the Menu mark; "Expires in 48h" with "CANCEL" in the bottom bar; the first Cancel shows "Tap
  again to cancel", the mark gone; an unconfirmed cancel shows "Saved · will send" (PV41) with "RETRY" and the mark;
  a notice shows no button. The invite's Menu: the halt line, "Removed in <Time Left>.", "Rename", "Remove game" when stopped (PV101).
- Join game (opened from Share or enter a code, LD2): LightOS's text editor with the LP3 keyboard, "JOIN" in its
  bottom bar to submit (LD3); the title reads "Join game", then "Sending", then the answer: "Not a code", "No such code", "Code already used", "Try
  again in a minute", and an unanswered request's words (PV41).
- The board: the user's Side at the bottom, no flip. The top bar's title and the action row's
  buttons (E1, E2); "the mark" is the Menu mark at the top bar's right (N4):

| When | Status | Buttons |
|---|---|---|
| The user's Move | "Your move · 2d" | the mark |
| A Move chosen, not sent (F11) | its SAN, such as "Nf3" | Send, Undo, the mark |
| Sending | "Sending" | the mark |
| Saved, not sent | "Saved · will send" or "Saved · sends when online" (PV41); the Move on the board, unsent (PV43) | Retry, the mark |
| Their move | "Their move · 2d" | the mark |
| Both Seats here, Live (G3, U2) | "Live · Your move", "Live · Their move" | the mark |
| Their Deadline passed | "Time is up" | "Claim win" ("Claim win on time"), the mark |
| Their draw offer | "Draw?" (N9) | Accept, Decline, the mark |
| Stopped | "Out of sync", "Update Chess", "Game deleted" or "Seat lost" | the mark |
| The Result | R4.13's copy, "You won on time", "You lost on time", "Draw: dead position" | Rematch, the mark |
| Our rematch offer | "Rematch sent" | the mark |
| Our rematch offer, declined (PV96) | "Rematch declined" | the mark |
| Theirs | "Rematch?" | Accept, Decline, the mark |
| For 5 s after a rollback or refusal | "Not yet", "Offer not sent", "ChessFax refused that move", or the Refusal's copy | the mark |
| Review | "Review · 12 of 40" | Latest |

  With a Move chosen, the Menu holds "Send and offer draw". "Draw: dead position" replaces "Draw:
  insufficient material", which needs three lines next to Rematch and Menu. The list's row for a draw
  offer keeps "Draw offered".
- The Refusals' copy: "Not allowed now", "Five is the most at once" (PV77), "Game deleted", "This game stopped",
  "Not a code", "No such code", "Code already used", "Your friend joined", "Try again in a minute",
  "Update Chess", "No connection" (or, by PV41, "ChessFax can't be reached", "Couldn't reach
  ChessFax"), "The game moved on", "ChessFax refused it" (the Referee, protocol 3.1;
  "ChessFax refused that move" for a Move), "Not yet", "Couldn't save".
- The game's Menu (`FriendMenu`, N5: this Game's actions only): when stopped, its reason first ("This
  game stopped: the two phones disagree.", "Update Chess to continue this game", "ChessFax stopped
  keeping this game: it went 30 days without a move.", "This phone lost its seat in this game. It can't
  be played here again.", or the cancelled lines), then, for every stop but "Update Chess", "Removed in
  31h." in Time Left's units, counting down from when it stopped (PV101). Then "Send and offer draw"
  (a Move chosen), "Offer draw" (after one's own Move) or "Offer draw after your move", "Resign" /
  "Tap again to resign", "Moves", "Rename". A finished Game: "Hide game" / "Tap again to hide", with the
  lightened line "Takes it off Play online. History keeps it." under the second tap (PV96). A Game
  stopped before its end, but not as "Update Chess": "Remove game" / "Tap again to remove", with
  "Removes it from Chess now." under the second tap (PV101).
  Moves and Rename are screens of their own over the Menu (N6), so system back returns to it.
  A finished v2 Game with at least one Move ends its Menu, after Pieces, with "Log code: ebay paper
  spout" in grey, text only, as the Puzzle board's id lines (PV39; never "key", "password" or
  "secret"). The code's spaces don't break: in the rare code too wide for one line, the three words
  go to the second line together. Games Review's Menu ends with the same line for that Game, which
  stays in Games after it leaves Play online (V10).
- Button labels: "Send" ("Send this Move"), "Undo" ("Take this Move back before it is sent"),
  "Retry" ("Send it again"), "Accept" ("Accept the draw", "Accept the rematch"), "Decline" ("Decline
  the draw", "Decline the rematch"), "Rematch" ("Offer a rematch, Sides swapped"), "Cancel" ("Cancel
  this invite"), "Create code", "Save". On the boards, in the bottom bar and as the text editor's
  submit ("JOIN", "SAVE") they show in caps (LD2, LD3).
- Games lists finished Correspondence Games with the others: "2026.09.28 · ABCD · Won".
- About, once the Relay URL is set (decision log PV1): "Online games are public. Chess will publish each
  finished game's moves and result, without names or the time of day. Chess has no accounts and doesn't
  ask for your name, email or phone number. Puzzles and games against the computer are never sent
  anywhere."
- Keep the screen on while the board shows and the last touch or wheel event was under 5 minutes
  ago (contradiction 4).
- The live socket (G3, W7; decision log U1-U6): the board of a started Game that isn't Stopped
  opens one, pings every 5 s, and reads the Game when the Relay pushes an entry. It closes at once
  on pause, and 10 s after another screen (the board's Menu) covers the board, unless the board
  shows again first. While the socket is down and the Game waits on the opponent, the board syncs
  once a minute (Y12). Home, Puzzles, the Play online page and an invite open no socket.
- Notifications (decision log PV52): one for Chess, posted by the background sync, never while the
  Play online page or a board is on screen, which clears it. One Game: "Your move" over "ABCD played
  Nf3" (`"$label played $san"`); "Draw offered" over `"$label offered a draw"`; "Rematch offered"
  over `"$label offered a rematch"`; "Your move" or "Game started" over `"$label joined"`; "Match
  found" over "ABCD · You play Black" (`"You play ${sideName(side)}"`); "Game over" over "ABCD · You
  won by resignation"; "Your move" over "ABCD · 4h left" (`"${timeLeft(left)} left"`). Several:
  "Your move" over "2 games" (`"$count games"`), or "1 game · Someone is waiting" when one is Find an
  opponent's unseen Switch, which alone reads "Someone is waiting" over "at 3 days per move". Settings' row "Notifications" (PV72; Play online's
  last row until then) opens a page of that title, where the one-time page's choices can be changed: "Allow notifications" first while
  LightOS doesn't let Chess post, then a switch per group with what it covers, lightened: "Moves · On", "Your opponent moved, joined your code, or
  Find an opponent paired you."; "Offers · On", "A draw, a rematch, fax numbers or a game is offered, or
  someone waits at other days."; "Game over ·
  Off", "A game ended by your opponent, or on time."; "Reminders · On", "Your move, a quarter of its
  time left and 4 hours before it runs out." A tap turns the switch over.

## Fax numbers (decision log PV70, PV79; owner, 2026-12-08)

Players "exchange fax numbers": on screen a Contact is a fax number. Both must say yes; ChessFax never
sees the fax numbers (protocol.md "What the Relay can and cannot learn (v3.2)").

Fax numbers are a beta feature (PV79): all of this shows only while the beta switch is on (PV76).
With it off, Play online is as before ("Share or enter a code", no Fax numbers, no ask), and the phone
sends nothing for fax numbers but the cancels of this phone's waiting invites to Contacts, which
turning beta off withdraws (an open or a yes saved without an answer is taken back: the open by a
cancel of its id, the yes by a read that shows whether it landed); Contacts already made stay on
the phone, hidden, and show again when beta is turned back on. While an own invite waits, "Turn off
beta features?" adds a lightened line: "Your invite to ABCD will be cancelled." ("Your invites to ABCD
and EFGH will be cancelled.", "Your 3 invites will be cancelled.").

- Play online, with beta on: the bar's right corner is "FAX #" (`OnlineCorner.FAX`, spoken "Fax
  numbers", so TalkBack never says "number sign"), which opens Fax numbers; "FAX #*" while Fax
  numbers has Unseen News. The rows are each Contact's invite to this phone, then the Games. With
  nothing on the page the corner's line is "FAX # plays someone you know: add them once, then invite
  them anytime." "Share or enter a code" moves inside Fax numbers as "Add someone". At the cap of five
  FIND GAME goes and FAX # stays, so the Contacts can still be opened.
- "Fax numbers" starts with "Add someone", then a row per Contact, then the note. With nobody yet,
  the note is "Nobody yet. Add someone you know, or exchange with an opponent after a game." At the cap of
  five, Add someone is lightened with the cap's line under it; the Contacts stay as rows that open.
- "Add someone" (Share or enter a code's page, retitled): "Give them a code" and "Enter their code",
  the same New game and Join game pages, then lightened "A code works once, for 48 hours. When they
  join, you exchange fax numbers and play your first game." A code's first Game exchanges by itself once it
  starts, on both phones (adding them is the code's stated purpose); it never asks.

- Asking. A finished board keeps only Rematch. Leaving a finished Find-an-opponent board with its back
  arrow asks once ever for that Game's chain, its rematches included (`CorrespondenceData.exchangeAsked`,
  which also counts the question opened from the Menu); Home and the phone's own keys leave without
  it. The page is titled with the Opponent Label and shows "Exchange fax numbers with 6RSV?"
  (`"Exchange fax numbers with $label?"`) in `Heading`, white and centred, then lightened `"If $label says
  yes too, you can invite each other to a game later."` and "Your phones keep the numbers. ChessFax
  never sees them.", with "YES" and "NO" in the bar ("SENDING" while YES is sent). NO and back are
  "not now": nothing is sent. A YES that wasn't saved ("Offer not sent" from a Relay before 3.2, "Not
  allowed now") stays on the question with the refusal in the privacy line's place, and the Menu
  keeps its row.
- The Game's Menu, once the Game is over, starts with "Exchange fax numbers" (the same question, any time
  later), or the lightened line `"Waiting for $label to say yes"` after YES. The row goes once the
  numbers are exchanged, and never shows for a Game whose chain can't exchange. A first ask shows only within
  the rematch window (48 hours after the Result), while the other phone still reads the Game for it,
  whatever came of the rematch; an answer to theirs shows until the chain's exchange deadline. A code's
  first Game has exchanged by itself, so it shows no row and never asks.
- The other phone hears of the ask in Offers (`"Exchange fax numbers with $label?"` over `"$label
  asked"`), with the Unseen News asterisk on the Game's row. Opening the Game, once, or its Menu row
  asks the same question with `"$label asked. Say yes, and you can invite each other to a game later.
  If you say no, $label isn't told."` and the same privacy line, once per chain. NO is never sent.
  The ask is news only before this phone's own yes; after it, their key is their yes.
- YES on either phone opens "Name them" in the question's place: `"Who is $label? Only this phone
  keeps the name."`, lightened, a LightOS text field (a tap opens LightOS's editor) and "SAVE". Back
  keeps the Opponent Label. The name goes on the Game and, once the exchange is made, on the Contact.
- When both said yes, the phone that asked first hears "Fax numbers" over `"$label said yes"`, with
  the asterisk on the Game's row; the phone that answered just did it. Play online's "FAX #" has
  an asterisk while a Contact is new or its invite lapsed unseen; only that Contact's own page clears
  it (PV62), never the list. This phone's invite to a Contact is also a row on Play online among the
  waiting ones, `"Invite to $name · Expires in 47h"` (`"· Saved · will send"` while being sent), which
  opens its page with CANCEL, so it counts in the title like any row. At the cap of five Play online
  says PV77's line, "Five is the most at once. Finish a game or cancel a code to start another.", and
  Fax numbers shows the same line in Add someone's place, then the list. Add someone's and Invite to a
  game's pages lose the cap, as PV77 has it for Share or enter a code: a refused request says "Five is
  the most at once".
- The Contacts' rows on "Fax numbers": the name; "Ben · Expires in 47h" while this phone's invite
  waits, "Mira · Invites you · 47h" while theirs does; then "These names stay on this phone. ChessFax
  never sees your fax numbers.", lightened.
- One Contact, titled with its name: "Invite to a game" (or "Invite sent · Expires in 47h", or
  "Invites you · 47h"), "Rename", `"Forget $name"`, then lightened `"First played $date"` in the Games
  list's date style ("First played 2026.12.08", the day the exchange was made). Forget works in place,
  like Hide game: "Tap again to forget" with `"$name isn't told. Their invites stop reaching you.
  Games you are playing go on."` under it. After a lapsed invite the page starts with `"$name didn't
  answer"`, lightened: showing the page clears it, and the line stays while the page does. After a NO
  to their invite, "Invite to a game" is the lightened `"$name's invite ends in 47h"` until it ends,
  since no invite can go to them while theirs is open; once ended, INVITE reads it away first.
- `"Invite $name"`: "Play as" (White, Black, Random; Random first chosen) and "Days per move" (1, 3,
  7; 3 chosen), as a code Game's New game, and "INVITE" in the bar ("SENDING" while it is sent).
  Sent, the page becomes `"Waiting for $name"` and "Expires in 48h", lightened, with "CANCEL"; once it
  lapses, `"$name didn't answer"`. The page reads that invite alone every 15 seconds while it is on
  screen, the Tool in front and the screen awake (PV28's rule) and the invite open; taken, it says
  "Waiting for $name" until it opens the Game's board.
- The invited phone: Play online's row "Mira* · Invites you · 47h" and a notification "Invited to
  play" over `"$name invites you to a game"`. Its page, titled with the name: `"Play $name at
  ${dayCount(days)} per move?"` in `Heading` and `"You play ${sideName(side)}. ${expiresIn(left)}."`,
  lightened, with "YES" and "NO". YES starts the Game; NO hides the invite, and the other phone is
  never told. Games between Contacts are never rated, and no copy speaks of ratings.
