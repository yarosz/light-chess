# Research: do Log codes need four words?

Status: research (2026-12-06). Nothing here is a ruling. It changes no code, protocol or vectors.
It answers whether a Log code (PV39, protocol/protocol.md "Log code") should be four words of the EFF
short word list 1 instead of three. The answer is no, not now. Revisit at about 2 million Games in
the Public Log (see "Recommendation").

## 1. How a Log code is made, and what a collision is

From protocol/protocol.md "Log code", `LogCodes` (tool/src/main/kotlin/com/yarosz/chess/correspondence/LogCode.kt),
chessfax/relay's [public/logcode.js](https://github.com/chessfax/relay/blob/main/public/logcode.js) and protocol/vectors/log-code.json:

- `game` = `sha256hex(gameId)`, the Log Entry's `game`. A `gameId` is a Durable Object id that the
  Relay assigns. Players do not choose it (see 3.3).
- `n40` = the first 10 hex characters of `game`, so 40 of its 256 bits. The other 216 bits are
  dropped.
- `n` = `n40 mod 1296^3`, and 1296^3 = 2,176,782,336 (about 2^31.02). So a code carries about 31
  bits.
- The code is `n` in base 1296 as three word indices, most significant first.

The modulo is close to uniform: 2^40 / 1296^3 = 505.1, so each code comes from 505 or 506 values
of `n40`, a 0.2% difference. Below, every code is treated as equally likely.

A collision is two Log Entries whose `n` is the same: two Games with the same three words. Their
`game` values are still different, and so are their Entry Hashes, Merkle leaves and replays. Only the
three words are the same.

## 2. How often collisions happen

N = 1296^3 for three words, 1296^4 = 2.82 × 10^12 (about 2^41.4) for four. For n Games in total:

- *Pairs*: expected number of pairs that share a code, n(n−1)/2N.
- *P(any)*: the chance that at least one pair exists, 1 − e^(−pairs).
- *Shared*: the chance that a given Game's code also belongs to another Game, 1 − e^(−(n−1)/N). This
  is the share of full-code lookups that list more than one Game.

| Games in the log | 3 words: pairs | 3 words: P(any) | 3 words: shared | 4 words: P(any) | 4 words: shared |
|---:|---:|---:|---:|---:|---:|
| 1,000 | 0.00023 | 0.02% | 0.00005% | 0.00002% | ~0 |
| 10,000 | 0.023 | 2.3% | 0.0005% | 0.002% | ~0 |
| 55,000 | 0.69 | 50% | 0.003% | 0.05% | ~0 |
| 100,000 | 2.3 | 90% | 0.005% | 0.18% | ~0 |
| 1,000,000 | 230 | ~100% | 0.046% | 16% | 0.00004% |
| 10,000,000 | 23,000 | ~100% | 0.46% | ~100% | 0.0004% |
| 100,000,000 | 2.3 million | ~100% | 4.5% | ~100% | 0.004% |
| 1,000,000,000 | 230 million | ~100% | 37% | ~100% | 0.04% |

The first shared code is likely (50%) at about 55,000 Games with three words and about 2.0 million
with four. ADR 0007 already states the 55,000 and 37% figures.

The share of lookups that list two Games is the number that matters, not P(any). At 1 million
Games, 230 codes are shared, but someone typing their own code sees a second Game 1 time in 2,200.
At 10 million it happens 1 time in 220.

Per day. Codes are not scoped to a day: the page and `/v2/find` (ADR 0007 section 3) search
every sealed day. If a code were scoped to its day, the chance that a day holds a shared code would
be:

| Games a day | P(a shared code that day) | Expected wait for the first one |
|---:|---:|---:|
| 100 | 0.0002% | about 1,200 years |
| 1,000 | 0.02% | about 12 years |
| 10,000 | 2.3% | about 6 weeks |
| 30,000 | 19% | about 5 days |

Scoping by day is not needed: the page already shows each Game's day (below).

### The table above for search while typing

Since PV46, the page lists Games while the code is typed, and ADR 0007 serves each typed start as one
range of code numbers. The expected number of *other* Games that share the first k words of a given
code:

| Games | after word 1 | after word 2 | after word 3 | after word 4 (if there were one) |
|---:|---:|---:|---:|---:|
| 10,000 | 7.7 | 0.006 | ~0 | ~0 |
| 100,000 | 77 | 0.06 | ~0 | ~0 |
| 1,000,000 | 772 | 0.6 | 0.0005 | ~0 |
| 10,000,000 | 7,716 | 6 | 0.005 | ~0 |

