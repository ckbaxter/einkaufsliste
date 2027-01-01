#!/usr/bin/env python3
"""Spielt „Einkaufsliste Solo“ im laufenden Emulator ohne Netz durch: scripts/android_solo_e2e.py <apk>

Geprüft wird, was Unit-Tests nicht sehen: Start ohne Kopplung, Speichern über einen Neustart hinweg, eine beschädigte
Datei, Logos und dass die App neben der Server-App installiert ist. Läuft nach scripts/android_e2e.py und nutzt dessen
Werkzeuge. Braucht Root, also ein Image ohne Play Store (google_apis). Bildschirmfotos landen in e2e/.
"""
import sys
import time

import android_e2e as e2e
from android_e2e import adb, find, hide_keyboard, key, see, shot, tap, type_text, wait

SERVER_APP = e2e.APP
APP = e2e.APP = f"{SERVER_APP}.solo"
DATA = f"/data/data/{APP}/files/solo/daten.json"


def launch():
    # Die Klassen heißen in beiden Apps gleich, nur die Kennung der App ist anders
    adb("shell", "am", "start", "-W", "-n", f"{APP}/{SERVER_APP}.MainActivity")


def restart():
    adb("shell", "am", "force-stop", APP)
    launch()


def add(text):
    tap("Artikel eintippen")
    type_text(text)
    key(66)
    hide_keyboard()


def new_store(name, website=None):
    tap("Neuer Laden")
    see("Webseite für das Logo")
    e2e.fill(0, name)
    if website:
        e2e.fill(1, website)
    tap("Speichern", exact=True)


def without_server_words(where):
    """Texte, die nur in die App mit Server gehören."""
    for n in e2e.nodes():
        for word in ("synchron", "offline", "Server", "alle Handys", "allen Handys", "Abmelden", "Exportieren", "Verbunden mit", "Geräte"):
            if word in n["text"]:
                sys.exit(f"✗ {where}: „{n['text']}“ gehört nicht in die App ohne Server")


