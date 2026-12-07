# Karballo anchor

The reference opponent of the Level calibration's `anchor` mode (docs/levels.md "Method"): Karballo
(github.com/albertoruibal/karballo, MIT, commit a709a7e) behind a line server, in its own process.
`LevelCalibrationTest` starts it when `-Dcalibrate.karballo` names the built `serve`. Karballo is
not part of the Tool's build, and no Karballo source is committed here.

- `flatten.sh` clones Karballo at the pinned commit into `karballo/` and copies `karballo-common`
  plus `karballo-jvm` into `flat/engine/src` as one plain Kotlin/JVM tree. It deletes the UCI,
  thread, file and PGN-file code, and adds `overlay/LightPlatformUtils.kt` (a seedable
  `kotlin.random` source, so a run replays). It fixes 15 deprecated `toLowerCase`/`toUpperCase`
  calls for Kotlin 2.3.20, marks `stop`, `thinkToTime` and `thinkToNodes` `@Volatile`, and
  synchronizes `BitboardAttacks.getInstance()`. It uses the BSD `sed -i ''` of macOS.
- `flat/serve` is the line server (`Serve.kt` documents the protocol). `flat/engine` compiles the
  flattened tree. Both `karballo/` and `flat/engine/src` are ignored by git.

To build, from the repo root with JDK 17:

```sh
sh scripts/karballo-anchor/flatten.sh
./gradlew -p scripts/karballo-anchor/flat :serve:installDist
```

The binary is `scripts/karballo-anchor/flat/serve/build/install/serve/bin/serve`. Pass its absolute
path in `-Dcalibrate.karballo`: the test runs in `tool/` and is skipped when the path names no
executable file.

Karballo's built-in limiter (Elo 500-2100) randomly rejects better Moves at every node of the search.
docs/levels.md says why its Elo labels are not used.

This folder began as the Karballo engine spike (2026-09-27), which compared Karballo with Pirarucu.
The decision log ("Karballo spike") records the results. The spike's benchmark, head-to-head and
logs were deleted on 2026-12-06 and are in the git history under `spikes/karballo`.
