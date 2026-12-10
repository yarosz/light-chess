# Battery cost of the background sync: measurement plan

What one check of the background sync (decision log W7, PV52) costs in battery on a Light Phone III, and
from that what the worst case a user can hold (a check every 15 minutes) costs per day. It runs on the
build players get, Light's signed Chess 0.7.7 (versionCode 19), against the production Relay, with
Chess exactly as the owner left it. Nothing here has run yet. No person is needed:
`scripts/battery-run.sh` starts and ends every window, a USB hub port switched by uhubctl stands in for
the cable, and adb reaches the phone over wireless debugging (see "The rig"). It runs once the main
coordinator has merged this plan and says go, and the LP3 lease is free.

The method follows the lp3 plugin's `lp3-measure` skill: a non-debuggable build on the LP3, never the
emulator, every poll with a deadline, settings only read, and a flat result explained before it is
trusted.

## What runs in the background

All of it is in `tool/src/main/kotlin/com/yarosz/chess/FriendOwner.kt` and `Notifications.kt`.

- Two LightWork jobs (WorkManager underneath, so JobScheduler on the phone):
  - `friend-sync` (`FriendJobs.PERIODIC`), periodic. `LightSyncJobs.periodic` enqueues it with
    `LightWork.enqueuePeriodic` (unique work, `ExistingPeriodicWorkPolicy.UPDATE`) or cancels it. No
    constraints are set: no network or battery requirement, so the job runs on schedule even without a
    network and simply fails its requests.
  - `friend-send` (`FriendJobs.SEND`), one-off, only after the user's own action left something unsent.
    Nobody acts in Chess during the run, so it does not run.
- The body of both is `FriendOwner.syncNow`, which calls `Correspondence.syncAll`: sends anything
  queued, then reads every Game that can change, five per `/v3/sync` request, plus the open Ticket.
  Then `NotificationCenter.record` and `show` post or cancel the one notification. Nothing is sent when
  `Correspondence.hasWork` is false.
- How often (`NotificationRules.cadence`, the adaptive cadence, owner 2026-12-03): the fastest any of
  these asks for, or no job at all when none does.
  - An open Ticket (Find an opponent) asks for 15 minutes (`NotificationRules.FASTEST`, LightWork's
    minimum) for as long as it waits, up to the Ticket's 7 days.
  - A Game waiting on the opponent, a pending Invite Code included, asks by how long ago the opponent
    last did something (`NotificationRules.interval`): under 1 hour, 15 minutes; under 6 hours,
    30 minutes; under 24 hours, 1 hour; after that, 3 hours.
  - With Deadline Reminders on, a Game on the user's Move asks by how soon its next reminder falls, on
    the same scale.
- With no online Game and no Ticket, `schedule` cancels `friend-sync`: the Tool schedules nothing.
- LightOS disables Doze (PLATFORM.md, "Background work"), so Doze can't defer the job. App Standby
  Buckets still apply, so the plan records the bucket (below).

## The design (owner, 2026-12-10)

No arms, and no code change. The first start of the previous plan (option (e): one pending Invite Code
for ON, none for OFF) stopped before its first window on 2026-12-10: with the code 6 h 32 min old,
JobScheduler still showed a 15-minute ask, and with no code at all the owner's own Games held Chess on
an hourly ask. So the owner's Games, not the run, set how often Chess checks, and an ON/OFF contrast
cannot be held. This plan measures what they do instead:

- Six 4 h windows on battery. Nothing is made, played or tapped in Play online: no friend code, no
  Ticket. The script never opens Chess at all, so the rule about where Chess opens no longer matters.
- Each window counts Chess's background job runs (below) and the battery used (the Charge counter).
- The answer is a fit of battery used against job runs over the six windows: its slope is the cost of
  one check, its intercept the phone's own drain. The 15-minute case is the slope times 96 checks a day,
  INFERRED.
- The owner turns Deadline Reminders off for the run (the Notifications page in Chess). It is the
  owner's setting: the script never changes it, and cannot read it on Light's build (a release build's
  data is private to it, and reading the Notifications page would mean opening Chess). So the backlog
  coordinator confirms it with the owner before the run, and the script refuses to start without
  `BATTERY_REMINDERS_OFF=owner-confirmed`. With Reminders off, only the owner's Games waiting on their
  opponents make Chess check.

How many checks a window holds is up to the owner's opponents: about 4 at the hourly ask (a Game 6 to
24 h after the opponent's last Move), 1 or 2 at 3 h, up to 16 in a window that starts less than an hour
after an opponent moves. The windows need different counts for the slope to show; "How to compute the
answer" says how different, and what the report says when they are not.

