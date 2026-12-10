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
addr=$(cat "$d/addr" 2>/dev/null || echo fake-phone:5555)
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
case "$*" in
  get-state) echo device ;;
  "shell getprop ro.product.model") echo TLP301 ;;
  "shell getprop ro.serialno") echo FAKE123 ;;
  "shell getprop ro.kernel.qemu") cat "$d/qemu" 2>/dev/null ;;
  "shell dumpsys package com.yarosz.chess") printf '    versionCode=%s minSdk=34\n    pkgFlags=[ HAS_CODE %sALLOW_CLEAR_USER_DATA ]\n' "$(cat "$d/version")" "$(cat "$d/debuggable" 2>/dev/null)" ;;
  "shell cmd package resolve-activity --brief com.yarosz.chess") printf 'priority=0\ncom.yarosz.chess/com.thelightphone.sdk.LightActivity\n' ;;
  "shell dumpsys battery")
    if [ "$(cat "$d/power")" = on ]; then printf '  USB powered: true\n  status: 2\n'; else printf '  USB powered: false\n  status: 3\n'; fi
    echo "  level: 100" ;;
  "shell dumpsys jobscheduler")
    # As the emulator printed it: WorkManager's periodic work is a one-off job with a minimum latency.
    echo "  JOB androidx.work.systemjobscheduler:u0a50/0: 1a2b @androidx.work.systemjobscheduler@com.example.other/androidx.work.impl.background.systemjob.SystemJobService"
    echo "      Minimum latency: +14m59s996ms"
    latency=+2h59m59s996ms
    [ -n "$(cat "$d/code" 2>/dev/null)" ] && latency=+59m59s996ms
    [ -f "$d/ownerfast" ] && latency=+14m59s996ms
    echo "  JOB androidx.work.systemjobscheduler:u0a99/0: 3c4d @androidx.work.systemjobscheduler@com.yarosz.chess/androidx.work.impl.background.systemjob.SystemJobService"
    echo "    Source: uid=u0a99 user=0 pkg=com.yarosz.chess"
    echo "      Minimum latency: $latency" ;;
  "shell dumpsys batterystats --reset") echo "$(cat "$d/power")" >>"$d/resets" ;;
  "shell input keyevent "*) echo "${*: -1}" >>"$d/keys" ;;
  "shell am start -n "*)
    # Chess reopens on its last page.
    [ "$(cat "$d/page")" = launcher ] && cp "$d/lastpage" "$d/page" 2>/dev/null
    true ;;
esac
exit 0
EOF

cat >"$work/ssh" <<'EOF'
#!/usr/bin/env bash
# Fake ssh to the second Mac: `<host> <uhubctl> -l <hub>` (the check) and `... -p <port> -a on|off`.
# $FAKE_DIR/nouhubctl: uhubctl is not on its PATH (exit 127, as zsh does).
u=$(cat "$FAKE_DIR/uhubctl" 2>/dev/null || echo uhubctl)
echo "$*" >>"$FAKE_DIR/ssh-calls"
if [ -f "$FAKE_DIR/nouhubctl" ]; then echo "zsh:1: command not found: $2" >&2; exit 127; fi
[ "$*" = "second-mac $u -l 9-9" ] && exit 0
[ "$*" = "second-mac $u -l 9-9 -p 3 -a ${*: -1}" ] || { echo "unexpected ssh $*" >&2; exit 1; }
echo "${*: -1}" >"$FAKE_DIR/power"
echo "${*: -1}" >>"$FAKE_DIR/hub-calls"
[ "${*: -1}" = off ] && [ -f "$FAKE_DIR/breakreconnect" ] && touch "$FAKE_DIR/nomdns"
exit 0
EOF

cat >"$work/ui" <<'EOF'
#!/usr/bin/env python3
"""Fake `mise run ui` on Chess 0.7.7, printing trees in the real format. Play online lists an owner's
Game (Alex), an owner's cancelled Game (Bea) and an owner's code (OWNR-0000) before ours. `tap X Y`
taps by coordinates; `tap <label>` matches like the real tool (substring, tappable first). Any tap on
an owner's row, or any tap while an owner's board shows, is written to violations."""
import os, sys
d = os.environ["FAKE_DIR"]
def rd(n, default=""):
    try:
        return open(os.path.join(d, n)).read().strip()
    except FileNotFoundError:
        return default
