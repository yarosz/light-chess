#!/usr/bin/env bash
# Checks scripts/battery-run.sh against a fake adb, ssh (uhubctl and the second Mac's lease file), dns-sd
# and lp3-lease.sh: no phone, no second Mac. It must run six windows with the phone unpowered in each,
# never open, tap or type in Chess; count Chess's job runs and the battery used per window; void a
# window whose reconnect missed its deadline and stop with the phone powered and both leases released,
# then resume; probe adb auto-connect once and record the minutes on adb; renew the lease and its mirror
# at each window's start and end; refuse a run without the owner's Reminders confirmation, a build that
# is not versionCode 19, a mirror held by someone else, or no lease; and fit runs against battery used.
#
#   scripts/battery-test.sh        prints "battery-test: OK" or the first failed check
set -euo pipefail

cd "$(git rev-parse --show-toplevel)"
work=$(mktemp -d)
trap 'rm -rf "${work:?}"' EXIT
fail() { echo "battery-test: FAIL $1" >&2; [ -f "$work/out" ] && sed 's/^/  | /' "$work/out" >&2; exit 1; }
f=$work/fake
mkdir -p "$f" "$work/run"

cat >"$work/adb" <<'EOF'
#!/usr/bin/env bash
# Fake adb over wireless debugging; the phone's state is in $FAKE_DIR. On battery, each `dumpsys battery`
# takes 1000 µAh off the Charge counter; $FAKE_DIR/runs holds Chess's job runs per window, in order.
d=$FAKE_DIR
addr=$(cat "$d/addr" 2>/dev/null || echo fake-phone:5555)
echo "$*" >>"$d/adb-calls"
case "$*" in
  "mdns services")
    echo "List of discovered mdns services"
    # $d/asleep: the phone does not answer while on battery.
    [ -f "$d/nomdns" ] || { [ -f "$d/asleep" ] && [ "$(cat "$d/power")" = off ]; } ||
      printf 'adb-FAKE123-x1y2\t_adb-tls-connect._tcp\t%s\n' "$addr"
    exit 0 ;;
  "connect $addr") touch "$d/connected"; exit 0 ;;
  "disconnect $addr") rm -f "$d/connected"; exit 0 ;;
  devices)
    echo "List of devices attached"
    # The adb server's mDNS auto-connect, when $d/autoconnect exists.
    [ -f "$d/autoconnect" ] && [ ! -f "$d/nomdns" ] && touch "$d/connected"
    [ -f "$d/connected" ] && printf '%s\tdevice\n' "$addr"
    # Other wireless transports, "<ip:port> <serial>" per line.
    [ -f "$d/others" ] && awk '{ print $1 "\tdevice" }' "$d/others"
    echo "emulator-5554\tdevice"
    exit 0 ;;
esac
if [ "$1" = -s ] && [ -f "$d/others" ] && grep -q "^$2 " "$d/others"; then
  [ "$3 $4 $5" = "shell getprop ro.serialno" ] && awk -v t="$2" '$1 == t { print $2 }' "$d/others" && exit 0
  echo "error: device offline" >&2; exit 1
