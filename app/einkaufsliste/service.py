"""Geschäftslogik: Läden, Kategorien, Artikel, Einträge, Abgleich und Export.

Jede schreibende Funktion läuft in genau einer Transaktion. Jede Änderung bekommt eine neue seq-Nummer, Löschungen
bleiben als Tombstone (deleted_at gesetzt). Ändern oder Löschen mit veralteter version antwortet mit version_conflict.

Begriffe: Ein „Artikel“ (product) ist die Sache selbst, z. B. Butter, mit ihrer Kategorie. Ein „Eintrag“ (item) ist
ein Artikel auf der Liste eines Ladens. Je Laden gibt es höchstens einen Eintrag pro Artikel. Abgehakte Einträge
bleiben für „Zuletzt abgehakt“ stehen und werden beim nächsten Hinzufügen wieder geöffnet.
"""

from __future__ import annotations

import hashlib
import json
import sqlite3
from typing import Any

from .db import Database, bump_seq, insert, now
from .errors import ApiError
from .names import clean, name_key, suggest


def _live(conn: sqlite3.Connection, table: str, row_id: str) -> sqlite3.Row:
    row = conn.execute(f"SELECT * FROM {table} WHERE id = ? AND deleted_at IS NULL", (row_id,)).fetchone()
    if row is None:
        raise ApiError(404, "not_found", "Der Eintrag wurde nicht gefunden.")
    return row


def _all(conn: sqlite3.Connection, table: str, where: str = "deleted_at IS NULL", params: tuple = ()) -> list:
    return conn.execute(f"SELECT * FROM {table} WHERE {where} ORDER BY seq", params).fetchall()


def _checked(conn: sqlite3.Connection, table: str, row_id: str, version: int) -> sqlite3.Row:
    row = _live(conn, table, row_id)
    if version != row["version"]:
        raise ApiError(409, "version_conflict", "Der Eintrag wurde inzwischen geändert.", current=OUT[table](row))
    return row


def _write(conn: sqlite3.Connection, table: str, row: sqlite3.Row, changes: dict[str, Any]) -> sqlite3.Row:
    values = {**changes, "version": row["version"] + 1, "seq": bump_seq(conn), "updated_at": now()}
    sets = ", ".join(f"{col} = ?" for col in values)
    conn.execute(f"UPDATE {table} SET {sets} WHERE id = ?", [*values.values(), row["id"]])
    return conn.execute(f"SELECT * FROM {table} WHERE id = ?", (row["id"],)).fetchone()


def _tombstone(conn: sqlite3.Connection, table: str, row: sqlite3.Row) -> None:
    _write(conn, table, row, {"deleted_at": now()})


# ---------- Serialisierung ----------

def _common(row: sqlite3.Row, extra: dict) -> dict:
    return {"id": row["id"], **extra, "version": row["version"], "seq": row["seq"], "updatedAt": row["updated_at"],
            "deletedAt": row["deleted_at"]}


def _store_out(row: sqlite3.Row) -> dict:
    return _common(row, {"name": row["name"], "color": row["color"], "sortOrder": row["sort_order"],
                         "categoryOrder": json.loads(row["category_order"]), "website": row["website"],
                         "logo": row["logo"]})


def _category_out(row: sqlite3.Row) -> dict:
    return _common(row, {"name": row["name"], "icon": row["icon"], "color": row["color"],
                         "parentId": row["parent_id"], "sortOrder": row["sort_order"],
                         "keywords": json.loads(row["keywords"]), "fallback": bool(row["fallback"])})


def _product_out(row: sqlite3.Row) -> dict:
    return _common(row, {"name": row["name"], "categoryId": row["category_id"]})


def _item_out(row: sqlite3.Row) -> dict:
    return _common(row, {"storeId": row["store_id"], "productId": row["product_id"], "quantity": row["quantity"],
                         "note": row["note"], "offer": row["offer"], "price": row["price"], "missed": row["missed"],
                         "done": bool(row["done"]), "doneAt": row["done_at"]})


OUT = {"store": _store_out, "category": _category_out, "product": _product_out, "item": _item_out}


# ---------- Läden ----------

def list_store_names(db: Database) -> list[dict]:
    """Nur Name und ID, für die Auswahl in Frostock."""
    with db.read() as conn:
        rows = conn.execute("SELECT id, name FROM store WHERE deleted_at IS NULL ORDER BY sort_order, name").fetchall()
        return [dict(r) for r in rows]


