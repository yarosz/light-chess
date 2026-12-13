# Chess

The language of the Chess tool: a Light Phone III Tool for solving chess puzzles, playing the
computer, and playing other people online by correspondence, built for any LP3 owner who wants a
quiet, serious game.

## Platform

**Tool**:
An installable capability on LightOS, built with Light's SDK.
_Avoid_: app

**Beta feature**:
A part of the Tool that is off unless the player has turned beta features on, with seven taps on
About's version line. One switch turns every Beta feature on; it is kept on the phone and never told
to the Relay (PV76).
_Avoid_: experiment, flag, labs

**Beta feedback**:
A message the player writes and chooses to send to the Relay while beta features are on: their
words, the Tool's version and the Beta features on, nothing else (PV76).
_Avoid_: report, telemetry

**Clockwise (CW), counterclockwise (CCW)**:
The two ways the LP3's wheel turns, as Light names them in `KEYCODE_WHEEL_CW` (318) and
`KEYCODE_WHEEL_CCW` (317): seen from outside the phone, as a clock's hands are seen. On a board CW
steps forward, toward the latest Position, and CCW steps back (PV89). Words for code, tests and docs,
not for the screen.
_Avoid_: wheel up, wheel down (they depend on where the wheel is seen from)

## Play

**Side**:
White or Black: the pieces one player moves. A Position says which Side is to move.
_Avoid_: colour, color

**Position**:
Where every piece stands, whose move it is, and the castling, en passant and move-count facts that
decide which moves are legal. Two Positions are the same when all of these match.
_Avoid_: board (the board is the drawing on screen that shows a Position), FEN (a FEN is one way of
writing a Position down)

**Move**:
One player moving one piece (castling counts as one Move). Always legal in the Position it is
played from.
_Avoid_: turn

**Ply**:
One Move by one side, counted from the start of a Game or Puzzle. White's first Move is ply 1.
_Avoid_: half-move, turn

**Piece Set**:
The player's chosen look for the pieces: geometric or rounded. It changes how the pieces are drawn
and nothing about play.
_Avoid_: theme (a theme is a kind of Puzzle), skin, style

**Review**:
Stepping backward and forward through the Moves already played, without changing the Game or
Attempt. Leaving Review returns to the latest Position.
_Avoid_: history mode, replay (a Missed Puzzle is replayed; a finished Game is reviewed)

**Onboarding**:
The guided run through the board for a new player (PV82): the last Move of Morphy's Opera Game
(Paris, 1858) to play, then Review with the wheel, the wheel's click (PV89), Latest and the back
arrow, each asked for once.
Settings' "How to play" plays it, for everyone since 0.7.8 (PV88); a Beta feature in 0.7.7.
_Avoid_: tutorial, walkthrough

## Puzzles

**Pack**:
The set of Puzzles that ships inside the Tool. A new version of the Tool may ship a new Pack.
_Avoid_: database, puzzle set

**Puzzle**:
A Position and its Solution, taken from the Lichess puzzle database. The first Move of a Puzzle is
the opponent's; the user plays from the Position after it.
_Avoid_: problem, exercise, tactic

**Solution**:
The stored line of Moves that solves a Puzzle. Any Move that gives checkmate also solves the step
it is played on.
_Avoid_: answer, line, key

**Puzzle Rating**:
How hard a Puzzle is, on the same scale as the Player Rating.
_Avoid_: difficulty (that is the Puzzle Difficulty), level

**Band**:
The Puzzles in the Pack whose Puzzle Rating falls in one 100-point slice, such as 1500 to 1599.
_Avoid_: bucket, tier, level

**Player Rating**:
The user's own puzzle-solving strength. It changes after each rated Attempt and decides which
Puzzles come next. Shown in parentheses until it has settled.
_Avoid_: Elo, score, rating (alone)

**Attempt**:
One try at one Puzzle, from its first Move to its end. An Attempt is Open while it is under way,
then Solved, Failed or Hinted. Only a first Attempt at a Puzzle can change the Player Rating.
_Avoid_: try, round, session

**Failed**:
An Attempt in which the user played a Move that is not in the Solution and does not give
checkmate, or gave up and looked at the Solution. It counts against the Player Rating once.
_Avoid_: wrong, lost

**Hinted**:
An Attempt in which the user took a Puzzle Hint before going wrong. It ends unrated: the Player
Rating does not change.
_Avoid_: assisted, skipped

