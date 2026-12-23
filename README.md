# Einkaufsliste

Gemeinsame Einkaufslisten für einen Haushalt: je Laden eine Liste, mehrere Handys gleichzeitig, auch ohne Empfang im Laden. Der Server läuft als Docker-Container im Heimnetz, die App ist für Android ab Version 16 und liegt als APK unter [Releases](https://github.com/ckbaxter/einkaufsliste/releases). Zum Eintragen am iPad gibt es eine einfache Weboberfläche. [Frostock](https://github.com/ckbaxter/frostock) kann entnommene oder gelöschte Artikel direkt auf eine Liste setzen.

| Dokument | Inhalt |
|---|---|
| [`docs/plan.md`](docs/plan.md) | Umfang, Aufbau, Härtung, Phasen |
| [`docs/api.md`](docs/api.md) | Datenmodell und Schnittstelle |
| [`docs/release.md`](docs/release.md) | Android-Schlüssel, Betrieb, iPad einrichten, Frostock anbinden, Releases |
| [`CHANGELOG.md`](CHANGELOG.md), [`android/CHANGELOG.md`](android/CHANGELOG.md) | Änderungen am Server und an der App |

## Befehle

```
make help                      Alle Ziele anzeigen
make deploy                    Neues Server-Image holen und Container neu starten (auf dem Docker-Host)
make new-code                  Kopplungscode für ein Handy erzeugen
make frostock-token            Token für Frostock erzeugen
make release V=X.Y.Z           Server-Release: Image und GitHub-Release entstehen in GitHub Actions
make android-release V=X.Y.Z   App-Release: signierte APK entsteht in GitHub Actions
```

## Entwicklung

- `pip install -r requirements-dev.txt`, dann `make test`: Server-Tests
- `make run`: Server lokal ohne Docker starten (Port 8080, Daten in `./data`)
- `make test-web`: Weboberfläche (`web/`) in WebKit gegen einen echten Server durchspielen
- App: `gradle -p android testDebugUnitTest` (braucht das Android-SDK). GitHub Actions spielt die Release-Variante bei jedem Pull Request an App oder Server außerdem in einem Emulator gegen einen echten Server durch (`scripts/android_e2e.py`).

## Lizenz

MIT, siehe [LICENSE](LICENSE).
