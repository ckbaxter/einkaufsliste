"""Durchlauf der Weboberfläche in einem echten Browser gegen einen echten Server über HTTPS.

  pip install -r requirements-web.txt && playwright install --with-deps webkit
  python -m pytest tests_web

Standard ist WebKit, die Technik hinter Safari. Mit WEB_BROWSER=chrome läuft er im installierten Chrome,
mit chromium in dem von Playwright.
"""

import base64
import json
import os
import socket
import subprocess
import sys
import time
from pathlib import Path

import pytest
from playwright.sync_api import expect, sync_playwright

ROOT = Path(__file__).resolve().parent.parent
CASES = json.loads((ROOT / "tests/suggestion_cases.json").read_text(encoding="utf-8"))
IPAD = {"viewport": {"width": 1180, "height": 820}, "has_touch": True, "ignore_https_errors": True, "locale": "de-DE",
        "timezone_id": "Europe/Berlin"}


class Server:
    def __init__(self, folder):
        self.folder = folder
        self.process = None
        with socket.socket() as s:
            s.bind(("127.0.0.1", 0))
            self.port = s.getsockname()[1]
        self.url = f"https://localhost:{self.port}"
        self.env = {**os.environ, "EINKAUFSLISTE_DATA_DIR": str(folder), "PYTHONPATH": str(ROOT / "app")}
        subprocess.run(["openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes", "-days", "2", "-subj", "/CN=localhost",
                        "-keyout", folder / "key.pem", "-out", folder / "cert.pem"], check=True, capture_output=True)

    def start(self):
        self.process = subprocess.Popen(
            [sys.executable, "-m", "uvicorn", "einkaufsliste.main:app", "--port", str(self.port), "--log-level", "warning",
             "--ssl-keyfile", self.folder / "key.pem", "--ssl-certfile", self.folder / "cert.pem",
             "--timeout-graceful-shutdown", "1"], env=self.env, cwd=ROOT)
        for _ in range(100):
            with socket.socket() as s:
                if s.connect_ex(("127.0.0.1", self.port)) == 0:
                    return
            time.sleep(0.1)
        raise RuntimeError("Der Server startet nicht")

    def stop(self):
        self.process.terminate()
        self.process.wait(10)

    def code(self):
        out = subprocess.run([sys.executable, "-m", "einkaufsliste.cli", "new-code"], env=self.env, check=True,
                             capture_output=True, text=True).stdout
        return out.split(":")[1].split()[0]


@pytest.fixture()
def server(tmp_path):
    s = Server(tmp_path)
    s.start()
    yield s
    s.stop()


@pytest.fixture(scope="session")
def browser():
    with sync_playwright() as p:
        name = os.environ.get("WEB_BROWSER", "webkit")
        b = p.chromium.launch(channel="chrome") if name == "chrome" else getattr(p, name).launch()
        yield b
        b.close()


@pytest.fixture()
def open_page(browser, server):
    """Öffnet je Aufruf ein neues, gekoppeltes Gerät. Fehler und CSP-Verstöße lassen den Test scheitern."""
    problems, contexts = [], []

    def make(name="iPad", **options):
        context = browser.new_context(**{**IPAD, **options})
        contexts.append(context)
        page = context.new_page()
        page.set_default_timeout(10_000)
        page.on("pageerror", lambda e: problems.append(str(e)))
        page.on("console", lambda m: problems.append(m.text) if "Content Security Policy" in m.text else None)
        page.goto(server.url)
        page.get_by_label("Code").fill(server.code())
        page.get_by_label("Name dieses Geräts").fill(name)
        page.get_by_role("button", name="Koppeln").click()
        expect(page.locator("#app")).to_be_visible()
        return page

    yield make
    for c in contexts:
        c.close()
    assert problems == []