## Where the count comes from

The runs of Chess's jobs since the window's `dumpsys batterystats --reset`, from
`dumpsys batterystats --checkin`: the run count (the 7th field) of every `jb` line of Chess's uid,
summed. WorkManager runs `friend-sync` as a one-off job it enqueues again each period, under a new job id
each time but one tag, `@androidx.work.systemjobscheduler@com.yarosz.chess/androidx.work.impl.background.systemjob.SystemJobService`,
so that is one line. Chess's uid is the `appId` (or `userId`) in `dumpsys package com.yarosz.chess`.

Proven on the Chess emulator (debug build on staging, a pending code making the 15-minute job,
2026-12-10): after a batterystats reset on simulated battery (`dumpsys battery unplug`), three runs
forced with `cmd jobscheduler run -f -n androidx.work.systemjobscheduler com.yarosz.chess <id>` showed
the same count, 3, in three places: the checkin `jb` line (`...,18,3,18,3`), the text dump's
`Job @androidx.work...SystemJobService: 18ms realtime (3 times)`, and three `+job=` entries in the
history. The script's own parser read 3 from that dump. Then one run on its own schedule (15:22 UTC)
took the count to 4: 1.8 s, with WorkManager's `LightJobWorkManagerWrapper` reporting SUCCESS in
logcat.

The count is of JobScheduler runs, not of syncs. The three forced runs lasted about 5 ms each: WorkManager
woke and did no sync. And WorkManager replaced one job by the next without running it. So each window
also records the jobs' total time (`job_ms`, the 6th field of the same lines), and the fit's table shows
the seconds per run: a window whose runs average well under a second holds empty wakes, and its count
overstates its syncs. Read that column before trusting the slope.

## The build

Light's signed Chess 0.7.7 (versionCode 19), installed from the Tool Library by the owner, beta on. Its
Relay is production. Chess is never uninstalled and its data never cleared: the owner's Games live in
it. The script refuses any other versionCode and a debuggable build. Nothing is compiled for this run.

## Conditions held the same in every window

| What | How it is held | Recorded by |
| --- | --- | --- |
| Phone | The same LP3 for every window | `getprop ro.serialno`, kept out of the repo |
| Power | Off for the window, by uhubctl on the hub port, the cable never moved | `dumpsys battery` `USB powered: false`, `status: 3` at the start (`battery-unplugged.txt`) |
| Wireless debugging | On, held by the ADB Keeper app ("Keep on"); `adb disconnect` at the start of the window | `global:adb_wifi_enabled` = 1; `adb-auto-connect.txt` once per run; minutes back on adb per window in `adb-seen.txt` |
| Build | Light's signed 0.7.7, as installed; never reinstalled or cleared | `dumpsys package` `versionCode` = 19, `pkgFlags` without DEBUGGABLE |
| Chess | Never opened by the run; the owner's Games as found, never opened, played or cancelled | Chess's jobs in `jobs-start.txt` and `jobs.txt`; its job runs per window (`window.txt`) |
| Deadline Reminders | Off, by the owner, for the whole run | the coordinator's confirmation; `BATTERY_REMINDERS_OFF=owner-confirmed` |
| Screen | Off for the whole window: `KEYCODE_SLEEP` at the start | batterystats "Screen on" time, must be under a minute |
| Brightness | Unchanged; the screen is off anyway | `system:screen_brightness`, `system:screen_brightness_mode` |
| Wi-Fi | On, the same network, the phone in the same place | `global:wifi_on` |
| Cellular | The same SIM and state as found | `global:airplane_mode_on`, `global:mobile_data` |
| Bluetooth | As found | `global:bluetooth_on` |
| Other Tools | The same set installed, none opened during the run | `pm list packages -3`, other packages' jobs in `dumpsys jobscheduler` |
| Duration | 4 h on battery per window | `start.txt`, `end.txt`; batterystats "Time on battery" |
| Charge window | Every window starts at 100 %, after 30 min more on the charger | `dumpsys battery` level and `Charge counter` |
| Temperature | Room temperature, the phone face up on the same desk | `dumpsys battery` temperature, start and end |
| Standby bucket | Not forced; the real one is recorded | `am get-standby-bucket com.yarosz.chess` |

Six windows: about 24 h on battery plus the recharges (up to about 2 h each), so about 36 h of phone
time.

## The rig

