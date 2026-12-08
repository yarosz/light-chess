# Anonymous ratings: an exploration

Status: exploration, written 2026-12-06. Not a decision, not scheduled, no ruling id. Nothing here
is built, and no code, protocol text or privacy wording changes with this file. It records a design
question, what the literature says about it, and what would have to be measured before anyone
decides.

Claims about papers, drafts and libraries were checked against the sources in section 18 on
2026-12-06, and section 18 says which copy of each was read and what could not be confirmed.
"[estimate]" marks arithmetic or a guess that nobody has measured.

Working words. This file needs words the glossary does not have, and none of them enters
CONTEXT.md unless something here is built. "Online rating", or "rating" where no other is meant, is
a strength number from online Games, as opposed to the Player Rating, which is from Puzzles.
"Range" is a slice of that rating, such as 1600 to 1699 (not a Band, which is a slice of the
Pack). "Elo" and "Glicko" name formulas. "Referee" is a part
that checks entries against a game's rules (section 5.8). "Stake" is an amount subtracted from the online rating
when a Ticket is opened and added back later (section 5.4).

## 1. The question

The owner asked three things (2026-12-04):

1. Could Find an opponent pair players by strength, using the Player Rating (the Puzzle one) until
   an online rating is good enough?
2. With no accounts, each phone would work out its own rating and report it. Is it acceptable that
   anyone can claim any number?
3. Could a phone hold a secret made when Chess is first set up, which the player takes to another
   LP3 to continue with the same rating, and would the Relay then have to invalidate the old phone?

The earlier answer named anonymous credentials as the family of schemes that solves this, and the
owner asked what it would look like if Chess were the demonstration for a thesis. The thesis
question would be:

> Can a chess server pair players by strength, and keep ratings from being claimed or rolled back,
> without being able to link one player's Games to each other?

## 2. Short answers

- A self-reported rating range (section 4, option 0) is acceptable while a rating is used only to
  choose an opponent and is shown to no one. It costs nothing to build compared with the rest, and
  it is the baseline any thesis would compare against.
- Keyed-verification anonymous credentials fit the Relay's position (it would both issue and check
  them), and the sketch's main idea holds. Several things in the sketch were wrong or missing, and
  section 13 lists them. The two largest: a one-time serial number is not part of the scheme Signal
  uses (it comes from related work, Lox and Anonymous Credit Tokens); and spending the credential
  when a Ticket is opened would leave a player with no credential for the whole Game, while a phone
  can hold five Games.
- The fix for that is a known pattern: at every use, the old credential is spent and a new one is
  issued in the same request. Opening a Ticket subtracts a stake from the rating at once, and the
  end of the Game adds back the stake plus the Game's rating change, to the same player's
  credential and no other. An abandoned Game needs no special case.
- The Relay, not the phone, works out each rating change, from things it can see. The amount is
  added to a rating the Relay cannot see, and the phone proves only that the new hidden rating is
  the old one plus that amount.
- A rating held this way stops two things: claiming a number, and dropping a loss. It does not stop
  starting over with a new credential, and it does not stop one person playing two credentials
  against each other. Nothing in this design stops those.
- The Relay accepts a Result from the phone that ends the Game (ADR 0002). Once a rating depends on
  Results, something that knows chess has to check them. A referee that the Relay calls and does
  not contain would do it, would let clients of any make play each other fairly, and would leave
  room for another game (section 5.8). That is the one place the design would
  change an existing ADR.
- The phone-side arithmetic is less of a risk than the sketch said: Light's dependency allowlist
  includes Bouncy Castle, which has the group arithmetic for the P-256 curve. No plain-Kotlin curve
  code is needed if the scheme uses P-256 and not ristretto255.
- The Merkle log helps in two small ways (publishing the issuer's parameters where the Witness can
  see them, and tying a rated Result to a Log Entry that anyone can replay). It does not change the
  core of the design.
- With the pool as small as it is, a rating range plus the time of a request can identify a player.
  The scheme protects against a Relay that keeps records only when enough players share each range.

## 3. What is true today

Facts the design has to fit, with where each is stated.

- No accounts. A Seat is a random secret for one Game, and the Relay keeps only its SHA-256
  (docs/protocol.md). A Ticket is keyed by the hash of the secret of the Seat it will take.
- The Relay stores nothing that links two Games of one phone, apart from a rematch link and, for a
  time, the two halves of a Contact (section 12). It could observe a link if it kept
  records: `POST /v2/sync` carries up to 5 Games with their seat secrets in one request, and every
  request has an address. So "the Relay can't link a player's Games" is true of what it stores, not
  of what a Relay that recorded its requests could work out. A credential scheme must not add a
  stored link, and a thesis has to say which of the two Relays it defends against.
- The Relay knows no chess (ADR 0002, amended by ADR 0006). For a Game that ends on a Move, the
  phone that moved states the Result, and the Relay checks only that it is a win for the mover or a
  draw. The other phone compares it with its own and stops the Game as Out of Sync on a mismatch,
  but the Relay has already closed the Game. For a Game Lost on time, the first phone to read the
  close states the Result (a win, or the lone-king draw). Nothing depends on these statements
  today except the Public Log, where any reader can replay the Moves.
- "No ratings are sent" is a consequence listed in ADR 0002. The only rating is the Player Rating,
  Glicko-2 over Puzzles, kept on the phone.
- The Matchmaker pairs the oldest waiting Ticket on the same Time Control. The pool is small enough
  that three Time Controls already split it too far (PR 74 adds an Offer of another Time Control).
- A second retail LP3 failed Android key attestation, so nothing can be tied to LP3 hardware
  (LEDGER.md, "Strangers").
- PR 76 (open) backs up the saves, Seats included, to the user's own cloud storage. LightOS has no
  restore yet.
- Light's allowlist (light-sdk v0.4.2,
  `plugin/src/main/resources/com/thelightphone/plugin/allowed-dependencies.txt`) includes
  `org.bouncycastle:bcprov-jdk18on`. Native code is not allowed.
- The Relay runs on Workers Free, which allows 10 ms of CPU per request (LEDGER.md).

## 4. Three options

Option 0: a self-reported range. The phone works out its own rating: the Player Rating at first,
then a rating from its own online Games (it knows its Results, and it would need each opponent's
range, sent with the pairing). A Ticket carries a range, such as 1600 to 1699, and the Matchmaker
prefers a waiting Ticket in a near range. Anyone can claim any range.

- Who is harmed by a false claim: the opponents, who get a mismatched Game. The claimant gains a
  Game that is too easy or too hard and nothing else, because no rating is shown or published.
- What it reveals to the Relay: a range per Ticket, the same as option 1 reveals.
- It needs no cryptography, no new dependency and no CPU.

Option 1: a credential issued and checked by the Relay (sections 5 to 9). The range on a Ticket
comes with a proof that the Relay issued a rating in that range and that this state of the rating
has not been used before.

Option 2: a rating anyone can check, not only the Relay. This needs publicly verifiable credentials
or general zero-knowledge proofs, which need either pairing-friendly curves or a proof system far
heavier than this one. Out of scope here.

