#!/usr/bin/env bash
# Runs on an emulator in CI: converts a photo, sets the wallpaper, checks that it goes idle.
set -u
P=com.rahack21.depthwall
mkdir -p shots
adb install -r -t app/build/outputs/apk/debug/app-debug.apk || exit 1
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk || exit 1
adb shell setprop log.tag.DepthWall DEBUG
adb logcat -c

shot() { adb exec-out screencap -p > "shots/$1.png"; }
tap() { # taps the first element whose text matches
  adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1
  adb pull /sdcard/ui.xml shots/ui.xml > /dev/null 2>&1
  local at
  at=$(python3 - "$1" <<'PY'
import re, sys
import xml.etree.ElementTree as E
for n in E.parse('shots/ui.xml').iter('node'):
    if re.fullmatch(sys.argv[1], n.get('text') or n.get('content-desc') or '', re.I):
        a, b, c, d = map(int, re.findall(r'\d+', n.get('bounds')))
        print((a + c) // 2, (b + d) // 2)
        break
PY
)
  echo "tap '$1' at: $at"
  [ -n "$at" ] && adb shell input tap $at
}

adb shell am instrument -w $P.test/androidx.test.runner.AndroidJUnitRunner | tee shots/test.txt

adb shell pm clear $P
adb shell am start -W -n $P/.MainActivity
sleep 12; shot 1-app
adb shell input swipe 300 500 800 700 1500 & sleep 1.1; shot 2-drag; wait
sleep 2
tap 'Set as wallpaper'; sleep 6; shot 3-system-preview
tap 'Set wallpaper'; sleep 3; shot 4-choice
tap 'Home screen|Home and lock screens|Set on home screen'; sleep 4
adb shell input keyevent HOME; sleep 5; shot 5-home
adb emu sensor set acceleration 3.5:9.0:1 ; sleep 1; shot 6-home-tilted
adb shell dumpsys wallpaper | grep -m3 -i depthwall | tee shots/wallpaper.txt

# With the phone still, the frame loop must stop.
sleep 12
adb logcat -d > shots/logcat.txt
grep DepthWall shots/logcat.txt | tail -40
grep -q "FATAL EXCEPTION" shots/logcat.txt && { echo "App crashed"; exit 1; }
grep -q "OK (1 test)" shots/test.txt || { echo "Depth test failed"; exit 1; }
grep -qi depthwall shots/wallpaper.txt || { echo "Wallpaper was not set"; exit 1; }
grep -q "Idle after" shots/logcat.txt || { echo "Renderer never went idle"; exit 1; }