def new_store(page, name):
    page.get_by_role("button", name="+ Neuer Laden").click()
    page.get_by_label("Name", exact=True).fill(name)
    page.locator("#store-dialog").get_by_role("button", name="Speichern").click()
    expect(page.get_by_role("heading", level=1)).to_have_text(name)


def type_item(page, text):
    page.get_by_label("Artikel", exact=True).first.fill(text)
    page.keyboard.press("Enter")


def row(page, name):
    return page.locator("#list .row").filter(has=page.get_by_text(name, exact=True))


def api(page, method, path, body=None):
    return page.evaluate("""async ([method, path, body]) => {
        const r = await fetch('/api/v1' + path, {method, headers: {'Content-Type': 'application/json'}, body: body && JSON.stringify(body)});
        return r.status === 204 ? null : r.json();
    }""", [method, path, body])


def test_eintragen(open_page):
    page = open_page()
    assert page.evaluate("document.cookie") == ""  # Skripte sehen den Token nicht
    new_store(page, "Aldi")
    new_store(page, "Rewe")

    # Mehrere Artikel nacheinander, der Cursor bleibt im Feld
    type_item(page, "Milch 1,5 l")
    expect(row(page, "Milch")).to_contain_text("1,5 l")
    expect(page.locator("#name")).to_be_focused()
    expect(page.locator("#name")).to_have_value("")
    type_item(page, "Hähnchenbrust")
    expect(page.locator(".group", has_text="Fleisch")).to_contain_text("Geflügel")

    # Vorschlag, eigene Menge und zweiter Laden in einem Schritt
    page.locator("#name").fill("Butter")
    expect(page.locator("#category option:checked")).to_contain_text("Milchprodukte")
    page.locator("#quantity").fill("250 g")
    page.locator("#also").get_by_role("button", name="Aldi").click()
    page.get_by_role("button", name="Hinzufügen").click()
    expect(page.locator("#message")).to_have_text("Butter eingetragen: Rewe, Aldi.")
    expect(row(page, "Butter")).to_contain_text("auch auf Aldi")
    expect(page.locator(".store", has_text="Aldi")).to_contain_text("1 offen")

    # Nichts doppelt
    type_item(page, "butter")
    expect(page.locator("#message")).to_have_text("butter steht schon auf: Rewe.")
    expect(page.locator("#list .row")).to_have_count(3)

    # Vorschlag antippen, die getippte Menge bleibt
    page.locator("#name").fill("2 hähn")
    page.get_by_role("button", name="+ Hähnchenbrust").click()
    expect(row(page, "Hähnchenbrust")).to_contain_text("2×")

    # Selbst gewählte Kategorie
    page.locator("#name").fill("Dings")
    page.locator("#category").select_option(label="🧻 Haushalt")
    page.keyboard.press("Tab")
    page.get_by_role("button", name="Hinzufügen").click()
    expect(page.locator(".group", has_text="Haushalt")).to_contain_text("Dings")


def test_text_bleibt_text(open_page):
    page = open_page()
    new_store(page, "<b>Rewe</b>")
    type_item(page, "<img src=x onerror=alert(1)>")
    expect(page.locator("#list .row")).to_contain_text("<img src=x onerror=alert(1)>")
    assert page.locator("#list img").count() == 0


def test_aendern_loeschen_zuruecknehmen(open_page):
    page = open_page()
    new_store(page, "Rewe")
    type_item(page, "Milch 1 l")
    page.get_by_role("button", name="Milch ändern").click()
    dialog = page.locator("#item-dialog")
    dialog.get_by_label("Artikel", exact=True).fill("Hafermilch")
    dialog.get_by_label("Menge").fill("")
    dialog.get_by_label("Notiz").fill("ohne Zucker")
    dialog.get_by_role("button", name="Speichern").click()
    expect(row(page, "Hafermilch")).to_contain_text("ohne Zucker")
    expect(row(page, "Hafermilch")).not_to_contain_text("1 l")

    page.get_by_role("button", name="Hafermilch von der Liste nehmen").click()
    expect(page.locator("#list")).to_contain_text("Auf dieser Liste steht nichts.")
    page.get_by_role("button", name="Rückgängig").click()
    expect(row(page, "Hafermilch")).to_contain_text("ohne Zucker")