Option 1 over option 0 buys exactly this: a player cannot claim a range they did not reach, and
cannot keep a rating while dropping a loss. Whether that is worth its cost depends on what a rating
is used for. For pairing alone, in a small pool, option 0 is enough. Option 1 matters if a rating is
ever shown to the opponent, used by a tenant's ladder (PV42), or used to decide who may enter
something.

## 5. The scheme

### 5.1 Keyed-verification anonymous credentials

Source: Chase, Meiklejohn and Zaverucha, "Algebraic MACs and keyed-verification anonymous
credentials", CCS 2014 (CMZ14, https://eprint.iacr.org/2013/516).

- An issuer holds a secret key and gives a user a credential: a message authentication code (MAC)
  over a list of attributes (numbers). The same key is needed to check a credential, so the issuer
  and the verifier are one party or share the key. That is the Relay's position.
- To show a credential, the user re-randomises it and proves in zero knowledge that it is a valid
  MAC over attributes with some stated property. Two shows of one credential cannot be linked to
  each other or to the issuance.
- Issuance can be blind (section 4.2 of the paper): the user sends ElGamal encryptions of the
  hidden attributes, and the issuer computes the MAC over the ciphertexts without seeing the
  values, with a proof that it used its published parameters.
- It needs a group of prime order in which the decisional Diffie-Hellman problem is hard, and no
  pairings. The paper names the NIST elliptic curves as examples. It gives two MACs: MAC_GGM,
  proved secure in the generic group model, and MAC_DDH, proved under decisional Diffie-Hellman.
  The proofs of knowledge are made non-interactive by hashing, in the random oracle model.
- The paper defines key-parameter consistency: the issuer cannot use different secret keys with
  different users to tell them apart, provided every user checks against the same published
  parameters.
- Unforgeability is defined against users only. Whoever holds the key can make a credential with
  any attributes, so the scheme protects the user's privacy against the issuer and does not protect
  the rating's integrity against the issuer. The paper does not say this in a sentence; it follows
  from the verifier needing the issuer's secret key.

Chase, Perrin and Zaverucha, "The Signal Private Group System and anonymous credentials supporting
efficient verifiable encryption", CCS 2020 (CPZ20, https://eprint.iacr.org/2019/1416), is the
deployed example: Signal's group servers issue and check such credentials. Its MAC builds on
MAC_GGM and lets an attribute be a group element, which is what Signal needs to prove things about
encrypted group members; a rating does not need that. The implementation is Rust (`zkgroup` and
`poksho` in signalapp/libsignal) over ristretto255, and Signal's Android app reaches it as native
code, which Light does not allow.

M. Orrù, "Revisiting keyed-verification anonymous credentials" (https://eprint.iacr.org/2024/1552,
CCS 2025), updates the CMZ14 proof to the algebraic group model, makes the scheme statistically
anonymous and makes issuance cheaper. A new design would start from that version.

### 5.2 What the Signal scheme does not have

In CMZ14 and in Signal's system a credential is shown many times, and unlinkable shows are the
point. Neither has a serial number that is spent. A rating needs the opposite property for its
state: each state must be usable once, or a player would keep showing the state from before a loss.

The one-time state comes from related work, in which a credential is replaced at each use:

- Tulloch and Goldberg, "Lox: protecting the social graph in bridge distribution", PoPETs 2023:
  CMZ14 credentials (MAC_GGM, over ristretto255, in Rust) that are "presented for re-issue at every
  interaction". Each use reveals the credential's id, the authority adds it to a database of spent
  ids, and the same request blindly issues a new credential. The new id is made jointly, so the
  authority does not learn it and the user cannot choose it. Tor's developers maintain it. In Lox
  the number that goes up (the trust level) is revealed, not hidden; hidden attributes are carried
  over with a proof that they are unchanged, and inequalities on hidden dates are proved by
  committing to binary digits.
- Anonymous Credit Tokens (ACT), an IETF draft by Schlesinger and Katz
  (draft-schlesinger-cfrg-act-01, February 2026, since expired): a hidden credit balance `c` in a
  keyed-verification credential over ristretto255. To spend `s` the client reveals a nullifier and
  proves by binary digits that `c − s` is not negative; the issuer records the nullifier and issues
  a new token, and a refund step makes the new balance `c − s + t`. This is the closest published
  scheme to what a rating needs: a hidden number, a one-time state, a subtraction and a later
  refund.
- Hartung, Hoffmann, Nagel and Rupp, "BBA+", CCS 2017: a hidden point balance where the issuer adds
  a positive or negative amount to the user's commitment and the user cannot leave out a negative
  one. Its abstract names reputation systems as a use. It needs pairings. Blömer, Bobolz, Diemert
  and Eidens, "Updatable anonymous credentials and applications to incentive systems", CCS 2019,
  defines the general notion: the issuer knows which update is applied and does not learn the
  attributes.
- Anonymous Rate-Limited Credentials (ARC), IETF drafts by Yun, Wood and Faz-Hernandez
  (draft-ietf-privacypass-arc-crypto-01, March 2026, since expired): MAC_GGM over P-256, with a tag
  per use that the server stores to detect reuse, and a range proof by binary digits. It shows the
  scheme specified, with test vectors, on the curve the phone can use (section 10).

So the building blocks are published, Lox is deployed, and ACT has the same shape as section 5.4.
Both IETF drafts have expired, so neither is a standard to build on. A rating that moves both ways,
with a range proof and a Game's Result behind each change, is a new combination and has no security
proof of its own.

One paper addresses private chess ratings directly: Budzys, Liu and Michalas, "Hidden Elo: private
matchmaking through encrypted rating systems", CODASPY 2026 (https://arxiv.org/abs/2603.26407). It
keeps ratings encrypted under fully homomorphic encryption, with registered players and a trusted
party that holds the decryption key. It hides ratings from the server and does not make a player's
Games unlinkable, which is the property asked for here. No published work was found that pairs Elo
or Glicko with unlinkable credentials.

### 5.3 The credential

Attributes, all hidden from the Relay unless a line says otherwise:

- `id`: a random number, revealed when the credential is used. The Relay keeps every revealed id.
  The id of a new credential is the sum of a part the phone chooses (hidden) and a part the Relay
  chooses, so neither side can fix it.
- `k`: a random number the phone chooses at the first issuance, never revealed and never changed.
  It ties a Ticket to the later requests about the same Game (section 5.4).
- `r`: the rating, a whole number.
- `n`: the number of rated Games finished. Used to say whether the rating is still provisional.

One operation does everything, here called use-and-reissue. In one request the phone:

1. reveals the current `id`;
2. proves the credential is a valid MAC with that `id`;
3. if asked, proves a fact about `r` (its range) or `n`;
4. sends encryptions of the same `k`, `r` and `n` and of its part of a new `id`, with a proof that
   they agree with the credential shown.

The Relay checks the proofs, checks that `id` has not been used, records it, and returns a MAC
over the encrypted values. The phone decrypts and holds the new credential. The Relay does not
learn `r`, and it cannot recognise the new credential when it is used.

A change to `r` is an amount `d` that the Relay names and both sides know. There are two ways to
apply it, and the second is the published one:

- The Relay adds `d` to the encrypted `r` itself before computing the MAC. ElGamal encryption
  allows this, CMZ14's issuance already computes on the ciphertexts, and BBA+ and Lox's joint id
  do the same kind of addition. CMZ14 itself does not describe an issuer-side change or prove it
  secure.
