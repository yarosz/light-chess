#!/usr/bin/env bash
# Checks `scripts/release-check.sh scan` in throwaway git repos: every allowed shape and Kotlin label passes alone, another
# app's WorkManager job tag fails, and an address, a .local host or a private pattern on the same line as
# an allowed shape still fails, in the tracked files and in history. The addresses are built at run time
# so this file never holds one.
#
#   scripts/release-check-test.sh    prints "release-check-test: OK" or the first failed check
set -euo pipefail

root=$(git rev-parse --show-toplevel)
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
fail() { echo "release-check-test: FAIL $1" >&2; [ -f "$work/out" ] && sed 's/^/  | /' "$work/out" >&2; exit 1; }

mkdir -p "$work/sdk/build-tools/0"
address="jane.doe@""gmail.com"
host="nas-box"".local"
echo 'secret[- ]name' >"$work/private"

allowed=(
  '@androidx.work.systemjobscheduler@com.yarosz.chess/androidx.work.impl.background.systemjob.SystemJobService'
  '@androidx.work.systemjobscheduler@com.yarosz.chess.preview/x'
  '@androidx.work.systemjobscheduler@com.example.other/x'
  'resolve to fake-host.local.:5555'
  'write to privacy@chessfax.com'
  'Co-Authored-By: Claude <noreply@anthropic.com>'
  '"http://127.0.0.1@chessfax.com", "https://staging.chessfax.com@chessfax.com", "http://10.0.2.2:8787"'
)

# A repo whose commits hold $1 (a file's lines), then $2 if given (the file's next version).
repo() {
  local dir=$work/repo-$RANDOM$RANDOM
  mkdir -p "$dir/scripts"
  cp "$root/scripts/release-check.sh" "$dir/scripts/"
  git -C "$dir" init -q
  git -C "$dir" config user.name Test
  git -C "$dir" config user.email test@users.noreply.github.com
  git -C "$dir" config commit.gpgsign false
  printf '%s\n' "$1" >"$dir/notes.txt"
  git -C "$dir" add -A && git -C "$dir" commit -q -m one
  if [ -n "${2:-}" ]; then
    printf '%s\n' "$2" >"$dir/notes.txt"
    git -C "$dir" commit -q -am two
  fi
  echo "$dir"
}
scan() { (cd "$1" && ANDROID_HOME=$work/sdk RELEASE_SCAN_PRIVATE=$work/private scripts/release-check.sh scan) >"$work/out" 2>&1; }

for line in "${allowed[@]}"; do
  scan "$(repo "$line")" || fail "an allowed line fails: $line"
  grep -q 'scan OK' "$work/out" || fail "no OK line for: $line"
  for extra in "$address" "$host" "Secret Name"; do
    ! scan "$(repo "$line $extra")" || fail "\"$extra\" passes next to: $line"
    grep -q 'FAIL tracked files' "$work/out" || fail "not a tracked-file failure: $line $extra"
  done
done

kotlin_labels=(
  'Box(Modifier.drawWithContent { layer.record { this@drawWithContent.drawContent() } })'
  'val outer = this@ChessScreen.state; super@BaseView.onDraw(canvas)'
  'items.forEach { if (it.done) return@forEach.also { log(it) } }'
)
for line in "${kotlin_labels[@]}"; do
  scan "$(repo "$line")" || fail "a Kotlin label fails: $line"
  ! scan "$(repo "$line $address")" || fail "an address passes next to: $line"
done
for local_part in "x.this" "withthis" "my-return"; do
  ! scan "$(repo "write to $local_part@""gmail.com")" || fail "an address whose local part holds a keyword passes: $local_part"
done

! scan "$(repo '@androidx.work.systemjobscheduler@''com.other.app/x')" || fail "another app's job tag passes"
grep -q 'FAIL tracked files' "$work/out" || fail "another app's job tag: not a tracked-file failure"

! scan "$(repo "${allowed[0]} $address" "${allowed[0]}")" || fail "an address only in history passes"
grep -q 'FAIL history' "$work/out" || fail "not a history failure"

empty=$(repo "${allowed[0]}")
perl -0pi -e "s/  local allow='[^\n]*\n/  local allow=''\n/; s/  allow\+='[^\n]*\n//g" "$empty/scripts/release-check.sh"
grep -q "local allow=''" "$empty/scripts/release-check.sh" || fail "could not empty the allow list"
! scan "$empty" || fail "the scan runs with an empty allow list"
grep -q 'FAIL scan: the allow list is empty' "$work/out" || fail "an empty allow list: not its refusal"

rm -f "$work/out"
echo "release-check-test: OK"
