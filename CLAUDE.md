# LabelDroid

Android-App (Kotlin, Jetpack Compose) zum Gestalten und Drucken von Etiketten auf Phomemo D30, NIIMBOT D-Serie, Nelko P21, Phomemo M110 und D450BT (am Gerät geprüft) sowie NIIMBOT B1/B21 und Phomemo M120/M220/M421/PM-241-BT/D520-BT/PL50E und Detonger P1/P2/DP23/DP30 (experimentell). Paket `de.ashberg.labeldroid`, sichtbarer Name „LabelDroid“, Dateien und Repo `labeldroid`. MIT-Lizenz, öffentlich auf GitHub.

Aufbau, Protokolle, Dateiformate und Google Play sind in `docs/DEVELOPMENT.md` beschrieben: vor größeren Änderungen lesen, bei neuen Funktionen ergänzen. Lokale Pfade und Geräte stehen in `CLAUDE.local.md` (nicht im Repo).

## Feste Regeln
- **Offline:** keine Netzabfragen, keine `INTERNET`-Berechtigung. Links öffnen den Browser.
- **Zwölf Sprachen:** jeder neue Text kommt in `res/values` (Englisch) und alle elf `values-xx`, neue Vorlagentexte auch in `TemplatesEn.kt` und `assets/templates/xx.txt`.
- **Lizenzen:** kein Code aus GPL- oder AGPL-Projekten; nur das Protokoll nachbauen.
- **Marken:** keine fremden Logos, nichts, was offiziell wirkt. Formulierung: „inoffizielle Open-Source-App für …“ (englisch „unofficial“).
- **Nie ins Repo oder in Ausgaben:** Keystore, Passwörter, `play-service-account.json`, `contact-email.txt`.
- **Signatur nie wechseln:** GitHub, Google Play und die APKs nutzen denselben Schlüssel, sonst sind keine Updates mehr möglich.
- Ungetestetes offen benennen, besonders bei Druckern. Simulierte Drucker ersetzen keinen echten.

## Bauen und testen
```bash
./gradlew testDebugUnitTest lintDebug lintRelease assembleRelease bundleRelease --continue --console=plain
./lint.sh       # Prüfung wie bei Google Play, vor jeder Veröffentlichung
```
- Gerätetests (`src/androidTest`) im Emulator: Systemsprache **Englisch** und 1080×1920, sonst schlagen sie fehl.
- Sind mehrere Geräte verbunden, `ANDROID_SERIAL` auf den Emulator setzen. Gradles `installDebug` und `connectedDebugAndroidTest` nehmen sonst jedes Gerät.
- Oberfläche immer auch als Screenshot ansehen, nicht nur testen.

## Stolperfallen
- Alles in Druckpunkten: 8 pro mm, quer zum Band höchstens 96 (12 mm), über 16 mm Etikettbreite 384 (48 mm), über 50 mm 576 (72 mm, M220 und DP30), über 80 mm 816 (102 mm, Versanddrucker). Breitere Etiketten haben unbedruckbare Streifen: `Doc.w`/`h` ist die Druckfläche, `Doc.paperW`/`paperH` das ganze Etikett. Bei `Doc.upright` liegt x quer zum Band.
- Detonger und Versanddrucker verbindet die App auch über klassisches Bluetooth (`Classic.kt`, `Found.classic`), wenn sie nicht über LE auftauchen. Ohne echtes Gerät geprüft.
- Detonger gibt es mit 203 und 300 dpi. Das Dokument bleibt bei 8 Punkten pro mm; erst `Renderer.raster(scale)` zeichnet in der Auflösung des Druckers (`Printer.head`).
- `Element.frame` ist die ungekippte Lage, `Element.box` der Umriss mit Kippung.
- `Element` hat viele Felder: in Tests benannte Argumente verwenden.
- Ein QR-Code muss ganz auf der Druckfläche liegen (`Layout.inside`), sonst ist er nicht lesbar.
- Druckerverkehr mitlesen (nur Diagnose, standardmäßig aus): `adb shell setprop log.tag.LabelDroid DEBUG`, dann `adb logcat -s LabelDroid`. Zeigt Dienste, gesendete und empfangene Pakete; enthält die Seriennummer des angeschlossenen Druckers.
- M110/M120/M220 geben Pakete einzeln frei wie die Versanddrucker (`Found.paced`, `Flow`); ohne das drucken sie nicht. Manche M110 drucken nur auf Originalrollen mit Chip und brechen sonst sofort ab (`Found.rollLock`, Meldung `print_rejected_roll`). Am echten M110 geprüft, die übrigen breiten Drucker nicht.

## Neue Version
1. `versionCode` und `versionName` in `app/build.gradle.kts` erhöhen, README und `docs/DEVELOPMENT.md` anpassen.
2. Unit-Tests, Gerätetests und `./lint.sh`.
3. Commit, dann `main` zu `origin` und `github` pushen.
4. Google Play (seit 1.13.1 öffentlich): `./publish-play.sh --app` lädt in den internen Test. Von dort in die Produktion übernimmt der Besitzer in der Play Console. Vorher die Release-Notizen in `app/src/main/play/release-notes` aktualisieren.
5. Store-Texte und Bilder: `app/src/main/play/listings`, Screenshots mit `tools/screenshots.sh` (Emulator), danach Grafiken mit `python tools/promo.py`, hochladen mit `./publish-play.sh --listing`. Bildzahlen meldet Play manchmal verzögert.
6. GitHub-Release nur auf Wunsch: Tag `vX.Y.Z` zu beiden Servern pushen. GitHub baut, signiert und **veröffentlicht sofort**; danach die Release-Notizen (Englisch) eintragen.

Der Hinweis der Play Console auf fehlende Debug-Symbole ist harmlos: Der einzige native Code ist `libandroidx.graphics.path.so` von Google, ohne Symbole ausgeliefert.
