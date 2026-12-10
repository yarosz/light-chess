#!/usr/bin/env bash
# The battery run of docs/battery-plan.md with no person: six 4 h windows on the Light Phone III, on
# Light's signed Chess (versionCode 19, production), with Chess as the owner left it. Nothing is made,
# played or tapped in Chess, and Chess is never opened: each window counts the runs of Chess's
# background job and the battery used, and `--fit` fits one against the other. The phone sits on a USB
# hub port that uhubctl on the second Mac switches (over ssh); adb reaches the phone over wireless
# debugging from this Mac only, found again each time because its port can change.
#
#   scripts/battery-run.sh <serial> <run folder>
#   scripts/battery-run.sh --fit <run folder>
#
# Env (required): BATTERY_SSH, the second Mac's ssh target; BATTERY_HUB and BATTERY_PORT, uhubctl's
# -l and -p for the phone's port; BATTERY_UHUBCTL, uhubctl's path there (default uhubctl, which ssh's
# non-interactive shell may not find), checked once before anything else; BATTERY_LEASE_HOLDER, the
# holder of the LP3 lease you took; LP3_LEASE_SH, the lp3 plugin's lp3-lease.sh;
# BATTERY_REMINDERS_OFF=owner-confirmed: the owner turned Deadline Reminders off for the run. It is the
# owner's setting: the script never changes it, and cannot read it (a release build's data is private,
# and the Notifications page would mean opening Chess). Keep all of them, and the serial, out of the
# repo.
#
# The lease: the one you took on this Mac, plus its mirror on the second Mac (~/.cache/lp3-lease there,
# holder "<holder>, mirror"), which the script writes when absent or its own, renews with the lease
# (600 min, every 30 min while it waits and at each window's start and end), and removes with it. The
# script releases both at the end and on any stop.
#
# Each window: power on and connect; recharge to 100 %; 30 min more on the charger; renew the lease;
# dumps; reset batterystats, power off, SLEEP, adb disconnect, wait 4 h (every minute the phone is back
# on adb is logged in adb-seen.txt); reconnect on battery (5 min) to read the Charge counter, then power
# on (or power on first, and the window has only batterystats' whole-mAh Discharge), dump, count Chess's
# job runs, renew. Once per run, before the first window, a 5 min probe records whether the shared adb
# server attaches the phone again by itself (adb-auto-connect.txt). A window is done when its folder
# holds `done` and no `void`; the script skips done windows, so rerunning it resumes, and an unfinished
# or void window is moved aside and run again (at most 3 tries). Exit 0 = six windows done; 1 = stopped.
# Every stop is logged in log.txt and leaves the phone powered.
#
# connect() takes, in order: the transport the adb server already has attached for this serial (exactly
# one), adb's own mDNS, then macOS's dns-sd (BATTERY_DNSSD; empty turns it off), each call bounded to
# BATTERY_DNSSD_S (3 s) and refusing two services for one serial.
#
# BATTERY_WINDOW_S sets the window (default 14400, 4 h; 28800 when the phone has no Charge counter).
#
# For scripts/battery-test.sh only: BATTERY_ADB and BATTERY_SSH_CMD replace adb and ssh;
# BATTERY_TOPUP_S, BATTERY_POLL_S, BATTERY_RECONNECT_S, BATTERY_CHARGE_S, BATTERY_PROBE_S and
# BATTERY_EARLY_S replace 30 min, the 60 s poll, the 30 min reconnect and 6 h charge deadlines, the
# 5 min auto-connect probe and the 5 min reconnect on battery.
set -euo pipefail

