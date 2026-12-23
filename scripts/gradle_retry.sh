#!/usr/bin/env bash
# Gradle für die Release-Läufe: scripts/gradle_retry.sh <Argumente für gradle>
# Diese Läufe laden alle Bibliotheken frisch. Scheitert ein Download (z. B. 429 „Too Many Requests“), folgen nach einer
# Pause bis zu zwei weitere Versuche. Andere Fehler, etwa fehlgeschlagene Tests, brechen sofort ab.
set -uo pipefail

log="$(mktemp)"
trap 'rm -f "$log"' EXIT

for pause in ${GRADLE_RETRY_PAUSES:-60 180} ende; do
  gradle "$@" 2>&1 | tee "$log"
  code=${PIPESTATUS[0]}
  if [ "$code" = 0 ] || [ "$pause" = ende ]; then exit "$code"; fi
  grep -qE "Could not (GET|HEAD) '|status code (429|5[0-9][0-9])|Connection reset|timed out" "$log" || exit "$code"
  echo "::warning::Download fehlgeschlagen, neuer Versuch in ${pause} Sekunden"
  sleep "$pause"
done
