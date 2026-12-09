# Battery cost of the background sync: measurement plan

What the background sync (decision log W7, PV52) costs in battery on a Light Phone III, with it running
against it not running, on the same phone under the same conditions. Nothing here has run yet. No person
is needed: `scripts/battery-run.sh` starts and ends every window, a USB hub port switched by uhubctl
stands in for the cable, and adb reaches the phone over wireless debugging (see "The rig"). It runs once
the main coordinator has merged this plan and the LP3 lease is free.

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
op run --env-file <local op:// references> -- ./gradlew -q --console=plain :tool:assembleBenchmark
APK=tool/build/outputs/apk/benchmark/tool-benchmark.apk
```

Staging is behind Cloudflare Access (PV83): without `CF_ACCESS_CLIENT_ID` and `CF_ACCESS_CLIENT_SECRET`
in the build's environment, the ON arm's Ticket never reaches the Relay and its syncs fail early, which
would make ON look cheaper than it is. The preflight's ON switch (step 1) catches it: no Ticket, no job.

Installing it over a Light-signed Chess fails on the signature, and uninstalling that Chess deletes its
Games. If the phone has a Light-signed Chess, stop and ask the owner before anything is uninstalled.

## Conditions held the same in every window

| What | How it is held | Recorded by |
| --- | --- | --- |
| Phone | The same LP3 for every window | `getprop ro.serialno`, kept out of the repo |
| Power | Off for the window, by uhubctl on the hub port, the cable never moved | `dumpsys battery` `USB powered: false`, `status: 3` at the start (`battery-unplugged.txt`) |
| Wireless debugging | On, held by the ADB Keeper app ("Keep on"), in both arms; `adb disconnect` at the start of the window | `global:adb_wifi_enabled` = 1; `adb-auto-connect.txt` once per run; minutes back on adb per window in `adb-seen.txt` |
| Build | The same benchmark APK, installed once, compiled `speed-profile` | `dumpsys package` `versionCode`, `pkgFlags` |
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
roughly 90 % to 100 % and 30 min more), so 30 to 40 h of phone time. Three samples per arm is fewer than `lp3-measure`'s n >= 10 for timings: a battery window is
hours, not milliseconds. The noise floor below is what keeps n = 3 honest.

## The rig

- Power: the LP3's cable goes to a port of a USB hub on the second Mac, which `uhubctl` can switch.
  `uhubctl -l <hub> -p <port> -a off` cuts the port: the phone reports `USB powered: false`, status 3
  (discharging). `-a on` gives `USB powered: true`, status 2 (charging). The script reaches it with
  `ssh <the second Mac> uhubctl ...`.
- adb: wireless debugging, kept on by the ADB Keeper app ("Keep on"). Only this Mac reaches the phone
  that way, so adb runs here and uhubctl runs there. The address, `<ip:port>`, comes from
  `adb mdns services` (the phone's `_adb-tls-connect` service); the port can change, so the script finds
  it again every time it connects.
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
- Screen: `adb shell input keyevent KEYCODE_SLEEP` at the start, `KEYCODE_WAKEUP` before an arm switch.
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
- `lp3-lease.sh` takes at most 1440 minutes, and the run is 30 to 40 h, so the script renews the lease
  for 600 minutes twice per window: after the recharge, before the arm switch, and again after the
  end-of-window dumps. Each renewal covers at most a 4 h window plus a 30 min reconnect, or one
  recharge (deadline 6 h) plus 30 min, so a slow charge cannot outrun it. A stalled run lets the lease
  lapse within 10 h instead of holding the phone for days.
- The script releases the lease after the sixth window. Then say "LP3 free", and whether the benchmark
  build is still installed.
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
a install -r "$APK"
a shell dumpsys package $P | grep pkgFlags                               # pass: no DEBUGGABLE
a shell am broadcast -a androidx.profileinstaller.action.INSTALL_PROFILE -n $P/androidx.profileinstaller.ProfileInstallReceiver   # pass: result=1
a shell cmd package compile -f -m speed-profile $P                       # pass: Success
a shell pm list packages -3 > "$RUN/packages.txt"
```

Without a Charge counter line, batterystats falls back to whole percent, so one step is 1 % of
capacity. Then the windows are 8 h instead of 4 h (`BATTERY_WINDOW_S=28800`), and the report says so.

Then, once, through `ANDROID_SERIAL=$A mise run ui` (check `dumpsys window` `mCurrentFocus`
names `com.yarosz.chess` before each tap): open Chess, open Play online, go through the one-time notice
and Notifications page, and grant notifications. Leave Play online with no Game. Then check that the hub port switches the phone:

```sh
ssh <the second Mac> uhubctl -l <hub> -p <port> -a off; a shell dumpsys battery | grep -E 'USB powered|status'   # false, 3
ssh <the second Mac> uhubctl -l <hub> -p <port> -a on;  a shell dumpsys battery | grep -E 'USB powered|status'   # true, 2
```

### 1 to 3. The windows: `scripts/battery-run.sh`

```sh
BATTERY_SSH=<the second Mac> BATTERY_HUB=<hub> BATTERY_PORT=<port> \
BATTERY_LEASE_HOLDER="<holder>" LP3_LEASE_SH=<lp3 plugin>/skills/lp3-device/scripts/lp3-lease.sh \
  scripts/battery-run.sh <serial> "$RUN"
```

Run it from a shell that outlives the session (a Rex tab or `nohup`): it takes 30 to 40 h.
`scripts/battery-test.sh` checks it against a fake adb, ssh, `mise run ui` and lease (CI runs it).

Preflight, once per start: power on, find the phone by mDNS and connect, check it is a TLP301 with Chess
installed and not debuggable, renew the lease, and on the first start only, the 5 min auto-connect check
(see "The rig"). Then for each window in the order ON OFF OFF ON ON OFF
(folders `w1-on` to `w6-off` under `$RUN`):

1. Charge: uhubctl `on`, reconnect, wait for `USB powered: true`, then for level 100 (deadline 6 h),
   then 30 min more. Renew the lease for 600 minutes.
2. Arm switch, only when JobScheduler shows the other arm: `KEYCODE_WAKEUP`, open Chess, then one
   `mise run ui tap` per label, a label not on screen skipped (Chess reopens on its last page, so a
   chained call would stop at the first miss):
   - ON: Play online, Find game, 7 (days per move), Find opponent.
   - OFF: Play online, Find an opponent, Cancel.

   Then home. The switch counts only when `dumpsys jobscheduler` agrees within 2 min. WorkManager
   registers the periodic `friend-sync` as a one-off job it enqueues again each period, so ON is a
   `JOB` line naming `com.yarosz.chess/` with `Minimum latency: +14m59s...`, and OFF is no Chess job at
   all; there is no `Periodic: interval=` line to look for. Otherwise the script stops before the
   window, with the phone charging. Rehearsed on the Chess emulator against staging (2026-12-09): ON
   from Play online and from Find an opponent, OFF from the waiting page, each confirmed by this check.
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
(`adb-seen.txt`) differ from the other windows' by more than 30, an ON window shows fewer than 12 Chess job runs (16 expected in 4 h; WorkManager's flex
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
hold (owner, 2026-12-09).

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
build only if the owner wants it gone, check the lease is released (the script does it), and put the table and the verdict in
`LEDGER.md`, with any cadence change as its own PR citing this plan.