- The phone encrypts the new value and proves the relation "new `r` = old `r` + `d`" in step 4.
  This is a proof of a linear relation between hidden values with a public constant, the kind these
  proofs do cheaply. ACT's spend and refund work this way.

This answers the handoff's second check. The sketch said the phone proves that the update was
computed correctly, which reads as the phone evaluating the rating formula inside a proof. Neither
way needs that. The Relay evaluates the formula in the clear, from the ranges and the Result it can
see, and names the amount. The phone proves at most one addition.

### 5.4 When the credential is used: no gap during a Game

The sketch spent the credential when the Ticket was opened and issued a new one at the end of the
Game. That leaves the player with no credential for the length of the Game, which under a
Correspondence Time Control is days or weeks, and a phone may hold five Games. An abandoned Ticket,
or one that expires after 7 days, would end with no credential at all.

Use-and-reissue removes the gap: every use returns a credential in the same request. What remains
is the question the sketch meant to answer: how to stop a player from keeping the rating from before
a loss. The pattern is to subtract first and add back later, as ACT's spend and refund do.

- Opening a Ticket: use-and-reissue with a range proof. The Relay subtracts a stake `K` from `r`.
  `K` is the most one Game can cost this player (the larger value while the rating is provisional,
  section 5.6). The opponent is not known yet, so the amount cannot depend on them. The phone also
  sends a tag: `k` times a group element derived from the Ticket's seat-secret hash, with a proof
  that `k` is the one in the credential. The Relay stores the tag, the range and `K` with the
  Ticket, and later with the Seat.
- A Ticket that is cancelled or expires unpaired: use-and-reissue with a proof of the same tag. The
  Relay adds `K` back. Today a cancelled Ticket is deleted and an expired one forgotten, so the
  Relay would have to keep the tag and the amount owed for a stated time after either.
- The end of the Game: use-and-reissue, authenticated with the Seat and with a proof of the same
  tag. The Relay adds `K × (1 + S − E)` and adds 1 to `n`. `S` is the score (1, ½ or 0) and `E` the
  expected score from the two ranges shown at pairing. The net change over the Game is
  `K × (S − E)`, the Elo update. The amount added back is never negative, so even the loser's phone
  has a reason to ask for it.
- A Game the player abandons ends Lost on time (ADR 0006) with no request from them. Their rating
  already holds the stake as lost. If they never ask, they are also short the `K × (1 − E)` a loser
  gets back, and `n` does not go up, so the rating stays provisional.
- A Game that ends before its first Move has no Log Entry and is unrated: the stake is added back
  as for a cancelled Ticket.

The tag is what stops a player from opening every Ticket with a new credential and asking for the
amounts on a main one: without it, the main credential would gain on every Game and never hold a
stake. Only a credential with the same `k` can make the tag again, and `k` is carried from each
credential to the next. Tags for different Seats use different group elements, so two tags of one
player cannot be linked. One hidden `k` covers any number of open Games.

Each Game Durable Object remembers that a Seat has been paid, so a Seat is paid once. A Game is
deleted 30 days after its latest entry or its close by time (protocol v2 "Retention (v2)"), and
with section 5.7 the request can be made only once the Game's Log Day is sealed, so the phone has
somewhat under 30 days. No background job runs for a finished Game today (the sync job runs only
while a Game waits on the opponent, ADR 0004), so the request needs its own job or waits for the
next time Chess is opened.

This answers the handoff's first check. With use-and-reissue there is no window without a
credential, an abandoned pairing returns its stake, and an abandoned Game is a recorded loss.

Open in this part:

- While Games are open the hidden rating is low by `K` for each. With five open Games and `K = 20`
  that is 100 points, about one range. A second hidden attribute holding the total staked would let
  the range be proved on the rating before the stakes, but then a loss that is never asked about
  never shows, up to five times in a credential's life. Which of the two errors matters more is a
  thing to measure (section 15).
- Two stores change in one request: the list of used ids, which is one list for the whole
  Commons, and the Game's record that the Seat was paid. A failure between the two writes must
  neither lose the amount nor allow it twice, so the order of the writes and the retry rule are
  part of the design. A retry is the same request under the same `id` and gets the stored answer; a
  different request under a used `id` is refused.
- The request at the end tells the Relay that the Seat of this Game holds a credential, which it
  knew from the Ticket, and nothing about `r`. It does give the Relay a time: such a request
  followed at once by a new Ticket from the same address suggests one player. The phone can delay
  its requests and space them out. A stronger separation, in which the Relay hands each Seat a
  blind token for the Result that is redeemed later with no link to the Game, is possible with the
  same arithmetic.
- The tag, the range and the stake are stored with the Seat until the Game is deleted. That is new
  stored data about a Seat, though it links no two Games.

### 5.5 The range proof

Opening a Ticket proves that `r` lies in a range without revealing it. The standard way with this
kind of proof is to commit to each binary digit of `r` minus the range's lower edge and prove each
digit is 0 or 1. A range whose width is a power of two (64 or 128 points) needs one such run of
digits, 6 or 7 of them; a 100-point range needs two runs. Lox, ARC and ACT all prove ranges this
way. [estimate] A Ticket's request is then on the order of 100 scalar multiplications to make and
about as many to check. For scale, Lox reports its Level Up request, which includes a 9-digit
range proof, at 3.4 kB and about 15 ms each for the client and the authority, in Rust on one core
of a 2011 server processor.

The exact rating must stay hidden even though the range is shown, because the Relay knows every
amount it adds. If it also saw exact ratings it could follow one player from Game to Game by
arithmetic.

### 5.6 The rating formula

The Relay can add only numbers it knows, so every input to an update must be something it sees: the
two ranges shown at pairing, whether each side is provisional, and the Result.

- Elo fits directly. The update `K × (S − E)` is a sum of a part known at pairing and a part known
  at the end. Taking each rating as the middle of its range, `E` is off by at most 0.144 for
  100-point ranges (the slope of the expected-score curve is at most ln 10 / 1600 per point, and two
  midpoints are together at most 100 points off), which is at most about 3 points a Game at
  `K = 20`. [estimate] For one player the error keeps its sign from Game to Game, because it
  depends on where their rating sits inside its range: a rating near the top of a range gains a
  little too much each Game until it crosses into the next. The size of that drift is a thing to
  measure (section 15).
- A provisional flag stands in for Glicko's deviation: a larger `K` while `n` is under some number,
  proved as one more fact at the Ticket. A table indexed by both ranges, both flags and the Result
  could hold values computed with Glicko itself.
- Exact Glicko or Glicko-2 on hidden values needs proofs of multiplications and of an exponential,
  which this kind of proof does poorly. That is the first thing a thesis would have to settle:
  Elo on ranges, a table, or a heavier proof.

Starting value: a new credential starts at a fixed rating and provisional. The Player Rating could
move the starting value inside a limited range (say 1200 to 1800). It is self-reported, and the
Relay cannot check it, because Puzzles never leave the phone. That is acceptable for a starting
point that the first Games correct quickly, and it is the owner's first question answered for level
1: yes, start from the Player Rating, as a hint.

