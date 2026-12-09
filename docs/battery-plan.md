# Battery cost of the background sync: measurement plan

What the background sync (decision log W7, PV52) costs in battery on a Light Phone III, with it running
against it not running, on the same phone under the same conditions. This is the plan only. Nothing here
has run yet. It runs when the LP3 lease is free and a person can unplug and replug the phone (see
"People and the lease").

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

So "on" in this plan is the worst case a user can hold for days: one open Ticket, a sync every 15
minutes. "Off" is the same install with no Ticket and no online Game, so `friend-sync` is not scheduled.
Every other cadence costs less per day than the 15-minute one.

## The build

The benchmark build type: not debuggable, staging Relay (`tool/build.gradle.kts`, PV58), dev-signed.
A release build talks to production, where an open Ticket could pair with a real person, so it is not
used. The benchmark build's extra code (`src/benchmark/`) runs only when the benchmark is launched.

```sh
./gradlew -q --console=plain :tool:assembleBenchmark
APK=tool/build/outputs/apk/benchmark/tool-benchmark.apk
```

Installing it over a Light-signed Chess fails on the signature, and uninstalling that Chess deletes its
Games. If the phone has a Light-signed Chess, stop and ask the owner before anything is uninstalled.

## Conditions held the same in every window

| What | How it is held | Recorded by |
| --- | --- | --- |
| Phone | The same LP3 for every window | `getprop ro.serialno`, kept out of the repo |
| Build | The same benchmark APK, installed once, compiled `speed-profile` | `dumpsys package` `versionCode`, `pkgFlags` |
| Screen | Off for the whole window (the phone in a pocket) | batterystats "Screen on" time, must be ~0 |
| Brightness | Unchanged; the screen is off anyway | `system:screen_brightness`, `system:screen_brightness_mode` |
| Wi-Fi | On, the same network, the phone in the same place | `global:wifi_on`, `dumpsys wifi \| grep -m1 'mWifiInfo'` |
| Cellular | The same SIM and state as found | `global:airplane_mode_on`, `global:mobile_data`, `dumpsys telephony.registry \| grep -m1 mServiceState` |
| Bluetooth | As found | `global:bluetooth_on` |
| Other Tools | The same set installed, none opened during the run | `pm list packages -3`, other packages' jobs in `dumpsys jobscheduler` |
| Duration | 4 h unplugged per window | batterystats "Time on battery" |
| Charge window | Every window starts at 100 %, after 30 min more on the charger | `dumpsys battery` level and `Charge counter` |
| Temperature | Room temperature, the phone face up on the same desk | `dumpsys battery` temperature, start and end |
| Order | ON, OFF, OFF, ON, ON, OFF, so drift over two days falls on both arms | the window log |
| Standby bucket | Not forced; the real one is recorded | `am get-standby-bucket com.yarosz.chess` |

Three windows per arm, six in all: about 24 h on battery plus the recharges, so about two days of phone
time. Three samples per arm is fewer than `lp3-measure`'s n >= 10 for timings: a battery window is
hours, not milliseconds. The noise floor below is what keeps n = 3 honest.

## People and the lease

- The LP3 leaves adb when its screen turns off and comes back when woken (PLATFORM.md). A window is
  unplugged, so each one needs a person: to unplug and press POWER at the start, and to press POWER
  and plug in at the end. That is 12 touches over two days. An agent cannot do it.
- The whole run is one open hold: `lp3-lease.sh take "<holder>" "battery plan: 6 windows of 4 h, phone unplugged" open`,
  announced to the other sessions first, released with "LP3 free" and whether Chess is still installed.
- Settings are only read, not changed. If one has to change (to match an earlier window), save it
  first with `lp3-settings.sh <serial> save <file> <keys>` and restore it at the end.

## What to log

One folder per run outside the repo, one subfolder per window (`w1-on`, `w2-off`, ...). Each holds
the files the commands below write. Nothing from them goes into the repo or a PR but the computed table.

## Exact commands

Set once per run. `S` is the phone's serial; `UID` is Chess's app id as batterystats prints it.

```sh
S=<serial>; P=com.yarosz.chess; RUN=<run folder>
a() { adb -s "$S" "$@"; }
UIDN=$(a shell dumpsys package $P | sed -n 's/.*userId=\([0-9]*\).*/\1/p' | head -1)
UID=u0a$((UIDN - 10000))
```

### 0. Preflight, once (every line must pass)

```sh
a shell dumpsys battery | grep -E 'Charge counter|level|temperature'    # pass: a Charge counter line (µAh)
a shell dumpsys batterystats | grep -m1 'Capacity:'                      # pass: a capacity in mAh
a shell dumpsys deviceidle | grep -E 'mLightEnabled|mDeepEnabled'       # expect both false (PLATFORM.md)
a install -r "$APK"
a shell dumpsys package $P | grep pkgFlags                               # pass: no DEBUGGABLE
a shell am broadcast -a androidx.profileinstaller.action.INSTALL_PROFILE -n $P/androidx.profileinstaller.ProfileInstallReceiver   # pass: result=1
a shell cmd package compile -f -m speed-profile $P                       # pass: Success
a shell pm list packages -3 > "$RUN/packages.txt"
```

