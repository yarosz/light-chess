# Battery cost of the background sync: measurement plan

What the background sync (decision log W7, PV52) costs in battery on a Light Phone III, with it running
against it not running, on the same phone under the same conditions, on the build players get: Light's
signed Chess 0.7.7 (versionCode 19), production Relay. Nothing here has run yet. No person is needed: `scripts/battery-run.sh` starts and ends every window, a USB hub port switched by uhubctl
stands in for the cable, and adb reaches the phone over wireless debugging (see "The rig"). It runs once
the main coordinator has merged this plan and says go, and the LP3 lease is free.

The method follows the lp3 plugin's `lp3-measure` skill: a non-debuggable build on the LP3, never the
emulator, every poll with a deadline, settings saved before and restored after, and a flat result
explained before it is trusted.

## What runs in the background

All of it is in `tool/src/main/kotlin/com/yarosz/chess/FriendOwner.kt` and `Notifications.kt`.

- Two LightWork jobs (WorkManager underneath, so JobScheduler on the phone):
  - `friend-sync` (`FriendJobs.PERIODIC`), periodic. `LightSyncJobs.periodic` enqueues it with
    `LightWork.enqueuePeriodic` (unique work, `ExistingPeriodicWorkPolicy.UPDATE`) or cancels it. No
    constraints are set: no network or battery requirement, so the job runs on schedule even without a
    network and simply fails its requests.
  - `friend-send` (`FriendJobs.SEND`), one-off, only after the user's own action left something unsent.
    It does not run in this test.
- The body of both is `FriendOwner.syncNow`, which calls `Correspondence.syncAll`: sends anything
  queued, then reads every Game that can change, five per `/v3/sync` request, plus the open Ticket.
  Then `NotificationCenter.record` and `show` post or cancel the one notification. Nothing is sent when
  `Correspondence.hasWork` is false.
- How often (`NotificationRules.cadence`, the adaptive cadence, owner 2026-12-03): the fastest any of
  these asks for, or no job at all when none does.
  - An open Ticket (Find an opponent) asks for 15 minutes (`NotificationRules.FASTEST`, LightWork's
    minimum) for as long as it waits, up to the Ticket's 7 days.
  - A Game waiting on the opponent asks by how long ago the opponent last did something
    (`NotificationRules.interval`): under 1 hour, 15 minutes; under 6 hours, 30 minutes; under 24 hours,
    1 hour; after that, 3 hours.
  - With Deadline Reminders on, a Game on the user's Move asks by how soon its next reminder falls, on
    the same scale.
- With no online Game and no Ticket, `schedule` cancels `friend-sync`: the Tool schedules nothing.
- LightOS disables Doze (PLATFORM.md, "Background work"), so Doze can't defer the job. App Standby
  Buckets still apply, so the plan records the bucket (below).

## The arms (owner, 2026-12-09: option (e))

The worst case a user can hold is an open Ticket, a sync every 15 minutes. On production a Ticket can
pair with a real player, who would get a Game against a phone that never moves. So this run opens no
Ticket and plays nothing. It measures the hourly cadence and computes the 15-minute case from it.

