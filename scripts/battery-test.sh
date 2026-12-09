#!/usr/bin/env bash
# Checks scripts/battery-run.sh against a fake adb, ssh (uhubctl), `mise run ui` and lp3-lease.sh: no
# phone, no second Mac. It must run six windows in the order ON OFF OFF ON ON OFF with the phone
# unpowered in each, probe once whether the adb server attaches the phone by itself, record (not void)
# the minutes the phone is back on adb during a window, renew the lease at each window's start and end,
# void a window whose reconnect missed its deadline and stop with the phone powered, resume from there,
# and skip done windows.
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
  "shell dumpsys package com.yarosz.chess") printf '    versionCode=19\n    pkgFlags=[ HAS_CODE ALLOW_CLEAR_USER_DATA ]\n' ;;
  "shell cmd package resolve-activity --brief com.yarosz.chess") printf 'priority=0\ncom.yarosz.chess/com.thelightphone.sdk.Main\n' ;;
  "shell dumpsys battery")
    if [ "$(cat "$d/power")" = on ]; then printf '  USB powered: true\n  status: 2\n'; else printf '  USB powered: false\n  status: 3\n'; fi
    echo "  level: 100" ;;
  "shell dumpsys jobscheduler")
    # As an emulator printed it: WorkManager's periodic work is a one-off job with a minimum latency.
    echo "  JOB androidx.work.systemjobscheduler:u0a50/0: 1a2b @androidx.work.systemjobscheduler@com.example.other/androidx.work.impl.background.systemjob.SystemJobService"
    echo "      Minimum latency: +14m59s996ms"
    if [ "$(cat "$d/arm")" = on ]; then
      echo "  JOB androidx.work.systemjobscheduler:u0a99/0: 3c4d @androidx.work.systemjobscheduler@com.yarosz.chess/androidx.work.impl.background.systemjob.SystemJobService"
      echo "    Source: uid=u0a99 user=0 pkg=com.yarosz.chess"
      echo "      Minimum latency: +14m59s996ms"
    fi ;;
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
# Fake `mise run ui`: FIND OPPONENT opens a Ticket, CANCEL closes it; one tap per call.
echo "$ANDROID_SERIAL $*" >>"$FAKE_DIR/ui-calls"
case "$*" in
  *"Find opponent"*) echo on >"$FAKE_DIR/arm" ;;
  *Cancel*) echo off >"$FAKE_DIR/arm" ;;
esac
EOF

cat >"$work/lease" <<'EOF'
#!/usr/bin/env bash
echo "$*" >>"$FAKE_DIR/lease-calls"
[ "$2" = tester ]
EOF
chmod +x "$work/adb" "$work/ssh" "$work/ui" "$work/lease"

