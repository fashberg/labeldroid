"""Icon (512×512) und Feature-Grafiken (1024×500) für Google Play, dazu das Logo der README. Die Etiketten der jeweiligen Sprache legt tools/screenshots.sh in build/promo ab.
Aufruf im Projektordner: python tools/promo.py [en-US de-DE …]   (braucht Pillow und Chrome, Pfad notfalls in CHROME)"""
import base64, html, io, os, pathlib, re, subprocess, sys, tempfile
from PIL import Image

CHROME = os.environ.get('CHROME', r'C:\Program Files\Google\Chrome\Application\chrome.exe')
L = pathlib.Path('app/src/main/play/listings')
# Aussage, vier Stichworte, Zusatz
TEXT = {
    'en-US': ('From cable tag to shipping label', 'Free|Offline|No ads|Private', 'Unofficial open-source app for Phomemo, NIIMBOT and Nelko'),
    'de-DE': ('Vom Kabelschild bis zum Versandlabel', 'Kostenlos|Offline|Werbefrei|Privat', 'Inoffizielle Open-Source-App für Phomemo, NIIMBOT und Nelko'),
    'bg': ('От етикет за кабел до етикет за пратка', 'Безплатно|Офлайн|Без реклами|Поверително', 'Неофициално приложение с отворен код за Phomemo, NIIMBOT и Nelko'),
    'es-ES': ('De la etiqueta de cable a la de envío', 'Gratis|Sin conexión|Sin anuncios|Privada', 'App no oficial de código abierto para Phomemo, NIIMBOT y Nelko'),
    'fi-FI': ('Kaapelimerkistä lähetystarraan', 'Ilmainen|Offline|Ei mainoksia|Yksityinen', 'Epävirallinen avoimen lähdekoodin sovellus: Phomemo, NIIMBOT ja Nelko'),
    'fr-FR': ('De l’étiquette de câble à l’étiquette d’expédition', 'Gratuit|Hors ligne|Sans pub|Privé', 'Appli open source non officielle pour Phomemo, NIIMBOT et Nelko'),
    'hr': ('Od oznake kabela do naljepnice za dostavu', 'Besplatno|Offline|Bez oglasa|Privatno', 'Neslužbena aplikacija otvorenog koda za Phomemo, NIIMBOT i Nelko'),
    'hu-HU': ('A kábeljelölőtől a szállítási címkéig', 'Ingyenes|Offline|Reklámmentes|Privát', 'Nem hivatalos, nyílt forráskódú app: Phomemo, NIIMBOT és Nelko'),
    'it-IT': ('Dall’etichetta per cavi a quella di spedizione', 'Gratis|Offline|Senza pubblicità|Privata', 'App open source non ufficiale per Phomemo, NIIMBOT e Nelko'),
    'no-NO': ('Fra kabelmerke til fraktetikett', 'Gratis|Offline|Reklamefri|Privat', 'Uoffisiell app med åpen kildekode for Phomemo, NIIMBOT og Nelko'),
    'pl-PL': ('Od oznaczenia kabla po etykietę wysyłkową', 'Za darmo|Offline|Bez reklam|Prywatnie', 'Nieoficjalna aplikacja open source do Phomemo, NIIMBOT i Nelko'),
    'sv-SE': ('Från kabelmärkning till fraktsedel', 'Gratis|Offline|Reklamfri|Privat', 'Inofficiell app med öppen källkod för Phomemo, NIIMBOT och Nelko'),
}
# Name, Größe als Text, links, oben, Breite, Drehung
LABELS = (('ship', '100 × 150 mm', 528, 30, 200, -4), ('cable', '40 × 12 mm', 516, 388, 226, 3), ('round', 'Ø 50 mm', 768, 46, 168, 5), ('jar', '80 × 50 mm', 758, 276, 196, -3))
# Das Icon der App: dieselben Pfade wie in ic_fg.xml, das nur Farbe und Pfad je Fläche und eine Skalierung um die Mitte nutzt.
FG = pathlib.Path('app/src/main/res/drawable/ic_fg.xml').read_text(encoding='utf-8')
SCALE = re.search(r'scaleX="([\d.]+)"', FG)[1]
ICON = f'<g transform="translate(54 54) scale({SCALE}) translate(-54 -54)">' + ''.join(
    f'<path fill="{c}" d="{d}"/>' for c, d in re.findall(r'fillColor="(#\w+)" android:pathData="([^"]+)"', FG)) + '</g>'


