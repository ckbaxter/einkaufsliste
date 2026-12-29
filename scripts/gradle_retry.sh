#!/usr/bin/env bash
# Gradle für die Release-Läufe: scripts/gradle_retry.sh <Argumente für gradlew>
# Diese Läufe laden alles frisch, auch Gradle selbst. Scheitert ein Download (z. B. 429 „Too Many Requests“), folgen nach
# einer Pause bis zu zwei weitere Versuche. Andere Fehler, etwa fehlgeschlagene Tests, brechen sofort ab.
set -uo pipefail

gradlew="$(dirname "$0")/../android/gradlew"
log="$(mktemp)"
trap 'rm -f "$log"' EXIT

for pause in ${GRADLE_RETRY_PAUSES:-60 180} ende; do
  "$gradlew" "$@" 2>&1 | tee "$log"
  code=${PIPESTATUS[0]}
  if [ "$code" = 0 ] || [ "$pause" = ende ]; then exit "$code"; fi
  grep -qE "Could not (GET|HEAD) '|(status code|HTTP response code:) (429|5[0-9][0-9])|Connection reset|timed out" "$log" || exit "$code"
  echo "::warning::Download fehlgeschlagen, neuer Versuch in ${pause} Sekunden"
  sleep "$pause"
done
