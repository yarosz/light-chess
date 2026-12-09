#!/usr/bin/env bash
# Verify the Chess AVD (CHESS_AVD). Every adb call goes through scripts/chess-emu.sh, which finds it by name.
a() { "$(dirname "$0")/../chess-emu.sh" "$@"; }
echo "avd:";      a shell getprop ro.boot.qemu.avd_name
echo "density:";  a shell wm density
echo "size:";     a shell wm size
echo "app:";      a shell dumpsys window displays | grep -m1 ' app=' | grep -oE 'app=[0-9]+x[0-9]+'
echo "nav:";      a shell cmd overlay list | grep -i navbar
echo "navigation_mode (2=gestural):"; a shell settings get secure navigation_mode
echo "priv-app:"; a shell ls -l /system/priv-app/LightOSEmulator/
                  a shell pm path com.thelightphone.sdk.emulator
                  a shell dumpsys package com.thelightphone.sdk.emulator | grep -m1 'uid='
echo "home:";     a shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME | tail -1
                  a shell dumpsys window | grep -m1 mCurrentFocus
echo "animations:"; for k in window_animation_scale transition_animation_scale animator_duration_scale; do a shell settings get global $k; done
echo "dns:";      a shell ping -c1 -W5 lichess.org
