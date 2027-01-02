# LabelDroid: Entwicklernotizen

Android-App (ab 8.0) zum Gestalten und Drucken von Etiketten über Bluetooth LE, teils auch klassisches Bluetooth. Am Gerät geprüft: Phomemo D30, M110 und D450BT, NIIMBOT D110, Nelko P21. Alle Drucker stehen in der README.

## Bauen
JDK 17+ und Android SDK 36, dann `./gradlew assembleDebug`. Tests: `./gradlew testDebugUnitTest`.

## Aufbau
- `Model.kt` Dokument und Elemente (Druckpunkte, 8 pro mm), JSON
- `Layout.kt` Einrasten, Ausrichten, Verteilen (reines Kotlin, getestet)
- `Renderer.kt` Schwarzweißbild für Vorschau und Druck
- `PrintEncoder.kt` / `Printer.kt` Druckdaten und BLE (Dienst `ff00`, Characteristic `ff02`)
- `Niimbot.kt` Protokoll der NIIMBOT-Drucker
- `Rolls.kt` bekannte Rollen: gemeldeter Chip oder Barcode → von Hand gewähltes Papier (Schlüssel `label@…` in den Einstellungen). Die eigene Auswahl gilt vor dem Chip; weicht sie ab, bieten Druckereinstellungen (`LoadedLabels`) und Größendialog die Größe vom Chip an (`EditorViewModel.otherChip`)
- `EditorViewModel.kt`, `EditorScreen.kt`, `LabelCanvas.kt`, `Dialogs.kt` Bedienung
- Druckersuche: `NearbyPrinters` (Druckereinstellungen, Abschnitt „Sichtbare Drucker“) und der Druckdialog zeigen dieselbe `PrinterList`: bekannte Drucker „Verbinden“, unbekannte „Neu“ und „Hinzufügen“. „Drucker hinzufügen“ auf der Startseite öffnet die Einstellungen mit `search = true` und sucht sofort. Sobald ein dort ausgewählter Drucker verbunden ist, schließen sich die Einstellungen und die Startseite erscheint.

Protokoll nach phomemo-d30-web-bluetooth und phomemo_d30.
Schriftlizenzen (OFL) liegen in `app/src/main/assets/licenses`; Hack: https://github.com/source-foundry/Hack.

## Bibliothek (ab 1.1)
- `Library.kt`, `LibraryDialog.kt` Letzte (max. 1000, bis 1.17.2 50; die Startseite zeigt 12), Gespeichert, Vorlagen. „Letzte“ wird nur beim ersten Mal ganz gelesen, danach führt `Library` die Liste im Speicher. Namensvorschlag beim Speichern: `EditorViewModel.suggestName` und `Library.suggest`, die Vorlage merkt sich `Origin`
- `Templates.kt` Vorlagen für alle Größen, `TemplatesLarge.kt` 100 für breite und 50 für runde Etiketten, `TemplatesShip.kt` 56 für Versandetiketten um 102 × 152 mm (36 hoch, 20 quer) mit festen Schriftgrößen; Texte mit `~` sind Platzhalter und sperren den Druck, bis sie geändert sind
- `Decor.kt` Zierrahmen und Zierlinien
- Der D30 meldet Papier, Akku und Druckende, aber keine Etikettmaße. Die App merkt sich daher die eingelegte Rolle.
- Gerätetests: `./gradlew connectedDebugAndroidTest`

## Sprachen (ab 1.2)
Englisch in `res/values`, Deutsch in `res/values-de`, Vorlagentexte in `Templates.kt` (de) und `TemplatesEn.kt` (en).
Weitere Sprachen (ab 1.11): `res/values-xx`, `assets/templates/xx.txt` und ein Eintrag in `locales_config.xml`. `templatesInEveryLanguage` prüft Vollständigkeit und Platz.

## Größen und Verbindung (ab 1.3)
- `Templates.build(…, lengthMm, tapeMm)` setzt jede Vorlage für die jeweilige Etikettgröße; Unlesbares (unter `MIN_SIZE`) entfällt dort.
- `Renderer.adapt` passt bestehende Etiketten an andere Maße an, Ornamente werden neu gezeichnet statt gestreckt.
- `Printer` hält die Verbindung offen (`state`, `info`); im Hintergrund wird nach zwei Minuten getrennt.
- Statusmeldungen (Akku, Papier) gibt es nur bei gekoppeltem Drucker; ohne Kopplung druckt die App ohne Rückmeldung.

## Rahmen und Rand (ab 1.4)
- Rahmen stehen gruppiert in `Decor.FRAME_GROUPS` und werden in `Decor.frame` gezeichnet; `Decor.around` legt einen um das ganze Etikett.
- `Doc.marginX`: links und rechts 1 mm mehr Rand als oben und unten.
- `PrintEncoder.raster(skew = …)` gleicht einen schief stehenden Druckkopf aus (ab 1.4.1).

## Justieren (ab 1.5)
`Calibration.kt` erzeugt ein Testetikett mit nummerierten Varianten für Seite, Höhe, Schräge und bedruckbaren Rand und rechnet die Antworten in Punkte um, `CalibrationDialog.kt` fragt sie ab.

