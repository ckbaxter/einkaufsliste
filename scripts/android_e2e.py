#!/usr/bin/env python3
"""Spielt die App im laufenden Emulator gegen einen echten Server durch: scripts/android_e2e.py <apk>

Geprüft wird, was Unit-Tests nicht sehen: Kopplung, Live-Aktualisierung, Abhaken auf mehreren Listen, Offline-Betrieb
über einen Neustart hinweg, Senden im Hintergrund, Gangfolge, Design und das Sperren des Geräts. Bildschirmfotos landen in e2e/.

Getestet wird die unveränderte Release-Variante. Sie spricht nur HTTPS und vertraut nur den Zertifikaten des Systems,
deshalb bekommt der Emulator eine Wegwerf-Zertifizierungsstelle. Das geht nur mit Root, also mit einem Image ohne
Play Store (google_apis). Braucht adb, openssl und die Pakete aus app/requirements.txt.
"""
import atexit
import json
import os
import re
import ssl
import struct
import subprocess
import sys
import tempfile
import time
import urllib.request
import zlib
import xml.etree.ElementTree as ET
from datetime import date, timedelta
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
APP = "de.ckbaxter.einkaufsliste"
SHOTS = Path("e2e")
WORK = Path(tempfile.mkdtemp(prefix="e2e-"))
PORT = 8443
ENV = {**os.environ, "EINKAUFSLISTE_DATA_DIR": str(WORK / "data"), "PYTHONPATH": str(ROOT / "app")}


# ---------- Zertifikate ----------

def openssl(*args):
    return subprocess.run(["openssl", *args], check=True, capture_output=True, text=True, cwd=WORK).stdout


def make_certificates():
    """Zertifizierungsstelle und Server-Zertifikat. 10.0.2.2 ist im Emulator der Rechner, auf dem er läuft."""
    openssl("req", "-x509", "-newkey", "rsa:2048", "-nodes", "-days", "2", "-subj", "/CN=Einkaufsliste Testlauf",
            "-addext", "keyUsage=critical,keyCertSign", "-keyout", "ca.key", "-out", "ca.pem")
    openssl("req", "-newkey", "rsa:2048", "-nodes", "-subj", "/CN=10.0.2.2", "-keyout", "server.key", "-out", "server.csr")
    (WORK / "server.ext").write_text("subjectAltName=IP:10.0.2.2,IP:127.0.0.1\nextendedKeyUsage=serverAuth\n")
    openssl("x509", "-req", "-days", "2", "-in", "server.csr", "-CA", "ca.pem", "-CAkey", "ca.key", "-CAcreateserial",
            "-extfile", "server.ext", "-out", "server.pem")


# Die Zertifikate des Systems sind schreibgeschützt, deshalb wird eine Kopie mit unserem Zertifikat darübergelegt.
# Seit Android 14 liegen sie in einem Modul: Dort muss die Kopie auch in die Umgebung von Zygote, aus der jede App startet.
TRUST = """set -e
system=/system/etc/security/cacerts
module=/apex/com.android.conscrypt/cacerts
source=$system
if [ -d $module ]; then source=$module; fi
mkdir -p /data/local/tmp/cacerts
cp $source/* /data/local/tmp/cacerts/
mount -t tmpfs tmpfs $system
cp /data/local/tmp/cacerts/* /data/local/tmp/{name} $system/
chown root:root $system/*
chmod 644 $system/*
chcon u:object_r:system_file:s0 $system $system/*
if [ -d $module ]; then
  for pid in $(pidof zygote64) $(pidof zygote); do
    nsenter --mount=/proc/$pid/ns/mnt -- /bin/mount --bind $system $module
  done
fi
"""


def trust_certificate():
    name = openssl("x509", "-in", "ca.pem", "-noout", "-subject_hash_old").strip() + ".0"
    (WORK / name).write_text((WORK / "ca.pem").read_text())
    (WORK / "trust.sh").write_text(TRUST.replace("{name}", name))
    adb("root")
    time.sleep(3)
    adb("wait-for-device")
    adb("push", str(WORK / name), f"/data/local/tmp/{name}")
    adb("push", str(WORK / "trust.sh"), "/data/local/tmp/trust.sh")
    result = subprocess.run(["adb", "shell", "sh", "/data/local/tmp/trust.sh"], capture_output=True, text=True)
    if result.returncode:
        sys.exit(f"✗ Zertifikat lässt sich nicht einrichten: {result.stdout}{result.stderr}")


# ---------- Server ----------

class Server:
    def start(self):
        self.process = subprocess.Popen([sys.executable, "-m", "uvicorn", "einkaufsliste.main:app", "--port", str(PORT),
                                         "--ssl-keyfile", WORK / "server.key", "--ssl-certfile", WORK / "server.pem",
                                         "--timeout-graceful-shutdown", "1", "--log-level", "warning"], env=ENV)
        atexit.register(self.process.kill)  # sonst hielte der Server den CI-Schritt nach einem Fehler offen
        wait("Server startet", lambda: call("GET", "/health"))

    def stop(self):
        self.process.terminate()
        self.process.wait(15)