def test_abgehakte_wegwischen(open_page):
    page = open_page()
    new_store(page, "Rewe")
    for name in ("Milch", "Brot"):
        type_item(page, name)
        expect(row(page, name)).to_be_visible()
    for item in api(page, "GET", "/sync?since=0")["items"]:
        api(page, "POST", f"/items/{item['id']}/done", {"version": item["version"], "done": True})
    chips = page.locator("#quick .chip")
    expect(chips).to_have_count(2)

    def swipe(name, distance):
        box = page.get_by_role("button", name=f"+ {name}").bounding_box()
        x, y = box["x"] + box["width"] / 2, box["y"] + box["height"] / 2
        page.mouse.move(x, y)
        page.mouse.down()
        page.mouse.move(x - distance, y, steps=8)
        page.mouse.up()

    # Zu kurz gewischt: nichts passiert, auch nicht das Eintragen
    swipe("Milch", 30)
    expect(chips).to_have_count(2)
    expect(page.locator("#list .row")).to_have_count(0)

    swipe("Milch", 120)
    expect(chips).to_have_text(["+ Brot"])
    expect(page.locator("#message")).to_have_text("Milch aus „Zuletzt abgehakt“ entfernt.")
    expect(page.locator("#undo")).to_be_hidden()
    expect(page.locator("#list .row")).to_have_count(0)

    # Antippen setzt wie bisher wieder auf die Liste
    page.get_by_role("button", name="+ Brot").click()
    expect(row(page, "Brot")).to_be_visible()