def wr(n, v):
    open(os.path.join(d, n), "w").write(v + "\n")
with open(os.path.join(d, "ui-calls"), "a") as f:
    f.write(" ".join(sys.argv[1:]) + "\n")
page, code = rd("page", "home"), rd("code")
fax = os.path.exists(os.path.join(d, "fax"))
CHESS = "@ com.yarosz.chess/com.thelightphone.sdk.LightActivity"
def nodes():
    n = []  # (tappable, text, desc, x, y, action)
    if page == "launcher":
        return [(1, "Chess", "Chess", 540, 709, None)]
    back = (1, "", "Back", 80, 60, None)
    if page == "home":
        n = [(0, "Chess", "", 540, 60, None), (1, "Puzzles", "Puzzles", 500, 240, None),
             (1, "Play online", "Play online", 500, 528, "list"), (1, "Settings", "Settings", 500, 816, None)]
    elif page == "list":
        used = 3 + (1 if code else 0)
        n = [(0, f"Play online · {used} of 5", "", 540, 60, None), back,
             (1, "Alex · Your move", "Alex · Your move", 500, 192, "owner-game"),
             (1, "Bea · Game cancelled", "Bea · Game cancelled", 500, 336, "owner-game"),
             (1, "OWNR-0000 · Expires in 30h", "OWNR-0000 · Expires in 30 hours", 500, 480, "owner-code")]
        if code:
            n.append((1, f"{code} · Expires in 40h", f"{code} · Expires in 40 hours", 500, 624, "invite"))
        n.append((0, "To cancel a code, open it.", "", 500, 900, None))
        n.append((1, "FIND GAME", "Find game", 258, 1160, None))
        n.append((1, "FAX #", "Fax numbers", 914, 1160, "fax") if fax else (1, "CODE", "Code", 914, 1160, "codepage"))
    elif page == "codepage":
        n = [(0, "Share or enter a code", "", 540, 60, None), back,
             (1, "Create code", "Create code", 500, 192, "new"), (1, "Join game", "Join game", 500, 336, None)]
    elif page == "new":
        n = [(0, "New game", "", 540, 60, None), back, (1, "7", "7", 801, 560, None),
             (1, "CREATE CODE", "Create code", 540, 1160, "create")]
    elif page == "invite":
        confirming = os.path.exists(os.path.join(d, "confirming"))
        n = [(0, "Invite", "", 540, 60, None), back, (0, code, "", 540, 295, None),
             (0, "Tell your friend this code. It works once, for 48 hours.", "", 540, 472, None),
             (0, "Tap again to cancel" if confirming else "Expires in 48h", "", 540, 626, None),
             (1, "CANCEL", "Cancel this invite", 540, 1160, "cancel")]
    elif page == "board":
        n = [(0, "Alex", "", 540, 60, None), back, (1, "Resign", "Resign", 500, 1160, None)]
    return n
def show():
    print("@ com.thelightphone.sdk.emulator/.MainActivity" if page == "launcher" else CHESS)
    for t, text, desc, x, y, _ in nodes():
        parts = [f'"{text}"' if text else "", f"~{desc}" if desc else ""]
        print(f"{'*' if t else '':>2} {' '.join(p for p in parts if p)}  ({x},{y})")
    print("(* tappable  F focused  ✓ checked  E editable  ~label  #id)")
def act(node):
    global page
    if page == "board":
        open(os.path.join(d, "violations"), "a").write("tapped on an owner's board\n")
    action = node[5]
    if action in ("owner-game", "owner-code"):
        open(os.path.join(d, "violations"), "a").write(f"tapped {node[1]}\n")
        page = "board" if action == "owner-game" else "owner-invite"
    elif action == "create":
        made = int(rd("made", "0")) + 1
        wr("made", str(made)); wr("code", f"TEST-{made:04d}"); page = "invite"
    elif action == "cancel":
        if os.path.exists(os.path.join(d, "confirming")):
            os.remove(os.path.join(d, "confirming")); wr("code", ""); page = "list"
        else:
            open(os.path.join(d, "confirming"), "w").close()
    elif action:
        page = action
    wr("page", page)