run() { # <expected exit status>
  set +e
  FAKE_DIR=$f BATTERY_ADB=$work/adb BATTERY_SSH_CMD=$work/ssh BATTERY_UI=$work/ui LP3_LEASE_SH=$work/lease \
    BATTERY_SSH=second-mac BATTERY_HUB=9-9 BATTERY_PORT=3 BATTERY_LEASE_HOLDER=tester \
    BATTERY_WINDOW_S=1 BATTERY_TOPUP_S=0 BATTERY_POLL_S=0 BATTERY_RECONNECT_S=1 BATTERY_CHARGE_S=1 BATTERY_PROBE_S=1 \
    scripts/battery-run.sh FAKE123 "$work/run" >"$work/out" 2>&1
  status=$?
  set -e
  [ "$status" = "$1" ] || fail "exit $status, expected $1"
}
reset() { rm -f "$f"/*; echo on >"$f/power"; echo off >"$f/arm"; }

# A reconnect that never comes: window 1 is void, the run stops with the phone powered.
reset
touch "$f/breakreconnect"
run 1
grep -q 'not back on adb' "$work/out" || fail "a missed reconnect is not reported"
[ -f "$work/run/w1-on/void" ] || fail "a missed reconnect does not void the window"
[ "$(cat "$f/power")" = on ] || fail "a stopped run leaves the phone unpowered"

grep -qx 'no, in 1 s' "$work/run/adb-auto-connect.txt" || fail "the auto-connect probe is not recorded"

# Resume, with an adb server that attaches the phone by itself: recorded per window, not void.
reset
touch "$f/autoconnect"
rm "$work/run/adb-auto-connect.txt"
run 0
grep -q '^yes' "$work/run/adb-auto-connect.txt" || fail "an auto-connecting adb server is not recorded"
for w in w1-on w2-off w3-off w4-on w5-on w6-off; do
  [ -f "$work/run/$w/done" ] && [ ! -f "$work/run/$w/void" ] || fail "$w is not done"
  [ -s "$work/run/$w/batterystats.txt" ] || [ -f "$work/run/$w/battery-end.txt" ] || fail "$w has no dumps"
done
[ -f "$work/run/w1-on.void-1/void" ] || fail "the missed-reconnect window is not kept aside"
[ ! -d "$work/run/w1-on.void-2" ] || fail "a window with the phone on adb is void"
[ -s "$work/run/w3-off/adb-seen.txt" ] || fail "the minutes on adb are not recorded"
grep -q '^w1-on started, on' <(sed -n 's/^battery: [^ ]* //p' "$work/out") || fail "window 1 is not ON"
[ "$(grep -c 'adb_wifi_enabled' "$work"/run/w*/settings.txt | grep -c ':1$')" -ge 6 ] || fail "wireless debugging state not recorded"
[ "$(grep -c off "$f/hub-calls")" = 6 ] && [ "$(tail -1 "$f/hub-calls")" = on ] \
  || fail "power is not off once per window and on at the end: $(tr '\n' ' ' <"$f/hub-calls")"
awk 'p == "off" && $0 == "off" { bad = 1 } { p = $0 } END { exit bad }' "$f/hub-calls" || fail "two windows without power on between them"
! grep -qv '^on$' "$f/resets" || fail "batterystats is reset off the charger"
[ "$(grep -c SLEEP "$f/keys")" = 6 ] || fail "SLEEP is not sent once per window"
grep -q POWER "$f/keys" && fail "POWER (a toggle) is used; SLEEP and WAKEUP are idempotent"
[ "$(grep -c 'Find opponent' "$f/ui-calls")" = 2 ] && [ "$(grep -c Cancel "$f/ui-calls")" = 2 ] \
  || fail "the arm does not switch ON, OFF, ON, OFF across the six windows"
grep -q ' then ' "$f/ui-calls" && fail "taps are chained: one missing label would skip the rest"
[ "$(grep -c '^renew tester 600$' "$f/lease-calls")" = 13 ] || fail "the lease is not renewed at each window's start and end"
grep -q '^release tester$' "$f/lease-calls" || fail "the lease is not released at the end"
grep -q 'six windows done' "$work/out" || fail "no end message"

# Everything done: a rerun powers nothing off.
: >"$f/hub-calls"
run 0
grep -q off "$f/hub-calls" && fail "a done run starts another window"

# Another holder's lease stops the run before anything happens.
reset
rm -rf "$work/run"/*
set +e
FAKE_DIR=$f BATTERY_ADB=$work/adb BATTERY_SSH_CMD=$work/ssh BATTERY_UI=$work/ui LP3_LEASE_SH=$work/lease \
  BATTERY_SSH=second-mac BATTERY_HUB=9-9 BATTERY_PORT=3 BATTERY_LEASE_HOLDER=someone-else \
  BATTERY_RECONNECT_S=1 BATTERY_POLL_S=0 scripts/battery-run.sh FAKE123 "$work/run" >"$work/out" 2>&1
status=$?
set -e
{ [ "$status" = 1 ] && grep -q 'take the LP3 lease' "$work/out"; } || fail "a run without the lease is not refused"
[ ! -f "$f/hub-calls" ] || ! grep -q off "$f/hub-calls" || fail "a run without the lease powers the phone off"

echo "battery-test: OK"
