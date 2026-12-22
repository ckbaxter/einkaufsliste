#!/usr/bin/env bash
# Starttest für ein lokal gebautes Image: scripts/smoke_test.sh <image>
# Startet den Container ohne veröffentlichten Port, mit denselben Einschränkungen wie in docker-compose.yml.
# Geprüft werden der Start, der Kopplungsbefehl, die Weboberfläche und das zügige Beenden.
set -euo pipefail

IMAGE=${1:?Aufruf: smoke_test.sh <image>}
NAME="einkaufsliste-smoke-$$"

trap 'docker rm -f -v "$NAME" >/dev/null 2>&1 || true' EXIT

docker run -d --name "$NAME" --read-only --tmpfs /tmp --cap-drop ALL --security-opt no-new-privileges:true \
  --memory 256m --pids-limit 100 "$IMAGE" >/dev/null

for _ in $(seq 1 30); do
  if docker exec "$NAME" python -c "import urllib.request; urllib.request.urlopen('http://127.0.0.1:8080/api/v1/health', timeout=4)" 2>/dev/null; then
    docker exec "$NAME" python -m einkaufsliste.cli new-code >/dev/null
    docker exec "$NAME" python -c "import urllib.request; urllib.request.urlopen('http://127.0.0.1:8080/app.js', timeout=4)"
    docker stop --time 10 "$NAME" >/dev/null
    code="$(docker inspect -f '{{.State.ExitCode}}' "$NAME")"
    if [ "$code" = 137 ]; then
      echo "✗ Starttest fehlgeschlagen: Der Server musste hart beendet werden"
      exit 1
    fi
    echo "✓ Starttest bestanden"
    exit 0
  fi
  sleep 2
done

echo "✗ Starttest fehlgeschlagen: /api/v1/health antwortet nicht"
docker logs "$NAME" || true
exit 1