def create_store(db: Database, data: dict) -> dict:
    with db.tx() as conn:
        return _store_out(insert(conn, "store", data))


def update_store(db: Database, store_id: str, version: int, changes: dict) -> dict:
    with db.tx() as conn:
        row = _checked(conn, "store", store_id, version)
        if "category_order" in changes:
            order = changes["category_order"]
            known = {c["id"] for c in _all(conn, "category", "deleted_at IS NULL AND parent_id IS NULL")}
            if len(set(order)) != len(order) or not set(order) <= known:
                raise ApiError(422, "validation_error", "Die Gangfolge enthält unbekannte oder doppelte Kategorien.",
                               fields=["categoryOrder"])
            changes["category_order"] = json.dumps(order)
        return _store_out(_write(conn, "store", row, changes))


def delete_store(db: Database, store_id: str, version: int) -> None:
    with db.tx() as conn:
        row = _checked(conn, "store", store_id, version)
        for item in _all(conn, "item", "store_id = ? AND deleted_at IS NULL", (store_id,)):
            _tombstone(conn, "item", item)
        conn.execute("DELETE FROM store_logo WHERE store_id = ?", (store_id,))
        _tombstone(conn, "store", row)


def check_store(db: Database, store_id: str) -> None:
    with db.read() as conn:
        _live(conn, "store", store_id)


def get_logo(db: Database, store_id: str) -> tuple[bytes, str]:
    with db.read() as conn:
        row = conn.execute("SELECT data, type FROM store_logo WHERE store_id = ?", (store_id,)).fetchone()
        if row is None:
            raise ApiError(404, "not_found", "Der Laden hat kein Logo.")
        return row["data"], row["type"]


def set_logo(db: Database, store_id: str, data: bytes, kind: str, website: str | None = None) -> dict:
    """Logo speichern. store.logo ist die Prüfsumme, daran erkennen die Geräte ein neues Bild."""
    with db.tx() as conn:
        row = _live(conn, "store", store_id)
        conn.execute("INSERT OR REPLACE INTO store_logo (store_id, type, data) VALUES (?, ?, ?)", (store_id, kind, data))
        changes = {"logo": hashlib.sha256(data).hexdigest()[:32], "website": website}
        return _store_out(_write(conn, "store", row, changes))


def delete_logo(db: Database, store_id: str) -> dict:
    with db.tx() as conn:
        row = _live(conn, "store", store_id)
        conn.execute("DELETE FROM store_logo WHERE store_id = ?", (store_id,))
        return _store_out(_write(conn, "store", row, {"logo": None, "website": None}))


def clear_done(db: Database, store_id: str) -> None:
    with db.tx() as conn:
        _live(conn, "store", store_id)
        for item in _all(conn, "item", "store_id = ? AND done = 1 AND deleted_at IS NULL", (store_id,)):
            _tombstone(conn, "item", item)


# ---------- Kategorien ----------

def create_category(db: Database, data: dict) -> dict:
    with db.tx() as conn:
        if data["parent_id"] is not None:
            parent = conn.execute("SELECT * FROM category WHERE id = ? AND deleted_at IS NULL",
                                  (data["parent_id"],)).fetchone()
            if parent is None or parent["parent_id"] is not None or parent["fallback"]:
                raise ApiError(422, "validation_error", "Unterkategorien gibt es nur unter einer Hauptkategorie.",
                               fields=["parentId"])
        return _category_out(insert(conn, "category", data))


def update_category(db: Database, cat_id: str, version: int, changes: dict) -> dict:
    with db.tx() as conn:
        return _category_out(_write(conn, "category", _checked(conn, "category", cat_id, version), changes))


def delete_category(db: Database, cat_id: str, version: int) -> None:
    """Artikel der Kategorie wandern zur Hauptkategorie, sonst zur Auffangkategorie („Sonstiges“)."""
    with db.tx() as conn:
        row = _checked(conn, "category", cat_id, version)
        if row["fallback"]:
            raise ApiError(409, "in_use", "Diese Kategorie nimmt alles ohne Zuordnung auf und bleibt bestehen.")
        if _all(conn, "category", "parent_id = ? AND deleted_at IS NULL", (cat_id,)):
            raise ApiError(409, "in_use", "Die Kategorie hat noch Unterkategorien. Erst diese löschen.")
        target = row["parent_id"] or _fallback(conn)
        for product in _all(conn, "product", "category_id = ? AND deleted_at IS NULL", (cat_id,)):
            _write(conn, "product", product, {"category_id": target})
        _tombstone(conn, "category", row)


