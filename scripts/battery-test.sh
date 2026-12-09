#!/usr/bin/env bash
# Checks scripts/battery-run.sh against a fake adb, ssh (uhubctl), `mise run ui` (a small model of Chess's
# Play online pages) and lp3-lease.sh: no phone, no second Mac. It must run six windows in the order
# ON OFF OFF ON ON OFF with the phone unpowered in each; make a friend code through the UI for each ON
# block and cancel it for OFF; never adopt or cancel another code on Play online; replace a code too
# old for the window; cancel the code on any stop; void a window whose reconnect missed its deadline and
# stop with the phone powered, then resume; probe adb auto-connect once and record the minutes on adb;
# renew the lease at each window's start and end; refuse a build that is not versionCode 19 or a run
# without the lease; and wait, then stop, when the owner's Games keep OFF from going idle.
#
#   scripts/battery-test.sh        prints "battery-test: OK" or the first failed check
set -euo pipefail

cd "$(git rev-parse --show-toplevel)"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
fail() { echo "battery-test: FAIL $1" >&2; [ -f "$work/out" ] && sed 's/^/  | /' "$work/out" >&2; exit 1; }
f=$work/fake
mkdir -p "$f" "$work/run"

cat >"$work/adb" <<'EOF'
#!/usr/bin/env bash
# Fake adb over wireless debugging; the phone's state is in $FAKE_DIR.
d=$FAKE_DIR
addr=fake-phone:5555
echo "$*" >>"$d/adb-calls"
case "$*" in
  "mdns services")
    echo "List of discovered mdns services"
    [ -f "$d/nomdns" ] || printf 'adb-FAKE123-x1y2\t_adb-tls-connect._tcp\t%s\n' "$addr"
    exit 0 ;;
  "connect $addr") touch "$d/connected"; exit 0 ;;
  "disconnect $addr") rm -f "$d/connected"; exit 0 ;;
  devices)
    echo "List of devices attached"
    # The adb server's mDNS auto-connect, when $d/autoconnect exists.
    [ -f "$d/autoconnect" ] && [ ! -f "$d/nomdns" ] && touch "$d/connected"
    [ -f "$d/connected" ] && printf '%s\tdevice\n' "$addr"
    exit 0 ;;
esac
[ "$1" = -s ] && [ "$2" = "$addr" ] && [ -f "$d/connected" ] || { echo "error: device not found" >&2; exit 1; }
shift 2
case "$*" in
  get-state) echo device ;;
  "shell getprop ro.product.model") echo TLP301 ;;
  "shell dumpsys package com.yarosz.chess") printf '    versionCode=%s minSdk=34\n    pkgFlags=[ HAS_CODE ALLOW_CLEAR_USER_DATA ]\n' "$(cat "$d/version")" ;;
  "shell cmd package resolve-activity --brief com.yarosz.chess") printf 'priority=0\ncom.yarosz.chess/com.thelightphone.sdk.LightActivity\n' ;;
  "shell dumpsys battery")
    if [ "$(cat "$d/power")" = on ]; then printf '  USB powered: true\n  status: 2\n'; else printf '  USB powered: false\n  status: 3\n'; fi
    echo "  level: 100" ;;
  "shell dumpsys jobscheduler")
    # As the emulator printed it: WorkManager's periodic work is a one-off job with a minimum latency.
    echo "  JOB androidx.work.systemjobscheduler:u0a50/0: 1a2b @androidx.work.systemjobscheduler@com.example.other/androidx.work.impl.background.systemjob.SystemJobService"
    echo "      Minimum latency: +14m59s996ms"
    latency=+2h59m59s996ms
    [ -s "$d/code" ] && latency=+59m59s996ms
    [ -f "$d/ownerfast" ] && latency=+14m59s996ms
    echo "  JOB androidx.work.systemjobscheduler:u0a99/0: 3c4d @androidx.work.systemjobscheduler@com.yarosz.chess/androidx.work.impl.background.systemjob.SystemJobService"
    echo "    Source: uid=u0a99 user=0 pkg=com.yarosz.chess"
    echo "      Minimum latency: $latency" ;;
  "shell dumpsys batterystats --reset") echo "$(cat "$d/power")" >>"$d/resets" ;;
  "shell input keyevent "*) echo "${*: -1}" >>"$d/keys" ;;
esac
exit 0
EOF

cat >"$work/ssh" <<'EOF'
#!/usr/bin/env bash
# Fake ssh to the second Mac: `<host> uhubctl -l <hub> -p <port> -a on|off`.
[ "$*" = "second-mac uhubctl -l 9-9 -p 3 -a ${*: -1}" ] || { echo "unexpected ssh $*" >&2; exit 1; }
echo "${*: -1}" >"$FAKE_DIR/power"
echo "${*: -1}" >>"$FAKE_DIR/hub-calls"
[ "${*: -1}" = off ] && [ -f "$FAKE_DIR/breakreconnect" ] && touch "$FAKE_DIR/nomdns"
exit 0
EOF