if [ "${1:-}" = --fit ]; then
  [ $# -eq 2 ] && [ -d "$2" ] || { echo "usage: scripts/battery-run.sh --fit <run folder>" >&2; exit 2; }
  fit=1
  set -- "" "$2"
else
  fit=""
  [ $# -eq 2 ] && [ -n "$1" ] && [ -d "$2" ] || {
    echo "usage: scripts/battery-run.sh <serial> <run folder> | --fit <run folder>" >&2
    exit 2
  }
fi
serial=$1
run=$(cd "$2" && pwd)
die() {
  echo "battery: $1" >&2
  echo "battery: $(date -u +%FT%TZ) stop: $1" >>"$run/log.txt"
  exit 1
}
log() { echo "battery: $(date -u +%FT%TZ) $1" | tee -a "$run/log.txt"; }

# The fit (docs/battery-plan.md, "How to compute the answer"): battery used per hour against Chess's job
# runs per hour over the good windows, by least squares. The slope is the cost of one run (one check),
# the intercept the phone's drain with no check. Prints the table, the slope with its 95 % interval, the
# 15-minute case (INFERRED), the spread of runs the slope needed, and the verdict against 2 %/day.
if [ -n "$fit" ]; then
  for w in "$run"/w[1-6]; do
    [ -f "$w/done" ] && [ ! -f "$w/void" ] && [ -f "$w/window.txt" ] || continue
    echo "$(basename "$w") $(tr '\n' ' ' <"$w/window.txt") seen=$(grep -c . "$w/adb-seen.txt" 2>/dev/null || true)"
  done | awk '
    function v(k,   i, kv) { for (i = 2; i <= NF; i++) { split($i, kv, "="); if (kv[1] == k) return kv[2] } return "" }
    { n++; name[n] = $1; secs[n] = v("seconds"); runs[n] = v("runs"); uah[n] = v("used_uah"); mah[n] = v("discharge_mah")
      scr[n] = v("screen_on_s"); jms[n] = v("job_ms"); seen[n] = v("seen"); cap = v("capacity_mah"); if (uah[n] == "") nocounter = 1 }
    END {
      if (n == 0) { print "no done windows with window.txt"; exit 1 }
      # A window is left out when its screen was on over a minute, or its minutes on adb differ from the
      # median by more than 30 (the condition was not held the same).
      m = 0; for (i = 1; i <= n; i++) s[++m] = seen[i] + 0
      for (i = 1; i <= m; i++) for (j = i + 1; j <= m; j++) if (s[j] < s[i]) { t = s[i]; s[i] = s[j]; s[j] = t }
      med = m % 2 ? s[(m + 1) / 2] : (s[m / 2] + s[m / 2 + 1]) / 2
      src = nocounter ? "batterystats Discharge (whole mAh)" : "Charge counter"
      printf "window  hours  runs  job s/run  runs/h  used mAh  mAh/h   (used from: %s)\n", src
      k = 0
      for (i = 1; i <= n; i++) {
        h = secs[i] / 3600; used = nocounter ? mah[i] : uah[i] / 1000
        why = scr[i] > 60 ? "left out: screen on " scr[i] " s" : (seen[i] - med > 30 || med - seen[i] > 30) ? "left out: " seen[i] " min on adb, median " med : ""
        printf "%-6s  %5.2f  %4d  %9.2f  %6.2f  %8.1f  %6.2f  %s\n", name[i], h, runs[i], (runs[i] ? jms[i] / runs[i] / 1000 : 0), runs[i] / h, used, used / h, why
        if (why == "") { k++; x[k] = runs[i] / h; y[k] = used / h }
      }
      if (k < 3) { print "fewer than 3 good windows: no fit"; exit 1 }
      split("12.71 4.30 3.18 2.78 2.57 2.45 2.36 2.31 2.26 2.23", tt, " "); t = tt[k - 2 <= 10 ? k - 2 : 10]
      for (i = 1; i <= k; i++) { mx += x[i] / k; my += y[i] / k }
      for (i = 1; i <= k; i++) { sxx += (x[i] - mx) ^ 2; sxy += (x[i] - mx) * (y[i] - my) }
      cmax = 0.02 * cap / 96
      printf "capacity %d mAh; 2 %%/day at 96 checks a day is %.3f mAh per check\n", cap, cmax
      if (sxx == 0) {
        b = y[1] / x[1]; for (i = 2; i <= k; i++) if (y[i] / x[i] < b) b = y[i] / x[i]
        printf "every good window ran at %.2f runs/h: no slope. Bound, every mAh charged to the checks: %.3f mAh per check\n", mx, b
        printf "15-minute case below %.2f %%/day (INFERRED)\n", b * 96 / cap * 100
        print (b * 96 / cap * 100 <= 2 ? "verdict: pass (INFERRED, bound)" : "verdict: inconclusive (the bound is over 2 %/day; the runs need a spread)")
        exit 0
      }
      b = sxy / sxx; a = my - b * mx
      for (i = 1; i <= k; i++) r += (y[i] - a - b * x[i]) ^ 2
      sd = sqrt(r / (k - 2)); se = sd / sqrt(sxx); lo = b - t * se; hi = b + t * se
      printf "fit over %d windows: %.3f mAh per check (95 %%: %.3f to %.3f), %.2f mAh/h with no check; residual %.3f mAh/h; Sxx %.3f (runs/h)^2\n", k, b, lo, hi, a, sd, sxx
      if (lo > 0) printf "15-minute case: %.2f %%/day (95 %%: %.2f to %.2f) (INFERRED)\n", b * 96 / cap * 100, lo * 96 / cap * 100, hi * 96 / cap * 100
      else printf "below detection: a check costs less than %.3f mAh; the 15-minute case less than %.2f %%/day (INFERRED)\n", hi, (hi > 0 ? hi : 0) * 96 / cap * 100
      if (b > 0) printf "to resolve the slope the runs needed Sxx >= %.3f (runs/h)^2\n", (t * sd / b) ^ 2
      if (b < cmax) printf "for a verdict the runs needed Sxx >= %.3f (runs/h)^2\n", (t * sd / (cmax - b)) ^ 2
      print (hi * 96 / cap * 100 <= 2 ? "verdict: pass (INFERRED)" : lo * 96 / cap * 100 > 2 ? "verdict: fail (INFERRED)" : "verdict: inconclusive")
    }' | tee "$run/fit.txt"
  exit "${PIPESTATUS[1]}"
fi

for v in BATTERY_SSH BATTERY_HUB BATTERY_PORT BATTERY_LEASE_HOLDER LP3_LEASE_SH; do
  [ -n "${!v:-}" ] || die "$v is not set"
done
[ "${BATTERY_REMINDERS_OFF:-}" = owner-confirmed ] \
  || die "BATTERY_REMINDERS_OFF is not owner-confirmed: the owner turns Deadline Reminders off for the run (the script never changes it)"
case $BATTERY_LEASE_HOLDER in *"'"*) die "BATTERY_LEASE_HOLDER has a quote" ;; esac

