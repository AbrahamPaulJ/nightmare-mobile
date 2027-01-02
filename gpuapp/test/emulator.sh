#!/bin/bash
# The app with a stand-in for its programs and a small file for the model: each way a run can end, by its text, its files and its screen.
P=com.abrah.gpucheck; O=$RUNNER_TEMP/shots; D=/data/data/$P/files; mkdir -p "$O"; R=0
python3 gpuapp/test/server.py "$RUNNER_TEMP/serve" "$O/server.txt" & S=$!
adb root; sleep 3; adb wait-for-device; adb install -r "$RUNNER_TEMP/stub-signed.apk" || exit 1
adb shell settings put global hide_error_dialogs 1   # the emulator's own home screen may hang, and its dialog then lies over the app
shot() { adb exec-out screencap -p > "$O/$1.png"; }
at() { adb shell uiautomator dump /sdcard/u.xml >/dev/null; adb shell cat /sdcard/u.xml | grep -oiE "text=\"$1\"[^>]*bounds=\"[^\"]*\"" | head -1; }
tap() { B=$(at "$1" | grep -oE '[0-9]+' | tail -4 | tr '\n' ' '); set -- $B; adb shell input tap $((($1+$3)/2)) $((($2+$4)/2)); }
go() { adb shell am start -W -n $P/.Main >/dev/null; sleep 2; }
ended() { for i in $(seq 60); do adb shell cat $D/result.txt 2>/dev/null | grep -q 'End of the test' && break; sleep 1; done; sleep 2; adb shell cat $D/result.txt > "$O/$1.txt"; }
ok() { if eval "$2"; then echo "ok   $1"; else echo "FAIL $1"; R=1; fi; }
# The text to share stands right under the line above it, not out of sight.
seen() { ok "$1: the text is on the screen" "[ \"\$(at '[^\"]*GPU check 2[^\"]*' | grep -oE '[0-9]+' | tail -3 | head -1)\" -lt 1200 ]"; }
files() { adb shell ls $D | tr '\r\n' '  '; }
play() { adb shell "setprop debug.gpucheck '$1'"; }
run() { play "$2"; go; adb shell rm -f $D/result.txt; tap Start;  # without the last run's text, whose end would be taken for this one's
  ended "$1"; shot "$1"; head -1 "$O/$1.txt"; }
go; shot 0-first
run 1-wrong wrong;   ok "wrong answers: said, both ways tried" "head -1 '$O/1-wrong.txt' | grep -q 'wrong answers' && grep -q 'another way' '$O/1-wrong.txt'"; seen "1-wrong"
run 2-small small;   ok "lost small numbers: said" "head -1 '$O/2-small.txt' | grep -q 'loses small numbers'"; seen "2-small"
run 3-build build;   ok "programs that cannot be built: said, with the reason" "head -1 '$O/3-build.txt' | grep -q 'could not build the programs' && grep -q 'a reason in many words' '$O/3-build.txt'"; seen "3-build"
ok "none of them fetched anything" "[ ! -s '$O/server.txt' ] && ! files | grep -q model"
run 4-right '';      ok "a picture, with the time and both comparisons" "head -1 '$O/4-right.txt' | grep -qx 'Result: a picture was drawn in 67 seconds, step 1 45.1 dB, step 10 45.1 dB.'"
ok "the download went on after a break and after 'busy'" "[ \"\$(grep -c asked '$O/server.txt')\" = 3 ] && grep -q 'bytes=[1-9]' '$O/server.txt' && grep -q downloaded '$O/4-right.txt'"
ok "the whole model is gone, the 8-bit one stays" "files | grep -q rows.safetensors && ! files | grep -q model.part"
ok "the picture is the one that was drawn" "[ \"\$(adb shell sha256sum $D/picture.png | cut -c1-64)\" = \"\$(sha256sum '$RUNNER_TEMP/assets/words.safetensors' | cut -c1-64)\" ]"
ok "a program started by the app finds the driver" "grep -q 'STUB driver: loaded' '$O/4-right.txt'"
ok "and one started by Android's linker, from the app's own folder" "sed -n '/downloaded program/,/3 of 5/p' '$O/4-right.txt' | grep -q 'STUB driver: loaded'"
ok "nothing about the phone's maker or model" "! grep -qiE \"\$(adb shell getprop ro.product.model | tr -d '\r')|\$(adb shell getprop ro.product.manufacturer | tr -d '\r')\" '$O/4-right.txt'"
tap 'Share picture'; sleep 3; shot 5-share; adb shell input keyevent BACK; sleep 1
run 6-noint8 noint8; ok "the other way, where only that is right, and no second download" "head -1 '$O/6-noint8.txt' | grep -q 'picture was drawn' && grep -q 'picture .*i8conv=0' '$O/6-noint8.txt' && grep -q 'earlier run' '$O/6-noint8.txt' && [ \"\$(grep -c asked '$O/server.txt')\" = 3 ]"
run 7-crash crash;   ok "a crash while drawing: said, and no old picture" "head -1 '$O/7-crash.txt' | grep -q 'could not be drawn' && grep -q 'crashed (signal 6)' '$O/7-crash.txt' && ! files | grep -q picture.png"; seen "7-crash"
play slow; go; tap Start; sleep 14; shot 8-drawing; adb shell input keyevent HOME; ended 8-left; go; shot 8-left
seen "left while drawing"; ok "left while drawing: stopped" "grep -q 'the app was left' '$O/8-left.txt'"
tap Start; sleep 9; adb shell am force-stop $P; go; shot 9-after-a-kill; seen "after a kill"
ok "after a kill the text says so" "at '[^\"]*The last run ended here[^\"]*' | grep -q ended"
adb shell settings put system font_scale 1.5; adb shell am force-stop $P; go; shot 11-large; adb shell uiautomator dump /sdcard/b.xml > /dev/null; adb shell cat /sdcard/b.xml | grep -oE 'text="(Copy|Share text|Share picture)"[^>]*bounds="[^"]*"' | grep -oE '[0-9]+,[0-9]+' | cut -d, -f2 | paste - - | tee "$O/11-large.txt"
ok "with large letters the three buttons stand in one line" "[ \$(wc -l < '$O/11-large.txt') = 3 ] && [ \$(sort -u '$O/11-large.txt' | wc -l) = 1 ]"
adb shell settings put system font_scale 1.0; adb shell cmd uimode night yes; sleep 2; run 10-dark ''
adb logcat -d | grep -E 'FATAL|AndroidRuntime' | head; kill $S; cat "$O/server.txt" "$O/4-right.txt"; [ $R = 0 ] && echo "all passed"; exit $R
