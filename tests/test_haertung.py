"""Härtung: Anmeldung, Rollen, Sperren, Grenzen, Header und Fehlermeldungen."""

import datetime as dt

import pytest

from conftest import pair
from einkaufsliste import auth, cli, config, service as logic

PROTECTED = [
    ("POST", "/devices/codes"), ("GET", "/devices"), ("DELETE", "/devices/me"), ("GET", "/stores"),
    ("POST", "/stores"), ("PATCH", "/stores/x"), ("DELETE", "/stores/x?version=1"), ("POST", "/stores/x/clear-done"),
    ("POST", "/categories"), ("PATCH", "/categories/x"), ("DELETE", "/categories/x?version=1"),
    ("PATCH", "/products/x"), ("DELETE", "/products/x?version=1"), ("POST", "/items"), ("PATCH", "/items/x"), ("POST", "/items/x/done"),
    ("DELETE", "/items/x?version=1"), ("GET", "/sync"), ("GET", "/events"), ("GET", "/export"),
    ("GET", "/session"), ("GET", "/stores/x/logo"), ("POST", "/stores/x/logo"), ("PUT", "/stores/x/logo"),
    ("DELETE", "/stores/x/logo"),
]
OPEN = {("GET", "/health"), ("POST", "/devices/pair"), ("POST", "/session")}
FOR_SERVICE = {("GET", "/stores"), ("POST", "/items")}


# ---------- Anmeldung und Rollen ----------

def test_liste_der_geschuetzten_adressen_ist_vollstaendig():
    from einkaufsliste.main import api as router
    routes = {(m, r.path.removeprefix("/api/v1")) for r in router.routes for m in r.methods}
    listed = {(m, p.split("?")[0]) for m, p in PROTECTED}
    normal = {(m, p.replace("{store_id}", "x").replace("{cat_id}", "x").replace("{product_id}", "x")
               .replace("{item_id}", "x").replace("{device_id}", "me")) for m, p in routes}
    assert normal == listed | OPEN


@pytest.mark.parametrize("method, path", PROTECTED)
def test_ohne_token_kein_zugriff(client, method, path):
    r = client.request(method, f"/api/v1{path}")
    assert r.status_code == 401 and r.json()["error"] == "unauthorized"


@pytest.mark.parametrize("method, path", PROTECTED)
def test_frostock_darf_nur_listen_lesen_und_anlegen(service, method, path):
    r = service.raw(method, path)
    if (method, path) in FOR_SERVICE:
        assert r.status_code != 403
    else:
        assert r.status_code == 403 and r.json()["error"] == "forbidden"


def test_frostock_sieht_nur_namen_und_setzt_artikel(api, service):
    rewe = api.store()
    assert service("GET", "/stores") == [{"id": rewe["id"], "name": "Rewe"}]
    body = {"storeId": rewe["id"], "name": "Lasagne"}
    first = service("POST", "/items", body, 201)
    assert service("POST", "/items", body, 200)["id"] == first["id"]


def test_frostock_erfaehrt_ob_der_artikel_schon_offen_ist(api, service):
    body = {"storeId": api.store()["id"], "name": "Butter"}
    item = service("POST", "/items", body, 201)
    assert not item["alreadyOpen"]
    again = service("POST", "/items", body, 200)
    assert again["alreadyOpen"] and again["quantity"] is None and again["version"] == item["version"]
    more = service("POST", "/items", {**body, "quantity": "2×"}, 200)
    assert more["alreadyOpen"] and more["quantity"] == "2×"
    api("POST", f"/items/{item['id']}/done", {"version": more["version"], "done": True})
    assert not service("POST", "/items", body, 200)["alreadyOpen"], "abgehakt zählt nicht als offen"


# ---------- Kopplung ----------

def test_code_gilt_nur_einmal(client, db):
    code = auth.create_pairing_code(db)["code"]
    body = {"code": code, "name": "A"}
    assert client.post("/api/v1/devices/pair", json=body).status_code == 201
    assert client.post("/api/v1/devices/pair", json=body).json()["error"] == "code_invalid"


def test_code_verfaellt_nach_fuenf_fehlversuchen(client, db):
    code = auth.create_pairing_code(db)["code"]
    wrong = f"{(int(code) + 1) % 1_000_000:06d}"
    for _ in range(config.PAIRING_MAX_ATTEMPTS):
        assert client.post("/api/v1/devices/pair", json={"code": wrong, "name": "A"}).status_code == 400
    assert client.post("/api/v1/devices/pair", json={"code": code, "name": "A"}).status_code == 400


def test_code_laeuft_ab(client, db, monkeypatch):
    code = auth.create_pairing_code(db)["code"]
    later = dt.datetime.now(dt.timezone.utc) + dt.timedelta(seconds=config.PAIRING_TTL_SECONDS + 1)
    monkeypatch.setattr(auth, "_now", lambda: later)
    assert client.post("/api/v1/devices/pair", json={"code": code, "name": "A"}).status_code == 400


