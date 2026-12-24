# Einkaufsliste

Selbst gehostete, gemeinsame Einkaufslisten für einen Haushalt: je Laden eine Liste, auf mehreren Handys, auch ohne Empfang.

## Screenshots

**Android-App**

<img src="docs/screenshots/liste-android.png" alt="Einkaufsliste in der Android-App" width="300">

**Weboberfläche (iPad, Browser)**

![Einkaufsliste in der Weboberfläche](docs/screenshots/liste-weboberflaeche.png)

*Alle Daten sind erfunden. Die Android-Ansicht ist aus dem Quellcode nachgebaut und kein Gerätefoto.*

## Funktionen

- Eine Liste je Laden, mit Farbe und auf Wunsch mit Logo
- Änderungen erscheinen live auf allen gekoppelten Geräten
- Abhaken ohne Empfang, der Abgleich folgt später (Android-App)
- Mengen direkt bei der Eingabe, z. B. „Milch 2 l“
- Automatischer Vorschlag der Kategorie, Sortierung nach der Gangfolge des Ladens
- Ein Artikel auf mehreren Listen gleichzeitig
- „Zuletzt abgehakt“ zum erneuten Eintragen
- Weboberfläche zum Eintragen, Ändern und Löschen am iPad
- [Frostock](https://github.com/ckbaxter/frostock) kann entnommene oder gelöschte Artikel auf eine Liste setzen

## Schnellstart

Voraussetzungen:

- Server: Docker mit Compose, `git`, `make`
- App: Android ab Version 16
- Reverse-Proxy mit HTTPS (ohne HTTPS funktioniert die Anmeldung nicht)

Server auf dem Docker-Host starten:

```bash
git clone https://github.com/ckbaxter/einkaufsliste.git
cd einkaufsliste
mkdir -p data && sudo chown -R 10001:10001 data   # Container läuft als Benutzer 10001, sonst startet er nicht
make deploy
docker logs einkaufsliste   # zeigt den Kopplungscode
```

Danach:

1. Im HTTPS-Proxy einen Host auf Port 8081 leiten. `/api/v1/events` darf nicht gepuffert werden und muss mindestens 60 Sekunden offen bleiben können.
2. Für Android die APK unter [Releases](https://github.com/ckbaxter/einkaufsliste/releases) laden, installieren, HTTPS-Adresse und Code eingeben.
3. Am iPad die HTTPS-Adresse in Safari öffnen, über „Teilen“ zum Home-Bildschirm hinzufügen und dort koppeln.

Der Code gilt 5 Minuten. Ein neuer Code für weitere Geräte:

```bash
make new-code
```

## Lizenz

MIT, siehe [LICENSE](LICENSE).