args = sys.argv[1:]
if not args:
    show(); sys.exit(0)
if args[0] == "key":
    if args[1] == "home":
        if page != "launcher":
            wr("lastpage", page)
        wr("page", "launcher")
    elif args[1] == "back":
        nxt = {"board": "list", "owner-invite": "list", "list": "home", "codepage": "list", "new": "codepage",
               "invite": "codepage", "home": "launcher"}.get(page, page)
        if nxt == "launcher":
            wr("lastpage", "home")
        if os.path.exists(os.path.join(d, "confirming")):
            os.remove(os.path.join(d, "confirming"))
        wr("page", nxt)
    sys.exit(0)
if args[0] == "tap":
    rest = args[1:]
    if len(rest) == 2 and all(a.isdigit() for a in rest):
        hits = [n for n in nodes() if n[0] and (n[3], n[4]) == (int(rest[0]), int(rest[1]))]
    else:
        q = " ".join(rest).lower()
        hits = sorted((n for n in nodes() if q in n[1].lower() or q in n[2].lower()), key=lambda n: not n[0])
    if not hits:
        sys.exit(f'no element matches "{" ".join(rest)}"')
    act(hits[0])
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
chmod +x "$work/adb" "$work/ssh" "$work/ui" "$work/lease" "$work/dnssd"

run() { # <expected exit status> [env...]
  local want=$1
  shift
  set +e
  env FAKE_DIR="$f" BATTERY_ADB="$work/adb" BATTERY_SSH_CMD="$work/ssh" BATTERY_UI="$work/ui" LP3_LEASE_SH="$work/lease" \
    BATTERY_DNSSD="$work/dnssd" BATTERY_DNSSD_S=1 \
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
  echo on >"$f/power"; echo 19 >"$f/version"
  # The owner left Chess on one of their Games' boards: the first open lands there.
  echo launcher >"$f/page"; echo board >"$f/lastpage"
}
code_open() { [ -n "$(cat "$f/code" 2>/dev/null)" ]; }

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
[ ! -f "$f/violations" ] || fail "an owner's Game, board or code was tapped: $(cat "$f/violations")"
grep -qE '^tap [^0-9]' "$f/ui-calls" && fail "a tap by label (substring match) was used: taps must be exact, by coordinates"
[ "$(cat "$f/page")" = launcher ] && [ "$(cat "$f/lastpage")" = home ] || fail "Chess is not left on Home"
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
grep -q 'TEST-0009' "$work/out" && fail "the old code is printed as still open"
[ ! -f "$f/violations" ] || fail "an owner's Game, board or code was tapped: $(cat "$f/violations")"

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

# Fax numbers on (FAX # in place of CODE): stop with a clear message, nothing tapped but Play online.
reset
touch "$f/fax"
run 1
grep -q 'FAX #' "$work/out" || fail "fax numbers on is not reported"
[ ! -f "$f/made" ] && [ ! -f "$f/violations" ] || fail "fax numbers on still makes a code or taps an owner's row"