### 5.7 Which Results count

A rated Result has to be one that a modified client cannot invent. Today it can: a phone can send a
last Move with `end: true` and `result` set to its own win in a Position that is not checkmate, and
the Relay closes the Game on it. The other phone stops as Out of Sync, and the Public Log shows the
false Result to anyone who replays the Moves, but no one acts on it. A phone that reads a close by
time first can likewise state a lone-king draw that is not one.

Options:

- A. Both Seats confirm the Result before either is paid. A loser's modified client then never
  confirms, and a dispute needs a judge that knows chess anyway.
- B. Something that knows chess replays a rated Game before its Result counts. The page already has
  chess rules in JavaScript to replay Log Entries (`relay/public/chess.js`). The check can be a
  separate role from the Relay, here called the rating checker, which reads only sealed Log Entries
  (section 7). The Relay itself would still know no chess, but the service as a whole would, and
  ADR 0002 would need an amendment that says so.
- C. Rate only endings the Relay can see without chess: resignation, a draw by agreement, and time
  without the lone-king case. A Game that ends in checkmate would be unrated, which is not a
  rating system.
- D. A referee the Relay calls for the Game's rules, on every entry or on a dispute (section
  5.8). It refuses a false Result before the Game closes, so nothing false reaches the Public Log.
  B checks afterwards and protects ratings only.