fi
[ "$1" = -s ] && [ "$2" = "$addr" ] && [ -f "$d/connected" ] || { echo "error: device not found" >&2; exit 1; }
shift 2
window=$(grep -c . "$d/resets" 2>/dev/null || true)
case "$*" in
  get-state) echo device ;;
  "shell getprop ro.product.model") echo TLP301 ;;
  "shell getprop ro.serialno") echo FAKE123 ;;
  "shell dumpsys package com.yarosz.chess")
    printf '    appId=10099\n    versionCode=%s minSdk=34\n    pkgFlags=[ HAS_CODE %sALLOW_CLEAR_USER_DATA ]\n' \
      "$(cat "$d/version")" "$(cat "$d/debuggable" 2>/dev/null)" ;;
  "shell dumpsys battery")
    c=$(cat "$d/counter" 2>/dev/null || echo 1764000)
    if [ "$(cat "$d/power")" = on ]; then
      printf '  USB powered: true\n  status: 2\n'; c=1764000
    else
      printf '  USB powered: false\n  status: 3\n'; c=$((c - 1000))
    fi
    echo "$c" >"$d/counter"
    printf '  Charge counter: %s\n  level: 100\n' "$c" ;;
  "shell dumpsys jobscheduler") echo "  JOB androidx.work.systemjobscheduler:u0a99/7: 3c4d @androidx.work.systemjobscheduler@com.yarosz.chess/x" ;;
  "shell dumpsys batterystats --reset") echo "$(cat "$d/power")" >>"$d/resets" ;;
  "shell dumpsys batterystats --checkin")
    # As the emulator printed it (2026-12-10): Chess's WorkManager job, then another app's.
    n=$(awk -v w="$window" '{ print $w }' "$d/runs")
    echo '9,10099,l,jb,"@androidx.work.systemjobscheduler@com.yarosz.chess/androidx.work.impl.background.systemjob.SystemJobService",18,'"$n,18,$n"
    echo '9,10099,l,jbc,"@androidx.work.systemjobscheduler@com.yarosz.chess/androidx.work.impl.background.systemjob.SystemJobService",0,0,0,0,0,0,0,0,0,0,0,'"$n"',0,0'
    echo '9,10050,l,jb,"@androidx.work.systemjobscheduler@com.example.other/x",40,9,40,9' ;;
  "shell dumpsys batterystats")
    printf '  Time on battery: 4h 0m 0s 0ms (100.0%%) realtime\n  Discharge: 7 mAh\n  Screen off discharge: 7 mAh\n'
    printf '  Screen on: %s (0.0%%) 0x, Interactive: 0ms (0.0%%)\n' "$(cat "$d/screen" 2>/dev/null || echo 0ms)"
    printf '    Capacity: 1764, Computed drain: 0, actual drain: 0\n' ;;
  "shell input keyevent "*) echo "${*: -1}" >>"$d/keys" ;;
esac
exit 0
EOF

cat >"$work/ssh" <<'EOF'
#!/usr/bin/env bash
# Fake ssh to the second Mac: `<host> <uhubctl> -l <hub>` (the check), `... -p <port> -a on|off`, and
# shell commands on the lease mirror, run with $FAKE_DIR/remote as HOME. $FAKE_DIR/nouhubctl: uhubctl
# is not on its PATH (exit 127, as zsh does).
d=$FAKE_DIR
u=$(cat "$d/uhubctl" 2>/dev/null || echo uhubctl)
echo "$*" >>"$d/ssh-calls"
[ "$1" = second-mac ] || { echo "unexpected ssh $*" >&2; exit 1; }
if [ "$#" -eq 2 ]; then
  mkdir -p "$d/remote"
  set +e
  HOME="$d/remote" bash -c "$2"
  s=$?
  [ -f "$d/remote/.cache/lp3-lease" ] && cp "$d/remote/.cache/lp3-lease" "$d/mirror-seen"
  exit "$s"
fi
if [ -f "$d/nouhubctl" ]; then echo "zsh:1: command not found: $2" >&2; exit 127; fi
[ "$*" = "second-mac $u -l 9-9" ] && exit 0
[ "$*" = "second-mac $u -l 9-9 -p 3 -a ${*: -1}" ] || { echo "unexpected ssh $*" >&2; exit 1; }
echo "${*: -1}" >"$d/power"
echo "${*: -1}" >>"$d/hub-calls"
[ "${*: -1}" = off ] && [ -f "$d/breakreconnect" ] && touch "$d/nomdns"
exit 0
EOF

cat >"$work/dnssd" <<'EOF'
#!/usr/bin/env bash
# Fake macOS dns-sd: the instances in $FAKE_DIR/dnssd (one per line) resolve to fake-host.local.:5555,
# and fake-host.local. to 192.0.2.10 (a documentation address). Like the real one, it never exits.
d=$FAKE_DIR
echo "dnssd $*" >>"$d/adb-calls"
case "$1" in
  -B) echo "Timestamp     A/R    Flags  if Domain               Service Type         Instance Name"
      # Each instance twice, as on two interfaces.
      [ -f "$d/dnssd" ] && while read -r i; do
        for n in 14 15; do echo "18:00:00.000  Add        2  $n local.               _adb-tls-connect._tcp. $i"; done
      done <"$d/dnssd" ;;
  -L) echo "18:00:00.000  $2._adb-tls-connect._tcp.local. can be reached at fake-host.local.:5555 (interface 15)" ;;
  -G) [ "$3" = fake-host.local. ] && echo "18:00:00.000  Add  40000002      15  fake-host.local.                       192.0.2.10                                 120" ;;