def test_angebote(open_page):
    page = open_page()
    page.clock.set_fixed_time("2026-12-25T12:00:00")
    new_store(page, "Aldi")
    new_store(page, "Rewe")
    entry = page.locator("#offer")
    badge = lambda name: row(page, name).locator(".badge")

    page.locator("#name").fill("Butter")
    entry.get_by_role("button", name="Diese Woche").click()
    expect(page.locator("#offer-hint")).to_contain_text("Bis Sonntag, 27.12.")
    page.locator("#also").get_by_role("button", name="Aldi").click()
    page.get_by_role("button", name="Hinzufügen").click()
    expect(badge("Butter")).to_have_text("% bis So")
    expect(entry.get_by_role("button", name="Kein Angebot")).to_have_attribute("aria-pressed", "true")  # nur für einen Artikel
    offers = {i["storeId"]: i["offer"] for i in api(page, "GET", "/sync?since=0")["items"]}
    assert sorted(map(str, offers.values())) == ["2026-12-21", "None"]  # nicht für „Auch auf“

    # Nachtragen, wenn der Artikel schon auf der Liste steht
    type_item(page, "Brot")
    expect(row(page, "Brot")).to_be_visible()
    expect(badge("Brot")).to_have_count(0)
    page.locator("#name").fill("Brot")
    entry.get_by_role("button", name="Ohne Ende").click()
    page.get_by_role("button", name="Hinzufügen").click()
    expect(page.locator("#message")).to_have_text("Brot steht schon auf: Rewe. Angebot übernommen.")
    expect(badge("Brot")).to_have_text("%")

    # Ändern, von der Liste nehmen und zurückholen
    dialog = page.locator("#item-dialog")
    page.get_by_role("button", name="Brot ändern").click()
    dialog.get_by_role("button", name="Nächste Woche").click()
    expect(dialog).to_contain_text("Von Montag, 28.12. bis Sonntag, 3.1.")
    if folder := os.environ.get("WEB_SCREENSHOTS"):
        page.screenshot(path=f"{folder}/angebot-aendern.png")
    dialog.get_by_role("button", name="Speichern").click()
    expect(badge("Brot")).to_have_text("% ab Mo")
    page.get_by_role("button", name="Brot von der Liste nehmen").click()
    page.get_by_role("button", name="Rückgängig").click()
    expect(badge("Brot")).to_have_text("% ab Mo")

    # Mit Datum: ohne „Bis“ wird nichts gespeichert, ohne „Von“ gilt es ab sofort
    page.locator("#name").fill("Kaffee")
    entry.get_by_role("button", name="Datum").click()
    page.get_by_role("button", name="Hinzufügen").click()
    expect(page.locator("#message")).to_contain_text("letzten Tag")
    page.locator("#offer-from").fill("2027-01-09")
    page.locator("#offer-to").fill("2027-01-07")
    expect(page.locator("#offer-hint")).to_contain_text("„Von“ liegt nach „Bis“.")
    page.locator("#offer-from").fill("2027-01-07")
    page.locator("#offer-to").fill("2027-01-09")
    expect(page.locator("#offer-hint")).to_have_text("Von Donnerstag, 7.1. bis Samstag, 9.1.")
    expect(page.locator("#message")).to_have_text("")
    start, end = page.locator("#offer-from").bounding_box(), page.locator("#offer-to").bounding_box()
    assert start["x"] + start["width"] < end["x"] and start["width"] <= 150, "die Felder ragen nicht ineinander"
    if folder := os.environ.get("WEB_SCREENSHOTS"):
        page.screenshot(path=f"{folder}/angebot-datum.png")
    page.get_by_role("button", name="Hinzufügen").click()
    expect(badge("Kaffee")).to_have_text("% ab 7.1.")
    expect(page.locator("#offer-dates")).to_be_hidden()
    page.get_by_role("button", name="Kaffee ändern").click()
    expect(dialog.get_by_label("Bis")).to_have_value("2027-01-09")
    dialog.get_by_label("Von").fill("")
    dialog.get_by_role("button", name="Speichern").click()
    expect(badge("Kaffee")).to_have_text("% bis 9.1.")
    assert "2026-12-25/2027-01-09" in [i["offer"] for i in api(page, "GET", "/sync?since=0")["items"]]

    # In der Woche darauf, ohne dass jemand etwas ändert
    page.clock.set_fixed_time("2026-12-28T08:00:00")
    page.evaluate("document.dispatchEvent(new Event('visibilitychange'))")
    expect(badge("Butter")).to_have_text("% vorbei")
    expect(badge("Brot")).to_have_text("% bis So")
    page.locator("#name").fill("Milch")
    entry.get_by_role("button", name="Diese Woche").click()
    if folder := os.environ.get("WEB_SCREENSHOTS"):
        page.screenshot(path=f"{folder}/angebot.png")
    page.get_by_role("button", name="Butter ändern").click()
    expect(dialog).to_contain_text("Das Angebot galt bis Sonntag, 27.12.")
    dialog.get_by_role("button", name="Kein Angebot").click()
    dialog.get_by_role("button", name="Speichern").click()
    expect(badge("Butter")).to_have_count(0)


