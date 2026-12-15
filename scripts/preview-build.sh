#!/usr/bin/env bash
# Build "Chess preview": a debug build of a committed ref under the package com.yarosz.chess.preview,
# labelled "Chess preview", that installs beside Chess (com.yarosz.chess) instead of over it, keeps its
# own data, and talks to the staging Relay like every debug build (PV58).
#
#   scripts/preview-build.sh [--emulator] [--review] [REF]     REF defaults to HEAD
#
# It builds in a throwaway copy of REF (git archive), never in this working tree, so nothing it changes
# can reach a commit or Light's release builder, which builds from a clean clone of committed files
# (scripts/light-build.sh). In the copy: tool.label becomes "Chess preview", and a Gradle init script
# gives the debug build type applicationIdSuffix ".preview". tool.id stays com.yarosz.chess because
# Light's plugin derives the namespace from it, and the code imports com.yarosz.chess.BuildConfig.
# --emulator also points the build at the LightOS emulator app, as scripts/emulator-build.sh does.
# --review layers the review kit (scripts/review-kit/README.md) onto the copy, from this checkout, so it
# fits any REF whose Chess has MenuRow, MenuLine and NoticeLine: its sources go into the copy's src/debug, every import of light-sdk's LightTheme points at
# the kit's, and RECORD_AUDIO joins the permissions. Release builds never see any of it.
#
# Prints the APK's path. Needs git and JDK 17; the Android SDK is ANDROID_HOME or ~/Library/Android/sdk.
set -euo pipefail

emulator=false
review=false
while [ $# -gt 0 ]; do
  case $1 in
    --emulator) emulator=true; shift ;;
    --review) review=true; shift ;;
    *) break ;;
  esac
done
ref=${1:-HEAD}
repo=$(git rev-parse --show-toplevel)
cd "$repo"
sha=$(git rev-parse --short "$ref^{commit}")
die() { echo "preview-build: $*" >&2; exit 1; }

work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
git archive "$ref" | tar -x -C "$work"
git -C light-sdk archive "$(git ls-tree "$ref" light-sdk | awk '{print $3}')" | tar -x -C "$work/light-sdk"
echo "sdk.dir=${ANDROID_HOME:-$HOME/Library/Android/sdk}" >"$work/local.properties"

toml=$work/tool/lighttool.toml
sed -i.bak 's/^label = .*/label = "Chess preview"/' "$toml"
grep -qx 'label = "Chess preview"' "$toml" || die "tool/lighttool.toml has no label line"
flags=()
if $emulator; then
  sed -i.bak 's/^serverPackage = .*/serverPackage = "com.thelightphone.sdk.emulator"/' "$toml"
  grep -qx 'serverPackage = "com.thelightphone.sdk.emulator"' "$toml" || die "tool/lighttool.toml has no serverPackage line"
  flags+=(-DlightSdk.allowAltServerPackage=true)
fi
if $review; then
  kit=$work/tool/src/debug/kotlin/com/yarosz/chess/review
  mkdir -p "$kit"
  cp "$repo"/scripts/review-kit/app/*.kt "$kit/"
  theme='import com.thelightphone.sdk.ui.LightTheme'
  files=$(grep -rlx "$theme" "$work/tool/src/main/kotlin" || true)
  [ -n "$files" ] || die "no file imports $theme, so the review kit has nothing to wrap"
  for f in $files; do sed -i.bak "s/^$theme\$/import com.yarosz.chess.review.LightTheme/" "$f" && rm "$f.bak"; done
  sed -i.bak 's/^permissions = \[/permissions = ["android.permission.RECORD_AUDIO", /' "$toml"
  grep -q '^permissions = \["android.permission.RECORD_AUDIO", ' "$toml" || die "tool/lighttool.toml has no permissions line"
  # The kit finds the screen it draws on through LocalViewModelStoreOwner, which sdk:client keeps to itself.
  printf '\ndependencies {\n    debugImplementation(libs.androidx.lifecycle.viewmodel.compose)\n}\n' >>"$work/tool/build.gradle.kts"
fi
cat >"$work/preview.init.gradle" <<'EOF'
allprojects {
    pluginManager.withPlugin('com.android.application') {
        android.buildTypes.debug.applicationIdSuffix = '.preview'
    }
}
EOF

(cd "$work" && ./gradlew -q --console=plain --init-script preview.init.gradle :tool:assembleDebug ${flags[@]+"${flags[@]}"})

built=$work/tool/build/outputs/apk/debug/tool-debug.apk
[ -f "$built" ] || die "no APK at tool/build/outputs/apk/debug"
id=$(sed -nE 's/.*"applicationId": *"([^"]+)".*/\1/p' "$work/tool/build/outputs/apk/debug/output-metadata.json")
[ "$id" = com.yarosz.chess.preview ] || die "built applicationId '$id', not com.yarosz.chess.preview"
config=$work/tool/build/generated/source/buildConfig/debug/com/yarosz/chess/BuildConfig.java
relay=$(sed -nE 's/.*String RELAY_URL = "([^"]*)".*/\1/p' "$config")
[ "$relay" = https://staging.chessfax.com ] || die "the build talks to '$relay', not staging"
grep -q 'String RELAY_ACCESS_ID = "[^"]' "$config" \
  || echo "preview-build: warning: no staging Access token on this machine (PV83), so online Games will fail" >&2

$emulator && target=emulator || target=lp3
$review && target=$target-review
out=$repo/tool/build/preview/chess-preview-$target-$sha.apk
mkdir -p "$(dirname "$out")"
cp "$built" "$out"
echo "$out"
