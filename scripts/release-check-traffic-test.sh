#!/usr/bin/env bash
# Checks `scripts/release-check.sh traffic` (the last step of `run`) against a fake emulator: it reads the
# uid of com.yarosz.chess only, though `pm list packages -U` also lists .test and .preview, and fails when
# that uid has traffic or the package is missing.
#
#   scripts/release-check-traffic-test.sh    prints "release-check-traffic-test: OK" or the first failed check
set -euo pipefail

cd "$(git rev-parse --show-toplevel)"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
fail() { echo "release-check-traffic-test: FAIL $1" >&2; [ -f "$work/out" ] && sed 's/^/  | /' "$work/out" >&2; exit 1; }
mkdir -p "$work/sdk/build-tools/0"

# Fake scripts/chess-emu.sh: answers the two adb shell commands from $FAKE_DIR, with adb's CRLF endings.
cat >"$work/emu" <<'EOF'
#!/usr/bin/env bash
case "$*" in
  "shell pm list packages -U com.yarosz.chess") sed 's/$/\r/' "$FAKE_DIR/packages" ;;
  "shell dumpsys netstats detail") sed 's/$/\r/' "$FAKE_DIR/netstats" ;;
  *) echo "fake emu: unexpected $*" >&2; exit 1 ;;
esac
EOF
chmod +x "$work/emu"

all_three='package:com.yarosz.chess.preview uid:10238
package:com.yarosz.chess.test uid:10223
package:com.yarosz.chess uid:10244'

# $1: pm's lines; $2: mAppUidStatsMap's rows; $3: the expected exit status.
traffic() {
  printf '%s\n' "$1" >"$work/packages"
  printf '%s\n' "  mStatsFactory:" "  mAppUidStatsMap:" "    uid rxBytes rxPackets txBytes txPackets" "$2" "  mIfaceStatsMap:" >"$work/netstats"
  set +e
  FAKE_DIR=$work RELEASE_CHECK_EMU=$work/emu RELEASE_CHECK_OUT=$work/out-dir ANDROID_HOME=$work/sdk \
    scripts/release-check.sh traffic >"$work/out" 2>&1
  status=$?
  set -e
  [ "$status" = "$3" ] || fail "exit $status, expected $3"
}

traffic "$all_three" "    1000 33996 83 7368 81
    10238 74897 173 42684 178
    10223 512 4 512 4
    102440 1 1 1 1" 0
grep -q 'traffic OK no network traffic for com.yarosz.chess (uid 10244)' "$work/out" || fail "the Tool's uid, 10244, is not the one checked"

traffic "$all_three" "    10238 74897 173 42684 178
    10244 3225 8 1288 3" 1
grep -qE 'FAIL the Tool used the network: uid rx/tx *10244 ' "$work/out" || fail "the Tool's own traffic passes"

traffic "package:com.yarosz.chess.preview uid:10238
package:com.yarosz.chess.test uid:10223" "    1000 33996 83 7368 81" 1
grep -q 'FAIL com.yarosz.chess is not installed' "$work/out" || fail "a missing Tool passes"

rm -f "$work/out"
echo "release-check-traffic-test: OK"