cd "$(git rev-parse --show-toplevel)"
adb="${BATTERY_ADB:-${ANDROID_HOME:-$HOME/Library/Android/sdk}/platform-tools/adb}"
ssh_cmd="${BATTERY_SSH_CMD:-ssh}"
uhubctl="${BATTERY_UHUBCTL:-uhubctl}"
dnssd="${BATTERY_DNSSD-dns-sd}"
dnssd_s=${BATTERY_DNSSD_S:-3}
window_s=${BATTERY_WINDOW_S:-14400}
topup_s=${BATTERY_TOPUP_S:-1800}
poll_s=${BATTERY_POLL_S:-60}
reconnect_s=${BATTERY_RECONNECT_S:-1800}
early_s=${BATTERY_EARLY_S:-300}
charge_s=${BATTERY_CHARGE_S:-21600}
probe_s=${BATTERY_PROBE_S:-300}
version_code=19
pkg=com.yarosz.chess
target=""
leased=""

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


iso() { date -u -r "$1" +%FT%TZ 2>/dev/null || date -u -d "@$1" +%FT%TZ; }
mirror_holder="$BATTERY_LEASE_HOLDER, mirror"
# The mirror on the second Mac, written for 600 min when absent or ours; another holder's stops the run.
mirror_renew() {
  local now until
  now=$(date +%s)
  until=$((now + 36000))
  printf 'holder: %s\npurpose: battery run: 6 windows of 4 h, phone powered by script\nsince: %s\nuntil: %s\nuntil_epoch: %s\n' \
    "$mirror_holder" "$(iso "$now")" "$(iso "$until")" "$until" |
    $ssh_cmd "$BATTERY_SSH" "mkdir -p ~/.cache; h=\$(sed -n 's/^holder: //p' ~/.cache/lp3-lease 2>/dev/null); case \"\$h\" in '' | '$mirror_holder') cat >~/.cache/lp3-lease ;; *) cat >/dev/null; echo \"\$h\"; exit 3 ;; esac"
}
mirror_release() {
  $ssh_cmd "$BATTERY_SSH" "[ \"\$(sed -n 's/^holder: //p' ~/.cache/lp3-lease 2>/dev/null)\" = '$mirror_holder' ] && rm -f ~/.cache/lp3-lease; true"
}