**Try Mode**:
What an Attempt becomes after a wrong Move: the Move shows for a moment, is taken back, and the
user may keep trying.
Nothing done in Try Mode changes the Player Rating.
_Avoid_: retry, practice

**Puzzle Difficulty**:
How far below or above the Player Rating the next Puzzles are chosen: Easiest, Easier, Normal,
Harder or Hardest, as on Lichess. It never changes the Player Rating. Shown as "Difficulty" on the
Puzzle board's Menu.
_Avoid_: level, Puzzle Rating

**Puzzle Hint**:
A mark on the piece that should move next in a Puzzle.
_Avoid_: tip, clue, hint (alone)

**Missed**:
The most recent Puzzles the user Failed or Hinted, kept so they can be replayed unrated. A Puzzle
leaves Missed once it is replayed cleanly.
_Avoid_: mistakes, review list

## Games

**Game**:
A contest between two sides from a start Position, made of its Game Events in order. Everything
else about a Game, including the current Position and its Result, follows from replaying them.
_Avoid_: match, session

**Game Event**:
One thing that happens in a Game: a Move, a resignation, a draw offer, acceptance or refusal, or (in
a v1 Game) a Timeout Claim.
_Avoid_: action, message

**Result**:
How a Game ended and why: a win for one side, or a draw, by checkmate, resignation, stalemate,
agreement, repetition, the 50-move rule, insufficient material or time. In a Correspondence Game each
phone derives it from the Game Events and, when a v2 Game is Lost on time, from the Relay's report
that the Deadline passed; the Relay never derives one. For a v2 Game Lost on time, the first phone
to read the close reports its Result to the Relay, and the other phone checks it against its own.
_Avoid_: outcome, score

**Level**:
How strongly the computer plays, from 1 to 8. Level 8 is the computer's full strength.
_Avoid_: difficulty (that is the Puzzle Difficulty), Elo, strength

**Book**:
The opening Moves the computer may play without thinking, in the first plies of a Game at Level 2
and above, taken from strong players' Games on Lichess. Once a Game leaves the Book, the computer
thinks for every Move after.
_Avoid_: opening book (alone), repertoire, library

**Think Time**:
How long the computer may think about one Move at Level 8: 3 seconds (the default), 10 or 30. Below
Level 8 the computer's Moves are quick and Think Time changes nothing.
_Avoid_: clock, time control, thinking time

**Move Now**:
Telling the computer to stop thinking and play at once. It plays the best Move it has found so far.
_Avoid_: force move, hurry

**Takeback**:
Undoing the last Move of a Game on this phone, recorded with the Game. Against the computer, it takes
back the user's last Move and the computer's reply, at every Level. In an In-person Game, it takes
back the last Move, whichever Side played it. A Correspondence Game has none.
_Avoid_: undo

**Captured Pieces**:
The pieces a Side has taken from the other in a Game, up to the Position shown. A piece taken is the
one its capture removed from the board: a pawn that was promoted and then taken counts as the piece
it became.
_Avoid_: taken pieces, graveyard, losses

**Material Lead**:
How far one Side is ahead in material in a Position, counting a pawn as 1, a knight or bishop as 3, a
rook as 5 and a queen as 9. Nothing when the material is even.
_Avoid_: advantage, points

**Game Hint**:
The computer's best Move in the current Position of a Game against the computer, shown briefly.
Recorded with the Game.
_Avoid_: tip, suggestion, hint (alone)

**In-person Game**:
A Game two people play on one phone. White moves first. There is no clock, no Level, no Game Hint
and no Seat. Either Side may take back the last Move. A resignation is the Side to move's, and a draw
is agreed at once. It never connects, is never rated and never goes to the Public Log. Finished, it is
kept in History. Home's row is "Play in person".
_Avoid_: IRL Game, in real life, couch mode, hot seat, pass and play, over the board, local game

## Playing online

**Play online**:
The one way to play another person on another phone: Find an opponent, or Share or enter a code. "Friend" and
"stranger" name how two players met, not a kind of Game or a policy. Every Game played online is
public (ADR 0005).
_Avoid_: Play a friend (the name before protocol v2), multiplayer

**Correspondence Game**:
A Game between two Light Phone users through the Relay, played at any pace under a Correspondence
Time Control, however the players met. It is Live while both players have it on screen, but that is
a state of the Game, not a different kind of Game.
_Avoid_: online game, match, live game, friend game

