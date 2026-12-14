# Recovery: what a player gets back after losing their phone

Status: design note (2026-12-14). Nothing here is a ruling, and nothing is built. It changes no code,
protocol text or privacy wording. It compares the ways a player could recover their online state on a
new LP3, recommends one, and lists what the owner has to decide. The owner asked for it on
2026-12-14, after the coordinator's recovery-phrase sketch: "sure, but I'd like to know if there's
any other designs that would work including kvac or others."

"[estimate]" marks a number nobody has measured. Every other number cites where it comes from. Two
adversarial reviews (Opus and Sonnet) read the first draft against the protocol. Section 10 lists
what they changed.

Working words. "Recovery words" are the 12 words a player writes down. A "backup" is one sealed copy
of the state they protect. Neither is a CONTEXT.md term until something is built
(`docs/domain-ignore.txt` lists them).

## 1. What a lost phone costs today

Decision log E6 says there is no Seat recovery in v3. V3 keeps every Seat secret in `no_backup`,
which Android backup and device transfer never copy. Contact keys and rating notes stay out of every
backup too (protocol v3.2 "The contact secret", v3.4 "What the phone does with this"). So a player
who loses their phone, or removes Chess, loses all of this:

| What | Where it lives | Lost with the phone | Can another source rebuild it? |
|---|---|---|---|
| Open Games (their Seats) | `correspondence.json` in `no_backup` | yes, and each one ends Lost on time | no |
| Contacts ("fax numbers"): secret, name, invite counter | beside the Seats | yes | no. Both players start again with an Invite Code |
| Your fax number and its mailbox key (round 2, not built) | not designed yet | yes. Every printed card stops working | no |
| Rating note (v3.4, live) | beside the Seats | yes. The next Ticket starts at 1500.00 | no, by design |
| History of finished Games | History files | yes | online Games are in the Public Log, findable by Log code |
| Puzzle progress, Player Rating, settings | `filesDir` | yes | no. LightOS uploads but cannot restore (PR #76) |

The cost of losing the phone keeps growing. Fax numbers round 2 adds a number players print on
cards (plan2 R2 design note, "The printable card"). A card is worth printing only if the number
outlives the phone, and a Contact is worth keeping only if it outlives the phone too. Recovery has to
answer for those two first. Open Games, the rating note and History can be rebuilt by playing again,
and each one brings its own cost to a backup (section 6).

## 2. What any design has to respect

- No accounts. ChessFax stores nothing that links two Games of one phone (protocol v3.4, "What the
  Relay can and cannot learn"). A backup must not become a new link.
- "ChessFax never sees your fax numbers" (Fax numbers' note, PV79). A backup must not let ChessFax
  read Contacts.
- Workers Free. The C3 probe measured about 0.8 ms of CPU per P-256 point multiplication inside a
  Durable Object (118 ms for 148 multiplications, plan2 C3 report). Durable Objects on Free get 5 GB
  of storage per account, shared with every Game and the store of notes, and 1 GB per object
  ([Cloudflare limits][cf-limits], [FAQ][cf-faq]).
- Cloudflare keeps 30 days of point-in-time recovery for every Durable Object. Data the relay
  deletes "can be restored for 30 days after it is deleted" (chessfax/relay `docs/privacy.md`).
- Cloudflare's record of requests keeps the address, the time to the second, the path and the sizes
  of each request, for at least 31 days. v3 keeps ids out of paths for that reason (privacy.md).
- The LP3 cannot scan a QR code. Chess excludes ML Kit and CameraX (T1).
- Light's allowlist at the SDK version Chess pins (light-sdk v0.4.4) has Bouncy Castle and ZXing's
  encoder. It has no `androidx.credentials` and no Play services. A Tool may declare one capability
  that moves files, `tool-manager-provider`. Chess declares none today.
- Light's backup (light-sdk v0.4.2 and later, as PR #76 found) uploads a Tool's flagged files to the
  user's own cloud storage (Google Drive, Dropbox, OneDrive or WebDAV). It has no restore. Light said
  one was planned (discussion #255). The owner closed PR #76 on 2026-12-10, to redo backups once
  Light offers a restore.
- Typing on the LP3 is slow. Every word on the EFF short list 1, which Chess already ships for Log
  codes, is unique after 3.7 letters on average, and no word is the start of another (measured over
  the 1,296 words of `protocol/eff_short_wordlist_1.txt`). A picker that completes a word after its
  unique start makes 12 words about 45 key presses [estimate, from that average].
- One person, one rating is not enforced today, and nothing will enforce it. A player who throws a
  note away starts again at 1500.00 (v3.4, "Starting over, and playing oneself"). Recovery must not
  make that worse. It must not let a player fork one rating into two, or go back to the note from
  before a loss.
- Fax numbers are a beta feature (PV79). With beta off, a phone sends nothing for them.

## 3. The designs

### A. Recovery words and a sealed backup on ChessFax

This is the coordinator's sketch. The phone makes 12 words. HKDF turns them into keys, and the phone
posts its state, sealed, at an address only the words can find. The sketch derived the Contact key,
fax number #n, the mailbox key, the backup key and the backup address from the words, and backed up
Seats, Contacts and History.

What the player does. At setup, the phone shows 12 words, the player writes them on paper, and the
phone asks for some of them back. At restore, on a new phone, the player types the 12 words and
waits for one download.

What ChessFax learns and keeps. One sealed blob per phone at a random-looking address, its size, and
when it was written. It never holds the words or the backup key. It sees each request's IP address,
as it sees every request.

What it protects against. A lost phone: everything in the blob comes back. A breached ChessFax or a
subpoena gets sealed blobs it cannot open.

What it does not protect against. Section 5 has the full table. In short, the words are a master key
in the sketch, with no reset. Anything derived from them changes only if the words change.

### B. An export the player carries, with no server

- B1, a file. Chess declares `tool-manager-provider`. The player opens Light's Tool Manager in a
  computer's browser and downloads a sealed file, then uploads it to the new phone and types the words
  that seal it. It needs a computer, and the file goes stale at the next new Contact.
- B2, phone to phone. The old phone shows a one-time code. The new phone enters it, the two phones
  agree a key through the Relay (a P-256 exchange, then both show the same three words to compare),
  and the old phone sends its state. It works only while the old phone is in the player's hand. It
  covers an upgrade, not a loss.
- B3, a printed QR. Out. The LP3 cannot scan (T1).

ChessFax learns nothing from B1, and one sealed message for B2, as for an Invite Code.

### C. KVAC: what keyed-verification anonymous credentials add

The brief names three possible uses. Each is checked against A.

- An anonymous backup slot, so that ChessFax can limit and expire backups without knowing whose they
  are. Expiry needs no credential: ChessFax deletes a blob some time after its last write. A slot
  credential limits creation only if something scarce gates its issue, and with no accounts nothing
  does. A credential issued per IP address is the limit A already has. One scarce thing exists, a
  finished Game. A slot token issued per finished rated Game would make storage flooding cost real
  play. That is the one case where KVAC, or a simpler blind token, would add something. Section 4
  sizes the flooding risk and keeps it a later option.
- Carrying the rating across a restore. The live rating is v3.4's signed note, not a KVAC
  credential. A credential from PR #80 would behave the same way at restore. It changes at every use,
  so any copy older than the last use is spent. PR #80 section 8 proposes reading the chain forward
  from a seed through the Relay's stored answers. KVAC adds nothing to that. Section 6 says what reading
  forward would mean for v3.4 notes.
- Unlinkable restore. A restore reads one blob at one address, linked to nothing but the phone that
  wrote it. There is nothing for a credential to hide.

What KVAC would add is a rating ChessFax cannot see (PR #80), and that is a separate question. If it
is built, it answers to the same rules as the note: never restore an old copy as current, and never
fork one rating chain into two.

### D. A PIN, with ChessFax limiting guesses

Signal's Secure Value Recovery lets a short PIN protect a backup key. The server runs an oblivious
function (an OPRF, or OPAQUE built on one) and refuses a record after a few wrong guesses, so the
server cannot test PINs itself. Signal enforces the guess limit inside SGX enclaves, which its own
operators cannot change.

On Cloudflare this would be one Durable Object per record, holding the OPRF key and a guess counter.
A Durable Object runs one request at a time, so the counter is atomic. An OPRF answer costs about one
point multiplication, about 1 ms of CPU [estimate, from C3]. It fits Free.

Workers offer no enclave. The OPRF key and the counter are in ChessFax's own hands, so three parties
can step past the limit:

- the operator, who can read the OPRF key and reset the counter;
- Cloudflare, which carries every request and can roll a counter back from point-in-time recovery;
- anyone who takes the Worker's secrets.

Any of them can try all 1,000,000 six-digit PINs offline. At one multiplication per guess and C3's
rate, that takes about 15 minutes on one Worker, and less on a laptop [estimate]. A slow key
function does not change the outcome. At one second per guess, a million guesses take 12 days on one
core, and the search splits across cores [estimate]. D therefore hands the whole secret to ChessFax's
trust, and ends "ChessFax never sees your fax numbers". A threshold OPRF across two operators who do
not share a key would restore the guarantee. Juicebox splits a PIN service this way. That needs a
second operator, and there is none.

D is easier to type than A. It is much weaker against ChessFax, the one party A keeps out.

### E. Shamir shares held by Contacts

The phone splits the words' seed into 3 shares and needs any 2 back. It sends one share to each of 3
Contacts, sealed with that Contact's secret, through a new request at an id derived from the Contact.

To restore, the player asks 2 of those people for help, outside Chess. The new phone shows a
one-time code. Each helper opens the Contact in Fax numbers, chooses to help, types the code, and
their phone sends its share, sealed to the new phone. The new phone joins the shares into the seed
and downloads the backup from A.

E replaces the paper, not the server, because shares recover a key and not the Contacts.

- One curious Contact learns nothing from one share (Shamir's scheme hides the secret below the
  threshold). Two Contacts together get the seed and the whole backup.
- Every helper learns who chose them, and when that player restores.
- Shares go stale. A helper who forgets the Contact or loses their own phone takes the share with
  them, and the phone has to reissue.
- Most players have few Contacts today. A new player has none.

E costs the most to build: a share request, a helper flow on two phones, reissue on change, and
recombination. It is an add-on to A for people who will not keep paper, not a first step.

### F. Other designs checked

- F1, Light's backup to the user's own cloud. The phone writes the same sealed blob as A into a
  Tool Manager folder that LightOS uploads to the player's Google Drive, Dropbox, OneDrive or WebDAV.
  ChessFax then stores nothing. The cloud provider gets the sealed blob and its upload times. It
  needs the `tool-manager-provider` capability, a provider the player links in Settings, and a
  restore. Light has none yet, so today the player would download the file and upload it through the
  Tool Manager's browser page, which PR #76 supported and never tried on a phone. F1 is A's sealed blob
  on Light's transport. It becomes the better home for the blob if Light ships a restore.
- F2, passkeys. Out. A passkey needs Android's Credential Manager (`androidx.credentials`) and a
  provider that syncs it, such as Google Password Manager through Play services. Neither is on Light's
  allowlist at v0.4.4. Chess also excludes Play services (T1). The LP3 has no browser for WebAuthn.
- F3, do nothing (E6 as it is). A lost phone loses everything in section 1's table. This is honest
  and free until round 2 prints cards. After round 2 it means a printed card stops working with the
  phone that made it.

### All the designs side by side

| | 0 Nothing | A Words + ChessFax | B1 File | B2 Phone to phone | C KVAC | D PIN + OPRF | E Shamir + A | F1 Light's cloud |
|---|---|---|---|---|---|---|---|---|
| Setup on the LP3 | none | write 12 words | write words, then export on a computer after each new Contact | none | as A | choose a PIN | as A, then choose 3 Contacts | as A, plus link a cloud provider |
| Restore on the LP3 | none | type 12 words | upload a file, type the words | type a code on the new phone | as A | type the PIN | 2 helpers type a code | download, upload, type the words (no restore in LightOS yet) |
| Covers a lost phone | no | yes | to the last export | no | as A | yes | yes | yes |
| ChessFax keeps | nothing | 1 sealed blob, its size, when written | nothing | a sealed message for 48 h | as A, plus spent ids | as A, plus an OPRF record | as A, plus 3 sealed shares | nothing |
| ChessFax can read it | n/a | no | n/a | no | no | yes, by a PIN search | no | n/a |
| Protocol | none | v3.7 | none | v3.7 | v3.7 and credentials | v3.7 and an OPRF | v3.7 and shares | none |

## 4. Recommendation: A, carrying fax numbers only, fenced at every restore

Build A, with these changes to the sketch. Both reviews found the first draft's version unsafe, and
section 10 says how.

1. The blob holds what section 1 says a player cannot rebuild, and nothing else: the fax number, its
   mailbox key, and each Contact (its secret, name and invite counter). Seats, the rating note and
   History stay out (decisions 3 and 4). That keeps E6, V3 and v3.4 as they are, and it leaves no
   Seat that two phones can hold.
2. The words seal the backup and name its address. Nothing else derives from them. The fax number,
   its mailbox key and every Contact key stay random, made as today, and the blob carries them. A
   Contact key derived from the words would break protocol v3.2, which wants a fresh key pair per
   offer that is never used again. It would also let anyone with the words and a stored public key
   compute that Contact's secret.
3. Every restore makes new words. The restored phone writes to a new address under new words. The old
   phone, if it comes back, writes to the old address, which nobody reads and which expires. No two
   phones ever write one address, so the blob needs no merge and no version check between phones.
   The restore is offered only on a phone with no Contacts and no fax number, so nothing on the new
   phone has to merge with the blob either.
4. The 12th word is a check word. Eleven words are random (113.7 bits). The 12th is the SHA-256 of
   the first eleven word indices, taken modulo 1,296. A typo is then caught on the phone 1,295 times in
   1,296, and "nothing saved" at restore means the words are right and no blob exists.
5. The address changes every month. In month m, the write token is
   HKDF(seed, "backup write " + m) and the address is its SHA-256. The first write in a month also
   deletes the previous month's blob, with the previous month's token. A restore reads the current
   month, then each month before it, up to 12. So a long-lived pseudonym links at most two adjacent
   months, and only for someone who logs requests.
6. The phone writes the blob as a request of its own, padded to 16 KB, at a random time of day, at
   most once a day, whether or not anything changed. The address is in the body, never in the path.
   Every write is the same size. Cloudflare's record then shows that a phone keeps a backup, and
   nothing about when a Contact was made. A batched sync never carries the address.
7. The Relay keeps a mark for each Contact Invite id that a Game started through: a keyed hash of the
   id, for 400 days. `GET` on such an id answers `410 invite_redeemed` instead of
   `404 invite_not_found`. A restored phone reads id(n), id(n+1) and so on while the answer is 410,
   and stops at the first id that is open or unknown. Without the mark the counter cannot be found
   again: a redeemed id and a never-opened one both answer 404 today (protocol v2,
   "`GET /v2/contact-invites/{id}`"). The phones would then read different ids, and the Contact would
   stop working with no error.
8. ChessFax deletes a blob 365 days after its last write. Point-in-time recovery keeps it 30 days
   longer, and the privacy statement says so.
9. The feature sits behind the beta switch with fax numbers (PV79). With beta off, the phone sends no
   backup request.

### The sealed blob

```
seed     = the 11 random word indices as one base-1,296 number, 15 bytes big-endian
prk      = HKDF-Extract(salt = "chessfax-recovery-v1", ikm = seed)
key      = HKDF-Expand(prk, "backup key", 32)                 AES-256-GCM key
token(m) = HKDF-Expand(prk, "backup write " + m, 32)          m = "2026-12", the UTC month
addr(m)  = SHA-256(token(m))

blob     = nonce (12 random bytes, new for every write)
           || AES-256-GCM(key, nonce, plaintext,
                          aad = "chessfax-backup-v1" || addr(m))
plaintext = version 1, written day, generation (+1 per write),
            fax number, mailbox key pair, Contacts [secret, name, counter],
            zero padding to 16 KB
```

A random nonce per write is safe at one write a day. The associated data binds a blob to its
address, so ChessFax cannot serve one phone's blob at another address. The generation and the day
let a restore say "Saved on 12 December". They do not let a phone detect a rollback.

### What ChessFax runs

```
POST /v3/backup/put     { v, token, blob, deletePrevious?: token }   200 | 409 backup_full | 429
POST /v3/backup/get     { v, address }                               200 { blob, writtenDay } | 404
GET on a Contact Invite id that a Game started through               410 invite_redeemed
```

The store is a Durable Object class sharded by the address's first byte, so no object nears 1 GB.
Overwriting an existing blob is never refused, and neither is the monthly move, which deletes the
previous month's blob in the same request. A new address is limited to 2 per scrambled IP address
per day, and the store refuses new addresses once blobs fill 1 GB (about 61,000 blobs). A botnet can
reach that ceiling. New backups then fail, and every existing backup goes on being written. The
phone retries the next day, and Settings shows "Not saved yet".

### The flow on the LP3

```
Setup (beta on, once the player has a Contact or a fax number, and in Settings)

  Settings > Recovery words
      |
      v
  [intro]  -- SHOW WORDS -->  [12 words, numbered]  -- NEXT -->  [type words 3, 7 and 11]
                                                                      |
                                                                    DONE
                                                                      v
                                              phone writes the first backup now,
                                              then once a day at a random time

Restore (only on a phone with no Contacts and no fax number)

  Settings > Restore from words
      |
      v
  [word 1 of 12] ... [word 12 of 12]     each completes after its unique start
      |
      +-- check word fails --> "One of these words is wrong. Check them against your paper."
      v
  phone reads this month's address, then up to 12 months back
      |
      +-- nothing --> "Nothing is saved under these words. A copy lasts a year after its last save."
      v
  phone opens the blob, then reads each Contact's ids forward past 410
      |
      v
  "Could someone else have your old phone?"
      |                    |
      NO                  YES --> also make a new fax number
      v                    v
  new words are shown, and the player writes them down. The old words open nothing new.
```

Proposed copy, after a clarity-and-grace pass. It has no colons, says "exchange" (PV79) and names
ChessFax.

- Intro: "If you lose this phone, these 12 words bring back your fax numbers on a new one. Write
  them on paper and keep the paper safe. Anyone with the words can read your fax numbers."
- Words page: "Write these 12 words down in order."
- Check: "Type word 3." then words 7 and 11.
- Done: "Once a day, Chess saves your fax numbers to ChessFax, sealed with your words. ChessFax can't
  read them."
- Settings rows: "Recovery words · Saved today", or "Recovery words · Not saved yet"; "Show words";
  "Make new words"; "Restore from words" (only on a phone with none).
- Make new words: "Your fax numbers stay the same. New copies are sealed with the new words. Anyone
  who used the old words may already have read your fax numbers."
- Restore, a word wrong: "One of these words is wrong. Check them against your paper."
- Restore, nothing found: "Nothing is saved under these words. A copy lasts a year after its last
  save."
- Restore, done: "Your 7 fax numbers are back. Write down your new words."
- Stolen question: "Could someone else have your old phone? If so, Chess also makes a new fax
  number, and cards with your old number stop working."

Settings can show the words again. Hiding them would protect nothing, because the phone holds the key
and the write token for its daily write, and someone with the unlocked phone can use those directly.

The check asks for 3 words of 12. It catches a skipped page, not a misspelled word. The check word
catches those at restore. Typing all 12 back is the stronger check and costs about 45 more key
presses [estimate].

No storyboard comes with this note. The decisions in section 8 are about what the words protect and
what ChessFax holds, and screens would not make any of them clearer.

## 5. Threat model

Assets: Contact secrets and names, the fax number and its mailbox key, the blob, and the words. Under
the recommendation, Seats, notes and History are not in the blob, so the table does not list them.

| Adversary | 0 Nothing | A (recommended) | B1 File | B2 Phone to phone | D PIN + OPRF | E Shamir + A | F1 Light's cloud |
|---|---|---|---|---|---|---|---|
| Lost phone (owner) | loses everything | gets back the last daily backup | gets back the last export | no help | gets back the last backup | gets it back if 2 helpers answer | gets it back once Light has a restore |
| Someone with the unlocked phone | has everything on it | has everything on it, plus the key and write token. Until the owner restores, they can read, overwrite or delete the blob | has everything on it | has everything on it, and can move it to a phone of their own | as A | as A | as A |
| Thief of the words or PIN | n/a | reads every Contact secret. The owner's next "Make new words" or restore stops later reads. It does not take back what was read | as A, if they also have the file | n/a | as A, and a 6-digit PIN is easier to see or guess | needs 2 shares | as A, if they also reach the cloud account |
| ChessFax breached (storage and Worker secrets) | nothing to read | sealed blobs, their sizes and write days | nothing | nothing | every backup, after a PIN search | sealed blobs and shares | nothing |
| Malicious ChessFax operator | nothing | can withhold a blob, delete it, or serve an older one. Cannot read one or forge new content | nothing | can swap the keys during the exchange unless the three words are compared | can read every backup | as A | nothing |
| Cloudflare | requests in transit | as the operator. It also sees each write token in transit, so it can overwrite | nothing | as the operator | as the operator | as A | nothing |
| Subpoena of ChessFax | nothing | sealed blobs and their last-write days | nothing | nothing | every backup | as A | the cloud provider, not ChessFax |
| Curious Contact | nothing | nothing | nothing | nothing | nothing | one share shows nothing. Two who collude get everything | nothing |

C is left out of the table. It adds no protection to any row (section 3, C).

Three limits hold for every design:

- Nothing evicts someone who already holds a Contact secret. A Contact is two phones sharing a
  secret, with no server to revoke it. A player who thinks their Contacts were read can forget them and
  exchange fax numbers again. Re-keying a Contact in place would need a protocol request of its own,
  and this note does not propose one.
- The restored phone may find an open invite at a Contact's id(n) that the lost phone opened. It
  cannot tell. Chess starts a Contact Invite's Game only on its player's yes (CONTEXT.md "Contact
  Invite"), and the invite lapses after 48 hours.
- A rolled-back blob (an older one served at restore) restores fewer Contacts. The 410 mark still
  finds each counter.

## 6. How recovery meets fax numbers round 2, Seats and ratings

Fax numbers round 2. The R2 design note left one question open for the v3.3 mailbox unit. If a hello
is sealed with a key derived from the number alone, anyone who holds the number reads other people's
asks. Its proposed fix is for the owner's phone to post a public key at the mailbox, encrypted under
the number, so askers seal to that key. Recovery fits that fix. The mailbox key pair is random and
travels in the blob, so a restored phone still opens asks that arrived while the phone was lost, for
the 7 days an ask lasts. A new fax number after "YES, someone may have my phone" also means a new
mailbox key, so the thief's copy reads no new ask.

Seats (decision 3). Backing them up would save Games that last weeks. It also brings three costs: an
amendment to E6, a Seat that two phones hold if the old phone returns, and a merge with whatever the
new phone already has. Recommended later, if players ask.

Ratings, one person, one rating (decision 4). The note stays out of the blob, as v3.4 says, and a
restored phone starts with `"new"`. That is the same as losing the phone today. It also matches the
baseline that anyone can start over, and a player below 1500.00 gains from it exactly as they would by
throwing the note away (v3.4, "Starting over, and playing oneself").

If the note were in the blob, it would be current only if no Ticket, settle or renew happened since
the last daily write. A stale note can sometimes still move forward today. v3.4 answers a retry of
the same request with the stored answer, and a settle or renew request is the note alone. So a
restored phone could replay a settle or a renew and get the next note. It cannot replay a Ticket,
whose request carries the seat hash that the blob would not hold. None of this can fork a rating: two
copies of one note can be used once between them, and an older note is spent. It does show the Relay
that player's chain at that moment, and it makes a stale note from stolen words worth something.
Not recommended.

## 7. What each design costs to build

| | Protocol | Relay | Chess | Worker CPU per request | Relay storage |
|---|---|---|---|---|---|
| A | v3.7 (v3.3 is reserved for the mailbox): put, get, the 410 mark | a blob Durable Object class, the creation limit, the ceiling, the redeemed-id mark | 6 screens, HKDF and AES-GCM from the platform, the daily write, restore, the counter read | a SHA-256 and a SQLite write, under 1 ms [estimate] | 16 KB per phone, about 160 MB for 10,000 phones, and 32 bytes per Contact Game for 400 days |
| B1 | none | none | the capability, a Tool Manager page, export and import | none | none |
| B2 | an exchange, like an invite | small | 4 screens on two phones | none | a few KB for 48 hours |
| C | as A, plus credential issue and use | KVAC issue and verify | Bouncy Castle proofs (PR #80 section 10) | 81 to 118 ms (C3) | as A |
| D | as A, plus an OPRF round trip | one Durable Object per record, with an OPRF key and a counter | a PIN screen | about 1 ms [estimate] | as A |
| E | as A, plus share requests | small | a helper flow on two phones, share reissue | under 1 ms | as A, plus 3 shares per player |
| F1 | none | none | the capability, a backup folder | none | none |

[estimate] Chess's part of A is a few days of work, most of it the restore path and its tests. With
only Contacts and the fax number in the blob, the restore writes into an empty phone and merges
nothing.

The Relay's privacy statement gets a paragraph in the same PR that adds the blob store, as COMMON
rule 5 asks for ratings. Draft: "If you turn on beta features and set up recovery words, your phone
sends ChessFax a sealed copy of your fax numbers once a day. Only your words open it. ChessFax keeps
the copy and the day it was last written. It deletes the copy a year after that, and Cloudflare's
storage can restore it for 30 more days. ChessFax also keeps, for 400 days, a scrambled mark for each
fax-number invite that started a game, so that a restored phone finds its place."

## 8. Decisions for the owner

Each has a recommended default first.

1. Which design. A as section 4 changes it. Alternatives are the sketch as written, B1, D or F1.
   Revisit E once players have Contacts to ask, and move the blob to F1 if Light ships a restore.
2. What the words derive. The backup key and the monthly addresses only. The fax number, mailbox key
   and Contact keys stay random and travel in the blob. (The sketch derived all of them from the
   words.)
3. Seats of open Games in the blob. No, which keeps E6. (Yes saves Games that last weeks, and needs
   an E6 amendment, the two-phone case and a merge.)
4. The rating note in the blob. No, which keeps v3.4's text. A restore starts over at 1500.00.
5. Words. 11 random words and a check word, 113.7 bits. (12 random words give 124 bits and catch no
   typo.)
6. The 410 mark on redeemed Contact Invite ids, kept 400 days. Without it, a restore can break
   Contacts silently (section 4, item 7). The alternative is to write the blob whenever a counter
   moves, which ties a write to a Contact Game's start in time.
7. When to offer setup. With beta on, once the player has a Contact or a fax number, and always in
   Settings. Never at first launch.
8. After a restore, ask "Could someone else have your old phone?" once. YES also makes a new fax
   number. New words come with every restore either way.
9. Retention. 365 days after the last write. Point-in-time recovery adds 30.
10. Storage limits. 16 KB per blob, 2 new addresses per scrambled IP address per day, a 1 GB ceiling
   on new addresses, and overwrites and monthly moves never refused. A slot token earned by finished Games (section 3,
   C) is the next step if flooding happens.
11. B2, phone to phone, for upgrades. Later, as its own unit.
12. The privacy statement's words (section 7 has a draft).

## 9. Sources

- Decision log E6, V3, T1, PV79. CONTEXT.md "Contact", "Contact key", "Contact Invite", "Seat".
- chessfax/protocol v3.6: v2 "Contact Invite ids" and `GET /v2/contact-invites/{id}`, v3.2 "The
  contact secret", v3.4 "The note", "Using a note once", "Overdue", "Starting over, and playing
  oneself", "What the phone does with this (v3.4)".
- chessfax/relay `docs/privacy.md` (revised 2026-12-09).
- `docs/design/anonymous-ratings.md` on draft PR #80, sections 5.3, 5.4, 8, 9 and 10.
- Closed PR #76, "Backups" (PV53 to PV55 on its branch): light-sdk's backup has no restore.
- plan2 C3 report: Durable Object CPU on Workers Free, 2026-12-08 (light-chess#102).
- plan2 fax numbers spec, section 5, and the round 2 design note ("Where the bytes go", the open v3.3
  question).
- light-sdk v0.4.4: `allowed-dependencies.txt`, `LightToolMetadata.kt` (capabilities),
  `docs/tool_manager/README.md`.
- [Cloudflare Durable Objects limits][cf-limits] and [FAQ][cf-faq], read 2026-12-14.
- Signal's Secure Value Recovery and Juicebox's split PIN service, for D. Neither was read again for
  this note. D relies on one property of each as generally published: an enclave, or a split between
  operators, enforces the guess limit.

## 10. What the adversarial reviews changed

Two reviewers, on Opus and on Sonnet, read the first draft against the protocol and the sources.
They agreed on every point below, which is why the recommendation changed.

- The counter scan did not work. A redeemed Contact Invite id and a never-opened one both answer
  404. Added the 410 mark (section 4, item 7).
- The phone holds the write token, so a second phone could overwrite the blob. Every restore now
  makes new words and a new address (item 3). The first draft's reason for showing the words once
  was false, so Settings can show them again.
- The blob carried Seats, the note and History, which section 1 had already called rebuildable. They
  brought a merge, the two-phone Seat case and amendments to E6, V3 and v3.4. The blob now carries
  fax numbers only.
- The fixed address was a pseudonym for a year, sent beside syncs. The address now changes monthly,
  travels in the body, and goes in a request of its own.
- The seal had no nonce rule and no associated data. Section 4 specifies both.
- Storage flooding was dismissed. Section 4 now gives a creation limit, a ceiling and what the player
  sees.
- A stale note can move forward today through a replayed settle or renew (Opus). Section 6 says so.
- Closed PR #76 had found Light's backup with no restore. That is F1.
- The brief asked for every design against every threat. Section 3 now ends with a side-by-side table,
  and the threat table covers B2 and F1.

[cf-limits]: https://developers.cloudflare.com/durable-objects/platform/limits
[cf-faq]: https://developers.cloudflare.com/durable-objects/reference/faq