renewed=0
# Renews the lease and its mirror for 600 min, at most every 30 min unless $1 is "now".
renew() {
  local other
  if [ "${1:-}" = now ] || [ $((SECONDS - renewed)) -ge 1800 ]; then
    "$LP3_LEASE_SH" renew "$BATTERY_LEASE_HOLDER" 600 >/dev/null || die "lease renew failed: not your lease?"
    other=$(mirror_renew) || die "the second Mac's lease is held by ${other:-someone else}"
    renewed=$SECONDS
  fi
}

# Any stop: the phone powered, both leases released, the stop logged.
on_exit() {
  local status=$?
  trap - EXIT
  [ "$status" -eq 0 ] || hub on 2>/dev/null || true
  if [ -n "$leased" ]; then
    "$LP3_LEASE_SH" release "$BATTERY_LEASE_HOLDER" >/dev/null 2>&1 || true
    mirror_release >/dev/null 2>&1 || true
    [ "$status" -eq 0 ] || echo "battery: $(date -u +%FT%TZ) lease and its mirror released" >>"$run/log.txt"
  fi
  [ "$status" -eq 0 ] || echo "battery: $(date -u +%FT%TZ) stopped: status $status" >>"$run/log.txt"
  exit "$status"
}
trap on_exit EXIT
trap 'exit 130' INT TERM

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
      log "the adb server attaches the phone again by itself: windows record it"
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

# Chess's job runs since the batterystats reset: the run counts of its uid's `jb` lines in
# `dumpsys batterystats --checkin` (the same number as "Job ...: (N times)" in the text dump; proven on
# the emulator, 2026-12-10). Every Chess job counts: WorkManager runs friend-sync under one tag.
count_runs() { # <checkin file> <uid>
  awk -F, -v u="$2" '$2 == u && $3 == "l" && $4 == "jb" { n += $7 } END { print n + 0 }' "$1"
}
# Their total time in ms (the 6th field): a sync takes seconds, a wake of WorkManager that does no sync
# milliseconds, so runs with almost no time say the count holds empty wakes.
job_ms() { # <checkin file> <uid>
  awk -F, -v u="$2" '$2 == u && $3 == "l" && $4 == "jb" { n += $6 } END { print n + 0 }' "$1"
}
# A duration as batterystats prints it ("1h 2m 3s 45ms"), in whole seconds.
dur_s() {
  awk '{ t = 0; for (i = 1; i <= NF; i++) { u = $i; n = u + 0; sub(/^[0-9]+/, "", u)
    t += u == "d" ? n * 86400 : u == "h" ? n * 3600 : u == "m" ? n * 60 : u == "s" ? n : 0 } print t }'
}

