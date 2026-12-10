#!/usr/bin/env bash
# The battery run of docs/battery-plan.md with no person: six 4 h windows on the Light Phone III, on
# Light's signed Chess (versionCode 19, production), in the order ON OFF OFF ON ON OFF. ON is one pending
# friend code, made through Chess's UI and aged 6 h 30 min to 24 h, so the background sync runs hourly
# (NotificationRules.cadence); OFF is no code. The phone sits on a USB hub port
# that uhubctl on the second Mac switches (over ssh); adb reaches the phone over wireless debugging from
# this Mac only, found again by mDNS each time because its port can change.
#
#   scripts/battery-run.sh <serial> <run folder>
#
# Env (required): BATTERY_SSH, the second Mac's ssh target; BATTERY_HUB and BATTERY_PORT, uhubctl's
# -l and -p for the phone's port; BATTERY_LEASE_HOLDER, the holder of the LP3 lease you took; LP3_LEASE_SH,
# the lp3 plugin's lp3-lease.sh. Keep all of them, and the serial, out of the repo.
#
# Each window: power on and connect; for ON, make a code if none is young enough, for OFF cancel it;
# recharge to 100 %; for ON wait until the code is 6 h 30 min old; 30 min more on the charger; check the
# arm in JobScheduler; renew the lease; reset batterystats, power off, SLEEP, adb disconnect, wait 4 h (every
# minute the phone is back on adb is logged in adb-seen.txt), power on, reconnect within 30 min, dump,
# renew the lease. Once per run, before the first window, a 5 min probe records whether the shared adb
# server attaches the phone again by itself (adb-auto-connect.txt). A window is done when its folder holds `done` and no `void`; the script skips done windows, so
# rerunning it resumes, and an unfinished or void window is moved aside and run again (at most 3 tries).
# The run ends by releasing the lease. Exit 0 = six windows done; 1 = stopped (the phone is left powered).
# On any stop, Ctrl-C included, a trap cancels the code through the UI, or says it is still open (it
# expires 48 h after it was made). The code and when it was made are in code.txt in the run folder.
# Chess's data, its other Games and their boards are never touched: the only rows tapped are the code's.
#
# --rehearse makes a code on <adb serial> (an emulator with a debug build on staging; it refuses anything
# else: ro.kernel.qemu must be 1 and Chess debuggable) and cancels it
# through the same page-checked steps; with `hold` it waits after making it, so stopping it (Ctrl-C,
# kill) shows the trap cancel the code. No power, lease or mDNS.
#
# BATTERY_UHUBCTL is uhubctl's path on the second Mac (default uhubctl, which ssh's non-interactive shell
# may not find); the script checks it once (`uhubctl -l <hub>`) before anything else.
#
# BATTERY_WINDOW_S sets the window (default 14400, 4 h; 28800 when the phone has no Charge counter).
#
# connect() takes, in order: the transport the adb server already has attached for this serial (exactly
# one), adb's own mDNS, then macOS's dns-sd (BATTERY_DNSSD; empty turns it off), each call bounded to
# BATTERY_DNSSD_S (3 s) and refusing two services for one serial.
#
# For scripts/battery-test.sh only: BATTERY_ADB, BATTERY_SSH_CMD, BATTERY_UI replace adb, ssh and
# `mise run ui`; BATTERY_TOPUP_S, BATTERY_POLL_S, BATTERY_RECONNECT_S, BATTERY_CHARGE_S, BATTERY_PROBE_S,
# BATTERY_ARM_WAIT_S, BATTERY_AGE_MIN_S and BATTERY_AGE_MAX_S replace 30 min, the 60 s poll, the 30 min
# reconnect and 6 h charge deadlines, the 5 min auto-connect probe, the 6 h wait for OFF, and the code's
# 6 h 30 min and 24 h.
set -euo pipefail

usage="usage: scripts/battery-run.sh <serial> <run folder>
       scripts/battery-run.sh --rehearse <adb serial> <run folder> [hold]"
rehearse=""
if [ "${1:-}" = --rehearse ]; then
  rehearse=${4:-cycle}
  set -- "$2" "$3"
