#!/bin/bash
# Installs the stub build, presses Start, and looks at the screen, the crash line, and the text after a kill.
set -x
P=com.abrah.gpucheck; O=$RUNNER_TEMP/shots; mkdir -p "$O"
adb install -r "$RUNNER_TEMP/stub-signed.apk"
shot() { adb exec-out screencap -p > "$O/$1.png"; }
tap() { adb shell uiautomator dump /sdcard/u.xml >/dev/null; B=$(adb shell cat /sdcard/u.xml | grep -oiE "text=\"$1\"[^>]*bounds=\"[^\"]*\"" | head -1 | grep -oE '[0-9]+' | tail -4 | tr '\n' ' '); set -- $B; adb shell input tap $((($1+$3)/2)) $((($2+$4)/2)); }
go() { adb shell am start -W -n $P/.Main; sleep 2; }
go; shot 1-first; tap Start; sleep 5; shot 2-running; sleep 22; shot 3-done
adb shell run-as $P cat files/result.txt || adb root && sleep 3 && adb shell cat /data/data/$P/files/result.txt | tee "$O/result.txt"
adb shell am force-stop $P; go; shot 4-last-result
tap Start; sleep 4; adb shell am force-stop $P; go; shot 5-after-a-kill
tap Start; sleep 4; adb shell input keyevent HOME; sleep 2; go; shot 6-app-left
adb shell am force-stop $P; adb shell cmd uimode night yes; sleep 2; go; shot 7-dark
adb logcat -d | grep -E 'FATAL|AndroidRuntime' | head
head -1 "$O/result.txt" | grep -qx 'Result: right answers, quicker way right, 0.90 s a step at 512, 1024 not measured' && grep -q 'STUB driver: loaded' "$O/result.txt" && grep -q 'crashed (signal 6)' "$O/result.txt" && grep -q 'End of the test' "$O/result.txt" && grep -c RIGHT "$O/result.txt"
