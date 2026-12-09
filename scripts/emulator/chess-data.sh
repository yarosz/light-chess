#!/usr/bin/env bash
# Back up and restore all of Chess's app data on a Chess emulator, so a builder's run leaves no Games,
# notifications or settings behind (AGENTS.md "Devices").
#
#   scripts/emulator/chess-data.sh backup <dir>    save the data dir (and user_de) of com.yarosz.chess
#   scripts/emulator/chess-data.sh restore <dir>   make the device's data equal the backup again
#   scripts/emulator/chess-data.sh diff <dir>      list what differs between the device and the backup
#
# Saved: everything under /data/user/0/com.yarosz.chess and /data/user_de/0/com.yarosz.chess
# (files/, shared_prefs/, databases/, no_backup/ with WorkManager's androidx.work.workdb), except
# cache/ and code_cache/, which restore empties. WorkManager's db is saved: after the force-stop that
# ends a restore, WorkManager reconciles JobScheduler with it at the next launch, so the sync jobs come
# back as they were at backup. Restore deletes what the run created, gives every file to the app's
# current uid and the SELinux label installd gave its data dir (restorecon would drop the app's MLS
# categories, and the app could no longer write its files), and checks a sha256 list against the backup.
#
# Works on any installed build (debug, benchmark, release): it reads the data as root, through adbd
# if it already runs as root, else `su 0` (the Chess AVDs' userdebug image has it). It never runs
# `adb root`, which restarts adbd under every session on that emulator. It never reinstalls the APK;
# it warns when the installed one differs from the one at backup.
#
# The device is ANDROID_SERIAL if set (as for `mise run ui`), else the Chess emulator from
# scripts/chess-emu.sh (CHESS_AVD, CHESS_EMU_HOST). Anything that is not an emulator-* serial running
# a Chess AVD is refused, and so is emulator-5554 (the Reader's). A backup restores only onto the AVD
# it came from, and backup never writes over an earlier backup.
set -uo pipefail
export LC_ALL=C
umask 077

pkg=com.yarosz.chess
adb="${ANDROID_HOME:-$HOME/Library/Android/sdk}/platform-tools/adb"
here=$(cd "$(dirname "$0")" && pwd)
remote=/data/local/tmp/chess-data.$$
die() { echo "chess-data: $*" >&2; exit 1; }
usage() { echo "usage: scripts/emulator/chess-data.sh backup|restore|diff <dir>" >&2; exit 2; }

[ $# -eq 2 ] || usage
op=$1 dir=$2
case "$op" in backup|restore|diff) ;; *) usage ;; esac

if [ -z "${ANDROID_SERIAL:-}" ]; then
  ANDROID_ADB_SERVER_PORT=$("$here/../chess-emu.sh" adb-port) || exit 1
  export ANDROID_ADB_SERVER_PORT
  ANDROID_SERIAL=$("$here/../chess-emu.sh" serial) || exit 1
fi
serial=$ANDROID_SERIAL
[[ "$serial" =~ ^emulator-[0-9]+$ ]] || die "refusing $serial: only a Chess emulator (emulator-*), never a phone"
[ "$serial" != emulator-5554 ] || die "refusing emulator-5554: it is the Reader's"

a() { "$adb" -s "$serial" "$@"; }
command -v sha256sum >/dev/null || sha256sum() { shasum -a 256 "$@"; }

avd=$(a shell getprop ro.boot.qemu.avd_name 2>/dev/null | tr -d '\r')
case "$avd" in LightPhone3-chess|LightPhone3-chess-2) ;; *) die "refusing $serial: it runs AVD '$avd', not a Chess AVD" ;; esac

if [ "$(a shell id -u 2>/dev/null | tr -d '\r')" = 0 ]; then
  asroot=""
elif [ "$(a shell su 0 id -u 2>/dev/null | tr -d '\r')" = 0 ]; then
  asroot="su 0"
else
  die "no root on $serial (adb root, or su 0): this script needs an emulator image with test-keys"
fi

# Runs on the device as root. Paths are relative to <base> (/data), so the sums name the same files
# whatever the uid or install.
helper=$(mktemp)
trap 'rm -f "$helper" "$helper.err"' EXIT
cat >"$helper" <<'EOF'
op=$1 base=$2 pkg=$3
roots="user/0/$pkg user_de/0/$pkg"
cd "$base" || exit 1
entries() { for r in $roots; do [ -d "$r" ] && ls -A "$r" | while read -r e; do
  case "$e" in cache|code_cache|lib) ;; *) echo "$r/$e" ;; esac; done; done; }