## Endlosband (ab 1.5)
`Doc.endless` und `Doc.autoLength`; `Layout.fitLength` passt die Länge an den Inhalt an. Vor dem Druck geht `1f 11 0b` raus, vor dem nächsten Druck mit Lücken `1f 11 0a`. Die Kommandos sind vom M110 dokumentiert, beim D30 ist `0b` nicht bestätigt.

## NIIMBOT (ab 1.6)
Modelle: D11, D11S, D11_H, D11_PRO, D110, D110_M, D101. Protokoll nach [niimbluelib](https://github.com/MultiMote/niimbluelib) (MIT), der Bibliothek hinter NiimBlue.
- `NiimbotTest` druckt auf einen simulierten Drucker und vergleicht alle vier Abläufe Byte für Byte mit niimbluelib 0.50.1 (`app/src/test/resources/niimbot.txt`). Auf einem D110 mit Originaletiketten erprobt.
- Gedruckt werden höchstens 12 mm Höhe, auch auf dem breiteren D101. Für 300 dpi (D11_H, D11_PRO) wird das Druckbild hochgerechnet.
- Nur Etiketten mit Lücken, kein Endlosband.
- Die Feinabstimmung wird je Drucker gespeichert.
- Rolle erkennen (ab 1.6.1): `Niimbot.roll()` liest den RFID-Chip (Barcode, Zähler) und fragt die Papiermaße ab. Die Maße kennt nicht jedes Modell; sonst merkt sich die App die bestätigte Größe zum Barcode (`label@…`).
- Einstellungen im Drucker (ab 1.10): `Niimbot.settings()` liest Töne (`58`) und Abschaltzeit (`40 07`, setzen mit `27`). Nach jeder Änderung wird neu gelesen. Für den D30 ist nichts dergleichen dokumentiert.
- Fehler 20 (`WriteRfidFail`): Je nach Modell und Firmware druckt der Drucker nur mit gültigem RFID-Chip, siehe niimblue #81.

## Firmware flashen (ab 1.7, nur NIIMBOT)
`FirmwareDialog.kt` verlinkt den Ordner des Modells auf https://fw.niim.blue/stable/ (die App selbst hat keinen Internetzugriff) und überträgt eine heruntergeladene Datei mit `Niimbot.flash`. `Firmware.check` lehnt ab:
- beschädigte Dateien, falsche Modelle und andere Hauptversionen (Kopf ab Byte 0x18 mit Modell, Version, CRC32)
- Dateien ohne Kopf (D11, D110, D101), deren SHA-256 nicht in der Liste der Originale steht
Der Datenstrom ist mit niimbluelib verglichen. Erprobt am 28.12.2026 an einem D110 (Hardware 13.01): Wechsel von 13.15 auf 13.14.

D110 und Fehler 20: Mit 13.15 druckte dieses Gerät nur mit RFID-Chip, mit 13.14 auch ohne.

## Felder (ab 1.8)
`Fields.kt`: Texte, QR- und Barcodes können Felder enthalten, die beim Drucken ersetzt werden, z. B. `{Datum:dd.MM.yyyy}`, `{Uhrzeit:HH:mm}`, `{Datum+Uhrzeit:…}`, `{Zähler:001}` (englisch `date`, `time`, `date+time`, `counter`). Formate nach `java.time.DateTimeFormatter`.
- Einfügen über „Text mit Platzhalter“; die Zeile zum Einstellen erscheint, sobald ein `{` im Text steht.
- Der Zähler trägt seinen nächsten Wert selbst. Gezählt wird die letzte Ziffern- oder Buchstabengruppe: 001 → 002, 99 → 100, a → b, z → aa.
- Mit Zähler ist jedes Exemplar ein eigener Druckauftrag. `EditorViewModel.countPrint` stellt nach jedem fertigen Etikett weiter, auch im gespeicherten Etikett, unter „Letzte“ und für „Rückgängig“. Eigene Vorlagen behalten ihren Startwert.
- Bricht ein Druck ab, gilt das laufende Etikett als nicht gedruckt.

### Verweise (ab 1.11)
`{Feld:3}` übernimmt den Inhalt des Elements mit der id 3, `{Feld:3,4}` ab dem vierten Zeichen. `Element.refs` hält die Texte der Ziele, damit Messen und Zeichnen ohne das ganze Etikett auskommen. Es wird nicht gespeichert; `Renderer.relink` hält es nach jeder Änderung aktuell. Kreise und fehlende Ziele gelten als ungültig.

## Nelko P21 (ab 1.11)
`Nelko.kt` nach der Beschreibung in [nelko-p21-print](https://github.com/merlinschumacher/nelko-p21-print) (AGPL, daher nur das Protokoll, kein Code). Bluetooth LE, Dienst ff00: Kommandos an ff02 in Paketen bis 182 Byte mit 15 ms Pause (in 20-Byte-Paketen verwirft Firmware 4.2.14 den Druckauftrag ohne Meldung), Antworten auf ff01. TSPL-Text, im Bild ist 0 schwarz. Die Etikettenabfrage `1b 21 6f` braucht ein Zeilenende: Ein echter P21 (Firmware 4.2.14) bleibt sonst stumm, anders als dort beschrieben. Beim Drucken meldet er `20`; bleibt er nach dem Auftrag auf `00`, hat er ihn verworfen (`Nelko.DISCARDED`). Abfragen und Druck auf der Originalrolle 40 × 14 mm am echten P21 geprüft, P22 nicht. **Endlosband ohne Chip:** Er druckt, schiebt danach aber immer rund 40 mm leer nach, vermutlich auf der Suche nach einer Lücke. `GAP` ändert daran nichts (0, 5 mm, weggelassen, vor oder nach `SIZE`: jeweils 7 s für 15 mm). Auch die Sofortbefehle verwandter TSPL-Drucker brechen den Leervorschub nicht ab, geschickt 2,4 s nach `PRINT`: `1b 21 2e` (abbrechen) und `1b 21 52` (Neustart) ohne Wirkung, `1b 21 50` (Pause) ebenfalls ohne erkennbare Wirkung, dort endete die Messung nach 3 s. Auch ein Chip mit Papierart „endlos“ hilft nicht: Der P21 liest ihn (mit einem Flipper emuliert, alte und neue Kodierung, `NelkoTest.endlessChip`), braucht aber genauso lange. Die App übernimmt von so einem Chip Endlosband und Breite. Einen Rollenwechsel meldet der Drucker nicht von sich aus, deshalb fragt `EditorViewModel` im Vordergrund jede Sekunde nach. **Nachtest am 01.01.2027 mit emuliertem Endlos-Chip (NTAG213, vom Drucker als endlos gemeldet):** `SIZE` 1 mm länger als das Bild und `BLINE 0 mm,0 mm` statt `GAP` brauchen für 8 mm jeweils 6,5 s, der Leervorschub bleibt also: am Band gemessen zusammen etwa 4 cm für den 8-mm-Streifen mit längerem `SIZE`, davon rund 3 cm leer. Mit `BLINE` etwa gleich lang. **Ausweg ab 1.17.2:** Auf Endlosband fasst `EditorViewModel.send` Kopien und Serienetiketten zu Streifen bis 200 mm zusammen (`Nelko.strips`, `Nelko.strip`), dazwischen eine gepunktete Schnittlinie; das Leerband kommt dann nur einmal je Streifen. Der Druckdialog weist darauf hin (`Found.blankFeed`, nicht beim P22). Am echten P21 mit 3 Kopien geprüft (Firmware 4.2.14), längere Streifen nicht. `PRINT 1,1` vor `BITMAP` (so druckt die Nelko-App auf dem PM270) nimmt der P21 nicht an. Auch die Nelko-App erkennt den Chip als endlos, schiebt aber rund 7 cm nach und nennt Endlosband nur für den P22.

## Druckstärke (ab 1.17.2)
Im Druckdialog je Drucker einstellbar (`Darkness`, gespeichert als `density@Adresse`; ohne Eintrag gilt der bisherige Wert). Nelko `DENSITY 1`–`15`, üblich 15; TSPL-Drucker `DENSITY 1`–`15` und M-Serie samt M421 `1b 4e 04 n` mit 1–15, üblich 10; NIIMBOT Befehl `21` mit 1–3 (üblich 2) oder 1–5 (üblich 3) je Modell, nach niimbluelib (MIT). Für den D30 ist kein Kommando bekannt, dort fehlt die Einstellung. Wie stark sich die Stufen unterscheiden, ist an keinem echten Drucker geprüft.

## Angaben zum Gerät (ab 1.17.2)
Die Druckereinstellungen zeigen immer Firmware, Hardware, Seriennummer und Akku (`DeviceInfo`), Fehlendes als „–“. Hardware melden NIIMBOT und Nelko (`CONFIG?`, Byte 2–4), die Seriennummer NIIMBOT und Phomemo; der Nelko kennt keine. Phomemo mit der Seriennummer als Bluetooth-Namen (`Found.serial`) zeigen diesen. Der Akku wird dort alle 30 s neu gelesen; der Nelko meldet beim Laden immer 99 %, deshalb steht „lädt“ dabei. Signalton und Abschaltzeit gibt es bei Nelko und NIIMBOT im eingeklappten Untermenü „Einstellungen“, damit die Druckersuche darunter ohne Scrollen sichtbar bleibt; für Phomemo ist kein Kommando dokumentiert.

Eigener Name (Stift in den Druckereinstellungen): gespeichert als `alias@Adresse`, angezeigt über `printerName`. `Found.name` bleibt der Gerätename, weil daran die Modellerkennung hängt.

## Dateiformat `.labeldroid` (ab 1.8)
`Exchange.kt`: ein ZIP mit
- `label.json`: `format` („labeldroid“), `version` (1), `name`, `template` und `label` (das Etikett wie in `Model.kt`, Maße in Druckpunkten, 8 pro mm)
- `images/` und `fonts/`: nur die benutzten Bilder und eigenen Schriften

Beim Import werden alle Werte geprüft; Vorhandenes wird nicht überschrieben, Identisches übersprungen.

„Alle exportieren“ (ab 1.9) schreibt eine `.zip` mit `library.json` (`format` „labeldroid-library“, `version` 1), je Etikett eine JSON-Datei unter `saved/`, `templates/` und `recent/` sowie `images/` und `fonts/`.

## NiimBlue (ab 1.11)
`NiimBlue.kt` liest und schreibt dessen JSON (Fabric.js 7, Koordinaten in Druckpunkten). Texte liegen dort nach Schriftgröße (Zeile = 1,13 × Größe, Grundlinie bei 77,8 %), bei uns nach der Tinte; `Renderer.metrics` verbindet beides. Was es auf der anderen Seite nicht gibt, wird zum Bild. Bilder von Netzadressen werden nie geladen.
`androidTest/assets/niimblue` enthält Dateien aus NiimBlues eigenem Code samt dem Bild, das er dazu zeichnet; der Test vergleicht Punkt für Punkt.

## Google-Sicherung (ab 1.9)
`Backup.kt` nutzt die Anwendungssicherung von Android; das System lädt hoch, die App hat weiter keinen Internetzugriff. Über 25 MB würde Android nichts sichern, daher gehen Etiketten und Einstellungen vor. Abschaltbar in den Einstellungen; dann ersetzt eine leere Sicherung die alte. Wiederherstellen setzt dieselbe App-Signatur voraus.

## Pfeilkreuz (ab 1.9)
`EditorViewModel.nudge` verschiebt um einzelne Druckpunkte ohne Einrasten; `Layout.touching` liefert die roten Linien für alles, was genau bündig oder mittig liegt.

## Mehrere Drucker (ab 1.12)
Die App merkt sich alle gewählten Drucker (`printers` in den Einstellungen). Verbunden ist immer nur der gewählte, ein Wechsel trennt und verbindet neu. Rolle, Vorschub und Feinabstimmung hängen an der Adresse (`rollL@AA:BB:…`); ohne Drucker gelten die Schlüssel ohne Zusatz, der erste Drucker übernimmt sie.

## Textkasten und freie Drehung (ab 1.12)
`Element.boxed`: w/h legt der Benutzer fest, der Text bricht an Leerzeichen um und wird bis `maxSize` so groß wie möglich (`Renderer.fitBox`); `valign` setzt ihn im Kasten. Der Größenregler ändert dann `maxSize`. Der Anfasser unter dem Text macht aus freiem Text einen Kasten (`toBox`), `unbox` macht daraus wieder freien Text mit festen Umbrüchen.

`Element.tilt` (-45 bis 45°) kommt zu den Vierteldrehungen `rot` hinzu und dreht um die Mitte. `frame` ist die ungekippte Lage, `box` der Umriss, an dem ausgerichtet und eingerastet wird. Beim Anpassen an kürzere Etiketten behalten hohe QR-Codes und Bilder ihre Höhe (`Renderer.adapt`, `rigid`).

## Zoom im Editor (ab 1.13)
Zwei Finger vergrößern bis zum Zehnfachen (`LabelCanvas`). Kommt der zweite Finger innerhalb von 400 ms nach dem ersten, wird eine schon begonnene Verschiebung verworfen (`cancelDrag`). Die Einrastschwelle zählt in Bildschirmpunkten und wird beim Vergrößern entsprechend feiner.

## Editor mit Reitern, Lineal und Unterstreichung (ab 1.14)
- `EditorScreen.Panel`: Reiter Neu, Text, Format und Position; `useful` sagt, welcher zur Auswahl passt. Mit offener Tastatur entfällt die Reiterleiste.
- Doppeltippen: `LabelCanvas` ruft `vm.editText`, das Eingabefeld reagiert auf `textRequest`, holt die Tastatur und blinkt.
- Lineal: sichtbar, solange `vm.dragging` oder das Pfeilkreuz offen ist. Gemessen wird ab dem Rand des ganzen Etiketts, nicht ab der Druckfläche. `rulerSteps` wählt die Teilung nach der Vergrößerung.
- `Element.underline` und `strike` sind Listen von `Span` (Zeichenbereiche, `Marks.kt`). Sie wandern beim Tippen mit, und Felder werden beim Einsetzen umgerechnet. `vm.marked` ist die Markierung im Eingabefeld.
- `SizeDialog.kt`: Blatt für Größe, Leserichtung, Band und Rand. „Quer“ und „Hoch“ meinen das sichtbare Bild.

## 48-mm-Drucker und Hochformat (ab 1.14)
**Alles hier ist nur gegen simulierte Drucker und Vergleichsdaten geprüft, nicht mit echten Geräten.**
- Etiketten über 16 mm Breite gelten als breit (`isWide`) und nutzen 384 Punkte (`Doc.head`), schmalere immer 96, auch auf einem breiten Drucker.
- `Doc.upright`: Koordinaten in Leserichtung quer zum Band. `Doc.turned` dreht nur die Ansicht, das Druckbild bleibt gleich. Ebenso `Doc.overhead` (`flipped`, 180°); im Editor per dreimaligem Drücken von „Hoch/Quer“. `Doc.paperW`/`paperH` ist das ganze Etikett mit Streifen. Breite Größen heißen „Breite × Länge“ (`sizeText`).
- NIIMBOT B1, B1 SE, B21, B21S, B21 C2B, B21 L2B: Abläufe nach niimbluelib, Vergleichsdaten in `niimbot384.txt`. Die Pro-Modelle (300 dpi) fehlen.
- Phomemo M110, M120: `PrintEncoder.m110` nach pyphomemo (MIT) und phomymo. Etikett mittig unter dem Kopf. Am echten M110 geprüft (Firmware 4.3.9, 40 × 30 mm): Er gibt Pakete auf ff03 frei wie die Versanddrucker (`Flow`, 182 Byte, `Found.paced`); mit bestätigtem Schreiben druckt er nicht und beantwortet auch keine Abfragen. Fertig meldet er `1a 0f 0c`. Ohne Originalrolle bricht dieses Gerät (M110-Q999) kurz nach dem Bildkopf mit `1a 0b b8` ab, obwohl es Papier meldet (`1a 06 89`); die App zeigt dann `print_rejected_roll` und bleibt verbunden. Die Kopplung fordert er beim ersten Verbinden selbst an. Endlosband, M120 und M220 sind ungeprüft. Verkehr mitlesen: `adb shell setprop log.tag.LabelDroid DEBUG`, dann `adb logcat -s LabelDroid` (enthält die Seriennummer des Druckers). Der M110S führt die Rolle rechts und meldet sich mit anderem Namen, er fehlt.
- `WIDE_PRESETS` ist eine Auswahl gängiger Größen, keine Liste der Hersteller.

## Detonger P1, P2, DP23, DP30 (ab 1.18)
**Nur gegen einen simulierten Drucker geprüft, mit keinem echten Gerät.** `Detonger.kt`, eigener Code nach Angaben anderer Projekte: detonger_web_bt und DzPrinterCsharpSDK (MIT), kaori3 (WTFPL), dz-print (MPL 2.0), detonger und detonger_dp30_findings (ohne Lizenz); daraus nur Protokollfakten.
- Pakete: `1f Kommando Länge Daten Prüfbyte`. `88` als Prüfbyte heißt „nicht prüfen“, der Drucker antwortet mit echter Summe (`~Summe ab Kommando`). Zahlen ab 192 stehen in zwei Bytes (`c0 | hoch`, `tief`).
- Zwei Schreibweisen: P1, P2 und DP23 mit `1f 2b` (Zeile), `1f 2e n` (n + 1 Wiederholungen), `1b 4a n` (Vorschub), Ende `0c`. Der DP30 mit `1f 21`, `1f 22`, Ende `1f 28`. Am P2 führt `1f 28` laut dem Projekt detonger zu einem übersprungenen Etikett. Für DP23 ist die Wahl eine Annahme.
- Gemeinsam: `20` Seitenanfang, `27` Breite in Bytes (immer der ganze Kopf, Etikett mittig), `42` Papier (0 endlos, 2 Lücke), `43` Schwärzung (Stufe − 1).
- Abfragen: `70` Status (ab `0c` Fehler), `71` dpi, `72` Kopfbreite in Punkten, `77` freier Speicher (je 500 Byte), `79` Name, `7a` Hardware, `7c` Firmware. Gesendet wird, bis der halbe freie Speicher verbraucht ist, dann wird neu gefragt, nur zwischen Kommandos. Der Akkustand ist nicht umgesetzt.
- 300 dpi: `Printer.head` liefert Punkte je Zeile und den Faktor 300 / 203,2. `Renderer.raster(scale)` zeichnet das Etikett gleich in dieser Auflösung; gerasterte Bilder werden dabei nur vergrößert. Antwortet ein DP-Modell nicht auf `71`, bricht die App ab, statt die Auflösung zu raten; bei P1 und P2 gelten dann 203 dpi.
- Bluetooth LE: DP30S mit ff00 (ff02 schreiben, ff01 Antworten, ff03 Freigaben wie `Flow`), P2 mit 49535343-…. Beim P1 ist nur klassisches Bluetooth belegt; ob er auch LE kann, ist offen.

## Klassisches Bluetooth (ab 1.18)
**Mit keinem echten Gerät geprüft.** Nur für Detonger und Versanddrucker (`Found.viaClassic`); alle anderen laufen über Bluetooth LE.
- Suche: `Printer.scan` sucht auf beiden Wegen gleichzeitig und nimmt gekoppelte Geräte dazu. `Found.merge` bevorzugt LE bei gleicher Adresse oder gleichem Namen. Der Weg steht in `Found.classic`, gespeichert als `classic@Adresse`.
- Verbindung: serieller Kanal (SPP, 00001101-…) in `Classic.kt`, erst ohne, dann mit Kopplung. Android fragt selbst nach der PIN, falls der Drucker sie verlangt.
- `Printer.Wire` trennt Protokoll und Weg (`Gatt`, `Serial`). Auf dem seriellen Kanal gibt es keine Freigaben (`Flow`), er bremst selbst. Blockierende Aufrufe enden nur durch Schließen des Kanals (`Classic.blocking`).
- Versanddrucker: gleiche Kommandos wie über LE. Ob sie dort das Ende melden, ist offen; sonst gilt eine feste Wartezeit.

## Google Play (ab 1.12)
Texte, Icon, Feature-Grafik und Screenshots liegen je Sprache in `app/src/main/play` (Gradle Play Publisher). `./lint.sh` prüft wie Google vor jeder Veröffentlichung: Release-Lint, targetSdk, 16-KB-Speicherseiten und Barrierefreiheit mit der Bibliothek des Pre-Launch-Berichts (`AccessibilityTest`, braucht ein Gerät mit englischer Sprache). `./publish-play.sh` ruft es auf und lädt dann hoch: `--app` das Bundle in den internen Test, `--listing` Texte und Bilder.

Nicht im Repo: `play-service-account.json` (Projektordner; dasselbe Dienstkonto wie bei LEDface) und `app/src/main/play/contact-email.txt`. Ohne die erste Datei ist das Plugin abgeschaltet, alles andere baut normal.

`tools/screenshots.sh` macht Screenshots und Etikettenbilder in allen Sprachen (Emulator, `PromoTest`), `python tools/promo.py` baut daraus die Feature-Grafiken und aus `ic_fg.xml` das Store-Icon.

Einmalig von Hand in der Play Console, das kann die Schnittstelle nicht:
1. App „LabelDroid“ anlegen (Standardsprache Englisch, App, kostenlos).
2. App-Signatur: **eigenen Schlüssel** aus dem Java-Keystore übernehmen, bevor das erste Bundle hochgeladen wird. Sonst signiert Google mit einem anderen Schlüssel, und die Versionen von GitHub und Play können sich nicht gegenseitig aktualisieren. Später nicht mehr umkehrbar.
3. Erstes Bundle unter „Interner Test“ hochladen. Erst damit kennt Google den Paketnamen.
4. Nutzer und Berechtigungen: dem Dienstkonto Zugriff auf LabelDroid geben.
5. App-Inhalte: Datenschutz-URL `https://github.com/fashberg/labeldroid/blob/main/PRIVACY.md`, keine Werbung, kein Login nötig, Datensicherheit „keine Daten erhoben oder weitergegeben“, Altersfreigabe, Zielgruppe.

## Runde Etiketten, Teilformate, Bilder und Zoll (ab 1.15)
- `Doc.round`/`Paper.round`: Ellipse über das ganze Etikett, nur bei breiten Größen und nie endlos. `Renderer.render` lässt alles außerhalb weg, `Layout.inOval` prüft einen Punkt oder Kasten. Bei Ø 50 mm bleiben links und rechts 1 mm unbedruckt. Der Druckauftrag ist derselbe wie bei eckigen Etiketten; mit echten Rollen noch nicht getestet.
- Eckiges auf rund: `Renderer.adapt` setzt den Inhalt in ein einbeschriebenes Rechteck (`Layout.innerSize`, `onOval`).
- `Mark` nennt die sechs Merkmale. `Element.bold`/`italic` gelten für den ganzen Text, `boldIn`/`italicIn` für Teile; `marks`/`withMarks` verbergen den Unterschied. `Renderer.Typeset` zerlegt Zeilen in Stücke gleicher Schriftart; ohne Teilformate bleibt der Weg wie vorher. NiimBlue bekommt Teilformate als Bild.
- Verschieben: `vm.moving` wechselt zum Reiter Position, `vm.overTrash` löscht beim Loslassen. Der Ausschnitt der Zeichenfläche bleibt dabei stehen.
- Formen sind `Kind.RECT` mit den Stilen `circle`, `oval`, `triangle` (`Decor.shaped`), auch gefüllt.
- `Pictures.kt` rastert SVG (AndroidSVG, Apache 2.0) und PDF (`PdfRenderer`) beim Einfügen mit 1600 Punkten und schneidet leere Ränder ab. Verweise nach außen werden nicht geladen.
- `Drawing.kt` exportiert: PNG mit vierfacher Auflösung, SVG über eine `Canvas`, die alles als Pfade mitschreibt. Neue Zeichenbefehle im `Renderer` oder in `Decor` müssen dort überschrieben sein.
- `Units` zeigt und liest Maße in mm oder Zoll; gespeichert wird immer in Millimetern. Texte mit Maßen haben Platzhalter statt „mm“.
- Überdruck: `Renderer.raster` zieht gefüllte Rechtecke am Rand quer zum Band bis zu 2 mm über das Etikett hinaus und beschneidet runde Etiketten nicht, weil sie auf einem eckigen Träger sitzen. In Vorschubrichtung geht das nicht. Ist das Etikett breiter als der Kopf (50 mm), geben die Vorlagen schwarzen Flächen ringsum denselben weißen Rand (`Builder.edge`).
- Phomemo M220 (`Found.broad`): Kommandos wie beim M110, aber 576 Punkte (72 Bytes je Zeile), höchstens 1200 Zeilen je Auftrag, Rolle rechts anliegend (`raster(right = true)`). Er meldet sich als „M220“ oder mit der Seriennummer (Q054…, Q155…, Q198…). Etiketten über 50 mm Breite nutzen 576 Punkte, schmalere wie bisher 384. Alles nach Angaben anderer Projekte, nicht mit einem echten Gerät geprüft.
- 2D-Codes (`Codes.kt`): `Element.code` wählt QR, Data Matrix, Aztec, PDF417 oder ArUco, `Element.level` die Fehlerkorrektur (-1 = automatisch, bei ArUco das Wörterbuch). Data Matrix hat eine feste Fehlerkorrektur. `assets/aruco.bin` enthält die Bits von DICT_4X4_1000 bis DICT_7X7_1000 aus OpenCV hintereinander, je Marker auf ganze Bytes aufgefüllt. Geprüft mit zxing-cpp und OpenCV.
- Bogenschrift: `Element.bend` in Grad, gezeichnet in `Renderer.arc`. NiimBlue kennt sie nicht, dort wird sie zum Bild.
- `Doc.nextId` vergibt keine Nummer, auf die noch ein `{Feld:…}` zeigt. Beim Löschen ändern sich die übrigen Nummern nicht.
- Inventarvorlagen (`Templates.STOCK`): Der Code verweist mit `{field:1,10}` auf den Text ab dem Zeichen hinter „Produkt: “. Wer die Bezeichnung ändert, muss die Zahl im Verweis anpassen. Schmuckvorlagen stehen in `Templates.ORNATE`.
- Versanddrucker (`Found.ship`, 816 Punkte): PM-241-BT und D520-BT sprechen TSPL (`PrintEncoder.tspl`, 0 = Schwarz, Zeile in Etikettbreite), der M421 die Kommandos des M110 mit 864 Punkten je Zeile, Etikettmitte bei Punkt 448 (`Found.shift`). Pakete an ff02 gibt der Drucker auf ff03 frei (`Flow`: `01 n` = n Pakete, `02 lo hi` = Paketlänge, höchstens 244); bleibt das aus, wird mit Bestätigung gesendet. Fertig meldet TSPL als Text „SSSGETPRINTING:DONE“, der M421 als `1a 0f`. Alles nach Messungen anderer Projekte (nur Fakten, LabelPrint ist GPL), nicht mit eigenem Gerät geprüft. Ältere PM-241-BT sollen nur Bluetooth Classic haben.
- Etiketten über 80 mm Breite nutzen 816 Punkte (`headDots`). Passt das Format (`TemplatesShip.fits`: über 80 mm breit, 1,3- bis 2-mal so lang), stehen die Vorlagen aus `TemplatesShip` vorn, die für schmales Band entfallen und `TemplatesLarge` begrenzt Textzeilen auf knapp ein Zehntel der Höhe. Querformat heißt `Doc.upright = false`. Die Vorlagen für Lithium-Akkus sind Hinweise und kein Ersatz für das Kennzeichen nach ADR 5.2.1.9: Das ist rot schraffiert und mindestens 100 × 100 mm groß, im Thermodruck also nur schwarz. „Akku-Kennzeichen UN 3481“ zeichnet es auf Wunsch des Besitzers in Originalgröße nach (Rahmenstile `hatch` und `cells` in `Decor`, nicht in der Auswahl), mit dem Hinweis „Nur mit roter Schraffur gültig“; er gehört dazu. Leere Listen und Formulare haben keine Platzhalter und lassen sich sofort drucken. Vorlagen `TemplatesLarge.shipping` gibt es nur im Hochformat; sie zeigen keine Marken von Paketdiensten.
- PL50E (Phomemo, auch ETIKEZ, Original-App Labelnize): TSPL mit `GAP 3 mm` und BITMAP-Modus 0 laut brand-my-label. Bluetooth-Dienst unbekannt; ohne ff00/ff02 versucht `Printer.session` die Schreibkanäle verwandter Drucker (`OTHER_WRITE`), dann ohne Flusskontrolle und Fertigmeldung. Der verwandte PM290C verlangt dagegen eigene Freigaben (`f0 00 hi lo`, fertig = `63 00`) und ist nicht umgesetzt; verhält sich ein PL50E so, hier ansetzen.
- D450BT (baugleich Omezizy, Original-App Labelife): TSPL wie der PM-241. Ein anderes Projekt druckt per Bluetooth LE (ff00/ff02) und sieht ihn unter der Seriennummer „Q356E…“; labelife führt ihn dagegen als reines Bluetooth-Classic-Gerät. Am echten Gerät geprüft (Firmware 1.3.4): druckt mit der App und gibt Pakete auf ff03 frei. Die Textabfrage `SSSGETVERSION` beantwortet er dort mit „SSSGETVERSION:V1.3.4“ (`Flow.answer`), auf `SSSGETSN` schweigt er.

### Ausschnitt einer Seite drucken (1.16.0)
- Drei Wege führen zu `CutDialog`: Datei wählen (Startseite), teilen oder öffnen (`MainActivity.receive`, nur `content:`-Adressen) und der Druckdialog anderer Apps (`LabelPrintService`). Der Zustand steckt in `Sheet`, das Ergebnis wird ein neues Etikett mit einem Bild in Druckauflösung.
- `Cut` ist reines Kotlin: `suggest` sucht einen Rahmen (auch gestrichelt) mit den meisten Strichcodes, sonst deren Umgebung. `make` schneidet Ränder ab, dreht passend (Leserichtung der Strichcodes), verkleinert und setzt Code 128, ITF, Code 39 und EAN-13 mit ganzen Druckpunkten neu. Danach liest es das Ergebnis noch einmal und meldet, wie viele Codes lesbar sind. QR-Codes werden nur geprüft; Data Matrix, Aztec, PDF417 und MaxiCode werden weder geprüft noch neu gesetzt.
- Druckdienst: Android bindet ihn beim Drucken. Aus dem Hintergrund darf er die App nicht öffnen, deshalb bleibt der Auftrag „blockiert“ (das zeigt das System an), dazu kommt eine eigene Meldung, falls erlaubt (`POST_NOTIFICATIONS`, gefragt beim ersten Auftrag). `Inbox.take` übernimmt die Seite und schließt den Auftrag ab. Die wartende Datei `print-*.pdf` liegt im Cache und übersteht ein Beenden der App.
- `Rating`: Nach dem fünften fertigen Druckauftrag bittet die App um eine Bewertung, nur bei Installation über Google Play. „Ja“ öffnet die Play-Seite, beide Knöpfe beenden die Frage für immer.

### Geschwindigkeit des Zuschnitts
- `Cut.search` durchsucht einen Ausschnitt einmal, alle vier Lagen gleichzeitig; `Sheet` merkt sich das Ergebnis, Drehen und andere Größen rechnen nur noch `Cut.make`. Eine neue Änderung bricht die laufende Rechnung ab.
- Die ZXing-Leser haben einen Zustand und dürfen nicht von mehreren Threads geteilt werden.

### Tabellen (1.16.0)
- `Kind.TABLE`: `Element.table` hält Anteile der Spalten und Zeilen, dazu je Zelle Lage, Verbund, Ausrichtung und Schrift. Die Texte stehen mit U+001F getrennt in `Element.text`; so wirken Felder, Zähler und Verweise ohne Sonderfall. Lesen über `Element.grid`, schreiben über `withGrid`.
- `Table` ist reines Kotlin und deckt das Raster immer lückenlos ab (`valid`), auch beim Einlesen fremder Dateien.
- Gezeichnet wird jede Zelle als Textkasten: Er bricht um und verkleinert die Schrift, bis der Text passt.
- Bedienung in `LabelCanvas`: Tippen wählt eine Zelle; mit der Mehrfachauswahl oder durch Halten kommen weitere dazu. Linien lassen sich ziehen, die Pluszeichen fügen Zeilen und Spalten ein. Tab springt weiter, hinter der letzten Zelle entsteht eine Zeile.
- Weiße Schrift bringt in Texten (`Element.back`) und Zellen (`Cell.back`) einen schwarzen Hintergrund mit; ohne ihn ist sie durchsichtig. Linien zwischen weißen Zellen sind weiß.
- NiimBlue bekommt Tabellen als Bild. Ältere Versionen der App können Etiketten mit Tabellen nicht öffnen.

Linien haben statt Größe und Winkel zwei Anfasser an den Enden (`dragLineEnd`): mit Einrasten nur waagrecht und senkrecht, ohne in jede Richtung.

## Etiketten und Codes scannen (ab 1.18.1)
Ablauf: Foto → `Finder.find` (Umriss) → `Finder.flatten` (Entzerrung) → `Scanner.scan` (Teile) → `Rebuild.elements` (Elemente). Alles läuft auf dem Gerät.
- `Outline.kt`: sucht das Etikett im verkleinerten Graubild (`Finder.EDGE`), eckig oder rund. Reines Kotlin, `ScanLogicTest`.
- `CodeReader.kt`: `all` liest alle Codes eines entzerrten Etiketts, `one` einen einzelnen (Kamera, Foto). GS1-Codes behalten ihr FNC1 (`\u00f1` im Text). Data Matrix liest `grid` selbst vom Raster ab, weil ZXing an leicht unscharfen Fotos scheitert. Die Kamera übernimmt einen Code erst nach zwei gleichen Ergebnissen.
- `Scanner.kt`: gleicht Schatten aus, trennt Codes, schwarze Flächen, Rahmen, Linien und Textzeilen. Die Texterkennung liest nur einzelne Zeilen. Unlesbares bleibt als Bild erhalten. Nummern an Strichcodes werden zu `caption`/`above`. Codes sucht es auch in der Umgebung des Umrisses (`edge`), weil ihnen bei knappem Ausschnitt der helle Rand fehlt. Strichcodes, die sich nicht lesen lassen, bleiben ein Bild.
- `Ocr.kt`: Tesseract (`tesseract4android`, Apache 2.0, über JitPack; die Quelle ist in `settings.gradle.kts` auf diese Gruppe beschränkt). Sprachdaten: `tools/tessdata.py` macht aus tessdata_fast Dateien ohne Wortlisten, zusammen etwa 7 MB. Geladen werden höchstens drei Sprachen: die der App, die des Geräts, dann Englisch, Deutsch, Französisch.
- `Rebuild.kt`: vergleicht jede Zeile mit einer Auswahl der Schriften, wählt das Papier (eingelegte Rolle, wenn die Form passt, sonst die ähnlichste übliche Größe) und setzt Codes auf ganze Druckpunkte je Modul.
- `ScanDialog.kt`: Kamera (CameraX) und Anpassen der Ecken. Von der Startseite entsteht ein neues Etikett, im Editor kommen die Teile auf das offene (ein Schritt für „Rückgängig“).
- `ScanTest` scannt gezeichnete Fotos (schräg, schattig, unscharf, verrauscht). Mit echten Etiketten und Kameras ist die Erkennung noch wenig erprobt.

`Element.bars` ist die Barcode-Art (neun Arten), `above` stellt die Nummer über die Striche. EAN-13 mit Nummer sieht aus wie auf Verpackungen (`drawEan`): Die erste Ziffer steht links neben den Strichen, `Renderer.eanLead` ist ihr Platz und zählt zur Breite des Elements. Ist die Breite ein Vielfaches von 95 (Etiketten aus älteren Versionen oder zu wenig Platz), steht die Nummer in einer Zeile. NiimBlue kennt nur EAN-13 und Code 128 mit Nummer darunter oder ohne; andere werden dort als Bild exportiert.

„Etikett aus Datei“ auf der Startseite entscheidet nach dem Inhalt (`openFile`): ZIP → `.labeldroid`, JSON → NiimBlue, sonst Zuschnitt. Ein einzelnes Etikett öffnet der Editor, mehrere kommen in die Bibliothek.
