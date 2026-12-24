#!/bin/bash
# Emülatör testi: ekran açılınca kilit ekranı güncel mi (saat ileri, ertesi gün, süreç kapatma, başka duvar kâğıdı), ekran koruyucu ve bütün sayfalar/pencereler.
P=com.bizozdenkiz.kilit; A="adb shell am start -n $P/.MainActivity -f 0x10008000"; R=bayat.txt; : > $R
yaz() { echo "$*" | tee -a $R; }
cek() { adb exec-out screencap -p > "$1.png"; }
kimlik() { adb shell dumpsys wallpaper | tr -d '\r' | awk '/^Lock wallpaper state/{l=1} /^[A-Z].*state:/{if($0!~/^Lock/)l=0} l&&/ id=/{match($0,/id=[0-9]+/);print substr($0,RSTART+3,RLENGTH-3);exit}'; }
yazim() { adb logcat -d -s AtaturkKilit | grep -c "yazildi"; }
durum() { yaz "$1 | tarih=$(adb shell date '+%d.%m_%H:%M:%S' | tr -d '\r') kilit_id=$(kimlik) yazim=$(yazim) pid=$(adb shell pidof $P | tr -d '\r')"; }
kapat() { adb shell input keyevent 223; sleep 3; }
ac() { adb shell input keyevent 224; sleep 3; cek "$1"; durum "$1"; }
coz() { adb shell input keyevent 224; adb shell wm dismiss-keyguard; sleep 2; }
saat() { adb shell date "$1" >/dev/null; }   # AAGGssddYYYY.sn

adb root; sleep 4; adb wait-for-device
adb shell settings put global hide_error_dialogs 1; adb shell settings put global anr_show_background 0; adb shell settings put secure immersive_mode_confirmations confirmed
adb shell settings put global auto_time 0; adb shell settings put global auto_time_zone 0; adb shell cmd alarm set-timezone Europe/Istanbul; adb shell settings put system time_12_24 24
adb shell locksettings set-disabled false; adb shell settings put system screen_off_timeout 1800000
adb install -r AtaturkKilit.apk; adb shell pm grant $P android.permission.POST_NOTIFICATIONS
saat 122408312026.00
$A --ez kilitResmi true --ez xiaomiDuzen true --ez saatServisi true --ei sayfa 0 --ei secGorsel 0; sleep 10; $A --ez uygula true; sleep 10

yaz "== 1. Saat ileri alinir (08:31 -> 14:14), ekran acilir"
kapat; ac b01_kilit_0831; kapat; saat 122414142026.00; sleep 2; ac b02_kilit_1414
yaz "== 2. Gece yarisi kendiliginden gecer (23:59:20 -> 25 Aralik)"
kapat; saat 122423592026.20; sleep 60; ac b03_kilit_ertesi_gun
yaz "== 3. Surec kill -9, sonra gun degisir"
kapat; adb shell "kill -9 \$(pidof $P)"; sleep 1; saat 122609402026.00; sleep 12; ac b04_kilit_surec_oldu
yaz "== 4. Servis kapali, surec oldu: yalniz alarm (10:59 -> 11:00)"
coz; $A --ez saatServisi false --ei sayfa 0; sleep 6; adb shell input keyevent 3; kapat; saat 122610592026.20; sleep 3; Y=$(yazim)
adb shell "kill -9 \$(pidof $P)"; sleep 70; yaz "alarm oncesi yazim=$Y sonrasi=$(yazim)"; ac b05_kilit_yalniz_alarm
coz; $A --ez saatServisi true --ei sayfa 0; sleep 6
yaz "== 5. Ana ekrani baska resim aldi: kilit yine bizim, guncel kalmali"
$A --ez statikDuvar true --ei sayfa 0; sleep 14; adb shell input keyevent 3; kapat; saat 122808152026.00; sleep 2; ac b06_kilit_ana_ekran_baskasinin; kapat; saat 122823592026.20; sleep 60; ac b06b_kilit_baskasinin_ertesi_gun
yaz "== 6. Ibreli sahne: 09:10 -> 16:45"
coz; saat 122909002026.00; sleep 4; $A --ei secGorsel 30 --ei sayfa 0; sleep 5; $A --ez uygula true; sleep 9; kapat; saat 122909102026.00; sleep 2; ac b07_sahne_0910; kapat; saat 122909452026.00; sleep 2; ac b08_sahne_0945
yaz "== 7. Canli duvar kagidi + kilit resmi: bosta yeniden yazma dongusu olmamali"
coz; adb shell am start -a android.service.wallpaper.CHANGE_LIVE_WALLPAPER --ecn android.service.wallpaper.extra.LIVE_WALLPAPER_COMPONENT $P/.ParallaxDuvar; sleep 8
adb shell input tap 540 2248; sleep 4; adb shell input tap 540 1353; sleep 8; $A --ei secGorsel 2 --ei sayfa 0; sleep 6; adb shell input keyevent 3; sleep 15
adb shell dumpsys wallpaper | grep -m1 "mWallpaperComponent" | tee -a $R
Y=$(yazim); K=$(kimlik); sleep 45; yaz "bosta 45 sn: yazim $Y -> $(yazim), kilit_id $K -> $(kimlik)"
kapat; saat 123014142026.00; sleep 2; ac b09_kilit_canli_duvar; coz; adb shell input keyevent 3; sleep 4; cek b10_ana_ekran_canli
yaz "== 8. Ekran koruyucu"
adb shell settings put secure screensaver_enabled 1; adb shell settings put secure screensaver_components $P/.SaatDream; adb shell cmd dreams start-dreaming || adb shell am start -n com.android.systemui/.Somnambulator; sleep 9; cek b11_ekran_koruyucu
for gg in 0 6 8 13 24; do adb shell cmd dreams stop-dreaming; sleep 1; coz; $A --ei secGorsel $gg --ei sayfa 0; sleep 4; adb shell cmd dreams start-dreaming; sleep 7; cek b11_ekran_koruyucu_$gg; done
adb shell dumpsys dreams | grep -m2 -iE "SaatDream|mCurrentDream" | tee -a $R; adb shell cmd dreams stop-dreaming; sleep 2; coz
yaz "== 9. Widgetlar baskasinin duvar kagidinda da"
$A --ez widgetTest true; sleep 9; cek b12_widgetlar

