"""SQLite: Schema, Transaktionen und die globale Änderungsnummer (seq).

Eine Verbindung für den ganzen Prozess, Zugriffe laufen über ein Lock. Schreibende Vorgänge laufen in einer
Transaktion (db.tx), lesende in db.read. Verschachtelte Transaktionen gibt es nicht.
"""

from __future__ import annotations

import datetime as dt
import json
import secrets
import sqlite3
import threading
import uuid
from contextlib import contextmanager
from pathlib import Path
from typing import Any, Iterator

# version: steigt bei jeder Änderung des Datensatzes. seq: globale Änderungsnummer für den Abgleich.
_COMMON = """
    version INTEGER NOT NULL,
    seq INTEGER NOT NULL,
    updated_at TEXT NOT NULL,
    deleted_at TEXT
"""

SCHEMA = f"""
CREATE TABLE IF NOT EXISTS meta (key TEXT PRIMARY KEY, value TEXT NOT NULL);

CREATE TABLE IF NOT EXISTS category (
    id TEXT PRIMARY KEY,
    name TEXT NOT NULL,
    icon TEXT NOT NULL,
    color TEXT NOT NULL,
    parent_id TEXT REFERENCES category(id),
    sort_order INTEGER NOT NULL DEFAULT 0,
    keywords TEXT NOT NULL DEFAULT '[]',
    fallback INTEGER NOT NULL DEFAULT 0,
    {_COMMON}
);

CREATE TABLE IF NOT EXISTS store (
    id TEXT PRIMARY KEY,
    name TEXT NOT NULL,
    color TEXT NOT NULL,
    sort_order INTEGER NOT NULL DEFAULT 0,
    category_order TEXT NOT NULL DEFAULT '[]',
    website TEXT,
    logo TEXT,
    {_COMMON}
);

CREATE TABLE IF NOT EXISTS store_logo (
    store_id TEXT PRIMARY KEY REFERENCES store(id),
    type TEXT NOT NULL,
    data BLOB NOT NULL
);

CREATE TABLE IF NOT EXISTS product (
    id TEXT PRIMARY KEY,
    name TEXT NOT NULL,
    name_key TEXT NOT NULL,
    category_id TEXT NOT NULL REFERENCES category(id),
    {_COMMON}
);
CREATE UNIQUE INDEX IF NOT EXISTS product_name ON product (name_key) WHERE deleted_at IS NULL;

CREATE TABLE IF NOT EXISTS item (
    id TEXT PRIMARY KEY,
    store_id TEXT NOT NULL REFERENCES store(id),
    product_id TEXT NOT NULL REFERENCES product(id),
    quantity TEXT,
    note TEXT,
    offer TEXT,
    price TEXT,
    missed TEXT,
    done INTEGER NOT NULL DEFAULT 0,
    done_at TEXT,
    done_version INTEGER NOT NULL DEFAULT 1,
    {_COMMON}
);
CREATE UNIQUE INDEX IF NOT EXISTS item_product ON item (store_id, product_id) WHERE deleted_at IS NULL;

CREATE TABLE IF NOT EXISTS device (
    id TEXT PRIMARY KEY,
    name TEXT NOT NULL,
    role TEXT NOT NULL CHECK (role IN ('app', 'service')),
    token_hash TEXT NOT NULL UNIQUE,
    created_at TEXT NOT NULL,
    last_seen_at TEXT,
    revoked_at TEXT
);

CREATE TABLE IF NOT EXISTS pairing_code (
    code_hash TEXT PRIMARY KEY,
    expires_at TEXT NOT NULL,
    attempts INTEGER NOT NULL DEFAULT 0,
    used INTEGER NOT NULL DEFAULT 0
);
"""

SCHEMA_VERSION = 1

# Später dazugekommene Spalten. Ältere Server-Versionen kommen damit zurecht, deshalb bleibt SCHEMA_VERSION gleich und
# man kann weiterhin auf die vorige Version zurück.
ADDED_COLUMNS = {"store": {"website": "TEXT", "logo": "TEXT"}, "item": {"offer": "TEXT", "price": "TEXT", "missed": "TEXT"}}
DEFAULT_CATEGORIES = Path(__file__).with_name("default_categories.json")


