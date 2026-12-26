#!/usr/bin/env python3
"""Spielt „Einkaufsliste Solo“ im laufenden Emulator ohne Netz durch: scripts/android_solo_e2e.py <apk>

Geprüft wird, was Unit-Tests nicht sehen: Start ohne Kopplung, Speichern über einen Neustart hinweg, eine beschädigte
Datei und dass die App neben der Server-App installiert ist. Läuft nach scripts/android_e2e.py und nutzt dessen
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


def new_store(name):
    tap("Neuer Laden")
    see("Webseite für das Logo")
    e2e.fill(0, name)
    tap("Speichern", exact=True)
    see(name)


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
    tap("Rewe")
    add("Milch 2 l")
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

    print("Einstellungen ohne Server")
    key(4)
    tap("Einstellungen", exact=True)
    see("Verwalten")
    shot("solo-03-einstellungen")
    for text in ("Geräte", "Abmelden", "Verbunden mit"):
        if find(text):
            sys.exit(f"✗ „{text}“ gehört nicht in die App ohne Server")

    if f"Process: {APP}" in adb("logcat", "-d", "-b", "crash", check=False):
        sys.exit("✗ Die App ist zwischendurch abgestürzt")
    adb("shell", "cmd", "connectivity", "airplane-mode", "disable")
    print("✓ Durchlauf ohne Server bestanden")


if __name__ == "__main__":
    main()
