# Atatürk fotoğraflarını yapay zekâ ile netleştirir (Real-ESRGAN) ve siyah-beyaz olanları renklendirir (DDColor).
# Çıktı: out/ataturk/*.jpg (uzun kenar 2880 px), out/onizleme/*.jpg (önce/sonra), out/rapor.tsv
import os, glob, subprocess, shutil, sys
import numpy as np, cv2
from PIL import Image

KAYNAK = 'app/src/main/assets/ataturk'
HEDEF = 2880
os.makedirs('out/ataturk', exist_ok=True); os.makedirs('out/onizleme', exist_ok=True)
os.makedirs('/tmp/net', exist_ok=True); os.makedirs('/tmp/gri', exist_ok=True); os.makedirs('/tmp/renk', exist_ok=True)

from basicsr.archs.rrdbnet_arch import RRDBNet
from realesrgan import RealESRGANer
m4 = RealESRGANer(scale=4, model_path='/tmp/w/RealESRGAN_x4plus.pth', model=RRDBNet(num_in_ch=3, num_out_ch=3, num_feat=64, num_block=23, num_grow_ch=32, scale=4), tile=320, tile_pad=10, half=False)
m2 = RealESRGANer(scale=2, model_path='/tmp/w/RealESRGAN_x2plus.pth', model=RRDBNet(num_in_ch=3, num_out_ch=3, num_feat=64, num_block=23, num_grow_ch=32, scale=2), tile=320, tile_pad=10, half=False)

rapor = []
dosyalar = sorted(f for f in glob.glob(KAYNAK + '/*') if f.lower().endswith(('.jpg', '.jpeg', '.png')))
for i, f in enumerate(dosyalar):
    ad = os.path.splitext(os.path.basename(f))[0] + '.jpg'
    img = cv2.imread(f, cv2.IMREAD_COLOR)
    h, w = img.shape[:2]; uzun = max(h, w)
    hsv = cv2.cvtColor(img, cv2.COLOR_BGR2HSV)
    doy = float(np.mean(hsv[:, :, 1])) / 255.0
    gri = doy < 0.12
    if uzun >= HEDEF:
        k = HEDEF / uzun; net = cv2.resize(img, (round(w * k), round(h * k)), interpolation=cv2.INTER_AREA); yol = 'kucult'
    else:
        if uzun * 2 >= HEDEF:
            k = (HEDEF / 2) / uzun; giris = cv2.resize(img, (round(w * k), round(h * k)), interpolation=cv2.INTER_AREA if k < 1 else cv2.INTER_CUBIC)
            net, _ = m2.enhance(giris, outscale=2); yol = 'esrgan-x2'
        else:
            giris = img
            if uzun * 4 > HEDEF * 1.0:
                k = (HEDEF / 4) / uzun; giris = cv2.resize(img, (round(w * k), round(h * k)), interpolation=cv2.INTER_AREA)
            net, _ = m4.enhance(giris, outscale=4); yol = 'esrgan-x4'
        nh, nw = net.shape[:2]; k = HEDEF / max(nh, nw)
        if abs(k - 1) > 0.01: net = cv2.resize(net, (round(nw * k), round(nh * k)), interpolation=cv2.INTER_AREA if k < 1 else cv2.INTER_CUBIC)
    cv2.imwrite(('/tmp/gri/' if gri else '/tmp/net/') + ad.replace('.jpg', '.png'), net)
    rapor.append((ad, w, h, round(doy, 3), 'gri' if gri else 'renkli', yol))
    print(i + 1, len(dosyalar), ad, w, h, yol, 'gri' if gri else 'renkli', flush=True)

if os.listdir('/tmp/gri'):
    subprocess.run([sys.executable, 'scripts/infer.py', '--model_name', 'ddcolor_modelscope', '--input', '/tmp/gri', '--output', '/tmp/renk', '--input_size', '512'], cwd='/tmp/DDColor', check=True)
    for f in glob.glob('/tmp/renk/*'): shutil.move(f, '/tmp/net/' + os.path.basename(f))

for ad, w, h, doy, tur, yol in rapor:
    p = '/tmp/net/' + ad.replace('.jpg', '.png')
    son = Image.open(p).convert('RGB'); son.save('out/ataturk/' + ad, quality=90, optimize=True, progressive=True)
    once = Image.open([f for f in dosyalar if os.path.splitext(os.path.basename(f))[0] + '.jpg' == ad][0]).convert('RGB')
    H = 900; a = once.resize((round(once.width * H / once.height), H)); b = son.resize((round(son.width * H / son.height), H))
    s = Image.new('RGB', (a.width + b.width + 10, H), 'white'); s.paste(a, (0, 0)); s.paste(b, (a.width + 10, 0)); s.save('out/onizleme/' + ad, quality=85)
with open('out/rapor.tsv', 'w') as r:
    r.write('dosya\tgenislik\tyukseklik\tdoygunluk\ttur\tyontem\n')
    for x in rapor: r.write('\t'.join(map(str, x)) + '\n')
print('bitti', len(rapor))