esac
exec sleep 60
EOF

cat >"$work/lease" <<'EOF'
#!/usr/bin/env bash
echo "$*" >>"$FAKE_DIR/lease-calls"
n=$(grep -c . "$FAKE_DIR/lease-calls")
[ -n "${FAKE_LEASE_FAIL_AT:-}" ] && [ "$n" -ge "$FAKE_LEASE_FAIL_AT" ] && exit 4
[ "$2" = tester ]
EOF
chmod +x "$work/adb" "$work/ssh" "$work/lease" "$work/dnssd"

runenv() {
  env FAKE_DIR="$f" BATTERY_ADB="$work/adb" BATTERY_SSH_CMD="$work/ssh" LP3_LEASE_SH="$work/lease" \
    BATTERY_DNSSD="$work/dnssd" BATTERY_DNSSD_S=1 BATTERY_REMINDERS_OFF=owner-confirmed \
    BATTERY_SSH=second-mac BATTERY_HUB=9-9 BATTERY_PORT=3 BATTERY_LEASE_HOLDER=tester \
    BATTERY_WINDOW_S=1 BATTERY_TOPUP_S=0 BATTERY_POLL_S=0 BATTERY_RECONNECT_S=1 BATTERY_EARLY_S=1 \
    BATTERY_CHARGE_S=1 BATTERY_PROBE_S=1 "$@"
}
run() { # <expected exit status> [env...]
  local want=$1
  shift
  set +e
  runenv "$@" scripts/battery-run.sh FAKE123 "$work/run" >"$work/out" 2>&1
  status=$?
  set -e
  [ "$status" = "$want" ] || fail "exit $status, expected $want"
}
reset() {
  rm -rf "${f:?}" "${work:?}/run"
  mkdir -p "$f" "$work/run"
  echo on >"$f/power"; echo 19 >"$f/version"; echo "4 16 8 12 4 16" >"$f/runs"
}
released() { # both leases released
  grep -q '^release tester$' "$f/lease-calls" || fail "$1: the lease is not released"
  [ ! -f "$f/remote/.cache/lp3-lease" ] || fail "$1: the second Mac's mirror is not removed"
}
untouched() { # Chess never opened, tapped or typed in
  ! grep -qE 'am start|input (tap|swipe|text)|monkey' "$f/adb-calls" || fail "$1: Chess was opened or tapped"
  ! grep -qv '^KEYCODE_SLEEP$' "$f/keys" 2>/dev/null || fail "$1: a key other than SLEEP was sent"
}

# The owner's Reminders not confirmed off: refused before anything.
reset
run 1 BATTERY_REMINDERS_OFF=
grep -q 'Deadline Reminders off' "$work/out" || fail "a run without the owner's Reminders confirmation is not refused"
[ ! -f "$f/ssh-calls" ] && [ ! -f "$f/adb-calls" ] || fail "an unconfirmed run still reaches the phone or the hub"

# A reconnect that never comes in window 1: void, stop with the phone powered and both leases released.
reset
touch "$f/breakreconnect"
run 1
grep -q 'not back on adb' "$work/out" || fail "a missed reconnect is not reported"
[ -f "$work/run/w1/void" ] || fail "a missed reconnect does not void the window"
[ "$(cat "$f/power")" = on ] || fail "a stopped run leaves the phone unpowered"
{ grep -q 'stop: w1: phone not back on adb' "$work/run/log.txt" && grep -q 'stopped: status 1' "$work/run/log.txt"; } \
  || fail "the stop is not logged in log.txt"
released "a stop"
grep -qx 'holder: tester, mirror' "$f/mirror-seen" || fail "the mirror lease is not written on the second Mac"
grep -qx 'no, in 1 s' "$work/run/adb-auto-connect.txt" || fail "the auto-connect probe is not recorded"
untouched "a stop"