yaz "== 10. Sayfalar ve pencereler"
dok() { bash .github/dokun.sh "$1" | head -1 | sed "s/^/  $1: /" | tee -a $R; sleep 3; }
sayfa() { $A --ei sayfa $1; sleep 6; }
bul() { for n in 1 2 3 4 5 6 7; do adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb shell cat /sdcard/u.xml | grep -q "text=\"$1" && return; adb shell input swipe 540 1700 540 900 400; sleep 1; done; }
sayfa 0; cek c01_ana; sleep 62; cek c01b_ana_dakika_sonra; Y=$(yazim); adb shell input tap 794 1461; sleep 5; yaz "Simdi uygula: yazim $Y -> $(yazim)"; cek c02_simdi_uygula
coz; sayfa 2; cek c03_sozler; adb shell input swipe 540 1900 540 700 500; sleep 2; cek c04_sozler_alt
sayfa 2; bul "Değişim sıklığı"; dok "Değişim sıklığı"; cek c05_siklik; dok "Günlük"; sayfa 0; adb shell input swipe 540 1700 540 700 400; sleep 2; cek c06_ana_gunluk
for r in "Sıklık" "Nereye uygulansın" "Saat stili" "Saat/takvim boyutu" "Kilit ekranı durumu" "Telefon saatinin yeri (kilit ekranı)" "Hareket miktarı"; do
  i=$((i+1)); sayfa 3; bul "$r"; q=$(echo "$r" | sed 's/[()]/./g'); dok "$q"; cek c1${i}_pencere; adb shell input keyevent 4; sleep 1; done
sayfa 3; bul "Sıklık"; dok "Sıklık"; dok "Saat başı"
sayfa 3; bul "Kilit ekranına resim bas"; dok "Kilit ekranına resim bas.*"; cek c20_resim_bas
for tm in 0 1 2 3 4; do $A --ei uiTema $tm --ei sayfa 0; sleep 5; cek c3${tm}_tema; done
$A --ei uiTema 0 --ei sayfa 0; sleep 5
bash .github/ekle.sh
yaz "== 11. Rastgele dokunma (3000 olay)"
adb shell monkey -p $P --pct-syskeys 0 --pct-appswitch 5 --throttle 60 -s 7 3000 2>&1 | grep -E "CRASH|NOT RESPONDING|Events injected|aborted|Exception" | tee -a $R
yaz "FATAL sayisi: $(adb logcat -d -b crash | grep -c 'FATAL EXCEPTION')"; adb logcat -d -b crash | tail -60 >> $R
adb logcat -d -s AtaturkKilit > bayat_logcat.txt
true
