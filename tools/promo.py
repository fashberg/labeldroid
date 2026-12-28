"""Icon (512×512) und Feature-Grafiken (1024×500) für Google Play. Die Etiketten stammen aus den Screenshots 1 bis 3 der jeweiligen Sprache.
Aufruf im Projektordner: python tools/promo.py [en-US de-DE …]   (braucht Pillow und Chrome, Pfad notfalls in CHROME)"""
import base64, html, io, os, pathlib, subprocess, sys, tempfile
from PIL import Image

CHROME = os.environ.get('CHROME', r'C:\Program Files\Google\Chrome\Application\chrome.exe')
L = pathlib.Path('app/src/main/play/listings')
TEXT = {
    'en-US': ('Labels that look good', 'For Phomemo D30 and NIIMBOT D110', 'Unofficial open-source app · no ads'),
    'de-DE': ('Etiketten, die gut aussehen', 'Für Phomemo D30 und NIIMBOT D110', 'Inoffizielle Open-Source-App · ohne Werbung'),
    'bg': ('Етикети, които изглеждат добре', 'За Phomemo D30 и NIIMBOT D110', 'Неофициално, с отворен код · без реклами'),
    'es-ES': ('Etiquetas con buen aspecto', 'Para Phomemo D30 y NIIMBOT D110', 'App no oficial de código abierto · sin anuncios'),
    'fi-FI': ('Tyylikkäitä tarroja', 'Phomemo D30 ja NIIMBOT D110 -tulostimille', 'Epävirallinen, avoin lähdekoodi · ei mainoksia'),
    'fr-FR': ('De belles étiquettes', 'Pour Phomemo D30 et NIIMBOT D110', 'Appli open source non officielle · sans pub'),
    'hr': ('Naljepnice koje dobro izgledaju', 'Za Phomemo D30 i NIIMBOT D110', 'Neslužbena, otvorenog koda · bez oglasa'),
    'hu-HU': ('Címkék, amelyek jól mutatnak', 'Phomemo D30 és NIIMBOT D110 nyomtatóhoz', 'Nem hivatalos, nyílt forráskódú · reklám nélkül'),
    'it-IT': ('Etichette belle da vedere', 'Per Phomemo D30 e NIIMBOT D110', 'App open source non ufficiale · senza pubblicità'),
    'no-NO': ('Etiketter som ser bra ut', 'For Phomemo D30 og NIIMBOT D110', 'Uoffisiell, åpen kildekode · ingen reklame'),
    'pl-PL': ('Etykiety, które dobrze wyglądają', 'Do Phomemo D30 i NIIMBOT D110', 'Nieoficjalna aplikacja open source · bez reklam'),
    'sv-SE': ('Etiketter som ser bra ut', 'För Phomemo D30 och NIIMBOT D110', 'Inofficiell, öppen källkod · ingen reklam'),
}
ICON = ('<path fill="#fff" fill-rule="evenodd" d="M28,42h52a4,4 0 0 1 4,4v16a4,4 0 0 1 -4,4h-52a4,4 0 0 1 -4,-4v-16a4,4 0 0 1 4,-4z '
        'M31,48v12h12v-12z M48,49v3h28v-3z M48,56v3h18v-3z"/>')


def render(body, w, h, out):
    with tempfile.TemporaryDirectory(ignore_cleanup_errors=True) as t:
        page, png = pathlib.Path(t, 'p.html'), pathlib.Path(t, 'p.png')
        page.write_text('<!doctype html><meta charset="utf-8"><style>body{margin:0;overflow:hidden}</style>' + body, encoding='utf-8')
        subprocess.run([CHROME, '--headless=new', '--disable-gpu', '--hide-scrollbars', f'--user-data-dir={t}/c', f'--window-size={w},{h + 200}',
                        f'--screenshot={png}', page.as_uri()], check=True, capture_output=True, timeout=60)
        out.parent.mkdir(parents=True, exist_ok=True)
        Image.open(png).convert('RGB').crop((0, 0, w, h)).save(out, optimize=True)


def labels(loc):
    """Die ersten Etiketten der Vorlagenliste (Bild 2): weiße Flächen auf grauem Grund."""
    im = Image.open(L / loc / 'graphics/phone-screenshots/2.png').convert('RGB')
    out = []
    for x0, x1 in ((30, 530), (550, 1050)):
        rows = [y for y in range(600, 1900) if sum(min(im.getpixel((x, y))) > 200 for x in range(x0, x1, 4)) > 40]
        start = prev = None
        for y in rows + [9999]:
            if prev is None or y > prev + 25:
                if start is not None and prev - start > 90:
                    xs = [x for x in range(x0, x1) if min(im.getpixel((x, (start + prev) // 2))) > 200]
                    out.append((start, im.crop((xs[0], start, xs[-1] + 1, prev + 1))))
                start = y
            prev = y
    return [i for _, i in sorted(out, key=lambda e: e[0])]


def uri(im):
    b = io.BytesIO(); im.save(b, 'PNG')
    return 'data:image/png;base64,' + base64.b64encode(b.getvalue()).decode()


def feature(loc):
    """Play beschneidet die Grafik in manchen Ansichten auf 16:9: Je 68 Pixel links und rechts müssen entbehrlich sein."""
    claim, printers, tag = map(html.escape, TEXT[loc])
    pics = labels(loc)[:4]
    assert len(pics) == 4, (loc, len(pics))
    stack = ''.join(f'<img src="{uri(p)}" style="top:{78 + i * 101}px;right:{(92, 128)[i % 2]}px">' for i, p in enumerate(pics))
    render(f'''<style>body{{width:1024px;height:500px;position:relative;color:#fff;font-family:"Segoe UI",Roboto,sans-serif;
      background:radial-gradient(circle at 78% 45%,#0a8a8f 0,#00696d 42%,#00393b 100%)}}
      .l{{position:absolute;inset:0;transform:rotate(-5deg)}} .l img{{position:absolute;width:290px;border-radius:12px;box-shadow:0 10px 22px rgba(0,0,0,.4)}}
      .t{{position:absolute;left:96px;top:0;bottom:0;width:500px;display:flex;flex-direction:column;justify-content:center}}
      h1{{margin:0;font-size:76px;font-weight:800;letter-spacing:-2px;line-height:1}} p{{margin:0}}
      .c{{font-size:30px;font-weight:600;margin-top:22px;line-height:1.2}} .p{{font-size:21px;margin-top:20px;color:#cce8e9}} .g{{font-size:21px;margin-top:6px;color:#ffd97a;font-weight:600}}</style>
      <div class="l">{stack}</div><div class="t"><h1>LabelDroid</h1><p class="c">{claim}</p><p class="p">{printers}</p><p class="g">{tag}</p></div>''',
           1024, 500, L / loc / 'graphics/feature-graphic/feature.png')


render(f'<svg width="512" height="512" viewBox="18 18 72 72" style="display:block;background:#00696D">{ICON}</svg>', 512, 512, L / 'en-US/graphics/icon/icon.png')
for loc in sys.argv[1:] or TEXT:
    feature(loc)
    print(loc)