TOKEN = None


def call(method, path, body=None):
    request = urllib.request.Request(f"https://127.0.0.1:{PORT}/api/v1{path}", method=method,
                                     data=json.dumps(body).encode() if body is not None else None,
                                     headers={"Content-Type": "application/json", "Authorization": f"Bearer {TOKEN}"})
    try:
        with urllib.request.urlopen(request, timeout=5, context=ssl.create_default_context(cafile=WORK / "ca.pem")) as r:
            return json.loads(r.read() or "null")
    except OSError as e:
        if getattr(e, "code", None):
            raise RuntimeError(f"{method} {path}: {e.code}") from e
        return None


def magenta_png():
    """Einfarbiges Bild in Magenta, das sonst nirgends in der App vorkommt."""
    def chunk(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data))
    size = 128
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", size, size, 8, 2, 0, 0, 0))
           + chunk(b"IDAT", zlib.compress((b"\0" + b"\xff\x00\xff" * size) * size)) + chunk(b"IEND", b""))


def upload_logo(store):
    png = magenta_png()
    request = urllib.request.Request(f"https://127.0.0.1:{PORT}/api/v1/stores/{store['id']}/logo", method="PUT", data=png,
                                     headers={"Content-Type": "image/png", "Authorization": f"Bearer {TOKEN}"})
    urllib.request.urlopen(request, timeout=5, context=ssl.create_default_context(cafile=WORK / "ca.pem")).close()


def fake_card_image():
    """Macht aus der App-Karte eine mit Bild. Die Bildauswahl gehört Android und sieht je nach Version anders aus."""
    (WORK / "karte.png").write_bytes(magenta_png())
    adb("push", str(WORK / "karte.png"), "/data/local/tmp/karte.png")
    (WORK / "karte.sh").write_text(f"""set -e
cd /data/data/{APP}
mkdir -p files/karten
cp /data/local/tmp/karte.png files/karten/test
chown -R $(stat -c %u:%g files) files/karten
chcon -R $(stat -c %C files) files/karten
prefs=shared_prefs/einkaufsliste.xml
sed 's/&quot;app&quot;:&quot;com.android.settings&quot;/\\&quot;image\\&quot;:\\&quot;test\\&quot;/' $prefs > /data/local/tmp/prefs.xml
grep -q 'image&quot;:&quot;test' /data/local/tmp/prefs.xml
cat /data/local/tmp/prefs.xml > $prefs
""")
    adb("push", str(WORK / "karte.sh"), "/data/local/tmp/karte.sh")
    result = subprocess.run(["adb", "shell", "sh", "/data/local/tmp/karte.sh"], capture_output=True, text=True)
    if result.returncode:
        sys.exit(f"✗ Bild der Kundenkarte lässt sich nicht ablegen: {result.stdout}{result.stderr}")


def logo_visible():
    pixels = subprocess.run(["adb", "exec-out", "screencap"], check=False, capture_output=True).stdout  # RGBA
    return pixels.count(b"\xff\x00\xff\xff") > 200


def new_code():
    out = subprocess.run([sys.executable, "-m", "einkaufsliste.cli", "new-code"], env=ENV, check=True,
                         capture_output=True, text=True).stdout
    return re.search(r"\d{6}", out).group(0)


def server_items(store):
    """Artikelname → Eintrag, wie der Server ihn kennt."""
    data = call("GET", "/sync") or {"products": [], "items": []}
    names = {p["id"]: p["name"] for p in data["products"]}
    return {names[i["productId"]]: i for i in data["items"] if i["storeId"] == store["id"] and not i["deletedAt"]}


# ---------- Emulator ----------

def adb(*args, check=True):
    return subprocess.run(["adb", *args], check=check, capture_output=True, text=True).stdout


def wait(what, probe, timeout=60):
    end = time.time() + timeout
    while time.time() < end:
        result = probe()
        if result:
            return result
        time.sleep(0.7)
    shot("fehler")
    print(adb("logcat", "-d", "-b", "crash", check=False)[-4000:])
    print("Sichtbar:", [n["text"] for n in nodes()])
    sys.exit(f"✗ Nicht eingetreten: {what}")


