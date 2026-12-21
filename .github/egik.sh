#!/bin/bash
# Emülatör testi: telefonu sola ve sağa eğip ekran görüntüsü alır (parallax kayması).
adb emu sensor set acceleration 6:7.5:2; sleep 1.5; adb exec-out screencap -p > $1_sola_egik.png
adb emu sensor set acceleration -6:7.5:2; sleep 1.5; adb exec-out screencap -p > $1_saga_egik.png
adb emu sensor set acceleration 0:9.8:0; sleep 2
