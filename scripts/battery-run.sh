#!/usr/bin/env bash
# The battery run of docs/battery-plan.md with no person: six 4 h windows on the Light Phone III,
# Chess's background sync ON or OFF in the order ON OFF OFF ON ON OFF. The phone sits on a USB hub port
# that uhubctl on the second Mac switches (over ssh); adb reaches the phone over wireless debugging from
# this Mac only, found again by mDNS each time because its port can change.
#
#   scripts/battery-run.sh <serial> <run folder>
#
# Env (required): BATTERY_SSH, the second Mac's ssh target; BATTERY_HUB and BATTERY_PORT, uhubctl's
# -l and -p for the phone's port; BATTERY_LEASE_HOLDER, the holder of the LP3 lease you took; LP3_LEASE_SH,
# the lp3 plugin's lp3-lease.sh. Keep all of them, and the serial, out of the repo.
#
# Each window: power on and connect, recharge to 100 % and 30 min more, renew the lease, switch the arm
# and check it in JobScheduler, reset batterystats, power off, SLEEP, adb disconnect, wait 4 h (a
# reconnect of the phone by anything is logged and voids the window), power on, reconnect within 30 min,
# dump. A window is done when its folder holds `done` and no `void`; the script skips done windows, so
# rerunning it resumes, and an unfinished or void window is moved aside and run again (at most 3 tries).
# The run ends by releasing the lease. Exit 0 = six windows done; 1 = stopped (the phone is left powered).
#
# BATTERY_WINDOW_S sets the window (default 14400, 4 h; 28800 when the phone has no Charge counter).
#
# For scripts/battery-test.sh only: BATTERY_ADB, BATTERY_SSH_CMD, BATTERY_UI replace adb, ssh and
# `mise run ui`; BATTERY_TOPUP_S, BATTERY_POLL_S, BATTERY_RECONNECT_S and BATTERY_CHARGE_S replace
# 30 min, the 60 s poll, and the 30 min reconnect and 6 h charge deadlines.
set -euo pipefail