def test_zu_viele_kopplungsversuche(client):
    codes = [client.post("/api/v1/devices/pair", json={"code": "000000", "name": "A"}).status_code
             for _ in range(config.PAIR_ATTEMPTS_PER_MINUTE + 1)]
    assert codes[-1] == 429 and set(codes[:-1]) == {400}


def test_zu_viele_falsche_token_bremsen_gueltige_nicht(client, api):
    for _ in range(config.FAILED_LOGINS_PER_MINUTE):
        client.get("/api/v1/sync", headers={"Authorization": "Bearer falsch"})
    assert client.get("/api/v1/sync", headers={"Authorization": "Bearer falsch"}).status_code == 429
    api.sync()


def test_token_und_code_stehen_nicht_im_klartext_in_der_datenbank(client, db, api):
    code = auth.create_pairing_code(db)["code"]
    dump = "\n".join(db.conn.iterdump())
    assert api.token not in dump and f"'{code}'" not in dump


def test_token_von_der_kommandozeile(tmp_path, monkeypatch, capsys):
    monkeypatch.setattr(config, "DATA_DIR", tmp_path)
    assert cli.main(["new-service-token", "Frostock"]) == 0
    token = capsys.readouterr().out.strip()
    device = auth.authenticate(auth.Database(tmp_path / "einkaufsliste.db"), token)
    assert (device["name"], device["role"]) == ("Frostock", "service")


# ---------- Geräte sperren ----------

def test_geraet_von_einem_anderen_aus_sperren(client, api):
    lost = pair(client, "Verlorenes Handy")
    entry = next(d for d in api("GET", "/devices") if d["name"] == "Verlorenes Handy")
    assert not entry["current"] and "token" not in str(entry).lower()
    api("DELETE", f"/devices/{entry['id']}", status=204)
    lost("GET", "/sync", status=401)
    api.sync()


def test_gesperrtes_geraet_bekommt_keine_ereignisse_mehr(api, db):
    device = api("GET", "/devices")[0]
    assert device["current"] and auth.is_active(db, device["id"])
    api("DELETE", "/devices/me", status=204)
    assert not auth.is_active(db, device["id"])


# ---------- Grenzen und Eingaben ----------

def test_grosse_anfrage_wird_abgelehnt(client):
    r = client.post("/api/v1/devices/pair", json={"code": "123456", "name": "x" * (config.MAX_BODY_BYTES + 1)})
    assert r.status_code == 413 and r.json()["error"] == "too_large"


def test_grosse_anfrage_ohne_laengenangabe_wird_abgelehnt(api):
    chunks = (b"x" * 1024 for _ in range(config.MAX_BODY_BYTES // 1024 + 2))
    assert api.raw("POST", "/stores", content=chunks).status_code == 413


@pytest.mark.parametrize("path, body", [
    ("/stores", {"name": "", "color": "#112233"}),
    ("/stores", {"name": "x" * 41, "color": "#112233"}),
    ("/stores", {"name": "Zeile\nzwei", "color": "#112233"}),
    ("/stores", {"name": "x", "color": "red"}),
    ("/stores", {"name": "x", "color": "#112233", "sortOrder": 2**70}),
    ("/stores", {"name": "x", "color": "#112233", "unbekannt": 1}),
    ("/items", {"storeId": "x' OR 1=1", "name": "x"}),
    ("/items", {"id": "../x", "storeId": "x", "name": "x"}),
    ("/items", {"storeId": "x", "name": "x", "quantity": "x" * 21}),
])
def test_unsinnige_werte_geben_422(api, path, body):
    r = api("POST", path, body, 422)
    assert r["error"] == "validation_error" and r["fields"]


def test_sonderzeichen_bleiben_text(api):
    name = "Robert'); DROP TABLE item;-- <b>"
    api.add(api.store(), name)
    assert api.product(name)


# ---------- Antworten ----------

@pytest.mark.parametrize("path, cache", [
    ("/", "no-cache"), ("/app.js", "no-cache"), ("/docs", "no-cache"),
    ("/api/v1/health", "no-store"), ("/api/v1/sync", "no-store"), ("/api/v1/gibtsnicht", "no-store"),
])
def test_sicherheits_header(client, path, cache):
    headers = client.get(path).headers
    csp = headers["content-security-policy"]
    assert csp.startswith("default-src 'none'") and "unsafe" not in csp and "frame-ancestors 'none'" in csp
    assert headers["x-content-type-options"] == "nosniff"
    assert headers["cache-control"] == cache
    assert "access-control-allow-origin" not in headers


def test_unerwarteter_fehler_verraet_nichts(api, monkeypatch):
    def broken(*_):
        raise RuntimeError("geheimer Pfad /data")
    monkeypatch.setattr(logic, "sync_since", broken)
    api.client._transport.raise_server_exceptions = False
    r = api.raw("GET", "/sync")
    assert r.status_code == 500 and r.json()["error"] == "internal" and "geheim" not in r.text


def test_zuletzt_aktiv_wird_nicht_bei_jeder_anfrage_geschrieben(api, db):
    api.sync()
    changes = db.conn.total_changes
    api.sync()
    assert db.conn.total_changes == changes
