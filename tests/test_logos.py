"""Logos der Läden: Speichern, Abrufen von der Webseite und Schutz vor Abrufen ins Heimnetz."""

import socket
import sqlite3
import struct
import zlib

import pytest

from einkaufsliste import config, logos
from einkaufsliste.db import Database


def png(size=64, color=b"\xff\x00\xff"):
    def chunk(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data))
    rows = (b"\0" + color * size) * size
    return (logos.PNG_MAGIC + chunk(b"IHDR", struct.pack(">IIBBBBB", size, size, 8, 2, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(rows)) + chunk(b"IEND", b""))


@pytest.fixture()
def web(monkeypatch):
    """Ersetzt das Internet: Adresse → Inhalt, Weiterleitung (str) oder Status (int). Merkt sich die Abrufe."""
    pages, calls = {}, []

    def request(url, limit, deadline):
        calls.append(url)
        answer = pages.get(url, 404)
        if isinstance(answer, int):
            return answer, None, b""
        return (302, answer, b"") if isinstance(answer, str) else (200, None, answer[:limit + 1])
    monkeypatch.setattr(logos, "_request", request)
    pages["calls"] = calls
    return pages


GOOGLE = "https://www.google.com/s2/favicons?domain=laden.example&sz=128"


# ---------- Speichern ----------

def test_eigenes_bild_speichern_und_entfernen(api):
    store = api.store()
    assert store["logo"] is None and store["website"] is None
    saved = api.raw("PUT", f"/stores/{store['id']}/logo", content=png()).json()
    assert saved["logo"] and saved["version"] == store["version"] + 1
    r = api.raw("GET", f"/stores/{store['id']}/logo?v={saved['logo']}")
    assert r.content == png() and r.headers["content-type"] == "image/png"
    assert r.headers["x-content-type-options"] == "nosniff" and "private" in r.headers["cache-control"]
    assert api.sync()["stores"][0]["logo"] == saved["logo"]
    assert api("DELETE", f"/stores/{store['id']}/logo")["logo"] is None
    api("GET", f"/stores/{store['id']}/logo", status=404)


def test_neues_bild_hat_neue_kennung(api):
    path = f"/stores/{api.store()['id']}/logo"
    first, second = (api.raw("PUT", path, content=png(color=c)).json()["logo"] for c in (b"\0\0\0", b"\1\1\1"))
    assert first != second


def test_laden_loeschen_entfernt_das_bild(api, db):
    store = api.store()
    saved = api.raw("PUT", f"/stores/{store['id']}/logo", content=png()).json()
    api("DELETE", f"/stores/{store['id']}?version={saved['version']}", status=204)
    assert db.conn.execute("SELECT count(*) FROM store_logo").fetchone()[0] == 0
    assert api.raw("PUT", f"/stores/{store['id']}/logo", content=png()).status_code == 404


@pytest.mark.parametrize("data", [
    b"", b"<svg xmlns='http://www.w3.org/2000/svg'/>", b"<html>", b"\x89PNG\r\n\x1a\n", b"\xff\xd8\xff", b"RIFF1234WEBPVP8L",
    b"\xff\xd8\xff" + b"\xff" * 50, png(16), png(config.LOGO_MAX_PIXELS + 1),
])
def test_nur_passende_bilder(api, data):
    r = api.raw("PUT", f"/stores/{api.store()['id']}/logo", content=data)
    assert r.status_code == 422 and r.json()["fields"] == ["logo"]


def test_groesse_aus_dem_dateikopf():
    jpeg = b"\xff\xd8\xff\xe0\x00\x04ab\xff\xc0\x00\x11\x08" + struct.pack(">HH", 48, 96) + b"\0" * 10
    lossless = b"RIFF\0\0\0\0WEBPVP8L\0\0\0\0\x2f" + (95 | 47 << 14).to_bytes(4, "little")
    lossy = b"RIFF\0\0\0\0WEBPVP8 \0\0\0\0\0\0\0\x9d\x01\x2a" + struct.pack("<HH", 96, 48)
    extended = b"RIFF\0\0\0\0WEBPVP8X\0\0\0\0\0\0\0\0" + (95).to_bytes(3, "little") + (47).to_bytes(3, "little")
    assert logos._size(jpeg) == ("image/jpeg", 96, 48)
    assert [logos._size(w) for w in (lossless, lossy, extended)] == [("image/webp", 96, 48)] * 3


def test_vorhandene_datenbank_bekommt_die_neuen_spalten(tmp_path):
    path = tmp_path / "alt.db"
    old = sqlite3.connect(path)
    old.executescript("""CREATE TABLE store (id TEXT PRIMARY KEY, name TEXT NOT NULL, color TEXT NOT NULL,
        sort_order INTEGER NOT NULL DEFAULT 0, category_order TEXT NOT NULL DEFAULT '[]', version INTEGER NOT NULL,
        seq INTEGER NOT NULL, updated_at TEXT NOT NULL, deleted_at TEXT);
        INSERT INTO store VALUES ('a', 'Rewe', '#C62828', 0, '[]', 1, 1, '', NULL); PRAGMA user_version = 1;""")
    old.close()
    for _ in range(2):  # auch der zweite Start klappt
        row = Database(path).conn.execute("SELECT * FROM store").fetchone()
        assert row["name"] == "Rewe" and row["logo"] is None and row["website"] is None


# ---------- Von der Webseite holen ----------

def test_logo_von_der_webseite(api, web):
    web["https://laden.example/"] = "https://www.laden.example/start"
    web["https://www.laden.example/start"] = b"""<link rel="icon" sizes="512x512" href="/gross.png">
        <link rel="apple-touch-icon" sizes="76x76" href="klein.png"><link rel="apple-touch-icon" sizes="180x180" href="/a.png">"""
    web["https://www.laden.example/a.png"] = png(180)
    store = api("POST", f"/stores/{api.store()['id']}/logo", {"website": " https://Laden.example/angebote?x=1 "}, 200)
    assert store["website"] == "laden.example" and store["logo"]
    assert web["calls"][-1] == "https://www.laden.example/a.png"  # Google wird nicht gefragt


def test_google_nur_als_ersatz(api, web):
    web[GOOGLE] = "https://t1.gstatic.com/bild"
    web["https://t1.gstatic.com/bild"] = png(128)
    assert api("POST", f"/stores/{api.store()['id']}/logo", {"website": "laden.example"})["logo"]
    assert web["calls"] == ["https://laden.example/", GOOGLE, "https://t1.gstatic.com/bild"]


def test_nichts_gefunden_laesst_den_laden_wie_er_ist(api, web):
    store = api.store()
    assert api("POST", f"/stores/{store['id']}/logo", {"website": "laden.example"}, 422)["error"] == "logo_not_found"
    assert api.sync()["stores"][0]["version"] == store["version"]


def test_png_aus_ico():
    image, small = png(64), png(32)
    head = b"\0\0\1\0\2\0" + b"".join(
        logos.ICON_DIR_ENTRY.pack(0, 0, 0, 0, 1, 32, len(i), o) for i, o in ((small, 38), (image, 38 + len(small))))
    assert logos._png_from_ico(head + small + image) == image
    assert logos.image_type(logos._png_from_ico(b"\0\0\1\0\xff\xffkaputt")) is None


def test_zu_viele_weiterleitungen_und_zu_grosse_dateien(web):
    web["https://laden.example/"] = "https://laden.example/"
    with pytest.raises(logos.FetchError):
        logos.fetch("https://laden.example/", 100, 0)
    assert len(web["calls"]) == config.LOGO_MAX_REDIRECTS + 1
    web["https://laden.example/b"] = b"x" * 101
    with pytest.raises(logos.FetchError):
        logos.fetch("https://laden.example/b", 100, 0)
    assert logos.fetch("https://laden.example/b", 100, 0, cut=True)[1] == b"x" * 100


def test_abrufe_sind_begrenzt(api, web):
    path = f"/stores/{api.store()['id']}/logo"
    for _ in range(config.LOGO_FETCHES_PER_MINUTE):
        api("POST", path, {"website": "laden.example"}, 422)
    api("POST", path, {"website": "laden.example"}, 429)


# ---------- Schutz des Heimnetzes ----------

@pytest.mark.parametrize("website", ["", "laden", "localhost", "192.168.1.1", "https://[::1]/", "2130706433", "0x7f.1",
                                     "fritz box.de", "laden.example\\@x", "a" * 201, "http://[kaputt"])
def test_unsinnige_webseiten(api, web, website):
    r = api("POST", f"/stores/{api.store()['id']}/logo", {"website": website}, 422)
    assert r["fields"] == ["website"] and not web["calls"]


@pytest.mark.parametrize("url", ["http://laden.example/", "file:///etc/passwd", "https://laden.example:8443/",
                                 "https://127.0.0.1/", "https://[::1]/", "https://localhost/", "https://laden.example:x/"])
def test_weiterleitung_nur_auf_https_mit_namen(monkeypatch, url):
    monkeypatch.setattr(socket, "create_connection", lambda *_: pytest.fail("Verbindung aufgebaut"))
    with pytest.raises(logos.FetchError):
        logos._request(url, 100, float("inf"))


@pytest.mark.parametrize("address", ["127.0.0.1", "10.0.0.5", "192.168.178.1", "172.17.0.1", "169.254.169.254",
                                     "100.64.0.1", "0.0.0.0", "224.0.0.1"])
def test_keine_abrufe_ins_heimnetz(monkeypatch, address):
    """Auch dann nicht, wenn der Name zusätzlich auf eine öffentliche Adresse zeigt."""
    answers = [(socket.AF_INET, socket.SOCK_STREAM, 6, "", (a, 443)) for a in ("93.184.216.34", address)]
    monkeypatch.setattr(socket, "getaddrinfo", lambda *_: answers)
    monkeypatch.setattr(socket, "create_connection", lambda *_: pytest.fail("Verbindung aufgebaut"))
    with pytest.raises(logos.FetchError):
        logos.fetch("https://laden.example/", 100, float("inf"))


def test_verbindet_mit_der_geprueften_adresse(monkeypatch):
    seen = []
    monkeypatch.setattr(logos, "_public_address", lambda host: "93.184.216.34")

    def connect(address, timeout):
        seen.append(address)
        raise OSError
    monkeypatch.setattr(socket, "create_connection", connect)
    with pytest.raises(logos.FetchError):
        logos.fetch("https://laden.example/", 100, float("inf"))
    assert seen == [("93.184.216.34", 443)]