usage="usage: scripts/battery-run.sh <serial> <run folder>"
[ $# -eq 2 ] && [ -n "$1" ] && [ -d "$2" ] || { echo "$usage" >&2; exit 2; }
serial=$1
run=$(cd "$2" && pwd)
die() { echo "battery: $1" >&2; exit 1; }
log() { echo "battery: $(date -u +%FT%TZ) $1" | tee -a "$run/log.txt"; }
for v in BATTERY_SSH BATTERY_HUB BATTERY_PORT BATTERY_LEASE_HOLDER LP3_LEASE_SH; do
  [ -n "${!v:-}" ] || die "$v is not set"
done

cd "$(git rev-parse --show-toplevel)"
adb="${BATTERY_ADB:-${ANDROID_HOME:-$HOME/Library/Android/sdk}/platform-tools/adb}"
ssh_cmd="${BATTERY_SSH_CMD:-ssh}"
ui="${BATTERY_UI:-mise run ui}"
window_s=${BATTERY_WINDOW_S:-14400}
topup_s=${BATTERY_TOPUP_S:-1800}
poll_s=${BATTERY_POLL_S:-60}
reconnect_s=${BATTERY_RECONNECT_S:-1800}
charge_s=${BATTERY_CHARGE_S:-21600}
pkg=com.yarosz.chess
order=(on off off on on off)
target=""

a() { "$adb" -s "$target" "$@"; }
hub() { $ssh_cmd "$BATTERY_SSH" uhubctl -l "$BATTERY_HUB" -p "$BATTERY_PORT" -a "$1" >/dev/null; }
battery_field() { a shell dumpsys battery | sed -n "s/^ *$1: *//p" | tr -d '\r' | head -1; }

# The phone's _adb-tls-connect address (ip:port) from mDNS, connected; within $1 seconds or fail.
connect() {
  local until=$((SECONDS + $1)) found
  while :; do
    found=$("$adb" mdns services 2>/dev/null | awk -v s="adb-$serial" \
      'index($1, s) == 1 && $2 ~ /_adb-tls-connect/ { print $3; exit }')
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

# Chess's periodic job at 15 min (on) or none (off), from JobScheduler.
arm_now() {
  a shell dumpsys jobscheduler | tr -d '\r' | awk -v p="$pkg/" '
    /^ *JOB #/ { chess = index($0, p) > 0 }
    chess && /interval=\+15m/ { on = 1 }
    chess && /Periodic|interval=/ { periodic = 1 }
    END { print on ? "on" : (periodic ? "other" : "off") }'
}

# Taps to the arm through Chess's own UI (labels from UiCopy), then waits up to 2 min for JobScheduler.
switch_arm() {
  local want=$1 i
  [ "$(arm_now)" = "$want" ] && return 0
  a shell input keyevent KEYCODE_WAKEUP
  a shell am start -n "$(a shell cmd package resolve-activity --brief $pkg | tr -d '\r' | tail -1)" >/dev/null
  local steps=(tap "Play online" "then" tap "Find an opponent" "then" tap "Cancel" "then" tap "Cancel")
  [ "$want" = on ] && steps=(tap "Play online" "then" tap "Find game" "then" tap "7" "then" tap "Find opponent")
  ANDROID_SERIAL=$target $ui "${steps[@]}" "then" key home >/dev/null
  for i in $(seq 12); do
    [ "$(arm_now)" = "$want" ] && return 0
    sleep "$((poll_s < 10 ? poll_s : 10))"
  done
  return 1
}

# Power on, connect, then level 100 and $topup_s more.
charge() {
  hub on
  connect "$reconnect_s" || die "phone not on adb within ${reconnect_s}s of power on"
  wait_power true 60 || die "uhubctl on, but the phone does not report USB powered"
  local until=$((SECONDS + charge_s))
  until [ "$(battery_field level)" = 100 ]; do
    [ "$SECONDS" -lt "$until" ] || die "not at 100 % after ${charge_s}s on the charger"
    sleep "$poll_s"
  done
  log "at 100 %, $topup_s s more on the charger"
  sleep "$topup_s"
}

# Watches for the phone on adb during the wait: anything connecting it holds the radio, so it voids the window.
wait_window() {
  local w=$1 until=$((SECONDS + window_s))
  while [ "$SECONDS" -lt "$until" ]; do
    sleep "$poll_s"
    if "$adb" devices | awk '{ print $1 }' | grep -qxF "$target"; then
      date -u +%FT%TZ >>"$w/adb-seen.txt"
      "$adb" disconnect "$target" >/dev/null 2>&1 || true
    fi
  done
}

run_window() { # <folder> <arm>
  local w=$1 arm=$2 k
  mkdir -p "$w"
  charge
  "$LP3_LEASE_SH" renew "$BATTERY_LEASE_HOLDER" 600 >/dev/null || die "lease renew failed: not your lease?"
  switch_arm "$arm" || die "arm $arm not reached: JobScheduler shows $(arm_now)"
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
  if [ -f "$w/adb-seen.txt" ]; then echo "the phone was on adb during the window" >"$w/void"; fi
  touch "$w/done"
  log "$(basename "$w") ended$([ -f "$w/void" ] && echo ", void: $(cat "$w/void")")"
}

hub on
connect "$reconnect_s" || die "phone $serial not found by adb mdns services (_adb-tls-connect)"
[ "$(a shell getprop ro.product.model | tr -d '\r')" = TLP301 ] || die "$target is not a Light Phone III"
a shell dumpsys package $pkg | grep -q 'versionCode=' || die "$pkg is not installed"
a shell dumpsys package $pkg | grep pkgFlags | grep -q DEBUGGABLE && die "$pkg is debuggable: install the benchmark build"
"$LP3_LEASE_SH" renew "$BATTERY_LEASE_HOLDER" 600 >/dev/null || die "take the LP3 lease as $BATTERY_LEASE_HOLDER first"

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
hub on
"$LP3_LEASE_SH" release "$BATTERY_LEASE_HOLDER" >/dev/null || true
log "six windows done; lease released"
