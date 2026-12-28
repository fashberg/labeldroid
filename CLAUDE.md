# LabelDroid

Android-App (Kotlin, Jetpack Compose) zum Gestalten und Drucken von Etiketten auf Phomemo D30, NIIMBOT D-Serie und Nelko P21 (experimentell). Paket `de.ashberg.labeldroid`, sichtbarer Name „LabelDroid“, Dateien und Repo `labeldroid`. MIT-Lizenz, öffentlich auf GitHub.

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
- Alles in Druckpunkten: 8 pro mm, höchstens 96 (12 mm) hoch. Breitere Etiketten haben unbedruckbare Streifen: `Doc.h` ist die Druckhöhe, `Doc.tapeDots` das ganze Etikett.
- `Element.frame` ist die ungekippte Lage, `Element.box` der Umriss mit Kippung.
- `Element` hat viele Felder: in Tests benannte Argumente verwenden.
- Ein QR-Code muss ganz auf der Druckfläche liegen (`Layout.inside`), sonst ist er nicht lesbar.

## Neue Version
1. `versionCode` und `versionName` in `app/build.gradle.kts` erhöhen, README und `docs/DEVELOPMENT.md` anpassen.
2. Unit-Tests, Gerätetests und `./lint.sh`.
3. Commit, dann `main` zu `origin` und `github` pushen.
4. Google Play (seit 1.13.1 öffentlich): `./publish-play.sh --app` lädt in den internen Test. Von dort in die Produktion übernimmt der Besitzer in der Play Console. Vorher die Release-Notizen in `app/src/main/play/release-notes` aktualisieren.
5. Store-Texte und Bilder: `app/src/main/play/listings`, Grafiken mit `python tools/promo.py`, hochladen mit `./publish-play.sh --listing`. Bildzahlen meldet Play manchmal verzögert.
6. GitHub-Release nur auf Wunsch: Tag `vX.Y.Z` zu beiden Servern pushen. GitHub baut, signiert und **veröffentlicht sofort**; danach die Release-Notizen (Englisch) eintragen.

Der Hinweis der Play Console auf fehlende Debug-Symbole ist harmlos: Der einzige native Code ist `libandroidx.graphics.path.so` von Google, ohne Symbole ausgeliefert.
