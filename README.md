# Chess

Chess Puzzles, games against the computer, and Games against people online, for the Light Phone III.

Solve real positions from the Lichess puzzle database, 46,971 of them, chosen for your level.
Your Player Rating moves with every rated Puzzle, and the ones you missed wait for another try.
Or play the computer at one of eight Levels, on the phone itself, or someone online by
correspondence, a few days per Move: a friend with a code, or an opponent Chess finds for you. No
account and nothing tracked. Online Games are public: moves and results only, never names.
Puzzles and Games against the computer never leave the phone.

> **Status: 0.7.8, in Light's Tool Library. Puzzles (v1), playing the computer (v2) and playing
> online by correspondence (v3) are done.** A Light Phone III Tool built on
> [Light's SDK](https://github.com/lightphone/light-sdk).

Questions or bugs: https://github.com/yarosz/light-chess/issues

<p>
  <img src="docs/screenshots/home.png" width="32%" alt="Home: the title Chess, then Puzzles, Play the computer, Play online, Games and About in large type">
  <img src="docs/screenshots/puzzle.png" width="32%" alt="A Puzzle, Black to move after a wrong try: the Hint rings the black queen on h7, with HINT and SOLUTION under the board">
  <img src="docs/screenshots/live.png" width="32%" alt="A Game with a friend, Live · Your move: the Ruy Lopez Exchange, Black's last Move a pawn taking on c6">
</p>

_Home, a Puzzle with its Hint, and a live Game with a friend. Taken on a Light Phone III._

## What it does

- **Home.** Chess opens where you left off, with Home underneath: Puzzles, Play the computer, Play
  online, History and Settings (Pieces, Notifications, What's new and About). "Play online*" has LightOS's asterisk while a Game on it has news you haven't seen. After an update, Settings and its What's new row carry the asterisk until you open What's new, which lists every release, the ones you haven't seen marked New. Puzzles opens a page of its own: continue the Puzzle on screen, Missed,
  Past Puzzles and your Player Rating, in parentheses until it has settled. On a board, the top bar
  says what is happening: its arrow goes back, as the phone's back does, and the three squares at
  its right open the board's Menu, with Pieces (and, for Puzzles, Difficulty). The buttons for the
  moment sit under the board, and a page's buttons sit in the bottom bar, in capitals as in LightOS.
- **Puzzles.** Tap a piece, then a square, or drag it. A wrong Move shows for a moment, then is
  taken back, and you can try again. HINT marks the piece to move. SOLUTION plays the line for you.
  The board's Menu sets the Difficulty, as on Lichess: Easiest, Easier (the default), Normal, Harder
  or Hardest chooses Puzzles below or above your Player Rating, which it never changes.
- **Player Rating.** A Glicko-2 rating, like Lichess's own, picks each Puzzle near your level. Answer
  one question on first launch, or skip it.
- **Missed.** The last 100 Puzzles you failed or needed a Hint for, to replay unrated.
- **Play the computer.** Choose a Level from 1 to 8 and play as White, Black or at random. Level 8 is
  the computer's full strength, with a Think Time of 3, 10 or 30 seconds a Move. From Level 2 up it
  opens from a Book of strong players' Games. HINT shows the computer's best Move (a Game Hint), and
  MOVE NOW makes it play at once. The Menu has Takeback, Offer draw, Resign, Flip board and the
  Game's Moves. When the computer's Move ends the Game, the Result offers TAKEBACK and NEXT. START
  GAME replaces a Game in progress at once, and the old one goes to History, unfinished. A Game
  in progress is kept when you leave, and History lists your last 50 finished ones to look back
  through.
- **Play online.** The first time it opens, a notice says who receives your IP address and that online Games are published, with OK.
  The page lists your Games under a title that counts them, "Play online · 3 of 5"; five is the most
  at once. FIND GAME and CODE in the bottom bar start one. Find an opponent (FIND GAME): choose
  1, 3 or 7 days per Move, then FIND OPPONENT; you play whoever else asks for the same days per
  Move, and the page waits with CANCEL until someone does (a request expires after 7 days). Share or
  enter a code (CODE): Create code lets you choose your Side and the days per Move, then makes an Invite
  Code to tell a friend. It works once, for 48 hours. Join game takes a friend's code. Each Move
  waits for SEND, with UNDO until then. The Menu has Offer draw and Resign; a finished Game offers a
  rematch. When a player's time for a Move runs out, that player loses on time. Moves pass through
  Chess's Relay, with no name or account. While both phones have the Game open, Moves arrive at
  once and the board shows "Live · Your move" or "Live · Their move".
- **Review.** Turn the scroll wheel back to step through the Moves of the Puzzle or Game on screen.
- **Pieces.** Two sets, geometric and rounded; choose one in any board's Menu, which shows the set.
- **Captured Pieces.** In a Game, a row under the board shows the pieces each Side has taken, and
  "+3" for the Side ahead in material.
- The screen stays on while you think, for up to five minutes without a touch.

## Install

- **From Light's Tool Library.** Add Chess to your phone from the Tool Library at
  [dashboard.thelightphone.com](https://dashboard.thelightphone.com). This is the way for everyone:
  Light builds and signs it from this repository's code.
- **For tinkerers, a dev-signed build over adb.** Your Light Phone III needs developer mode and
  Allowed tools set to "All tools". Build and install it yourself:

  ```sh
  git clone --recursive https://github.com/yarosz/light-chess.git
  cd light-chess
  ./gradlew :tool:assembleDebug
  adb install tool/build/outputs/apk/debug/tool-debug.apk
  ```

  A dev-signed build is signed with the SDK's public development key, not Light's. To move to the
  Tool Library's build later, uninstall the dev-signed one first; that deletes your rating and history.

## Build

You need JDK 17 and the Android SDK (API 36). With [mise](https://mise.jdx.dev), `mise install`
provides both, and `mise tasks` lists the emulator and install commands.

```sh
./gradlew :tool:testDebugUnitTest :tool:assembleDebug
```

A plain `assembleDebug` builds for LightOS on a Light Phone III. For the emulator, use `mise run tool`
(it builds, installs and launches) or `scripts/emulator-build.sh ./gradlew :tool:assembleDebug`.
To try a build on a phone that already has Chess, without replacing it or its Games, build "Chess
preview" (`scripts/preview-build.sh [--emulator] [REF]`): package com.yarosz.chess.preview, its own
data, the staging Relay.
`AGENTS.md` describes the layout and how changes land; `RELEASING.md` how a release is made.

## Privacy

Online Games are public. Chess will publish every finished online Game in a public log, as early as
the day after it ends: its moves, its result, its time control and which day of the Game each move
was made, never names or times of day. Chess has no accounts and doesn't ask for your name, email or
phone number. Online Games pass through its Relay, ChessFax (`https://chessfax.com`), which deletes
its own copy of each Game 30 days after the last move or other action in it. Puzzles and Games
against the computer never leave this phone: the Puzzles and the opening Book ship inside the Tool,
the computer thinks on the phone itself, and your rating, Games and history stay in the Tool's own
storage. The Android permissions its package lists come from Light's SDK; Chess itself declares only
INTERNET, for online Games (ADR 0004), and POST_NOTIFICATIONS, to say on the phone that an online Game
needs you. What Chess does is in [docs/privacy.md](docs/privacy.md), and what ChessFax does with
what it receives is in [its statement](https://github.com/chessfax/relay/blob/main/docs/privacy.md);
see also [SECURITY.md](SECURITY.md).

## Credits

- Puzzles: the [Lichess puzzle database](https://database.lichess.org/#puzzles) (lichess.org),
  released under CC0. The Pack is built from the dump of 2026-09-09 (`docs/pack.md`).
- The computer: [Pirarucu](https://github.com/ratosh/pirarucu), a chess engine by Raoni Campos
  (ratosh) and its contributors, under GPL-3.0, vendored with the changes listed in
  `vendor/pirarucu/README.md`.
- Opening book: the [Lichess games database](https://database.lichess.org/#standard_games)
  (lichess.org), released under CC0. The Book is built from the January 2018 dump (`docs/book.md`).
- Pieces: original drawings made for Chess (two sets), released under CC0 1.0 (no rights reserved).
  The drawings are in `art/pieces/`.
- Built on Light's SDK (MIT) and the libraries it brings, listed in `NOTICE` and on the About screen.

## Support

Chess is free. If you enjoy it, you can [buy me a coffee](https://buymeacoffee.com/yarosz).

## Licence

Copyright 2026 Nicolas Yarosz. Chess is free software under the GNU General Public License, version 3
or later (`LICENSE`). Contributions need a copyright assignment (`CONTRIBUTING.md`).
