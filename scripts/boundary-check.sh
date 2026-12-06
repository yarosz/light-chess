#!/usr/bin/env bash
# The boundary between the Tool and ChessFax (relay/README.md "Built to stand alone", decision log PV42):
# both sides may read protocol/, and neither reads the other.
#
#   scripts/boundary-check.sh              check the committed tree (git ls-files) and exit 1 on a crossing
#   scripts/boundary-check.sh --self-test  check that the patterns catch a crossing and pass a clean file
#
# The relay side is relay/ and the scripts that would move with it: scripts/relay-*.mjs and
# scripts/verify-log.mjs. The Tool side is tool/. A crossing is a line, outside a comment, that names
# the other side's folder as a path: `../tool`, `"tool"` or `"tool/...` from the relay side, and
# `../relay`, `"relay"` or `"relay/...` from the Tool side (tests run in tool/, so a read of the repo
# root starts with `../`). Comments and prose may name the other side; a read may not.
#
# Also checks ADR 0002's line inside ChessFax: the Worker (relay/src/) knows no chess, so no file there
# imports the browser's rules (relay/public/chess.js) or the web client (relay/public/play/). The page and
# the Worker share only public/merkle.js (decision log PV57).
#
# Also checks that every copy of the EFF word list is protocol/'s, byte for byte (the phone's asset
# and the page's file; LogCodeTest and scripts/relay-page-test.mjs check the same on each side).
set -uo pipefail
cd "$(git rev-parse --show-toplevel)" || exit 1

relay_out='(\.\./)+tool([/"'"'"'`]|$)|["'"'"'`]tool["'"'"'`/]'
worker_chess='public/(chess\.js|play/)|\.\./public/(chess|play)\b|["'"'"'`]\./(chess|play)'
tool_out='(\.\./)+relay([/"'"'"'`]|$)|["'"'"'`]relay["'"'"'`]|["'"'"'`]relay/(src|public|test|scripts|wrangler|package)'

# Prints file:line:text for every non-comment line of the given files matching the pattern.
crossings() {  # pattern, files...
  local pattern=$1; shift
  [ $# -eq 0 ] && return 0
  grep -HnE "$pattern" "$@" 2>/dev/null | grep -vE '^[^:]+:[0-9]+:[[:space:]]*(//|\*|/\*|#|<!--)' || true
}

code_files() {  # git ls-files args -> the files worth reading (no lock files, images or word lists)
  git ls-files -- "$@" | grep -vE '(package-lock\.json|\.(png|ico|svg|txt|md|bin|jar))$'
}

if [ "${1:-}" = "--self-test" ]; then
  dir=$(mktemp -d)
  trap 'rm -rf "$dir"' EXIT
  printf '%s\n' 'const phone = await readFile(join(PUBLIC, "..", "..", "tool", "src"));' >"$dir/a.mjs"
  printf '%s\n' 'import x from "../../tool/src/main/assets/x.txt?raw";' >"$dir/b.ts"
  printf '%s\n' '// tool/src/main/kotlin/... is where the shades come from' 'const ok = "toolbar";' >"$dir/c.js"
  printf '%s\n' 'val wrangler = File("../relay/wrangler.jsonc").readText()' >"$dir/d.kt"
  printf '%s\n' 'import { legalMoves } from "../public/chess.js";' >"$dir/f.ts"
  printf '%s\n' 'import { merkleLevels } from "../public/merkle.js";' '// public/chess.js is the browser'"'"'s rules' >"$dir/g.ts"
  printf '%s\n' 'val defs = setOf("relay/RelayTransport.kt")' '/** Close codes from relay/src/game.ts. */' 'package com.yarosz.chess.relay' >"$dir/e.kt"
  fail=0
  [ "$(crossings "$relay_out" "$dir/a.mjs" "$dir/b.ts" | wc -l)" -eq 2 ] || { echo "self-test: a relay-side read of tool/ went unnoticed" >&2; fail=1; }
  [ -z "$(crossings "$relay_out" "$dir/c.js")" ] || { echo "self-test: a comment or a word was taken for a read" >&2; fail=1; }
  [ "$(crossings "$tool_out" "$dir/d.kt" | wc -l)" -eq 1 ] || { echo "self-test: a Tool-side read of relay/ went unnoticed" >&2; fail=1; }
  [ -z "$(crossings "$tool_out" "$dir/e.kt")" ] || { echo "self-test: the Tool's own relay package was taken for a read" >&2; fail=1; }
  [ "$(crossings "$worker_chess" "$dir/f.ts" | wc -l)" -eq 1 ] || { echo "self-test: the Worker importing the browser's rules went unnoticed" >&2; fail=1; }
  [ -z "$(crossings "$worker_chess" "$dir/g.ts")" ] || { echo "self-test: merkle.js or a comment was taken for the browser's rules" >&2; fail=1; }
  [ "$fail" = 0 ] && echo "boundary: self-test ok"
  exit "$fail"
fi

status=0
relay_files=(); tool_files=()  # bash 3.2 (macOS) has no mapfile
while IFS= read -r f; do relay_files+=("$f"); done < <(code_files relay scripts/relay-*.mjs scripts/verify-log.mjs)
while IFS= read -r f; do tool_files+=("$f"); done < <(code_files tool)

found=$(crossings "$relay_out" ${relay_files[@]+"${relay_files[@]}"})
if [ -n "$found" ]; then
  echo "boundary: the relay side reads tool/ (read protocol/ instead):" >&2
  echo "$found" >&2
  status=1
fi
found=$(crossings "$tool_out" ${tool_files[@]+"${tool_files[@]}"})
if [ -n "$found" ]; then
  echo "boundary: the Tool reads relay/ (read protocol/ instead):" >&2
  echo "$found" >&2
  status=1
fi

worker_files=()
while IFS= read -r f; do worker_files+=("$f"); done < <(code_files relay/src)
found=$(crossings "$worker_chess" ${worker_files[@]+"${worker_files[@]}"})
if [ -n "$found" ]; then
  echo "boundary: the Worker reads the browser's rules or the web client (ADR 0002: the Relay knows no chess):" >&2
  echo "$found" >&2
  status=1
fi

source=protocol/eff_short_wordlist_1.txt
for copy in tool/src/main/assets/logcode/eff_short_wordlist_1.txt relay/public/eff_short_wordlist_1.txt; do
  cmp -s "$source" "$copy" || { echo "boundary: $copy is not $source, byte for byte" >&2; status=1; }
done

[ "$status" = 0 ] && echo "boundary: ${#relay_files[@]} relay-side and ${#tool_files[@]} Tool-side files read only their own side and protocol/; relay/src/ imports no chess rules; the word list copies match protocol/"
exit "$status"