def now() -> str:
    return dt.datetime.now(dt.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


def bump_seq(conn: sqlite3.Connection) -> int:
    row = conn.execute("UPDATE meta SET value = CAST(value AS INTEGER) + 1 WHERE key = 'seq' RETURNING value").fetchone()
    return int(row[0])


def insert(conn: sqlite3.Connection, table: str, values: dict[str, Any]) -> sqlite3.Row:
    row = {"id": str(uuid.uuid4()), **values, "version": 1, "seq": bump_seq(conn), "updated_at": now(),
           "deleted_at": None}
    marks = ", ".join("?" for _ in row)
    conn.execute(f"INSERT INTO {table} ({', '.join(row)}) VALUES ({marks})", list(row.values()))
    return conn.execute(f"SELECT * FROM {table} WHERE id = ?", (row["id"],)).fetchone()


def _seed_categories(conn: sqlite3.Connection) -> None:
    """Standardkategorien, genau einmal beim ersten Start einer Datenbank."""
    if conn.execute("SELECT 1 FROM meta WHERE key = 'categories_seeded'").fetchone():
        return

    def add(data: dict, parent_id: str | None, order: int) -> str:
        return insert(conn, "category", {
            "name": data["name"], "icon": data["icon"], "color": data["color"], "parent_id": parent_id,
            "sort_order": order, "keywords": json.dumps(data["keywords"], ensure_ascii=False),
            "fallback": int(data.get("fallback", False)),
        })["id"]

    for order, main in enumerate(json.loads(DEFAULT_CATEGORIES.read_text(encoding="utf-8"))):
        parent = add(main, None, order)
        for sub_order, sub in enumerate(main.get("children", [])):
            add(sub, parent, sub_order)
    conn.execute("INSERT INTO meta (key, value) VALUES ('categories_seeded', '1')")


class Database:
    def __init__(self, path: Path):
        path.parent.mkdir(parents=True, exist_ok=True)
        self.path = path
        self.lock = threading.RLock()
        self.conn = sqlite3.connect(path, check_same_thread=False, isolation_level=None)
        self.conn.row_factory = sqlite3.Row
        self.conn.execute("PRAGMA foreign_keys = ON")
        self.conn.execute("PRAGMA journal_mode = WAL")
        found = self.conn.execute("PRAGMA user_version").fetchone()[0]
        if found > SCHEMA_VERSION:
            raise RuntimeError(f"Die Datenbank stammt von einer neueren Server-Version (Schema {found}).")
        self.conn.executescript(SCHEMA)
        for table, columns in ADDED_COLUMNS.items():
            present = {row["name"] for row in self.conn.execute(f"PRAGMA table_info({table})")}
            for name, kind in columns.items():
                if name not in present:
                    self.conn.execute(f"ALTER TABLE {table} ADD COLUMN {name} {kind}")
        self.conn.execute(f"PRAGMA user_version = {SCHEMA_VERSION}")
        with self.tx() as conn:
            conn.execute("INSERT OR IGNORE INTO meta (key, value) VALUES ('seq', '0')")
            conn.execute("INSERT OR IGNORE INTO meta (key, value) VALUES ('epoch', ?)", (secrets.token_hex(8),))
            _seed_categories(conn)

    @contextmanager
    def tx(self) -> Iterator[sqlite3.Connection]:
        with self.lock:
            self.conn.execute("BEGIN IMMEDIATE")
            try:
                yield self.conn
            except BaseException:
                self.conn.execute("ROLLBACK")
                raise
            else:
                self.conn.execute("COMMIT")

    @contextmanager
    def read(self) -> Iterator[sqlite3.Connection]:
        with self.lock:
            yield self.conn

    def current_seq(self) -> int:
        with self.lock:
            return int(self.conn.execute("SELECT value FROM meta WHERE key = 'seq'").fetchone()[0])
