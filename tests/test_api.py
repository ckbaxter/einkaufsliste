"""Läden, Kategorien, Artikel, Einträge und Abgleich."""

import json
import uuid
from pathlib import Path

import pytest

from einkaufsliste.db import DEFAULT_CATEGORIES
from einkaufsliste.names import name_key, suggest

CASES = json.loads((Path(__file__).parent / "suggestion_cases.json").read_text(encoding="utf-8"))


# ---------- Vorschläge ----------

def _seed():
    mains = json.loads(DEFAULT_CATEGORIES.read_text(encoding="utf-8"))
    return [(c["name"], c["keywords"]) for m in mains for c in [m, *m.get("children", [])]]


@pytest.mark.parametrize("name, expected", CASES["suggestions"])
def test_kategorievorschlag(name, expected):
    assert suggest(name, _seed()) == expected


@pytest.mark.parametrize("a, b", CASES["sameProduct"])
def test_gleicher_artikel(a, b):
    assert name_key(a) == name_key(b)


def test_neuer_artikel_bekommt_die_vorgeschlagene_kategorie(api):
    rewe = api.store()
    api.add(rewe, "Hähnchenbrust")
    api.add(rewe, "Schraubenzieher")
    assert api.product("Hähnchenbrust")["categoryId"] == api.category("Geflügel")["id"]
    assert api.product("Schraubenzieher")["categoryId"] == api.category("Sonstiges")["id"]


def test_gewaehlte_kategorie_wird_fuer_alle_laeden_gemerkt(api):
    rewe, aldi = api.store("Rewe"), api.store("Aldi")
    snacks = api.category("Süßes & Snacks")["id"]
    item = api.add(rewe, "Mais")
    api("PATCH", f"/items/{item['id']}", {"version": 1, "categoryId": snacks})
    api.add(aldi, "mais")
    assert api.product("Mais")["categoryId"] == snacks


# ---------- Einträge ----------

def test_gleicher_artikel_auf_mehreren_listen_teilt_die_artikel_id(api):
    a = api.add(api.store("Rewe"), "Butter")
    b = api.add(api.store("Aldi"), " butter ")
    assert a["id"] != b["id"] and a["productId"] == b["productId"]


def test_nichts_steht_doppelt_auf_einer_liste(api):
    rewe = api.store()
    first = api.add(rewe, "Milch", quantity="1 l")
    again = api.add(rewe, "milch")
    assert again == {**first, "alreadyOpen": True}
    assert api.add(rewe, "Milch", quantity="2 l")["quantity"] == "2 l"
    assert len(api.sync()["items"]) == 1


def test_abgehakter_artikel_wird_wieder_geoeffnet(api):
    rewe = api.store()
    item = api.done(api.add(rewe, "Milch", quantity="1 l", note="Bio"))
    assert item["done"] and item["doneAt"]
    again = api.add(rewe, "Milch")
    assert (again["id"], again["done"], again["doneAt"]) == (item["id"], False, None)
    assert (again["quantity"], again["note"]) == (None, "Bio"), "die Menge vom letzten Einkauf gilt nicht mehr"
    api.done(again)
    assert api.add(rewe, "Milch", quantity="2 l")["quantity"] == "2 l"


def test_abhaken_rueckgaengig_behaelt_die_menge(api):
    item = api.done(api.add(api.store(), "Milch", quantity="1 l"))
    again = api("POST", f"/items/{item['id']}/done", {"version": item["version"], "done": False})
    assert (again["done"], again["quantity"]) == (False, "1 l")


def test_anlegen_mit_eigener_id_ist_wiederholbar(api):
    rewe = api.store()
    own = str(uuid.uuid4())
    first = api("POST", "/items", {"id": own, "storeId": rewe["id"], "name": "Brot"}, 201)
    assert first["id"] == own
    api.done(first)
    # Antwort ging unterwegs verloren, das Handy sendet noch einmal: der Haken bleibt
    assert api("POST", "/items", {"id": own, "storeId": rewe["id"], "name": "Brot"}, 200)["done"]


def test_anlegen_in_geloeschtem_laden(api):
    rewe = api.store()
    api("DELETE", f"/stores/{rewe['id']}?version=1", status=204)
    api("POST", "/items", {"storeId": rewe["id"], "name": "Brot"}, 404)


