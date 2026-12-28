#!/bin/bash
# Veröffentlicht bei Google Play (Gradle Play Publisher). Braucht play-service-account.json im Projektordner; das Dienstkonto
# braucht in der Play Console Zugriff auf LabelDroid. Die App selbst muss dort einmal von Hand angelegt sein.
#   ./publish-play.sh --app            App-Bundle in den Track „internal“
#   ./publish-play.sh --app --release-status draft   solange die App in der Play Console noch ein Entwurf ist
#   ./publish-play.sh --listing        Texte und Bilder
#   ./publish-play.sh --listing --new  beim ersten Mal: erst alle Sprachen als Text anlegen, dann die Bilder
set -e; cd "$(dirname "$0")"
[ -f play-service-account.json ] || { echo "play-service-account.json fehlt"; exit 1; }
./lint.sh
case "$1" in
  --app) shift; ./gradlew :app:publishReleaseBundle "$@" ;;
  --listing)
    L=app/src/main/play/listings
    if [ "$2" = "--new" ]; then
      T=$(mktemp -d)
      restore() { for d in "$T"/*; do [ -d "$d" ] && mv "$d" "$L/$(basename "$d")/graphics"; done; rmdir "$T"; }
      trap restore EXIT
      for d in "$L"/*; do [ "$(basename "$d")" = en-US ] || mv "$d/graphics" "$T/$(basename "$d")"; done
      ./gradlew :app:publishReleaseListing --rerun
      trap - EXIT; restore
    fi
    ./gradlew :app:publishReleaseListing --rerun ;;
  *) sed -n '2,7p' "$0"; exit 1 ;;
esac