- ON: one pending friend code (an Invite Code), made through Chess's UI, aged 6 h 30 min to 24 h in
  every ON window. In 0.7.7, `NotificationRules.cadence` (`Notifications.kt:264` at tag `v0.7.7`) counts
  an open invite as a Game waiting on the opponent (`CorrespondenceGame.kt:151`) and asks
  `interval(now - lastHeard)` for it (`:268`). For an invite, `lastHeard` is when the code was made
  (`:289`: the code's expiry less 48 h, `:283`). `interval` (`:275`) is 15 min under 1 h, 30 min under
  6 h, 1 h under 24 h, and 3 h after. So from 6 h to 24 h old the code holds the hourly cadence. ON
  starts at 6 h 30 min, not 6 h: the job moves from 30 min to 1 h only at the first sync after the 6 h
  mark, at most 30 min later.
- OFF: no code of the run's, no Ticket, no Game of the run's. The owner's own Games stay as they are and
  are never opened. One waiting on its opponent for more than 24 h asks for 3 h, in both arms.
  JobScheduler must show no Chess job, or only one whose minimum latency is over 70 min ("idle").
- Nothing is played. The code is never given to anyone, so nobody can join it, and a code nobody joins
  makes no Game and puts nothing in the Public Log.

A code lasts 48 h and the run is longer, and OFF windows need no code. So the run makes one code per ON
block and cancels it before the next OFF window:

| Code | Made | ON windows | Its age in them | Cancelled |
| --- | --- | --- | --- | --- |
| First | When w1 is prepared, before its charge | w1 | about 6 h 30 min to 10 h 30 min | Before w2 |
| Second | When w4 is prepared, right after w3 | w4, w5 | w4 about 6 h 30 min to 10 h 30 min; w5 about 13 h to 17 h, after a recharge of about 2 h | Before w6 |

The script checks the age itself rather than trusting this table. Before each ON window it cancels the
code and makes a new one when the code is older than 24 h less the window and 4 h of recharge margin
(16 h for a 4 h window). At the start it voids the window rather than run past 24 h. A void ON window or
a slow recharge then costs a new code and another 6 h 30 min of waiting, never a wrong arm. Waiting on
the codes' age adds about 13 h: the run takes about 45 to 50 h.

The ON-OFF gap is about a quarter of the 15-minute case's (4 syncs in a 4 h window against 16), and it
may fall in the noise. "Below detection" under "How to compute the answer" says what the report then
says.

## The build

Light's signed Chess 0.7.7 (versionCode 19), installed from the Tool Library by the owner, beta on. Its
Relay is production. Chess is never uninstalled and its data never cleared: the owner's Games live in
it. The script refuses any other versionCode and a debuggable build. Nothing is compiled for this run.

## Conditions held the same in every window

| What | How it is held | Recorded by |
| --- | --- | --- |
| Phone | The same LP3 for every window | `getprop ro.serialno`, kept out of the repo |
| Power | Off for the window, by uhubctl on the hub port, the cable never moved | `dumpsys battery` `USB powered: false`, `status: 3` at the start (`battery-unplugged.txt`) |
| Wireless debugging | On, held by the ADB Keeper app ("Keep on"), in both arms; `adb disconnect` at the start of the window | `global:adb_wifi_enabled` = 1; `adb-auto-connect.txt` once per run; minutes back on adb per window in `adb-seen.txt` |
| Build | Light's signed 0.7.7, as installed; never reinstalled or cleared | `dumpsys package` `versionCode` = 19, `pkgFlags` without DEBUGGABLE |
| Arm | ON: the run's code, 6 h 30 min to 24 h old; OFF: no code of the run's | `code-age.txt` per ON window; `jobs-start.txt` and `jobs.txt` |
| The owner's Games | As found: never opened, played or cancelled | Chess's jobs in `jobs-start.txt`; Chess job runs per window |
| Screen | Off for the whole window: `KEYCODE_SLEEP` at the start | batterystats "Screen on" time, must be ~0 |
| Brightness | Unchanged; the screen is off anyway | `system:screen_brightness`, `system:screen_brightness_mode` |
| Wi-Fi | On, the same network, the phone in the same place | `global:wifi_on`, `dumpsys wifi \| grep -m1 'mWifiInfo'` |
| Cellular | The same SIM and state as found | `global:airplane_mode_on`, `global:mobile_data`, `dumpsys telephony.registry \| grep -m1 mServiceState` |
| Bluetooth | As found | `global:bluetooth_on` |
| Other Tools | The same set installed, none opened during the run | `pm list packages -3`, other packages' jobs in `dumpsys jobscheduler` |
| Duration | 4 h on battery per window | batterystats "Time on battery" |
| Charge window | Every window starts at 100 %, after 30 min more on the charger | `dumpsys battery` level and `Charge counter` |
| Temperature | Room temperature, the phone face up on the same desk | `dumpsys battery` temperature, start and end |
| Order | ON, OFF, OFF, ON, ON, OFF, so drift over two days falls on both arms | the window log |
| Standby bucket | Not forced; the real one is recorded | `am get-standby-bucket com.yarosz.chess` |

Three windows per arm, six in all: about 24 h on battery plus the recharges (up to about 2 h each, from
roughly 90 % to 100 % and 30 min more) and the codes' ageing, so 45 to 50 h of phone time. Three samples per arm is fewer than `lp3-measure`'s n >= 10 for timings: a battery window is
hours, not milliseconds. The noise floor below is what keeps n = 3 honest.

## The rig

- Power: the LP3's cable goes to a port of a USB hub on the second Mac, which `uhubctl` can switch.
  `uhubctl -l <hub> -p <port> -a off` cuts the port: the phone reports `USB powered: false`, status 3
  (discharging). `-a on` gives `USB powered: true`, status 2 (charging). The script reaches it with
  `ssh <the second Mac> uhubctl ...`.
- adb: wireless debugging, kept on by the ADB Keeper app ("Keep on"). Only this Mac reaches the phone
  that way, so adb runs here and uhubctl runs there. The port can change, so the script finds the
  address, `<ip:port>`, again every time it connects, in this order: the wireless transport the adb
  server already has attached whose `ro.serialno` is the phone's (exactly one); else
  `adb mdns services` (the phone's `_adb-tls-connect` service), which on this Mac lists the phone only
  some of the time (adb 36's Openscreen, 2026-12-09); else macOS's `dns-sd` (browse for exactly one
  `adb-<serial>-` instance, resolve it, look up its IPv4), each call stopped after 3 s.
- Each window starts with `adb disconnect <ip:port>`, so this Mac's adb holds no connection to the
  phone. But recent adb servers attach a paired device that advertises `_adb-tls-connect` again by
  themselves (mDNS auto-connect, on by default), and the server here is shared, so it is never
  restarted with that turned off (`adb kill-server` is out, AGENTS.md). So the script measures it
  instead of fighting it:
  - Once per run, before the first window, it disconnects and watches `adb devices` for 5 min, and
    writes the answer to `adb-auto-connect.txt` ("yes, after N s" or "no"). That first check on the
    phone settles whether the rule below matters.
  - During every window it checks `adb devices` once a minute and appends a line to `adb-seen.txt`
    while the phone is attached. It does not disconnect again: a disconnect a minute would cost a TLS
    handshake a minute. With auto-connect on, the phone is attached for nearly all of every window in
    both arms, a shared condition like ADB Keeper's; with it off, it stays detached.
  - A window whose `adb-seen.txt` count differs from the run's other windows by more than 30 is void
    when the windows are read (below): the condition was not held the same.
- Screen: `adb shell input keyevent KEYCODE_SLEEP` at the start, `KEYCODE_WAKEUP` before any tap.
  Both are idempotent, unlike `KEYCODE_POWER`, which toggles.
- A cost both arms share: with wireless debugging on, adbd keeps its listening socket and the Wi-Fi
  stays associated, ADB Keeper runs its own keep-on work, and an auto-connected adb session may hold
  the radio. Both are the same in ON and OFF, so they
  drop out of `E = ON - OFF` but sit inside both arms' absolute numbers. A real user has neither, so the
  absolute mAh per hour is an upper bound for an idle LP3; only the difference is this plan's answer.

## The lease

- The whole run holds the LP3 lease (umbrella PLATFORM.md), with a real `until`, never `open`. Announce
  it to the other sessions first, then take it for the first window:
  `LP3_SERIAL=<serial> lp3-lease.sh take "<holder>" "battery run: 6 windows of 4 h, phone powered by script" 600`.
- `lp3-lease.sh` takes at most 1440 minutes, and the run is 45 to 50 h, so the script renews the lease
  for 600 minutes every 30 min while it waits (on the charge, on a code's age, on OFF going idle), right
  before each window starts, and after each window's dumps. The longest stretch between renewals is a
  4 h window plus a 30 min reconnect. A stalled run lets the lease lapse within 10 h instead of holding
  the phone for days.
- The script releases the lease after the sixth window. Then say "LP3 free", and that Chess was left
  as found, with no code of the run's open.
- Settings are only read, not changed. If one has to change (to match an earlier window), save it
  first with `lp3-settings.sh <serial> save <file> <keys>` and restore it at the end.

## What to log

One folder per run outside the repo, one subfolder per window (`w1-on`, `w2-off`, ...). Each holds
the files the commands below write. Nothing from them goes into the repo or a PR but the computed table.

## Exact commands

Set once per run. `S` is the phone's serial, `A` its wireless debugging address from mDNS (found again
whenever adb lost it), `UID` Chess's app id as batterystats prints it.

```sh
S=<serial>; P=com.yarosz.chess; RUN=<run folder>
A=$(adb mdns services | awk -v s="adb-$S" 'index($1, s) == 1 && $2 ~ /_adb-tls-connect/ { print $3; exit }')
adb connect "$A"
a() { adb -s "$A" "$@"; }
UIDN=$(a shell dumpsys package $P | sed -n 's/.*userId=\([0-9]*\).*/\1/p' | head -1)
UID=u0a$((UIDN - 10000))
```

### 0. Preflight, once (every line must pass)

```sh
a shell dumpsys battery | grep -E 'Charge counter|level|temperature'    # pass: a Charge counter line (µAh)
a shell dumpsys batterystats | grep -m1 'Capacity:'                      # pass: a capacity in mAh
a shell dumpsys deviceidle | grep -E 'mLightEnabled|mDeepEnabled'       # expect both false (PLATFORM.md)
a shell dumpsys package $P | grep -E 'versionCode|pkgFlags'              # pass: versionCode=19, no DEBUGGABLE
a shell dumpsys jobscheduler > "$RUN/jobs-found.txt"                     # the owner's Games' own cadence, as found
a shell pm list packages -3 > "$RUN/packages.txt"
```

Without a Charge counter line, batterystats falls back to whole percent, so one step is 1 % of
capacity. Then the windows are 8 h instead of 4 h (`BATTERY_WINDOW_S=28800`), and the report says so.

The owner has already been through Chess's one-time Play online notice and Notifications page, and
leaves Chess on its Home page before the run. The run grants and changes nothing in Chess. Play online needs a free slot (fewer than five), or Create code is
not offered and the script stops. Then check that the hub port switches the phone:

```sh
ssh <the second Mac> uhubctl -l <hub> -p <port> -a off; a shell dumpsys battery | grep -E 'USB powered|status'   # false, 3
ssh <the second Mac> uhubctl -l <hub> -p <port> -a on;  a shell dumpsys battery | grep -E 'USB powered|status'   # true, 2
```

### 1 to 3. The windows: `scripts/battery-run.sh`

```sh
BATTERY_SSH=<the second Mac> BATTERY_HUB=<hub> BATTERY_PORT=<port> BATTERY_UHUBCTL=<uhubctl's full path there> \
BATTERY_LEASE_HOLDER="<holder>" LP3_LEASE_SH=<lp3 plugin>/skills/lp3-device/scripts/lp3-lease.sh \
  scripts/battery-run.sh <serial> "$RUN"
```

ssh runs a non-interactive shell on the second Mac, whose PATH may not hold Homebrew's `uhubctl`; give
its full path rather than changing that Mac's shell setup, which other sessions share. The script checks
`uhubctl -l <hub>` once before anything else. Every stop is logged in `log.txt` (`stop: <why>`, then
`stopped: status <n>`), and leaves the phone powered.

Run it from a shell that outlives the session (a Rex tab or `nohup`): it takes 45 to 50 h.
`scripts/battery-test.sh` checks it against a fake adb, ssh, `mise run ui` and lease (CI runs it).

Preflight, once per start: power on, find the phone by mDNS and connect, check it is a TLP301 with Chess
at versionCode 19 and not debuggable, renew the lease, and on the first start only, the 5 min auto-connect check
(see "The rig"). Then for each window in the order ON OFF OFF ON ON OFF
(folders `w1-on` to `w6-off` under `$RUN`):

1. Power on and the arm: uhubctl `on`, reconnect, wait for `USB powered: true`. Then every step in
   Chess is page-checked. The script reads the screen (`mise run ui`), confirms the page by its title,
   and taps only an element whose text or spoken label equals the label exactly, at its coordinates.
   `mise run ui tap <label>` is never used: it matches a substring and could open one of the owner's
   Games (a row saying "Game cancelled" contains "cancel"). If the page or the element is not the
   expected one, the script stops, or for a cancel reports the code still open.
   - Home first: `KEYCODE_WAKEUP`, open Chess, then system back until the page is Chess's Home (title
     "Chess", no back arrow), at most 8 times. Chess reopens on its last page, so the plan asks the
     owner to leave Chess on Home before the run. If it opens elsewhere, the script taps nothing there,
     only presses back, and logs the page. It always leaves Chess on Home, so later opens land there.
   - ON, when there is no code or it is too old (above): Home, Play online (the row), CODE (the
     corner, on "Play online"), Create code (the row, on "Share or enter a code"), CREATE CODE (the
     bar, on "New game"). The code is read from its own invite page only (title "Invite", the note
     "Tell your friend this code. It works once, for 48 hours."), never from Play online, which lists
     the owner's codes too. It goes in `code.txt` with the time it was made.
   - OFF, when there is a code: Home, Play online, the code's own row (its text is the code, then
     " · " and its state), CANCEL on the invite page showing this code, CANCEL again once that page says
     "Tap again to cancel". Done when Play online no longer lists the code. Then JobScheduler must go
     idle within 6 h (the owner's Games may ask faster for a while after their opponent moves), or the
     script stops.
   - Fax numbers on (FAX # in place of CODE on Play online, PV79, not in 0.7.7): the script stops and
     says so.

   Rehearsed on the Chess emulator against staging with a debug build (2026-12-09), with a code made
   by hand standing in for the owner's: `scripts/battery-run.sh --rehearse <serial> <folder>` (which refuses
   anything but an emulator, `ro.kernel.qemu` = 1, with a debuggable Chess: it skips the lease, and on
   the LP3 it would make a production code) made a code and cancelled it (Play online 1 of 5, 2 of 5, 1 of 5), leaving the other code listed. With `hold`,
   killing the script after the code was made ran the trap, which cancelled the code and left Chess on
   Home with no Game.
2. Charge to level 100 (deadline 6 h). For ON, wait until the code is 6 h 30 min old. Then 30 min more
   on the charger, and the arm in JobScheduler. WorkManager registers `friend-sync` as a one-off job it
   enqueues again each period (seen on the emulator, 2026-12-09), so the script reads the shortest
   `Minimum latency` of Chess's `JOB` lines: up to 20 min is "fast", up to 70 min "periodic", longer or
   none "idle". ON needs "periodic". An hourly job reads about 60 min, or less when it was moved from
   30 min to 1 h mid-period. OFF needs "idle". Otherwise the script stops before the window, with the
   phone charging. For ON, `code-age.txt` records the code's age at the start. A code that would pass
   24 h during the window voids the window instead.
3. Start: `battery-start.txt`, `settings.txt` (brightness, Wi-Fi, Bluetooth, airplane mode, mobile data,
   `adb_wifi_enabled`), `bucket-start.txt`, `jobs-start.txt`, then `dumpsys batterystats --reset`.
   uhubctl `off`; the window starts when `USB powered: false` (within 60 s, or power goes back on and
   the script stops). `start.txt`, `battery-unplugged.txt`, `KEYCODE_SLEEP`, `adb disconnect`.
4. Wait 4 h, counting the minutes the phone is on adb (above).
5. End: uhubctl `on` at once, `end.txt`. batterystats stops counting discharge at the plug, so the
   reconnect's delay costs nothing. Reconnect: mDNS again (the port may have changed), `adb connect`,
   every minute until 30 min after power on.
   - A failed reconnect: the window gets `void` ("no adb within 30 min"), the script stops, and the
     phone stays on the charger and the lease lapses at its `until`. Rerun the same command once the
     phone is back on adb (re-enable wireless debugging or ADB Keeper if they dropped): the run
     resumes.
6. Dumps: `batterystats.txt`, `checkin.txt`, `battery-end.txt`, `jobs.txt`, `bucket-end.txt`. Renew
   the lease. `done`.

On any stop (a die, Ctrl-C, a lost lease), a trap powers the phone on, reconnects if it can, and cancels
the code through the same taps. If the phone is not on adb, it prints the code and says it is still
open; it expires 48 h after it was made, and nobody has it. The code is never left open at the end:
the last window is OFF.

Rerunning the script resumes: a window with `done` and no `void` is skipped; an unfinished or void
window is moved to `w<n>-<arm>.void-<k>` and run again from step 1, at most three times, then the
script stops. A window found void when it is read (step 4 below) is rerun the same way: write the reason
into its `void` file and run the command again. The script exits 0 after six good windows, 1 on any
stop, and never leaves the phone unpowered when it stops (except a failed uhubctl `on`, which it
reports).

### 4. Read each window

From `batterystats.txt`, "Statistics since last charge":

```sh
grep -E 'Time on battery:|Screen on:|Discharge:|Screen off discharge:' "$W/batterystats.txt"
grep -m1 'Capacity:' "$W/batterystats.txt"
grep -A40 "^  $UID:" "$W/batterystats.txt" | grep -E 'Job |Jobs|Wifi network|Mobile network|Wake lock|Total cpu'
grep -E "UID $UID:" "$W/batterystats.txt"                                  # the power model's estimate for Chess
```

Confirm these line formats on the first window before parsing them in bulk: batterystats' text
changes between Android releases.

Per window, the row of the table:

| Window | Arm | Hours on battery | Screen-off discharge (mAh) | mAh per hour | % of capacity per day | Chess job runs | Chess Wi-Fi bytes | Chess estimate (mAh) | Bucket | Temp start/end |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |

`% of capacity per day = mAh per hour × 24 / capacity × 100`.

A window is void, and run again, when the screen was on for more than a minute, its minutes on adb
(`adb-seen.txt`) differ from the other windows' by more than 30, an ON window shows Chess job runs
outside 3 to 6 (4 expected at the hourly cadence; more means one of the owner's Games asked faster),
an OFF window shows more than 2 (the owner's Games at 3 h at most), or the code was joined.

## How to compute the answer

- `ON` and `OFF`: the mean of each arm's three "% of capacity per day".
- The effect at the hourly cadence: `E = ON - OFF`.
- The noise floor: `N = max(range(OFF), range(ON))`, the widest spread within one arm. A difference
  smaller than `N` is not something this method can see.
- The checks the effect paid for, counted from batterystats' Chess job runs, not assumed:
  `R = (mean ON runs - mean OFF runs) × 24 / hours on battery`, per day. About 24.
- The cost of one check, measured: `C = E / R`, in % of capacity.
- The 15-minute case, INFERRED: `E15 = C × 96`, a check every 15 min. It is inferred because it assumes
  a check costs the same at 15 min as at 1 h. At 15 min the radio may still be awake from the previous
  check, so a check could cost less, or more if requests are retried. It is labelled INFERRED wherever
  it appears: the table, the verdict and the LEDGER.
- A cross-check from the attributed side: the Chess estimate divided by its job runs. It comes from the
  phone's power profile, a model and not a measurement, so it is reported as inferred and only used to
  check that `C` is the right size. If the two differ by more than a factor of two, look at the jobs'
  wake time in `jobs.txt` before reporting either.

### Below detection

The hourly effect is about a quarter of the 15-minute one, so it may not clear the noise. When
`E <= N`, the report says: "below detection. The hourly check costs less than N % per day (measured).
The 15-minute case costs less than N × 96 / R % per day (INFERRED)." Pass and fail then use that bound.

## Pass and fail

The threshold is 2 % of battery capacity per day at the 15-minute cadence, the worst case a user can
hold (owner, 2026-12-09). This run infers that case, so its verdict is INFERRED too. The report gives the
measured hourly result first: `E` and `N` in % per day.

- Pass (INFERRED): `(E + N) × 96 / R <= 2 %` per day, or `N × 96 / R <= 2 %` below detection. With `R`
  about 24, that is `E + N` (or `N`) at most 0.5 % per day.
- Fail (INFERRED): `(E - N) × 96 / R > 2 %` per day.
- Inconclusive: anything else. Run three more windows per arm at 8 h each, which halves `N` per hour
  when the noise is in the gauge.

A fail means changing the cadence (`NotificationRules.interval` and `FASTEST`), not this plan. The
report names which cadence would bring a fail under 2 % from the per-check cost.

## Not covered here

- LTE only (Wi-Fi off): a cellular radio wakes and stays up longer per request, so it costs more per
  sync. Run the same six windows with Wi-Fi off if the Wi-Fi result passes with less than half the
  margin.
- The 15-minute case itself: not measured on production, by design (a Ticket could pair with a real
  player). It is INFERRED from the hourly arm's per-check cost.
- The 3-hour cadence (a Game waiting days on the opponent): about 1 check per window, below any noise
  floor this method has. Its cost follows from the per-check cost, INFERRED.

## After the run

Restore any saved setting with `lp3-settings.sh <serial> restore <file>`, check that Play online lists
no code of the run's and the lease is released (the script does both), and put the table and the
verdict in `LEDGER.md`, the 15-minute figure labelled INFERRED, with any cadence change as its own PR
citing this plan.
