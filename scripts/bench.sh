#!/usr/bin/env bash
# The engine benchmark on a device (decision E11: v2 PR 2's go/no-go gate for Pirarucu). Builds and
# installs the benchmark Tool (the `benchmark` build type: not debuggable, not minified, dev-signed),
# asks it to run the fixed search suite (tool/src/benchmark/.../bench/BenchSuite.kt) on its engine
# thread, waits for the ChessBench logcat lines and prints P50/P90 of the time to depth, nodes per
# second and depth reached, the CPU cores and thread id of the searching thread, the heap limit, and the
# thermal status before and after.
#
#   scripts/bench.sh [-n runs] [-d] [-s history|games-page] <adb serial>        (mise run bench <serial>)
#
#   -d  build the same APK debuggable (-Pbench.debuggable=true), to compare with the default build
#   -s history  run HistoryBench instead (decision log PV96): what an uncapped History costs, with
#       -n timed runs per measure after 2 warm-ups; prints its "history" lines
#   -s games-page  write 3650 Games of each source into the Tool's History files (PV97; an emulator
#       only, its data backed up: scripts/emulator/chess-data.sh), then open History from Home -n times,
#       each in a fresh process ("cold") and again at once ("warm"), and print P50/P90 of the Games
#       page's merge and of its first frame drawn, from when the page starts composing
#
# The serial is required: the benchmark never picks a device by itself. An emulator-* serial gets the
# emulator build (scripts/emulator-build.sh), but only the phone's numbers mean anything. On the shared
# Light Phone III, hold the phone lease (umbrella PLATFORM.md) for the whole run.
#
# Trigger: `run-as` is closed on a non-debuggable build, and a file adb puts under
# /sdcard/Android/data/<package> belongs to the shell, which the Tool cannot read. So each run builds the
# APK with a fresh id and the run count (-Pbench.id, -Pbench.runs); the Tool runs the suite once per id
# (BenchEntryPoint). The script changes one setting, stay_on_while_plugged_in (7 during the run), and
# restores the exact value it read, also on Ctrl-C. Each run is 6 positions x (depth 14 + 3 s); run 0
# warms up and is left out.
#
# For scripts/bench-test.sh only: BENCH_ADB replaces adb and BENCH_APK a prebuilt APK (no Gradle).
set -euo pipefail

runs=5
debuggable=false
suite=engine
usage="usage: scripts/bench.sh [-n runs] [-d] [-s history|games-page] <adb serial>"
while getopts "n:ds:" opt; do
  case "$opt" in
    n) runs=$OPTARG ;;
    d) debuggable=true ;;
    s) suite=$OPTARG ;;
    *) echo "$usage" >&2; exit 2 ;;
  esac
done
shift $((OPTIND - 1))
[ $# -eq 1 ] && [ -n "$1" ] || { echo "$usage" >&2; exit 2; }
serial=$1
die() { echo "bench: $1" >&2; exit 1; }
[[ $runs =~ ^[1-9][0-9]?$ ]] && [ "$runs" -le 50 ] || die "-n wants 1-50 runs, got '$runs'"
[ "$suite" = engine ] || [ "$suite" = history ] || [ "$suite" = games-page ] || die "-s wants history or games-page, got '$suite'"
if [ "$suite" = games-page ]; then
  [[ $serial =~ ^emulator-[0-9]+$ ]] || die "games-page writes over the Tool's History files: an emulator only, never a phone"
fi

cd "$(git rev-parse --show-toplevel)"
adb="${BENCH_ADB:-${ANDROID_HOME:-$HOME/Library/Android/sdk}/platform-tools/adb}"
pkg=com.yarosz.chess
a() { "$adb" -s "$serial" "$@"; }

a get-state >/dev/null 2>&1 || die "device $serial is not attached"
apk=${BENCH_APK:-tool/build/outputs/apk/benchmark/tool-benchmark.apk}
if [ -z "${BENCH_APK:-}" ]; then
  build=(mise exec -- ./gradlew -q --console=plain :tool:assembleBenchmark "-Pbench.debuggable=$debuggable"
    "-Pbench.runs=$runs" "-Pbench.suite=$suite" "-Pbench.id=$(date +%Y%m%d%H%M%S)-$$")
  case "$serial" in
    emulator-*) scripts/emulator-build.sh "${build[@]}" ;;
    *) "${build[@]}" ;;
  esac
