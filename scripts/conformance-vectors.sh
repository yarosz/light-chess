#!/usr/bin/env bash
# Writes chessfax/protocol's rules conformance vectors (vectors/perft.json, moves.json, results.json,
# games.json) from this repository's rules core, the reference, into a chessfax/protocol checkout.
#   scripts/conformance-vectors.sh <protocol checkout>
# The inputs and the generator are tool/src/test/kotlin/com/yarosz/chess/rules/ConformanceVectors.kt.
set -euo pipefail
[ $# -eq 1 ] || { echo "usage: $0 <chessfax/protocol checkout>" >&2; exit 2; }
out=$(cd "$1" && pwd)/vectors
[ -f "$out/digest.json" ] || { echo "conformance-vectors: $1 is not a chessfax/protocol checkout" >&2; exit 1; }
cd "$(git rev-parse --show-toplevel)"
./gradlew --console=plain -q :tool:testDebugUnitTest --tests com.yarosz.chess.rules.ConformanceVectorsWriter --rerun "-Dconformance.write=$out"
git -C "$out" status --short .
