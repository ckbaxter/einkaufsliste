"""Einmalige Prüfung, wird wieder entfernt: Update von 1.5.2 und Bildschirmfotos von Solo."""
import base64, json, re, subprocess, sys, time, uuid
import xml.etree.ElementTree as ET
import android_e2e as e
from android_e2e import adb, call, find, fill, gone, hide_keyboard, key, launch, new_code, scroll_to, see, server_items, shot, tap, type_text, wait
OLD, NEW, SOLO = sys.argv[1:]
PREFS = f"/data/data/{e.APP}/shared_prefs/einkaufsliste.xml"
def prefs():
    root = ET.fromstring(adb("shell", "cat", PREFS))
    return {n.get("name"): n.text or n.get("value") for n in root}
def version():
    return re.search(r"versionName=(\S+)", adb("shell", "dumpsys", "package", e.APP)).group(1)

adb("shell", "wm", "size", "540x1200"); adb("shell", "wm", "density", "210")
adb("shell", "settings", "put", "global", "hide_error_dialogs", "1")
e.make_certificates()
server = e.Server(); server.start()
e.TOKEN = call("POST", "/devices/pair", {"code": new_code(), "name": "Zweites Handy"})["token"]
e.trust_certificate()
adb("install", OLD); launch(); see("Einkaufsliste einrichten")
print("Alte App:", version())
fill(0, f"https://10.0.2.2:{e.PORT}"); fill(1, new_code()); fill(2, "Testhandy"); tap("Koppeln", exact=True)
see("Noch keine")
rewe = call("POST", "/stores", {"name": "Rewe", "color": "#C62828", "sortOrder": 0})
for n, q in (("Butter", "250 g"), ("Mehl", None), ("Zwiebeln", "1 kg")):
    call("POST", "/items", {"storeId": rewe["id"], "name": n, "quantity": q})
see("3 offen"); tap("Rewe"); see("Butter abhaken")
tap("Mehr", exact=True); tap("Gangfolge sortieren")
a, b = see("Obst verschieben"), see("Milchprodukte & Eier verschieben")
adb("shell", "input", "swipe", str(a["x"]), str(a["y"]), str(a["x"]), str(b["y"] + 20), "2500")
see("gilt nur auf diesem Handy"); key(4); key(4)
tap("Einstellungen", exact=True); tap("Dunkel", exact=True); key(4); tap("Rewe"); see("synchron")
server.stop(); see("offline"); tap("Butter abhaken"); tap("Artikel eintippen"); type_text("Ketchup"); key(66); hide_keyboard()
see("2 Änderungen warten"); time.sleep(2)
before = prefs()
out = subprocess.run(["adb", "install", "-r", NEW], capture_output=True, text=True); print(out.stdout, out.stderr)
print("Neue App:", version()); launch()
see("Neu in Version 999.0.0"); tap("Schließen", exact=True)
see("2 Änderungen warten"); see("Ketchup"); see("Zwiebeln"); see("1 kg")
if find("Butter abhaken") or server_items: pass
after = prefs()
changed = {k: (before.get(k), after.get(k)) for k in before.keys() | after.keys() if before.get(k) != after.get(k)}
print("Geänderte Einstellungen:", sorted(changed))
for k in ("server", "token", "theme", "walk_orders", "device"):
    assert before.get(k) and before[k] == after.get(k), k
server.start()
wait("Wartende Änderungen kommen an", lambda: server_items(rewe)["Butter"]["done"] and "Ketchup" in server_items(rewe))
see("synchron")
names = sorted(d["name"] for d in call("GET", "/devices")); print("Geräte:", names); assert names == ["Testhandy", "Zweites Handy"]
assert f"Process: {e.APP}" not in adb("logcat", "-d", "-b", "crash", check=False)
print("✓ Update von 1.5.2 bestanden")

SRV = e.APP; e.APP += ".solo"; DATA = f"/data/data/{e.APP}/files/solo/daten.json"
go = lambda: adb("shell", "am", "start", "-W", "-n", f"{e.APP}/{SRV}.MainActivity")
adb("shell", "wm", "size", "824x1792"); adb("shell", "wm", "density", "320")
adb("install", SOLO); go(); see("Noch keine"); adb("shell", "am", "force-stop", e.APP)
book = json.loads(adb("shell", "cat", DATA)); cats = {r["value"]["name"]: i for i, r in book["categories"].items()}
T = "2026-12-26T08:00:00Z"
def row(table, **v):
    i = str(uuid.uuid4()); book["seq"] += 1
    book[table][i] = {"value": {"id": i, **v}, "seq": book["seq"], "updatedAt": T}; return i
for t in ("stores", "products", "items"): book.setdefault(t, {})
prod = {}
for n, (name, color, items) in enumerate([
    ("Supermarkt", "#C62828", [("Bananen", "6", "Obst"), ("Äpfel", "1 kg", "Obst"), ("Tomaten", "500 g", "Gemüse"), ("Petersilie", None, "Kräuter"), ("Vollkornbrot", None, "Brot & Backwaren"), ("Milch", "2 l", "Milchprodukte & Eier"), ("Butter", "250 g", "Milchprodukte & Eier"), ("Hähnchenbrust", "600 g", "Geflügel"), ("Spaghetti", "2×", "Nudeln & Reis")]),
    ("Drogerie", "#7B1FA2", [("Zahnpasta", None, "Drogerie & Hygiene"), ("Spülmittel", None, "Haushalt")]),
    ("Wochenmarkt", "#2E7D32", [("Eier", "10×", "Milchprodukte & Eier"), ("Kürbis", None, "Gemüse"), ("Honig", None, "Vorrat")])]):
    s = row("stores", name=name, color=color, sortOrder=n)
    for p, q, c in items:
        prod.setdefault(p, None) or prod.__setitem__(p, row("products", name=p, categoryId=cats[c]))
        extra = {"quantity": q} if q else {}
        if p in ("Butter",): extra["offer"] = "open"
        row("items", storeId=s, productId=prod[p], **extra)
book["epoch"] = str(uuid.uuid4())
open("/tmp/d.json", "w").write(json.dumps(book, ensure_ascii=False))
adb("push", "/tmp/d.json", "/data/local/tmp/d.json"); adb("shell", f"cat /data/local/tmp/d.json > {DATA}")
go(); see("Wochenmarkt"); time.sleep(3)
def out(name):
    shot(name); d = base64.b64encode(open(f"e2e/{name}.png", "rb").read()).decode()
    for i in range(0, len(d), 4000): print(f"PNG {name} {d[i:i+4000]}")
out("laeden"); tap("Supermarkt"); see("Spaghetti"); hide_keyboard(); out("liste"); key(4); tap("Einstellungen", exact=True); see("Verwalten"); out("einstellungen")
server.stop(); print("✓ fertig")
