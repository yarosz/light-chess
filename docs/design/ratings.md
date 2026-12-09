# Ratings on the phone (design, PV74)

Status: design for review. No Tool code yet. The build starts after the fax-number rework (#113)
merges, and changes nothing that rework owns.

Sources: chessfax/protocol `protocol.md` "v3.4" at tag v3.4.0-rc.2, especially "What the phone does
with this (v3.4)"; the approved privacy wording (`docs/privacy.md`, "Ratings", on #105); decision log
PV41 (unsent requests), PV77 (the cap of five), V3 (`no_backup`), W9 (write before send) and J1 (the
Captured Pieces' ends). The mocks are in `docs/design/ratings/`: `ratings-storyboard.png` (every screen
and failure) and `board-options-storyboard.png` (four places for the numbers on the board, drawn at
the LP3's own geometry in a middlegame with captures).

## What the player gets

A Game from Find an opponent is rated. The player's rating follows them from Game to Game with no
account. Chess keeps it on the phone in a rating note that the Relay signs. Each side sees the other's
rating on the board. Ratings can't be turned off (owner).

Every other Game is unrated and shows no rating anywhere: an Invite Code, a fax-number Game, a
rematch, Play in person, and the computer. A Find an opponent Game is also unrated when no Move was
played (a cancelled Game included), when the Referee did not judge every entry, or when either Ticket
was opened without a note.

## Words

The new domain words are in `CONTEXT.md` in this PR: Correspondence Rating, Rating Note, Rated Game,
Rating Token, Settle, Provisional, Conduct Count and Start over. "Player Rating" stays the Puzzles'
word, so the online one is the Correspondence Rating, as every online Game is a Correspondence Game.
Copy says "Your rating". The copy choices below that are still open with the owner (the "?", the
conduct label) are not in `CONTEXT.md`.

## The data shape

One file, `rating.json`, in `no_backup` beside `correspondence.json` (V3). It is never in a Backup
copy, whatever #76 decides about Seats: a note restored from a backup is a used note anyway, and a
bearer value must not leave the phone.

```kotlin
data class RatingFile(
    val note: Note?,                    // null until the first rated Ticket answers
    val pending: NoteRequest?,          // the one request in flight; written before it is sent
    val failedChecks: Int,              // completed checks of answers to `pending` that failed
    val tokens: Map<RatingToken, TokenRef>,  // always exactly note.open
    val keys: KeyList?,                 // GET /v3/note/keys and when it was read
    val changes: Map<SeatHash, Change>, // what a Game's end and History show, pruned with History
    val startedOver: StartOverReason?,  // shown once on Find an opponent, then cleared
)

sealed interface NoteRequest {          // sent again byte for byte until a definite answer
    val body: String
    data class Open(val seatHash: SeatHash, val seatSecret: String, val days: Int,
                    override val body: String) : NoteRequest         // POST /v3/match
    data class Settle(override val body: String) : NoteRequest       // POST /v3/note/settle
    data class Renew(override val body: String) : NoteRequest        // POST /v3/note/renew
}

data class TokenRef(val seatHash: SeatHash, val ended: Ended?)
data class Ended(val watched: Boolean, val nextTry: Instant)   // watched: the phone saw the end

sealed interface Change {
    data object NotCounted : Change
    data class Rated(val delta: Int?) : Change   // null when settled with other Games
    data class Unrated(val why: UnratedWhy) : Change
}
enum class UnratedWhy { NO_MOVE, NO_RATING_AT_START, NOT_JUDGED, STARTED_OVER }
enum class StartOverReason { SPENT, EXPIRED, BAD_NOTE, CHOSEN }
```

`Note` is the parsed note (its fields as protocol v3.4 "The note" lists them) with its wire text, made
only by a parser that checks the form. The Ticket's seat secret is also its Game's, so one `SeatHash`
names the Ticket and then the Game. `correspondence.json` gains only the Game's `rating` object (both
sides' numbers, from the matched answer of `POST` or `GET /v3/match` or a Switch). A Switch keeps the
Ticket's seat hash, so its token is unchanged; the Switch carries no note.

`tokens` equals `note.open` after every write; a test holds them equal. A pending Open is tied to its
Ticket by the seat hash in `NoteRequest.Open`, not by a token, which only the answer gives.

## The queue

`FriendOwner` (one per process) is the only sender of a request that carries the note, and the only
sender of every Find an opponent `POST /v3/match`, rated or not. It chooses and writes `pending` under
one lock, so the background job and a screen never pick two requests. The next request is a pure
function of the file, the player's tap and the clock:

| First that applies | Request |
|---|---|
| `pending` is set | send `pending` again, the same body |
| a token's `ended.nextTry` has passed | Settle |
| the player tapped FIND OPPONENT | Open, with the note, or `"new"` when there is none |
| the note is more than 90 days old | Renew |

An ended token whose result is not written yet never blocks the Open: its `nextTry` moves on, and the
queue goes past it.

An Open goes in W9's order: write `rating.json` with `pending` (it holds the seat secret and the days),
then write the Ticket to `correspondence.json` ("Saved · will send", PV41), then send. A crash between
the two writes leaves `pending` with no Ticket row; on start, the owner writes the row from `pending`.
When the answer passes, `rating.json` is written first (note, token, `pending` cleared), then the
Ticket's state; a crash between them leaves the Ticket "Saved", which the next `GET /v3/match`
(it carries no note) puts right.

When the queue runs: on every run of the periodic job (PV28; every 15 minutes, DESIGN.md "Play a
friend"), when Play online, Find an opponent or a board opens, and right after a sync shows a rated
Game ended. The periodic job keeps running while `tokens` is not empty, even with nothing left on Play
online.

A token's end:

- Watched: the phone read the Game's Result, saw its Ticket cancelled or expired, or got
  `404 ticket_not_found`. `nextTry` is now.
- Not watched: the phone stopped reading the Game (Out of sync, Update Chess, Game deleted, Forget
  game) before it saw a Result. `nextTry` is now. If the Game is read again (Chess was updated), the
  end is cleared until it is seen.
- A Settle answered `409 game_not_over` moves every ended token's `nextTry` on: one hour for a
  watched end (an expired Ticket's result is written by the end of that day), one day for one not
  watched (the Relay closes the Game by time, at most 30 days after its latest entry).

## Answers

`pending` is dropped only on an answer that says the note was not used, or that gives the next note.
So a `409 note_spent` always means the note was used by a request this phone no longer has: on
another phone, or from a backup.

| Answer to `pending` | `pending` | The note | The player sees |
|---|---|---|---|
| None: a timeout, no connection, a 5xx | kept, sent again | kept | PV41's "Saved · will send" on the waiting Ticket; nothing for a Settle or Renew |
| A note that passes the check | cleared | replaced, tokens updated | the new numbers |
| A note whose check completes and fails | kept, sent again on the next run | kept | nothing the first time; the second time, stuck (below) |
| A note whose check can't complete (the key list can't be read) | kept | kept | nothing; it doesn't count as a failed check |
| An Open answered with no `note` (a Ticket that already exists for this seat secret, or a Relay older than 3.4) | cleared | kept, unused | the Ticket waits as usual; its Game is unrated |
| `429 matchmaker_full` | kept, sent again after `Retry-After` | kept | "Try again in a minute", as today |
| `409 note_full` on an Open | cleared | kept | the question "Play this game unrated?" (below) |
| `409 note_overdue` on an Open or a Renew | cleared | kept | nothing: a Settle goes first (the Relay never refuses it for this), then the Open again |
| `409 game_not_over` on a Settle | cleared | kept | nothing; `nextTry` moves on |
| `409 note_spent`, `409 note_expired`, `401 bad_note` | cleared | dropped, with `tokens` | Start over (below) |
| `400 bad_request` | cleared | kept | "Couldn't save" on Find an opponent; a Relay or phone bug, counted by the error counts |

## Checking a note

Before an answer's note replaces the held one, Chess checks that:

- it is well formed (the protocol's rule);
- its `kid` is in `keys` and the Ed25519 signature verifies; a `kid` not in `keys` reads
  `GET /v3/note/keys` once more first, whatever the cached list's age;
- its tokens are exactly the ones the request leaves: the old ones plus the answer's `token` after an
  Open, the old ones less the settled ones after a Settle, the same ones after a Renew.

Only a check that ran to the end counts. After two failed checks the note is stuck: the Relay answers
retries with the stored answer, so the Relay is wrong, not the phone. Chess keeps sending the stuck
request once a day, and a later answer that passes ends it. Chess never keeps a note that fails.

Build note: Ed25519 verification uses `org.bouncycastle:bcprov-jdk18on`, which is on light-sdk's
dependency allowlist (`allowed-dependencies.txt`), at an exact version as the platform rules require.
The Contacts core (#107) already reaches X25519 through JCA, so the build follows the same pattern
and adds no other library.

## Where a rating shows

| Place | What | Frame |
|---|---|---|
| Home | Nothing. Home stays quiet, as it does for the Player Rating (Q1). | 1 |
| Find an opponent, before and while waiting | A row "Your rating · 1523" ("1500?" before any rated Game), under the page's own lines. It opens Your rating. | 2, 4 |
| Your rating (a page) | The number in LightOS Title size; then lightened lines: "The ? goes after about 15 rated games." while Provisional; "No rated games yet." or "24 rated games"; "Conduct · 0" and its line "Conduct counts the games you lost on time after leaving them or after a refused move."; "1 game isn't counted yet. Chess counts it when it can reach ChessFax." while a token has ended; "Your rating can't be updated for now." while stuck; "Only games from Find an opponent are rated." No reset row. | 3, 13 |
| The board of a Rated Game | A second line in the top bar's title (E3 allows two), lightened, under the status: "ABCD 1610? · you 1523", the Game's current label first. A Provisional rating carries "?". The action row stays the Captured Pieces' and the buttons' (P3, J1, E12, E13). | 5 |
| The Game's Menu | After the halt line when there is one, two lightened lines: "ABCD · 1610? · 3 rated games" and "You · 1523 · 24 rated games", with the Game's current label. The Opponent's line adds "· Conduct 1" when their Conduct Count is above 0. Once the Game is settled, the user's line shows the note's current rating. | 6 |
| The end of a Rated Game | The title's second line reads "Rating not counted yet" until the Settle that takes it in, then the change and the new rating, "Your rating +20 · 1543", "Your rating −14 · 1509" (a real minus sign) or "Your rating +0 · 1523", or "Your rating 1543" when one Settle took in several Games. | 7, 8 |
| History | A Rated Game's row ends with its change, "2026.12.09 · ABCD · Won +20", or "· not counted" before the Settle. Other rows are unchanged. | 9 |

The second line shows in every state of a Rated Game, buttons or not, because it uses no room the
board or the action row has. Every Play online status fits the title's first line (measured in the
mocks' font: the widest, "ChessFax refused that move", is 657 of 720 px). If a status ever needs two
lines, it keeps them and the rating line is left out for that moment; the Menu still has both
numbers. `StripFitTest` gains the second line with its widest strings ("ABCD 4000? · you 4000?",
"Your rating −350 · 4000", "Rating not counted yet") under every rated status, and checks the two
lines together fit the 40 dp bar: two `Fine` lines at 1.15 take 37.3 dp. Chess draws the board's
title itself (`BoardTopBar`), so the second line is one more lightened `LightText` there, with no
SDK change.

The numbers during play come from the Game's `rating` object, as both phones saw them at their
Tickets, for the whole Game: with several open Games the board shows what the Opponent sees.

The change is the note's rating after the Settle less its rating before it, each rounded to a whole
point first. Chess shows it only when the Settle took in this Game alone. When it took in several (the
phone was offline while two Games ended), each shows only the new rating: the order the Relay applied them in
changes each one's share, and only the Relay computes Glicko-2 (protocol "The rating update").

TalkBack reads the title's two lines as one: "Your move, 2 days. ABCD 1610, provisional. You 1523."
At the end: "You won by resignation. Your rating went up 20, to 1543." or "... Rating not counted
yet."


Rejected for the board, drawn in `board-options-storyboard.png` at the LP3's geometry (a 37.33 dp
action row, not the emulator's 61 dp):

- A, the action row's ends. They belong to the Captured Pieces and the Material Lead (P3, J1). On the
  phone the row has no spare line: the numbers land under the pieces, "1523" reads as part of the
  "+2" lead, "+20" sits under "+2", and SEND and UNDO crowd them. The first draft hid this with a
  position with no captures and the emulator's taller row.
- B, the numbers only in the Game's Menu: nothing on the board says the Game is rated, and the
  result's change has nowhere to show at the end.
- C, the Opponent's rating on the Game's row in Play online, plus the Menu: the row grows on a page
  whose five rows must fit without scrolling (PV77), and the board still says nothing.

## The Conduct Count

Shown, not punished. The user's own count is on Your rating, always, with the line that says what it
counts. The Opponent's shows in the Game's Menu only when it is above 0, so most Games say nothing
about it. It is never on the board, in History or on Play online. It changes no pairing and no number.

A rated Game the phone stops reading (Out of sync, Update Chess) and then loses on time can count as
left by the protocol's rule. The phone can't prevent that; keeping Chess updated does. Forget game on
a rated Game that is not over says, in its second tap's line, "Tap again to forget. If you then lose
on time, it counts in your conduct."

## An unrated Game

- A Game that was never going to be rated (a code, fax numbers, a rematch, Play in person, the
  computer) shows nothing: a one-line title on the board, nothing in its Menu or in History.
- A Find an opponent Game whose matched answer had no `rating` has a one-line title, as today. Its Menu's first line
  (after the halt line) says "Unrated. This game started without a rating."
- A Find an opponent Game with `rating` that ends with no Move reads "Unrated" on the title's second
  line at once, and its Menu says "Unrated. No move was played." (a cancelled Game included; Cancel game is
  pending as PV81).
- A Game with `rating` and a Move that the Settle answers `unrated` reads "Unrated" there, and its Menu
  says "Unrated. ChessFax couldn't check every move." That is the only reason left in protocol v3.4
  "Which Games are rated" once a Move and both notes are known.
- After Start over, the open Games of the dropped note play on with their numbers, and end
  "Unrated" with "Unrated. Your rating started again at 1500."
- Chess never sends a note on an Invite Code, a fax-number invite, a rematch or a Game in person.

## Failures

| What happens | What the player sees | Frame |
|---|---|---|
| No network | Requests wait, as every Play online request does (PV41). A finished Game reads "Rating not counted yet", and Your rating says "1 game isn't counted yet. Chess counts it when it can reach ChessFax." | 13 |
| An overdue note | Nothing. The Open's `409 note_overdue` sends a Settle, then the Open again. | none |
| The note holds five Games, one of them finished but not counted (the Relay hasn't written its result, or the phone stopped reading the Game) | FIND OPPONENT asks "Play this game unrated?" over "One of the 5 games on your rating isn't counted yet.", with YES and NO. YES opens the Ticket with no note; NO sends nothing. The cap of five on Play online is unchanged (PV77): a Game leaves its slot when it is over, its token when it is settled. | 14 |
| An answer's note failed its check twice (stuck) | FIND OPPONENT asks, once per tap, "Your rating can't be updated for now." over "Play this game unrated, or start again at 1500.", with UNRATED and RESET, before any Ticket is written. UNRATED opens a Ticket with no note. RESET asks "Start again at 1500?" over "You can't get your rating of 1523 back.", with YES and NO; YES drops the note, `pending` and `tokens`, then opens the Ticket with `"new"`. Back sends nothing and writes no row. If the stuck request was an Open, its Ticket stays a row like any other; its Game ends "Unrated" for this phone. | 15, 16 |
| `409 note_spent`, `409 note_expired` or `401 bad_note` | Start over: the note and its tokens are dropped. If the refused request was an Open, it is sent again at once with `"new"`; otherwise the next Open uses `"new"`. Find an opponent says once, under the waiting Ticket, "Your rating was used on another phone, so it starts again at 1500." (spent), "Your rating wasn't used for six months, so it starts again at 1500." (expired) or "ChessFax can no longer check your rating, so it starts again at 1500." (bad note). | 17 |
| The cap of five | Unchanged (PV77). A Ticket uses one slot whether or not it is rated. | none |

## What's new

For the release that ships ratings (`docs/release-notes/<version>.md`):

> Games from Find an opponent are now rated. Your rating stays on this phone, and your opponent sees it.

## Next to the work in flight

- Fax numbers (#113): no change to its screens. Games with someone on your fax numbers stay unrated,
  and the exchange ask after a Find an opponent Game is untouched. The Play online page and its bar
  stay as PV77 left them: no rating on any row.
- The protocol copy: `protocol/` is at v3.2.0-rc.2. The build PR moves it, and `PROTOCOL_VERSION`, to
  the final v3.4 tag after #113 has merged; v3.4's text carries v3.2 unchanged and leaves v3.3 out, so
  #113's requests read the same. The build waits for that tag.
- Settings and History (#109, merged): History gains only the row suffix above.
- Privacy: the approved "Ratings" text on #105 says what the note holds, who sees what, and the 30
  and 211 days. About's in-app text gains nothing beyond it.
- Notifications: no new notification and no rating in the existing ones.

## Open questions for the owner

1. Where the numbers sit on the board. Recommended: D, a second, lightened title line, plus the
   Menu. It is the only place on the board that competes with nothing: the action row's ends belong
   to the Captured Pieces (A, rejected), and the Menu alone (B) or Play online's rows (C) leave the
   board silent about a rated Game. It also gives the Result's change a home in the same place.
2. The provisional mark: "1500?" online (the brief's mark), while the Player Rating reads "(1176)"
   (Q1). Recommended: "?" online and parentheses for Puzzles; they are different ratings, and "?" is
   the mark online chess players know.
3. The conduct label, "Conduct · 1", with its explaining line on Your rating, and the Opponent's shown
   only above 0. Recommended: yes. ("Left unfinished" was drawn first; it names only one of the two
   things the count counts.)
4. A "Reset rating" row on Your rating, as Puzzles has. Recommended: no. Starting over is possible
   anyway by clearing Chess's data; a row would make throwing away a run of losses one tap. RESET
   shows only when the note is stuck.
5. Existing players accepted the one-time privacy notice before ratings. Recommended: no new notice;
   the What's new line says the opponent sees the rating, and the privacy statement says the rest.
6. The What's new line above. Recommended as written.
