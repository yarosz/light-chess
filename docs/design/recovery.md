# Recovery: what a player gets back after losing their phone

Status: design note (2026-12-14). Nothing here is a ruling, and nothing is built. It changes no code,
protocol text or privacy wording. It compares six ways to recover a player's online state on a new
LP3, recommends one, and lists what the owner has to decide. The owner asked for it on 2026-12-14,
after the coordinator's recovery-phrase sketch: "sure, but I'd like to know if there's any other
designs that would work including kvac or others."

"[estimate]" marks a number nobody has measured. Every other number cites where it comes from.

Working words. "Recovery words" are the 12 words a player writes down. A "backup" is one sealed copy
of a phone's recoverable state. Neither is a CONTEXT.md term until something is built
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
| Puzzle progress, Player Rating, settings | `filesDir` | yes (LightOS has no restore) | no |

The cost of losing the phone keeps growing. Fax numbers round 2 adds a number players print on
cards (plan2 R2 design note, "The printable card"). A card is worth printing only if the number
outlives the phone. Recovery has to answer for the card first. Everything else in the table above
can be rebuilt by playing again.

## 2. What any design has to respect

- No accounts. ChessFax stores nothing that links two Games of one phone (protocol v3.4, "What the
  Relay can and cannot learn"). A backup must not become the first such link.
- "ChessFax never sees your fax numbers" (Fax numbers' note, PV79). A backup must not let ChessFax
  read Contacts.
- Workers Free. The C3 probe measured about 0.8 ms of CPU per P-256 point multiplication inside a
  Durable Object (118 ms for 148 multiplications, plan2 C3 report). Durable Objects on Free get 5 GB
  of storage per account and 1 GB per object ([Cloudflare limits][cf-limits], [FAQ][cf-faq]).
- The LP3 cannot scan a QR code. Chess excludes ML Kit and CameraX (T1).
- Light's allowlist at the SDK version Chess pins (light-sdk v0.4.4) has Bouncy Castle and ZXing's
  encoder. It has no `androidx.credentials` and no Play services. A Tool may declare one capability
  that moves files, `tool-manager-provider`. Chess declares none today.
- Typing on the LP3 is slow. Every word on the EFF short list 1 that Chess already ships for Log codes
  is unique after 3.7 letters on average, and no word is the start of another (measured over the
  1,296 words of `protocol/eff_short_wordlist_1.txt`). A picker that completes a word after its
  unique start makes 12 words about 45 key presses [estimate, from that average].
- One person, one rating is not enforced today, and nothing will enforce it. A player who throws a
  note away starts again at 1500.00 (v3.4, "Starting over, and playing oneself"). Recovery must not
  make anything worse than that. In particular it must not let a player fork one rating into two, or
  go back to the note from before a loss.

## 3. The six designs

### A. Recovery words and a sealed backup on ChessFax

This is the coordinator's sketch. The phone makes 12 words (124 bits). HKDF turns them into keys, and
the phone posts its state, sealed, at an address only the words can find.

```
                 12 recovery words (124 bits)
                            |
                 HKDF-SHA256, salt "chessfax-recovery-v1"
          +-----------------+-------------------+
          |                                     |
     "backup key"                        "backup write"
     AES-256-GCM key                      write token (32 bytes)
          |                                     |
          |                              SHA-256 = backup address
          v                                     v
   seal(Contacts, fax number,        ChessFax stores the sealed blob
        mailbox key, note, Seats,    at the address, padded to 64 KB
        History rows)                and replaced at most once a day
```

The sketch also derived the Contact key, fax number #n and the mailbox key from the words. Section 4
explains why the recommended version does not.

What the player does. At setup, the phone shows 12 words, the player writes them on paper, and the
phone asks for two of them back. At restore, on a new phone, the player types the 12 words and waits
for one download.

What ChessFax learns and keeps. It keeps one blob of 64 KB per phone at a random-looking address, the
day the blob last changed, and a size that never changes. It never holds the words or the backup key.
It sees the requests' addresses as it sees every request, and keeps none of them.

What it protects against. A lost phone, fully. Everything in the blob comes back. A breached ChessFax
learns nothing from the blobs, because each one is sealed under a 124-bit key. A subpoena gets the
same blobs.

What it does not protect against. A stolen phone still holds everything the backup holds, and no
design here can change that. Stolen words are a full copy of the backup for as long as a blob exists.
The
words are a master key, and the sketch gave them no reset.

### B. An export the player carries, with no server

Three ways to carry state from one LP3 to another without ChessFax storing it:

- B1, a file. Chess declares `tool-manager-provider`. The player opens Light's Tool Manager in a
  computer's browser and downloads a sealed file. To restore, they upload it to the new phone and
  type the 12 words that seal it.
- B2, phone to phone. The old phone shows a one-time code. The new phone enters it, the two phones
  agree a key through the Relay (a P-256 exchange, then both show the same three words to compare)
  and the old phone sends its state. This works only when the old phone is still in the player's hand.
  It covers an upgrade, not a loss.
- B3, a printed QR. Out. The LP3 cannot scan (T1), and printing from an LP3 needs another device.

What ChessFax learns. B1, nothing. B2, a one-time exchange of a sealed message, as for an Invite Code.

What it costs the player. B1 needs a computer, a cable or the same network, and the habit of
exporting again after every new Contact. A file from March holds no Contact made in April and a
rating note that was spent in March. B2 is cheap for the player but does nothing for a lost phone.

Where it fits. B2 is worth building later, for upgrades, whatever is chosen here. B1 is A without
the server, with A's master-key problem, plus a file that goes stale.

### C. KVAC: what keyed-verification anonymous credentials add

The brief names three possible uses. Each is checked against A.

- An anonymous backup slot, so that ChessFax can limit and expire backups without knowing whose they
  are. A needs no credential for this. ChessFax expires a blob a year after its last write without
  knowing whose it is. It limits blob creation by the scrambled address, as it already limits
  invites. A credential helps only if something scarce gates its issue. Nothing does. There are no
  accounts, so a slot credential would be issued per address, which is the limit A already has. One
  scarce thing exists (a finished Game), and issuing one slot token per finished rated Game is
  possible. That is a defence against storage flooding, which nobody has attempted. KVAC adds
  nothing here now.
- Carrying the hidden rating across a restore. The rating that is live is not a KVAC credential. It is
  v3.4's signed note, a bearer value that can be used once. A credential from PR #80 would behave
  the same way at restore. It changes at every use, so any copy older than the last use is spent.
  PR #80 section 8 already found the fix. The phone derives its secrets from a seed and reads the
  chain forward through the Relay's stored answers. That fix needs a seed, not KVAC, and the same fix
  works for v3.4 notes (section 6). KVAC adds nothing to recovery that the note does not have.
- Unlinkable restore. A restore reads one blob at one address. That address is linked to nothing but
  the phone that wrote it. Nothing in a restore links two Games, so there is nothing for a credential
  to hide.

What KVAC would add is a rating ChessFax cannot see (PR #80), and that is a separate question. If it
is ever built, it must answer to the same rules as the note. It must never restore an old copy as
current, and never let a restore fork one rating chain into two.

### D. A PIN, with ChessFax limiting guesses

Signal's Secure Value Recovery (SVR) lets a short PIN protect a backup key. The server runs an
oblivious function (an OPRF, or OPAQUE built on one) and refuses a record after a few wrong guesses,
so the server cannot test PINs itself. Signal makes that last part true by running the guess limit
inside SGX enclaves, which even Signal's operators cannot change.

On Cloudflare this would be one Durable Object per record, holding the OPRF key and a guess counter.
An OPRF answer costs about two point multiplications, under 2 ms of CPU [estimate, from C3's 0.8 ms
each]. It fits Free.

What it does not get on Cloudflare is the enclave. Workers offer none. So the OPRF key and the guess
counter are in ChessFax's own hands, and three parties can step past the limit:

- the operator, who can read the OPRF key and reset the counter;
- Cloudflare, which carries every request and keeps 30 days of point-in-time recovery for every
  Durable Object, so a counter can be rolled back;
- anyone who breaches the Worker's secrets.

Any of them can try all 1,000,000 six-digit PINs offline. At one point multiplication per guess and
C3's rate, that takes about 15 minutes
on one Worker, and less on a laptop [estimate]. D therefore moves the whole secret to ChessFax's
trust. It ends "ChessFax never sees your fax numbers": ChessFax could see them whenever it chose to.
A threshold OPRF across two operators that do not share a key would restore the guarantee (Juicebox
splits a PIN service this way). It needs a second operator, and there is none.

D is easier to type than A. It is much weaker against ChessFax, the one party A keeps out.

### E. Shamir shares held by Contacts

The phone splits the recovery seed into 3 shares and needs any 2 back (Shamir's scheme over the
seed). It sends one share to each of 3 Contacts, sealed with that Contact's secret, through a new
request at an id derived from the Contact, as a Contact Invite is.

To restore, the player asks 2 of those people, outside Chess, for help. The new phone shows a
one-time code. Each helper opens the Contact in Fax numbers, chooses to help, types the code, and
their phone sends its share, sealed to the new phone. The new phone joins the shares into the seed,
then downloads the backup from A.

E replaces the paper, not the server. It still needs A's backup, because shares recover a key and not
the Contacts themselves. What it changes:

- A curious Contact learns nothing from one share (Shamir's scheme hides the secret completely below
  the threshold). Two Contacts together get the seed, and with it the whole backup.
- Every helper learns who chose them, and when that player restores.
- Shares go stale. A helper who forgets the Contact, loses their own phone, or never sets up recovery
  takes the share with them. The phone has to notice and reissue shares.
- Most players have few Contacts today. A new player has none.

E costs the most to build of the six. It needs a share request, a helper flow on two phones, reissue
on
change, and recombination. E is a credible add-on to A for people who will not keep paper. It is not
a first step.

### F. Other designs checked

- Passkeys. Out. A passkey needs Android's Credential Manager (`androidx.credentials`) and a provider
  that syncs it, such as Google Password Manager through Play services. Neither is on Light's
  allowlist at v0.4.4. Chess also excludes Play services (T1). The LP3 has no browser for WebAuthn.
- Light's own backups. Light's SDK has planned backups through the Tool Manager (`canBeBackedUp`,
  light-sdk discussion #255, LEDGER "Later"), and they had not shipped as of light-sdk `main` on
  2026-12-14. If they ship, V3 still keeps secrets out of them, so they could carry Puzzle progress
  and History but no Contact, Seat or note. They complement A and do not replace it.
- Do nothing (E6 as it is). A lost phone loses everything in section 1's table. This is honest and
  free until round 2 prints cards. After round 2 it means a printed card stops working with the phone
  that made it.

## 4. Recommendation: A, with the words sealing the backup only

Build A, with four changes to the sketch.

1. The words seal the backup and name its address. Nothing else derives from them. The fax number,
   its mailbox key and every Contact key stay random, made as today and kept inside the backup. This
   removes the sketch's master-key problem for the common case. A player who still has their phone
   can choose "Make new words" at any time. The phone then seals the next backup under the new
   words at a new address and deletes the old blob with the old write token. Their fax number and
   Contacts do not change, and nobody has to reprint a card. The sketch's labels (fax number #n,
   CHANGE = n+1) would have made new words mean a new fax number. A Contact key derived from the
   words would also break protocol v3.2, which wants a fresh key pair per offer that is never used
   again, and would let anyone with the words and a stored public key compute that Contact's secret.
2. One blob per set of words, at a fixed address, padded to 64 KB, written at most once a day, at the
   first sync of the day, whether or not anything changed. A daily write that happens anyway shows
   nothing about when a Contact was made or a Game ended. A fixed address does let ChessFax count the
   days one anonymous phone was active. Rotating the address each month would hide that from someone
   who reads storage, and not from someone who sees requests, who sees the same IP address anyway.
   It does not earn its cost.
3. ChessFax deletes a blob 365 days after its last write. A player who loses their phone and waits
   longer than a year starts over.
4. The words are shown once, at setup. Settings never shows them again. "Make new words" replaces
   them. So someone who finds an unlocked phone cannot read the words and keep reading the backup
   after the owner restores.

### What goes in the backup

| Item | In the backup? | Why |
|---|---|---|
| Contacts: secret, name, Contact Invite counter, Origin | yes | The main thing a player cannot rebuild. |
| Fax number and mailbox key (round 2) | yes | A printed card keeps working. |
| Seats of open Games | recommended yes (owner decision 3) | A Correspondence Game lasts weeks. Amends E6. |
| Rating note | yes, used if still current | See section 6. |
| History of online Games, as Log codes, labels and Results | yes | The Public Log holds the Moves. |
| History of Games against the computer and in person | no | Practice, kept on the phone only. |
| The recovery words | never | They are the key. |

Seats and notes are bearer secrets, which is why V3 kept them out of Android backup. Android backup
copies files unsealed to wherever the device's backups go. Here the copy is sealed under a key that
only the player
holds, so that reason does not carry over. It is still a change to E6, so it is the owner's call.

### The flow on the LP3

```
Setup (offered once the player has a Contact or a fax number, and in Settings)

  Settings > Recovery words
      |
      v
  [intro]  -- SHOW WORDS -->  [12 words, numbered]  -- NEXT -->  [type word 4 and word 9]
                                                                       |
                                                                     DONE
                                                                       v
                                                    phone writes the first backup now,
                                                    then at most once a day

Restore (on a new phone, or after removing Chess)

  Settings > Restore from words
      |
      v
  [word 1 of 12] ... [word 12 of 12]   (each completes after its unique start)
      |
      v
  phone derives the address, reads the blob, opens it
      |
      +-- no blob --> "Chess found nothing saved under these words."
      |
      v
  phone merges: Contacts, fax number, Seats, note, History rows
      |
      v
  "Could someone else have your old phone?"  -- YES --> make new words
      |                                                and change your fax number
      NO
      v
  done. The first sync reads each Game and each Contact's next invite.
```

Proposed copy, after a clarity-and-grace pass. It has no colons, says "exchange" (PV79) and names
ChessFax.

- Intro: "If you lose this phone, these 12 words bring back your fax numbers and games on a new one.
  Write them on paper and keep the paper safe. Anyone with the words can read your fax numbers."
- Words page: "Write these 12 words down in order. Chess shows them only once."
- Check: "Type word 4." then "Type word 9."
- Done: "Once a day, Chess saves your fax numbers to ChessFax, sealed with your words. ChessFax can't
  read them."
- Settings row, set up: "Recovery words · Saved today". Rows: "Make new words", "Restore from words".
- Make new words: "Your fax numbers stay the same. The new words replace the old ones, which stop
  working."
- Restore, nothing found: "Chess found nothing saved under these words. Check them and try again."
- Restore, done: "Your 7 fax numbers and 2 games are back."
- Stolen question: "Could someone else have your old phone? If so, Chess makes new words and a new fax
  number, and cards with your old number stop working."

No storyboard comes with this note. The decisions in section 8 are about what the words protect and
what ChessFax holds. Screens would not make any of them clearer.

## 5. Threat model

Assets: Contact secrets and names, the fax number and mailbox key, Seats, the rating note, History
rows, and the recovery words themselves.

| Adversary | 0. Nothing | A. Words + ChessFax (recommended) | B1. File | D. PIN + OPRF | E. Shamir + A |
|---|---|---|---|---|---|
| Lost phone (owner) | loses everything | gets back the last daily backup | gets back the last export | gets back the last backup | gets back the backup if 2 helpers answer |
| Finder or thief of an unlocked phone | has everything on it | has everything on it. The owner can restore, answer YES and change the fax number. The thief keeps the Contacts it read | same as A | same as A | same as A |
| Thief of the words or the PIN | n/a | reads the backup and can play as the player until the player makes new words. Then it keeps the copy it read | same as A, if it also has the file | same as A, and a 6-digit PIN is easier to see or guess | needs 2 shares and not the words |
| ChessFax breached (storage and Worker secrets) | nothing to read | sealed blobs, sizes fixed, days written | nothing | every backup, after an offline PIN search | sealed blobs and sealed shares |
| Malicious ChessFax operator | nothing | can withhold or roll back a blob. Cannot read or change one (AES-GCM) | nothing | can read every backup | as A |
| Cloudflare | addresses in transit | as A's operator, plus the IP address of each write in transit | nothing | as D's operator | as A |
| Subpoena of ChessFax | nothing | sealed blobs and their last-write days | nothing | every backup | as A |
| Curious Contact | nothing | nothing | nothing | nothing | 1 share, which shows nothing. 2 who collude get everything |
| Network observer (TLS) | timing | a daily request of fixed size | nothing | timing | timing |

Two limits apply to every design:

- Nothing can evict a thief who already holds a Contact secret. A Contact is two phones sharing a
  secret, with no server to revoke it. A player who thinks their Contacts were read can forget a
  Contact and exchange fax numbers again. Re-keying a Contact in place would need its own protocol
  request and is not proposed.
- After a restore, the old phone can come back. Two phones holding one Seat can each send an entry
  for it. The Relay stores whichever arrives first. The other phone's Pending Entry no longer fits
  the Game and is rolled back, as today. How Chess shows a Move by its own side that it did not make
  has not been tried. The restore unit needs a test for it.

## 6. How recovery meets fax numbers round 2 and ratings

Fax numbers round 2. The R2 design note left one question open for the v3.3 mailbox unit. If a hello
is sealed with a key derived from the number alone, anyone who holds the number reads other people's
asks. Its proposed fix is for the owner's phone to post a public key at the mailbox, encrypted under
the number, so that askers seal to that key. Recovery fits that fix. The mailbox key pair is random
and lives in the backup, so a restored phone still opens asks that arrived while the phone was lost,
for the 7 days an ask lasts. If the mailbox key came from the number alone, recovery would not be
needed for it, and the leak above would remain. Recovery is therefore a reason to take R2's fix.

The Contact Invite counter moves when a Game starts through the invite. A backup up to a day old can
hold a counter that is behind. A restored phone reads id(n) and the next few ids, as it reads id(n)
today, until it finds no open invite.

Ratings, one person, one rating. The note is used once. Every use answers the next note, and a used
note gets `409 note_spent` (v3.4, "Using a note once"). So the note in a backup is current only if no
Ticket, settle or renew happened since the last daily write. Most days that holds [estimate]. When it
does not hold, the restored phone gets `note_spent`, and v3.4 already says what follows. The phone
starts over with `"new"` and tells the player.

- A restore cannot fork one rating. Two phones with the same note can use it once between them.
- A restore cannot undo a loss. An older note is spent.
- A restore cannot hold back a result past 30 days. Overdue still applies (v3.4, "Overdue").

Carrying the note when it is stale would need a new request. The Relay keeps every used note's
answer until the note's `day` + 181. A request that returned the next note in the chain would let a
restored phone read forward, as PR #80 section 8 proposes for KVAC. It would also show the Relay that
player's chain of rated Games at that moment. It is not recommended now (decision 6). Starting over
is free, and a player who restores after a rated Game loses one provisional period.

v3.4 says the phone keeps the note "out of every backup". The recommended backup includes the note, so
that sentence changes with the protocol unit that adds backups.

## 7. What each design costs to build

| | Protocol | Relay | Chess | Worker CPU per request | Relay storage |
|---|---|---|---|---|---|
| A | v3.7 (v3.3 is reserved for the mailbox): put, get and delete a blob | a Durable Object class for blobs, sharded by the address's first byte so no object nears 1 GB, plus a rate limit by scrambled address and a total storage ceiling | 6 screens, HKDF and AES-GCM from the platform, the daily write, the restore merge, the invite counter scan | a SHA-256 and a SQLite write, under 1 ms [estimate] | 64 KB per phone. 10,000 phones use 640 MB of the 5 GB |
| B1 | none | none | the capability, a Tool Manager page, export and import screens | none | none |
| B2 | a one-time exchange, like an invite | small | 4 screens on two phones | none | a few KB for 48 hours |
| C | as A, plus credential issue and use | KVAC issue and verify | Bouncy Castle proofs (PR #80 section 10) | 81 to 118 ms (C3) | as A |
| D | as A, plus an OPRF round trip | one Durable Object per record with an OPRF key and a counter | a PIN screen | 1 to 2 ms [estimate] | as A |
| E | as A, plus share requests | small | a helper flow on two phones, share reissue | under 1 ms | 3 shares per player |

[estimate] Chess's part of A is the largest piece of work. The restore merge has to put Contacts,
Seats, the note and History into the files the phone already has, and it touches the same files as
the background sync.

The Relay's privacy statement gets a paragraph in the same PR that adds the blob store
(COMMON rule 5's pattern). Draft: "If you set up recovery words, your phone sends ChessFax a sealed
copy of your fax numbers and games once a day. Only your words open it. ChessFax keeps the copy and
the day it was last written, and deletes it a year after that."

## 8. Decisions for the owner

Each has a recommended default first.

1. Which design. A, with the words sealing the backup only (section 4). Alternatives: the sketch
   as written, B1 or D. Revisit E once players have Contacts to ask.
2. What the words derive. The backup key and address only. The fax number, mailbox key and Contact
   keys stay random and are carried in the backup. (The sketch derived all of them from the words.)
3. Seats of open Games in the backup. Yes, which amends E6 and the backup clause of V3. (No keeps
   E6: Games end Lost on time with the phone.)
4. The rating note in the backup. Yes, used if still current, starting over at 1500.00 if spent.
   (No keeps v3.4's text as it is and always starts over.)
5. Word count. 12 words, 124 bits. (10 words give 103 bits, still out of reach of a search, and cost
   about 7 fewer key presses [estimate, from the 3.7-letter average].)
6. Reading a spent note forward. Not now. Starting over is free and shows ChessFax nothing.
7. When to offer setup. Once the player has a Contact or a fax number, and always in Settings. Never
   at first launch.
8. After a restore, ask "Could someone else have your old phone?" once. YES makes new words and a new
   fax number.
9. Retention. 365 days after the last write.
10. B2, phone to phone, for upgrades. Later, as its own unit.
11. The privacy statement's words (section 7 has a draft).

## 9. Sources

- Decision log E6, V3, T1, PV79. CONTEXT.md "Contact", "Contact key", "Seat".
- chessfax/protocol v3.6: v3.2 "The contact secret", v3.4 "The note", "Using a note once",
  "Overdue", "Starting over, and playing oneself", "What the phone does with this (v3.4)".
- chessfax/relay `docs/privacy.md` (revised 2026-12-09).
- `docs/design/anonymous-ratings.md` on draft PR #80, sections 5.3, 5.4, 8, 9 and 10.
- plan2 C3 report: Durable Object CPU on Workers Free, 2026-12-08 (light-chess#102).
- plan2 fax numbers spec, section 5, and the round 2 design note ("Where the bytes go", the open v3.3
  question).
- light-sdk v0.4.4: `allowed-dependencies.txt`, `LightToolMetadata.kt` (capabilities),
  `docs/tool_manager/README.md`.
- [Cloudflare Durable Objects limits][cf-limits] and [FAQ][cf-faq], read 2026-12-14.
- Signal, "Secure Value Recovery" (SVR2/SVR3), and Juicebox's distributed PIN protocol, for D's
  comparison. Neither was read again for this note. Their claims here are the published designs as
  generally described. An enclave or a split between operators enforces the guess limit.

[cf-limits]: https://developers.cloudflare.com/durable-objects/platform/limits
[cf-faq]: https://developers.cloudflare.com/durable-objects/reference/faq