def _fallback(conn: sqlite3.Connection) -> str:
    return conn.execute("SELECT id FROM category WHERE fallback = 1 AND deleted_at IS NULL").fetchone()["id"]


def _check_category(conn: sqlite3.Connection, cat_id: str) -> None:
    if conn.execute("SELECT 1 FROM category WHERE id = ? AND deleted_at IS NULL", (cat_id,)).fetchone() is None:
        raise ApiError(422, "validation_error", "Die Kategorie gibt es nicht.", fields=["categoryId"])


# ---------- Artikel ----------

def _product(conn: sqlite3.Connection, name: str, category_id: str | None, default: str | None = None) -> sqlite3.Row:
    """Artikel zum Namen holen oder anlegen. Eine ausdrücklich gewählte Kategorie wird am Artikel gemerkt.

    default: Kategorie für einen neuen Artikel, wenn die Stichwörter nichts ergeben.
    """
    if category_id is not None:
        _check_category(conn, category_id)
    row = conn.execute("SELECT * FROM product WHERE name_key = ? AND deleted_at IS NULL", (name_key(name),)).fetchone()
    if row is not None:
        if category_id is not None and category_id != row["category_id"]:
            row = _write(conn, "product", row, {"category_id": category_id})
        return row
    if category_id is None:
        keywords = [(c["id"], json.loads(c["keywords"])) for c in conn.execute(
            "SELECT id, keywords FROM category WHERE deleted_at IS NULL ORDER BY parent_id IS NOT NULL, sort_order, id")]
        category_id = suggest(name, keywords) or default or _fallback(conn)
    return insert(conn, "product", {"name": clean(name), "name_key": name_key(name), "category_id": category_id})


def update_product(db: Database, product_id: str, version: int, category_id: str) -> dict:
    """Kategorie eines bekannten Artikels ändern. Sie gilt in allen Läden."""
    with db.tx() as conn:
        _check_category(conn, category_id)
        row = _checked(conn, "product", product_id, version)
        if category_id != row["category_id"]:
            row = _write(conn, "product", row, {"category_id": category_id})
        return OUT["product"](row)


def delete_product(db: Database, product_id: str, version: int) -> None:
    """Aus den Vorschlägen entfernen. Abgehakte Einträge gehen mit, offene verhindern das Löschen."""
    with db.tx() as conn:
        row = _checked(conn, "product", product_id, version)
        items = _all(conn, "item", "product_id = ? AND deleted_at IS NULL", (product_id,))
        if any(not i["done"] for i in items):
            raise ApiError(409, "in_use", "Der Artikel steht noch auf einer Liste.")
        for item in items:
            _tombstone(conn, "item", item)
        _tombstone(conn, "product", row)


# ---------- Einträge ----------

def _set_done(conn: sqlite3.Connection, row: sqlite3.Row, done: bool, extra: dict | None = None) -> sqlite3.Row:
    missed = {"missed": None} if done else {}  # gekauft, also hat es ihn doch gegeben
    return _write(conn, "item", row, {**(extra or {}), **missed, "done": int(done), "done_at": now() if done else None,
                                      "done_version": row["version"] + 1})


