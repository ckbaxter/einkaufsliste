"""Anmeldung der Weboberfläche per Cookie, Schutz vor fremden Seiten und Auslieferung der Dateien."""

import re

import pytest
from fastapi.testclient import TestClient

from einkaufsliste import auth, config
from einkaufsliste.main import create_app

SAME = {"Sec-Fetch-Site": "same-origin"}
STORE = {"name": "Rewe", "color": "#C62828"}


@pytest.fixture()
def browser(tmp_path):
    """Browser über HTTPS, sonst schickt er das Cookie nicht."""
    with TestClient(create_app(data_dir=tmp_path), base_url="https://liste.example") as c:
        yield c


def new_code(client):
    return auth.create_pairing_code(client.app.state.db)["code"]


@pytest.fixture()
def web(browser):
    r = browser.post("/api/v1/session", json={"code": new_code(browser), "name": "iPad"}, headers=SAME)
    assert r.status_code == 201
    browser.pair_response = r
    return browser


# ---------- Cookie ----------

def test_token_steht_nur_im_geschuetzten_cookie(web):
    cookie = web.pair_response.headers["set-cookie"]
    token = web.cookies[config.SESSION_COOKIE]
    assert len(token) >= 43 and token not in web.pair_response.text
    for part in ("__Host-", "HttpOnly", "Secure", "SameSite=strict", "Path=/", "Max-Age="):
        assert part in cookie
    assert "Domain" not in cookie
    assert web.get("/api/v1/sync").status_code == 200


def test_oeffnen_verlaengert_das_cookie(web):
    r = web.get("/api/v1/session")
    assert r.status_code == 200 and web.cookies[config.SESSION_COOKIE] in r.headers["set-cookie"]


def test_ohne_kopplung_kein_cookie(browser):
    r = browser.get("/api/v1/session")
    assert r.status_code == 401 and "set-cookie" not in r.headers


def test_falscher_code(browser):
    code = new_code(browser)
    wrong = f"{(int(code) + 1) % 1_000_000:06d}"
    r = browser.post("/api/v1/session", json={"code": wrong, "name": "iPad"}, headers=SAME)
    assert r.status_code == 400 and "set-cookie" not in r.headers


def test_kopplungsversuche_zaehlen_auf_beiden_wegen_zusammen(browser):
    body = {"code": "000000", "name": "A"}
    for i in range(config.PAIR_ATTEMPTS_PER_MINUTE):
        browser.post(f"/api/v1/{'session' if i % 2 else 'devices/pair'}", json=body, headers=SAME)
    assert browser.post("/api/v1/session", json=body, headers=SAME).status_code == 429


def test_abmelden_sperrt_und_loescht_das_cookie(web):
    token = web.cookies[config.SESSION_COOKIE]
    r = web.delete("/api/v1/devices/me", headers=SAME)
    assert r.status_code == 204 and "Max-Age=0" in r.headers["set-cookie"]
    assert config.SESSION_COOKIE not in web.cookies
    assert web.get("/api/v1/sync", headers={"Authorization": f"Bearer {token}"}).status_code == 401


def test_anderes_geraet_abmelden_laesst_das_cookie_stehen(web):
    other = web.post("/api/v1/devices/pair", json={"code": new_code(web), "name": "Handy"}).json()
    r = web.delete(f"/api/v1/devices/{other['deviceId']}", headers=SAME)
    assert r.status_code == 204 and "set-cookie" not in r.headers


# ---------- Anfragen von fremden Seiten ----------

@pytest.mark.parametrize("headers, status", [
    (SAME, 201),
    ({"Origin": "https://liste.example"}, 201),  # ältere Browser
    ({"Sec-Fetch-Site": "cross-site"}, 403),
    ({"Sec-Fetch-Site": "same-site"}, 403),
    ({"Sec-Fetch-Site": "none"}, 403),
    ({"Sec-Fetch-Site": "cross-site", "Origin": "https://liste.example"}, 403),
    ({"Origin": "https://boese.example"}, 403),
    ({"Origin": "null"}, 403),
    ({}, 403),
])
def test_schreiben_mit_cookie_nur_von_der_eigenen_seite(web, headers, status):
    assert web.post("/api/v1/stores", json=STORE, headers=headers).status_code == status


def test_kopplung_nur_von_der_eigenen_seite(browser):
    r = browser.post("/api/v1/session", json={"code": new_code(browser), "name": "A"}, headers={"Sec-Fetch-Site": "cross-site"})
    assert r.status_code == 403 and "set-cookie" not in r.headers


def test_handy_mit_token_braucht_keine_herkunft(api):
    api("POST", "/stores", STORE, 201)


# ---------- Dateien ----------

def test_alle_verweise_der_startseite_gibt_es(client):
    page = client.get("/")
    assert page.status_code == 200 and page.headers["content-type"].startswith("text/html")
    links = re.findall(r'(?:href|src)="(/[^"]+)"', page.text)
    assert len(links) >= 6
    for link in links:
        assert client.get(link).status_code == 200, link


def test_seite_kommt_ohne_eingebettete_skripte_und_stile_aus():
    """Sonst blockiert sie die eigene Content-Security-Policy."""
    page = (config.WEB_DIR / "index.html").read_text(encoding="utf-8")
    assert not re.search(r"<script(?![^>]*\bsrc=)|<style|\sstyle=|\son\w+=", page)
    assert "innerHTML" not in (config.WEB_DIR / "app.js").read_text(encoding="utf-8")


@pytest.mark.parametrize("path", ["/../VERSION", "/%2e%2e/VERSION", "/..%2fapp/einkaufsliste/auth.py", "/icons/"])
def test_nur_dateien_aus_dem_web_ordner(client, path):
    r = client.get(path)
    assert r.status_code == 404 and r.json()["error"] == "not_found"
