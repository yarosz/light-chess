# Anonymous ratings: proof of concept

A throwaway experiment for `docs/design/anonymous-ratings.md` (sections 5.3 to 5.8). It is not part
of the Tool or the Relay, is not reviewed, and must not be used for anything real: the arithmetic
is not constant time and the protocol has no security proof.

It runs one rated Game in one process, between a client that follows the rules ("LP3 client") and
one that does not ("web client"), through a Relay that holds no rules of its own:

- `sigma.mjs`: P-256 through `@noble/curves`, and one zero-knowledge proof (knowledge of numbers
  that satisfy a list of linear equations over points).
- `kvac.mjs`: the credential (MAC_GGM of Chase, Meiklejohn and Zaverucha, 2014) and
  use-and-reissue: reveal the id, prove a range on the hidden rating, make a tag for the Seat, and
  get a new credential on the same hidden values plus amounts the Relay names.
- `referee.mjs`: a rules module for chess over the page's rules (`relay/public/chess.js`): a
  ruling on one disputed Move from an agreed Position, and a check of the Result at the close.
- `poc.mjs`: the run, six ways to cheat, and the costs. Writes `trace.json`.
- `cpu-probe/`: a throwaway Worker that runs the Relay's part on Cloudflare, in a Worker and in a
  Durable Object, to see what the Workers Free plan refuses. Its README says how.

```
npm install
node poc.mjs
node --test
```

What the run of 2026-12-06 showed (Node 20 on an Apple-silicon Mac, one thread):

- Both ratings ended where Elo puts them (1516 and 1484 from 1500, stake 32), and the Relay's
  record of what it saw holds ids, ranges, tags and amounts, and no rating.
- Refused: the end-of-Game amount asked for on another credential; a Ticket from a credential
  already used; a range the rating is not in; a false Result; a second payment for one Seat. A
  retry of the same request got the same answer.
- Cost: a Ticket's request is about 2.1 kB and about 108 point multiplications to make; checking
  it and making the new credential is about 148 more. At about 1.2 ms a multiplication here, the
  Relay's part of one Ticket is about 190 ms of CPU, against the 10 ms a Workers Free request
  gets. Nothing was done to reduce it (no multi-scalar multiplication, no precomputed tables), and
  nothing was measured on an LP3. Measured in workerd on 2026-12-08 (`cpu-probe/`): a Durable
  Object on Workers Free did all of it in one request (118 ms of CPU a Ticket); a Worker was refused
  once its slack was spent.
- The referee's ruling on one Move and its replay of the Game each took well under a millisecond.

Not covered: the Relay's storage across Durable Objects, retries after a crash on the client,
recovery from a seed, the phone side in Kotlin, and any proof of security.
