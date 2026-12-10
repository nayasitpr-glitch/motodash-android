# SPDX-License-Identifier: AGPL-3.0-or-later
# MotoDash: builds the in-app catalogue of ready-made dash designs (app/src/main/assets/dashpacks/).
#
#   python scripts/dashpack_catalog.py <commit>
#
# <commit> is a commit of nayasitpr-glitch/motodash-android that is already on GitHub and holds the
# site/dashpacks/*.rsdash files: the app downloads each design from raw.githubusercontent.com at that
# commit (immutable, so the SHA-256 below always matches). Previews are small copies of the upstream
# night previews, bundled so the list works offline. Needs Pillow.
#
# Left out on purpose: escuela-magia and mundo-bloques (they look like well-known games/films),
# original (made by a third party, Pablo, and copies a bike's stock dash), and the four designs built
# around a map window (costa-sunset-mapa, cabina, carbono-gt, cronografo): My dashboard draws no map.
import hashlib
import json
import os
import re
import sys
import zipfile

from PIL import Image

KEEP = {  # id → Thai name
    'corona': 'พวงหรีดคริสต์มาส',
    'vice-neon': 'นีออนยุค 80',
    'costa-sunset': 'ชายหาดยามเย็น',
    'casita-gatuna': 'บ้านน้องแมว',
    'cartel': 'โปสเตอร์',
    'ciudad': 'เมืองยามค่ำ',
    'comic': 'การ์ตูน',
    'orbita': 'วงโคจร',
    'pulso': 'ชีพจร',
    'rally-raid': 'แรลลี่ทะเลทราย',
    'salidas': 'ป้ายเที่ยวบิน',
    'tinta': 'ภาพหมึก',
    'vatios': 'เครื่องเสียงวินเทจ',
    'vitral': 'กระจกสี',
}
REPO = 'nayasitpr-glitch/motodash-android'
PREVIEW_W = 560

root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
src = os.path.join(root, 'site', 'dashpacks')
out = os.path.join(root, 'app', 'src', 'main', 'assets', 'dashpacks')


def main():
    if len(sys.argv) != 2 or not re.fullmatch(r'[0-9a-f]{40}', sys.argv[1]):
        sys.exit('usage: dashpack_catalog.py <40-hex commit on GitHub>')
    commit = sys.argv[1]
    index = json.load(open(os.path.join(src, 'index.json'), encoding='utf-8'))['packs']
    by_id = {p['id']: p for p in index}
    os.makedirs(out, exist_ok=True)
    packs = []
    for pid, th in KEEP.items():
        p = by_id[pid]
        path = os.path.join(src, p['file'])
        data = open(path, 'rb').read()
        if len(data) != p['size'] or hashlib.sha256(data).hexdigest() != p['sha256']:
            sys.exit(f'{pid}: file does not match index.json')
        manifest = json.loads(zipfile.ZipFile(path).read('dash.json').decode('utf-8'))
        names = dict(manifest.get('names') or {})
        names.setdefault('es', manifest.get('name', pid))
        names['th'] = th
        names.setdefault('en', names['es'])
        entry = {
            'id': pid, 'file': p['file'], 'size': p['size'], 'sha256': p['sha256'],
            'version': manifest.get('version', 1),
            'names': {k: names[k] for k in ('th', 'en', 'es')},
            'preview': f'dashpacks/{pid}.jpg',
        }
        avail = manifest.get('available')
        if avail:
            entry['from'], entry['until'] = avail['from'], avail['until']
        packs.append(entry)
        im = Image.open(os.path.join(src, p['preview'])).convert('RGB')
        im = im.resize((PREVIEW_W, round(im.height * PREVIEW_W / im.width)), Image.LANCZOS)
        im.save(os.path.join(out, f'{pid}.jpg'), quality=82, optimize=True, progressive=False)
    catalog = {
        'base': f'https://raw.githubusercontent.com/{REPO}/{commit}/site/dashpacks/',
        'credit': 'RideScreen AA (mgb1982), site/dashpacks, AGPL-3.0-or-later',
        'packs': packs,
    }
    with open(os.path.join(out, 'catalog.json'), 'w', encoding='utf-8', newline='\n') as f:
        json.dump(catalog, f, ensure_ascii=False, indent=1)
        f.write('\n')
    print(f'{len(packs)} designs, {sum(p["size"] for p in packs) / 1e6:.0f} MB to download in all')


if __name__ == '__main__':
    main()
