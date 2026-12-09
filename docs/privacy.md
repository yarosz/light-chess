# Chess privacy

Approved by the maintainer, 2026-12-04, revised by them the same day and again on 2026-12-06.
Revised on 2026-12-09 for Beta features and Beta feedback (approved by the maintainer on 2026-12-09).
Revised on 2026-12-08 for fax numbers and on 2026-12-09 for ratings (approved by the maintainer on
2026-12-09). It covers Chess from 0.6.2 on and replaces the statement of 2026-09-28, which said nothing was shared.

Chess has no accounts. It doesn't ask for your name, email or phone number.

**Puzzles and Games against the computer** happen entirely on your phone. Chess never sends anything
about them anywhere.

**Online Games are public.** Chess will publish every finished online Game that has at least one
move, as early as the day after it ends, in a public log. A fingerprint of each day of the log is
also recorded on GitHub. Games started with Chess 0.6.2 or older (protocol 1) are never published,
even if you finish them on a newer version. A log entry shows:

- the moves and the result;
- the time control;
- which day of the Game each move was made (day 1, day 4, and so on);
- a scrambled form of the Game's ID, so either player can find their Game.

It never shows names, times of day, or which phones played. A Game appears in the log the day after
it ends, or up to 3 days later if a player ran out of time, so the log shows roughly when it was
played. Your opponent knows the moves and can find your Game in the log, and so can anyone they
tell. If you want a Game no one else can see, play a Puzzle, the computer, or a real board.

**How online Games work.** Online Games pass through a server, the relay, that the developer runs on
Cloudflare. The service is called ChessFax, at https://chessfax.com (earlier versions of Chess use
https://chess-relay.yarosz.com, the same relay). What the relay stores, what it does with your IP
address and what Cloudflare keeps are in ChessFax's privacy statement,
https://github.com/chessfax/relay/blob/main/docs/privacy.md.

**On your phone.** You can give your opponent a name in Chess, like "Morphy". It is saved only on
your phone and is never sent to the relay or to your opponent. For each online Game, Chess stores a
secret on your phone that proves which side it plays.

**Fax numbers (beta).** A fax number lets you invite someone you have played to a new Game later, with no account and no
code. After a Game from Find an opponent, either of you can ask to exchange fax numbers, and you exchange only
if you both agree. A Game started with a code exchanges them by itself, because playing again is what the
code is for.

To exchange, your two phones send each other a public key through the relay, and each works out the same
secret from the two keys. That secret never reaches the relay, and the relay can't work it out from
what passes through it. Your later invites go to addresses only your two phones can calculate, so
nothing the relay stores links them to the Game where you met, or to each other. The secret, and the
name you give the person, stay on your phone and are not copied to a backup. If you forget someone,
they are not told. Games with someone on your fax numbers are never rated.

Like any request, Chess's checks for invites come from your IP address. If ChessFax kept those
addresses, it could match the checks up. ChessFax's statement says which addresses it keeps.

**Beta features and Beta feedback.** Beta features are off unless you turn them on, by tapping the version number in About seven times.
Only your phone knows you did: the relay is not told.

With beta features on, Home shows a "Beta feedback" row. Before anything is sent, a page shows exactly
what will go: your words, the Chess version, and which beta features are on. Nothing leaves your phone
until you press SEND. The relay keeps your message, with the day it arrived, for 90 days, then deletes
it. It keeps nothing that could tell who sent it: no Game, no fax number, no name. Like every request,
feedback is rate-limited as ChessFax's statement describes.

**Ratings.** Games from Find an opponent are always rated, and ratings can't be turned off. Games started with a code,
or with someone on your fax numbers, are never rated. There is no account to keep your rating in, so Chess keeps it on your phone, in a **rating
note**: a small record the relay signs, so that no one can change it. Your rating note holds:

- your rating and how sure it is;
- how many rated Games you have played, and how many of them you lost on time after a refused move
  or by leaving;
- the day it was made and a random number;
- a code for each rated Game still open, which only the relay can read.

The relay keeps no account, and nothing that ties your rated Games together. During a Game, your
opponent sees your rating, how many rated Games you have played, and how many you lost on time that
way.

When a rated Game ends, the relay keeps its result, scrambled and locked, until Chess collects it into
your rating note. Chess does that soon after the Game ends, and always within 30 days. If the result
is never collected, the relay deletes it 211 days after the Game ended, because by then no rating note
that could take it is still valid. Nobody, not even the relay, can restore a rating note
you lose or delete: you start again at 1500.

Chess contacts the relay only while you have an online Game or someone on your fax numbers, or when you create or
enter a code or look for an opponent. While a Game waits on your opponent, it checks about once an hour, even when
Chess is closed.

Nothing is sold or used for ads or tracking. The relay's code is open source at
https://github.com/chessfax/relay.

Questions: open an issue at https://github.com/yarosz/light-chess/issues. To report a security
problem, use the private reporting form on the repository's Security tab.
