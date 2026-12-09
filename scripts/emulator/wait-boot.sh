#!/usr/bin/env bash
# Wait until the Chess emulator (CHESS_AVD) reports sys.boot_completed=1 (max ~5 min). Optional arg
# "reboot" reboots first. Every adb call goes through scripts/chess-emu.sh, which finds it by AVD name.
a() { "$(dirname "$0")/../chess-emu.sh" "$@"; }
if [ "${1:-}" = reboot ]; then a reboot; sleep 10; fi
for i in $(seq 1 60); do
  [ "$(a shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && { echo booted; sleep 10; exit 0; }
  sleep 5
done
echo "boot timed out" >&2; exit 1
