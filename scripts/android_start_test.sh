#!/usr/bin/env bash
# Starttest für eine gebaute APK im laufenden Emulator: scripts/android_start_test.sh <apk>
# Installiert die App, öffnet sie und wartet auf die Kopplungsseite. Ein Absturz bricht den Test ab.
set -euo pipefail

APK=${1:?Aufruf: android_start_test.sh <apk>}
APP=de.ckbaxter.einkaufsliste
EXPECTED="Einkaufsliste einrichten"

fail() {
  echo "✗ Starttest fehlgeschlagen: $1"
  adb logcat -d -b crash | tail -n 60 || true
  adb exec-out screencap -p > start.png || true
  exit 1
}

# Seitenverhältnis eines Handys (411 x 914 dp) mit wenigen Pixeln, weil der Emulator ohne Grafikkarte rechnet
adb shell wm size 540x1200
adb shell wm density 210
# Direkt nach dem Start ist der Emulator überlastet. Meldungen über andere, hängende Programme würden die App verdecken.
adb shell settings put global hide_error_dialogs 1

adb install -r "$APK"
adb logcat -b all -c || true
adb shell am start -W -n "$APP/.MainActivity"

shown=0
for _ in $(seq 1 60); do
  if adb logcat -d -b crash | grep -q "Process: $APP"; then fail "Die App ist abgestürzt"; fi
  if adb shell uiautomator dump /data/local/tmp/ui.xml >/dev/null 2>&1 \
    && adb shell cat /data/local/tmp/ui.xml | grep -q "$EXPECTED"; then
    shown=1
    break
  fi
  sleep 2
done
[ "$shown" = 1 ] || fail "Die Seite „$EXPECTED“ erscheint nicht"

# Läuft die App nach ein paar Sekunden noch?
sleep 5
adb shell pidof "$APP" >/dev/null || fail "Die App läuft nicht mehr"
adb logcat -d -b crash | grep -q "Process: $APP" && fail "Die App ist abgestürzt"

adb exec-out screencap -p > start.png
echo "✓ Starttest bestanden"