# uhubctl not found over ssh: stops before the phone, the lease or Chess, with a stop line in log.txt.
reset; touch "$f/nouhubctl"
run 1
grep -q 'stop: uhubctl -l 9-9 fails over ssh' "$work/run/log.txt" || fail "no stop line for a missing uhubctl in log.txt"
grep -q 'stopped: status 1' "$work/run/log.txt" || fail "no 'stopped: status' line in log.txt"
[ ! -f "$f/lease-calls" ] || fail "a missing uhubctl still renews the lease"
[ ! -f "$f/made" ] || fail "a missing uhubctl still makes a code"
grep -q '^tap' "$f/ui-calls" 2>/dev/null && fail "a missing uhubctl still taps"
grep -q 'shell' "$f/adb-calls" 2>/dev/null && fail "a missing uhubctl still talks to the phone"
# BATTERY_UHUBCTL is the path used for every hub call.
reset; echo /opt/x/uhubctl >"$f/uhubctl"
run 1 BATTERY_LEASE_HOLDER=someone-else BATTERY_UHUBCTL=/opt/x/uhubctl
grep -q 'take the LP3 lease' "$work/out" || fail "BATTERY_UHUBCTL: $(tail -1 "$work/out")"
grep -qx 'second-mac /opt/x/uhubctl -l 9-9 -p 3 -a on' "$f/ssh-calls" || fail "BATTERY_UHUBCTL is not used by hub()"
# Stopped in the middle of a window (power off): the trap powers the phone and logs the stop.
reset
env FAKE_DIR="$f" BATTERY_ADB="$work/adb" BATTERY_SSH_CMD="$work/ssh" BATTERY_UI="$work/ui" LP3_LEASE_SH="$work/lease" \
  BATTERY_DNSSD="$work/dnssd" BATTERY_DNSSD_S=1 \
  BATTERY_SSH=second-mac BATTERY_HUB=9-9 BATTERY_PORT=3 BATTERY_LEASE_HOLDER=tester \
  BATTERY_WINDOW_S=600 BATTERY_TOPUP_S=0 BATTERY_POLL_S=0 BATTERY_RECONNECT_S=1 BATTERY_CHARGE_S=1 \
  BATTERY_PROBE_S=1 BATTERY_ARM_WAIT_S=1 BATTERY_AGE_MIN_S=1 BATTERY_AGE_MAX_S=100000 \
  scripts/battery-run.sh FAKE123 "$work/run" >"$work/out" 2>&1 &
pid=$!
for _ in $(seq 300); do [ "$(cat "$f/power")" = off ] && break; sleep 0.1; done
[ "$(cat "$f/power")" = off ] || fail "mid-window stop: the window never started"
kill -TERM "$pid"; wait "$pid" 2>/dev/null || true
[ "$(cat "$f/power")" = on ] || fail "a stop in the middle of a window leaves the phone unpowered"
grep -q 'stopped: status 130' "$work/run/log.txt" || fail "no 'stopped: status 130' line after a kill"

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

# Not Light's signed 0.7.7, or no lease: refused before anything happens.
reset
echo 18 >"$f/version"
run 1
grep -q "not Light's signed 0.7.7" "$work/out" || fail "another versionCode is not refused"
reset
run 1 BATTERY_LEASE_HOLDER=someone-else
grep -q 'take the LP3 lease' "$work/out" || fail "a run without the lease is not refused"
! grep -q off "$f/hub-calls" 2>/dev/null || fail "a refused run powers the phone off"

# --rehearse: refused on a phone or a release build (it skips the lease; on Light's build the code would
# be a production one), and on an emulator with a debuggable Chess it makes the code and cancels it.
rehearse() { # <expected exit status>
  set +e
  env FAKE_DIR="$f" BATTERY_ADB="$work/adb" BATTERY_UI="$work/ui" BATTERY_POLL_S=0 \
    scripts/battery-run.sh --rehearse fake-phone:5555 "$work/run" >"$work/out" 2>&1
  status=$?
  set -e
  [ "$status" = "$1" ] || fail "--rehearse: exit $status, expected $1"
}
reset
touch "$f/connected"
echo 'DEBUGGABLE ' >"$f/debuggable"
rehearse 1
grep -q 'emulator only' "$work/out" || fail "--rehearse is not refused on a phone"
echo 1 >"$f/qemu"; rm "$f/debuggable"
rehearse 1
grep -q 'needs a debuggable' "$work/out" || fail "--rehearse is not refused on a release build"
[ ! -f "$f/made" ] || fail "a refused --rehearse makes a code"
echo 'DEBUGGABLE ' >"$f/debuggable"
rehearse 0
{ [ "$(cat "$f/made")" = 1 ] && ! code_open; } || fail "--rehearse on an emulator does not make and cancel a code"
[ ! -f "$f/violations" ] || fail "--rehearse tapped an owner's row: $(cat "$f/violations")"

echo "battery-test: OK"