cat >"$work/ui" <<'EOF'
#!/usr/bin/env bash
# Fake `mise run ui` on Chess 0.7.7: Play online lists the owner's code OWNR-0000 and ours, if any;
# CODE, then Create code twice, makes ours (TEST-0001, then TEST-0002, ...); our code's row opens its
# invite page, where CANCEL twice cancels it. Chess reopens on its last page; a missing label fails.
d=$FAKE_DIR
echo "$*" >>"$d/ui-calls"
page=$(cat "$d/page")
code=$(cat "$d/code" 2>/dev/null)
go() { echo "$1" >"$d/page"; }
miss() { echo "no element matches \"$1\"" >&2; exit 1; }
case "${1:-}" in
  "")
    case "$page" in
      list) echo '   "Play online · 2 of 5"'; echo ' * "OWNR-0000 · Expires in 30h"'; [ -n "$code" ] && echo " * \"$code · Expires in 40h\"" ;;
      invite) echo "   \"$code\""; echo '   "Tell your friend this code. It works once, for 48 hours."' ;;
      launcher) echo ' * "Chess"' ;;
    esac
    exit 0 ;;
  key) [ "$2" = home ] && echo launcher-from-"$page" >"$d/page.home"; exit 0 ;;
esac
shift
case "$page:$*" in
  home:"Play online") go list ;;
  list:"Play online") ;;
  list:Code) go codepage ;;
  codepage:"Create code") go new ;;
  new:"Create code")
    n=$(($(cat "$d/made" 2>/dev/null || echo 0) + 1)); echo "$n" >"$d/made"
    printf 'TEST-%04d\n' "$n" >"$d/code"; rm -f "$d/confirming"; go invite ;;
  list:OWNR-0000) echo opened-owner >>"$d/violations"; go owner ;;
  invite:"$code"|list:"$code") [ -n "$code" ] || miss "$*"; go invite ;;
  invite:Cancel)
    if [ -f "$d/confirming" ]; then rm "$d/confirming"; : >"$d/code"; go list; else touch "$d/confirming"; fi ;;
  *) miss "$*" ;;
esac
EOF

cat >"$work/lease" <<'EOF'
#!/usr/bin/env bash
echo "$*" >>"$FAKE_DIR/lease-calls"
n=$(grep -c . "$FAKE_DIR/lease-calls")
[ -n "${FAKE_LEASE_FAIL_AT:-}" ] && [ "$n" -ge "$FAKE_LEASE_FAIL_AT" ] && exit 4
[ "$2" = tester ]
EOF
chmod +x "$work/adb" "$work/ssh" "$work/ui" "$work/lease"