- Power: the LP3's cable goes to a port of a USB hub on the second Mac, which `uhubctl` can switch.
  `uhubctl -l <hub> -p <port> -a off` cuts the port: the phone reports `USB powered: false`, status 3
  (discharging). `-a on` gives `USB powered: true`, status 2 (charging). The script reaches it with
  `ssh <the second Mac> <uhubctl's full path there> ...`.
- adb: wireless debugging, kept on by the ADB Keeper app ("Keep on"). Only this Mac reaches the phone
  that way, so adb runs here and uhubctl runs there. The port can change, so the script finds the
  address, `<ip:port>`, again every time it connects, in this order: the wireless transport the adb
  server already has attached whose `ro.serialno` is the phone's (exactly one); else
  `adb mdns services` (the phone's `_adb-tls-connect` service), which on this Mac lists the phone only
  some of the time (adb 36's Openscreen, 2026-12-09); else macOS's `dns-sd` (browse for exactly one
  `adb-<serial>-` instance, resolve it, look up its IPv4), each call stopped after 3 s.
- Each window starts with `adb disconnect <ip:port>`, so this Mac's adb holds no connection to the
  phone. Recent adb servers can attach a paired device again by themselves (mDNS auto-connect), and the
  server here is shared, so it is never restarted with that turned off (`adb kill-server` is out,
  AGENTS.md). So the script measures it instead of fighting it:
  - Once per run, before the first window, it disconnects and watches `adb devices` for 5 min, and
    writes the answer to `adb-auto-connect.txt` ("yes, after N s" or "no"). On 2026-12-10 it was "no".
  - During every window it checks `adb devices` once a minute and appends a line to `adb-seen.txt`
    while the phone is attached. It does not disconnect again: a disconnect a minute would cost a TLS
    handshake a minute.
  - A window whose minutes on adb differ from the run's median by more than 30 is left out of the fit:
    the condition was not held the same.
- Screen: `adb shell input keyevent KEYCODE_SLEEP` at the start of each window, idempotent, unlike
  `KEYCODE_POWER`, which toggles. Nothing else is sent to the phone's screen.
- A cost every window shares: with wireless debugging on, adbd keeps its listening socket and the
  Wi-Fi stays associated, and ADB Keeper runs its own keep-on work. It sits in the fit's intercept, not
  its slope. A real user has none of it, so the intercept overstates an idle LP3's drain; only the
  slope is this plan's answer.

## The lease

- The whole run holds the LP3 lease (umbrella PLATFORM.md), with a real `until`, never `open`, on this
  Mac, and its mirror on the second Mac (`~/.cache/lp3-lease` there), which the phone's hub is on.
  Announce it to the other sessions first, then take it:
  `LP3_SERIAL=<the phone's adb transport, ip:port> lp3-lease.sh take "<holder>" "battery run: 6 windows of 4 h, phone powered by script" 600`.
- The script writes the mirror (holder `<holder>, mirror`) when it is absent or already its own, and
  stops if another session holds it. It renews both for 600 minutes every 30 min while it waits (on the
  charge), right before each window starts, and after each window's dumps. The longest stretch between
  renewals is a 4 h window plus a 30 min reconnect. A stalled run lets both lapse within 10 h.
- The script releases both at the end and on any stop. Then say "LP3 free".
- Settings are only read, never changed.

## What to log

One folder per run outside the repo, one subfolder per window (`w1` to `w6`). Each holds the files the
steps below write. Nothing from them goes into the repo or a PR but the computed table.

## Exact commands

### 0. Preflight, once

`S` is the phone's serial, `A` its wireless debugging address (see "The rig").

```sh
a() { adb -s "$A" "$@"; }
a shell dumpsys battery | grep -E 'Charge counter|level|temperature'    # pass: a Charge counter line (µAh)
a shell dumpsys batterystats | grep -m1 'Capacity:'                      # pass: a capacity in mAh
a shell dumpsys deviceidle | grep -E 'mLightEnabled|mDeepEnabled'       # expect both false (PLATFORM.md)
a shell dumpsys package com.yarosz.chess | grep -E 'versionCode|pkgFlags'   # pass: versionCode=19, no DEBUGGABLE
a shell dumpsys jobscheduler > "$RUN/jobs-found.txt"                     # the owner's Games' own cadence, as found
a shell pm list packages -3 > "$RUN/packages.txt"
ssh <the second Mac> <uhubctl> -l <hub> -p <port> -a off; a shell dumpsys battery | grep -E 'USB powered|status'   # false, 3
ssh <the second Mac> <uhubctl> -l <hub> -p <port> -a on;  a shell dumpsys battery | grep -E 'USB powered|status'   # true, 2
```

Without a Charge counter line, batterystats falls back to whole percent. Then the windows are 8 h
instead of 4 h (`BATTERY_WINDOW_S=28800`), and the report says so.

Before the run, the backlog coordinator confirms with the owner that Deadline Reminders are off. The
owner has already been through Chess's one-time Play online notice and Notifications page.

### 1 to 3. The windows: `scripts/battery-run.sh`

```sh
BATTERY_SSH=<the second Mac> BATTERY_HUB=<hub> BATTERY_PORT=<port> BATTERY_UHUBCTL=<uhubctl's full path there> \
BATTERY_LEASE_HOLDER="<holder>" LP3_LEASE_SH=<lp3 plugin>/skills/lp3-device/scripts/lp3-lease.sh \
BATTERY_REMINDERS_OFF=owner-confirmed \
  scripts/battery-run.sh <serial> "$RUN"
```

ssh runs a non-interactive shell on the second Mac, whose PATH may not hold Homebrew's `uhubctl`; give
its full path rather than changing that Mac's shell setup, which other sessions share. Run it from a
shell that outlives the session (`nohup`): it takes about 36 h. Set and print every `BATTERY_*` value
first. `scripts/battery-test.sh` checks the script against a fake adb, ssh, dns-sd and lease (CI runs it).

Preflight, once per start: the `uhubctl -l <hub>` check over ssh, power on, connect, check it is a TLP301
with Chess at versionCode 19 and not debuggable, renew the lease and write its mirror, and on the first
start only, the 5 min auto-connect check. Then for each window (`w1` to `w6` under `$RUN`):

1. Power on: uhubctl `on`, reconnect, wait for `USB powered: true`. Charge to level 100 (deadline
   6 h), then 30 min more on the charger.
2. Start: renew both leases; `battery-start.txt`, `settings.txt` (brightness, Wi-Fi, Bluetooth,
   airplane mode, mobile data, `adb_wifi_enabled`), `bucket-start.txt`, `jobs-start.txt`, then
   `dumpsys batterystats --reset`. uhubctl `off`; the window starts when `USB powered: false` (within
   60 s, or power goes back on and the script stops). `start.txt`, `battery-unplugged.txt` (the Charge
   counter at the start), `KEYCODE_SLEEP`, `adb disconnect`.
3. Wait 4 h, counting the minutes the phone is on adb (above).
4. End, on battery still: reconnect for up to 5 min and write `battery-end-unplugged.txt`, the Charge
   counter at the end. If the phone does not answer in time, the window keeps only batterystats'
   whole-mAh Discharge (below). `end.txt` is when the counter was read.
5. uhubctl `on`; reconnect, every minute until 30 min after power on. A failed reconnect voids the window
   ("no adb within 30 min") and stops the script with the phone on the charger. Rerun the same command
   once the phone is back on adb (re-enable wireless debugging or ADB Keeper if they dropped): the run
   resumes.
6. Dumps: `batterystats.txt`, `checkin.txt`, `battery-end.txt`, `jobs.txt`, `bucket-end.txt`, and
   `window.txt`: `seconds` on battery, Chess's job `runs` and their total time `job_ms`, `used_uah` (the Charge counter's drop),
   `discharge_mah` (batterystats' Discharge), `screen_on_s`, `capacity_mah`. Renew both leases.
   `done`. The log line gives the window's numbers.

On any stop (a die, Ctrl-C, a kill, a lost lease), a trap powers the phone on, releases the lease and
its mirror, and writes `stop: <why>` and `stopped: status <n>` to `log.txt`. There is nothing in Chess
to undo: the run never opened it.

Rerunning the script resumes: a window with `done` and no `void` is skipped; an unfinished or void
window is moved to `w<n>.void-<k>` and run again from step 1, at most three times, then the script
stops. The script exits 0 after six good windows, 1 on any stop.

### 4. Read each window

`window.txt` holds the numbers the fit uses. Confirm them by hand on the first window:

```sh
grep -E 'Time on battery:|Screen on:|Discharge:|Screen off discharge:' "$W/batterystats.txt"
grep -m1 'Capacity:' "$W/batterystats.txt"
grep -E '^[0-9]+,<uid>,l,jb,' "$W/checkin.txt"                      # Chess's job runs: the 7th field
grep 'Job @androidx.work.systemjobscheduler@com.yarosz.chess' "$W/batterystats.txt"   # the same count, "(N times)"
grep 'Charge counter' "$W/battery-unplugged.txt" "$W/battery-end-unplugged.txt"
```

A window is left out of the fit, and run again, when its screen was on for more than a minute, or its
minutes on adb (`adb-seen.txt`) differ from the run's median by more than 30.

## How to compute the answer

`scripts/battery-run.sh --fit "$RUN"` does it and writes `fit.txt`. Per good window, `x` is Chess's job
runs per hour and `y` the battery used per hour, in mAh: the Charge counter's drop when every window has
it, else batterystats' Discharge for all of them (one source for the whole fit).

- The fit: least squares of `y` on `x` over the `n` good windows (at least 3). The slope `b` is the cost
  of one check in mAh, measured. The intercept `a` is the phone's drain with no check.
- Its uncertainty: the residual spread `s` (mAh per hour, `n - 2` degrees of freedom), the spread of
  the runs `Sxx = Σ (x - mean x)²`, the slope's standard error `s / √Sxx`, and its 95 % interval
  `b ± t × s / √Sxx` with Student's `t` for `n - 2` (2.78 for six windows).
- The 15-minute case, INFERRED: `b × 96` mAh a day, in % of capacity (`b × 96 / capacity × 100`), with
  the interval scaled the same way. It is inferred because it assumes a check costs the same at
  15 min as at the counts the run saw. At 15 min the radio may still be awake from the previous check,
  so a check could cost less, or more if requests are retried. It is labelled INFERRED wherever it
  appears: the table, the verdict and the LEDGER.

### The spread the runs need

The slope resolves (its interval excludes 0) only when the runs differ enough between windows:
`Sxx >= (t × s / b)²`. A verdict against the pass mark needs `Sxx >= (t × s / (C2 - b))²`, where
`C2 = 0.02 × capacity / 96` is the per-check cost of 2 %/day at 96 checks a day (0.37 mAh for the LP3's
1764 mAh). `--fit` prints both thresholds from the `s` and `b` it found, next to the `Sxx` the run had.

For scale: three windows at the hourly ask (1 run per hour) and three at 3 h (0.33 per hour) give
`Sxx` about 0.7, enough for a verdict only if `s` is under about 0.1 mAh per hour (0.4 mAh in a 4 h
window); one of them replaced by a window after an opponent's fresh Move (4 runs per hour) raises `Sxx` to about 10.
The run cannot choose these counts, so the report gives the `Sxx` it got and what it would have needed.

### When the slope does not resolve

- Below detection (the interval includes 0): the report says "below detection. A check costs less than
  `b + t × s / √Sxx` mAh (measured). The 15-minute case costs less than that × 96 a day (INFERRED)."
  Pass and fail then use that bound.
- No spread at all (every good window at the same runs per hour): no slope. The bound is every mAh
  charged to the checks, the smallest `y / x` over the windows. It is far too loose to pass unless the
  phone's whole drain is tiny, so the result is inconclusive and the report says the runs need a
  spread.
- A cross-check from the attributed side: batterystats' power-model estimate for Chess divided by its
  job runs, reported as inferred. If it and `b` differ by more than a factor of two, look at the jobs'
  wake time in `jobs.txt` before reporting either.

## Pass and fail

The threshold is 2 % of battery capacity per day at the 15-minute cadence, the worst case a user can
hold (owner, 2026-12-09). This run infers that case, so its verdict is INFERRED too. The report gives
the measured per-check cost first: `b` with its interval, in mAh.

- Pass (INFERRED): the top of the 15-minute interval, or the bound, is at most 2 %/day.
- Fail (INFERRED): the bottom of the 15-minute interval is over 2 %/day.
- Inconclusive: anything else. Run more windows: each one that adds to the spread of runs (a window
  after an opponent's Move, or one with fewer Games waiting) helps more than a longer one.

A fail means changing the cadence (`NotificationRules.interval` and `FASTEST`), not this plan. The
report names which cadence would bring a fail under 2 % from the per-check cost.

## Not covered here

- LTE only (Wi-Fi off): a cellular radio wakes and stays up longer per request, so it costs more per
  check. Run the same six windows with Wi-Fi off if the Wi-Fi result passes with less than half the
  margin.
- The 15-minute case itself: not measured on production, by design (a Ticket could pair with a real
  player). It is INFERRED from the per-check cost.
- Deadline Reminders on: they add checks for Games on the owner's Move. Their cost per check is the same
  `b`; how many they add follows from `NotificationRules.reminderTimes`.

## After the run

Check that the lease and its mirror are released (the script does both), and put the table, `fit.txt`'s
numbers and the verdict in `LEDGER.md`, the 15-minute figure labelled INFERRED, with any cadence change
as its own PR citing this plan. The owner turns Deadline Reminders back on if they want them.