def render(body, w, h, out):
    with tempfile.TemporaryDirectory(ignore_cleanup_errors=True) as t:
        page, png = pathlib.Path(t, 'p.html'), pathlib.Path(t, 'p.png')
        page.write_text('<!doctype html><meta charset="utf-8"><style>body{margin:0;overflow:hidden}</style>' + body, encoding='utf-8')
        subprocess.run([CHROME, '--headless=new', '--disable-gpu', '--hide-scrollbars', f'--user-data-dir={t}/c', f'--window-size={w},{h + 200}',
                        f'--screenshot={png}', page.as_uri()], check=True, capture_output=True, timeout=60)
        out.parent.mkdir(parents=True, exist_ok=True)
        Image.open(png).convert('RGB').crop((0, 0, w, h)).save(out, optimize=True)


def uri(im):
    b = io.BytesIO(); im.save(b, 'PNG')
    return 'data:image/png;base64,' + base64.b64encode(b.getvalue()).decode()


def feature(loc):
    """Play beschneidet die Grafik in manchen Ansichten auf 16:9: Je 68 Pixel links und rechts müssen entbehrlich sein."""
    claim, words, tag = TEXT[loc]
    pics = ''
    for name, size, x, y, w, deg in LABELS:
        im = Image.open(pathlib.Path('build/promo', loc, name + '.png')).convert('RGB')
        pics += (f'<div class="e" style="left:{x}px;top:{y}px;width:{w}px;transform:rotate({deg}deg)">'
                 f'<img src="{uri(im)}" style="border-radius:{"50%" if name == "round" else "9px"}"><span>{size}</span></div>')
    chips = ''.join(f'<b>{html.escape(t)}</b>' for t in words.split('|'))
    render(f'''<style>body{{width:1024px;height:500px;position:relative;color:#fff;font-family:"Segoe UI",Roboto,sans-serif;
      background:radial-gradient(circle at 78% 45%,#0a8a8f 0,#00696d 42%,#00393b 100%)}}
      .e{{position:absolute;text-align:center}} .e img{{display:block;width:100%;box-sizing:border-box;padding:5px;background:#fff;box-shadow:0 10px 22px rgba(0,0,0,.4)}}
      .e span{{display:inline-block;margin-top:5px;font-size:15px;font-weight:600;color:#cce8e9}}
      .t{{position:absolute;left:84px;top:0;bottom:0;width:410px;display:flex;flex-direction:column;justify-content:center}}
      h1{{margin:0;font-size:70px;font-weight:800;letter-spacing:-2px;line-height:1}} p{{margin:0}}
      .c{{font-size:30px;font-weight:600;margin-top:18px;line-height:1.2}} .w{{display:flex;flex-wrap:wrap;gap:8px;margin-top:24px}}
      .w b{{background:#ffd97a;color:#00393b;font-size:18px;font-weight:700;border-radius:20px;padding:4px 12px 6px;white-space:nowrap}} .g{{font-size:17px;margin-top:22px;color:#cce8e9;line-height:1.35}}</style>
      {pics}<div class="t"><h1>LabelDroid</h1><p class="c">{html.escape(claim)}</p><div class="w">{chips}</div><p class="g">{html.escape(tag)}</p></div>''',
           1024, 500, L / loc / 'graphics/feature-graphic/feature.png')


render(f'<svg width="512" height="512" viewBox="18 18 72 72" style="display:block;background:#00696D">{ICON}</svg>', 512, 512, L / 'en-US/graphics/icon/icon.png')
# Logo der README, mit runden Ecken und ohne Hintergrund.
pathlib.Path('docs/logo.svg').write_text(f'<svg xmlns="http://www.w3.org/2000/svg" width="256" height="256" viewBox="18 18 72 72"><rect x="18" y="18" width="72" height="72" rx="16" fill="#00696D"/>{ICON}</svg>\n', encoding='utf-8', newline='\n')
for loc in sys.argv[1:] or TEXT:
    feature(loc)
    print(loc)