# Resume with the phone back and an adb server that attaches it by itself: six windows.
rm -f "$f/breakreconnect" "$f/nomdns" "$f/hub-calls" "$f/lease-calls" "$f/keys" "$f/resets" "$work/run/adb-auto-connect.txt"
touch "$f/autoconnect"
run 0
grep -q '^yes' "$work/run/adb-auto-connect.txt" || fail "an auto-connecting adb server is not recorded"
i=0
for n in 4 16 8 12 4 16; do
  i=$((i + 1)); w=$work/run/w$i
  [ -f "$w/done" ] && [ ! -f "$w/void" ] || fail "w$i is not done"
  grep -qx "job_ms=18" "$w/window.txt" || fail "w$i does not record Chess's job time: $(tr '\n' ' ' <"$w/window.txt")"
  grep -qx "runs=$n" "$w/window.txt" || fail "w$i does not count Chess's $n job runs: $(tr '\n' ' ' <"$w/window.txt")"
  grep -qE '^used_uah=[1-9][0-9]*$' "$w/window.txt" || fail "w$i has no Charge counter use: $(tr '\n' ' ' <"$w/window.txt")"
  { grep -qx 'discharge_mah=7' "$w/window.txt" && grep -qx 'capacity_mah=1764' "$w/window.txt" && grep -qx 'screen_on_s=0' "$w/window.txt"; } \
    || fail "w$i's batterystats fields are not read: $(tr '\n' ' ' <"$w/window.txt")"
done
[ -f "$work/run/w1.void-1/void" ] || fail "the missed-reconnect window is not kept aside"
[ -s "$work/run/w3/adb-seen.txt" ] || fail "the minutes on adb are not recorded"
[ "$(grep -c off "$f/hub-calls")" = 6 ] && [ "$(tail -1 "$f/hub-calls")" = on ] \
  || fail "power is not off once per window and on at the end: $(tr '\n' ' ' <"$f/hub-calls")"
awk 'p == "off" && $0 == "off" { bad = 1 } { p = $0 } END { exit bad }' "$f/hub-calls" || fail "two windows without power on between them"
! grep -qv '^on$' "$f/resets" || fail "batterystats is reset off the charger"
[ "$(grep -c SLEEP "$f/keys")" = 6 ] || fail "SLEEP is not sent once per window"
[ "$(grep -c '^renew tester 600$' "$f/lease-calls")" -ge 13 ] || fail "the lease is not renewed at each window's start and end"
[ "$(grep -c 'cat >~/.cache/lp3-lease' "$f/ssh-calls")" -ge 13 ] || fail "the mirror is not renewed with the lease"
released "the end"
untouched "the run"
grep -q 'six windows done' "$work/out" || fail "no end message"

# Everything done: a rerun powers nothing off.
: >"$f/hub-calls"
run 0
grep -q off "$f/hub-calls" && fail "a done run starts another window"

# The phone silent on battery at the end: the window keeps batterystats' Discharge, no counter use.
reset
touch "$f/asleep"
run 0
grep -q '^used_uah=' "$work/run/w1/window.txt" && fail "a window without the end-of-window counter claims one"
[ ! -f "$work/run/w1/battery-end-unplugged.txt" ] || fail "a silent phone still has an on-battery end dump"

# The second Mac's lease held by another session: stop, its file left alone.
reset
mkdir -p "$f/remote/.cache"; printf 'holder: someone-else\nuntil_epoch: 9999999999\n' >"$f/remote/.cache/lp3-lease"
run 1
grep -q "second Mac's lease is held by someone-else" "$work/out" || fail "another holder's mirror is not refused"
grep -qx 'holder: someone-else' "$f/remote/.cache/lp3-lease" || fail "another holder's lease file was changed"
! grep -q off "$f/hub-calls" 2>/dev/null || fail "a refused mirror still starts a window"

# A lost lease after window 1: stop, phone powered, mirror removed.
reset
run 1 FAKE_LEASE_FAIL_AT=4
grep -q 'lease renew failed' "$work/out" || fail "a lost lease is not reported"
[ "$(cat "$f/power")" = on ] || fail "a lost lease leaves the phone unpowered"
[ ! -f "$f/remote/.cache/lp3-lease" ] || fail "a lost lease leaves the mirror"

