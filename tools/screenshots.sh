#!/bin/bash
# Screenshots und Etikettenbilder für Google Play, im Emulator (1080×1920) mit Debug- und Test-APK. ANDROID_SERIAL muss gesetzt sein.
#   tools/screenshots.sh [en-US de-DE …]   danach: python tools/promo.py
set -e; cd "$(dirname "$0")/.."; export MSYS_NO_PATHCONV=1
[[ "$ANDROID_SERIAL" == emulator-* ]] || { echo "ANDROID_SERIAL auf den Emulator setzen"; exit 1; }
P=de.ashberg.labeldroid; L=app/src/main/play/listings
for loc in ${@:-$(ls $L)}; do
  adb shell cmd locale set-app-locales $P --user 0 --locales "${loc/no-NO/nb-NO}" </dev/null
  out=$(adb shell am instrument -w -e promo yes -e class $P.PromoTest $P.test/androidx.test.runner.AndroidJUnitRunner </dev/null)
  echo "$out" | grep -q "^OK" || { echo "$loc: $out" | head -8; exit 1; }
  mkdir -p $L/$loc/graphics/phone-screenshots build/promo/$loc
  for i in 1 2 3 4 5 6; do adb exec-out run-as $P cat files/promo/$i.png </dev/null > $L/$loc/graphics/phone-screenshots/$i.png; done
  for n in jam cable jar stock round ship; do adb exec-out run-as $P cat files/promo/label_$n.png </dev/null > build/promo/$loc/$n.png; done
  echo "$loc"
done
adb shell cmd locale set-app-locales $P --user 0 --locales "" </dev/null
