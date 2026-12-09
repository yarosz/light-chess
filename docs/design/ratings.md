# Ratings on the phone (design, PV74)

Status: design for review. No Tool code yet. The build starts after the fax-number rework (#113)
merges, and changes nothing that rework owns.

Sources: chessfax/protocol `protocol.md` "v3.4" at tag v3.4.0-rc.2, especially "What the phone does
with this (v3.4)"; the approved privacy wording (`docs/privacy.md`, "Ratings", on #105); decision log
PV77 (the cap of five), PV41 (unsent requests), V3 (`no_backup`) and W9 (write before send). The mocks
are in `docs/design/ratings/`: `ratings-storyboard.png` (every screen and failure) and
`board-options-storyboard.png` (three places for the numbers on the board).

## What the player gets

A Game from Find an opponent is rated. The player's rating follows them from Game to Game with no
account. Chess keeps it on the phone in a rating note that the Relay signs. Each side sees the other's
rating on the board. Ratings can't be turned off (owner).

Every other Game is unrated and shows no rating anywhere: an Invite Code, a fax-number Game, a
rematch, Play in person, and the computer. A Find an opponent Game is also unrated when no Move was
played (a cancelled Game included), when the Referee did not judge every entry, or when the other
phone sent no note.

## Words (added to CONTEXT.md in this PR)

These are in `CONTEXT.md` now, so code and copy use them from the first build PR. The protocol's own words are kept. "Player Rating" stays
the Puzzles' word, so the online one needs its own: Correspondence Rating, as every online Game is a
Correspondence Game. Copy says "Your rating".

**Correspondence Rating**:
The user's strength in rated Games, a Glicko-2 rating with its deviation and volatility, read from
the Rating Note. Shown with "?" while Provisional. Never the Player Rating, which is for Puzzles.
_Avoid_: rating (alone), Elo, score

**Rating Note**:
The one signed record of the Correspondence Rating the phone keeps (protocol v3.4 "note"). It also holds the
number of Rated Games, the Conduct Count, the day it was issued, a random id and the Rating Token of each
open rated Ticket or Game. Every request that carries it uses it once and answers the next one. Kept
out of every backup.
_Avoid_: token, certificate, account

**Rated Game**:
A Game from Find an opponent whose two Tickets were opened with a Rating Note, that has a Move, and
that the Referee judged throughout. Decided by the Relay when the Game closes.
_Avoid_: ranked game, competitive

**Rating Token**:
The Relay's 16-byte name for one rated Ticket and the Game it becomes, held in the Rating Note until
it is Settled. Only the Relay can compute one. Not a Live ticket, not an Invite Code.
_Avoid_: slot (that is the cap of five's unit)

**Settle**:
Asking the Relay to take every finished Game and ended Ticket on the Rating Note into it, at once,
in the order their results were written. Chess settles as soon as one ends, and always within 30 days.
_Avoid_: sync, claim, collect (the privacy statement's word for readers; fine in copy, not in code)

**Provisional**:
An Correspondence Rating whose deviation is above 110. Shown with "?" after the number ("1500?"). On a
measured run of the reference Glicko-2 this lasts 11 to 22 Rated Games, depending on how sure the
opponents' ratings are.
_Avoid_: unrated, beginner

**Conduct Count**:
The number of Rated Games a player lost on time after leaving them (the Relay never sent them the
latest Move) or after a refused entry. Shown, never punished, in v3.4. Shown as "Left unfinished".
_Avoid_: penalty, strikes, abandonment rate

**Start over**:
Taking a fresh Rating Note at 1500, Provisional, because the old one is lost or refused. It can't be
undone and nothing carries over.
_Avoid_: reset (the Puzzles' word for the Player Rating; the RESET button is UI copy only)

## The data shape

One file, `rating.json`, in `no_backup` beside `correspondence.json` (V3). It is never in a Backup
copy, whatever #76 decides about Seats: a note restored from a backup is a used note anyway, and a
bearer value must not leave the phone.

```kotlin
data class RatingFile(
    val note: Note?,                    // null until the first rated Ticket answers
    val pending: NoteRequest?,          // the one request in flight; written before it is sent
    val failedChecks: Int,              // answers to `pending` that failed the check; 2 = Stuck
    val tokens: Map<RatingToken, TokenRef>,   // equal to note.open, plus the token `pending` will add
    val keys: Map<Int, PublicKey>,      // GET /v3/note/keys, refreshed at most hourly
    val changes: Map<SeatHash, Change>, // what History and the end of a Game show, pruned with History
    val startedOver: StartOverReason?,  // shown once on Find an opponent, then cleared
)

sealed interface NoteRequest {          // the body Chess sends again, byte for byte, until answered
    data class Open(val seatHash: SeatHash, val body: String) : NoteRequest   // POST /v3/match
    data class Settle(val body: String) : NoteRequest                          // POST /v3/note/settle
    data class Renew(val body: String) : NoteRequest                           // POST /v3/note/renew
}

data class TokenRef(val seatHash: SeatHash, val ended: EndedOn?)  // the Ticket, then its Game
sealed interface EndedOn { data class Seen(val day: Int) : EndedOn; data object Unwatched : EndedOn }

data class Change(val before: Int?, val after: Int?, val outcome: Outcome)  // hundredths, as the note
enum class Outcome { NOT_COUNTED, RATED, UNRATED }
enum class StartOverReason { SPENT, EXPIRED, BAD_NOTE, CHOSEN }
```

`Note` is the parsed note (its fields as protocol v3.4 "The note" lists them) with its wire text, made
only by a parser that checks the form. A Rating Token is the seat hash's partner: the Ticket's seat secret
is also its Game's, so one `SeatHash` names the Ticket and then the Game, and `correspondence.json`
gains only the Game's `rating` object (both sides' numbers, from the matched answer). Nothing else in
`correspondence.json` changes.

A Ticket opened with a note and a Game with `rating` read their own token from `tokens` by seat hash.
`tokens` mirrors `note.open` after every replace; a test holds them equal.

## The queue

One request that carries the note is in flight at a time. The next one is chosen by a pure function
of the file and the clock, so there is no list to keep in order:

| First that applies | Request |
|---|---|
| `pending` is set | send `pending` again, the same body |
| a token has `ended` set | Settle |
| the player tapped FIND OPPONENT | Open, with the note, or `"new"` when there is none |
| the note is more than 90 days old | Renew |

Settle comes before a waiting Open, so a Ticket never meets `note_full` or `note_overdue` for a Game
the phone already knows has ended.

Each request goes in W9's order:

1. Write `rating.json` with `pending` set (an Open also writes the Ticket to `correspondence.json`
   first, as today, PV41).
2. Send it.
3. Check the answer's note (below). If it passes, write in one file write: `note` replaced, `pending`
   cleared, `tokens` updated (the new token added after an Open; the settled ones removed after a
   Settle), `changes` updated, `failedChecks` 0.
4. A lost answer keeps `pending` and sends it again before anything else. The Relay answers a retry
   with the stored answer, also after a key rotation.

When the queue runs: on every sync the background job already makes (PV28, every 15 minutes), when
Play online, Find an opponent or a board opens, and right after a sync shows that a rated Game ended.
The periodic job keeps running while `tokens` is not empty, even with no Game left on Play online, so
a result is settled within a day of the phone seeing it end. A phone that stays offline longer than 30
days gets `note_overdue` only on an Open or a Renew, and the queue settles before either.

When a token's Ticket or Game ends:

- Seen: the phone read the Game's Result, saw the Ticket cancelled or expired, or got
  `404 ticket_not_found` for it. `ended = Seen(today)`.
- Unwatched: the phone stopped reading the Game (Out of sync, Update Chess, Forget game, Game
  deleted) before it saw a Result. `ended = Unwatched`: Chess tries a Settle once a day. A
  `409 game_not_over` changes nothing and is not an error. The Relay writes every result within
  30 days of the Game's latest entry, so the token always leaves.

## Checking a note

Before an answer's note replaces the held one, Chess checks that:

- it is well formed (the protocol's rule);
- its `kid` is in `keys` and the Ed25519 signature verifies (a `kid` not in `keys` reads
  `GET /v3/note/keys` once more first);
- its tokens are exactly the ones the request leaves: the old ones plus the answer's `token` after an
  Open, the old ones less the settled ones after a Settle, the same ones after a Renew.

A failed check keeps the old note and `pending`, adds 1 to `failedChecks` and sends again on the next
run of the queue. A second failure makes the note Stuck: the Relay answers retries with the stored
answer, so the Relay is wrong, not the phone. Chess never keeps a note that fails.

Build risk, not an owner call: Ed25519 verification needs a pure-Kotlin verifier or an allowlisted
library. LightOS's Android level and light-sdk's allowlist decide which. Check this before the build
PR starts.

## Where a rating shows

| Place | What | Frame |
|---|---|---|
| Home | Nothing. Home stays quiet, as it does for the Player Rating (Q1). | 1 |
| Find an opponent, before and while waiting | A row "Your rating · 1523" ("1500?" before any rated Game), under the page's own lines. It opens Your rating. | 2, 4 |
| Your rating (a page) | The number in LightOS Title size; "The ? goes after about 15 rated games." while Provisional; "24 rated games · Left unfinished · 0"; "1 game not counted yet. It counts when Chess can reach ChessFax." while a token has ended; "Games from Find an opponent are rated. Games with a code are not." No reset row. | 3, 13 |
| The board of a Rated Game | The action row's two ends, lightened `Fine`: the Opponent's rating at the left, the user's at the right, the sides the Captured Pieces use (J1). Each Provisional rating carries "?". An end that doesn't fit beside the centred buttons is left out (`StripFitTest`). | 5 |
| The Game's Menu | First, two lightened lines: "ABCD · 1610? · 3 rated games" and "You · 1523 · 24 rated games". The Opponent's line ends with "· Left 1 unfinished" when their Conduct Count is above 0. | 6 |
| The end of a Rated Game | The right end reads "Not counted" until the Settle that takes it in, then the new rating and the change, "1543 +20" or "1509 −14" (a real minus sign). | 7, 8 |
| History | A Rated Game's row ends with its change, "2026.12.09 · ABCD · Won +20", or "· not counted" before the Settle. Other rows are unchanged. | 9 |

The numbers on the board come from the Game's `rating` object, as both phones saw them at their
Tickets, for the whole Game. The user's own number on the board is that number too, not the current
note: with several open Games, the board shows what the Opponent sees.

The change at the end is the note's rating after the Settle less its rating before it. When one Settle
takes in several Games, Chess splits the change with the reference Glicko-2 in the protocol's order
and gives the last Game whatever is left, so the changes add up to the signed note.

TalkBack: the ends read "Their rating 1610, provisional. Your rating 1523." At the end: "Your rating
1543, up 20" or "Your rating isn't counted yet".

Rejected for the board, drawn in `board-options-storyboard.png`:

- B, numbers only in the Menu: nothing on the board says the Game is rated.
- C, both numbers in the title for 5 seconds when the board opens: gone before most players read it,
  and the title is the status (E1).

## The Conduct Count

Shown, not punished. The user's own count is on Your rating, always ("Left unfinished · 0"). The
Opponent's shows in the Game's Menu only when it is above 0, so most Games say nothing about it. It is
never on the board, in History or on Play online. It changes no pairing and no number.

## An unrated Game

- A Game that was never going to be rated (a code, fax numbers, a rematch, Play in person, the
  computer) shows nothing: no ends on the board, nothing in its Menu or in History.
- A Find an opponent Game whose matched answer had no `rating` (the other phone has no ratings yet)
  shows no ends, and its Menu's first line says "Unrated: their Chess has no ratings yet."
- A Find an opponent Game with `rating` that closes unrated shows "Unrated" at the right end at its
  Result, and its Menu says why: "Unrated: no move was played." (cancelled Games included, PV81) or
  "Unrated: ChessFax couldn't check every move."
- Chess never sends a note on an Invite Code, a fax-number invite, a rematch or a Game in person.

## Failures

| What happens | What the player sees | Frame |
|---|---|---|
| No network | Requests wait, as every Play online request does (PV41). A finished Game reads "Not counted" and Your rating says "1 game not counted yet. It counts when Chess can reach ChessFax." | 13 |
| A note that is overdue (`409 note_overdue`) | Nothing new. The queue settles before every Open, so the Relay refuses only when the phone did not know a result was written; Chess then settles and sends the Open again by itself. | none |
| `409 note_full` | Settle first. If the Relay has not written the result yet (`game_not_over`), Find an opponent shows the existing "Try again in a minute". | 14 |
| An answer's note fails the check twice (Stuck) | FIND OPPONENT asks, once per Ticket, "Your rating can't be updated for now." over "Play this game unrated, or reset your rating to 1500.", with UNRATED and RESET. UNRATED opens the Ticket with no note; the stuck request keeps retrying. RESET asks "Reset your rating to 1500?" over "Your rating of 1523 can't be brought back." with YES and NO. Your rating shows "Can't be updated for now". | 15, 16 |
| `409 note_spent`, `409 note_expired` or `401 bad_note` with no request of Chess's own waiting | A lost note: Chess starts over with `"new"` on the next Ticket, and Find an opponent says once, under the waiting Ticket, "Your rating starts again at 1500:" then "it was used on another phone." (spent), "it was not used for six months." (expired) or "ChessFax could no longer check it." (bad note). | 17 |
| The cap of five | Unchanged (PV77). A Ticket uses one slot whether or not it is rated. | none |

Starting over, chosen or not, drops `note`, `pending` and `tokens`. The open Games those tokens named
play on, but their results are never taken in: their ends keep the Game's numbers during play, and
the right end reads "Unrated" at the Result, with the Menu line "Unrated: your rating started again."

## What's new

For the release that ships ratings (`docs/release-notes/<version>.md`):

> Find opponent games are now rated. Your rating stays on this phone, with no account.

## Next to the work in flight

- Fax numbers (#113): no change to its screens. Games with someone on your fax numbers stay unrated,
  and the exchange ask after a Find an opponent Game is untouched. The Play online page and its bar
  stay as PV77 left them: no rating on any row.
- Settings and History (#109, merged): History gains only the row suffix above.
- Cancel game (PV81, pending): a cancelled Game has no Move, so it settles as unrated.
- Privacy: the approved "Ratings" text on #105 already says what the note holds and the 30 and 211
  days; About's in-app text gains nothing beyond it.
- Notifications: no new notification and no rating in the existing ones.

## Open questions for the owner

1. Where the numbers sit on the board: A (the action row's ends), B (the Menu only) or C (a 5-second
   title). Recommended: A.
2. Provisional mark: online ratings read "1500?" (the protocol and the brief), while the Player Rating
   reads "(1176)" (Q1). Recommended: keep both; they are different ratings, and "?" is what online
   chess players know.
3. The Conduct Count's words, "Left unfinished", and showing the Opponent's only above 0.
   Recommended: yes to both.
4. A "Reset rating" row on Your rating, as Puzzles has. Recommended: no; RESET only when the note is
   Stuck. A reset would let a player drop a run of losses.
5. The What's new line above. Recommended as written.