def create_item(db: Database, data: dict) -> tuple[dict, bool]:
    """Artikel auf eine Liste setzen. Liefert den Eintrag und ob er neu angelegt wurde.

    Wiederholbar: Dieselbe id oder ein Artikel, der schon offen auf der Liste steht, legt nichts doppelt an.
    alreadyOpen sagt, ob er vor dieser Anfrage schon offen darauf stand. Frostock fragt dann nach der Menge.
    """
    def out(row: sqlite3.Row, already_open: bool) -> dict:
        return {**_item_out(row), "alreadyOpen": already_open}

    with db.tx() as conn:
        if data["id"] is not None:
            known = conn.execute("SELECT * FROM item WHERE id = ?", (data["id"],)).fetchone()
            if known is not None:
                return out(known, not known["done"] and known["deleted_at"] is None), False
        _live(conn, "store", data["store_id"])
        product = _product(conn, data["name"], data["category_id"])
        given = {k: data[k] for k in ("quantity", "note", "offer", "price") if data[k]}
        row = conn.execute("SELECT * FROM item WHERE store_id = ? AND product_id = ? AND deleted_at IS NULL",
                           (data["store_id"], product["id"])).fetchone()
        same_purchase = row is not None and not row["done"]
        if not (given.get("offer") or (same_purchase and row["offer"])):
            given["price"] = None  # ein Preis gehört immer zu einem Angebot
        elif same_purchase and given.get("offer", row["offer"]) != row["offer"]:
            given.setdefault("price", None)  # neues Angebot, der alte Preis gilt nicht mehr
        if row is None:
            own_id = {"id": data["id"]} if data["id"] is not None else {}
            return out(insert(conn, "item", {
                **own_id, "store_id": data["store_id"], "product_id": product["id"], "quantity": None, "note": None,
                "offer": None, "price": None, **given}), False), True
        already_open = not row["done"]
        if not already_open:
            # Neuer Einkauf: Menge und Angebot vom letzten Mal gelten nicht mehr, die Notiz bleibt
            row = _set_done(conn, row, False, {"quantity": None, "offer": None, "price": None, **given})
        elif row["missed"] or any(row[k] != v for k, v in given.items()):
            row = _write(conn, "item", row, {**given, "missed": None})  # wieder gewünscht, auch wenn es ihn heute nicht gab
        return out(row, already_open), False


def update_item(db: Database, item_id: str, version: int, changes: dict) -> dict:
    """Menge, Notiz, Angebot mit Preis und „heute nicht bekommen“ gehören zum Eintrag, die Kategorie zum Artikel. Ein neuer Name wechselt den Artikel."""
    with db.tx() as conn:
        row = _checked(conn, "item", item_id, version)
        name, category_id = changes.pop("name", None), changes.pop("category_id", None)
        changes = {k: v or None for k, v in changes.items()}  # leerer Text entfernt die Angabe
        if not changes.get("offer", row["offer"]):
            changes["price"] = None  # ein Preis gehört immer zu einem Angebot
        old = _live(conn, "product", row["product_id"])
        product = _product(conn, name or old["name"], category_id, default=old["category_id"])
        if product["id"] != row["product_id"]:
            taken = conn.execute("SELECT 1 FROM item WHERE store_id = ? AND product_id = ? AND deleted_at IS NULL",
                                 (row["store_id"], product["id"])).fetchone()
            if taken:
                raise ApiError(422, "validation_error", f"„{product['name']}“ steht schon auf dieser Liste.",
                               fields=["name"])
            changes["product_id"] = product["id"]
        return _item_out(_write(conn, "item", row, changes))


def set_done(db: Database, item_id: str, version: int, done: bool) -> dict:
    """Abhaken oder wieder öffnen, auch verspätet aus der Offline-Warteschlange.

    Andere Änderungen am Eintrag (z. B. die Menge) stören nicht. Hat aber jemand den Haken nach der gesendeten
    version selbst geändert, gilt dessen neuerer Stand, sonst verschwände ein gerade neu gewünschter Artikel wieder.
    """
    with db.tx() as conn:
        row = _live(conn, "item", item_id)
        if bool(row["done"]) != done and version >= row["done_version"]:
            row = _set_done(conn, row, done)
        return _item_out(row)


def delete_item(db: Database, item_id: str, version: int) -> None:
    with db.tx() as conn:
        _tombstone(conn, "item", _checked(conn, "item", item_id, version))


# ---------- Abgleich und Export ----------

SECTIONS = {"stores": "store", "categories": "category", "products": "product", "items": "item"}


def sync_since(db: Database, since: int) -> dict:
    with db.read() as conn:
        meta = dict(conn.execute("SELECT key, value FROM meta").fetchall())
        return {
            "cursor": int(meta["seq"]),
            "epoch": meta["epoch"],
            "serverTime": now(),
            **{key: [OUT[table](r) for r in _all(conn, table, "seq > ?", (since,))]
               for key, table in SECTIONS.items()},
        }


def export_all(db: Database) -> dict:
    with db.read() as conn:
        return {
            "format": "einkaufsliste",
            "formatVersion": 1,
            "exportedAt": now(),
            **{key: [OUT[table](r) for r in _all(conn, table)] for key, table in SECTIONS.items()},
        }