Up to about a million Games, two typed words usually leave one Game on the list. A third word
matters only past that, and a fourth only past about a billion.

## 3. What a collision does today

### 3.1 On the page

protocol/protocol.md "Log code": "Several matches are possible; show all." `findByCodeStart`
(chessfax/relay's [public/page.js](https://github.com/chessfax/relay/blob/main/public/page.js)) keeps every entry whose code matches what has been typed. ADR 0007 `/v2/find`
returns every match in a range, newest first, 50 at a time, with a count. Each row
(chessfax/relay's [public/parts.js](https://github.com/chessfax/relay/blob/main/public/parts.js), `row` inside `gameList`) shows the Game's Result, opening, number of Moves, day (for a
Correspondence Game) and how it ended. Two Games that share a code are two rows that a person can
tell apart by what they remember of their Game. Every row's inclusion proof is checked, so a row is
always a real entry.

So a collision is already handled, as a short list instead of a single Game. It is never a wrong
answer.

### 3.2 On the phone

The phone only shows the code: the last line of the finished Game's Menu and of Games Review's Menu.
It never reads a code typed in, and it does not read the log, so a code is never ambiguous on the
phone. The phone also cannot know that its code is shared, because a later Game can take the same
code after the phone has shown it.

### 3.3 Is the code treated as a secret or an authenticator anywhere?

No.

- PV39 and protocol/protocol.md: "a label, not a secret", never called a key, password or secret, and
  never a backup of the Game (PV38).
- Nothing reads a Log code as proof of anything. Seats are authorised by seat secrets, Contacts by
  the contact secret and invites by invite codes. None of them involve the Log code.
- Listing Games by code shows nothing new. Every entry of every sealed day is public at
  `/v2/log/{day}`, the code is derived from the public `game`, and online Games are public (PV1,
  PV49: "Chess will publish each finished game's moves and result on ChessFax (chessfax.com),
  without names or the time of day"). Enumerating codes gives the log, which anyone can already
  download.
- Choosing a Game to match someone's code. For a lookalike Game, someone would need a `gameId`
  whose `game` gives a chosen code. The Relay assigns `gameId` (`newUniqueId()` for codes and Find
  an opponent). For a Contact Invite it is the Durable Object id of `idFromName("contact:" + id)`,
  which Cloudflare computes inside its runtime. A player can choose the invite `id` but cannot compute
  the resulting `gameId` offline. Hitting one given code would take about 2 × 10^9 invites at
  ChessFax's rate limit (60 requests per 10 s per IP). It would also take about 1,300 times more with
  four words. Even if it succeeded, the result would be a second row on the page, not a forged Game.
  (This relies on Cloudflare's documentation, not on a test.)

So a shared code costs one more row to read. Since a code is a lookup aid and not a secret, this is
acceptable.

## 4. Typing cost, 3 words against 4

### 4.1 On the LP3 (reading the code)

The phone shows `Log code: ebay paper spout` as one grey Menu line. The code's spaces are no-break
spaces, so it never splits across lines (PV39). `StripFitTest.theLogCodeLineFitsAndNeverSplitsTheCode`
checks this against the 312 dp Menu line (360 dp less 24 dp either side). A throwaway test measured
1,000,000 random codes with the same `AkkuratProxy` font widths. The test was deleted afterwards and
nothing was committed.

| | 3 words | 4 words |
|---|---:|---:|
| Fit on one line after "Log code:" | 99.98% | 39% |
| Width of the widest code alone (the widest word, "mummy", repeated) | 249 dp | 334 dp, wider than the 312 dp line |
| Mean length, spaces included | 15.6 characters | 21.2 characters |

Four words would break the rule that the code never splits. The Menu line would need a new layout,
such as two words per line under "Log code:", and a new fit test.

### 4.2 On the page (typing the code)

The words average 4.5 letters. With the page's suggestions (PV46), a word is known after its first
3.7 letters on average, and never more than 5. A full 3-word code is about 13 keystrokes with
separators, and 4 words about 18. Search while typing (2.1 above) usually lists the Game before the
last word at any realistic size, so most people would not type a fourth word even if one were
shown.

### 4.3 Search by range (ADR 0007) with four words

The word list is sorted, so a typed start is still one range of code numbers with four words, over
1296^4 instead of 1296^3. Two consequences:

- 1296^4 is larger than 2^40, so a four-word code needs more of `game` than 40 bits. If the first
  three words stay as they are (option A below), the fourth word should come from the next 16 bits
  (hex characters 10-13, mod 1296; 65,536 / 1296 = 50.6, about 2% non-uniform).
- The index's `code` key is derived and rebuildable from the log (ADR 0007), so a wider key later is
  a rebuild, not a migration. A four-word code number is below 2^42, which JavaScript numbers hold
  exactly (2^53).

## 5. The alternatives

| Option | What changes | Space | Old phones (3-word codes) | Menu line | Verdict |
|---|---|---:|---|---|---|
| Keep 3 words | nothing | 2.2 × 10^9 | n/a | fits (99.98%) | Recommended |
| A. Append a 4th word (words 1-3 as today, word 4 from bits 40-55) | protocol.md, vectors (one added field), both clients, a new Menu layout | 2.8 × 10^12 | still work: three words are a start of the four-word code, so they list the same Game and any that share it | 39% fit; widest needs 2 lines | Best option if ever needed |
| B. 4 words, newly derived (`n48 mod 1296^4`) | as A, plus every code changes | 2.8 × 10^12 | 0.7.0's codes find nothing unless the page also keeps the 3-word reading forever | as A | Worse than A, with no gain |
| C. 3 words + a 4th shown only on collision | page only | as A | work | unchanged | The phone cannot know about a collision (3.2). On the page, the rows already tell the Games apart (3.1). Not needed. |
| D. EFF long list (7,776 words), 3 words | new list, new derivation, every code | 4.7 × 10^11 | as B | words average about 7 letters, so roughly as wide as 4 short words | Smaller space than A and still breaks every code. 2^40 / 7776^3 = 2.3, so 40 bits are visibly non-uniform and it would need more bits. Rejected. |
| E. A check word | as A | unchanged (the 4th word adds no search space) | work | as A | The page already refuses any word not in the list (red box, PV46). A valid but wrong word mostly finds nothing; at 10 million Games it lands on another Game 0.46% of the time, and that Game's moves and Result show it is the wrong one. A word of typing for little benefit. Rejected. |

## 6. What a change would cost (option A)

- Protocol version: none. The Log code is not a wire field, and "it changes no protocol version"
  (protocol/protocol.md, PV39). No request or response a phone sends or reads changes. `/v2/find` is
  read only by the page, which deploys with the Relay. Taking a wider range there would at most be a
  2.x minor (it adds), never a major.
- chessfax/protocol's protocol.md "Log code" (copied into `protocol/` here): the fourth word's derivation, and the matching rule "three or four
  words; three is a start".
- chessfax/protocol's vectors/log-code.json: one added field per case (for example `code4`, `index4`), plus
  edge cases for bits 40-55. The existing fields keep their values.
- The Tool: `LogCodes`, `UiCopy.logCode`, a two-line Menu layout, `StripFitTest` and
  `LogCodeTest`. Light reviews every Tool release.
- The page, in chessfax/relay: `logcode.js` (`readCode` and `readCodeStart` accept 3 or 4 words), the search ranges
  and the replay caption.
- The log: nothing. A Log Entry holds `game`, never a code. Codes and the `/v2/find` keys are
  derived from `game` (ADR 0007), so the permanent log (ADR 0005) is untouched under every option.
- Phones on 0.7.0 keep showing three words for as long as they are used. Under A, those three
  words still find the Game, with one more row only when the code is shared. Under B or D, the page
  would have to keep a second derivation forever.

## 7. Recommendation

Not needed now, and probably never needed for correctness. A shared code already gives a short
list of real, proven entries, each with its day, Result and Moves (3.1). The code is not a secret
(3.3), and four words would break the one-line Menu rule on the phone (4.1).

Trigger to revisit: the Public Log reaches about 2 million Games, where 1 lookup in about
1,100 lists a second Game. At 1,000 Games a day that is about 5.5 years away. Past about 20 million,
it is about 1 lookup in 110. Revisit earlier if anything starts to treat a code as naming exactly one Game:

- a link that opens a single Game from its words, such as `chessfax.com/#ebay-paper-spout`;
- the phone reading a typed code;
- copy that says a code is unique.

If it is ever done, use option A (append a fourth word). Three-word codes on every phone ever
shipped then keep working.

Cheap now: nothing to build. When `/v2/find` lands (ADR 0007's next PR), it is worth stating in
its docs that the `code` key is derived and may widen to a four-word number later.

Open question for the owner: none that blocks anything. protocol/protocol.md "Log code" ("Several matches are
possible; show all") and ADR 0007 already accept shared codes. The PR asks the owner to confirm the
revisit trigger. If the owner confirms it, the ruling takes the next free decision-log id (PV56 at
the time of writing; PRs #74-#76 claim PV51-PV55).
