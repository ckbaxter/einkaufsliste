# Release und Betrieb

Aufbau und Ablauf entsprechen Frostock.

## Android-Schlüssel anlegen (einmalig)

Auf einem Linux-Rechner mit Docker, **außerhalb** des Repositorys:

```bash
mkdir -p ~/einkaufsliste-keystore && cd ~/einkaufsliste-keystore
chmod 700 . && umask 077

# Zufälliges Passwort, landet nicht in der Shell-Historie
head -c 24 /dev/urandom | od -An -tx1 | tr -d ' \n' > password.txt

docker run --rm -u "$(id -u):$(id -g)" -v "$PWD":/keys -w /keys eclipse-temurin:17-jdk \
  keytool -genkeypair -keystore einkaufsliste.jks -storetype PKCS12 \
  -storepass:file password.txt -alias einkaufsliste \
  -keyalg RSA -keysize 4096 -validity 10950 -dname "CN=Einkaufsliste"

base64 -w0 einkaufsliste.jks > keystore.base64
```

Danach unter Settings → Secrets and variables → Actions eintragen:

| Secret | Wert |
|---|---|
| `ANDROID_KEYSTORE_BASE64` | Inhalt von `keystore.base64` |
| `ANDROID_KEYSTORE_PASSWORD` | Inhalt von `password.txt` |
| `ANDROID_KEY_ALIAS` | `einkaufsliste` |
| `ANDROID_KEY_PASSWORD` | Inhalt von `password.txt` (PKCS12 kennt nur ein Passwort) |

`einkaufsliste.jks` und `password.txt` sicher aufbewahren, `keystore.base64` löschen. Ohne den Keystore lässt sich keine neue Version mehr über die installierte spielen.

## Besitznachweis für Google

Google verlangt für die Entwickler-Verifizierung je Paketname einen Nachweis, dass der Signaturschlüssel dir gehört. Dafür:

1. In der Google-Konsole den Paketnamen (`de.ckbaxter.einkaufsliste` und `de.ckbaxter.einkaufsliste.solo`) mit dem SHA-256-Fingerabdruck des Schlüssels anlegen und den angezeigten Code kopieren.
2. Auf GitHub: Actions → „Android-Besitznachweis“ → Run workflow, Code einfügen.
3. Aus dem fertigen Lauf das Artefakt `android-nachweis` laden (ZIP mit beiden APKs, 3 Tage verfügbar) und jede APK bei ihrem Paket hochladen.

Die Zusammenfassung des Laufs zeigt Paketname und Fingerabdruck.

## Server in Betrieb nehmen

1. `docker-compose.yml`, `Makefile` und `.env` (Vorlage: `.env.example`) auf den Docker-Host legen.
2. Im HTTPS-Proxy einen Host auf den Port aus der `.env` leiten (Standard 8081). Für die Live-Aktualisierung darf der Proxy `/api/v1/events` nicht puffern und muss Verbindungen mindestens 60 Sekunden offen halten. HSTS und TLS ab 1.2 stellt der Proxy ein.
3. `mkdir -p data && sudo chown 10001 data`, dann `make deploy`. Der Container läuft als Benutzer 10001 und schreibt nur nach `data/`.
4. Der erste Kopplungscode steht im Log (`docker logs einkaufsliste`), weitere erzeugt `make new-code`.

Ein Backup ist eine Kopie von `data/`, am besten bei gestopptem Container.

## iPad einrichten

1. Die https-Adresse des Servers in Safari öffnen (unterwegs mit VPN). Ohne HTTPS funktioniert die Anmeldung nicht.
2. „Teilen“, „Zum Home-Bildschirm“, dann das neue Symbol öffnen.
3. Dort mit einem Code koppeln (App: Einstellungen, Geräte, oder `make new-code`). Safari und das Symbol merken sich die Kopplung getrennt.

Neue Fassungen der Weboberfläche kommen mit jedem Server-Update von selbst.

## Frostock anbinden

`make frostock-token` gibt einen Token aus, der nur Listen lesen und Artikel anlegen darf. Er kommt zusammen mit der Adresse in die `.env` von Frostock (siehe dort). Sperren lässt er sich in der App unter Einstellungen, Geräte.

## Releases

- **Server:** `make release V=X.Y.Z` setzt den Tag `vX.Y.Z`. GitHub Actions testet, baut das Image `ghcr.io/ckbaxter/einkaufsliste` und legt das GitHub-Release an.
- **Apps:** `make android-release V=X.Y.Z` setzt den Tag `android-vX.Y.Z`. GitHub Actions baut beide Apps signiert und legt zwei Releases mit demselben Text an, jeweils mit Prüfsumme: `android-vX.Y.Z` (App mit Server) und `solo-vX.Y.Z` („Einkaufsliste Solo“). Beide haben immer dieselbe Version.
- **„Latest“ ist immer Solo:** Die Workflows markieren nur `solo-vX.Y.Z` als neuestes Release, weil [`solo.md`](solo.md) auf `releases/latest` verlinkt.
- **Nie zwei APKs in ein Release:** Installierte Apps bis 1.5.2 nehmen aus einem Release mit `android-v` die erste APK, die sie finden.
- **Release-Notes** kommen aus `CHANGELOG.md` und `android/CHANGELOG.md`, Abschnitt `[Unreleased]`.
- **Abhängigkeiten:** Dependabot öffnet montags Pull Requests. Gemergte Updates veröffentlichen die Workflows „Abhängigkeits-Release“ montagabends selbst, wenn sich sonst nichts geändert hat.
- Jede App findet Updates über die GitHub-Releases mit ihrem eigenen Tag. Das klappt nur, wenn das Repository öffentlich ist. Das Fenster zum Update zeigt die Änderungen aller Versionen seit der installierten.
- **Neuerungen in der App:** `android/CHANGELOG.md` wird beim Bauen in die App kopiert. Nach einem Update zeigt sie beim ersten Start einmal die neuen Abschnitte, außer es sind nur Einträge „Technische Komponenten im Hintergrund wurden aktualisiert …“. Alle Versionen stehen unter Einstellungen → Updates → „Was ist neu?“.

## Empfohlene Einstellungen im Repository

- Settings → Rules: `main` nur über Pull Request, mit der Prüfung „CI“. Sie fasst Server, Weboberfläche und Unit-Tests der App zusammen, nicht betroffene Teile werden übersprungen. Der „Durchlauf im Emulator“ gehört nicht dazu und eignet sich nicht als Pflicht-Prüfung, weil er nur bei Änderungen an App, Server oder den Testskripten läuft: vor dem Mergen selbst ansehen. `make release`, `make android-release` und die Abhängigkeits-Releases schreiben direkt auf `main`, dafür braucht es eine Ausnahme für dich und GitHub Actions.
- Settings → Advanced Security: Dependabot alerts, Secret scanning und Push protection einschalten.