A lets a loser block every loss and C leaves most Games unrated, so B and D remain. D is the
fuller answer and the larger change. B is the smaller one, and the rest of this paragraph is
about B. It delays
the request at the end of a Game until the Game's Log Day is sealed: the next day, or up to 3 days
later for a Game Lost on time (PV37). Still to define under B: what happens to both stakes when the
checker finds the stated Result false, and when a Game Lost on time enters the log with no phone's
Result (PV37's plain projection).

Games started by an Invite Code or a Contact Invite would stay unrated. Two players who arrange a
Game can arrange its Result.

### 5.8 A referee that the Relay calls and does not contain

Added 2026-12-06, from the owner's questions on this exploration: with a web client, a Playdate
client and the LP3, how do all of them play each other fairly while the Relay stays agnostic, and
could the Relay carry another game, such as Go?

Fairness cannot come from knowing which client is on the other side. A credential shows that the
Relay issued something to its holder, not what code the holder runs. A browser client is under its
user's control, any secret in an open-source client can be copied out of it, and hardware proof
failed on a second LP3 (section 3). So clients cannot be separated by a signature. Fairness has to
come from checking what a client sends, whoever wrote it.

Chess has no hidden information, so a client can misbehave in three ways:

- It sends an illegal Move or states a Result the Position does not have. A check against the
  rules catches this.
- It stops playing. Losing on time handles this (ADR 0006).
- Its user takes a computer's advice. Nothing here detects that, in any client, the LP3 included.

Today each phone checks the other's entries with its own rules core, and the Relay acts on what
it cannot check. Two cases follow from docs/protocol.md; neither has been tried against the Relay:

- The false Result of section 5.7.
- An illegal Move. The Relay stores it. The other phone stops the Game as Out of Sync and sends
  nothing more, so its own Deadline passes and it is the Seat that is Lost on time. With ratings,
  that is a way to win.

The shape that keeps the Relay agnostic:

- A Game names its rules (`"chess"`, later perhaps `"go"`), as it names a Time Control, and a
  client refuses a Game whose rules it does not know.
- A rules module answers one question: given the entries so far and a new one, is the new one
  allowed, and has the Game ended, with what Result? It is a pure function with no storage and no
  network.
- The Relay keeps its present work: order, time, Seats and the Public Log. ADR 0002 would be
  amended from "the Relay knows no chess" to "the Relay has no rules of its own; it refuses what
  the Game's rules module refuses". The phones still derive every Result themselves.
- Any game in which both players see everything fits, Go included (its count at the end needs
  both players to agree which stones are dead, which is an agreement like a draw by agreement). A
  game with hidden information does not fit: the referee would have to see what is hidden.

When the module runs. Three choices:

1. On every entry, as it arrives. An illegal entry is refused and never stored. The Relay would
   keep each Game's current Position beside its entries, so one check is one Move from a known
   Position. [estimate] That is well under a millisecond; the CPU limit is not the obstacle. The
   cost is the one ADR 0002 names: a second implementation of the rules sits where every Move
   passes, and a fault in it refuses a legal Move and stalls a Game between two honest phones.
2. Only when a phone disputes. Every Move is already checked on a device: the opponent's, whose
   interest is opposed to the mover's. A phone that finds a bad entry sends a dispute in place of
   stopping silently, and only then does the referee look at that Game and rule: the entry stands,
   or it is struck out and the Seat that sent it loses the Game. The Relay does no rules work on
   an ordinary Move. This does not need either client to be honest. It needs the harmed side to
   object, and that side has every reason to. If both sides are dishonest together, no honest
   player is harmed, and what remains is an arranged Result (section 9).
3. Once, when a Game closes, by replaying it. This catches everything before the Game enters the
   Public Log, at one replay per Game, but an illegal Move in the middle is found only at the end.

Choice 2 can be made cheap with what the protocol already has. Every entry carries the digest of
the Position after it, and a phone that sends its next Move has accepted every entry before it. So
only the latest entry can be in dispute, and the Position before it is agreed. The disputing phone
sends that Position; the referee checks that it hashes to the digest both phones accepted, and
then checks one Move. A claim that depends on earlier Positions (repetition, the 50-move rule)
needs the whole Game replayed.

The dispute is the client's, not the user's. A client that plays by the rules sends it by itself
when its rules core refuses an entry, where today it stops the Game as Out of Sync, and the user
is told nothing unless the Game ends by it. Such a client never sends an illegal Move and never
disputes a legal one, so only a faulty or modified client is ever ruled against.

What a ruling does, in the mildest form that works:

- Upheld: the referee strikes the entry out. The Seat that sent it is to move again, and its
  Deadline is the one it had before, so the time it used is not given back. A client that cannot
  produce a legal Move is then Lost on time under ADR 0006, with no new kind of Result. A stricter
  rule, in which a struck entry loses the Game at once, is the alternative.
- Refused: the entry stands and nothing else changes. The disputing Seat's Deadline kept running
  while the referee looked, which takes milliseconds, so a false dispute gains no time. It needs
  no penalty beyond a limit on how many a Seat may send.

Either way the Relay would have to mark an entry as struck, which is a change to an append-only
list of Game Events that both phones hold, and the Public Log must show the Game without the
struck entry. That is the part to design with care.

One implementation of the rules. The page already has chess rules in JavaScript with legal Moves,
checkmate, stalemate and the draw rules (`relay/public/chess.js`), written to replay Log Entries.
Two ways to keep a referee and the phones in agreement:

- Hold both to the same perft counts and test vectors, shared through `protocol/`.
- Compile the Kotlin rules core for the Relay and the web client, since it is pure Kotlin with no
  Android imports. Then there is one implementation. Not tried: whether it compiles for those
  targets and fits a Worker's size and start-up limits.

A module could be published as one file whose hash the Witness records, so that anyone replays a
Log Entry with the same rules the referee used.

Conduct in the credential. This is where the credential comes back, for conduct and not for
client identity. Beside the rating it could carry two more hidden numbers: Games finished, and
disputes the referee decided against the holder. The same use-and-reissue that adds a Game's
rating change adds these. A Ticket could then prove "no more than one such dispute in my last 50
Games" without showing the numbers, and the Matchmaker could pair such Tickets with each other
first. A faulty or hostile client would come to be paired with others like it, whichever device
it runs on, and the Relay would still not know whose it is. The limits of section 9 apply:
starting over clears the record, so a new credential would have to count as unproven, not as
clean.

Not solved by any of this: a proof, made on the device, that a Move is legal, which the Relay
would verify without running rules. Such proofs exist for general programs. Making one takes far
more work than a phone without native code can do per Move, and verifying one costs the Relay
more than checking a chess Move directly. It offers nothing here.

## 6. How it would fit the protocol

Not a specification. The shape, so the cost can be judged:

- A minor or major protocol addition with its own ADR and threat model. A phone or client that does
  not speak it keeps playing unrated, as now.
- New requests: issue a first credential (rate-limited by address, like creating a Game); a `rating`
  object on `POST /v2/match` holding the use-and-reissue request and the range; a request for the
  amount on a finished Game; a refund on a cancelled or expired Ticket.
- Every request follows W9: the phone writes the request to its file before sending it, and a retry
  with the same `id` gets the same stored answer. The Relay therefore keeps, for each used `id`,
  the answer it gave. That table grows by one row per use and is never pruned while the issuer key
  lives.
- The Matchmaker needs a rule for ranges in a small pool: nearest range first, and how long to wait
  before pairing across ranges. PR 74's Offer would name a range as it names a Time Control. If the
  pool is so small that most pairings cross ranges, the range is revealed for nothing, which is an
  argument for option 0 or for no rating until the pool grows.
- Whether the opponent sees the range is a product question. The design does not need it.
- ADR 0002's "no ratings are sent" and docs/privacy.md would change: the Relay would see a rating
  range with each Ticket, and would store used ids. Neither goes in the Public Log.
- CPU: `@noble/curves` publishes about 1.1 ms for one P-256 signature check on an Apple M4, which
  is two scalar multiplications. By the estimate in 5.5, checking one Ticket's proof is then tens
  of milliseconds, well over the 10 ms a Workers Free request gets, before the library's one-time
  table building. [estimate] The feature would need Workers Paid (30 s by default) or a proof with
  far fewer operations. This has to be measured in workerd before anything else is designed around
  it. Measured on 2026-12-08 (section 17): a Worker on Free is refused once its slack is spent, and a
  Durable Object on Free was not held to 10 ms, so the Relay's part could run in a Durable Object.
- Issuer key: one key for the Commons. Rotating it ends every credential issued under the old key
  unless both are accepted for a time. A tenant (PV42) would have its own key, so a rating would not
  carry between communities.

## 7. The Merkle log

The handoff asked whether the Merkle log (ADR 0007) changes or helps the design. Four candidate
uses, with a verdict on each:

- Publishing the issuer's parameters where the Witness records them: useful. In CMZ14 the issuer
  proves at issuance that it used its published parameters. If the Relay could show different
  parameters to different phones, it could mark players by key. Writing the parameters into
  `protocol/` and the `log-witness` branch gives every client one value to compare against, outside
  the Relay's control. This uses the Witness, not the tree.
- Tying a rated Result to a Log Entry: useful, with section 5.7's option B. The rating checker
  takes a Log Entry with its Inclusion proof against a witnessed Fingerprint, replays the Moves, and
  only then lets the Seat be paid. The Result that changes a rating is then the published one, and
  anyone can replay the same entry. The Log Entry holds no Seat (ADR 0005), so which Seat played
  which Side still comes from the Relay's own copy of the Game, within its 30 days. The proof
  matters only if the checker is run apart from the Relay; inside one deployment the Relay can hand
  over the entry directly.
- Publishing used ids in a log: little value. In a keyed-verification scheme the Relay can forge
  credentials anyway, so a public list of used ids does not make ratings auditable. It would let a
  phone show that the Relay recorded its id on a given day, which helps only in a dispute over a
  refused credential. It would also publish a daily count of rated activity.
- Proving in zero knowledge that "I won some Game in this sealed day" without saying which: not
  practical. It needs a proof about SHA-256 Merkle paths, which is general-purpose proof territory
  and far beyond the phone budget here.

The log changes nothing in the core scheme. It supplies a place to publish the issuer's parameters,
and a checkable source of Results.

## 8. Another LP3, backups, and the old phone

The owner's third question. A credential is data: the attributes, the MAC, and the phone's secrets
for it, a few hundred bytes. It changes at every use, so a fixed set of words written down once
cannot hold it. Two ways to carry it:

- Copy the current state. Whichever copy is used first spends the `id`; the other copy then holds a
  used credential and is refused. This is the sketch's answer, and it is right for a copy made just
  before the move. It needs no step by the Relay to invalidate the old phone.
- Recover from a seed. The phone derives every secret it chooses (its part of each `id`, each
  encryption key) from one seed and a counter. The Relay already stores its answer under each used
  `id` (section 6). A new phone with the seed asks for the answer under the first `id`, decrypts
  it, learns the next `id`, and repeats until it reaches a credential that has not been used. A
  seed is then enough, and it can be written as words.

  The cost: reading forward shows the Relay every `id` of one player in a row, so a Relay that
  recorded it could link that player's past Tickets. Fetching by a range of ids, as `/v2/find` does
  for Log codes, would hide these reads among other players' rows; how well depends on the pool.

A backup (PR 76) interacts badly with a one-time state. LightOS uploads a copy from time to time and
keeps every version. Any backup older than the last use holds a used credential. Restoring it gives
a phone whose next Ticket is refused. So a credential must not be restored as it is: either it stays
out of the backup (as Contact secrets do, by PR 76's `LEFT_OUT` list) and only the seed is backed
up, or the phone treats a restored credential as a starting point for reading forward as above. The
seed in a cloud backup is a bearer secret for the rating, as a Seat's secret is for a Game.

A seed recovers the credential and not the Seats. The stake of each Game open at the time of the
move comes back only if that Game's seat secret moves too (a backup that includes Seats, PR 76), or
if the seat secrets of rated Games are derived from the same seed.

The old phone cannot be invalidated, and does not need to be. Two phones that hold the same seed
are two holders of one rating: each use by one makes the other's copy stale until it reads forward.
They cannot both open a Ticket from the same state. This is account sharing, and it gives no rating
that one phone could not have had.

## 9. Starting over, and playing oneself

Neither can be prevented here, because nothing ties a credential to a person or a device.

- Starting over. Anyone can ask for a new credential. Limits per address slow it and do not stop it.
  What makes it cost something is the provisional period: a new credential is marked, its Games move
  it quickly, and the Matchmaker can prefer to pair provisional players with each other. A player
  who starts over to drop a low rating gets the starting rating and nothing more. A strong player
  who starts over to meet weaker opponents is the case that hurts, and every chess site with free
  accounts has it.
- Playing oneself. One person with two credentials can pair them and lose on purpose with one.
  Rating only Find an opponent Games makes this depend on meeting one's own Ticket, which in a small
  pool is easy at a quiet hour. Elo limits the gain from each losing credential, and scaling down
  what a provisional opponent's Result is worth limits it further. Sites that fight this look for
  patterns across a player's Games, which is exactly what this design prevents the Relay from
  seeing. Unlinkable Games and detection of arranged Results conflict, and a thesis should say so.
- Invitations. Lox issues new credentials only through existing ones. Here a finished rated Game
  could let each player issue one invitation. That would slow starting over, and it would make the
  first credential hard to get in a small pool.

So the property the scheme offers is narrower than "honest ratings": a rating was reached by one
chain of checked Results from a fresh start, and no loss in that chain was dropped.

## 10. Arithmetic on the phone

The sketch said the arithmetic might have to be written in plain Kotlin, because Light allows only
listed libraries and no native code. The allowlist includes Bouncy Castle
(`org.bouncycastle:bcprov-jdk18on`), which is pure Java.

- Bouncy Castle 1.87 (2026-11-11) was downloaded and run for this check. Its
  `org.bouncycastle.math.ec` package gives public point addition, scalar multiplication,
  multi-scalar multiplication (`ECAlgorithms.sumOfMultiplies`) and point encoding on P-256, a curve
  of prime order with cofactor 1, and `org.bouncycastle.crypto.hash2curve` gives RFC 9380
  hash-to-curve for P-256 (its output matched the RFC's test vector). Scalars are `BigInteger`
  modulo the group order. The jar has no native library, and the classes named here use no
  reflection. CMZ14 needs nothing more from the group.
- Bouncy Castle has no ristretto255, and its Ed25519 classes expose signing and verifying only, not
  point arithmetic. Choosing ristretto255, as Signal did, would mean vendoring curve code: the one
  pure-Java implementation found, `curve25519-elisabeth` (MIT, one release in 2019, described by its
  author as experimental), is not on the allowlist. Choosing P-256 avoids that.
- On the Relay and in a browser, `@noble/curves` (2.4.0) has both P-256 and ristretto255 in plain
  JavaScript, with hash-to-curve, and its README lists independent audits (Trail of Bits 2023 and
  2026, Kudelski 2023, Cure53 2024). Its README does not mention Cloudflare Workers, and it says
  the library spends over 10 ms once per curve building tables on first use. Workers' own WebCrypto
  offers no point arithmetic.
- The proofs themselves (commitments, challenges by hashing, responses) are a few hundred lines on
  each side over those libraries, and are the part with no audited implementation in Kotlin. Test
  vectors in `protocol/` would hold the two sides together, as they do for the digest and Log codes.
- [estimate] One Ticket's proof is on the order of 100 scalar multiplications; at a millisecond or
  two each on the LP3 that is a tenth or two of a second. The engine benchmark build
  (`mise run bench`) is the place to measure it, with battery use.
- Light's plugin blocks reflection in a Tool's own code. Whether Bouncy Castle's arithmetic classes
  pass Light's build with R8, and what they add to the APK, has not been tried.

## 11. Other clients

PV42 opens the Commons to any client that passes the vectors. What this design asks of a client:

- arithmetic in a prime-order group (P-256), SHA-256, and a good random source;
- the proofs, checked against shared vectors;
- storage that survives a crash between writing a request and reading its answer (W9), because a
  lost answer must be fetched again under the same `id`.

A browser client can do all of it with `@noble/curves`. Its storage is the weak part: clearing site
data deletes the credential, so a seed (section 8) matters more there than on a phone.

A Playdate client would need the arithmetic in C. Its processor is a Cortex-M7 at about 180 MHz,
and one vendor's published figure for a P-256 scalar multiplication on a Cortex-M7 at 216 MHz is
about 36 ms. [estimate] A Ticket's proof would then take several seconds. The Playdate SDK has had
HTTP with TLS since version 2.7. Measured since on a device: section 17, "On a Playdate".

Do other clients weaken the defences against starting over? In principle no: the Relay could never
tell an LP3 from another device (LEDGER.md, "LP3-only play can only be an honour rule"), so the
design already assumes starting over is free. In practice yes: a private browser window is less
effort than installing an APK on an emulator. Limits per address are the only gate in both cases.
The design should be judged as if starting over costs nothing.

## 12. Contacts

Could credentials and pairwise Contacts share machinery?

- Not the cryptography as built. A Contact is a shared secret and HMAC-SHA256; a credential is
  group arithmetic and zero-knowledge proofs.
- The patterns are the same: a secret kept beside the Seat secrets with a backup decision to make,
  ids derived from a secret and a counter, and a lookup at a derived id on each sync.
- Group arithmetic on the phone would improve Contacts. Today the Relay holds both halves of a
  Contact until both phones have read them, and could compute the secret in that time (protocol v2
  "Forgetting"). If the halves were Diffie-Hellman public keys, a Relay that only stored what
  passed through it could never compute the secret.
- A rated rematch between Contacts runs into section 5.7: arranged Games stay unrated.

## 13. Corrections to the sketch of 2026-12-04

| The sketch said | Finding |
|---|---|
| The scheme Signal uses fits, with a one-time serial number handed in at pairing. | Keyed-verification credentials fit. The serial number is not part of Signal's scheme, whose credentials are shown many times; it comes from Lox and Anonymous Credit Tokens (5.2). |
| The credential is spent at pairing and a new one is issued at the end of the Game. | That leaves no credential during the Game and blocks a second Game. Each use must return a new credential in the same request, with a stake subtracted at the Ticket and added back at the end (5.4). |
| The phone proves the update was computed correctly. | The Relay works out the amount from what it can see. The phone proves only that the new hidden rating is the old one plus that amount (5.3). |
| The seed words carry the credential to another LP3. | A credential changes at every use, so fixed words cannot hold it unless the Relay keeps its answers and the phone reads forward from the seed, which shows the Relay that player's chain (8). |
| The Relay already can't link a player's Games. | It stores no link. A Relay that recorded requests could link Games synced together (3). |
| The arithmetic might have to be written in plain Kotlin. | Bouncy Castle is on Light's allowlist and has P-256 arithmetic. ristretto255 is the choice that would need new curve code (10). |
| The abandoned Game ends by time, and the new credential records the loss. | True only if the loss is subtracted before the Game, because a player who abandons never asks for a new credential (5.4). |
| (Not mentioned.) | The Relay takes Results on a phone's word. Rated Results need a check that knows chess (5.7). |
| (Not mentioned.) | An illegal Move makes the other Seat lose on time, by the protocol text; not tried (5.8). |
| (Not mentioned.) | One person can play two credentials against each other (9). |
| (Not mentioned.) | Checking a proof exceeds the CPU a Workers Free request gets (6); a Durable Object on Free is not held to it (17). |

The sketch's other claims hold: the Relay as issuer and verifier is the keyed-verification setting;
ristretto255 (RFC 9496) is a prime-order group that needs no pairings, though it is not the one
this phone can use from a listed library; nonlinear rating formulas are
the hard part; a range narrows who a player could be; and it should be presented as a research
demonstration until someone outside has reviewed it.

## 14. Open problems

1. The rating formula under these proofs: Elo on ranges, a table built from Glicko, or exact Glicko
   with heavier proofs (5.6).
2. How many players share a range at a given hour, against pool size and range width (15).
3. Whether to prove the range on the rating with or without the open stakes (5.4).
4. Who checks Results, and the amendment to ADR 0002 that would say so (5.7).
5. Starting over and playing oneself: what the provisional period and invitations buy (9).
6. Recovery from a seed without showing the Relay a player's chain (8).
7. P-256 through Bouncy Castle on the LP3: whether Light's build accepts it, how fast it is, and
   what it adds to the APK (10).
8. The Relay's CPU per proof, and whether the feature fits the plan the Relay runs on (6).
9. Timing: what a Relay that records request times and addresses can link whatever the
   cryptography does, and whether delayed requests help (5.4).
10. The issuer key: rotation, and what a compromised key means (every rating can be forged; no
    Game or Seat is exposed).
11. The referee: on every entry or on a dispute, one rules implementation or two held to shared
    vectors, and what a dispute costs the side that loses it (5.8).

## 15. What a thesis would measure

- Accuracy against privacy. Replay a public set of rated games (the Lichess database, which the
  Pack and the Book already use) through Elo on ranges at several range widths, and compare the
  resulting ratings and pairing quality with exact Glicko-2 on the same games.
- How many players a Ticket could have come from. For pool sizes from tens to thousands and range
  widths from 50 to 200 points, counted with and without the time of the request. [estimate] If
  ratings spread with a standard deviation near 300 points, a 100-point range at the middle holds
  about 13% of players and a range two deviations out under 2%: with 50 active players that is 6 or
  7 and fewer than 1.
- The cost of subtracting the stake first. How far stakes on open Games push a shown range below
  the rating, and how often that changes a pairing.
- Linking by timing. Given the Relay's view (request times, addresses, ranges, amounts added), how
  many of one player's Games an attacker links, as a function of pool size and of how the phone
  spreads its requests.
- Cost on real devices. Time, battery and bytes for issuing, a Ticket and an end-of-Game request,
  on an LP3, in a
  browser, and on the Relay, for P-256 and for ristretto255.
- Starting over and playing oneself. In simulation: how many Games and credentials it takes to
  raise a rating by a given amount under each defence, and what each defence costs honest new
  players.
- A threat model and proofs for the combined protocol: the security of use-and-reissue with a range
  proof, stated against a Relay that follows the protocol and against one that does not.

## 16. If this went further

In order of how much each would tell us for its cost. None is scheduled.

1. A benchmark: P-256 scalar multiplication with Bouncy Castle in the benchmark build on an LP3,
   and with `@noble/curves` in workerd. This settles problems 7 and 8 in a day. Section 17's proof of concept
   gives the first figures, from Node on a Mac, and the workerd half was measured on 2026-12-08
   (section 17).
2. The simulation of Elo on ranges against Glicko-2 on public games (problem 1), which needs no
   phone and no Relay.
3. Option 0 on staging: a self-reported range on a Ticket, to learn what pairing by range does to
   waiting times in a small pool. It reveals the same range to the Relay as option 1.
4. Only then a protocol draft, an ADR and a threat model for option 1.

## 17. A proof of concept (2026-12-06)

`spikes/anonymous-ratings/` runs sections 5.3 to 5.8 in one Node process: the credential over
P-256 with use-and-reissue, a 7-digit range proof, the stake and the tag, and a referee over the
page's chess rules that rules on one disputed Move and checks the Result at the close. It is a
throwaway experiment: not reviewed, not constant time, and with no security proof. Its README says
how to run it.

One rated Game between a client that follows the rules and one that does not:

- Both hidden ratings ended where Elo puts them (1516 and 1484 from 1500, with a stake of 32), and
  the record of what the Relay saw holds ids, ranges, tags and amounts, and no rating.
- The illegal Move was disputed by the other client, the referee struck it after checking one Move
  from the agreed Position, and the count of disputes decided against the sender went up by one in
  its credential.
- Refused: the end-of-Game amount asked for on another credential (the tag did not agree); a Ticket
  from a credential already used; a range the rating is not in; a false Result; a second payment
  for one Seat. A retry of the same request got the stored answer.

Measured there (Node 20 on an Apple-silicon Mac, one thread, `@noble/curves` 2.4.0, nothing done
for speed), which replaces the estimates of sections 5.5 and 6 for that machine only:

| Operation | Who | Time | Point multiplications |
|---|---|---|---|
| Ticket: make the request | client | about 120 ms | 108 |
| Ticket: check the request | Relay | about 133 ms | 105 |
| Ticket: make the new credential | Relay | about 55 ms | 43 |
| Ticket: check the answer and decrypt | client | about 44 ms | 33 |
| End of Game: make the request | client | about 62 ms | 59 |
| End of Game: check the request | Relay | about 65 ms | 52 |

A Ticket's request is 2,105 bytes, an end-of-Game request 1,170 and an answer 547. The Relay's part
of one Ticket is about 190 ms of CPU, against the 10 ms a Workers Free request gets. Multiplying
several points at once and using precomputed tables would cut that by a factor nobody has measured
here; it would have to be about 20 to fit. The referee's ruling on one Move and its replay of the
Game each took under a millisecond, so the referee fits the present plan. The credential does not
fit in a Worker on Workers Free, as measured below; nothing was run in a browser client or on an LP3.

On 2026-12-08 the Relay's part ran on Cloudflare, on a Workers Free account, with the probe in
`spikes/anonymous-ratings/cpu-probe/` (the same `kvac.mjs`, in workerd). Each case ran 50 times in a
row, one request at a time; the Durable Object cases were run again later, three times in all for
the Ticket and the end of a Game:

| Relay's part | In a Durable Object | In the Worker |
|---|---|---|
| Ticket: check and new credential (148 multiplications) | 150 of 150 answered; 118 ms CPU on average | 2 of 50 answered, 48 refused with Error 1102 |
| End of Game: check and new credential (96) | 150 of 150 answered; 81 ms on average | 0 of 50 answered, 50 refused with Error 1102 |
| A busy loop, 626 ms CPU at the median | 100 of 100 answered | 2 of 50 answered, 48 refused |

Each average is Cloudflare's own CPU time for the Durable Object, summed over a minute in which 50
requests of that case and nothing else ran. That is 0.8 ms a multiplication, against 1.2 ms in Node
on the Mac above. The refused Worker requests were stopped at 10 ms of CPU.

The Worker column was measured after its busy loops had run, and a Worker on Free has slack that
Cloudflare does not size ("each isolate has some built-in flexibility to allow for cases where your
Worker infrequently runs over the configured limit"). A Worker rested for a few minutes answered 20
Tickets in a row; once refusing, it answered about half of Tickets sent a minute apart and none sent
15 s apart. So a Worker on Free can do this work only now and then, and a Relay cannot count on it.

A Durable Object was not held to 10 ms. Cloudflare's pages disagree on this: the Durable Objects
limits page gives 30 s of CPU a request with no plan named, while its FAQ says Durable Objects "have
the same per invocation CPU limits as any Workers do". The measurement agrees with the first, on one
account on one day; it is not a published guarantee for the Free plan. If it holds, the Relay's
part of a Ticket and of the end of a Game can run in a Durable Object, in one request, with no change
to the arithmetic. One object runs one request at a time, so a check of about 120 ms would hold up
anything else sent to the same object (about 8 Tickets a second at most); it belongs in an object of
its own or in one Game's, not in one shared by every Seat. A cold object's first request was not
measured.

On a Playdate (measured 2026-12-06 by the session that builds the Playdate client, on a device and
not the Simulator; the device reports the second hardware revision, an STM32H7). The library was
micro-ecc 1.1, built -O2 with its Thumb-2 assembly; the benchmark is a throwaway on a branch of the
Playdate client's repository, not merged.

| | With assembly | Plain C |
|---|---|---|
| One P-256 scalar multiplication (mean of 50) | 44.3 ms | 64.4 ms |
| The same from the base point | 44.2 ms | 64.6 ms |
| SHA-256 over 64 bytes | 28 microseconds | 28 microseconds |
| Code added | 9.3 kB | 10.7 kB |

The client's part of one Game is 141 multiplications at the Ticket and 92 at the end (the table
above). At 44 ms each that is about 6.2 s at the Ticket and 4.1 s at the end, 10.3 s in all, about
40 times the Mac figure. It uses no heap and under about 1 kB of stack. One multiplication is
longer than one frame at 30 frames a second, so a client would do one per frame behind a progress
display. micro-ecc has no precomputed table for the base point; a library that has one, and
multiplying several points at once, would cut the total. The first hardware revision (the
Cortex-M7 of section 11) was not measured.

A second run the same day, on the same device, measured that. `classify.mjs` in the spike sorts the
233 multiplications: 141 are of a point known before any Game (G, H and five points the Relay
publishes), 17 have a multiplier below 65,536, and 75 are of a point that is new in each request.

| Method | One multiplication | One Game |
|---|---|---|
| micro-ecc 1.1 (the first run) | 44.3 ms | 10.3 s |
| p256-m | 49.5 ms | not better |
| BearSSL, 31-bit code | 35.9 ms | about 8 s |
| P256-Cortex-M4 (hand-written assembly, MIT licence) | 6.7 ms | about 1.6 s |
| The same, with a stored table for each of the seven known points | 1.7 to 2.3 ms for those points | about 0.6 to 0.8 s |

The stored table was written for the run: 65 rows of 8 points, 33 kB a point, built in 29 ms, so
233 kB for seven. Computing two products in one pass took 8.4 ms against 13 for the two apart. The
table code and the combined pass are not constant time; the Playdate session estimates 10 to 20 per
cent more to make them so, not measured. The figure for the 17 small multipliers is an estimate.
So on this device the arithmetic is under a second a Game with code of our own on an existing
library, and about 1.6 s with the library alone.

## 18. Sources

Read on 2026-12-06. eprint.iacr.org refused automated downloads of its PDFs, and that was not
worked around, so the copy read is named where it differs.

- Checked against the full text: every claim about CMZ14, Lox, BBA+, the two IETF drafts, RFC 9496
  and Hidden Elo.
- Checked against a draft, not the published version: the claims about the Signal paper (its
  2019-12-06 draft), with the curve and libraries read from Signal's source code.
- Checked against an abstract or a secondary source only: Orrù's paper (abstract; the names µCMZ
  and µBBS and Lox's adoption come from another paper that cites it), Blömer et al. (abstract and
  one author's dissertation), and the two anonymous-reputation references (bibliographic records).

- M. Chase, S. Meiklejohn, G. Zaverucha. Algebraic MACs and keyed-verification anonymous
  credentials. ACM CCS 2014. https://eprint.iacr.org/2013/516. Read: the full version hosted by
  Microsoft Research (revised 2014-09-08).
- M. Chase, T. Perrin, G. Zaverucha. The Signal Private Group System and anonymous credentials
  supporting efficient verifiable encryption. ACM CCS 2020. https://eprint.iacr.org/2019/1416.
  Read: the draft of 2019-12-06 hosted by Signal, not the CCS version. The curve and libraries were
  read from https://github.com/signalapp/libsignal (`rust/zkgroup`, `rust/poksho`).
- M. Orrù. Revisiting keyed-verification anonymous credentials. ACM CCS 2025.
  https://eprint.iacr.org/2024/1552. Read: the abstract only.
- L. Tulloch, I. Goldberg. Lox: protecting the social graph in bridge distribution. PoPETs 2023(1).
  https://petsymposium.org/popets/2023/popets-2023-0029.php. Read: the paper, and `lox-library`'s
  source for the curve and the range proofs.
- S. Schlesinger, J. Katz. Anonymous Credit Tokens. draft-schlesinger-cfrg-act-01.
  https://datatracker.ietf.org/doc/draft-schlesinger-cfrg-act/
- C. Yun, C. A. Wood, A. Faz-Hernandez. Anonymous Rate-Limited Credentials cryptography.
  draft-ietf-privacypass-arc-crypto-01.
  https://datatracker.ietf.org/doc/draft-ietf-privacypass-arc-crypto/
- G. Hartung, M. Hoffmann, M. Nagel, A. Rupp. BBA+: improving the security and applicability of
  privacy-preserving point collection. ACM CCS 2017. https://doi.org/10.1145/3133956.3134071
- J. Blömer, J. Bobolz, D. Diemert, F. Eidens. Updatable anonymous credentials and applications to
  incentive systems. ACM CCS 2019. https://eprint.iacr.org/2019/169. Read: the abstract, and
  Eidens's dissertation for the construction.
- M. Budzys, B. Liu, A. Michalas. Hidden Elo: private matchmaking through encrypted rating systems.
  ACM CODASPY 2026. https://arxiv.org/abs/2603.26407
- For anonymous reputation in general: E. Androulaki, S. G. Choi, S. M. Bellovin, T. Malkin.
  Reputation systems for anonymous networks. PETS 2008. E. Zhai, D. I. Wolinsky, R. Chen, E. Syta,
  C. Teng, B. Ford. AnonRep: towards tracking-resistant anonymous reputation. USENIX NSDI 2016.
- RFC 9496. The ristretto255 and decaf448 groups. December 2023, Informational, from the IRTF's
  Crypto Forum Research Group. https://www.rfc-editor.org/rfc/rfc9496
- RFC 6962. Certificate Transparency (the Merkle tree ADR 0007 uses). RFC 9380. Hashing to elliptic
  curves.
- Libraries: Bouncy Castle `bcprov-jdk18on` 1.87 (the jar, run); `@noble/curves` 2.4.0 (README);
  `cafe.cryptography:curve25519-elisabeth` 0.1.0 (repository and jar); Cloudflare Workers limits
  and Web Crypto pages; the Playdate C SDK documentation; Oryx Embedded's CycloneCRYPTO figures for
  the STM32F7.
- In this repository: ADR 0002, 0005, 0006 and 0007; docs/protocol.md v2.0; decision log PV10,
  PV36, PV37, PV42, PV47; LEDGER.md "Strangers" and "Open design, pairwise contacts".

Not confirmed: that `@noble/curves` runs unchanged in Cloudflare Workers; the Playdate's exact
clock speed (168 or 180 MHz, by source); whether CPZ20's final version differs from its draft in
anything used here; the details of Orrù's schemes beyond the abstract.