# uhubctl not found over ssh: stops before the phone, the lease or Chess, with a stop line in log.txt.
reset; touch "$f/nouhubctl"
run 1
grep -q 'stop: uhubctl -l 9-9 fails over ssh' "$work/run/log.txt" || fail "no stop line for a missing uhubctl in log.txt"
grep -q 'stopped: status 1' "$work/run/log.txt" || fail "no 'stopped: status' line in log.txt"
[ ! -f "$f/lease-calls" ] || fail "a missing uhubctl still touches the lease"
grep -q 'shell' "$f/adb-calls" 2>/dev/null && fail "a missing uhubctl still talks to the phone"
# BATTERY_UHUBCTL is the path used for every hub call.
reset; echo /opt/x/uhubctl >"$f/uhubctl"
run 1 BATTERY_LEASE_HOLDER=someone-else BATTERY_UHUBCTL=/opt/x/uhubctl
grep -q 'take the LP3 lease' "$work/out" || fail "BATTERY_UHUBCTL: $(tail -1 "$work/out")"
grep -qx 'second-mac /opt/x/uhubctl -l 9-9 -p 3 -a on' "$f/ssh-calls" || fail "BATTERY_UHUBCTL is not used by hub()"
[ ! -f "$f/remote/.cache/lp3-lease" ] || fail "a run without the lease writes the mirror"

# Stopped in the middle of a window (power off): the trap powers the phone, releases, logs the stop.
reset
runenv BATTERY_WINDOW_S=600 scripts/battery-run.sh FAKE123 "$work/run" >"$work/out" 2>&1 &
pid=$!
for _ in $(seq 300); do [ "$(cat "$f/power")" = off ] && break; sleep 0.1; done
[ "$(cat "$f/power")" = off ] || fail "mid-window stop: the window never started"
pkill -TERM -f "battery-run.sh FAKE123 $work/run"; wait "$pid" 2>/dev/null || true
[ "$(cat "$f/power")" = on ] || fail "a stop in the middle of a window leaves the phone unpowered"
grep -q 'stopped: status 130' "$work/run/log.txt" || fail "no 'stopped: status 130' line after a kill"
released "a kill"

# How connect() finds the phone, each path alone. A run without the lease stops right after the first
# connect, so "take the LP3 lease" means it connected and "not found" that it did not.
finds() { # <expected: found|none> <what>
  run 1 BATTERY_LEASE_HOLDER=someone-else
  case "$1" in
    found) grep -q 'take the LP3 lease' "$work/out" || fail "connect: $2: not found" ;;
    none) grep -q 'not found by adb mdns services' "$work/out" || fail "connect: $2: found something" ;;
  esac
  ! pgrep -f "$work/dnssd" >/dev/null || fail "connect: $2: a dns-sd is left running"
}
# 1. The server already has the phone attached: used, without asking mDNS.
reset; touch "$f/connected" "$f/nomdns"
finds found "already attached"
grep -q 'mdns services' "$f/adb-calls" && fail "connect: already attached, but mDNS was asked"
# Two attached transports with this serial: neither is used; adb's mDNS then is.
reset; touch "$f/connected"; echo "other-phone:5555 FAKE123" >"$f/others"
finds found "two attached, then mDNS"
grep -q 'more than one transport' "$work/out" || fail "connect: two attached transports are not refused"
grep -qx 'connect fake-phone:5555' "$f/adb-calls" || fail "connect: two attached, mDNS not used"
# An attached transport of another phone is not ours.
reset; touch "$f/nomdns"; echo "other-phone:5555 OTHER99" >"$f/others"
finds none "another phone attached"
# 2. adb's mDNS lists the phone.
reset
finds found "adb mDNS"
grep -q '^dnssd' "$f/adb-calls" && fail "connect: adb mDNS found it, but dns-sd was asked"
# 3. adb's mDNS lists nothing; dns-sd lists one service for this serial (and one of a longer serial).
reset; touch "$f/nomdns"; echo 192.0.2.10:5555 >"$f/addr"; printf 'adb-FAKE123-x1y2\nadb-FAKE1234-zz99\n' >"$f/dnssd"
finds found "dns-sd, one match"
grep -qx 'connect 192.0.2.10:5555' "$f/adb-calls" || fail "connect: dns-sd's address is not connected"
# Two services for this serial: refused.
reset; touch "$f/nomdns"; echo 192.0.2.10:5555 >"$f/addr"; printf 'adb-FAKE123-aaaa\nadb-FAKE123-bbbb\n' >"$f/dnssd"
finds none "dns-sd, two matches"
grep -q 'more than one adb service' "$work/out" || fail "connect: two dns-sd services are not refused"
# Nothing anywhere.
reset; touch "$f/nomdns"
finds none "nothing"

