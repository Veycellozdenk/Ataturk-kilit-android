#!/bin/bash
# Emülatör testi: ekranda verilen yazıyı (büyük/küçük harf duyarsız) bulup ortasına dokunur.
adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1
adb pull /sdcard/u.xml /tmp/u.xml >/dev/null 2>&1
b=$(tr '>' '\n' < /tmp/u.xml | grep -i -E "(text|content-desc)=\"$1\"" | head -1 | sed -E 's/.*bounds="\[([0-9]+),([0-9]+)\]\[([0-9]+),([0-9]+)\]".*/\1 \2 \3 \4/')
if [ -n "$b" ]; then set -- $b; adb shell input tap $(( ($1+$3)/2 )) $(( ($2+$4)/2 )); echo "dokunuldu: $b"; else echo "bulunamadi: $1"; tr '>' '\n' < /tmp/u.xml | grep -o 'text="[^"]*"' | head -40; fi
