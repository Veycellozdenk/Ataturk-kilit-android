#!/bin/bash
# Emülatör testi: galeriden görsel ekleme (tek, çoklu, EXIF yönlü, saydam PNG, bozuk dosya, kaynağı silinmiş) ve yeni söz yazma.
P=com.bizozdenkiz.kilit; A="adb shell am start -n $P/.MainActivity -f 0x10008000"; R=bayat.txt
yaz() { echo "$*" | tee -a $R; }
cek() { adb exec-out screencap -p > "$1.png"; }
dok() { bash .github/dokun.sh "$1" | head -1 | sed "s/^/  $1: /" | tee -a $R; sleep ${2:-3}; }
uzun() { adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; b=$(adb shell cat /sdcard/u.xml | tr '>' '\n' | grep -E "text=\"$1" | head -1 | sed -E 's/.*bounds="\[([0-9]+),([0-9]+)\]\[([0-9]+),([0-9]+)\]".*/\1 \2 \3 \4/')
  [ -z "$b" ] && { yaz "  uzun bas bulunamadi: $1"; return; }; set -- $b; x=$((($1+$3)/2)); y=$((($2+$4)/2)); adb shell input swipe $x $y $x $y 1200; sleep 2; }
sayi() { adb shell "run-as $P cat shared_prefs/kilit.xml" | tr -d '\r' | grep -o "&quot;id&quot;:&quot;u[0-9]*" | wc -l; }
sayfa() { $A --ei sayfa $1; sleep 6; }
kilit() { adb shell input keyevent 223; sleep 3; adb shell input keyevent 224; sleep 4; cek $1; adb shell wm dismiss-keyguard; sleep 2; }

pip install --quiet --break-system-packages pillow 2>/dev/null || pip install --quiet pillow
python3 - <<'PY'
from PIL import Image, ImageDraw, ImageFont
def yap(w, h, zemin, ad):
    im = Image.new('RGB', (w, h), zemin); d = ImageDraw.Draw(im); f = ImageFont.load_default(size=min(w, h) // 6)
    d.rectangle([0, 0, w, h // 8], fill=(200, 30, 30)); d.rectangle([0, h - h // 8, w, h], fill=(30, 60, 200))
    d.text((w / 2, h * .3), 'UST', font=f, fill='white', anchor='mm'); d.text((w / 2, h * .5), ad, font=f, fill='white', anchor='mm'); d.text((w / 2, h * .7), 'ALT', font=f, fill='white', anchor='mm')
    return im
e = Image.Exif(); e[0x0112] = 6
yap(3000, 4000, (40, 110, 60), 'KAMERA').rotate(90, expand=True).save('kamera_yonlu.jpg', quality=90, exif=e)
yap(4000, 2250, (120, 80, 30), 'YATAY').save('yatay_foto.jpg', quality=90)
p = yap(1080, 2400, (90, 40, 110), 'PNG').convert('RGBA'); p.putalpha(200); p.save('saydam_resim.png')
b = open('yatay_foto.jpg', 'rb').read(); open('bozuk_foto.jpg', 'wb').write(b[:len(b) // 3])
PY
adb shell mkdir -p /sdcard/Pictures; for f in kamera_yonlu.jpg yatay_foto.jpg saydam_resim.png bozuk_foto.jpg; do adb push $f /sdcard/Pictures/ >/dev/null; sleep 1; rm $f; done
adb shell content call --uri content://media --method scan_volume --arg external_primary >/dev/null; sleep 4

yaz "== E1. Tek gorsel ekleme (kamera yonlu JPEG)"
Y=$(sayi); $A --ez kilitResmi true --ez xiaomiDuzen true --ei sayfa 1; sleep 6; dok "[+] Görsel ekle" 5; cek e01_secici; adb shell input tap 864 699; sleep 2; cek e02_eklendi; sleep 5; yaz "  benim kayit: $Y -> $(sayi)"
sayfa 0; cek e03_ana_kamera; adb shell input tap 794 1461; sleep 6; kilit e04_kilit_kamera
yaz "== E2. Coklu ekleme (yatay + saydam PNG)"
Y=$(sayi); sayfa 1; dok "[+] Görsel ekle" 5; adb shell input swipe 213 1023 213 1023 1200; sleep 2; adb shell input tap 213 640; sleep 2; cek e05_coklu_secici; dok "(Select|Open|Seç|Aç)" 2; cek e06_coklu_eklendi; sleep 5; yaz "  benim kayit: $Y -> $(sayi)"
sayfa 0; cek e07_ana_son_eklenen
yaz "== E3. Bozuk (yarim) dosya"
sayfa 1; dok "[+] Görsel ekle" 5; adb shell input tap 540 699; sleep 2; cek e08_bozuk; sleep 4; sayfa 0; cek e09_ana_bozuk
yaz "== E4. Kaynak dosyalar silinip uygulama kapatilinca eklenenler kalmali"
adb shell "rm /sdcard/Pictures/*"; adb shell am force-stop $P; sayfa 1; for n in 1 2 3 4 5 6 7 8 9 10 11 12 13 14; do adb shell input swipe 540 1900 540 300 250; done; sleep 3; cek e10_liste_sonu
yaz "== S1. Soz ekleme: Ataturk sozu, Ataturk fotografinda"
$A --ei secGorsel 0 --ei sayfa 2; sleep 6; Y=$(sayi); dok "[+] Söz ekle" 2; cek s01_bos_pencere; dok "Söz metni" 1; adb shell input text "Deneme%ssozu%sbir"; dok "Kimin sözü" 1; adb shell input text "mustafa%skemal"; dok "Kaynak ve yıl.*" 1; adb shell input text "Test%s2026"; sleep 1; cek s02_dolu_pencere; dok "Ekle" 1; cek s03_eklendi; yaz "  benim kayit: $Y -> $(sayi)"
sayfa 0; cek s04_ana; adb shell input tap 794 1461; sleep 6; kilit s05_kilit
yaz "== S2. Baskasinin sozu ve bos soz"
sayfa 2; dok "[+] Söz ekle" 2; dok "Söz metni" 1; adb shell input text "Deneme%ssozu%siki"; dok "Kimin sözü" 1; adb shell input text "Yunus"; dok "Ekle" 1; cek s06_baskasi
Y=$(sayi); sayfa 2; dok "[+] Söz ekle" 2; dok "Ekle" 1; cek s07_bos; yaz "  bos soz, benim kayit: $Y -> $(sayi)"
yaz "== S3. Eklenen sozu silme"
sayfa 2; adb shell input swipe 540 1700 540 900 500; sleep 2; uzun ".Deneme sozu iki"; cek s08_uzun_bas; dok "Sil" 3; cek s09_silme; dok "Sil" 2; cek s10_silindi; yaz "  benim kayit: $(sayi)"