run_window() { # <folder>
  local w=$1 k start end c0 c1
  mkdir -p "$w"
  power_on
  charge
  log "at 100 %, $topup_s s more on the charger"
  sleep "$topup_s"
  renew now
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
  start=$(date +%s)
  iso "$start" >"$w/start.txt"
  a shell dumpsys battery >"$w/battery-unplugged.txt"
  a shell input keyevent KEYCODE_SLEEP
  "$adb" disconnect "$target" >/dev/null 2>&1 || true
  log "$(basename "$w") started, ${window_s}s on battery"

  wait_window "$w"

  # On battery still: the Charge counter at the end, if the phone answers within $early_s.
  end=$(date +%s)
  if connect "$early_s"; then
    end=$(date +%s)
    a shell dumpsys battery >"$w/battery-end-unplugged.txt"
  fi
  hub on
  iso "$end" >"$w/end.txt"
  if ! connect "$reconnect_s"; then
    echo "no adb within ${reconnect_s}s of power on" >"$w/void"
    die "$(basename "$w"): phone not back on adb within ${reconnect_s}s; window void, phone left powered"
  fi
  a shell dumpsys batterystats >"$w/batterystats.txt"
  a shell dumpsys batterystats --checkin >"$w/checkin.txt"
  a shell dumpsys battery >"$w/battery-end.txt"
  a shell dumpsys jobscheduler >"$w/jobs.txt"
  a shell am get-standby-bucket $pkg >"$w/bucket-end.txt"
  c0=$(sed -n 's/^ *Charge counter: *//p' "$w/battery-unplugged.txt" | tr -d '\r')
  c1=""
  [ ! -f "$w/battery-end-unplugged.txt" ] || c1=$(sed -n 's/^ *Charge counter: *//p' "$w/battery-end-unplugged.txt" | tr -d '\r')
  {
    echo "seconds=$((end - start))"
    echo "runs=$(count_runs "$w/checkin.txt" "$uid")"
    echo "job_ms=$(job_ms "$w/checkin.txt" "$uid")"
    if [ -n "$c0" ] && [ -n "$c1" ]; then echo "used_uah=$((c0 - c1))"; fi
    echo "discharge_mah=$(sed -n 's/^  Discharge: \([0-9]*\) mAh.*/\1/p' "$w/batterystats.txt" | head -1)"
    echo "screen_on_s=$(sed -n 's/^  Screen on: \([^(]*\).*/\1/p' "$w/batterystats.txt" | head -1 | dur_s)"
    echo "capacity_mah=$(sed -n 's/.*Capacity: \([0-9]*\).*/\1/p' "$w/batterystats.txt" | head -1)"
  } >"$w/window.txt"
  renew now
  touch "$w/done"
  log "$(basename "$w") ended: $(tr '\n' ' ' <"$w/window.txt")on adb $(grep -c . "$w/adb-seen.txt" 2>/dev/null || echo 0) polls"
}

"$ssh_cmd" "$BATTERY_SSH" "$uhubctl" -l "$BATTERY_HUB" >/dev/null 2>&1 \
  || die "$uhubctl -l $BATTERY_HUB fails over ssh to $BATTERY_SSH: not on its PATH there? (BATTERY_UHUBCTL takes a full path)"
hub on
connect "$reconnect_s" || die "phone $serial not found by adb mdns services (_adb-tls-connect)"
[ "$(a shell getprop ro.product.model | tr -d '\r')" = TLP301 ] || die "$target is not a Light Phone III"
a shell dumpsys package $pkg | grep -qE "versionCode=$version_code([^0-9]|\$)" \
  || die "$pkg is not Light's signed 0.7.7 (versionCode $version_code)"
a shell dumpsys package $pkg | grep pkgFlags | grep -q DEBUGGABLE && die "$pkg is debuggable: not Light's signed build"
uid=$(a shell dumpsys package $pkg | tr -d '\r' | sed -nE 's/.*(appId|userId)=([0-9]+).*/\2/p' | head -1)
[ -n "$uid" ] || die "no uid for $pkg in dumpsys package"
"$LP3_LEASE_SH" renew "$BATTERY_LEASE_HOLDER" 600 >/dev/null || die "take the LP3 lease as $BATTERY_LEASE_HOLDER first"
leased=1
renew now
[ -f "$run/adb-auto-connect.txt" ] || probe_auto_connect

for i in 1 2 3 4 5 6; do
  w="$run/w$i"
  if [ -f "$w/done" ] && [ ! -f "$w/void" ]; then continue; fi
  tries=$(find "$run" -maxdepth 1 -name "w$i.void-*" | wc -l | tr -d ' ')
  [ "$tries" -lt 3 ] || die "w$i void 3 times: stop and look"
  if [ -d "$w" ]; then mv "$w" "$w.void-$((tries + 1))"; fi
  run_window "$w"
done
hub on
log "six windows done; lease and its mirror released"
