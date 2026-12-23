"""Pfade und feste Werte. Der Datenordner kommt aus EINKAUFSLISTE_DATA_DIR (im Container: /data)."""

import os
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
DATA_DIR = Path(os.environ.get("EINKAUFSLISTE_DATA_DIR", ROOT / "data"))
WEB_DIR = ROOT / "web"

PAIRING_TTL_SECONDS = 300
PAIRING_MAX_ATTEMPTS = 5
LAST_SEEN_INTERVAL_SECONDS = 300
MAX_BODY_BYTES = 64 * 1024

# Anmeldung der Weboberfläche. „__Host-“: Der Browser nimmt das Cookie nur über HTTPS und nur von genau dieser Adresse.
SESSION_COOKIE = "__Host-einkaufsliste"
SESSION_COOKIE_SECONDS = 400 * 24 * 3600  # Obergrenze der Browser, wird bei jedem Öffnen verlängert

# Höchstens so viele Versuche je Minute, für alle Geräte zusammen (hinter dem Proxy haben alle dieselbe Adresse).
PAIR_ATTEMPTS_PER_MINUTE = 10
FAILED_LOGINS_PER_MINUTE = 60

# Logos der Läden. Zusammen bleiben die Zeiten unter den 15 Sekunden, die die Weboberfläche wartet.
LOGO_MAX_BYTES = 256 * 1024
LOGO_PAGE_BYTES = 512 * 1024
LOGO_MIN_PIXELS = 32
LOGO_MAX_PIXELS = 1024
LOGO_MAX_REDIRECTS = 4
LOGO_STEP_SECONDS = 4
LOGO_SITE_SECONDS = 8
LOGO_GOOGLE_SECONDS = 4
LOGO_FETCHES_PER_MINUTE = 10