Without a Charge counter line, batterystats falls back to whole percent, so one step is 1 % of
capacity. Then the windows are 8 h instead of 4 h, and the report says so.

Then, by hand through `ANDROID_SERIAL=$S mise run ui` (check `dumpsys window` `mCurrentFocus` names
`com.yarosz.chess` before each tap): open Chess, open Play online, go through the one-time notice and
Notifications page, and grant notifications. Leave Play online with no Game.

### 1. Turn the arm on or off (plugged in, screen on)

ON: Play online, FIND GAME (Find an opponent), Days per move 7, Find opponent. Then leave Chess.

OFF: Find an opponent, Cancel the waiting Ticket. Then leave Chess.

Both arms then check what is scheduled:

```sh
a shell dumpsys jobscheduler | grep -A20 "$UID" | grep -E 'PERIODIC|interval' # ON: interval=+15m; OFF: no Chess job
a shell am get-standby-bucket $P
```

A Ticket on staging can be matched by another tester. The job count at the end of each ON window
catches that (step 3).

### 2. Start a window (plugged in, at 100 % for 30 min more)

```sh
W="$RUN/w1-on"; mkdir -p "$W"
a shell dumpsys battery > "$W/battery-start.txt"
for k in system:screen_brightness system:screen_brightness_mode global:wifi_on global:bluetooth_on \
         global:airplane_mode_on global:mobile_data; do
  printf '%s=%s\n' "$k" "$(a shell settings get ${k%%:*} ${k#*:} | tr -d '\r')"
done > "$W/settings.txt"
a shell am get-standby-bucket $P > "$W/bucket-start.txt"
a shell dumpsys batterystats --reset
date -u +%FT%TZ > "$W/start.txt"
```

Then the person unplugs the phone and presses POWER once. The window starts at the unplug.

### 3. End a window (after 4 h)

The person presses POWER and plugs the phone in. Then at once:

```sh
for i in $(seq 60); do a get-state 2>/dev/null | grep -q device && break; sleep 1; done
a get-state | grep -q device || echo "phone not back on adb after 60 s: stop and ask"
date -u +%FT%TZ > "$W/end.txt"
a shell dumpsys batterystats > "$W/batterystats.txt"
a shell dumpsys batterystats --checkin > "$W/checkin.txt"
a shell dumpsys battery > "$W/battery-end.txt"
a shell dumpsys jobscheduler > "$W/jobs.txt"
a shell am get-standby-bucket $P > "$W/bucket-end.txt"
```

batterystats stops counting discharge at the plug, so the few seconds before the dump don't matter.
Then recharge to 100 %, 30 min more, and go to step 1 for the next window.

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

A window is void, and run again, when the screen was on for more than a minute, the person opened
the phone, an ON window shows fewer than 12 Chess job runs (16 expected in 4 h; WorkManager's flex
lets a few slip), an OFF window shows any, or the Ticket was matched.

## How to compute the answer

- `ON` and `OFF`: the mean of each arm's three "% of capacity per day".
- The effect: `E = ON - OFF`.
- The noise floor: `N = max(range(OFF), range(ON))`, the widest spread within one arm. A difference
  smaller than `N` is not something this method can see.
- The cost of one sync, from the attributed side: the Chess estimate divided by its job runs. This
  comes from the phone's power profile, a model and not a measurement, so it is reported as inferred and
  only used to check that `E` is the right size.
- A flat result (`E` near 0 with Chess's job runs at 16) is believable only if the attributed estimate
  also says the jobs are small. If the two disagree, look at the jobs' wake time in `jobs.txt` before
  reporting either.

## Pass and fail

The threshold is 2 % of battery capacity per day at the 15-minute cadence, the worst case a user can
hold. Owner to confirm the number: it is this plan's proposal, not a ruling.

- Pass: `E + N <= 2 %` per day. Even the high end of what was measured is under the threshold.
- Fail: `E - N > 2 %` per day. Even the low end is over it.
- Inconclusive: anything else. Run three more windows per arm at 8 h each, which halves `N` per hour
  when the noise is in the gauge.

A fail means changing the cadence (`NotificationRules.interval` and `FASTEST`), not this plan. The
report names which cadence would bring a fail under 2 % from the per-sync cost.

## Not covered here

- LTE only (Wi-Fi off): a cellular radio wakes and stays up longer per request, so it costs more per
  sync. Run the same six windows with Wi-Fi off if the Wi-Fi result passes with less than half the
  margin.
- The typical cadences (a Game waiting days on the opponent: every 3 hours). They cost less than the
  15-minute case by about the ratio of runs, which the per-sync cost lets the report estimate.
- Release builds signed by Light: the same code, but production. Not measured, by design.

## After the run

Restore any saved setting with `lp3-settings.sh <serial> restore <file>`, uninstall the benchmark
build only if the owner wants it gone, release the lease, and put the table and the verdict in
`LEDGER.md`, with any cadence change as its own PR citing this plan.