case "$op" in
  sums) entries | while read -r e; do find "$e" -type f; done | sort | while read -r f; do sha256sum "$f"; done ;;
  pack) list=$(entries); rm -f "$4"
    if [ -n "$list" ]; then tar -cf "$4" $list || exit 1; else : >"$4"; fi; chmod 644 "$4" ;;
  unpack)
    for r in $roots; do [ -d "$r" ] || continue
      ls -A "$r" | while read -r e; do case "$e" in
        lib) ;; cache|code_cache) rm -rf "$r/$e"/* "$r/$e"/.[!.]* ;; *) rm -rf "$r/$e" ;; esac; done
      done
    [ -s "$4" ] && { tar -xpf "$4" || exit 1; }
    for r in $roots; do [ -d "$r" ] || continue
      uid=$(ls -ldn "$r" | awk '{print $3}') label=$(stat -c %C "$r")
      ls -A "$r" | while read -r e; do case "$e" in
        lib|cache|code_cache) ;; *) chown -R "$uid:$uid" "$r/$e" && chcon -R "$label" "$r/$e" || exit 1 ;; esac; done || exit 1
    done ;;
  apk) path=$(pm path "$pkg" | sed -n 's/^package://p' | grep 'base.apk$') || exit 1
    echo "versionCode $(dumpsys package "$pkg" | sed -n 's/.*versionCode=\([0-9]*\).*/\1/p' | head -1)"
    if dumpsys package "$pkg" | grep -q 'pkgFlags=.*DEBUGGABLE'; then echo "debuggable true"; else echo "debuggable false"; fi
    echo "sha256 $(sha256sum "$path" | cut -d' ' -f1)" ;;
esac
EOF

dev_op() { local o=$1; a shell $asroot sh "$remote.sh" "$o" /data "$pkg" "$remote.tar" | tr -d '\r'; }

a shell $asroot ls -d "/data/user/0/$pkg" >/dev/null 2>&1 || die "$pkg is not installed on $serial"
cleanup_remote() { a shell $asroot rm -f "$remote.sh" "$remote.tar" >/dev/null 2>&1; }
trap 'rm -rf "$helper" "$helper.err" "$helper.d" "$helper.sums" "$dir/.data.tar" "$dir/.sums.txt" "$dir/.apk.txt"; cleanup_remote' EXIT
a push "$helper" "$remote.sh" >/dev/null 2>"$helper.err" || die "could not push the helper to $serial: $(cat "$helper.err")"

apk_line() { awk -v k="$1" '$1 == k {print $2}' <<<"$2"; }

case "$op" in
  backup)
    [ ! -e "$dir/data.tar" ] || die "$dir already holds a backup; restore it or remove it first"
    mkdir -p "$dir" || die "cannot create $dir"
    a shell am force-stop $pkg
    dev_op pack >/dev/null || die "packing the data on $serial failed"
    a pull "$remote.tar" "$dir/.data.tar" >/dev/null 2>"$helper.err" || die "pulling the data from $serial failed: $(cat "$helper.err")"
    { dev_op sums >"$dir/.sums.txt" && dev_op apk >"$dir/.apk.txt" && echo "avd $avd" >>"$dir/.apk.txt"; } \
      || die "reading the data on $serial failed"
    mkdir "$helper.d" && tar -xf "$dir/.data.tar" -C "$helper.d" 2>/dev/null
    (cd "$helper.d" && find . -type f | sed 's|^\./||' | sort | while read -r f; do sha256sum "$f"; done) >"$helper.sums"
    cmp -s "$helper.sums" "$dir/.sums.txt" || die "the archive pulled from $serial does not match its files; no backup written"
    mv "$dir/.data.tar" "$dir/data.tar" && mv "$dir/.sums.txt" "$dir/sums.txt" && mv "$dir/.apk.txt" "$dir/apk.txt"
    echo "chess-data: backed up $(grep -c . "$dir/sums.txt") files from $serial to $dir"
    ;;
  diff|restore)
    for f in data.tar sums.txt apk.txt; do [ -f "$dir/$f" ] || die "$dir is not a complete backup (no $f)"; done
    saved=$(cat "$dir/apk.txt")
    [ "$(apk_line avd "$saved")" = "$avd" ] || die "$dir is a backup of AVD $(apk_line avd "$saved"), not of $avd on $serial"
    installed=$(dev_op apk) || die "reading the installed APK on $serial failed"
    if [ "$(apk_line sha256 "$installed")" != "$(apk_line sha256 "$saved")" ]; then
      echo "chess-data: warning: the installed APK (versionCode $(apk_line versionCode "$installed"), debuggable $(apk_line debuggable "$installed")) is not the one at backup (versionCode $(apk_line versionCode "$saved"), debuggable $(apk_line debuggable "$saved")); restore leaves the installed APK as it is" >&2
    fi
    if [ "$op" = restore ]; then
      trap 'echo "chess-data: restore interrupted: the data on $serial is half restored; run restore again" >&2; exit 130' INT TERM
      a shell am force-stop $pkg
      a push "$dir/data.tar" "$remote.tar" >/dev/null 2>"$helper.err" || die "pushing the backup to $serial failed: $(cat "$helper.err")"
      dev_op unpack >/dev/null || die "restore failed on $serial: the data is half restored; run restore again"
      a shell am force-stop $pkg
      trap - INT TERM
    fi
    now=$(dev_op sums) || die "reading the data on $serial failed"
    if ! differs=$(diff "$dir/sums.txt" <(grep . <<<"$now")); then
      echo "$differs" | sed 's/^/  /' >&2
      [ "$op" = restore ] && die "restored data does not match the backup"
      exit 1
    fi
    n=$(grep -c . "$dir/sums.txt")
    if [ "$op" = restore ]; then echo "chess-data: restored $n files, matches backup"; else echo "chess-data: $n files, matches backup"; fi
    ;;
esac