def test_umbenennen_wechselt_den_artikel(api):
    rewe = api.store()
    item = api.add(rewe, "Milch")
    api.add(rewe, "Brot")
    changed = api("PATCH", f"/items/{item['id']}", {"version": 1, "name": "Hafermilch"})
    assert changed["productId"] == api.product("Hafermilch")["id"]
    r = api("PATCH", f"/items/{item['id']}", {"version": changed["version"], "name": "Brot"}, 422)
    assert r["fields"] == ["name"]


def test_menge_entfernen(api):
    item = api.add(api.store(), "Milch", quantity="1 l", note="Bio")
    changed = api("PATCH", f"/items/{item['id']}", {"version": 1, "quantity": "", "note": None})
    assert changed["quantity"] is None and changed["note"] is None


def test_konflikt_nennt_den_aktuellen_stand(api):
    item = api.add(api.store(), "Milch")
    api("PATCH", f"/items/{item['id']}", {"version": 1, "quantity": "2 l"})
    r = api("PATCH", f"/items/{item['id']}", {"version": 1, "quantity": "3 l"}, 409)
    assert r["error"] == "version_conflict" and r["current"]["quantity"] == "2 l"
    api("DELETE", f"/items/{item['id']}?version=1", status=409)


# ---------- Abhaken ----------

def test_abhaken_ist_wiederholbar(api):
    item = api.add(api.store(), "Milch")
    first = api.done(item)
    assert api.done(item) == first


def test_verspaetetes_abhaken_trotz_geaenderter_menge(api):
    item = api.add(api.store(), "Milch")
    api("PATCH", f"/items/{item['id']}", {"version": 1, "quantity": "2 l"})
    assert api.done(item, version=1)["done"]


def test_verspaetetes_abhaken_gewinnt_nicht_gegen_neueren_wunsch(api):
    rewe = api.store()
    item = api.add(rewe, "Milch")
    api.done(item)          # Handy A hakt ab
    api.add(rewe, "Milch")  # und braucht danach doch wieder Milch
    late = api.done(item, version=1)  # Handy B war offline und meldet jetzt seinen alten Haken
    assert not late["done"]


# ---------- Läden und Gangfolge ----------

def test_gangfolge_je_laden(api):
    rewe, aldi = api.store("Rewe"), api.store("Aldi")
    order = [api.category("Getränke")["id"], api.category("Obst")["id"]]
    assert api("PATCH", f"/stores/{rewe['id']}", {"version": 1, "categoryOrder": order})["categoryOrder"] == order
    assert next(s for s in api.sync()["stores"] if s["id"] == aldi["id"])["categoryOrder"] == []


def test_gangfolge_nur_mit_bekannten_hauptkategorien(api):
    rewe = api.store()
    obst, bier = api.category("Obst")["id"], api.category("Bier")["id"]
    for order in ([obst, obst], [bier], ["gibt-es-nicht"]):
        api("PATCH", f"/stores/{rewe['id']}", {"version": 1, "categoryOrder": order}, 422)


def test_laden_loeschen_nimmt_seine_eintraege_mit(api):
    rewe, aldi = api.store("Rewe"), api.store("Aldi")
    api.add(rewe, "Milch"), api.add(aldi, "Milch")
    api("DELETE", f"/stores/{rewe['id']}?version=1", status=204)
    assert [i["storeId"] for i in api("GET", "/export")["items"]] == [aldi["id"]]


def test_abgehakte_leeren(api):
    rewe = api.store()
    api.done(api.add(rewe, "Milch"))
    api.add(rewe, "Brot")
    api("POST", f"/stores/{rewe['id']}/clear-done", status=204)
    left = api("GET", "/export")["items"]
    assert [i["productId"] for i in left] == [api.product("Brot")["id"]]


# ---------- Kategorien und Artikel ----------

def test_kategorie_loeschen_verschiebt_artikel(api):
    rewe = api.store()
    api.add(rewe, "Petersilie"), api.add(rewe, "Lachs")
    for name, target in (("Kräuter", "Gemüse"), ("Fisch", "Sonstiges")):
        cat = api.category(name)
        api("DELETE", f"/categories/{cat['id']}?version={cat['version']}", status=204)
        moved = {"Kräuter": "Petersilie", "Fisch": "Lachs"}[name]
        assert api.product(moved)["categoryId"] == api.category(target)["id"]


@pytest.mark.parametrize("name", ["Sonstiges", "Fleisch"])
def test_kategorie_in_verwendung(api, name):
    cat = api.category(name)
    assert api("DELETE", f"/categories/{cat['id']}?version=1", status=409)["error"] == "in_use"