fi
[ -f "$apk" ] || die "no APK at $apk"

# The LP3 drops off USB while asleep: wake it, wait up to 30 s for adb, clear a PIN-less lock screen.
for _ in $(seq 1 15); do
  if a shell input keyevent KEYCODE_WAKEUP >/dev/null 2>&1; then break; fi
  sleep 2
done
a shell wm dismiss-keyguard >/dev/null 2>&1 || die "device not reachable over adb"

# Read the setting before touching anything; refuse to run if it can't be read back exactly.
stay_on=$(a shell settings get global stay_on_while_plugged_in | tr -d '\r')
[[ $stay_on =~ ^([0-9]+|null)$ ]] || die "cannot read stay_on_while_plugged_in (got '$stay_on'); nothing changed"
echo "bench: stay_on_while_plugged_in was $stay_on"

work=$(mktemp -d)
restore() {
  trap - EXIT INT TERM HUP
  {
    if [ "$stay_on" = null ]; then
      a shell settings delete global stay_on_while_plugged_in >/dev/null || true
    else
      a shell settings put global stay_on_while_plugged_in "$stay_on" || true
    fi
  } 2>/dev/null
  now=$(a shell settings get global stay_on_while_plugged_in 2>/dev/null | tr -d '\r' || true)
  if [ "$now" = "$stay_on" ]; then
    echo "bench: stay_on_while_plugged_in restored to $stay_on"
  else
    echo "bench: WARNING stay_on_while_plugged_in is '$now', expected '$stay_on'" >&2
  fi
  rm -rf "$work"
}
trap restore EXIT
trap 'exit 130' INT
trap 'exit 143' TERM
trap 'exit 129' HUP

a install -r "$apk" >/dev/null
activity=$(a shell cmd package resolve-activity --brief -c android.intent.category.LAUNCHER $pkg | tail -1 | tr -d '\r')
thermal() { a shell dumpsys thermalservice | tr -d '\r' | grep -m1 'Thermal Status' | sed 's/^ *//'; }

a shell settings put global stay_on_while_plugged_in 7
a shell am force-stop $pkg
a logcat -c
echo "bench: thermal before: $(thermal)"
a shell am start -W -n "$activity" >/dev/null
echo "bench: running $runs runs (+1 warm-up) of $apk (debuggable=$debuggable) on $(a shell getprop ro.product.model | tr -d '\r')"

# About 6 x (depth 14 + 3 s) per run; allow 60 s per run on a slow phone, plus a minute. History's
# cold measures take seconds each at 3650 Games: allow 5 minutes per run.
if [ "$suite" = history ] || [ "$suite" = games-page ]; then
  deadline=$(( $(date +%s) + 300 * (runs + 2) + 300 ))
else
  deadline=$(( $(date +%s) + 60 * (runs + 1) + 60 ))
fi
lines=$work/lines
seen=0
while :; do
  # One filterspec: `-s ChessBench:I` shows Info and above (errors included). A second
  # `ChessBench:E` would replace the first and hide every Info line.
  a logcat -d -s ChessBench:I >"$lines" || true
  grep -q 'ChessBench: failed' "$lines" && { cat "$lines" >&2; die "the suite failed on the device"; }
  grep -q 'ChessBench: done' "$lines" && break
  if [ "$suite" = history ] || [ "$suite" = games-page ]; then
    count=$(grep -c 'ChessBench: history ' "$lines" || true)
    if [ "$count" != "$seen" ]; then seen=$count; echo "bench: $count history lines"; fi
  else
    count=$(grep -c 'ChessBench: search ' "$lines" || true)
    if [ "$count" != "$seen" ]; then seen=$count; echo "bench: $count/$(( (runs + 1) * 12 )) searches"; fi
  fi
  [ "$(date +%s)" -lt "$deadline" ] || die "no 'done' line before the deadline ($seen searches logged)"
  sleep 5
done
echo "bench: thermal after: $(thermal)"

