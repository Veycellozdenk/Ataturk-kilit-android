# foto-2'nin netleştirilmiş çıktısından üç seçenek üretir: orj (renklendirilmemiş), ms (DDColor modelscope), pp (DDColor paper); doygunluk %80.
import os, glob, subprocess, sys, shutil
import numpy as np, cv2
from PIL import Image
for d in ['out/orj', 'out/ms', 'out/pp', 'out/onizleme', '/tmp/gri', '/tmp/ms', '/tmp/pp']: os.makedirs(d, exist_ok=True)
rapor = {l.split('\t')[0]: l.rstrip('\n').split('\t') for l in open('/tmp/z/ataturk/../rapor.tsv') if not l.startswith('dosya')}
for f in sorted(glob.glob('/tmp/z/ataturk/*.jpg')):
    ad = os.path.basename(f); img = cv2.imread(f)
    gri = cv2.cvtColor(cv2.cvtColor(img, cv2.COLOR_BGR2GRAY), cv2.COLOR_GRAY2BGR)
    orj = img if rapor.get(ad, ['', '', '', '', 'gri'])[4] == 'renkli' else gri  # sepya fotoğraflar sepya kalır
    cv2.imwrite('out/orj/' + ad, orj, [cv2.IMWRITE_JPEG_QUALITY, 90])
    cv2.imwrite('/tmp/gri/' + ad.replace('.jpg', '.png'), gri)
for m, o in [('ddcolor_modelscope', '/tmp/ms'), ('ddcolor_paper', '/tmp/pp')]:
    subprocess.run([sys.executable, 'scripts/infer.py', '--model_name', m, '--input', '/tmp/gri', '--output', o, '--input_size', '512'], cwd='/tmp/DDColor', check=True)
def yumusat(p):
    im = cv2.imread(p); hsv = cv2.cvtColor(im, cv2.COLOR_BGR2HSV).astype(np.float32)
    hsv[:, :, 1] *= 0.8
    return cv2.cvtColor(hsv.clip(0, 255).astype(np.uint8), cv2.COLOR_HSV2BGR)
for f in sorted(glob.glob('/tmp/gri/*.png')):
    ad = os.path.basename(f).replace('.png', '.jpg')
    for k in ['ms', 'pp']: cv2.imwrite('out/%s/%s' % (k, ad), yumusat('/tmp/%s/%s' % (k, os.path.basename(f))), [cv2.IMWRITE_JPEG_QUALITY, 90])
    H = 700; ims = [Image.open('out/%s/%s' % (k, ad)).convert('RGB') for k in ['orj', 'ms', 'pp']]
    ims = [i.resize((round(i.width * H / i.height), H)) for i in ims]
    s = Image.new('RGB', (sum(i.width for i in ims) + 20, H), 'white'); x = 0
    for i in ims: s.paste(i, (x, 0)); x += i.width + 10
    s.save('out/onizleme/' + ad, quality=82)
print('bitti')
