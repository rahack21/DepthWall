#!/usr/bin/env bash
# Runs on an emulator in CI: converts a photo, sets the wallpaper, checks that it goes idle.
set -u
P=com.rahack21.depthwall
mkdir -p shots
adb install -r -t app/build/outputs/apk/debug/app-debug.apk || exit 1
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk || exit 1
adb shell setprop log.tag.DepthWall DEBUG
adb logcat -c

shot() { adb shell log -t DepthWall "shot $1"; adb exec-out screencap -p > "shots/$1.png"; }
find_at() { # centre of the first element whose text matches
  adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1
  adb pull /sdcard/ui.xml shots/ui.xml > /dev/null 2>&1
  local at
  at=$(python3 - "$1" <<'PY'
import re, sys
import xml.etree.ElementTree as E
for n in E.parse('shots/ui.xml').iter('node'):
    if any(re.fullmatch(sys.argv[1], n.get(k) or '', re.I) for k in ('text', 'content-desc')):
        a, b, c, d = map(int, re.findall(r'\d+', n.get('bounds')))
        print((a + c) // 2, (b + d) // 2)
        break
PY
)
  echo "$at"
}
tap() {
  local at; at=$(find_at "$1")
  echo "tap '$1' at: $at"
  [ -n "$at" ] && adb shell input tap $at
}
row_left() { # scrolls the row of choices under a title
  local at; at=$(find_at "$1"); set -- $at
  [ -n "${2:-}" ] && adb shell input swipe 950 $(($2 + 130)) 150 $(($2 + 130)) 500
  sleep 1
}

adb shell am instrument -w $P.test/androidx.test.runner.AndroidJUnitRunner | tee shots/test.txt

adb shell pm clear $P
adb shell am start -W -n $P/.MainActivity
sleep 12; shot 1-app
adb shell input swipe 300 500 800 700 1500 & sleep 1.1; shot 2-drag; wait
sleep 2
# Turn the clock on, pick a font, then drag the clock itself.
panel_up() { adb shell input swipe 540 1700 540 "$1" 900; sleep 1.5; }
panel_up 1380; tap 'Clock on wallpaper'; sleep 2; shot 2a-clock
panel_up 1380; tap 'Righteous'; sleep 2; shot 2b-font
adb shell input swipe 540 480 540 950 900; sleep 2; shot 2c-moved
panel_up 1450; tap 'Orange'; sleep 1; shot 2d-colour
panel_up 1420; row_left 'Date font'; row_left 'Date font'; tap 'Pacifico'; sleep 1; shot 2e-date-font
panel_up 1500; row_left 'Date colour'; row_left 'Date colour'; tap 'Custom'; sleep 2; shot 2f-custom
tap 'Use colour'; sleep 1; panel_up 1450; shot 2g-sliders
adb shell input swipe 540 850 540 900 100 # a short drag must keep the size
adb shell run-as $P cat shared_prefs/depthwall.xml | tee shots/prefs.xml
tap 'Set as wallpaper'; sleep 6; shot 3-system-preview
tap 'Set wallpaper'; sleep 3; shot 4-choice
tap 'Home screen|Home and lock screens|Set on home screen'; sleep 4
adb shell 'log -t DepthWall HOME; input keyevent HOME'; date; sleep 5; shot 5-home; date
adb emu sensor set acceleration 3.5:9.0:1 ; sleep 1; shot 6-home-tilted; sleep 15; shot 7-home-later
adb shell dumpsys wallpaper | grep -m3 -i depthwall | tee shots/wallpaper.txt

pip install -q --break-system-packages pillow
python3 - <<'PY'
import glob,base64,io
from PIL import Image
o=[Image.open(f).convert('RGB').resize((400,890)) for f in sorted(glob.glob('shots/2*.png')+glob.glob('shots/[567]*.png'))][1:]
w=Image.new('RGB',(1600,890*((len(o)+3)//4)))
for i,x in enumerate(o): w.paste(x,(400*(i%4),890*(i//4)))
b=io.BytesIO();w.save(b,'JPEG',quality=80);t=base64.b64encode(b.getvalue()).decode()
for i in range(0,len(t),3000): print('IMG:'+t[i:i+3000])
PY
# With the phone still, the frame loop must stop.
sleep 12
adb logcat -d > shots/logcat.txt
grep DepthWall shots/logcat.txt | tail -80
grep -q "FATAL EXCEPTION" shots/logcat.txt && { echo "App crashed"; exit 1; }
grep -q "^OK (" shots/test.txt || { echo "Device tests failed"; exit 1; }
grep -q 'clock_font">asset:Righteous' shots/prefs.xml || { echo "Font was not saved"; exit 1; }
grep -q 'clock_color' shots/prefs.xml || { echo "Colour was not saved"; exit 1; }
grep -q 'date_font' shots/prefs.xml || { echo "Date font was not saved"; exit 1; }
grep -q 'clock_y' shots/prefs.xml || { echo "Clock did not move"; exit 1; }
# The wallpaper must really be on screen. An empty one compresses to almost nothing.
size=$(stat -c %s shots/7-home-later.png); echo "home screenshot: $size bytes"
[ "$size" -gt 400000 ] || { echo "Home screen is blank"; exit 1; }
grep -qi depthwall shots/wallpaper.txt || { echo "Wallpaper was not set"; exit 1; }
grep -q "Idle after" shots/logcat.txt || { echo "Renderer never went idle"; exit 1; }
