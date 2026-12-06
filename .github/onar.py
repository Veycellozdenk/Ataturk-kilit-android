# Onarılmış (Bringing-Old-Photos-Back-to-Life: çizik/katlanma/leke/gren) fotoğrafları 2880 px'e netleştirir ve seçime göre renklendirir.
import os, glob, subprocess, sys, shutil
import numpy as np, cv2
from PIL import Image
HEDEF = 2880
secim = dict(l.split() for l in open('.github/foto_secim.tsv') if l.strip())
for d in ['out/ataturk', 'out/onizleme', '/tmp/net', '/tmp/ms_g', '/tmp/pp_g', '/tmp/ms_o', '/tmp/pp_o']: os.makedirs(d, exist_ok=True)
from basicsr.archs.rrdbnet_arch import RRDBNet
from realesrgan import RealESRGANer
m2 = RealESRGANer(scale=2, model_path='/tmp/w/RealESRGAN_x2plus.pth', model=RRDBNet(num_in_ch=3, num_out_ch=3, num_feat=64, num_block=23, num_grow_ch=32, scale=2), tile=320, tile_pad=10, half=False)
onarim = '/tmp/onarim/final_output'
for f in sorted(glob.glob('/tmp/orj/*.jpg')):
    ad = os.path.basename(f); kok = os.path.splitext(ad)[0]
    adaylar = glob.glob(onarim + '/' + kok + '.*')
    img = cv2.imread(adaylar[0]) if adaylar else cv2.imread(f)
    img = cv2.cvtColor(cv2.cvtColor(img, cv2.COLOR_BGR2GRAY), cv2.COLOR_GRAY2BGR)
    h, w = img.shape[:2]; k = (HEDEF / 2) / max(h, w)
    giris = cv2.resize(img, (round(w * k), round(h * k)), interpolation=cv2.INTER_AREA if k < 1 else cv2.INTER_CUBIC)
    net, _ = m2.enhance(giris, outscale=2)
    cv2.imwrite('/tmp/net/' + kok + '.png', net)
    s = secim.get(ad, 'orj')
    if s in ('ms', 'pp'): shutil.copy('/tmp/net/' + kok + '.png', '/tmp/%s_g/%s.png' % (s, kok))
    print('net', ad, 'onarildi' if adaylar else 'ONARILMADI', s, flush=True)
for s, m in [('ms', 'ddcolor_modelscope'), ('pp', 'ddcolor_paper')]:
    if os.listdir('/tmp/%s_g' % s):
        subprocess.run([sys.executable, 'scripts/infer.py', '--model_name', m, '--input', '/tmp/%s_g' % s, '--output', '/tmp/%s_o' % s, '--input_size', '512'], cwd='/tmp/DDColor', check=True)
for f in sorted(glob.glob('/tmp/orj/*.jpg')):
    ad = os.path.basename(f); kok = os.path.splitext(ad)[0]; s = secim.get(ad, 'orj')
    p = '/tmp/%s_o/%s.png' % (s, kok) if s in ('ms', 'pp') else '/tmp/net/%s.png' % kok
    im = cv2.imread(p)
    if s in ('ms', 'pp'):
        hsv = cv2.cvtColor(im, cv2.COLOR_BGR2HSV).astype(np.float32); hsv[:, :, 1] *= 0.8
        im = cv2.cvtColor(hsv.clip(0, 255).astype(np.uint8), cv2.COLOR_HSV2BGR)
    cv2.imwrite('out/ataturk/' + ad, im, [cv2.IMWRITE_JPEG_QUALITY, 90])
    H = 900; a = Image.open(f).convert('RGB'); b = Image.open('out/ataturk/' + ad).convert('RGB')
    a = a.resize((round(a.width * H / a.height), H)); b = b.resize((round(b.width * H / b.height), H))
    o = Image.new('RGB', (a.width + b.width + 10, H), 'white'); o.paste(a, (0, 0)); o.paste(b, (a.width + 10, 0)); o.save('out/onizleme/' + ad, quality=85)
print('bitti')
