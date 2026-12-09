# Chess AVDs: recipe

LP3-shaped emulators for the chess Tool: `LightPhone3-chess` on port 5556 and `LightPhone3-chess-2` on port 5558, so two `mise run ci` runs can overlap. They run next to `LightPhone3` (5554) without touching it. The steps below build `LightPhone3-chess`; for the second AVD, see "A second AVD" at the end.

## Why a fresh build and not a copy of the overlay

While `LightPhone3` runs, qemu holds all its `*.qcow2` overlays open read-write (`lsof` shows FD mode `u`), and `userdata-qemu.img.qcow2` is still being written. A copy made then can be inconsistent. So the clone reuses only the static `config.ini` and repeats DECISIONS D2 on the same system image (`system-images;android-34;default;arm64-v8a`, test-keys).

You can copy the overlays once `LightPhone3` is shut down. The recipe below does not need that.

## 1. Create the AVD (LightPhone3 files are only read)

```bash
D=~/.android/avd/LightPhone3-chess.avd
mkdir "$D"
sed -e 's/^avd.id=.*/avd.id=LightPhone3-chess/' -e 's/^avd.name=.*/avd.name=LightPhone3-chess/' \
    ~/.android/avd/LightPhone3.avd/config.ini > "$D/config.ini"
printf 'avd.ini.encoding=UTF-8\npath=%s\npath.rel=avd/LightPhone3-chess.avd\ntarget=android-34\n' "$D" \
    > ~/.android/avd/LightPhone3-chess.ini
emulator -list-avds   # LightPhone3, LightPhone3-chess
```

(`config.ini` already has `hw.lcd.density=480` and 1080x1240.)

## 2. Boot on 5556 (use these flags on every boot)

```bash
nohup emulator -avd LightPhone3-chess -port 5556 -writable-system -no-snapshot -no-boot-anim \
  -dns-server 1.1.1.1,8.8.8.8 -no-window > emu-5556.log 2>&1 &
bash wait-boot.sh          # polls adb -s emulator-5556 for sys.boot_completed
```

Leave out `-no-window` to get a window.

## 3. One-time setup (D2). Every adb call uses `-s emulator-5556`

```bash
A="adb -s emulator-5556"
$A root && $A wait-for-device && $A remount     # first time: "Overlayfs enabled ... reboot"
bash wait-boot.sh reboot
$A root && $A wait-for-device && $A remount
$A shell mkdir -p /system/priv-app/LightOSEmulator
$A push ~/dev/light-sdk/sdk/emulator/build/outputs/apk/debug/emulator-debug.apk \
        /system/priv-app/LightOSEmulator/LightOSEmulator.apk
$A shell chmod 644 /system/priv-app/LightOSEmulator/LightOSEmulator.apk
bash wait-boot.sh reboot                        # PackageManager picks it up as system, uid 1000
$A shell settings put global window_animation_scale 0
$A shell settings put global transition_animation_scale 0
$A shell settings put global animator_duration_scale 0
$A shell wm density 480
$A shell cmd overlay enable-exclusive --category com.android.internal.systemui.navbar.gestural
bash set-home.sh    # root, set-home-activity com.thelightphone.sdk.emulator/.MainActivity, wait until persisted
```

Gotcha: `set-home-activity` is written to `package-restrictions.xml` lazily. The first time, `emu kill` ran a few seconds after setting it and the setting was lost; Launcher3 was home on the next boot. `set-home.sh` waits until the file names the package before it returns.

## 4. Verify

```bash
bash verify.sh
```

Expected: avd `LightPhone3-chess`, density 480, size 1080x1240, `app=1080x1168`, `[x] ...navbar.gestural` and `navigation_mode` 2, `/system/priv-app/LightOSEmulator/LightOSEmulator.apk` with `uid=1000`, HOME resolves to `com.thelightphone.sdk.emulator/.MainActivity`, animation scales 0 0 0, `ping lichess.org` resolves and gets a reply. The emulator's user-mode network garbles ICMP timings, so the ping only proves DNS and reachability.

## 5. Shut down

```bash
adb -s emulator-5556 emu kill
adb devices     # emulator-5554 still listed, unchanged
```

Helper scripts `wait-boot.sh`, `set-home.sh` and `verify.sh` are in this directory. They reach the emulator only through `scripts/chess-emu.sh`, so they follow `CHESS_AVD` and `CHESS_EMU_HOST`.

## A second AVD: `LightPhone3-chess-2` on 5558, here or on another Mac

`scripts/chess-emu.sh` maps each AVD to its port (5556, 5558). The second AVD can run on another Mac with an Android SDK in `~/Library/Android/sdk`, to keep this one's memory free. Builds, installs and the signoff post still run here; adb reaches the other Mac's adb server through an ssh tunnel on local port 5038.

1. Copy the system image and the config (on the other Mac, `$H` is its home directory):

   ```bash
   rsync -a ~/Library/Android/sdk/system-images/android-34/default/arm64-v8a \
     "$HOST":Library/Android/sdk/system-images/android-34/default/
   sed -e 's/^avd.id=.*/avd.id=LightPhone3-chess-2/' -e 's/^avd.name=.*/avd.name=LightPhone3-chess-2/' \
     ~/.android/avd/LightPhone3-chess.avd/config.ini > config.ini
   ssh "$HOST" 'mkdir -p ~/.android/avd/LightPhone3-chess-2.avd'
   scp config.ini "$HOST":.android/avd/LightPhone3-chess-2.avd/
   ssh "$HOST" "printf 'avd.ini.encoding=UTF-8\npath=$H/.android/avd/LightPhone3-chess-2.avd\npath.rel=avd/LightPhone3-chess-2.avd\ntarget=android-34\n' > ~/.android/avd/LightPhone3-chess-2.ini"
   ```

   On this Mac, skip the ssh: write the two files under `~/.android/avd/` as in step 1, with `-2`.
2. `export CHESS_AVD=LightPhone3-chess-2 CHESS_EMU_HOST=$HOST` (leave `CHESS_EMU_HOST` unset on this Mac), then `mise run emu`. On another Mac it boots headless with 2 GB of RAM and returns; its log is `~/emu-5558.log` there.
3. Step 3 above with `A=scripts/chess-emu.sh` instead of `adb -s emulator-5556` and `scripts/emulator/` for the helpers. Pull the LightOS emulator APK from the first AVD so both match: `CHESS_AVD=LightPhone3-chess CHESS_EMU_HOST= scripts/chess-emu.sh pull /system/priv-app/LightOSEmulator/LightOSEmulator.apk .`
4. Reboot once more (`bash scripts/emulator/wait-boot.sh reboot`). On the first boot, Android shows "Viewing full screen" over the LightOS emulator: `mise run ui tap "GOT IT"`, or CI's focus check fails.
5. `bash scripts/emulator/verify.sh`: the same values as step 4, with avd `LightPhone3-chess-2`.

Shut it down with `ssh "$HOST" '~/Library/Android/sdk/platform-tools/adb -s emulator-5558 emu kill'`: `adb emu` talks to the emulator's console on the machine it runs on, so it does not work through the tunnel.
