"""Schreibt die Sprachdaten für die Texterkennung nach app/src/main/assets/tessdata.

Quelle: https://github.com/tesseract-ocr/tessdata_fast (Apache 2.0). Die Wortlisten fallen weg: Sie machen den größten Teil
der Dateien aus und helfen bei Etiketten mit Namen, Nummern und Abkürzungen kaum.

    python tools/tessdata.py ORDNER_MIT_DEN_ORIGINALEN
"""
import pathlib
import struct
import sys

DROP = {7, 8, 19}  # lstm-word-dawg steht an Stelle 19; 7 und 8 sind die Listen des alten Erkenners
LANGUAGES = "bul deu eng fin fra hrv hun ita nor pol spa swe".split()
out = pathlib.Path(__file__).parent.parent / "app/src/main/assets/tessdata"
out.mkdir(parents=True, exist_ok=True)
for lang in LANGUAGES:
    data = (pathlib.Path(sys.argv[1]) / f"{lang}.traineddata").read_bytes()
    count, = struct.unpack_from("<i", data)
    starts = struct.unpack_from(f"<{count}q", data, 4)
    ends = sorted(s for s in starts if s >= 0) + [len(data)]
    head, body, at = [], b"", 4 + 8 * count
    for i, s in enumerate(starts):
        if s < 0 or i in DROP:
            head.append(-1)
            continue
        part = data[s:ends[ends.index(s) + 1]]
        head.append(at + len(body))
        body += part
    (out / f"{lang}.traineddata").write_bytes(struct.pack(f"<i{count}q", count, *head) + body)
    print(lang, len(data), "->", 4 + 8 * count + len(body))
