"""Einkaufsliste-Server: API, Datenhaltung in SQLite und Kopplung der Geräte."""

import os
from pathlib import Path


def _version() -> str:
    env = os.environ.get("EINKAUFSLISTE_VERSION")
    if env:
        return env
    for candidate in (Path(__file__).resolve().parents[2] / "VERSION", Path("/srv/VERSION")):
        if candidate.is_file():
            return candidate.read_text(encoding="utf-8").strip()
    return "dev"


__version__ = _version()