def main():
    adb("root")
    time.sleep(3)
    adb("wait-for-device")
    adb("shell", "cmd", "connectivity", "airplane-mode", "enable")
    adb("logcat", "-b", "all", "-c", check=False)

    print("Erster Start ohne Netz und ohne Kopplung")
    adb("install", "-r", sys.argv[1])
    for package in (SERVER_APP, APP):
        if f"package:{package}\n" not in adb("shell", "pm", "list", "packages", SERVER_APP):
            sys.exit(f"✗ {package} ist nicht installiert")
    launch()
    see("Noch keine Läden")
    shot("solo-01-start")

    print("Laden anlegen, eintragen, abhaken")
    new_store("Rewe")
    see("Alles erledigt")
    without_server_words("Übersicht")
    tap("Rewe")
    add("Milch 2 l")
    see("Gut zu wissen")
    tap("Verstanden", exact=True)
    see("Milch abhaken")
    see("2 l")
    see("Milchprodukte & Eier")
    add("Mehl")
    see("Mehl abhaken")
    add("Ketchup")  # die Tastatur im Emulator verbessert auf Englisch
    see("Ketchup abhaken")
    tap("Ketchup abhaken")
    see("Zuletzt abgehakt")
    shot("solo-02-liste")
    without_server_words("Liste")

    print("Neustart behält alles")
    restart()
    see("Milch abhaken")
    see("Zuletzt abgehakt")
    if find("Ketchup abhaken"):
        sys.exit("✗ Der Haken ist nach dem Neustart weg")

    print("Beschädigte Datei: Der Stand davor kommt zurück")
    adb("shell", "am", "force-stop", APP)
    adb("shell", f"echo kaputt > {DATA}")
    launch()
    see("Milch abhaken")
    wait("Die Datei ist wiederhergestellt", lambda: '"Milch"' in adb("shell", "cat", DATA, check=False))
    see("Mehl abhaken")

    print("Widget ohne Server")
    # Das Widget der Server-App belegt den Startbildschirm. Ohne Daten fängt er wieder leer an.
    home = adb("shell", "cmd", "package", "resolve-activity", "--brief", "-a", "android.intent.action.MAIN",
               "-c", "android.intent.category.HOME").split()[-1]
    adb("shell", "pm", "clear", home.split("/")[0])
    time.sleep(5)
    e2e.add_widget("Einkaufsliste Solo", "Rewe")
    see("3 offen")  # der Stand vor der beschädigten Datei: Ketchup war noch nicht abgehakt
    if find("Aktualisieren", exact=True) or find("Stand "):
        sys.exit("✗ Das Widget zeigt einen Abgleich, den es ohne Server nicht gibt")
    e2e.kill_app()
    tap("Milch abhaken")
    see("Milch abgehakt")
    shot("solo-05-widget")
    e2e.kill_app()
    launch()
    see("Mehl abhaken")
    if find("Milch abhaken"):
        sys.exit("✗ Der Haken aus dem Widget ist weg")
    key(3)
    see("2 offen")

    print("Einstellungen ohne Server")
    launch()
    see("Mehl abhaken")
    key(4)
    tap("Einstellungen", exact=True)
    see("Widget hinzufügen")
    shot("solo-03-einstellungen")
    without_server_words("Einstellungen")
    e2e.scroll_to("Verwalten", exact=True)
    without_server_words("Einstellungen, Mitte")
    e2e.scroll_to("Version", exact=True)
    without_server_words("Einstellungen, unten")
    key(4)

    print("Hinweise ohne Server")
    tap("Rewe")
    tap("Mehr", exact=True)
    tap("Tipps", exact=True)
    see("Außerhalb der App")
    without_server_words("Tipps")
    key(4)

    def swipe_left(text):
        y = str(see(text)["y"])
        adb("shell", "input", "swipe", "450", y, "40", y, "300")
    swipe_left("Mehl abhaken")
    see("Was passiert bei")
    shot("solo-06-wischen-offen")
    without_server_words("Erstes Wischen")
    key(4)
    swipe_left("Milch wieder auf die Liste")
    see("Milch entfernen?")
    shot("solo-06-wischen-abgehakt")
    without_server_words("Frage vor dem Entfernen")
    tap("Abbrechen", exact=True)
    see("Milch wieder auf die Liste")
    swipe_left("Milch wieder auf die Liste")
    e2e.gone("Milch wieder auf die Liste")  # ab dem zweiten Mal ohne Frage
    if find("Milch entfernen?"):
        sys.exit("✗ Die Frage vor dem Entfernen kommt noch einmal")
    key(4)

    print("Logo ohne Netz: Der Laden wird trotzdem gespeichert")
    new_store("Lidl", "lidl.de")
    see("wurde kein Logo gefunden")
    see("Lidl")

    print("Logo von einer echten Webseite")
    adb("shell", "cmd", "connectivity", "airplane-mode", "disable")
    time.sleep(15)
    new_store("Github", "github.com")
    for _ in range(20):
        time.sleep(1)
        if '"website":"github.com"' in adb("shell", "cat", DATA, check=False):
            shot("solo-04-logo")
            print("  Logo ist da")
            break
    else:
        # Hängt vom Internet ab und soll den Durchlauf nicht anhalten
        shot("solo-04-logo")
        print("::warning::Solo hat kein Logo von github.com bekommen")

    print("Widget aus den Einstellungen")
    tap("Einstellungen", exact=True)
    see("Einstellungen")
    for _ in range(3):  # die Seite merkt sich, wie weit sie gescrollt war
        adb("shell", "input", "swipe", "270", "450", "270", "850", "300")
        time.sleep(1)
    tap("Widget hinzufügen", exact=True)
    wait("Der Startbildschirm fragt nach dem Widget", lambda: APP + "/" not in e2e.resumed())
    shot("solo-07-widget-anfrage")
    # Der Knopf heißt je nach Android-Version anders
    button = wait("Knopf zum Ablegen", lambda: find("Add automatically") or find("Add to home screen", exact=True) or find("Add to Home screen", exact=True))
    adb("shell", "input", "tap", str(button["x"]), str(button["y"]))
    time.sleep(3)
    shot("solo-07-widget-danach")
    key(3)
    time.sleep(3)
    shot("solo-07-widget-startbildschirm")

    if f"Process: {APP}" in adb("logcat", "-d", "-b", "crash", check=False):
        sys.exit("✗ Die App ist zwischendurch abgestürzt")
    print("✓ Durchlauf ohne Server bestanden")


if __name__ == "__main__":
    main()
