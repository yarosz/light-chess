#!/usr/bin/env bash
# Plays random Games with the rules core and replays them through the Relay's rules, the copy of
# chessfax/protocol's rules/chess.js in protocol/ (protocol/rules/README.md "Random Games"). Fails on
# the first disagreement, and prints the seed and the shortest Game that shows it.
#   scripts/random-games.sh                 200 Games of seed 1 (the unit tests write these)
#   scripts/random-games.sh <games> <seed>  another run
set -euo pipefail
cd "$(dirname "$0")/.."
if [ $# -gt 0 ]; then
  ./gradlew --console=plain -q :tool:testDebugUnitTest --tests com.yarosz.chess.rules.RandomGameLines --rerun \
    -Drandom.games="$1" -Drandom.games.seed="${2:?a seed}"
fi
[ -s tool/build/random-games.jsonl ] || { echo "random-games: no tool/build/random-games.jsonl; run the unit tests first" >&2; exit 1; }
node protocol/rules/check-games.mjs --expect "${1:-200}" < tool/build/random-games.jsonl
