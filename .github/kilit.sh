#!/bin/bash
# Hareketli kilit ekranı (KilitParallax) testi. Kullanım: kilit.sh <paket> <apk> [diğer paket] [diğer apk]
P=$1; APK=$2; D=$3; DAPK=$4; S=com.bizozdenkiz.kilit
R=kilit.txt; : > $R; not() { echo "$*" | tee -a $R; }
gor() { adb exec-out screencap -p > $1.png; }
ust() { adb shell dumpsys activity activities | grep -m1 -E "topResumedActivity|ResumedActivity" | tr -d '\r' | sed 's/.* u0 //'; }
kilitli() { adb shell dumpsys window | grep -m1 -oE "(isKeyguardShowing|mDreamingLockscreen|mShowingLockscreen|KeyguardShowing)=[a-z]+" ; adb shell dumpsys trust | grep -m1 -oE "deviceLocked=[0-9]"; }
kapat() { adb shell input keyevent KEYCODE_SLEEP; sleep ${1:-5}; }
ac() { adb shell input keyevent KEYCODE_WAKEUP; sleep ${1:-4}; }
yukari() { adb shell input swipe 540 1900 540 700 250; sleep 3; }
egik() { bash .github/egik.sh $1; }
baslat() { adb shell am force-stop com.google.android.apps.nexuslauncher; sleep 1; adb shell am start -n $1/$S.MainActivity -f 0x10008000 --ez kilitResmi true --ez xiaomiDuzen true --ez ivmeSensoru true --ez saatServisi true "${@:2}" >/dev/null; sleep 12; }
adb root; sleep 4; adb shell settings put global hide_error_dialogs 1; adb shell settings put secure immersive_mode_confirmations confirmed
adb shell cmd alarm set-timezone Europe/Istanbul; adb shell settings put global auto_time 0
adb shell locksettings set-disabled false; adb shell settings put system screen_off_timeout 600000
adb install -r $APK; adb shell pm grant $P android.permission.POST_NOTIFICATIONS
# 1) İzin yokken: kurulum penceresi açılır, kilit normal kalır
baslat $P --ei sayfa ${SAYFA:-0} --ez kilitOrtu true; adb shell input swipe 540 1700 540 1200 300; sleep 2; gor k01_kart
bash .github/dokun.sh "Kilit ekranında parallax"; sleep 3; gor k02_izin_penceresi
kapat; ac; not "izin yok, ekran acildi: $(ust) $(kilitli)"; gor k03_izinsiz_kilit; yukari
# 2) İzin varken kilitte parallax
adb shell appops set $P SYSTEM_ALERT_WINDOW allow
for g in 1 2 3; do baslat $P --ez kilitOrtu true --ei pGuc $g --ei secGorsel 1; kapat 8; ac; not "guc $g: $(ust)"; egik k1${g}_guc; [ $g = 1 ] && gor k10_kilit; yukari; not "  yukari sonrasi: $(ust)"; done
gor k14_acildi
# 2b) Telefon ilk açılışı engellerse: 1 = tam ekran bildirimiyle açılmalı, 2 = kullanıcıya bildirim ve izin penceresi çıkmalı
baslat $P --ez kilitOrtu true --ei kilitEngelTest 1; kapat 8; ac 6; not "engel 1 (yedek yol): $(ust)"; gor k15_yedek_yol; yukari
baslat $P --ez kilitOrtu true --ei kilitEngelTest 2; kapat 8; ac 8; not "engel 2: $(ust) $(kilitli)"; gor k16_engel_kilit; yukari
adb shell cmd statusbar expand-notifications; sleep 3; gor k17_engel_bildirim; adb shell cmd statusbar collapse; sleep 1
adb shell am start -n $P/$S.MainActivity -a android.intent.action.MAIN -f 0x10008000 --ez kilitDurum true >/dev/null; sleep 6; gor k18_durum_penceresi
adb shell appops set $P SYSTEM_ALERT_WINDOW ignore; adb shell am force-stop $P; adb shell am start -n $P/$S.MainActivity -a android.intent.action.MAIN -f 0x10008000 >/dev/null; sleep 6; gor k19_acilista_eksik_izin; adb shell appops set $P SYSTEM_ALERT_WINDOW allow
baslat $P --ez kilitOrtu true --ei kilitEngelTest 0
# 3) Aşağı kaydırınca telefonun kendi kilidi
kapat; ac; adb shell input swipe 540 900 540 1900 250; sleep 3; not "asagi: $(ust) $(kilitli)"; gor k20_telefon_kilidi; yukari; not "  sonra: $(ust)"
# 4) Şifreli telefon
adb shell locksettings set-pin 1234; kapat; ac; not "pin, acildi: $(ust) $(kilitli)"; gor k30_pin_kilit
yukari; not "  yukari: $(kilitli)"; gor k31_pin_ekrani
adb shell input text 1234; adb shell input keyevent 66; sleep 4; not "  pin sonrasi: $(ust) $(kilitli)"; gor k32_pin_acildi
kapat; ac; yukari; adb shell input keyevent 4; sleep 3; not "sifreden vazgecince: $(ust) $(kilitli)"; gor k33_vazgec
yukari; adb shell input text 1234; adb shell input keyevent 66; sleep 4; not "  tekrar acildi: $(ust) $(kilitli)"
# 4b) Şifreli telefonda önce telefonun kendi kilidi (yüz tanıma) görünür, sonra hareketli ekran; hızlı kaydıran şifre ekranını kaybetmemeli
kapat 6; adb shell "input keyevent KEYCODE_WAKEUP; sleep 0.7; screencap -p /sdcard/a.png; dumpsys activity activities | grep -m1 topResumedActivity; sleep 3; screencap -p /sdcard/b.png; dumpsys activity activities | grep -m1 topResumedActivity" | sed 's/^/yuz once 0,7 sn ve 3,7 sn: /' | tee -a $R; adb pull /sdcard/a.png k34_once_telefon.png; adb pull /sdcard/b.png k35_sonra_hareketli.png
kapat 4; adb shell "input keyevent KEYCODE_WAKEUP; sleep 0.4; input swipe 540 1900 540 500 150; sleep 0.5; screencap -p /sdcard/a.png; sleep 3; screencap -p /sdcard/b.png"; adb pull /sdcard/a.png k36_hizli_kaydirma.png; adb pull /sdcard/b.png k37_hizli_sonra.png; adb shell input text 1234; adb shell input keyevent 66; sleep 4; not "hizli kaydirip sifre: $(ust) $(kilitli)"
baslat $P --ez kilitOrtu true --ez kilitYuz false; kapat 6; ac 2; not "yuz once kapali: $(ust)"; gor k38_hemen; yukari; adb shell input text 1234; adb shell input keyevent 66; sleep 4
baslat $P --ez kilitOrtu true --ez kilitYuz true
for g in 7 24 51; do adb shell am start -n $P/$S.MainActivity -f 0x10008000 --ei secGorsel $g >/dev/null; sleep 8; kapat 4; ac 4; adb shell dumpsys gfxinfo $P reset >/dev/null; egik k39_gorsel${g}; not "gorsel $g: $(adb shell dumpsys gfxinfo $P | grep -E 'Total frames|Janky frames:|95th' | tr -d '\r' | tr '\n' ' ')"; yukari; adb shell input text 1234; adb shell input keyevent 66; sleep 4; done
# 5) Art arda 5 kez aç/kapa, ertesi gün tarihi
for i in 1 2 3 4 5; do kapat 2; ac 2; echo "hizli $i: $(ust)" >> $R; done
kapat; T=$(date -d '+2 day 09:07' +%m%d%H%M%Y.00); adb shell date $T; sleep 5; adb shell am broadcast -a android.intent.action.TIME_SET >/dev/null; sleep 5; ac 6; not "ertesi gun: $(adb shell date | tr -d '\r') $(ust)"; gor k40_ertesi_gun
yukari; adb shell input text 1234; adb shell input keyevent 66; sleep 4; adb shell locksettings clear --old 1234
# 6) İki uygulama birlikte: en son açılan kilidi alır
if [ -n "$DAPK" ] && adb install -r $DAPK; then adb shell pm grant $D android.permission.POST_NOTIFICATIONS; adb shell appops set $D SYSTEM_ALERT_WINDOW allow
  baslat $D --ez kilitOrtu true; kapat 8; ac; not "son acilan $D: $(ust)"; gor k50_diger; yukari; not "  yukari: $(ust)"
  baslat $P --ez kilitOrtu true; kapat 8; ac; not "son acilan $P: $(ust)"; gor k51_bizim; yukari; not "  yukari: $(ust)"; fi
# 7) Kapatınca
baslat $P --ez kilitOrtu false; kapat; ac; not "kapali: $(ust) $(kilitli)"; gor k60_kapali; yukari
adb logcat -d > kilit_logcat.txt; grep -E 'kare hazir|cizilemedi' kilit_logcat.txt | sed 's/.*KilitParallax: //' | sort | uniq -c | sort -rn | head -40 >> $R; not "FATAL: $(grep -c 'FATAL EXCEPTION' kilit_logcat.txt)"; grep -A6 "FATAL EXCEPTION" kilit_logcat.txt | grep -E "Process:" | sort | uniq -c | tee -a $R
grep -E "ANR in (com.bizozdenkiz)" kilit_logcat.txt | tee -a $R; true
