# ChatGPT ile renklendirilip modernleştirilen Atatürk görsellerini (1024x1536) Real-ESRGAN ile 4K genişliğe (2160x3240) büyütür,
# APK'ya koyar; eski (eskitme görünümlü) fotoğrafları ve hareketsiz saat/takvim sahnelerini kaldırır. Girdi: .github/renkli_giris/
import os, glob, csv, shutil
import cv2
from basicsr.archs.rrdbnet_arch import RRDBNet
from realesrgan import RealESRGANer

GIRIS = '.github/renkli_giris'; HEDEF = 'app/src/main/assets/ataturk'; GEN = 2160
m2 = RealESRGANer(scale=2, model_path='/tmp/w/RealESRGAN_x2plus.pth', model=RRDBNet(num_in_ch=3, num_out_ch=3, num_feat=64, num_block=23, num_grow_ch=32, scale=2), tile=384, tile_pad=12, half=False)

eski = {}
for r in csv.reader(open(HEDEF + '/kaynaklar.tsv', encoding='utf-8'), delimiter='\t'):
    if r and not r[0].startswith('#') and len(r) >= 5: eski[r[0]] = r
liste = [l.rstrip('\n').split('\t') for l in open(GIRIS + '/liste.tsv', encoding='utf-8') if l.strip() and not l.startswith('#')]

os.makedirs('/tmp/yeni', exist_ok=True)
satirlar = ['# dosya\tbaslik\tyil\tlisans\tkaynak']
for yeni, kaynak in liste:
    img = cv2.imread(os.path.join(GIRIS, yeni.replace('.jpg', '.png')), cv2.IMREAD_COLOR)
    if img is None: print('yok', yeni); continue
    net, _ = m2.enhance(img, outscale=2)
    h, w = net.shape[:2]; k = GEN / w
    net = cv2.resize(net, (GEN, round(h * k)), interpolation=cv2.INTER_CUBIC if k > 1 else cv2.INTER_AREA)
    cv2.imwrite('/tmp/yeni/' + yeni, net, [cv2.IMWRITE_JPEG_QUALITY, 90, cv2.IMWRITE_JPEG_OPTIMIZE, 1])
    e = eski.get(kaynak, [kaynak, 'Atatürk', '', '', ''])
    satirlar.append('\t'.join([yeni, e[1] + ' (YZ ile renklendirildi)', e[2], 'Kamu malı fotoğraf; renk ve netlik YZ (ChatGPT, Real-ESRGAN)', e[4]]))
    print(yeni, kaynak, net.shape, os.path.getsize('/tmp/yeni/' + yeni) // 1024, 'KB', flush=True)

# Eski fotoğraflar ve saatli sahneler kaldırılır
for f in glob.glob(HEDEF + '/*.jpg'): os.remove(f)
shutil.rmtree('app/src/main/assets/sahneler', ignore_errors=True)
for f in glob.glob('/tmp/yeni/*.jpg'): shutil.copy(f, HEDEF)
open(HEDEF + '/kaynaklar.tsv', 'w', encoding='utf-8').write('\n'.join(satirlar) + '\n')
# Önizleme kolajı (denetim için)
import numpy as np
fs = sorted(glob.glob(HEDEF + '/*.jpg')); W, H = 216, 324; cols = 8; rows = (len(fs) + cols - 1) // cols
m = np.full((H * rows, W * cols, 3), 255, np.uint8)
for i, f in enumerate(fs):
    im = cv2.resize(cv2.imread(f), (W, H), interpolation=cv2.INTER_AREA); m[(i // cols) * H:(i // cols + 1) * H, (i % cols) * W:(i % cols + 1) * W] = im
os.makedirs('out', exist_ok=True); cv2.imwrite('out/renkli_kolaj.jpg', m, [cv2.IMWRITE_JPEG_QUALITY, 85])
