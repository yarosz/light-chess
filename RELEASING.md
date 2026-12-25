# Releasing

Light builds and signs community Tools from a public commit (see
[light-sdk/builder](https://github.com/lightphone/light-sdk/tree/main/builder)). So a Chess release is a
tagged commit on `main`, not an APK we build.

## Versioning

- `tool/lighttool.toml` carries both numbers; bump them together in the release PR.
  - `versionName`: semver `X.Y.Z`, no pre-release suffix (Light rejects them). `UiCopy.VERSION` shows
    it on the About screen, and `ToolMetadataTest` keeps the two equal.
    Change it in every release, together with `versionCode`: a Game stopped as "Update Chess" is
    read again only by a Tool whose `versionName` differs from the one that stopped it (PV44).
  - `versionCode`: +1 every release, never reused, never lower. Light's build server rejects a
    `versionCode` that isn't greater than the last published one, and Android refuses to install a
    lower one over a higher one. 0.1.0 is `versionCode = 1`, 0.2.0 is `2`, 0.3.0 is `3`,
    0.3.1 is `4`, 0.4.0 is `5`, 0.4.1 is `6`, 0.5.0 is `7`, 0.5.1 is `8`,
    0.6.0 is `9`, 0.6.1 is `10`, 0.6.2 is `11`, 0.7.0 is `12`, 0.7.1 is `13`,
    0.7.2 is `14`, 0.7.3 is `15`, 0.7.4 is `16`,
    0.7.5 is `17` (tagged, never submitted), 0.7.6 is `18`, 0.7.7 is `19`,
    0.7.8 is `20`, 0.8.0 is `21`.
- The Tool id `com.yarosz.chess` is permanent from the first published build. Never change it.
- Tag the merged release commit `vX.Y.Z`. The GitHub Release carries notes only, no APK.
- Release notes users see are the changelog entered on Light's dashboard: one to three lines, in the
  listing's voice, kept in `docs/release-notes/X.Y.Z.md`, and passed through the technical-writing
  pass. GitHub Releases are for developers.
- A release that changes the Pack says so in its notes: finished Puzzles, the Player Rating and Missed
  carry over (F1). A release that leaves the Pack alone leaves that line out.
- The dashboard's changelog may share the Tool description's 255-character limit (over it, the server
  answers 500 and the page does nothing). Keep the submitted text at most 255 characters: 0.5.1's
  two lines (287) went in as one shortened line (227). Since PV63 the notes file is what both the
  dashboard and What's new get, so write it within 255 and submit it unshortened (`WhatsNewTest`).
- Copy (owner, PV69): a bug fix's line starts "Fixed a bug where ...". A privacy win gets its own
  line even when the in-app privacy notice doesn't change.

## Why we never publish our own APKs

Local builds are signed with the SDK's shared development key, which is public. Anyone could sign an
"update" with it that Android would accept over ours. Only Light-signed builds are distributed.

Anyone who has run a dev-signed build needs to uninstall it before installing a Light-signed one,
because the signatures differ; uninstalling deletes the Player Rating, the history and Missed.

## Rollback

Light rejects a lower `versionCode`, so there is no "go back". A rollback is a new release, with a
higher `versionCode`, carrying the old code. The save file (`puzzles.json`) therefore tolerates a newer
`schemaVersion` than the code knows: it is read leniently, never crashes, and keeps its `.bak`.

## Checklist

Release PR (version bump, notes, and the `light-sdk` submodule at Light's newest SDK tag):

- [ ] `build` (GitHub Actions) and `signoff/emulator` green, as for every PR.
- [ ] The LP3 checks open in `LEDGER.md`, done under the phone lease.
- [ ] `scripts/release-check.sh scan`, with `RELEASE_SCAN_PRIVATE` naming a local file of private
      patterns (names, serials, hostnames), one extended regex per line. The file stays outside the
      repo. The scan covers every tracked file and every commit on every branch.
- [ ] `scripts/release-check.sh relay`: `tool/lighttool.toml` declares INTERNET (ADR 0004), so
      `RelayConfig.URL` must name the deployed Relay over HTTPS; it fails while the URL is empty (W8).
      The script doesn't reach the Relay: also check that `curl https://chessfax.com/health`
      answers `{"status":"ok",...}` (W11, chessfax/relay README.md "Deploying"). Only a release build talks
      to `RelayConfig.URL`; debug and benchmark builds talk to staging,
      `https://staging.chessfax.com` (PV58, `BoundaryTest`). Test online Games on those, or with
      chessfax/relay's `node scripts/play-games.mjs` (staging by default): production's Public Log is permanent,
      for real players' Games and the owner's famous Games played on Light's signed release.
      Staging is behind Cloudflare Access (PV83). A test build reaches it with a service token
      from the environment of the machine that builds it, `CF_ACCESS_CLIENT_ID` and
      `CF_ACCESS_CLIENT_SECRET`, for example `op run --env-file <a local file of op:// references>
      -- mise run ci`, or `-Prelay.accessId` and `-Prelay.accessSecret`. Gradle refuses one without
      the other. Never write the values into the repo, a commit, a PR or a log. The app sends the
      two headers to staging.chessfax.com only, and release carries neither (`BoundaryTest`,
      `scripts/release-check.sh apk`), so nothing changes in the build Light makes.
- [ ] Release order for a protocol major: the deployed Relay must serve major N before any Chess
      whose requests go through `/vN/` is submitted to Light. `scripts/release-check.sh relay` reads
      N from `Protocol.REQUEST_VERSION` in `relay/Protocol.kt` and prints the step: `curl -s
      https://chessfax.com/health` must list N in `majors`. It stays offline, so this check is by
      hand: a Chess on a Relay without its major could send no request, and Play online would not
      work.
- [ ] `scripts/release-check.sh apk`: the unsigned, minified release, as Light builds it. It checks
      the package, `versionCode` and `versionName` with `aapt dump badging`, fails on any permission
      beyond the set Light's SDK merges in, and prints the APK's size. It fails if the APK carries
      any of the staging Access token (PV83): a `BuildConfig.RELAY_ACCESS_ID` or `RELAY_ACCESS_SECRET`
      with a value, a string shaped like an Access client id, or the header names, which R8 drops
      from a release with no token. Run it under the token's environment (`op run ...`) and it also
      fails if either value is anywhere in the APK. `scripts/release-check.sh apk <file>` checks an
      APK already built.
- [ ] `scripts/release-check.sh run`: the minified release (dev-signed, emulator only) opens, solves a
      Puzzle and shows About with the Pack's dump date, and the Tool's uid shows no network traffic.
      R8 must not strip what kotlinx-serialization needs: the save file and the Pack manifest are read
      through it. This dev-signed release talks to production, as Light's does: play no online Game
      on it (PV58).
- [ ] `scripts/release-check.sh upgrade vX.Y.Z-1` (the previous release tag): that build with two
      solved Puzzles, then this one installed over it. The Player Rating, Missed and the rated history
      must be unchanged.
- [ ] `mise run light-build` on the committed release HEAD: Light's extractor on a clean clone, then an
      offline, unsigned, minified release against the pinned SDK, with the Gradle flags Light's builder
      passes (arm64-v8a only, `toolOnly`). Uncommitted work is invisible to it.
- [ ] Release notes: one to three lines in `docs/release-notes/X.Y.Z.md`, at most 255 characters for the dashboard.
      The same PR adds `ReleaseNotes("X.Y.Z", <the notes' lines, exactly>)` at the top of
      `UiCopy.WHATS_NEW`: What's new shows every release a user hasn't opened (PV63, PV69), and
      `WhatsNewTest` holds each to its notes file. A release that was tagged but never submitted
      leaves the table, and this release's notes carry its changes. The lines also go in
      `docs/domain-ignore.txt`.

After merge and tag. These follow "Submitting Your Tool" in
[Light's SDK README](https://github.com/lightphone/light-sdk#submitting-your-tool) (announced in
[discussion #266](https://github.com/orgs/lightphone/discussions/266)); Light may change them. Under
Light's AI policy, everything sent to Light comes from the maintainer personally, never from an agent.

- [ ] Review the release against Light's
      [TOOL_GUIDELINES.md](https://github.com/lightphone/light-sdk/blob/main/TOOL_GUIDELINES.md).
- [ ] First submission only: on [Light's dashboard](https://dashboard.thelightphone.com/), Settings ->
      Account -> Developer Account (developer mode on) -> Manage Custom Tools -> Submit New Tool. Light
      reads the package name from the repo's default branch, and it can never change.
- [ ] The Tool's page has at least one image (Light requires one for approval; add it when creating
      the Tool or later): `mise run ui shot` screenshots of Home and a board.
- [ ] On the Tool's page, "submit build": the git ref (the tag's commit) and a short changelog, the
      lines of `docs/release-notes/X.Y.Z.md` (at most 255 characters). Only one build can be active at a time, and the
      `versionCode` must be higher than the last Version listed on the page.
- [ ] Wait for the build. A failed build has "view details" (the error) and "retry build" (the same
      ref) under Builds; a successful one has "download apk" and becomes a Version "pending approval".
      Light replies by email; questions go to tools@thelightphone.com. If a build failure looks like
      Light's side (light-sdk or its servers), the maintainer may open an issue on lightphone/light-sdk.
- [ ] When Light's signed build is ready: download it, check the package id, `versionName` and
      `versionCode` with `aapt dump badging <apk>`, install it on a Light Phone III, solve a Puzzle,
      open About, and only then share it.
- [ ] Read `sdkGitRef` in the signed APK's `META-INF/light-trust.json`: the SDK Light built with. Light's
      builder uses its own SDK, not the `light-sdk` submodule: 0.7.8 pinned v0.4.4 and Light built it with
      v0.4.2 (f43c5f5; the manifest's SDK_VERSION says 0.4.2). A feature that needs a newer SDK than that
      is not in Light's build, whatever the submodule pins: check what Light builds with before relying
      on it.