**Pin**:
A Correspondence Game's protocol version, "1.0", "2.0" or "3.0", which the Relay sets when the Game
is created and which never changes: it picks the Game's Game Events and rules ("3.0" has v2's). A
rematch keeps its Game's pin, but a v1 Game's rematch gets the Relay's default. The pin is not how a
request is sent: this phone sends every request as v3, whatever the pin (decision log PV65).
_Avoid_: Game version, protocol (for a Game)

**Live**:
The state of a Correspondence Game while both players have its board open: each phone holds a live
socket to the Relay, and the Relay has heard from both in the last 10 seconds. Game Events then
arrive at once, and the board says "Live" in place of the Time Left. Nothing else about the Game
changes: the same Time Control and Deadline (decision log G3, U1-U6). Not the reserved Live Time
Control.
_Avoid_: online, real-time

**Live ticket**:
A one-use pass the Relay gives a Seat for one live socket of one Game, asked for before every
socket opens and used at once (protocol v3, decision log PV65). The socket carries no Game id and
no seat secret, only the live ticket. Not a Ticket of Find an opponent.
_Avoid_: ticket (alone, for this), token, session

**Seat**:
One side's place in a Correspondence Game, held by one phone. Losing the phone, or removing the
Tool, loses the Seat.
_Avoid_: player, account