# Home's History row, found by its text in a UI dump, tapped at its centre. Chess reopens on the place
# last used (N2), so the first launch may show a board or a page: Back goes toward Home, and a Back
# that leaves the Tool starts it again. A dump taken mid-update is retried, as .mise/tasks/ui does.
history_bounds() {
  local xml=""
  for _ in 1 2 3 4 5; do
    xml=$(a exec-out uiautomator dump /dev/tty 2>/dev/null | sed 's/UI hierchary dumped.*//' || true)
    case "$xml" in *"<?xml"*) break ;; esac
    sleep 0.5
  done
  printf '%s' "$xml" | grep -oE '<node[^>]*(text|content-desc)="History"[^>]*>' | grep -o 'bounds="[^"]*"' | head -1
}

tap_history() {
  local bounds
  for _ in 1 2 3 4 5; do
    bounds=$(history_bounds)
    if [ -n "$bounds" ]; then
      read -r x1 y1 x2 y2 <<<"$(printf '%s' "$bounds" | tr -c '0-9' ' ')"
      a shell input tap $(( (x1 + x2) / 2 )) $(( (y1 + y2) / 2 ))
      return 0
    fi
    if a shell dumpsys window | grep -m1 mCurrentFocus | grep -q "$pkg"; then
      a shell input keyevent KEYCODE_BACK
    else
      a shell am start -W -n "$activity" >/dev/null
      sleep 4
    fi
    sleep 1.5
  done
  return 1
}

# Waits up to 30 s for the next "games" line, printed with [label].
open_games() {
  local label=$1 before after
  before=$(a logcat -d -s ChessBench:I | grep -c 'ChessBench: games ' || true)
  tap_history || die "no History row on screen ($label)"
  for _ in $(seq 1 60); do
    after=$(a logcat -d -s ChessBench:I | grep 'ChessBench: games ' || true)
    if [ "$(printf '%s' "$after" | grep -c . || true)" -gt "$before" ]; then
      echo "$label $(printf '%s\n' "$after" | tail -1 | sed 's/.*ChessBench: games //')"
      return 0
    fi
    sleep 0.5
  done
  die "the Games page never reported ($label)"
}

if [ "$suite" = games-page ]; then
  grep 'ChessBench: history seeded' "$lines" | sed 's/.*ChessBench: //'
  opens=$work/opens
  : >"$opens"
  for i in $(seq 0 "$runs"); do
    a shell am force-stop $pkg
    a shell am start -W -n "$activity" >/dev/null
    sleep 6 # the splash, and the History files read by their owners
    open_games cold | tee -a "$opens"
    a shell input keyevent KEYCODE_BACK
    sleep 2
    open_games warm | tee -a "$opens"
    a shell input keyevent KEYCODE_BACK
    sleep 1
  done
  echo
  echo "Games page on $(a shell getprop ro.product.model | tr -d '\r') (debuggable=$debuggable), run 0 left out"
  python3 - "$opens" <<'PY'
import re, sys
rows = {}
lines = open(sys.argv[1]).read().split("\n")
seen = {}
for line in lines:
    m = re.match(r"(cold|warm) games-page rows=(\d+) merge=([\d.]+) firstFrame=([\d.]+)", line)
    if not m:
        continue
    kind = m.group(1)
    seen[kind] = seen.get(kind, 0) + 1
    if seen[kind] == 1:
        continue
    rows.setdefault(kind, []).append((int(m.group(2)), float(m.group(3)), float(m.group(4))))
def q(v, p):
    v = sorted(v)
    return v[int((len(v) - 1) * p)]
for kind, values in rows.items():
    merge = [v[1] for v in values]
    frame = [v[2] for v in values]
    print(f"games-page {kind} rows={values[0][0]} merge p50={q(merge, .5):.1f} p90={q(merge, .9):.1f} firstFrame p50={q(frame, .5):.1f} p90={q(frame, .9):.1f} runs={len(values)}")
PY
  exit 0
fi

echo
if [ "$suite" = history ]; then
  echo "HistoryBench on $(a shell getprop ro.product.model | tr -d '\r') (debuggable=$debuggable)"
  sed -n 's/.*ChessBench: \(history .*\)/\1/p' "$lines"
  exit 0
fi
python3 scripts/bench-report.py "ChessBench on $(a shell getprop ro.product.model | tr -d '\r') (debuggable=$debuggable)" <"$lines"
exit 0