def test_angebotspreis(open_page):
    page = open_page()
    page.clock.set_fixed_time("2026-12-25T12:00:00")
    new_store(page, "Aldi")
    new_store(page, "Rewe")
    entry, price, name = page.locator("#offer"), page.locator("#offer-price"), page.locator("#name")
    add = page.get_by_role("button", name="Hinzufügen")
    badge = lambda item: row(page, item).locator(".badge")
    pressed = lambda label: expect(entry.get_by_role("button", name=label)).to_have_attribute("aria-pressed", "true")

    # Das Feld erscheint erst mit einem Zeitraum, der Preis gilt nicht für „Auch auf“
    expect(price).to_be_hidden()
    name.fill("Butter")
    entry.get_by_role("button", name="Diese Woche").click()
    price.fill("1,4,9")
    add.click()
    expect(page.locator("#message")).to_contain_text("Den Preis bitte so eingeben")
    price.fill("1,5")
    entry.get_by_role("button", name="Nächste Woche").click()
    expect(price).to_have_value("1,5")
    page.locator("#also").get_by_role("button", name="Aldi").click()
    add.click()
    expect(badge("Butter")).to_have_text("% 1,50 € ab Mo")
    expect(price).to_be_hidden()
    assert sorted(str(i["price"]) for i in api(page, "GET", "/sync?since=0")["items"]) == ["1.50", "None"]

    # Mit eintippen: heißt ohne Auswahl „diese Woche“, die Menge geht weiterhin
    name.fill("Milch 2 l 1,09")
    pressed("Diese Woche")
    expect(price).to_have_value("1,09")
    if folder := os.environ.get("WEB_SCREENSHOTS"):
        page.screenshot(path=f"{folder}/angebotspreis.png")
    name.press("Enter")
    expect(badge("Milch")).to_have_text("% 1,09 € bis So")
    expect(row(page, "Milch")).to_contain_text("2 l")

    # Ein bekannter Artikel behält den Preis beim Antippen
    name.fill("But 0,99")
    page.get_by_role("button", name="+ Butter").click()
    expect(badge("Butter")).to_have_text("% 0,99 € bis So")

    # Im Feld ändern und „Kein Angebot“ nehmen den Preis aus dem Namen
    name.fill("Brot 1,99")
    price.fill("1,79")
    expect(name).to_have_value("Brot")
    pressed("Diese Woche")
    name.fill("Brot 1,99")
    entry.get_by_role("button", name="Kein Angebot").click()
    expect(name).to_have_value("Brot")
    expect(price).to_be_hidden()
    add.click()
    expect(row(page, "Brot")).to_be_visible()
    expect(badge("Brot")).to_have_count(0)

    # Ändern, zurückholen und entfernen
    dialog = page.locator("#item-dialog")
    page.get_by_role("button", name="Milch ändern").click()
    expect(dialog.get_by_label("Preis")).to_have_value("1,09")
    dialog.get_by_label("Preis").fill("0,95")
    if folder:
        page.screenshot(path=f"{folder}/angebotspreis-aendern.png")
    dialog.get_by_role("button", name="Speichern").click()
    expect(badge("Milch")).to_have_text("% 0,95 € bis So")
    page.get_by_role("button", name="Milch von der Liste nehmen").click()
    page.get_by_role("button", name="Rückgängig").click()
    expect(badge("Milch")).to_have_text("% 0,95 € bis So")
    page.get_by_role("button", name="Milch ändern").click()
    dialog.get_by_role("button", name="Kein Angebot").click()
    dialog.get_by_role("button", name="Speichern").click()
    expect(badge("Milch")).to_have_count(0)

    # Vorbei: ohne Preis
    page.clock.set_fixed_time("2026-12-28T08:00:00")
    page.evaluate("document.dispatchEvent(new Event('visibilitychange'))")
    expect(badge("Butter")).to_have_text("% vorbei")