**Cap of five**:
At most five things in play on one phone at once (decision log E7, F9, PV77), each holding one slot: a
Correspondence Game not over, an open invite (an unused Invite Code or the user's rematch offer), a
Seat being taken, and a waiting Ticket. Play online's title counts the slots in use ("Play online ·
3 of 5"); the Relay's rate limits and the batched sync are sized for five. A slot is the cap's unit,
never a Seat.
_Avoid_: limit, quota

**Find an opponent**:
Asking the Relay to pair this phone with another phone waiting for a Game on the same Time Control,
or, through a Switch, on the Time Control an older Ticket waits at. The phone holds a Ticket until
the Matchmaker pairs it, it expires, or the user cancels it.
_Avoid_: matchmaking (in copy), quick game, lobby

**Ticket**:
One phone's request to be paired by Find an opponent, for one Time Control, keyed by the SHA-256 of
the secret of the Seat it will take. It waits, is matched into a Game, expires after 7 days, or is
cancelled.
_Avoid_: request, queue entry, seek

**Matchmaker**:
The part of the Relay that holds the waiting Tickets and pairs a new Ticket with the oldest waiting
one on the same Time Control.
_Avoid_: lobby, matcher, queue

**Switch** (Find an opponent):
A waiting Ticket moving to another Time Control, at which a Ticket opened before it waits, to pair
with that Ticket at once (protocol 2.1; chessfax/relay ADR 0008; decision log PV61). Only the later
Ticket is offered one: the Ticket that waited first gets exactly the Time Control it chose and is
never asked. The phone proposes one at a time, the first the Relay lists; saying no is "not now" and
keeps waiting at the Ticket's own days.
_Avoid_: cross-match (the feature request's word), Time Control change

**Invite Code**:
A short code that one player passes to another, outside the Tool, to let them take the other Seat
of a new Correspondence Game: Share or enter a code, in Play online. It works once and expires after
48 hours.
_Avoid_: game code, link, token

**Contact**:
Two players who have played once and can play again: a secret only their two phones hold, made from
the two Contact keys passed through a Game (protocol v3.2, decision log PV70). From the two public
keys the Relay holds, until both phones have read them, it can't compute the secret; it forgets them
then. A phone keeps each Contact, by a name that starts as the Opponent Label, until its player
forgets it; the other phone is never told. On screen, players "exchange fax numbers": a Contact is a
"fax number", the list of them "Fax numbers", and "Exchange fax numbers" asks for one after a finished Game.
Fax numbers are a beta feature (decision log PV79): while the beta switch is off, Contacts stay on the
phone, hidden, and the phone sends nothing for them.
_Avoid_: friend list, buddy, follower, phone number

**Contact key**:
A fresh P-256 public key one Seat sends in its Contact Offer, never used again. Its private half
stays on the phone, out of every backup, until the Contact is made or the offer lapses.
_Avoid_: public key, half

**Contact Offer**:
One Seat's `contactOffer` entry, carrying its Contact key: its player's YES to "Exchange fax numbers".
A Contact exists only when both Seats of a Game offered. A phone offers at most once per chain of
Games (a Game and its rematches): by itself in the first Game an Invite Code started (adding them is
the code's purpose, decision log PV79), on its player's YES after Find an opponent, and never in a Game
from a Contact Invite.
_Avoid_: friend request, half

**Origin**:
How a chain of Games began: an Invite Code, Find an opponent, or a Contact Invite (unknown for a Game
saved before Contacts). A rematch keeps its Game's. It decides whether a Game offers a Contact, and a
Game whose chain began with a Contact Invite is never rated.
_Avoid_: source, kind

**Contact Invite**:
An invite between the two phones of a Contact, opened at an id both phones derive from the Contact's
secret and a counter that moves only when a Game starts through it. To the Relay it looks like any
invite, with the same 48-hour expiry. The invited phone reads it on each sync and starts the Game only
on its player's yes.
_Avoid_: friend request, challenge

**Relay**:
The server that keeps each Correspondence Game's Game Events in order and passes them between the
two phones. Each phone checks every Game Event itself; since protocol 3.1 the Relay's Referee checks
them too. It decides when a Deadline has passed, never a Result (ADR 0006).
_Avoid_: server (alone), backend, lobby

**Referee**:
The Relay's check of every entry a phone appends against the rules, before it stores it (protocol
3.1): an illegal Move, a wrong Result or a wrong digest is refused and not stored, and the Game goes
on. The phone rolls the Pending Entry back at once, never resends it, and says "ChessFax refused that
move"; its own report of a time loss, refused, is dropped for good. For Chess a refusal means its
rules core and the Relay's disagree: a bug on one side.
_Avoid_: validator, judge, arbiter

**ChessFax**:
The service's name: the Relay as people see it, at https://chessfax.com, with the Public Log on its
page. The Relay is its server role; ChessFax is what players, the page and the docs call it.
_Avoid_: Chess Relay (as a name), Chessfax, Chess Fax

**Commons**:
The default community at https://chessfax.com: one Public Log with its day chain, and one
Matchmaker pool. Every Game and every request is in the Commons today (`community(url)` in the
Relay). A tenant, a group with its own log, day chain and pool at `<name>.chessfax.com`, is a
direction, not built, and no tenant may take a reserved name (chessfax/relay README.md "Built to stand
alone", PV42).
_Avoid_: public server, main server

**Time Control**:
How much time each side has in a Correspondence Game, fixed when the Game is created. Its kind is
Correspondence (1, 3 or 7 days per Move) or Live (a base time and an increment per Move; reserved,
not played). A phone refuses a Game whose kind it doesn't know.
_Avoid_: clock, timer, speed

**Days per Move**:
How long each side has for each of its Moves under a Correspondence Time Control: 1, 3 or 7 days,
chosen by the player who creates the Game (3 by default). The Deadline follows from it. In protocol
v1 it is the Game's whole time control.
_Avoid_: clock, time per move

**Deadline**:
When the side to move's time for its Move runs out: its days per Move after the latest Move (or
after the Game started), plus any Outage Grace, in the Relay's time. In a v1 Game a Move made after
it still counts until the other side makes a Timeout Claim. In a v2 Game the side to move has Lost
on time the moment it passes.
_Avoid_: clock, flag

**Lost on time**:
How a v2 Correspondence Game ends when the side to move's Deadline passes: the Relay refuses any
further Move (`time_up`) and closes the Game. No one claims it. The other side wins on time, unless
it has only its king left: then the Game is drawn, as with a Timeout Claim. The Relay decides only
that time ran out; a phone works out the Result and reports it (`timeResult`).
_Avoid_: flag, flagged, timeout (alone)

**Heartbeat**:
A beat the Relay records every 5 minutes from a scheduled trigger, in its `Heartbeat` Durable
Object. Two beats more than 15 minutes apart show a gap, when the Relay or its scheduler was down.
_Avoid_: ping (a ping is the live socket's message), tick

**Outage Grace**:
The time added to a Deadline for every Heartbeat gap during the turn or soon after it, so that an
outage of the Relay never makes a player lose on time.
_Avoid_: extension (alone, in prose; protocol/protocol.md's `extension` is its variable), grace period

**Timeout Claim**:
In a v1 Correspondence Game, the Game Event by which the side not to move, once the Deadline has
passed, wins the Game on time. It is one tap, never automatic. If the claimant has only its king
left, the Game is drawn instead. v2 Games have no Timeout Claim: they are Lost on time.
_Avoid_: flag, timeout (alone), claim (alone)

**Rematch**:
A new Correspondence Game offered through the log of one that is over, with the Sides swapped and the
same Time Control. Each Game gets one offer, which the other Seat accepts or declines. A declined
offer is that Game's answer: it offers no other.
_Avoid_: return game, revenge

**History**:
Home's page of the finished Games this phone keeps, newest first: against the computer, in person and
online (PV73). It is not the Public Log.
_Avoid_: Games page (its name before PV73)

**History file**:
Where a finished Game is kept once nothing more can happen to it (PV97): `history.json` for online
Games, `history-computer.json` for Games against the computer and `history-in-person.json` for
In-person Games. An online Game moves there once its Games and their Contact exchange need nothing
more; for the other two, every finished Game moves but the newest, which a Takeback can reopen.
History lists their rows without opening the Games.
_Avoid_: archive, log (the Public Log is another thing)

**Hide game**:
Taking a finished Correspondence Game off Play online before it would leave by itself. The Game stays
on the phone, so History keeps it; it holds no slot and is read for no rematch.
_Avoid_: forget (a Game), delete, remove (a Game from History)

**Remove game**:
Deleting a Stopped Game from the phone at once. One not removed is deleted by itself 48 h after it
stopped. A Game stopped as "Update Chess" is never removed: an update brings it back. A Stopped Game
was never in History, which lists finished Games only.
_Avoid_: hide, forget (a Stopped Game)

**Out of Sync**:
The state of a Correspondence Game whose phone found a Game Event its rules core refuses, or whose
Relay disagrees with its own record. Nothing more is sent or accepted for that Game.
_Avoid_: desync, corrupted, conflict

**Time Left**:
How long the side to move has until the Deadline, in the Relay's time as this phone estimates it,
shown in one unit: hours to the nearest while under 48 are left, days to the nearest above, the
last hour in minutes rounded up ("3d", "47h", "5h", "40m"; decision log W12).
_Avoid_: clock, remaining time

**Opponent Label**:
This phone's own name for the other player of a Correspondence Game: the first four characters of the
Invite Code until the user renames it. It is never sent.
_Avoid_: opponent name, nickname, player

**Pending Entry**:
The user's Game Event in a Correspondence Game, saved on the phone and not yet stored by the Relay.
A Game has at most one; it is sent again until the Relay stores it, or rolled back when the Game has
moved on so that it no longer makes sense.
_Avoid_: queued move, outbox

**Stopped Game**:
A Correspondence Game stopped before its end, which nothing more is sent or accepted for: Out of Sync,
waiting for the user to update Chess, deleted by the Relay, cancelled by the Opponent, or its Seat lost.
Only one stopped as "Update Chess" holds a slot, since an update lets it go on; any other stays until
Remove game, or 48 h after it stopped, and holds no slot (PV101). A finished Game that the Relay
deletes later stays a finished Game, under Hide game.
_Avoid_: frozen, broken, forget (a Stopped Game)

**Cancelled Game**:
A Correspondence Game that either player called off before White's first Move (decision log PV81,
protocol v3.5). It has no Result: nobody wins, loses or draws, it is never rated or in the Public
Log, and it is not in History. It holds no slot on either phone. The canceller's phone drops it, and
the Opponent's phone keeps it as a Stopped Game, saying it was cancelled, until Remove game or 48 h
after (PV101). In a rated
Game only Black may cancel, once White has gone min(24 h, half the first-move time) without moving.
_Avoid_: aborted game, deleted game (a deleted Game is one the Relay no longer has, C6)

**Notification**:
Chess's one line on the LightOS side, posted by the background sync while Chess is closed: the
opponent's Move, an offer, a code joined, Match found, a Game the user didn't end, or a Deadline
Reminder. One Game shows its own news; several show "Your move" and how many. It goes once the Play
online list or a Game's board is on screen.
_Avoid_: alert (light-sdk's alerts wake the screen; Chess never schedules one), push, ping

**Unseen News**:
News about a Game the user hasn't seen on its board: what a Notification tells of (a Move, an offer, a
code joined, Match found, a Game the user didn't end, a Deadline Reminder), in every Notification
Group, switched on or not. It shows as an asterisk after the Game's row on Play online ("4576* · Your
move · 3d") and on Home's "Play online*" while any row has some; only that Game's board clears it.
Find an opponent's waiting Ticket has some too while the Switch its page would propose (the first
the Relay lists) hasn't been shown there: "Find an opponent* · Waiting" (decision log PV61). Chess keeps it itself, so
it shows without LightOS's permission to notify.
_Avoid_: unread, badge

**Unseen Move**:
The opponent's last Move that this phone's board hasn't yet drawn moving (decision log PV103). When the
board shows it, the Position before it holds for a moment, then the Move slides in; a Move that arrives
while the board is watched slides in at once. Once per Move. On Play online, and on Play the computer for
a reply made while its Menu covered the board.
_Avoid_: missed Move (a Missed Puzzle is another thing)

**Notification Group**:
What one switch on Chess's Notifications page turns on or off: Moves (the opponent's Move, a code
joined, Match found), Offers (a draw, a rematch, or a Switch Find an opponent hasn't shown), Game over, and Reminders (Deadline Reminders).
LightOS has no per-Tool notification settings, so Chess has its own. They are first set on a
one-time Notifications page right after Play online's notice, whose Continue asks LightOS for
permission when one is on.
_Avoid_: channel, category

**Deadline Reminder**:
A Notification on the user's Move before the Deadline passes: when a quarter of the time is left and
4 hours before it, once each per Move.
_Avoid_: timeout warning, nag

## The Public Log

**Public Log**:
The permanent public record of every finished v2 Correspondence Game with at least one Move,
published one Log Day at a time and chained by day (ADR 0005).
_Avoid_: ledger (LEDGER.md is the repo's ledger), history (History is the phone's page of finished Games), archive

**Log Day**:
The UTC date a Game in the Public Log ended, or a later day if that date was already sealed when its
Log Entry arrived (decision log PV17). A day's Log Entries are published once the day is sealed,
the next day.
_Avoid_: batch, date (alone)

**Log Entry**:
One Game in the Public Log: a hash of its Game id, its Time Control, its Moves, a day number for each
Move counted from the first Move's day, how it ended and its Result. Never a time of day, a Seat or
how the players met.
_Avoid_: record (a day has a record), row

**Entry Hash**:
The SHA-256 of a Log Entry's canonical JSON. A Log Day orders its Entry Hashes ascending.
_Avoid_: entry id, digest (a digest is a Position's)

**Fingerprint**:
The SHA-256 of a Log Day's record: its date, the Fingerprint of the day before, its number of Log
Entries and its Merkle root (ADR 0007). Each Fingerprint covers the day before, so changing any day
changes every later one.
_Avoid_: digest, checksum, root (the Merkle root is one part of what it covers)

**Merkle root**:
The hash of a Log Day's Entry Hashes, ascending, combined in pairs up to one hash by RFC 6962's rule
(ADR 0007). Part of the day's record, so the Fingerprint covers every Entry Hash through it.
_Avoid_: tree hash, day hash, Fingerprint (the Fingerprint covers the root, not the reverse)

**Inclusion proof**:
The hashes that, with one Entry Hash, its position and its Log Day's count, rebuild the day's Merkle
root: about log2 of the count, so one Log Entry is shown to be in a sealed day without the rest of
the day (ADR 0007, RFC 6962's audit path).
_Avoid_: receipt, certificate, audit path (RFC 6962's name; use it only beside the RFC)

**Witness**:
The daily check, run on GitHub, that verifies the Public Log's chain and writes each new Log Day's
Fingerprint to a branch of the public repo, outside the Relay's control.
_Avoid_: audit, backup, mirror

**Log code**:
Three words that find a finished Game's Log Entry in the Public Log ("ebay paper spout"), from the
first 40 bits of the entry's hash of the Game id, in the EFF short word list 1 (decision log PV39).
A label shown on the finished Game, not a secret and not a backup; several Games can share one.
_Avoid_: key, password, passphrase, secret, game code (an Invite Code is the code that joins a Game)

**Redaction**:
The operator's removal of a Log Entry's Moves, keeping its Entry Hash so the chain still verifies,
for a Game published by mistake or under a legal order. Players have no removal.
_Avoid_: deletion, takedown, unpublish