# Not Light's signed 0.7.7, a debuggable build, or no lease: refused before anything happens.
reset
echo 18 >"$f/version"
run 1
grep -q "not Light's signed 0.7.7" "$work/out" || fail "another versionCode is not refused"
reset
echo 'DEBUGGABLE ' >"$f/debuggable"
run 1
grep -q 'is debuggable' "$work/out" || fail "a debuggable build is not refused"
reset
run 1 BATTERY_LEASE_HOLDER=someone-else
grep -q 'take the LP3 lease' "$work/out" || fail "a run without the lease is not refused"
! grep -q off "$f/hub-calls" 2>/dev/null || fail "a refused run powers the phone off"

# The fit, on windows written by hand: "runs:used_uah[:screen_on_s]" per 4 h window.
fitrun() {
  rm -rf "${work:?}/run"
  mkdir -p "$work/run"
  local i=0 x n u s
  for x in "$@"; do
    i=$((i + 1)); mkdir -p "$work/run/w$i"; touch "$work/run/w$i/done"
    IFS=: read -r n u s <<<"$x"
    printf 'seconds=14400\nruns=%s\nused_uah=%s\ndischarge_mah=40\nscreen_on_s=%s\ncapacity_mah=1764\n' \
      "$n" "$u" "${s:-0}" >"$work/run/w$i/window.txt"
  done
  set +e
  scripts/battery-run.sh --fit "$work/run" >"$work/out" 2>&1
  status=$?
  set -e
}
# 40 mAh + 0.5 mAh per run, with a little noise: 2.7 %/day at 15 min, a fail.
fitrun 4:42010 16:47990 8:44000 12:46010 4:41990 16:48000
[ "$status" = 0 ] || fail "--fit: exit $status"
grep -qE '^fit over 6 windows: 0\.50[0-9] mAh per check' "$work/out" || fail "--fit does not find 0.5 mAh per check"
grep -qE '^15-minute case: 2\.7[0-9] %/day .*\(INFERRED\)$' "$work/out" || fail "--fit: the 15-minute case is not 2.7 %/day INFERRED"
grep -qx 'verdict: fail (INFERRED)' "$work/out" || fail "--fit: 2.7 %/day is not a fail"
[ -f "$work/run/fit.txt" ] || fail "--fit does not write fit.txt"
# 0.05 mAh per run: a pass; a window with the screen on two minutes is left out.
fitrun 4:40200 16:40800 8:40400 12:40600 4:40200 16:40800:120
grep -qE '^fit over 5 windows: 0\.050' "$work/out" || fail "--fit does not leave out a window with the screen on"
grep -q 'left out: screen on 120 s' "$work/out" || fail "--fit does not say why a window is left out"
grep -qx 'verdict: pass (INFERRED)' "$work/out" || fail "--fit: 0.05 mAh per check is not a pass"
# Every window at the same runs: no slope, a bound.
fitrun 4:40000 4:40100 4:39900 4:40000
grep -q 'no slope' "$work/out" || fail "--fit with no spread of runs claims a slope"
grep -q 'verdict: inconclusive' "$work/out" || fail "--fit: a bound over 2 %/day is not inconclusive"
# Noise wider than the effect: below detection, with the spread it would have needed.
fitrun 4:40000 16:40500 8:41000 12:39500 4:40800 16:39900
grep -q 'below detection' "$work/out" || fail "--fit does not report below detection"

echo "battery-test: OK"
