# Einkaufsliste

Gemeinsame Einkaufslisten für einen Haushalt: je Laden eine Liste, mehrere Handys gleichzeitig, auch ohne Empfang im Laden. Der Server läuft als Docker-Container im Heimnetz, die App ist für Android ab Version 16. [Frostock](https://github.com/ckbaxter/frostock) kann entnommene Artikel direkt auf eine Liste setzen.

| Dokument | Inhalt |
|---|---|
| [`docs/plan.md`](docs/plan.md) | Umfang, Aufbau, Härtung, Phasen |
| [`docs/api.md`](docs/api.md) | Datenmodell und Schnittstelle |
| [`docs/release.md`](docs/release.md) | Android-Schlüssel, Betrieb, Frostock anbinden, Releases |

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
- App: `gradle -p android testDebugUnitTest` (braucht das Android-SDK). GitHub Actions startet die App bei jedem Pull Request außerdem in einem Emulator und spielt sie gegen einen echten Server durch (`scripts/android_e2e.py`).

## Lizenz

MIT, siehe [LICENSE](LICENSE).
