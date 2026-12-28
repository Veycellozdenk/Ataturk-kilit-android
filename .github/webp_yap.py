"""APK'ya girecek hazır JPG görselleri WebP'ye (kalite 80) çevirir; yalnız derleme makinesinde, depodaki özgün JPG'ler değişmez.
Uygulama görseli eski .jpg adıyla ister, varlikAc() aynı addaki .webp dosyasını açar: kayıtlı seçimler ve yerleşimler korunur.
Kullanım: python3 .github/webp_yap.py KLASÖR..."""
import glob, os, sys
from multiprocessing import Pool
from PIL import Image


def cevir(f):
    im = Image.open(f); icc = im.info.get('icc_profile'); hedef = f[:-4] + '.webp'
    im.convert('RGB').save(hedef, 'WEBP', quality=80, method=6, **({'icc_profile': icc} if icc else {}))
    with Image.open(hedef) as y: assert y.format == 'WEBP' and y.size == im.size, hedef
    eski, yeni = os.path.getsize(f), os.path.getsize(hedef); os.remove(f)
    return eski, yeni


if __name__ == '__main__':
    fs = [f for k in sys.argv[1:] for f in sorted(glob.glob(k + '/*.jpg'))]
    assert fs, 'çevrilecek JPG bulunamadı'
    with Pool() as p: r = p.map(cevir, fs, 1)
    print(f'{len(r)} görsel WebP: {sum(x[0] for x in r) / 1e6:.1f} MB -> {sum(x[1] for x in r) / 1e6:.1f} MB')
