# Einkaufsliste

Selbst gehostete, gemeinsame Einkaufslisten für einen Haushalt: je Laden eine Liste, auf mehreren Handys, auch ohne Empfang.

![Server](https://img.shields.io/badge/dynamic/regex?url=https%3A%2F%2Fraw.githubusercontent.com%2Fckbaxter%2Feinkaufsliste%2Fmain%2FVERSION&search=%5B0-9.%5D%2B&label=Server&prefix=v&color=blue)
![Android](https://img.shields.io/badge/dynamic/regex?url=https%3A%2F%2Fraw.githubusercontent.com%2Fckbaxter%2Feinkaufsliste%2Fmain%2Fandroid%2FCHANGELOG.md&search=%23%23%20%5C%5B%28%5B0-9.%5D%2B%29%5C%5D&replace=%241&label=Android&prefix=v&color=blue)
![Docker](https://img.shields.io/badge/Docker-Compose-2496ED)
![Lizenz](https://img.shields.io/badge/Lizenz-MIT-green)
![Entwickelt mit Claude](https://img.shields.io/badge/Entwickelt%20mit-Claude%20(Anthropic)-blueviolet)

## Screenshots

**Android-App**

<img src="docs/screenshots/liste-android.png" alt="Einkaufsliste in der Android-App" width="300">

| Markt mit Angeboten und Notizen | Läden mit Angeboten | Einstellungen |
|---|---|---|
| <img src="docs/screenshots/markt-android.png" alt="Liste Markt mit Angeboten, Unterkategorien und Notizen in der Android-App" width="250"> | <img src="docs/screenshots/angebote-android.png" alt="Läden-Übersicht mit Angeboten in der Android-App" width="250"> | <img src="docs/screenshots/einstellungen-android.png" alt="Einstellungen der Android-App" width="250"> |

**Weboberfläche (iPad, Browser)**

![Einkaufsliste in der Weboberfläche](docs/screenshots/liste-weboberflaeche.png)

*Alle Daten sind erfunden.*

## Funktionen

- Eine Liste je Laden, mit Farbe und auf Wunsch mit Logo
- Alle Personen sehen alle Listen, Änderungen erscheinen live auf allen gekoppelten Geräten
- Offline lesen, eintragen, ändern und abhaken (Android-App). Änderungen werden gesendet, sobald der Server erreichbar ist
- Mengen direkt bei der Eingabe, z. B. „Milch 2 l“
- Automatischer Vorschlag der Kategorie, Kategorien mit Symbol und Unterkategorien, frei änderbar
- Sortierung nach der Gangfolge des Ladens, die sich pro Laden per Ziehen einstellen lässt (Android-App)
- Notizen zu Artikeln, Suche über Artikel und Notizen aller Läden (Android-App)
- Ein Artikel auf mehreren Listen gleichzeitig. Beim Abhaken wird gefragt, ob er auf den anderen Listen auch abgehakt wird
- Artikel als „im Angebot“ markieren, für diese oder nächste Woche. Verpasste Angebote bleiben sichtbar
- „Zuletzt abgehakt“ zum erneuten Eintragen, „Rückgängig“ nach dem Abhaken (Android-App)
- Artikel in einen anderen Laden verschieben, Zutaten aus anderen Apps per „Teilen“ übernehmen (Android-App)
- Bildschirm bleibt an, solange eine Liste offen ist, abschaltbar (Android-App)
- Helles, dunkles oder automatisches Design (Android-App)
- Geräte koppeln und einzeln sperren
- Weboberfläche am iPad zum Eintragen, Ändern, Löschen und Markieren von Angeboten. Abhaken geht dort nicht, nur auf dem Handy
- [Frostock](https://github.com/ckbaxter/frostock) kann entnommene oder gelöschte Artikel auf eine Liste setzen

## Schnellstart

Voraussetzungen:

- Server: Docker mit Compose, `git`, `make`. Für die Logos der Läden braucht der Server Internetzugang
- App: Android ab Version 16
- Reverse-Proxy mit HTTPS (ohne HTTPS funktioniert die Anmeldung nicht)

Server auf dem Docker-Host starten:

```bash
git clone https://github.com/ckbaxter/einkaufsliste.git
cd einkaufsliste
mkdir -p data && sudo chown -R 10001:10001 data   # Container läuft als Benutzer 10001, sonst startet er nicht
cp .env.example .env   # Einstellungen, siehe „Konfiguration“; die Standardwerte genügen zum Start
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

Frostock anbinden: `make frostock-token` erzeugt einen Token für die `.env` von Frostock. Er wird nur einmal angezeigt.

## Konfiguration

Die Einstellungen stehen in der Datei `.env` im Projektordner, Vorlage ist `.env.example`. Die Datei bleibt lokal und wird nicht committet. Änderungen wirken nach `make deploy`.

| Variable | Standard | Bedeutung |
|---|---|---|
| `EINKAUFSLISTE_PORT` | `8081` | Port auf dem Docker-Host |
| `HOST_BIND` | leer | `127.0.0.1`, wenn der HTTPS-Proxy direkt auf dem Docker-Host läuft: Der Port ist dann nur über den Proxy erreichbar. Sonst leer lassen. |
| `TZ` | `Europe/Berlin` | Zeitzone für die Zeitstempel im Log |
| `EINKAUFSLISTE_IMAGE` | `ghcr.io/ckbaxter/einkaufsliste` | Image für `make deploy` |
| `EINKAUFSLISTE_IMAGE_TAG` | `latest` | Version des Images |

## Aktualisieren und Sichern

Server und Weboberfläche im Projektordner aktualisieren:

```bash
git pull --ff-only
make deploy
```

Die Android-App findet neue Versionen über die GitHub-Releases, zu sehen unter Einstellungen → Updates.

Alle Daten liegen im Ordner `data/`. Für ein Backup diesen Ordner kopieren, am besten bei gestopptem Container.

Die Android-App kann alle Listen zusätzlich als JSON-Datei exportieren (Einstellungen → Verwalten → Exportieren). Diese Datei ist unverschlüsselt. Lege sie nur dort ab, wo niemand sonst mitliest.

## Lizenz

MIT, siehe [LICENSE](LICENSE).
