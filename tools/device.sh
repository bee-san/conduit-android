#!/bin/bash
# Installs the debug app and its tests, runs one test class, and keeps its log and pictures.
mkdir -p out
sleep 60 # let a fresh system image settle
adb logcat -c
adb logcat -G 8M
P=app.conduit.android.debug
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
timeout 900 adb shell am instrument -w -r -e class "$1" $P.test/androidx.test.runner.AndroidJUnitRunner | tee out/run.txt
adb logcat -d > out/logcat.txt
adb exec-out run-as $P tar c -C files shots > out/shots.tar || true
grep -E ' Probe *:' out/logcat.txt
grep -q '^OK (' out/run.txt