def test_nur_zwei_ebenen(api):
    body = {"name": "Neu", "icon": "🧄", "color": "#112233"}
    api("POST", "/categories", {**body, "parentId": api.category("Gemüse")["id"]}, 201)
    for parent in ("Kräuter", "Sonstiges"):
        api("POST", "/categories", {**body, "parentId": api.category(parent)["id"]}, 422)


def test_kategorie_eines_bekannten_artikels_aendern(api):
    api.add(api.store(), "Mlich")
    product, obst = api.product("Mlich"), api.category("Obst")["id"]
    path = f"/products/{product['id']}"
    changed = api("PATCH", path, {"version": 1, "categoryId": obst})
    assert (changed["categoryId"], changed["version"]) == (obst, 2)
    assert api.product("Mlich")["categoryId"] == obst
    assert api("PATCH", path, {"version": 1, "categoryId": obst}, 409)["error"] == "version_conflict"
    api("PATCH", path, {"version": 2, "categoryId": "gibt-es-nicht"}, 422)
    api("PATCH", path, {"version": 2}, 422)
    api("PATCH", path, {"version": 2, "categoryId": obst, "name": "Milch"}, 422)
    api("PATCH", "/products/gibt-es-nicht", {"version": 1, "categoryId": obst}, 404)


def test_bekannten_artikel_loeschen(api):
    item = api.add(api.store(), "Mlich")
    product = api.product("Mlich")
    api("DELETE", f"/products/{product['id']}?version=1", status=409)
    api.done(item)
    api("DELETE", f"/products/{product['id']}?version=1", status=204)
    exported = api("GET", "/export")
    assert exported["items"] == [] and exported["products"] == []


# ---------- Abgleich ----------

def test_abgleich_liefert_nur_aenderungen_und_loeschungen(api):
    rewe = api.store()
    item = api.add(rewe, "Milch")
    cursor = api.sync()["cursor"]
    empty = api.sync(cursor)
    assert empty["items"] == empty["stores"] == empty["categories"] == empty["products"] == []
    api("DELETE", f"/items/{item['id']}?version=1", status=204)
    changed = api.sync(cursor)
    assert [i["id"] for i in changed["items"] if i["deletedAt"]] == [item["id"]]
    assert changed["epoch"] == empty["epoch"] and changed["serverTime"].endswith("Z")


def test_neustart_behaelt_den_stand(tmp_path):
    from einkaufsliste.db import Database
    first = Database(tmp_path / "x.db")
    seq, first_epoch = first.current_seq(), first.conn.execute("SELECT value FROM meta WHERE key='epoch'").fetchone()[0]
    first.conn.close()
    second = Database(tmp_path / "x.db")
    assert second.current_seq() == seq, "Kategorien dürfen nicht doppelt angelegt werden"
    assert second.conn.execute("SELECT value FROM meta WHERE key='epoch'").fetchone()[0] == first_epoch


# ---------- Angebote ----------

def test_angebot_gehoert_zum_eintrag(api):
    rewe, aldi = api.store("Rewe"), api.store("Aldi")
    item = api.add(rewe, "Butter", offer="2026-12-21")
    assert item["offer"] == "2026-12-21" and api.add(aldi, "Butter")["offer"] is None
    assert api.add(rewe, "Butter")["offer"] == "2026-12-21", "ohne Angabe bleibt es"
    assert api.add(rewe, "Butter", offer="open")["offer"] == "open"
    for span in ("2027-01-07/2027-01-09", "2027-01-07/2027-01-07"):
        assert api.add(rewe, "Butter", offer=span)["offer"] == span
    current = next(i for i in api.sync()["items"] if i["id"] == item["id"])
    for empty in ("", None):
        api("PATCH", f"/items/{item['id']}", {"version": current["version"], "offer": "2026-12-28"})
        current = api("PATCH", f"/items/{item['id']}", {"version": current["version"] + 1, "offer": empty})
        assert current["offer"] is None


def test_angebot_gilt_nicht_fuer_den_naechsten_einkauf(api):
    rewe = api.store()
    item = api.done(api.add(rewe, "Butter", offer="open"))
    reopened = api.done(item, done=False)
    assert reopened["offer"] == "open", "Rückgängig behält das Angebot"
    api.done(reopened)
    assert api.add(rewe, "Butter")["offer"] is None