def test_suche(open_page):
    page = open_page()
    new_store(page, "Aldi")
    for item in ("Kaffee", "Milch 1 l", "Filter (Größe 4)"):
        type_item(page, item)
        expect(page.locator("#name")).to_have_value("")
    new_store(page, "Rewe")
    for item in ("Hafermilch", "Kakao", "Brot"):
        type_item(page, item)
        expect(page.locator("#name")).to_have_value("")
    items = {}
    data = api(page, "GET", "/sync?since=0")
    names = {p["id"]: p["name"] for p in data["products"]}
    for i in data["items"]:
        items[names[i["productId"]]] = i
    api(page, "PATCH", f"/items/{items['Kakao']['id']}", {"version": items["Kakao"]["version"], "note": "für heiße Milch"})
    api(page, "POST", f"/items/{items['Milch']['id']}/done", {"version": items["Milch"]["version"], "done": True})
    expect(row(page, "Kakao")).to_contain_text("heiße Milch")
    expect(page.locator(".store", has_text="Aldi")).to_contain_text("2 offen")

    search, hits, modes = page.locator("#search"), page.locator("#list .hit"), page.locator("#search-modes")
    search.fill("  MILCH ")
    expect(page.get_by_role("heading", level=1)).to_have_text("Suche")
    expect(page.locator("#entry")).to_be_hidden()
    expect(page.locator("#list h2")).to_have_text(["AAldi", "RRewe"])
    expect(hits).to_have_count(3)
    expect(hits.filter(has_text="Kakao").locator("mark")).to_have_text("Milch")
    expect(hits.first).to_contain_text("abgehakt")
    folder = os.environ.get("WEB_SCREENSHOTS")
    if folder:
        page.screenshot(path=f"{folder}/suche.png")
    page.set_viewport_size({"width": 507, "height": 820})  # geteilter Bildschirm: die Läden machen den Treffern Platz
    expect(page.locator("#stores")).to_be_hidden()
    if folder:
        page.screenshot(path=f"{folder}/suche-geteilt.png")
    page.set_viewport_size(IPAD["viewport"])
    modes.get_by_role("button", name="Notizen · 1").click()
    expect(hits).to_have_count(1)
    modes.get_by_role("button", name="Artikel · 2").click()
    expect(hits).to_have_count(2)
    modes.get_by_role("button", name="Alle · 3").click()

    # Änderungen von anderen Geräten erscheinen, während die Suche offen ist
    api(page, "POST", "/items", {"storeId": items["Brot"]["storeId"], "name": "Milchreis"})
    expect(hits).to_have_count(4)
    expect(search).to_be_visible()

    # Offener Treffer: Laden öffnet sich, die Zeile ist hervorgehoben
    hits.filter(has_text="Hafermilch").click()
    expect(page.get_by_role("heading", level=1)).to_have_text("Rewe")
    expect(search).to_have_value("")
    expect(page.locator("#list .row.found")).to_contain_text("Hafermilch")

    # Abgehakter Treffer: steht im richtigen Laden zum Eintragen bereit
    search.fill("milch")
    hits.filter(has_text="abgehakt").click()
    expect(page.get_by_role("heading", level=1)).to_have_text("Aldi")
    expect(page.locator("#name")).to_have_value("Milch")
    page.get_by_role("button", name="Hinzufügen").click()
    expect(row(page, "Milch")).to_be_visible()

    # Sonderzeichen sind Text, nichts gefunden, beenden
    search.fill("(größe 4")
    expect(hits.locator("mark")).to_have_text("(Größe 4")
    search.fill("gibtsnicht")
    expect(page.locator("#list")).to_have_text("Nichts gefunden.")
    page.get_by_role("button", name="Suche beenden").click()
    expect(page.get_by_role("heading", level=1)).to_have_text("Aldi")
    expect(page.locator("#entry")).to_be_visible()


