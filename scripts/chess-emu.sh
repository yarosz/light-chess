#!/usr/bin/env bash
# adb, aimed at one Chess emulator only. The emulator is found by AVD name (CHESS_AVD, default
# LightPhone3-chess), never by position in `adb devices`: other Tools run their own emulators, the
# Reader's LightPhone3 is emulator-5554, and Light Phones share the same adb servers. A script that took
# the first device would drive the wrong one. Fails when no emulator, or more than one, runs that AVD.
#
# CHESS_EMU_HOST names the ssh host that runs the emulator when it is not this machine. adb then talks
# to that host's adb server through a tunnel on local port 5038, which this script opens when it is
# missing. Builds and installs still run here.
#
#   scripts/chess-emu.sh serial          print the serial (e.g. emulator-5556)
#   scripts/chess-emu.sh adb-port        print the adb server port to use (5037, or 5038 for a remote host)
#   scripts/chess-emu.sh boot            boot the AVD on its port (a remote host boots it headless)
#   scripts/chess-emu.sh <adb args...>   run adb -s <serial> <adb args...>
set -uo pipefail
adb="${ANDROID_HOME:-$HOME/Library/Android/sdk}/platform-tools/adb"
avd=${CHESS_AVD:-LightPhone3-chess}
host=${CHESS_EMU_HOST:-}
die() { echo "chess-emu: $*" >&2; exit 1; }

# The Chess AVDs and their console ports, so two can run at once (scripts/emulator/RECIPE.md).
case "$avd" in
  LightPhone3-chess) port=5556 ;;
  LightPhone3-chess-2) port=5558 ;;
  *) die "unknown AVD $avd (LightPhone3-chess or LightPhone3-chess-2)" ;;
esac

boot_flags=(-avd "$avd" -port "$port" -writable-system -no-snapshot -no-boot-anim -dns-server 1.1.1.1,8.8.8.8)
if [ "${1:-}" = boot ]; then
  if [ -z "$host" ]; then exec emulator "${boot_flags[@]}"; fi
  ssh "$host" "nohup \$HOME/Library/Android/sdk/emulator/emulator ${boot_flags[*]} -memory 2048 -no-window \
    > \$HOME/emu-$port.log 2>&1 < /dev/null &" || die "could not start $avd on $host"
  echo "chess-emu: booting $avd headless on $host (log ~/emu-$port.log there)"
  exit 0
fi

if [ -n "$host" ]; then
  # Without a listener on 5038, adb would start a second local server there instead of failing.
  export ANDROID_ADB_SERVER_PORT=5038
  if ! lsof -a -nP -iTCP:5038 -sTCP:LISTEN -c ssh >/dev/null 2>&1; then
    lsof -nP -iTCP:5038 -sTCP:LISTEN >/dev/null 2>&1 && die "port 5038 is taken by something other than an ssh tunnel"
    ssh -f -N -o ExitOnForwardFailure=yes -L 5038:localhost:5037 "$host" || die "could not open the adb tunnel to $host"
  fi
fi
if [ "${1:-}" = adb-port ]; then echo "${ANDROID_ADB_SERVER_PORT:-5037}"; exit 0; fi

# The name comes from getprop, through the adb server: `adb emu avd name` dials the console on this
# machine, so it cannot see an emulator on a remote host.
serial=$("$adb" devices | awk '/^emulator-[0-9]+\tdevice/{print $1}' | while read -r s; do
  [ "$("$adb" -s "$s" shell getprop ro.boot.qemu.avd_name 2>/dev/null | tr -d '\r')" = "$avd" ] && echo "$s"; done)
[ -n "$serial" ] || die "no emulator runs AVD $avd${host:+ on $host} (mise run emu, or scripts/emulator/RECIPE.md)"
[ "$(wc -l <<<"$serial")" -eq 1 ] || die "several emulators run AVD $avd ($(echo $serial)); stop the extra one"

if [ "${1:-}" = serial ]; then echo "$serial"; exit 0; fi
exec "$adb" -s "$serial" "$@"
