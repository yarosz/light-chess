#!/usr/bin/env bash
# Checks scripts/emulator/chess-data.sh against a fake adb whose device is a local directory (no
# emulator): it refuses a phone's serial and emulator-5554, restore removes a file the run created and
# brings back what it changed or deleted, a checksum mismatch fails, and a changed APK is warned about.
#
#   scripts/emulator/chess-data-test.sh    prints "chess-data-test: OK" or the first failed check
set -euo pipefail

cd "$(git rev-parse --show-toplevel)"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
fail() { echo "chess-data-test: FAIL $1" >&2; [ -f "$work/out" ] && sed 's/^/  | /' "$work/out" >&2; exit 1; }

mkdir -p "$work/sdk/platform-tools" "$work/bin" "$work/dev/data/local/tmp"
cat >"$work/sdk/platform-tools/adb" <<'EOF'
#!/usr/bin/env bash
# Fake adb: `-s <serial> <command...>`; the device's / is $FAKE_DIR/dev, as root.
[ "$1" = -s ] || { echo "adb without -s: $*" >>"$FAKE_DIR/unpinned"; exit 1; }
echo "$2" >>"$FAKE_DIR/serials"
shift 2
echo "$*" >>"$FAKE_DIR/calls"
map() { local out=(); for x in "$@"; do case "$x" in /data|/data/*) out+=("$FAKE_DIR/dev$x") ;; *) out+=("$x") ;; esac; done; printf '%s\n' "${out[@]}"; }
su=0
if [ "$1 $2" = "shell su" ]; then [ -f "$FAKE_DIR/no-su" ] && exit 1; su=1; shift 3; set -- shell "$@"; fi
case "$1" in
  push) cp "$2" "$(map "$3")" ;;
  pull) if [ -f "$FAKE_DIR/bad-pull" ]; then head -c 100 "$(map "$2")" >"$3"; else cp "$(map "$2")" "$3"; fi ;;
  shell) shift
    case "$1" in
      id) [ -f "$FAKE_DIR/adbd-not-root" ] && [ $su = 0 ] && echo 2000 || echo 0 ;;
      am) ;;
      getprop) cat "$FAKE_DIR/avd" ;;
      *) args=(); while IFS= read -r x; do args+=("$x"); done < <(map "$@"); PATH="$FAKE_DIR/bin:$PATH" "${args[@]}" ;;
    esac ;;
esac
EOF
cat >"$work/bin/pm" <<EOF
#!/usr/bin/env bash
echo "package:/data/app/~~x/com.yarosz.chess-1/base.apk"
EOF
cat >"$work/bin/dumpsys" <<'EOF'
#!/usr/bin/env bash
printf '    versionCode=19 minSdk=33 targetSdk=34\n    pkgFlags=[ DEBUGGABLE HAS_CODE ALLOW_CLEAR_USER_DATA ]\n'
EOF
cat >"$work/bin/sha256sum" <<EOF
#!/usr/bin/env bash
case "\$1" in /data/*) set -- "$work/dev\$1" ;; esac
exec $(command -v sha256sum || echo 'shasum -a 256') "\$@"
EOF
printf '#!/usr/bin/env bash\necho "chown $*" >>"%s/calls"\n' "$work" >"$work/bin/chown"
printf '#!/usr/bin/env bash\necho "chcon $*" >>"%s/calls"\n' "$work" >"$work/bin/chcon"
cat >"$work/bin/stat" <<'EOF'
#!/usr/bin/env bash
[ "$1 $2" = "-c %C" ] && { echo u:object_r:app_data_file:s0:c221,c256,c512,c768; exit; }
exec /usr/bin/stat "$@"
EOF
chmod +x "$work/sdk/platform-tools/adb" "$work/bin/"*

app=$work/dev/data/user/0/com.yarosz.chess
mkdir -p "$app"/{files,shared_prefs,no_backup,databases,cache,code_cache} "$work/dev/data/user_de/0/com.yarosz.chess"
mkdir -p "$work/dev/data/app/~~x/com.yarosz.chess-1"
echo apk-1 >"$work/dev/data/app/~~x/com.yarosz.chess-1/base.apk"
echo game >"$app/files/games.json"
echo '<map/>' >"$app/shared_prefs/chess.xml"
echo '{}' >"$app/no_backup/correspondence.json"
echo db >"$app/databases/androidx.work.workdb"
echo junk >"$app/cache/tmp"

echo LightPhone3-chess >"$work/avd"

run() { # <expected exit status> <command...>
  : >"$work/calls"
  set +e
  FAKE_DIR=$work ANDROID_HOME=$work/sdk ANDROID_SERIAL=${SERIAL:-emulator-5556} \
    scripts/emulator/chess-data.sh "$@" >"$work/out" 2>&1
  local status=$?
  set -e
  [ ! -s "$work/unpinned" ] || fail "an adb call names no device: $(cat "$work/unpinned")"
  [ ! -s "$work/serials" ] || [ "$(sort -u "$work/serials")" = "${SERIAL:-emulator-5556}" ] || fail "adb aimed at another device"
  rm -f "$work/serials"
  [ "$status" = "$expect" ] || fail "$*: exit $status, expected $expect"
}

expect=1 SERIAL=0A1B2C3D run backup "$work/b"
grep -q 'refusing 0A1B2C3D' "$work/out" || fail "a phone's serial is not refused"
[ ! -s "$work/calls" ] || fail "adb was called for a phone's serial"
expect=1 SERIAL=emulator-5554 run backup "$work/b"
grep -q 'refusing emulator-5554' "$work/out" || fail "emulator-5554 is not refused"

echo Pixel_7 >"$work/avd"
expect=1 run backup "$work/b"
grep -q "not a Chess AVD" "$work/out" || fail "an emulator that runs another AVD is not refused"
echo LightPhone3-chess >"$work/avd"

touch "$work/bad-pull"
expect=1 run backup "$work/b"
grep -q 'does not match its files; no backup written' "$work/out" || fail "a damaged archive is taken as a backup"
[ ! -e "$work/b/data.tar" ] && [ ! -e "$work/b/.data.tar" ] || fail "a damaged archive is left in the backup dir"
rm "$work/bad-pull"

expect=0 run backup "$work/b"
grep -q 'backed up 4 files' "$work/out" || fail "backup did not save the four data files"
grep -qx 'avd LightPhone3-chess' "$work/b/apk.txt" || fail "the AVD is not recorded"
expect=1 run backup "$work/b"
grep -q 'already holds a backup' "$work/out" || fail "backup writes over an earlier backup"
grep -q 'cache/tmp' "$work/b/sums.txt" && fail "cache/ is in the backup"
grep -qx 'debuggable true' "$work/b/apk.txt" || fail "the APK is not recorded"

echo created >"$app/no_backup/notifications.json"
echo changed >"$app/files/games.json"
rm "$app/shared_prefs/chess.xml"
mkdir "$app/app_webview" && echo x >"$app/app_webview/state"
expect=1 run diff "$work/b"
grep -q 'notifications.json' "$work/out" || fail "diff does not show a created file"

expect=0 run restore "$work/b"
grep -q 'restored 4 files, matches backup' "$work/out" || fail "restore does not report a match"
[ ! -e "$app/no_backup/notifications.json" ] || fail "restore left a file the run created"
[ ! -e "$app/app_webview" ] || fail "restore left a directory the run created"
[ "$(cat "$app/files/games.json")" = game ] || fail "restore did not bring back a changed file"
[ -f "$app/shared_prefs/chess.xml" ] || fail "restore did not bring back a deleted file"
[ -z "$(ls -A "$app/cache")" ] || fail "restore did not empty cache/"
[ "$(grep -c '^shell am force-stop com.yarosz.chess' "$work/calls")" = 2 ] || fail "the app is not force-stopped before and after"
grep -q '^chown -R [0-9]*:[0-9]* user/0/com.yarosz.chess/no_backup' "$work/calls" || fail "restored files are not given to the app's uid"
grep -q '^chcon -R u:object_r:app_data_file:s0:c221,c256,c512,c768 user/0/com.yarosz.chess/no_backup' "$work/calls" \
  || fail "restored files do not get the data dir's SELinux label"
[ -z "$(ls -A "$work/dev/data/local/tmp")" ] || fail "the helper or the tar is left on the device"
grep -q warning "$work/out" && fail "a warning with the same APK"

expect=0 run restore "$work/b"
grep -q 'restored 4 files, matches backup' "$work/out" || fail "a second restore does not converge"

echo LightPhone3-chess-2 >"$work/avd"
expect=1 run restore "$work/b"
grep -q 'is a backup of AVD LightPhone3-chess' "$work/out" || fail "a backup restores onto another AVD"
echo LightPhone3-chess >"$work/avd"

echo apk-2 >"$work/dev/data/app/~~x/com.yarosz.chess-1/base.apk"
expect=0 run restore "$work/b"
grep -q 'warning: the installed APK' "$work/out" || fail "a changed APK is not warned about"

cp "$work/b/sums.txt" "$work/sums.orig"
awk 'NR == 1 {$1 = "0000000000000000000000000000000000000000000000000000000000000000"} {print}' "$work/sums.orig" >"$work/b/sums.txt"
expect=1 run restore "$work/b"
grep -q 'does not match the backup' "$work/out" || fail "a checksum mismatch does not fail the restore"
cp "$work/sums.orig" "$work/b/sums.txt"

touch "$work/adbd-not-root"
expect=0 run diff "$work/b"
grep -q '^shell su 0 sh ' "$work/calls" || fail "su 0 is not used when adbd is not root"
touch "$work/no-su"
expect=1 run diff "$work/b"
grep -q 'no root' "$work/out" || fail "no root is not refused"

echo "chess-data-test: OK"
