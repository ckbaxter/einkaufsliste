# Einkaufsliste – Plan

Gemeinsame Einkaufslisten für einen Haushalt: mehrere Läden, mehrere Handys gleichzeitig, auch ohne Empfang im Laden. Der Server läuft als Docker-Container im Heimnetz und ist unterwegs nur per VPN erreichbar. Frostock setzt entnommene oder gelöschte Artikel auf Wunsch direkt auf eine Liste.

Stand 23.12.2026: App 1.0.0, Server mit Weboberfläche 0.1.0. Beide haben eigene Versionsnummern.

## Umfang

- Je Laden eine Liste, alle Handys sehen alle Listen, Zähler offener Artikel in der Übersicht
- Schnelleingabe oben mit Vorschlägen bekannter Artikel, Menge gleich mit eingeben („Milch 2 l“), auf Wunsch in einem Schritt auf mehrere Listen („Auch auf“)
- Logo je Laden: von der Webseite des Ladens geholt oder ein eigenes Bild, auch offline zu sehen. Ohne Logo steht dort der Anfangsbuchstabe
- Kategorien mit Symbol und Unterkategorien, 28 vorgegeben, frei änderbar. Die App schlägt für neue Artikel eine vor und merkt sich Korrekturen
- Gangfolge: Reihenfolge der Kategorien je Laden, auf jedem Handy eigen, auf Wunsch für alle übernommen
- Abhaken durch Antippen der ganzen Zeile, danach kurz „Rückgängig“. Bearbeiten (Name, Menge, Notiz, Kategorie) und in einen anderen Laden verschieben durch langes Drücken. Eine Notiz wird gespeichert, sobald das Feld verlassen wird
- Steht ein Artikel auf mehreren Listen, fragt die App beim Abhaken, ob er dort auch abgehakt werden soll. Einstellbar: immer fragen, immer überall, nie
- Artikel als „im Angebot“ markieren, für diese Woche, nächste Woche, ohne Ende oder mit Datum (Von und Bis), je Laden. In der Liste steht „% bis So“, „% ab Mo“, „% bis 9.1.“ oder „%“, nach Ablauf „% vorbei“, bis der Artikel abgehakt oder das Angebot geändert wird. Die Übersicht der App zeigt je Laden die Zahl der gerade geltenden Angebote und nennt diese Artikel zuerst
- „Zuletzt abgehakt“ mit + zum Wiederhinzufügen
- Suche in Artikelnamen und Notizen aller Läden, auch offline
- Offline lesen, hinzufügen, ändern und abhaken. Änderungen warten und werden gesendet, sobald der Server erreichbar ist, auch wenn die App geschlossen ist
- Sichtbar, wann zuletzt aktualisiert wurde. Ab 10 Minuten steht „evtl. veraltet“ dabei
- Der Bildschirm bleibt an, solange eine Liste offen ist (abschaltbar)
- Langes Drücken auf das App-Symbol: die drei zuletzt genutzten Läden, sie öffnen die Liste mit offener Tastatur
- Widget für den Startbildschirm mit der Liste eines Ladens: abhaken über die ganze Zeile, „Rückgängig“, „Auch bei …“, + öffnet die Liste mit offener Tastatur. Ohne „evtl. veraltet“, denn im Hintergrund wird nur etwa alle 30 Minuten abgeglichen
- Geteilten Text aus anderen Apps übernehmen, eine Zeile je Artikel mit Menge und Auswahl vor dem Eintragen
- Design hell, dunkel oder automatisch
- Geräte von jedem Handy aus sperren, Token laufen nicht ab
- Export als JSON
- Weboberfläche für das iPad, nur zum Eintragen: hinzufügen (auch für mehrere Läden auf einmal), ändern, löschen, suchen, Läden anlegen, Geräte koppeln und abmelden. Abhaken, Gangfolge sortieren, Kategorien verwalten, Export und Offline-Betrieb gibt es nur in der Android-App

Bewusst nicht dabei: Rezepte, Angebote aus Prospekten, Preise, Fotos, Benutzerkonten, Namen an Einträgen, Import.

## Einkaufsliste Solo

Eigene App ohne Server, für Leute ohne Docker ([Anleitung](solo.md)). Sie entsteht als Variante `solo` aus demselben Code wie die App mit Server (`server`) und hat eine eigene Kennung, einen eigenen Namen und ein blaues Icon.

- `LocalApi` beantwortet die Anfragen der App auf dem Handy selbst. Oberfläche, Warteschlange und Abgleich sind dadurch in beiden Apps gleich
- Die Regeln aus `app/einkaufsliste/service.py` und `logos.py` gibt es deshalb auch in Kotlin (`LocalRules.kt`, `WebLogos.kt`). Änderungen am Server gehören auch dorthin
- Die Daten liegen in einer Datei, der Stand davor bleibt als Kopie. Eine unlesbare Datei ist ein Fehler und nie eine leere Liste
- Die Sicherung von Android ist erlaubt, denn es gibt keinen Gerätetoken zu schützen