fi
[ $# -eq 2 ] && [ -n "$1" ] && [ -d "$2" ] || { echo "$usage" >&2; exit 2; }
serial=$1
run=$(cd "$2" && pwd)
# A stop goes to the terminal and to log.txt, since a detached run's terminal output may go unread.
die() {
  echo "battery: $1" >&2
  echo "battery: $(date -u +%FT%TZ) stop: $1" >>"$run/log.txt"
  exit 1
}
log() { echo "battery: $(date -u +%FT%TZ) $1" | tee -a "$run/log.txt"; }
if [ -z "$rehearse" ]; then
  for v in BATTERY_SSH BATTERY_HUB BATTERY_PORT BATTERY_LEASE_HOLDER LP3_LEASE_SH; do
    [ -n "${!v:-}" ] || die "$v is not set"
  done
fi

cd "$(git rev-parse --show-toplevel)"
adb="${BATTERY_ADB:-${ANDROID_HOME:-$HOME/Library/Android/sdk}/platform-tools/adb}"
ssh_cmd="${BATTERY_SSH_CMD:-ssh}"
uhubctl="${BATTERY_UHUBCTL:-uhubctl}"
dnssd="${BATTERY_DNSSD-dns-sd}"
dnssd_s=${BATTERY_DNSSD_S:-3}
ui_cmd="${BATTERY_UI:-mise run ui}"
window_s=${BATTERY_WINDOW_S:-14400}
topup_s=${BATTERY_TOPUP_S:-1800}
poll_s=${BATTERY_POLL_S:-60}
reconnect_s=${BATTERY_RECONNECT_S:-1800}
charge_s=${BATTERY_CHARGE_S:-21600}
probe_s=${BATTERY_PROBE_S:-300}
arm_wait_s=${BATTERY_ARM_WAIT_S:-21600}
age_min_s=${BATTERY_AGE_MIN_S:-23400}
age_max_s=${BATTERY_AGE_MAX_S:-86400}
version_code=19
pkg=com.yarosz.chess
code_file="$run/code.txt"
order=(on off off on on off)
target=""

a() { "$adb" -s "$target" "$@"; }
hub() { $ssh_cmd "$BATTERY_SSH" "$uhubctl" -l "$BATTERY_HUB" -p "$BATTERY_PORT" -a "$1" >/dev/null; }
battery_field() { a shell dumpsys battery | sed -n "s/^ *$1: *//p" | tr -d '\r' | head -1; }

# Runs dns-sd, which never exits by itself, for at most $dnssd_s seconds, then kills it.
dnssd_for() {
  local p
  "$dnssd" "$@" 2>/dev/null &
  p=$!
  sleep "$dnssd_s"
  kill "$p" 2>/dev/null || true
  wait "$p" 2>/dev/null || true
}

# The phone's _adb-tls-connect address as ip:port through macOS's mDNS (dns-sd), when adb's own mDNS
# lists nothing (adb 36's Openscreen listed the phone only some of the time on this Mac, 2026-12-09).
dnssd_address() {
  local inst host port ip
  [ -n "$dnssd" ] && command -v "$dnssd" >/dev/null || return 0
  inst=$(dnssd_for -B _adb-tls-connect._tcp local. | awk -v s="adb-$serial-" '$2 == "Add" && index($NF, s) == 1 { print $NF }' | sort -u)
  [ -n "$inst" ] || return 0
  if [ "$(wc -l <<<"$inst")" -gt 1 ]; then
    log "dns-sd lists more than one adb service for this serial: using none" >&2
    return 0
  fi
  read -r host port < <(dnssd_for -L "$inst" _adb-tls-connect._tcp local. |
    sed -n 's/.* can be reached at \(.*\)\.:\([0-9]*\) .*/\1 \2/p' | head -1)
  [ -n "${host:-}" ] && [ -n "${port:-}" ] || return 0
  ip=$(dnssd_for -G v4 "$host." | awk '$2 == "Add" && $NF ~ /^[0-9]+$/ && $(NF - 1) ~ /^[0-9.]+$/ { print $(NF - 1); exit }')
  [ -n "$ip" ] && echo "$ip:$port"
}

# The wireless transport (ip:port) the adb server already has attached whose phone has this serial,
# if exactly one does.
attached_address() {
  local t hits=()
  for t in $("$adb" devices | awk '$2 == "device" && $1 ~ /:[0-9]+$/ { print $1 }'); do
    [ "$("$adb" -s "$t" shell getprop ro.serialno 2>/dev/null | tr -d '\r')" = "$serial" ] && hits+=("$t")
  done
  if [ "${#hits[@]}" -gt 1 ]; then
    log "adb has more than one transport for this serial: using none" >&2
    return 0
  fi
  [ "${#hits[@]}" -eq 0 ] || echo "${hits[0]}"
}

# The phone's _adb-tls-connect address (ip:port), connected; within $1 seconds or fail. First the
# transport the server already has attached (its mDNS auto-connect may have done it); else adb's mDNS,
# which lists the phone only some of the time; else macOS's dns-sd.
connect() {
  local until=$((SECONDS + $1)) found
  while :; do
    found=$(attached_address)
    [ -n "$found" ] || found=$("$adb" mdns services 2>/dev/null | awk -v s="adb-$serial" \
      'index($1, s) == 1 && $2 ~ /_adb-tls-connect/ { print $3; exit }')
    [ -n "$found" ] || found=$(dnssd_address)
    if [ -n "$found" ]; then
      "$adb" connect "$found" >/dev/null 2>&1 || true
      if [ "$("$adb" -s "$found" get-state 2>/dev/null)" = device ]; then
        target=$found
        return 0
      fi
    fi
    [ "$SECONDS" -lt "$until" ] || return 1
    sleep "$poll_s"
  done
}

# Waits up to $2 seconds for `USB powered` to read $1.
wait_power() {
  local until=$((SECONDS + $2))
  until [ "$(battery_field 'USB powered')" = "$1" ]; do
    [ "$SECONDS" -lt "$until" ] || return 1
    sleep "$poll_s"
  done
}

renewed=0
# Renews the lease for 600 min, at most every 30 min unless $1 is "now".
renew() {
  if [ "${1:-}" = now ] || [ $((SECONDS - renewed)) -ge 1800 ]; then
    "$LP3_LEASE_SH" renew "$BATTERY_LEASE_HOLDER" 600 >/dev/null || die "lease renew failed: not your lease?"
    renewed=$SECONDS
  fi
}

# The arm in JobScheduler: the shortest Minimum latency of Chess's jobs. WorkManager registers
# friend-sync as a one-off job it enqueues again each period: about 15 min is "fast"; up to 70 min is
# "periodic" (the hourly band, or 30 min, or an hourly job updated mid-period); longer, or no Chess job,
# is "idle" (the owner's Games waiting more than 24 h ask for 3 h).
arm_now() {
  a shell dumpsys jobscheduler | tr -d '\r' | awk -v p="$pkg/" '
    /^ *JOB / { chess = index($0, p) > 0 }
    chess && /Minimum latency: \+/ {
      s = $0; sub(/.*Minimum latency: \+/, "", s); sub(/ .*/, "", s); t = 0
      while (match(s, /^[0-9]+(ms|d|h|m|s)/)) {
        u = substr(s, 1, RLENGTH); n = u + 0; unit = u; sub(/^[0-9]+/, "", unit)
        t += unit == "d" ? n * 86400 : unit == "h" ? n * 3600 : unit == "m" ? n * 60 : unit == "s" ? n : 0
        s = substr(s, RLENGTH + 1)
      }
      if (!found || t < min) { min = t; found = 1 }
    }
    END { print (!found ? "idle" : min <= 1200 ? "fast" : min <= 4200 ? "periodic" : "idle") }'
}

ui() { ANDROID_SERIAL=$target $ui_cmd "$@"; }
settle() { sleep "$((poll_s < 1 ? poll_s : 1))"; }
open_chess() {
  a shell input keyevent KEYCODE_WAKEUP
  a shell am start -n "$(a shell cmd package resolve-activity --brief $pkg | tr -d '\r' | tail -1)" >/dev/null 2>&1
  settle
}

# Reads the screen into $activity and $nodes: one line per element, tab-separated: tappable (1/0),
# text, spoken label, x, y, from the `mise run ui` tree.
screen() {
  local tree
  tree=$(ui 2>/dev/null) || tree=""
  activity=$(sed -n 's/^@ //p' <<<"$tree" | head -1)
  nodes=$(awk '/^@ / || /^\(\* tappable/ { next }
    { t = ($0 ~ /^ *\*/) ? 1 : 0; text = ""; desc = ""; x = ""; y = ""
      if (match($0, /"[^"]*"/)) text = substr($0, RSTART + 1, RLENGTH - 2)
      if (match($0, / ~[^#(]*/)) { desc = substr($0, RSTART + 2, RLENGTH - 2); sub(/ +$/, "", desc) }
      if (match($0, /\([0-9]+,[0-9]+\)$/)) { split(substr($0, RSTART + 1, RLENGTH - 2), xy, ","); x = xy[1]; y = xy[2] }
      print t "\t" text "\t" desc "\t" x "\t" y }' <<<"$tree")
}
# The page title: the first plain text in the top bar.
title() { awk -F'\t' '$1 == 0 && $2 != "" && $5 != "" && $5 <= 120 { print $2; exit }' <<<"$nodes"; }
has_text() { awk -F'\t' -v t="$1" '$2 == t { f = 1 } END { exit !f }' <<<"$nodes"; }
has_back() { awk -F'\t' '$1 == 1 && $3 == "Back" { f = 1 } END { exit !f }' <<<"$nodes"; }
in_chess() { [[ $activity == "$pkg/"* ]]; }
on_home() { in_chess && [ "$(title)" = Chess ] && ! has_back; }
on_list() { in_chess && [[ $(title) == "Play online" || $(title) == "Play online · "* ]]; }
on_page() { in_chess && [ "$(title)" = "$1" ]; }
on_invite() { on_page Invite && has_text "$1" && has_text "Tell your friend this code. It works once, for 48 hours."; }

# Taps the one tappable element whose text or spoken label is exactly $1 (any case), by its
# coordinates; fails, tapping nothing, when there is none. Never a substring: a near miss could be
# a row of the owner's Games.
tap_exact() {
  local xy
  xy=$(awk -F'\t' -v l="$1" 'BEGIN { l = tolower(l) } $1 == 1 && (tolower($2) == l || tolower($3) == l) { print $4, $5; exit }' <<<"$nodes")
  [ -n "$xy" ] || return 1
  # shellcheck disable=SC2086
  ui tap $xy >/dev/null 2>&1 || return 1
  settle
}
# The code's own row on Play online: its text is the code, or the code then " · " and its state.
tap_code_row() {
  local xy
  xy=$(awk -F'\t' -v c="$1" '$1 == 1 && ($2 == c || index($2, c " · ") == 1) { print $4, $5; exit }' <<<"$nodes")
  [ -n "$xy" ] || return 1
  # shellcheck disable=SC2086
  ui tap $xy >/dev/null 2>&1 || return 1
  settle
}

# Chess's Home (title "Chess", no back arrow), by system back, at most 8 steps. Chess reopens on its
# last page; the run always leaves it on Home, so only the first open can land elsewhere (the plan asks
# the owner to leave it on Home), and then nothing is tapped on that page: only back.
reach_home() {
  local i
  for i in 1 2 3 4 5 6 7 8; do
    screen
    if ! in_chess; then
      open_chess
      continue
    fi
    on_home && return 0
    log "Chess on \"$(title)\", not Home: back"
    ui key back >/dev/null 2>&1 || true
    settle
  done
  return 1
}
leave_on_home() { reach_home || true; ui key home >/dev/null 2>&1 || true; }
open_list() {
  reach_home || return 1
  tap_exact "Play online" || tap_exact "Play online*" || return 1
  screen
  on_list
}
code_age() { echo $(($(date +%s) - $(cut -d' ' -f2 "$code_file"))); }

# Home, Play online, CODE, Create code (the row), CREATE CODE (the bar), each on the page it belongs
# to; the code is read from its own invite page only.
create_code() {
  local i code=""
  open_list || die "Play online not reached from Home"
  if awk -F'\t' '$1 == 1 && (tolower($2) == "fax #" || $3 == "Fax numbers") { f = 1 } END { exit !f }' <<<"$nodes"; then
    leave_on_home
    die "Play online shows FAX # (fax numbers on): this plan makes codes through CODE only; turn beta's fax numbers off or amend the plan"
  fi
  tap_exact Code || { leave_on_home; die "no CODE on Play online (at its cap of five?)"; }
  screen
  { on_page "Share or enter a code" && tap_exact "Create code"; } || { leave_on_home; die "not on Share or enter a code"; }
  screen
  { on_page "New game" && tap_exact "Create code"; } || { leave_on_home; die "not on New game"; }
  for i in $(seq 30); do
    screen
    if on_page Invite && has_text "Tell your friend this code. It works once, for 48 hours."; then
      code=$(awk -F'\t' '$2 ~ /^[0-9A-Z][0-9A-Z][0-9A-Z][0-9A-Z]-[0-9A-Z][0-9A-Z][0-9A-Z][0-9A-Z]$/ { print $2; exit }' <<<"$nodes")
      [ -n "$code" ] && break
    fi
    sleep "$((poll_s < 2 ? poll_s : 2))"
  done
  [ -n "$code" ] || { leave_on_home; die "no invite page with a code after CREATE CODE"; }
  echo "$code $(date +%s)" >"$code_file"
  leave_on_home
  log "friend code made; ON windows start once it is $age_min_s s old"
}

# Home, Play online, the code's own row, then CANCEL twice on the invite page showing this code (the
# second confirms). Done when Play online no longer lists the code. Returns 1, tapping nothing more,
# when a page is not the expected one.
cancel_code() {
  local code i
  code=$(cut -d' ' -f1 "$code_file")
  open_list || { leave_on_home; return 1; }
  if tap_code_row "$code"; then
    screen
    { on_invite "$code" && tap_exact Cancel; } || { leave_on_home; return 1; }
    screen
    { on_invite "$code" && has_text "Tap again to cancel" && tap_exact Cancel; } || { leave_on_home; return 1; }
  fi
  for i in $(seq 12); do
    open_list || { leave_on_home; return 1; }
    if ! awk -F'\t' -v c="$code" '$2 == c || index($2, c " · ") == 1 { f = 1 } END { exit !f }' <<<"$nodes"; then
      leave_on_home
      rm -f "$code_file"
      log "friend code cancelled"
      return 0
    fi
    sleep "$((poll_s < 10 ? poll_s : 10))"
  done
  leave_on_home
  return 1
}

# Any stop: cancel the code if there is one, or say it is still open.
on_exit() {
  local status=$?
  trap - EXIT
  # Any stop leaves the phone powered, also one in the middle of a window.
  [ "$status" -eq 0 ] || hub on 2>/dev/null || true
  if [ "$status" -ne 0 ] && [ -f "$code_file" ]; then
    if { [ -n "$target" ] && [ "$("$adb" -s "$target" get-state 2>/dev/null)" = device ]; } || connect "$((reconnect_s < 120 ? reconnect_s : 120))"; then
      cancel_code || true
    fi
    [ -f "$code_file" ] && echo "battery: friend code $(cut -d' ' -f1 "$code_file") is still open: cancel it in" \
      "Chess (Play online, the code, CANCEL twice); it expires 48 h after it was made" >&2
  fi
  [ "$status" -eq 0 ] || echo "battery: $(date -u +%FT%TZ) stopped: status $status" >>"$run/log.txt"
  exit "$status"
}
trap on_exit EXIT
trap 'exit 130' INT TERM

# For ON: a code that will still be under 24 h old when the window ends, made now if needed. For OFF:
# no code, and JobScheduler idle within $arm_wait_s (the owner's Games may ask faster for a while).
prepare_arm() {
  local until
  if [ "$1" = on ]; then
    # 4 h of margin for the recharge and the 30 min on the charger before the window starts.
    if [ -f "$code_file" ] && [ "$(code_age)" -gt $((age_max_s - window_s - 14400)) ]; then
      cancel_code || die "could not cancel the old friend code"
    fi
    [ -f "$code_file" ] || create_code
  else
    if [ -f "$code_file" ]; then cancel_code || die "could not cancel the friend code"; fi
    until=$((SECONDS + arm_wait_s))
    until [ "$(arm_now)" = idle ]; do
      [ "$SECONDS" -lt "$until" ] || die "OFF not reached: JobScheduler shows $(arm_now) after ${arm_wait_s}s"
      renew
      sleep "$poll_s"
    done
  fi
}

# For ON, after the recharge: wait for the code's age, then JobScheduler must show the periodic job.
check_arm() {
  local i
  if [ "$1" = on ]; then
    until [ "$(code_age)" -ge "$age_min_s" ]; do
      renew
      sleep "$poll_s"
    done
    for i in $(seq 12); do
      [ "$(arm_now)" = periodic ] && return 0
      sleep "$((poll_s < 10 ? poll_s : 10))"
    done
    die "ON not reached: the code is $(code_age) s old, JobScheduler shows $(arm_now)"
  fi
  [ "$(arm_now)" = idle ] || die "OFF lost before the window: JobScheduler shows $(arm_now)"
}

power_on() {
  hub on
  connect "$reconnect_s" || die "phone not on adb within ${reconnect_s}s of power on"
  wait_power true 60 || die "uhubctl on, but the phone does not report USB powered"
}

# Level 100, within $charge_s.
charge() {
  local until=$((SECONDS + charge_s))
  until [ "$(battery_field level)" = 100 ]; do
    [ "$SECONDS" -lt "$until" ] || die "not at 100 % after ${charge_s}s on the charger"
    renew
    sleep "$poll_s"
  done
}

attached() { "$adb" devices | awk '{ print $1 }' | grep -qxF "$target"; }

# Once per run: after `adb disconnect`, does the shared adb server attach the phone again by itself
# (mDNS auto-connect of _adb-tls-connect)? Watched for $probe_s; the answer goes in adb-auto-connect.txt.
probe_auto_connect() {
  local start=$SECONDS
  "$adb" disconnect "$target" >/dev/null 2>&1 || true
  while [ $((SECONDS - start)) -lt "$probe_s" ]; do
    sleep "$poll_s"
    if attached; then
      echo "yes, after $((SECONDS - start)) s" >"$run/adb-auto-connect.txt"
      log "the adb server attaches the phone again by itself: windows record it, the same in both arms"
      return 0
    fi
  done
  echo "no, in $probe_s s" >"$run/adb-auto-connect.txt"
  connect "$reconnect_s" || die "phone not back on adb after the auto-connect probe"
}

# The wait. The adb server may attach the phone again (probe_auto_connect); the script does not fight
# it, since a disconnect per minute costs a handshake each. adb-seen.txt gets one line per poll attached.
wait_window() {
  local w=$1 until=$((SECONDS + window_s))
  while [ "$SECONDS" -lt "$until" ]; do
    sleep "$poll_s"
    if attached; then date -u +%FT%TZ >>"$w/adb-seen.txt"; fi
  done
}

run_window() { # <folder> <arm>
  local w=$1 arm=$2 k
  mkdir -p "$w"
  power_on
  prepare_arm "$arm"
  charge
  if [ "$arm" = on ]; then check_arm on; fi
  log "at 100 %, $topup_s s more on the charger"
  sleep "$topup_s"
  check_arm "$arm"
  renew now
  if [ "$arm" = on ]; then
    if [ $(($(code_age) + window_s)) -gt "$age_max_s" ]; then
      echo "the code would pass $age_max_s s during the window" >"$w/void"
      touch "$w/done"
      log "$(basename "$w") not started: the code is too old; a new one is made"
      return 0
    fi
    echo "code age at start: $(code_age) s" >"$w/code-age.txt"
  fi
  a shell dumpsys battery >"$w/battery-start.txt"
  for k in system:screen_brightness system:screen_brightness_mode global:wifi_on global:bluetooth_on \
    global:airplane_mode_on global:mobile_data global:adb_wifi_enabled; do
    printf '%s=%s\n' "$k" "$(a shell settings get "${k%%:*}" "${k#*:}" | tr -d '\r')"
  done >"$w/settings.txt"
  a shell am get-standby-bucket $pkg >"$w/bucket-start.txt"
  a shell dumpsys jobscheduler >"$w/jobs-start.txt"
  a shell dumpsys batterystats --reset >/dev/null
  hub off
  wait_power false 60 || { hub on; die "uhubctl off, but the phone still reports USB powered"; }
  date -u +%FT%TZ >"$w/start.txt"
  a shell dumpsys battery >"$w/battery-unplugged.txt"
  a shell input keyevent KEYCODE_SLEEP
  "$adb" disconnect "$target" >/dev/null 2>&1 || true
  log "$(basename "$w") started, $arm, ${window_s}s on battery"

  wait_window "$w"

  hub on
  date -u +%FT%TZ >"$w/end.txt"
  if ! connect "$reconnect_s"; then
    echo "no adb within ${reconnect_s}s of power on" >"$w/void"
    die "$(basename "$w"): phone not back on adb within ${reconnect_s}s; window void, phone left powered"
  fi
  a shell dumpsys batterystats >"$w/batterystats.txt"
  a shell dumpsys batterystats --checkin >"$w/checkin.txt"
  a shell dumpsys battery >"$w/battery-end.txt"
  a shell dumpsys jobscheduler >"$w/jobs.txt"
  a shell am get-standby-bucket $pkg >"$w/bucket-end.txt"
  renew now
  touch "$w/done"
  log "$(basename "$w") ended, on adb for $(cat "$w/adb-seen.txt" 2>/dev/null | wc -l | tr -d ' ') polls of ${poll_s}s"
}

if [ -n "$rehearse" ]; then
  target=$serial
  # shellcheck disable=SC2329 # the trap calls it
  hub() { :; }
  [ "$(a get-state 2>/dev/null)" = device ] || die "$target is not attached"
  # Never a phone: rehearsal skips the lease, and on Light's build it would make a production code.
  [ "$(a shell getprop ro.kernel.qemu | tr -d '\r')" = 1 ] || die "--rehearse runs on an emulator only: $target is not one"
  a shell dumpsys package $pkg | grep pkgFlags | grep -q DEBUGGABLE \
    || die "--rehearse needs a debuggable (staging) Chess on $target, not a release build"
  create_code
  if [ "$rehearse" = hold ]; then
    log "holding the code; stop this to see the trap cancel it"
    while :; do sleep 5; done
  fi
  cancel_code || die "could not cancel the friend code"
  exit 0
fi

"$ssh_cmd" "$BATTERY_SSH" "$uhubctl" -l "$BATTERY_HUB" >/dev/null 2>&1 \
  || die "$uhubctl -l $BATTERY_HUB fails over ssh to $BATTERY_SSH: not on its PATH there? (BATTERY_UHUBCTL takes a full path)"
hub on
connect "$reconnect_s" || die "phone $serial not found by adb mdns services (_adb-tls-connect)"
[ "$(a shell getprop ro.product.model | tr -d '\r')" = TLP301 ] || die "$target is not a Light Phone III"
a shell dumpsys package $pkg | grep -qE "versionCode=$version_code([^0-9]|\$)" \
  || die "$pkg is not Light's signed 0.7.7 (versionCode $version_code)"
a shell dumpsys package $pkg | grep pkgFlags | grep -q DEBUGGABLE && die "$pkg is debuggable: not Light's signed build"
"$LP3_LEASE_SH" renew "$BATTERY_LEASE_HOLDER" 600 >/dev/null || die "take the LP3 lease as $BATTERY_LEASE_HOLDER first"
renewed=$SECONDS
[ -f "$run/adb-auto-connect.txt" ] || probe_auto_connect

i=0
while [ "$i" -lt 6 ]; do
  arm=${order[$i]}
  w="$run/w$((i + 1))-$arm"
  if [ -f "$w/done" ] && [ ! -f "$w/void" ]; then i=$((i + 1)); continue; fi
  tries=$(find "$run" -maxdepth 1 -name "$(basename "$w").void-*" | wc -l | tr -d ' ')
  [ "$tries" -lt 3 ] || die "$(basename "$w") void 3 times: stop and look"
  if [ -d "$w" ]; then mv "$w" "$w.void-$((tries + 1))"; fi
  run_window "$w" "$arm"
done
if [ -f "$code_file" ]; then cancel_code || die "could not cancel the friend code at the end"; fi
hub on
"$LP3_LEASE_SH" release "$BATTERY_LEASE_HOLDER" >/dev/null || true
log "six windows done; lease released"
