#!/bin/sh
# Run on an Android emulator: photograph each screen and print one contact sheet as base64.
APP=com.sidalchemist.v2
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb push tests/demo.mid /data/local/tmp/demo.mid
adb shell run-as $APP mkdir -p files
adb shell run-as $APP cp /data/local/tmp/demo.mid files/demo.mid
adb logcat -c
mkdir -p shots

start() {
    adb shell am force-stop $APP
    adb shell am start -W -n $APP/.MainActivity --ei page "$1"
}
shot() { adb exec-out screencap -p > "shots/$1.png"; }

adb shell am start -W -n $APP/.MainActivity; sleep 8; shot 1-empty
start 0; sleep 8; shot 2-parts
start 1; sleep 3; shot 3-working; sleep 40; shot 4-stage
start 2; sleep 30; shot 5-scopes
adb shell am start -W -n $APP/.SearchActivity --es query "greensleeves" ; sleep 12; shot 6-search

echo "=== crashes ==="
adb logcat -d -b crash | tail -40
montage -label '%t' shots/*.png -tile 5x -geometry 360x+6+6 -quality 72 sheet.jpg
echo "=== SHEET BEGIN ==="
base64 -w 4000 sheet.jpg
echo "=== SHEET END ==="
