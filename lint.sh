#!/bin/bash
# Prüfung vor jeder Veröffentlichung, so wie Google Play es tut:
#   1. Android Lint, volle Prüfung des Release-Builds (Fehler brechen ab), dazu die Unit-Tests
#   2. targetSdk gegen die Mindestanforderung von Play und 16-KB-Speicherseiten im App-Bundle
#   3. Barrierefreiheit wie im Pre-Launch-Bericht (AccessibilityTest), falls ein Gerät oder Emulator verbunden ist.
#      Das Gerät braucht englische Sprache; eine dort installierte Release-Version muss vorher weg (andere Signatur).
set -e; cd "$(dirname "$0")"
PLAY_MIN_TARGET=36   # neue Apps und Updates seit 31.08.2026; jährlich prüfen
echo "== 1/3 Android Lint und Unit-Tests"
./gradlew -q testDebugUnitTest lintRelease bundleRelease
grep -E ": (Error|Warning):" app/build/reports/lint-results-release.txt | sed -E 's/.*\[([A-Za-z0-9]+).*\]$/\1/' | sort | uniq -c || true
tail -1 app/build/reports/lint-results-release.txt
echo "== 2/3 Vorgaben von Google Play"
T=$(sed -n 's/.*targetSdk = \([0-9]*\).*/\1/p' app/build.gradle.kts)
[ "$T" -ge "$PLAY_MIN_TARGET" ] && echo "targetSdk $T ok" || { echo "targetSdk $T < $PLAY_MIN_TARGET, Play lehnt ab"; exit 1; }
python - app/build/outputs/bundle/release/app-release.aab <<'P'
import struct,sys,zipfile
z=zipfile.ZipFile(sys.argv[1]); bad=[]; n=0
for f in z.namelist():
    if not f.endswith('.so') or not ('/arm64-v8a/' in f or '/x86_64/' in f): continue
    d=z.read(f); n+=1; off,=struct.unpack_from('<Q',d,32); size,num=struct.unpack_from('<HH',d,54)
    for i in range(num):
        if struct.unpack_from('<I',d,off+i*size)[0]==1 and struct.unpack_from('<Q',d,off+i*size+48)[0]<16384: bad.append(f); break
print(f'16-KB-Seiten: {n} Bibliotheken,', 'FEHLER '+' '.join(bad) if bad else 'ok'); sys.exit(bool(bad))
P
echo "== 3/3 Barrierefreiheit"
if adb get-state >/dev/null 2>&1; then
  ./gradlew -q installDebug installDebugAndroidTest
  adb shell am instrument -w -e class de.ashberg.labeldroid.AccessibilityTest de.ashberg.labeldroid.test/androidx.test.runner.AndroidJUnitRunner | tee /tmp/labeldroid-a11y.txt | grep -E 'ERROR|^OK|Failures' || true
  grep -q '^OK' /tmp/labeldroid-a11y.txt || exit 1
else echo "übersprungen: genau ein Gerät oder Emulator muss verbunden sein"; fi
echo "Prüfung bestanden"