## Aufbau

```
app/        Server: API, Datenhaltung, Zugänge (Python, FastAPI, SQLite)
web/        Weboberfläche für das iPad (HTML, CSS, JavaScript ohne Framework), liefert der Server aus
android/    App (Kotlin, Jetpack Compose, Material 3, ab Android 12)
docs/       Plan, API, Release und Betrieb
scripts/    Starttests und Abhängigkeits-Releases
```

Der Server ist die Quelle der Wahrheit. Die App hält eine Kopie auf dem Gerät und eine Warteschlange mit noch nicht gesendeten Änderungen. Angezeigt wird die Kopie mit den wartenden Änderungen darüber. Details stehen in [`api.md`](api.md).

Das Widget (`android/.../widget/`) nutzt dieselbe Warteschlange wie die App. Android kann den Prozess gleich nach dem Antippen beenden, deshalb wartet das Widget mit `Repository.flush()`, bis die Änderung gespeichert ist. Gesendet wird sie über `SendJob`, in Solo sofort. Gezeichnet wird mit `RemoteViews`, ohne zusätzliche Bibliothek oder Berechtigung.

## Härtung

| Bereich | Maßnahme |
|---|---|
| Netz | Nur über VPN und HTTPS-Proxy erreichbar. Die App lehnt unverschlüsselte Verbindungen ab |
| Zugänge | 256-Bit-Token, auf dem Server nur als Hash. Kopplungscode 5 Minuten, einmalig, 5 Versuche. Limits gegen Durchprobieren |
| Frostock | Eigener Zugang, der nur Listen lesen und Artikel anlegen darf |
| Handy | Token mit einem Schlüssel aus dem Android Keystore verschlüsselt, keine Cloud-Sicherung, keine Übertragung beim Gerätewechsel, keine Logs, kein Installationsrecht |
| Widget | Nicht auf dem Sperrbildschirm. Der Empfänger ist für andere Apps nicht erreichbar, alle Ziele sind feste Klassen der App. Nach dem Sperren des Geräts ist es leer |
| Weboberfläche | Token nur im `HttpOnly`-Cookie, Schreiben nur von der eigenen Seite, Content-Security-Policy ohne Ausnahmen, Texte nie als HTML, keine Listen im Browser-Speicher |
| Server | Strikte Eingabeprüfung, 64-KB-Grenze, parametrisierte Abfragen, Sicherheits-Header, Fehlermeldungen ohne Details |
| Logos | Einzige Abrufe des Servers ins Internet: nur HTTPS, nur öffentliche IPv4-Adressen, auch nach Weiterleitungen, mit Grenzen für Größe, Zeit und Anzahl. Nur PNG, JPEG und WebP, kein SVG |
| Container | Nicht-Root, nur lesbar außer `/data`, ohne Sonderrechte, mit Speichergrenze |
| Lieferkette | Actions auf feste Commits gepinnt, minimale Rechte, Dependabot. Die Python-Pakete werden bei jeder Änderung am Server auf bekannte Lücken geprüft |
| Tests | Jede Adresse wird ohne Token und mit dem Frostock-Zugang geprüft. Kommt eine neue Adresse dazu, schlägt der Test fehl, bis sie aufgenommen ist. Die fertige App wird im Emulator gegen einen echten Server durchgespielt |

Ein Handy mit entsperrtem Bildschirm zeigt die Listen, auch im Widget. Eine zusätzliche App-Sperre gibt es nicht.

## Phasen

| Phase | Inhalt | Stand |
|---|---|---|
| 1 | Repository, Icon, Release-Gerüst, API-Beschreibung | umgesetzt |
| 2 | Server mit Tests | umgesetzt |
| 3 | Android-App, Weboberfläche für das iPad | umgesetzt |
| 4 | Frostock-Anbindung (im Frostock-Repository) | umgesetzt |
| 5 | Feinschliff: Senden der Warteschlange im Hintergrund, Eintragen auf mehrere Listen, Suche, Abhaken über die ganze Zeile | umgesetzt, App 1.0.0 |

Weitere Änderungen ergeben sich aus der Nutzung.

## Datenschutz im Repository

Keine echten Einkaufslisten, Hostnamen, IP-Adressen, Token, Passwörter oder Keystores. `.env.example` enthält nur Platzhalter, `data/` ist ignoriert, Testdaten sind erfunden. Auch Logos von Läden gehören nicht hinein, es sind geschützte Marken.
