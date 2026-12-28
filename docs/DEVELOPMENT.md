# LabelDroid: Entwicklernotizen

Android-App (ab 8.0) zum Gestalten und Drucken von Etiketten auf dem Phomemo D30 und auf NIIMBOT-Druckern der D-Serie über Bluetooth LE.

## Bauen
JDK 17+ und Android SDK 36, dann `./gradlew assembleDebug`. Tests: `./gradlew testDebugUnitTest`.

## Aufbau
- `Model.kt` Dokument und Elemente (Druckpunkte, 8 pro mm), JSON
- `Layout.kt` Einrasten, Ausrichten, Verteilen (reines Kotlin, getestet)
- `Renderer.kt` Schwarzweißbild für Vorschau und Druck
- `PrintEncoder.kt` / `Printer.kt` Druckdaten und BLE (Dienst `ff00`, Characteristic `ff02`)
- `Niimbot.kt` Protokoll der NIIMBOT-Drucker
- `EditorViewModel.kt`, `EditorScreen.kt`, `LabelCanvas.kt`, `Dialogs.kt` Bedienung

Protokoll nach phomemo-d30-web-bluetooth und phomemo_d30.
Schriftlizenzen (OFL) liegen in `app/src/main/assets/licenses`; Hack: https://github.com/source-foundry/Hack.

## Bibliothek (ab 1.1)
- `Library.kt`, `LibraryDialog.kt` Letzte (max. 50), Gespeichert, Vorlagen
- `Templates.kt` 100 Vorlagen; Texte mit `~` sind Platzhalter und sperren den Druck, bis sie geändert sind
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
`Nelko.kt` nach der Beschreibung in [nelko-p21-print](https://github.com/merlinschumacher/nelko-p21-print) (AGPL, daher nur das Protokoll, kein Code). Bluetooth LE, Dienst ff00: Kommandos an ff02 in 20-Byte-Paketen mit 12 ms Pause, Antworten auf ff01. TSPL-Text, im Bild ist 0 schwarz. Bisher nur gegen einen simulierten Drucker getestet (`NelkoTest`).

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

## Google Play (ab 1.12)
Texte, Icon, Feature-Grafik und Screenshots liegen je Sprache in `app/src/main/play` (Gradle Play Publisher). `./lint.sh` prüft wie Google vor jeder Veröffentlichung: Release-Lint, targetSdk, 16-KB-Speicherseiten und Barrierefreiheit mit der Bibliothek des Pre-Launch-Berichts (`AccessibilityTest`, braucht ein Gerät mit englischer Sprache). `./publish-play.sh` ruft es auf und lädt dann hoch: `--app` das Bundle in den internen Test, `--listing` Texte und Bilder.

Nicht im Repo: `play-service-account.json` (Projektordner; dasselbe Dienstkonto wie bei LEDface) und `app/src/main/play/contact-email.txt`. Ohne die erste Datei ist das Plugin abgeschaltet, alles andere baut normal.

`python tools/promo.py` baut Icon und Feature-Grafiken aus den Screenshots neu.

Einmalig von Hand in der Play Console, das kann die Schnittstelle nicht:
1. App „LabelDroid“ anlegen (Standardsprache Englisch, App, kostenlos).
2. App-Signatur: **eigenen Schlüssel** aus dem Java-Keystore übernehmen, bevor das erste Bundle hochgeladen wird. Sonst signiert Google mit einem anderen Schlüssel, und die Versionen von GitHub und Play können sich nicht gegenseitig aktualisieren. Später nicht mehr umkehrbar.
3. Erstes Bundle unter „Interner Test“ hochladen. Erst damit kennt Google den Paketnamen.
4. Nutzer und Berechtigungen: dem Dienstkonto Zugriff auf LabelDroid geben.
5. App-Inhalte: Datenschutz-URL `https://github.com/fashberg/labeldroid/blob/main/PRIVACY.md`, keine Werbung, kein Login nötig, Datensicherheit „keine Daten erhoben oder weitergegeben“, Altersfreigabe, Zielgruppe.