def test_zwei_geraete_gleichzeitig(open_page):
    a, b = open_page("iPad"), open_page("Zweites")
    new_store(a, "Rewe")
    expect(b.get_by_role("heading", level=1)).to_have_text("Rewe")
    type_item(b, "Brot")
    expect(row(a, "Brot")).to_be_visible()

    # Das zweite Gerät ändert den Eintrag, während er hier offen ist
    a.get_by_role("button", name="Brot ändern").click()
    item = api(b, "GET", "/sync?since=0")["items"][0]
    api(b, "PATCH", f"/items/{item['id']}", {"version": item["version"], "note": "geschnitten"})
    a.locator("#item-quantity").fill("2")
    save = a.locator("#item-dialog").get_by_role("button", name="Speichern")
    save.click()
    if a.locator("#item-dialog").is_visible():  # je nach Tempo mit oder ohne Rückfrage
        a.wait_for_timeout(500)
        if a.locator("#item-dialog").is_visible():
            save.click()
    expect(row(a, "Brot")).to_contain_text("2 · geschnitten")

    # Abgehakt wird am Handy. Hier erscheint der Artikel zum Wiederholen
    item = api(b, "GET", "/sync?since=0")["items"][0]
    api(b, "POST", f"/items/{item['id']}/done", {"version": item["version"], "done": True})
    expect(row(a, "Brot")).to_have_count(0)
    a.get_by_role("button", name="+ Brot").click()
    expect(row(a, "Brot")).to_be_visible()

    # Abmelden aus der Ferne
    a.get_by_role("button", name="Geräte und Design").click()
    version = (ROOT / "VERSION").read_text(encoding="utf-8").strip()
    expect(a.locator("#version")).to_have_text(f"Version {version}")
    a.on("dialog", lambda d: d.accept())
    a.locator("#devices .row", has_text="Zweites").get_by_role("button", name="Abmelden").click()
    expect(b.get_by_role("button", name="Koppeln")).to_be_visible(timeout=20_000)


def test_logo(open_page, tmp_path):
    page = open_page()
    new_store(page, "Rewe")
    tile = page.locator("#stores .tile")
    expect(tile).to_have_text("R")
    # Ein großes, verrauschtes Bild muss für den Server verkleinert werden
    data = page.evaluate("""() => {
        const c = Object.assign(document.createElement('canvas'), {width: 700, height: 500});
        const g = c.getContext('2d'), d = g.createImageData(700, 500);
        for (let i = 0; i < d.data.length; i++) d.data[i] = i % 4 === 3 ? 255 : Math.random() * 256;
        g.putImageData(d, 0, 0);
        return c.toDataURL('image/png').split(',')[1];
    }""")
    (tmp_path / "foto.png").write_bytes(base64.b64decode(data))
    (tmp_path / "kein-bild.png").write_text("Text")
    dialog = page.locator("#store-dialog")

    page.get_by_role("button", name="Ändern", exact=True).click()
    page.locator("#logo-file").set_input_files(tmp_path / "kein-bild.png")
    expect(dialog.get_by_role("alert")).to_have_text("Dieses Bild lässt sich nicht öffnen.")
    page.locator("#logo-file").set_input_files(tmp_path / "foto.png")
    expect(page.locator("#logo-preview canvas")).to_be_visible()
    dialog.get_by_role("button", name="Speichern").click()
    expect(page.locator("#stores img.logo")).to_be_visible()
    page.wait_for_function("document.querySelector('#stores img.logo').naturalWidth === 192")
    expect(page.locator("#store-symbol img.logo")).to_be_visible()
    # Das Logo macht die Kopfzeile nicht höher
    assert page.evaluate("""() => {
        const header = document.querySelector('header'), symbol = document.getElementById('store-symbol');
        const height = header.offsetHeight;
        symbol.hidden = true;
        const without = header.offsetHeight;
        symbol.hidden = false;
        return height === without;
    }""")
    if folder := os.environ.get("WEB_SCREENSHOTS"):
        page.screenshot(path=f"{folder}/kopfzeile.png")

    page.get_by_role("button", name="Ändern", exact=True).click()
    if folder := os.environ.get("WEB_SCREENSHOTS"):
        page.screenshot(path=f"{folder}/logo.png")
    dialog.get_by_role("button", name="Entfernen").click()
    page.get_by_label("Webseite, von der das Logo kommt").fill("quatsch")
    dialog.get_by_role("button", name="Speichern").click()
    expect(page.locator("#message")).to_contain_text("Bitte eine Webseite wie")
    expect(page.locator("#stores img.logo")).to_be_visible()  # ohne Ersatz bleibt das alte Logo

    page.get_by_role("button", name="Ändern", exact=True).click()
    dialog.get_by_role("button", name="Entfernen").click()
    dialog.get_by_role("button", name="Speichern").click()
    expect(tile).to_have_text("R")


