"""Gerätekopplung und Token-Prüfung. Keine Benutzerkonten: jedes Gerät hat einen eigenen Token.

Handys: Auf dem Server oder einem gekoppelten Handy entsteht ein sechsstelliger Code, gültig 5 Minuten. Das neue
Gerät sendet ihn an POST /devices/pair und bekommt den Token.
Weboberfläche: koppelt genauso über POST /session. Der Token kommt dort als HttpOnly-Cookie, kein Skript kann ihn lesen.
Frostock: `python -m einkaufsliste.cli new-service-token Frostock` gibt einen Token mit der Rolle „service“ aus. Er
darf nur Listen lesen und Artikel anlegen.

Token werden nur einmal ausgegeben und als SHA-256-Hash gespeichert. Sie laufen nicht ab, lassen sich aber von jedem
gekoppelten Handy aus sperren.
"""

from __future__ import annotations

import datetime as dt
import hashlib
import secrets
import sqlite3
import threading
import time
import uuid
from collections import deque
from collections.abc import Mapping

from . import config
from .db import Database
from .errors import ApiError


def _now() -> dt.datetime:
    return dt.datetime.now(dt.timezone.utc)


def _iso(value: dt.datetime) -> str:
    return value.strftime("%Y-%m-%dT%H:%M:%SZ")


def _hash(value: str) -> str:
    return hashlib.sha256(value.encode("utf-8")).hexdigest()


class RateLimit:
    """Höchstens `limit` Ereignisse in 60 Sekunden."""

    def __init__(self, limit: int):
        self.limit = limit
        self._times: deque[float] = deque()
        self._lock = threading.Lock()

    def hit(self) -> None:
        with self._lock:
            t = time.monotonic()
            while self._times and t - self._times[0] >= 60:
                self._times.popleft()
            if len(self._times) >= self.limit:
                raise ApiError(429, "too_many_requests", "Zu viele Versuche. Bitte in einer Minute noch einmal.")
            self._times.append(t)


def create_pairing_code(db: Database) -> dict:
    code = f"{secrets.randbelow(1_000_000):06d}"
    expires = _iso(_now() + dt.timedelta(seconds=config.PAIRING_TTL_SECONDS))
    with db.tx() as conn:
        conn.execute("DELETE FROM pairing_code")  # immer nur ein gültiger Code gleichzeitig
        conn.execute("INSERT INTO pairing_code (code_hash, expires_at) VALUES (?, ?)", (_hash(code), expires))
    return {"code": code, "expiresAt": expires}


def _add_device(conn: sqlite3.Connection, name: str, role: str) -> dict:
    token = secrets.token_urlsafe(32)
    device_id = str(uuid.uuid4())
    conn.execute("INSERT INTO device (id, name, role, token_hash, created_at) VALUES (?, ?, ?, ?, ?)",
                 (device_id, name, role, _hash(token), _iso(_now())))
    return {"token": token, "deviceId": device_id}


def pair_device(db: Database, code: str, name: str) -> dict:
    # Fehler werden erst nach dem Commit geworfen, sonst würde der Fehlversuch-Zähler zurückgerollt.
    device = None
    message = "Der Kopplungscode stimmt nicht."
    with db.tx() as conn:
        row = conn.execute("SELECT * FROM pairing_code WHERE used = 0").fetchone()
        if row is None or row["expires_at"] < _iso(_now()):
            message = "Der Kopplungscode ist abgelaufen oder schon verbraucht."
        elif not secrets.compare_digest(row["code_hash"], _hash(code)):
            attempts = row["attempts"] + 1
            conn.execute("UPDATE pairing_code SET attempts = ?, used = ?",
                         (attempts, int(attempts >= config.PAIRING_MAX_ATTEMPTS)))
        else:
            conn.execute("UPDATE pairing_code SET used = 1")
            device = _add_device(conn, name, "app")
    if device is None:
        raise ApiError(400, "code_invalid", message)
    return device


def create_service_token(db: Database, name: str) -> dict:
    with db.tx() as conn:
        return _add_device(conn, name, "service")


def bearer_token(header: str | None) -> str | None:
    header = header or ""
    return header[7:].strip() if header.lower().startswith("bearer ") else None


def is_same_origin(headers: Mapping[str, str]) -> bool:
    """Ob ein Browser die Anfrage von unserer eigenen Seite aus gestellt hat (Schutz vor CSRF).

    Sec-Fetch-Site setzt der Browser selbst, Skripte können es nicht fälschen. Ältere Browser ohne diese Angabe werden
    am Origin erkannt.
    """
    site = headers.get("sec-fetch-site")
    if site is not None:
        return site == "same-origin"
    origin = headers.get("origin") or ""
    return "://" in origin and origin.split("://", 1)[1] == headers.get("host")


def authenticate(db: Database, token: str | None) -> dict:
    """Gibt das Gerät zurück oder wirft unauthorized."""
    if not token:
        raise ApiError(401, "unauthorized", "Es fehlt die Anmeldung.")
    with db.read() as conn:
        row = conn.execute("SELECT * FROM device WHERE token_hash = ? AND revoked_at IS NULL",
                           (_hash(token),)).fetchone()
    if row is None:
        raise ApiError(401, "unauthorized", "Die Anmeldung ist ungültig.")
    return dict(row)


def touch_device(db: Database, device: dict) -> None:
    """„Zuletzt aktiv“ merken, aber nicht bei jeder Anfrage schreiben."""
    limit = _iso(_now() - dt.timedelta(seconds=config.LAST_SEEN_INTERVAL_SECONDS))
    if device["last_seen_at"] is not None and device["last_seen_at"] > limit:
        return
    with db.tx() as conn:
        conn.execute("UPDATE device SET last_seen_at = ? WHERE id = ?", (_iso(_now()), device["id"]))


def is_active(db: Database, device_id: str) -> bool:
    with db.read() as conn:
        return conn.execute("SELECT 1 FROM device WHERE id = ? AND revoked_at IS NULL",
                            (device_id,)).fetchone() is not None


def list_devices(db: Database, current_id: str) -> list[dict]:
    with db.read() as conn:
        rows = conn.execute("SELECT * FROM device WHERE revoked_at IS NULL ORDER BY created_at").fetchall()
    return [{"id": r["id"], "name": r["name"], "role": r["role"], "createdAt": r["created_at"],
             "lastSeenAt": r["last_seen_at"], "current": r["id"] == current_id} for r in rows]


def revoke_device(db: Database, device_id: str) -> None:
    with db.tx() as conn:
        done = conn.execute("UPDATE device SET revoked_at = ? WHERE id = ? AND revoked_at IS NULL",
                            (_iso(_now()), device_id))
        if done.rowcount == 0:
            raise ApiError(404, "not_found", "Das Gerät wurde nicht gefunden.")


def has_app_device(db: Database) -> bool:
    with db.read() as conn:
        return conn.execute("SELECT 1 FROM device WHERE role = 'app' AND revoked_at IS NULL").fetchone() is not None