run() { # <expected exit status> [env...]
  local want=$1
  shift
  set +e
  env FAKE_DIR="$f" BATTERY_ADB="$work/adb" BATTERY_SSH_CMD="$work/ssh" BATTERY_UI="$work/ui" LP3_LEASE_SH="$work/lease" \
    BATTERY_SSH=second-mac BATTERY_HUB=9-9 BATTERY_PORT=3 BATTERY_LEASE_HOLDER=tester \
    BATTERY_WINDOW_S=1 BATTERY_TOPUP_S=0 BATTERY_POLL_S=0 BATTERY_RECONNECT_S=1 BATTERY_CHARGE_S=1 \
    BATTERY_PROBE_S=1 BATTERY_ARM_WAIT_S=1 BATTERY_AGE_MIN_S=1 BATTERY_AGE_MAX_S=100000 "$@" \
    scripts/battery-run.sh FAKE123 "$work/run" >"$work/out" 2>&1
  status=$?
  set -e
  [ "$status" = "$want" ] || fail "exit $status, expected $want"
}
reset() {
  rm -f "$f"/*
  rm -rf "$work/run" && mkdir -p "$work/run"
  echo on >"$f/power"; echo home >"$f/page"; echo 19 >"$f/version"
}
code_open() { [ -s "$f/code" ]; }

# A reconnect that never comes in window 1 (ON): void, stop with the phone powered, the code reported
# still open (the phone is off adb, so the trap cannot reach it).
reset
touch "$f/breakreconnect"
run 1
grep -q 'not back on adb' "$work/out" || fail "a missed reconnect is not reported"
[ -f "$work/run/w1-on/void" ] || fail "a missed reconnect does not void the window"
[ "$(cat "$f/power")" = on ] || fail "a stopped run leaves the phone unpowered"
grep -q 'friend code TEST-0001 is still open' "$work/out" || fail "an uncancelled code is not reported"
grep -qx 'no, in 1 s' "$work/run/adb-auto-connect.txt" || fail "the auto-connect probe is not recorded"

# Resume with the phone back and an adb server that attaches it by itself: six windows.
rm -f "$f/breakreconnect" "$f/nomdns"
touch "$f/autoconnect"
rm "$work/run/adb-auto-connect.txt"
: >"$f/hub-calls"; : >"$f/lease-calls"; : >"$f/keys"; : >"$f/resets"
run 0
grep -q '^yes' "$work/run/adb-auto-connect.txt" || fail "an auto-connecting adb server is not recorded"
for w in w1-on w2-off w3-off w4-on w5-on w6-off; do
  [ -f "$work/run/$w/done" ] && [ ! -f "$work/run/$w/void" ] || fail "$w is not done"
  [ -f "$work/run/$w/battery-end.txt" ] || fail "$w has no dumps"
done
[ -f "$work/run/w1-on.void-1/void" ] || fail "the missed-reconnect window is not kept aside"
[ -s "$work/run/w3-off/adb-seen.txt" ] || fail "the minutes on adb are not recorded"
for w in w1-on w4-on w5-on; do [ -f "$work/run/$w/code-age.txt" ] || fail "$w has no code age"; done
[ "$(cat "$f/made")" = 2 ] || fail "not one code per ON block (TEST-0001 for w1, a new one for w4 and w5): $(cat "$f/made") made"
! code_open || fail "the code is left open after the run"
[ ! -f "$work/run/code.txt" ] || fail "code.txt is left after the run"
[ ! -f "$f/violations" ] || fail "the owner's code was opened"
[ "$(grep -c off "$f/hub-calls")" = 6 ] && [ "$(tail -1 "$f/hub-calls")" = on ] \
  || fail "power is not off once per window and on at the end: $(tr '\n' ' ' <"$f/hub-calls")"
awk 'p == "off" && $0 == "off" { bad = 1 } { p = $0 } END { exit bad }' "$f/hub-calls" || fail "two windows without power on between them"
! grep -qv '^on$' "$f/resets" || fail "batterystats is reset off the charger"
[ "$(grep -c SLEEP "$f/keys")" = 6 ] || fail "SLEEP is not sent once per window"
grep -q POWER "$f/keys" && fail "POWER (a toggle) is used; SLEEP and WAKEUP are idempotent"
grep -q ' then ' "$f/ui-calls" && fail "taps are chained: one missing label would skip the rest"
[ "$(grep -c '^renew tester 600$' "$f/lease-calls")" -ge 13 ] || fail "the lease is not renewed at each window's start and end"
grep -q '^release tester$' "$f/lease-calls" || fail "the lease is not released at the end"
grep -q 'six windows done' "$work/out" || fail "no end message"

# Everything done: a rerun powers nothing off and makes no code.
: >"$f/hub-calls"
run 0
grep -q off "$f/hub-calls" && fail "a done run starts another window"
[ "$(cat "$f/made")" = 2 ] || fail "a done run makes a code"

# A code too old for the window (made 30 h ago, still open) is cancelled and replaced.
reset
echo TEST-0009 >"$f/code"
echo "TEST-0009 $(($(date +%s) - 108000))" >"$work/run/code.txt"
run 0
[ "$(cat "$f/made")" = 2 ] || fail "a code too old for the window is not replaced"
grep -qx 'tap TEST-0009' "$f/ui-calls" || fail "the old code is not cancelled"

# A stop with the code open (the lease lost after window 1): the trap cancels it through the UI.
reset
run 1 FAKE_LEASE_FAIL_AT=3
grep -q 'lease renew failed' "$work/out" || fail "a lost lease is not reported"
! code_open || fail "the trap leaves the code open"
grep -q 'friend code cancelled' "$work/out" || fail "the trap does not say it cancelled the code"

# OFF while the owner's Games ask for 15 min: wait, then stop; no code is made for OFF.
reset
touch "$f/ownerfast"
mkdir -p "$work/run/w1-on" && touch "$work/run/w1-on/done"
run 1
grep -q 'OFF not reached: JobScheduler shows fast' "$work/out" || fail "OFF is not held to an idle JobScheduler"
[ ! -f "$f/made" ] || fail "OFF makes a code"

# Not Light's signed 0.7.7, or no lease: refused before anything happens.
reset
echo 18 >"$f/version"
run 1
grep -q "not Light's signed 0.7.7" "$work/out" || fail "another versionCode is not refused"
reset
run 1 BATTERY_LEASE_HOLDER=someone-else
grep -q 'take the LP3 lease' "$work/out" || fail "a run without the lease is not refused"
! grep -q off "$f/hub-calls" 2>/dev/null || fail "a refused run powers the phone off"

echo "battery-test: OK"