def nodes():
    adb("shell", "uiautomator", "dump", "/data/local/tmp/ui.xml", check=False)
    xml = adb("shell", "cat", "/data/local/tmp/ui.xml", check=False)
    try:
        root = ET.fromstring(xml)
    except ET.ParseError:
        return []
    found = []
    for n in root.iter("node"):
        x1, y1, x2, y2 = map(int, re.findall(r"-?\d+", n.get("bounds")))
        found.append({"text": n.get("text") or n.get("content-desc") or "", "class": n.get("class"),
                      "x": (x1 + x2) // 2, "y": (y1 + y2) // 2})
    return found


def find(text, exact=False):
    return next((n for n in nodes() if (n["text"] == text if exact else text in n["text"])), None)


def see(text, timeout=60):
    return wait(f"„{text}“ ist zu sehen", lambda: find(text), timeout)


def gone(text):
    wait(f"„{text}“ ist verschwunden", lambda: not find(text))


def tap(text, exact=False):
    n = wait(f"„{text}“ zum Antippen", lambda: find(text, exact))
    adb("shell", "input", "tap", str(n["x"]), str(n["y"]))
    time.sleep(0.8)


def long_press(text, exact=False):
    """Drückt lang auf einen Text, so wie die App zum Bearbeiten: ein kurzer Tipp würde den Artikel abhaken."""
    n = wait(f"„{text}“ zum langen Drücken", lambda: find(text, exact))
    adb("shell", "input", "swipe", str(n["x"]), str(n["y"]), str(n["x"]), str(n["y"]), "800")
    time.sleep(0.8)


def scroll_to(text, exact=False):
    """Nach unten blättern, bis der Text zu sehen ist. Listen zeichnen nur, was auf den Bildschirm passt."""
    for _ in range(8):
        if find(text, exact):
            return
        adb("shell", "input", "swipe", "270", "850", "270", "450", "500")
        time.sleep(1)
    see(text, timeout=5)


def type_text(text):
    adb("shell", "input", "text", text.replace(" ", "%s"))
    time.sleep(0.5)


def key(code):
    adb("shell", "input", "keyevent", str(code))
    time.sleep(0.5)


def hide_keyboard():
    if "mInputShown=true" in adb("shell", "dumpsys", "input_method"):
        key(4)


def fill(index, text):
    """Tippt in das n-te Textfeld und ersetzt dessen Inhalt."""
    n = [n for n in nodes() if n["class"] == "android.widget.EditText"][index]
    adb("shell", "input", "tap", str(n["x"]), str(n["y"]))
    time.sleep(0.8)
    key(123)  # ans Ende
    adb("shell", "input", "keyevent", *["67"] * 45)
    type_text(text)
    hide_keyboard()


def shot(name):
    SHOTS.mkdir(exist_ok=True)
    time.sleep(0.8)
    with open(SHOTS / f"{name}.png", "wb") as f:
        subprocess.run(["adb", "exec-out", "screencap", "-p"], stdout=f, check=False)


def resumed():
    """Die Seite, die gerade im Vordergrund ist, z. B. „com.android.settings/.Settings“."""
    return "\n".join(line for line in adb("shell", "dumpsys", "activity", "activities").splitlines() if "ResumedActivity" in line)


def launch():
    adb("shell", "am", "start", "-W", "-n", f"{APP}/.MainActivity")


def kill_app():
    """Beendet die App im Hintergrund so, wie Android es bei Speichermangel tut. Aufträge und Widgets bleiben."""
    def killed():
        adb("shell", "am", "kill", APP)
        return not adb("shell", "pidof", APP, check=False).strip()
    wait("Die App ist beendet", killed)


def add_widget(app_name, store):
    """Legt das Widget über die Auswahl des Startbildschirms ab. Der ist im Emulator auf Englisch."""
    key(3)
    time.sleep(2)
    for y in ("500", "700", "350"):  # eine freie Stelle suchen
        adb("shell", "input", "swipe", "270", y, "270", y, "1200")
        time.sleep(1.5)
        if find("Widgets", exact=True):
            break
        key(3)
    tap("Widgets", exact=True)
    time.sleep(3)
    for _ in range(12):
        if find(app_name, exact=True):
            break
        adb("shell", "input", "swipe", "270", "950", "270", "600", "500")
        time.sleep(1)
    tap(app_name, exact=True)
    time.sleep(2)
    shot(f"widget-auswahl-{store}")
    if int(adb("shell", "getprop", "ro.build.version.sdk")) < 34:
        # Ältere Startbildschirme haben keinen Knopf „Add“: das Widget gedrückt halten und auf die Seite ziehen
        scroll_to("Liste eines Ladens")  # unter dem letzten Eintrag der Auswahl klappt es außerhalb des Bildschirms auf
        n = wait("Das Widget steht zur Auswahl", lambda: find("Liste eines Ladens"))
        adb("shell", "input", "draganddrop", str(n["x"]), str(n["y"]), "270", "500", "2500")
    else:
        if not find("Add", exact=True):
            scroll_to("Liste eines Ladens")  # steht die App ganz unten, klappt es außerhalb des Bildschirms auf
            tap("Liste eines Ladens")
        scroll_to("Add", exact=True)
        tap("Add", exact=True)
    see("Welcher Laden?")
    tap(store, exact=True)
    shot(f"widget-laden-{store}")
    tap("Widget hinzufügen", exact=True)
    time.sleep(2)
    if find("Change widget settings"):
        key(3)  # Ältere Startbildschirme lassen den Rahmen zum Größenändern stehen, er verdeckt das Widget
        time.sleep(2)


def offer_weeks(monday):
    """„Diese Woche“ aus Sicht des Emulators. Seine Zeitzone kann um den Wochenwechsel eine Woche daneben liegen."""
    return [str(monday + timedelta(days=7 * n)) for n in (-1, 0, 1)]


def main():
    global TOKEN
    make_certificates()
    server = Server()
    server.start()
    pairing = call("POST", "/devices/pair", {"code": new_code(), "name": "Zweites Handy"})
    TOKEN = pairing["token"]

    print("Kopplung")
    adb("logcat", "-b", "all", "-c", check=False)
    trust_certificate()
    adb("install", "-r", sys.argv[1])
    launch()
    see("Einkaufsliste einrichten")
    fill(0, f"https://10.0.2.2:{PORT}")
    fill(1, new_code())
    fill(2, "Testhandy")
    shot("01-kopplung")
    tap("Koppeln", exact=True)
    # Der Starttest hat die App schon installiert, für Android ist das hier also ein Update
    see("Neu in Version 999.0.0")
    see("Testlauf: Neuerung nur im Test")
    shot("01-neuerungen")
    tap("Schließen", exact=True)
    see("Noch keine Läden")

    print("Änderungen von einem anderen Handy erscheinen von selbst")
    rewe, aldi, dm = (call("POST", "/stores", {"name": n, "color": c, "sortOrder": i}) for i, (n, c) in enumerate(
        [("Rewe", "#C62828"), ("Aldi", "#1565C0"), ("Drogerie", "#7B1FA2")]))
    for store, name, quantity in [(rewe, "Paprika rot", "2×"), (rewe, "Zwiebeln", "1 kg"), (rewe, "Butter", None),
                                  (rewe, "Hähnchenbrust", "500 g"), (rewe, "Vollkornbrot", None), (rewe, "Apfelsaft", "2 l"),
                                  (aldi, "Butter", "2×"), (aldi, "Mehl", None), (dm, "Zahnpasta", None)]:
        call("POST", "/items", {"storeId": store["id"], "name": name, "quantity": quantity})
    see("6 offen")
    upload_logo(rewe)
    wait("Das Logo erscheint in der Übersicht", logo_visible)
    shot("02-laeden")

    print("Eintippen mit Menge und Vorschlag, auch für einen zweiten Laden")
    tap("Rewe")
    see("Gut zu wissen")
    shot("02-tipp")
    tap("Weitere Tipps", exact=True)
    see("Außerhalb der App")
    shot("02-tipps")
    key(4)
    tap("Verstanden", exact=True)
    gone("Gut zu wissen")
    see("auch bei Aldi")
    wait("Das Logo steht auch neben dem Namen", logo_visible)
    tap("Artikel eintippen")
    type_text("Milch 2 l")
    key(66)
    wait("Milch kommt am Server an", lambda: server_items(rewe).get("Milch", {}).get("quantity") == "2 l")
    type_text("Mehl")
    see("Mehl")
    see("Auch auf")
    tap("Drogerie", exact=True)
    shot("03-vorschlaege")
    key(66)
    wait("Mehl kommt für beide Läden am Server an", lambda: "Mehl" in server_items(rewe) and "Mehl" in server_items(dm))
    hide_keyboard()
    gone("Kategorie ändern")
    gone("Eingetragen:")
    shot("04-liste")

    print("Abhaken auf mehreren Listen")
    tap("Butter abhaken")
    see("Butter auch woanders abhaken?")
    shot("05-abfrage")
    tap("Auch abhaken", exact=True)
    wait("Butter ist auf beiden Listen abgehakt",
         lambda: server_items(rewe)["Butter"]["done"] and server_items(aldi)["Butter"]["done"])

    print("Abhaken rückgängig machen")
    tap("Vollkornbrot abhaken")
    see("Vollkornbrot abgehakt")
    shot("05-rueckgaengig")
    tap("Rückgängig", exact=True)
    see("Vollkornbrot abhaken")
    wait("Vollkornbrot ist am Server wieder offen", lambda: not server_items(rewe)["Vollkornbrot"]["done"])
    if "KEEP_SCREEN_ON" not in adb("shell", "dumpsys", "window", "windows"):
        sys.exit("✗ Der Bildschirm bleibt bei offener Liste nicht an")

    print("Abgehakten Artikel wegwischen")
    scroll_to("Butter wieder auf die Liste")
    y = str(find("Butter wieder auf die Liste")["y"])
    adb("shell", "input", "swipe", "450", y, "40", y, "300")
    see("Butter entfernen?")  # nur beim ersten Mal
    shot("05-entfernen-frage")
    if "Butter" not in server_items(rewe):
        sys.exit("✗ Butter ist schon vor der Antwort entfernt")
    tap("Entfernen", exact=True)
    wait("Butter ist bei Rewe entfernt", lambda: "Butter" not in server_items(rewe))
    gone("Butter wieder auf die Liste")
    if not server_items(aldi)["Butter"]["done"]:
        sys.exit("✗ Butter ist auch bei Aldi verändert")
    for _ in range(3):  # wieder nach oben
        adb("shell", "input", "swipe", "270", "450", "270", "850", "300")
        time.sleep(1)

    print("Gibt's heute nicht")
    def swipe_onions():
        y = str(see("Zwiebeln abhaken")["y"])
        adb("shell", "input", "swipe", "450", y, "40", y, "300")
        see("Zwiebeln: heute nicht bekommen")
    swipe_onions()
    see("Was passiert bei")
    shot("05-heute-nicht-auswahl")
    tap("Morgen wieder zeigen", exact=True)
    see("Zwiebeln: morgen wieder")
    scroll_to("Zwiebeln zurück auf die Liste")
    shot("05-heute-nicht-liste")
    if find("Zwiebeln abhaken"):
        sys.exit("✗ Zwiebeln stehen noch bei den offenen Artikeln")
    wait("Der Server kennt den Tag", lambda: server_items(rewe)["Zwiebeln"]["missed"])
    tap("Zwiebeln zurück auf die Liste", exact=True)
    wait("Zwiebeln sind am Server wieder normal offen", lambda: server_items(rewe)["Zwiebeln"]["missed"] is None)
    onions = server_items(rewe)["Zwiebeln"]
    onions = call("PATCH", f"/items/{onions['id']}", {"version": onions["version"], "missed": "2026-01-05"})
    for _ in range(2):  # wieder nach oben
        adb("shell", "input", "swipe", "270", "450", "270", "850", "300")
        time.sleep(1)
    see("am 5.1. nicht bekommen")
    shot("05-heute-nicht-danach")
    call("PATCH", f"/items/{onions['id']}", {"version": onions["version"], "missed": ""})
    gone("am 5.1. nicht bekommen")

    print("Bearbeiten")
    long_press("Zwiebeln", exact=True)
    see("Artikel bearbeiten")
    shot("06-bearbeiten")
    key(4)
    gone("Artikel bearbeiten")

    print("Angebote")
    today = date.today()
    monday = today - timedelta(days=today.weekday())
    tap("Artikel eintippen")
    type_text("Honey")
    see("% Angebot")
    tap("Diese Woche", exact=True)
    see("gilt bis So")
    see("Tipp: Preis gleich mit angeben")
    shot("06-angebot-eintippen")
    tap("antippen = eintragen")  # ein neuer Artikel lässt sich in der Karte antippen
    wait("Das Angebot kommt am Server an",
         lambda: server_items(rewe).get("Honey", {}).get("offer") in offer_weeks(monday))
    hide_keyboard()
    gone("Kategorie ändern")
    call("POST", "/items", {"storeId": rewe["id"], "name": "Paprika rot", "offer": "open"})
    see("Paprika rot abhaken, im Angebot")
    key(4)
    see("2 Angebote")
    shot("06-angebot-uebersicht")
    tap("Rewe")
    call("POST", "/items", {"storeId": rewe["id"], "name": "Paprika rot", "offer": str(monday - timedelta(days=14))})
    call("POST", "/items", {"storeId": rewe["id"], "name": "Zwiebeln", "offer": str(monday + timedelta(days=7))})
    see("Paprika rot abhaken, Angebot abgelaufen")
    see("Zwiebeln abhaken, Angebot ab Montag")
    shot("06-angebot-liste")
    long_press("Paprika rot abhaken")
    see("Das Angebot galt bis Sonntag")
    shot("06-angebot-bearbeiten")
    tap("Kein Angebot", exact=True)
    tap("Speichern", exact=True)
    wait("Das Angebot ist am Server entfernt", lambda: server_items(rewe)["Paprika rot"]["offer"] is None)

    print("Karte beim Eintippen schließen und wieder öffnen")
    tap("Artikel eintippen")
    type_text("Butter")
    see("antippen = eintragen")
    shot("06-karte")
    hide_keyboard()
    key(4)
    gone("% Angebot")
    see("Butter")
    tap("Butter")  # das Eingabefeld
    see("% Angebot")
    adb("shell", "input", "keyevent", "123", *["67"] * 10)
    gone("% Angebot")

    print("Angebot mit Datum")
    tap("Artikel eintippen")
    type_text("Kiwi")
    tap("Datum", exact=True)
    see("Bis: wählen")
    tap("Nächster Monat", exact=True)
    month = (today.replace(day=1) + timedelta(days=32)).replace(day=1)
    name = ["Januar", "Februar", "März", "April", "Mai", "Juni", "Juli", "August", "September", "Oktober", "November",
            "Dezember"][month.month - 1]
    tap("Von: ab sofort", exact=True)
    tap(f"14. {name}", exact=True)
    tap(f"16. {name}", exact=True)
    shot("06-angebot-kalender")
    tap("OK", exact=True)
    see(f"Datum: 14.–16.{month.month}.")
    shot("06-angebot-datum")
    tap("Hinzufügen", exact=True)
    wait("Der Zeitraum kommt am Server an",
         lambda: server_items(rewe).get("Kiwi", {}).get("offer") == f"{month.replace(day=14)}/{month.replace(day=16)}")
    hide_keyboard()
    gone("Kategorie ändern")

    print("Angebotspreis")
    tap("Artikel eintippen")
    type_text("Kakao 1,49")  # Preis gleich mit eintippen, ohne Auswahl gilt „Diese Woche“
    see("gilt bis So")
    see("1,49")
    shot("06-preis-eintippen")
    tap("antippen = eintragen")
    wait("Der eingetippte Preis kommt am Server an", lambda: server_items(rewe).get("Kakao", {}).get("price") == "1.49")
    if server_items(rewe)["Kakao"]["offer"] not in offer_weeks(monday):
        sys.exit("✗ Der eingetippte Preis gilt nicht für diese Woche")
    hide_keyboard()
    gone("Kategorie ändern")
    see("Kakao abhaken, im Angebot für 1,49 €")
    tap("Artikel eintippen")
    type_text("Tofu")
    tap("Ohne Ende", exact=True)
    see("Angebotspreis in Euro")
    if find("Tipp: Preis"):
        sys.exit("✗ Der Tipp zum Preis kommt noch, obwohl er schon genutzt wurde")
    tap("Angebotspreis in Euro")
    type_text("2,5")
    shot("06-preis-feld")
    key(66)  # „Fertig“ im Preisfeld trägt einen neuen Artikel ein
    wait("Der Preis aus dem Feld kommt am Server an",
         lambda: [server_items(rewe).get("Tofu", {}).get(k) for k in ("offer", "price")] == ["open", "2.50"])
    hide_keyboard()
    gone("Kategorie ändern")
    shot("06-preis-liste")
    long_press("Kakao abhaken")
    scroll_to("Preis (freiwillig)")
    shot("06-preis-bearbeiten")
    key(4)
    gone("Artikel bearbeiten")
    for name in ("Honey", "Kiwi", "Kakao", "Tofu"):
        item = server_items(rewe)[name]
        call("DELETE", f"/items/{item['id']}?version={item['version']}")

    print("In einen anderen Laden verschieben")
    long_press("Zwiebeln", exact=True)
    see("Artikel bearbeiten")
    scroll_to("Aldi", exact=True)
    tap("Aldi", exact=True)
    scroll_to("Wird von Rewe zu Aldi verschoben")
    shot("06-verschieben")
    tap("Verschieben", exact=True)
    wait("Zwiebeln stehen mit Menge bei Aldi",
         lambda: server_items(aldi).get("Zwiebeln", {}).get("quantity") == "1 kg" and "Zwiebeln" not in server_items(rewe))
    if server_items(aldi)["Zwiebeln"]["offer"]:
        sys.exit("✗ Das Angebot ist mit in den anderen Laden umgezogen")

    print("Offline abhaken und hinzufügen, auch über einen Neustart der App hinweg")
    server.stop()
    see("offline")
    tap("Hähnchenbrust abhaken")
    tap("Artikel eintippen")
    type_text("Eier")
    key(66)
    hide_keyboard()
    see("2 Änderungen warten")
    shot("07-offline")
    adb("shell", "am", "force-stop", APP)
    launch()
    see("2 Änderungen warten")
    see("Eier")
    server.start()
    wait("Beides kommt am Server an", lambda: server_items(rewe)["Hähnchenbrust"]["done"] and "Eier" in server_items(rewe))
    see("synchron")

    print("Senden im Hintergrund, nachdem Android die App beendet hat")
    server.stop()
    see("offline")
    tap("Artikel eintippen")
    type_text("Eier 10 stk")
    key(66)
    hide_keyboard()
    see("1 Änderung wartet")
    key(3)  # Startbildschirm

    def sent():
        # Sofort starten, statt auf den nächsten Versuch zu warten. Die 1 ist die JOB_ID aus SendJob.kt
        adb("shell", "cmd", "jobscheduler", "run", "-f", APP, "1", check=False)
        return server_items(rewe)["Eier"]["quantity"] == "10 stk"

    kill_app()
    server.start()
    wait("Die Menge kommt ohne die App am Server an", sent)
    launch()
    see("synchron")
    see("10 stk")

    print("Gangfolge")
    tap("Mehr", exact=True)
    tap("Gangfolge sortieren")
    first, target = see("Obst verschieben"), see("Milchprodukte & Eier verschieben")
    adb("shell", "input", "swipe", str(first["x"]), str(first["y"]), str(first["x"]), str(target["y"] + 20), "2500")
    see("gilt nur auf diesem Handy")
    wait("Obst steht hinter den Milchprodukten",
         lambda: find("Obst verschieben")["y"] > find("Milchprodukte & Eier verschieben")["y"])
    shot("08-gangfolge")
    key(4)

    print("Logo ist nach dem Neustart ohne Server da, Dialog zum Ändern")
    key(4)
    server.stop()
    adb("shell", "am", "force-stop", APP)
    launch()
    see("offline")
    wait("Das Logo ist auch offline da", logo_visible)
    server.start()
    see("synchron")
    tap("Neuer Laden")
    see("Webseite für das Logo")
    shot("09-neuer-laden")
    tap("Abbrechen", exact=True)

    print("Design und Geräte")
    tap("Einstellungen", exact=True)
    shot("09-einstellungen")
    tap("Dunkel", exact=True)
    shot("10-einstellungen-dunkel")
    scroll_to("Geräte", exact=True)
    tap("Geräte", exact=True)
    see("Zweites Handy")
    shot("11-geraete-dunkel")
    key(4)
    server_version = call("GET", "/health")["version"]
    scroll_to(server_version, exact=True)  # die Beschriftung allein kann schon am Rand stehen, wenn der Wert noch fehlt
    for version in ("999.0.0", server_version):
        wait(f"Version {version} ist zu sehen", lambda: find(version, exact=True))
    shot("11-version-dunkel")
    scroll_to("Was ist neu?", exact=True)
    tap("Was ist neu?", exact=True)
    see("Version 999.0.0 · 02.01.2026")
    shot("11-was-ist-neu-dunkel")
    tap("Schließen", exact=True)
    key(4)
    tap("Rewe")
    see("Artikel eintippen")
    scroll_to("Zuletzt abgehakt")
    shot("12-liste-dunkel")

    print("Laden über das App-Symbol öffnen und gleich lostippen")
    wait("Die Läden sind beim App-Symbol hinterlegt", lambda: aldi["id"] in adb("shell", "dumpsys", "shortcut"))
    for running in (True, False):
        key(3)
        if not running:
            adb("shell", "am", "force-stop", APP)
        adb("shell", "am", "start", "-W", "-n", f"{APP}/.MainActivity", "-a", "android.intent.action.VIEW", "--es", "store", aldi["id"])
        wait("Die Tastatur ist offen", lambda: "mInputShown=true" in adb("shell", "dumpsys", "input_method"))
        name = "Salami" if running else "Ketchup"  # die Tastatur im Emulator verbessert auf Englisch
        type_text(name)
        key(66)
        wait(f"{name} kommt bei Aldi an", lambda: name in server_items(aldi))
    shot("12-app-symbol")
    hide_keyboard()

    print("Text aus einer anderen App teilen")
    text = "Zutaten:\n500 g Hackfleisch\n2 EL Honig\nZubereitung: 40 Minuten"
    adb("shell", f"am start -W -n {APP}/.MainActivity -a android.intent.action.SEND -t text/plain "
                 f"--es android.intent.extra.TEXT '{text}'")
    see("Artikel übernehmen")
    see("2 von 3 ausgewählt")
    shot("12-teilen")
    tap("2 Artikel auf Aldi setzen", exact=True)
    wait("Die Artikel kommen mit Menge bei Aldi an",
         lambda: [server_items(aldi).get(n, {}).get("quantity") for n in ("Hackfleisch", "Honig")] == ["500 g", "2 EL"])
    see("Artikel eintippen")

    print("Liste als Text teilen")
    tap("Mehr", exact=True)
    shot("12-menue")
    tap("Liste als Text teilen", exact=True)
    wait("Das Auswahlfenster von Android ist offen", lambda: "Chooser" in resumed())
    shot("12-text-teilen")
    key(4)
    see("Artikel eintippen")

    print("Kategorie eines bekannten Artikels ändern")
    key(4)
    tap("Einstellungen", exact=True)
    scroll_to("Bekannte Artikel", exact=True)
    tap("Bekannte Artikel", exact=True)
    see("Antippen ändert die Kategorie")
    fill(0, "Salam")
    hide_keyboard()
    tap("Salami", exact=True)
    see("Die Kategorie gilt für diesen Artikel")
    shot("12-bekannter-artikel")
    tap("Obst")
    tap("Speichern", exact=True)
    fruit = next(c["id"] for c in call("GET", "/sync")["categories"] if c["name"] == "Obst")
    wait("Salami steht am Server unter Obst",
         lambda: any(p["name"] == "Salami" and p["categoryId"] == fruit for p in call("GET", "/sync")["products"]))
    see("Antippen ändert die Kategorie")
    key(4)
    key(4)
    tap("Aldi")
    see("Artikel eintippen")

    print("Kundenkarte: App öffnen")
    tap("Mehr", exact=True)
    tap("Kundenkarte einrichten", exact=True)
    see("Kundenkarte für Aldi")
    shot("12-karte-einrichten")
    tap("App wählen", exact=True)
    see("Welche App?")
    scroll_to("Settings", exact=True)
    tap("Settings", exact=True)
    see("Andere App wählen")
    tap("Speichern", exact=True)
    tap("Kundenkarte zeigen", exact=True)
    wait("Die gewählte App ist offen", lambda: "com.android.settings" in resumed())
    launch()
    see("Artikel eintippen")

    print("Kundenkarte: Bild an der Kasse")
    adb("shell", "am", "force-stop", APP)
    fake_card_image()
    launch()
    tap("Kundenkarte zeigen", exact=True)
    see("Kundenkarte Aldi")
    wait("Das Bild ist zu sehen", logo_visible)
    shot("12-karte-bild")
    key(4)
    see("Artikel eintippen")

    print("Unterkategorie macht die Zeile nicht höher")
    key(4)
    metro = call("POST", "/stores", {"name": "Metro", "color": "#2E7D5B", "sortOrder": 3})
    meat = ("Schnitzel", "Rouladen", "Hähnchenschenkel")  # ohne Unterkategorie, Rind, Geflügel: so sortiert die App
    for name in meat:
        call("POST", "/items", {"storeId": metro["id"], "name": name})
    tap("Metro")
    see("Geflügel")
    top, middle, bottom = (see(f"{name} abhaken")["y"] for name in meat)
    shot("13-unterkategorie")
    # Gleiche Abstände der Kästchen heißt: Die erste Zeile (ohne) ist so hoch wie die beiden anderen (mit)
    if abs((middle - top) - (bottom - middle)) > 2:
        sys.exit(f"✗ Zeilen verschieden hoch: Abstände {middle - top} und {bottom - middle} Pixel")

    print("Neues über dem sichtbaren Teil der Liste holt sie nach oben")
    tap("Artikel eintippen")
    type_text("Mango")  # Obst steht vor dem Fleisch
    key(66)
    see("Mango abhaken", timeout=15)
    hide_keyboard()
    shot("13-neu-oben")
    for n in range(12):
        call("POST", "/items", {"storeId": metro["id"], "name": f"Testware {n + 10}"})
    scroll_to("Testware 21 abhaken")
    if find("Mango abhaken"):
        sys.exit("✗ Die Liste ist zu kurz, um das Scrollen zu prüfen")
    tap("Artikel eintippen")
    type_text("Kiwi")
    key(66)
    see("Kiwi abhaken", timeout=15)
    hide_keyboard()
    shot("13-neu-gescrollt")

    print("Widget: ablegen, abhaken, rückgängig")
    kiosk = call("POST", "/stores", {"name": "Kiosk", "color": "#0C8599", "sortOrder": 4})
    for store, name in ((kiosk, "Reis"), (kiosk, "Salz"), (kiosk, "Tee"), (metro, "Salz")):
        call("POST", "/items", {"storeId": store["id"], "name": name})
    key(4)
    see("Kiosk")
    add_widget("Einkaufsliste", "Kiosk")
    see("3 offen · Stand")
    shot("15-widget")
    tap("Salz abhaken")
    wait("Salz ist am Server abgehakt", lambda: server_items(kiosk)["Salz"]["done"])
    see("Salz abgehakt")
    see("2 offen")
    shot("15-widget-abgehakt")
    tap("Auch bei Metro")
    wait("Salz ist auch bei Metro abgehakt", lambda: server_items(metro)["Salz"]["done"])
    see("auch bei Metro")
    tap("Rückgängig", exact=True)
    wait("Salz ist in beiden Läden wieder offen",
         lambda: not server_items(kiosk)["Salz"]["done"] and not server_items(metro)["Salz"]["done"])
    gone("Salz abgehakt")

    print("Widget: offline abhaken, danach beendet Android die App")
    server.stop()
    tap("Tee abhaken")
    see("Tee abgehakt")
    kill_app()
    server.start()

    def tea_sent():
        adb("shell", "cmd", "jobscheduler", "run", "-f", APP, "1", check=False)
        return server_items(kiosk)["Tee"]["done"]

    wait("Tee kommt ohne die App als abgehakt am Server an", tea_sent)

    print("Widget: Aktualisieren holt Neues, + öffnet die Tastatur")
    kill_app()
    call("POST", "/items", {"storeId": kiosk["id"], "name": "Senf"})
    tap("Aktualisieren", exact=True)
    see("Senf abhaken")
    shot("15-widget-aktualisiert")
    tap("Artikel hinzufügen", exact=True)
    wait("Die Tastatur ist offen", lambda: "mInputShown=true" in adb("shell", "dumpsys", "input_method"))
    see("Kiosk")
    hide_keyboard()
    key(3)
    gone("Tee abgehakt")  # „Rückgängig“ endet mit dem Öffnen der App
    launch()

    print("Gerät von einem anderen Handy aus sperren")
    phone = next(d for d in call("GET", "/devices") if d["name"] == "Testhandy")
    call("DELETE", f"/devices/{phone['id']}")
    see("Dieses Gerät wurde abgemeldet")
    launch()
    see("Einkaufsliste einrichten")
    shot("14-gesperrt")
    key(3)
    see("Die App ist noch nicht eingerichtet")
    if find("Senf abhaken"):
        sys.exit("✗ Das Widget zeigt nach dem Sperren noch Artikel")
    shot("15-widget-gesperrt")

    if f"Process: {APP}" in adb("logcat", "-d", "-b", "crash", check=False):
        sys.exit("✗ Die App ist zwischendurch abgestürzt")
    server.stop()
    print("✓ Durchlauf bestanden")


if __name__ == "__main__":
    main()