@pytest.mark.parametrize("offer", ["2026-12-22", "2026-02-30", "20261221", "2026-W52-1", "immer", 5,
                                   "2027-01-09/2027-01-07", "2027-01-07/", "/2027-01-09", "2027-01-07/2027-02-30",
                                   "2027-01-07/open", "2027-01-07/2027-01-08/2027-01-09"])
def test_ungueltiges_angebot(api, offer):
    rewe = api.store()
    api("POST", "/items", {"storeId": rewe["id"], "name": "Butter", "offer": offer}, 422)


def test_preis_gehoert_zum_angebot(api):
    rewe = api.store()
    assert api.add(rewe, "Milch", price="1.09")["price"] is None, "ohne Angebot kein Preis"
    item = api.add(rewe, "Butter", offer="2026-12-28", price="1.49")
    assert item["price"] == "1.49"
    assert api.add(rewe, "Butter", offer="2026-12-28")["price"] == "1.49", "dasselbe Angebot behält ihn"
    assert api.add(rewe, "Butter", price="1.39")["price"] == "1.39", "lässt sich nachtragen"
    current = api.add(rewe, "Butter", offer="open")
    assert current["price"] is None, "ein neues Angebot hat seinen eigenen Preis"

    def patch(**changes):
        nonlocal current
        current = api("PATCH", f"/items/{item['id']}", {"version": current["version"], **changes})
        return current["offer"], current["price"]

    assert patch(price="0.99") == ("open", "0.99")
    assert patch(offer="2026-12-28") == ("2026-12-28", "0.99")
    assert patch(price="") == ("2026-12-28", None)
    assert patch(price="0.99", offer="") == (None, None)
    assert patch(price="0.99") == (None, None)
    assert patch(price="0.99", offer="open") == ("open", "0.99")
    assert patch(offer=None) == (None, None)


def test_preis_gilt_nicht_fuer_den_naechsten_einkauf(api):
    rewe = api.store()
    item = api.done(api.add(rewe, "Butter", offer="open", price="1.49"))
    reopened = api.done(item, done=False)
    assert reopened["price"] == "1.49", "Rückgängig behält den Preis"
    api.done(reopened)
    assert api.add(rewe, "Butter", offer="open")["price"] is None


@pytest.mark.parametrize("price", ["1,49", "1.5", "2", "01.49", "-1.49", "10000.00", "1.49 €", "1.49\n", 1.49])
def test_ungueltiger_preis(api, price):
    rewe = api.store()
    api("POST", "/items", {"storeId": rewe["id"], "name": "Butter", "offer": "open", "price": price}, 422)


# ---------- Heute nicht bekommen ----------

def _missed(api, item, day="2026-12-30"):
    return api("PATCH", f"/items/{item['id']}", {"version": item["version"], "missed": day})


def test_heute_nicht_bekommen(api):
    rewe = api.store()
    item = api.add(rewe, "Butter", quantity="2×")
    assert item["missed"] is None
    item = _missed(api, item)
    assert (item["missed"], item["quantity"], item["done"]) == ("2026-12-30", "2×", False)
    assert next(i for i in api.sync()["items"] if i["id"] == item["id"])["missed"] == "2026-12-30"
    assert _missed(api, item, "")["missed"] is None


def test_abhaken_und_neu_eintragen_beenden_heute_nicht(api):
    rewe = api.store()
    item = api.done(_missed(api, api.add(rewe, "Butter")))
    assert item["missed"] is None
    assert api.done(item, done=False)["missed"] is None
    current = next(i for i in api.sync()["items"] if i["id"] == item["id"])
    _missed(api, current)
    assert api.add(rewe, "Butter")["missed"] is None, "wieder gewünscht"


@pytest.mark.parametrize("day", ["2026-02-30", "20261230", "heute", 5, "2026-12-30/2026-12-31"])
def test_ungueltiger_tag(api, day):
    item = api.add(api.store(), "Butter")
    api("PATCH", f"/items/{item['id']}", {"version": item["version"], "missed": day}, 422)


def test_alte_datenbank_bekommt_die_spalte(tmp_path):
    from einkaufsliste.db import Database
    old = Database(tmp_path / "x.db")
    for column in ("offer", "price", "missed"):
        old.conn.execute(f"ALTER TABLE item DROP COLUMN {column}")
    old.conn.close()
    columns = {r["name"] for r in Database(tmp_path / "x.db").conn.execute("PRAGMA table_info(item)")}
    assert {"offer", "price", "missed"} <= columns