def test_ohne_verbindung_geht_nichts_verloren(open_page, server):
    page = open_page()
    new_store(page, "Rewe")
    server.stop()
    expect(page.locator("#state")).to_contain_text("offline", timeout=15_000)
    type_item(page, "Milch")
    expect(page.locator("#message")).to_contain_text("Nicht gespeichert.", timeout=20_000)
    expect(page.locator("#name")).to_have_value("Milch")
    server.start()
    expect(page.locator("#state")).to_contain_text("synchron", timeout=30_000)
    page.get_by_role("button", name="Hinzufügen").click()
    expect(row(page, "Milch")).to_be_visible()
    page.reload()
    expect(row(page, "Milch")).to_be_visible()


@pytest.mark.parametrize("name, width, height, dark", [
    ("quer", 1180, 820, False), ("hoch", 820, 1180, False), ("dunkel", 1180, 820, True), ("geteilt", 507, 820, False),
])
def test_ansichten(open_page, name, width, height, dark):
    page = open_page(viewport={"width": width, "height": height}, color_scheme="dark" if dark else "light")
    for store, items in {"Aldi": ["Butter"], "Drogerie": ["Zahnpasta"],
                         "Rewe": ["2 Paprika rot", "Zwiebeln 1 kg", "Butter", "Hähnchenbrust 500 g", "Vollkornbrot", "Milch 1,5 l"]}.items():
        new_store(page, store)
        for item in items:
            type_item(page, item)
            expect(page.locator("#name")).to_have_value("")
    last = api(page, "GET", "/sync?since=0")["items"][-1]
    api(page, "POST", f"/items/{last['id']}/done", {"version": last["version"], "done": True})
    expect(page.get_by_role("button", name="+ Milch")).to_be_visible()
    assert page.evaluate("document.documentElement.scrollWidth <= innerWidth")
    if folder := os.environ.get("WEB_SCREENSHOTS"):
        page.screenshot(path=f"{folder}/{name}.png", full_page=True)
        page.get_by_role("button", name="Geräte und Design").click()
        expect(page.locator("#devices .row")).to_have_count(1)
        page.screenshot(path=f"{folder}/{name}-geraete.png")
        page.get_by_role("button", name="Fertig").click()
        page.get_by_role("button", name="Butter ändern").click()
        page.screenshot(path=f"{folder}/{name}-aendern.png")


def test_rechenregeln_wie_auf_dem_server(open_page):
    page = open_page()
    result = page.evaluate("""async ({suggestions, sameProduct, prices}) => {
        const logic = await import('/logic.js');
        const categories = (await (await fetch('/api/v1/sync?since=0')).json()).categories;
        return {
            suggestions: suggestions.map(([name]) => [name, logic.suggestCategory(name, categories)?.name ?? null]),
            same: sameProduct.every(([a, b]) => logic.nameKey(a) === logic.nameKey(b)),
            entries: ['2 Paprika', '500 g Hack', 'Milch 1,5 l', 'Milch 3,5%', '7up', 'Brot'].map((t) => {
                const e = logic.parseEntry(t); return [e.name, e.quantity]; }),
            prices: prices.map(([t]) => { const e = logic.parseEntry(t); return [t, e.name, e.quantity, e.price]; }),
            missed: ['2027-01-01', '2026-12-31', '2026-12-28', null].map((d) => logic.missedLabel(d, new Date(2027, 0, 1))),
        };
    }""", CASES)
    assert result["suggestions"] == CASES["suggestions"] and result["same"]
    assert result["prices"] == CASES["prices"]
    assert result["missed"] == ["heute nicht bekommen", "gestern nicht bekommen", "am 28.12. nicht bekommen", None]
    assert result["entries"] == [["Paprika", "2×"], ["Hack", "500 g"], ["Milch", "1,5 l"], ["Milch 3,5%", None], ["7up", None], ["Brot", None]]
