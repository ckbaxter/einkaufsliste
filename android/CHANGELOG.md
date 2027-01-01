# Änderungen an der Android-App

Neue Änderungen kommen unter `## [Unreleased]` (ein Stichpunkt je Änderung, kurz, ohne Versionsnummer). Beim App-Release macht `make android-release V=X.Y.Z` daraus den Abschnitt `## [X.Y.Z] - Datum`, committet ihn und setzt den Tag `android-vX.Y.Z`. Beide Apps, die mit Server und „Einkaufsliste Solo“, erscheinen gemeinsam und teilen sich diese Datei: Betrifft ein Punkt nur eine davon, steht das dabei. Jeder Abschnitt wird als Beschreibung in beide GitHub-Releases übernommen. Änderungen am Server stehen im `CHANGELOG.md` im Hauptordner.

## [Unreleased]

## [1.14.0] - 2027-01-01

- Neu: Tipps in der App. Ein einmaliger Hinweis über der Liste zeigt die Gesten, alles Weitere steht jederzeit unter ⋮ → Tipps.
- Beim ersten Wischen nach links erklärt die App, was passiert. Bei abgehakten Artikeln fragt sie einmal nach, bevor sie etwas entfernt.
- Einstellungen → „Widget hinzufügen“ legt das Widget auf den Startbildschirm. Der Laden lässt sich danach wählen.
- Beim Angebot erinnert ein Tipp daran, dass der Preis gleich mit eingetippt werden kann („Butter 1,49“).

## [1.13.1] - 2026-12-31

- Einstellungen → Bekannte Artikel: Antippen eines Artikels ändert seine Kategorie. Sie gilt in allen Läden. App mit Server: Bitte zuerst den Server aktualisieren.

## [1.13.0] - 2026-12-31

- Neu: Angebotspreis zum Vergleichen im Laden. Sobald ein Zeitraum gewählt ist, erscheint daneben ein freiwilliges Preisfeld. In der Liste und im Widget steht dann „% 1,49 € bis So“, ändern lässt er sich beim Bearbeiten. App mit Server: Bitte zuerst den Server aktualisieren.
- Schneller: Den Preis gleich mit eintippen, zum Beispiel „Butter 1,49“ oder „Butter 2 €“. Ohne gewählten Zeitraum gilt das Angebot diese Woche.

## [1.12.0] - 2026-12-30

- Neu: „Gibt’s heute nicht“. Einen offenen Artikel nach links wischen und wählen: „Morgen wieder zeigen“ oder in einen anderen Laden verschieben. Bis zum nächsten Tag steht er grau unten in der Liste, der Pfeil holt ihn sofort zurück. App mit Server: Bitte zuerst den Server aktualisieren.

## [1.11.0] - 2026-12-30

- Neu: Kundenkarte je Laden. In der Liste über ⋮ einrichten, danach öffnet das Kartensymbol oben die App des Ladens (z. B. Lidl Plus) oder zeigt ein Bild deiner Karte groß und hell, auch offline. Die Karte bleibt auf diesem Handy.
- Neu: Liste als Text teilen. Über ⋮ gehen die offenen Artikel mit Menge an WhatsApp, E-Mail und andere Apps.

## [1.10.2] - 2026-12-30

- „Auch auf“ ist beim Eintippen dezent blau hervorgehoben, gewählte Läden sind kräftig blau.

## [1.10.1] - 2026-12-29

- Beim Bearbeiten eines Artikels stehen Kategorien und Unterkategorien alphabetisch, „Sonstiges“ bleibt unten.

## [1.10.0] - 2026-12-29

- Beim Eintippen stehen bekannte Artikel jetzt ganz oben, in einer Karte über der Liste, darunter Angebot und „Auch auf“. Ein Tipp auf den Artikel trägt ihn ein, auch einen neuen. Ein gewähltes Angebot steht gleich am Artikel.
- Ein Tipp neben die Karte oder „Zurück“ schließt sie, das Feld antippen öffnet sie wieder. Abgehakt wird dabei nichts.

## [1.9.2] - 2026-12-29

- Einen Artikel unter „Zuletzt abgehakt“ nach links wischen, um ihn einzeln zu entfernen. Es gibt kein „Rückgängig“.

## [1.9.1] - 2026-12-29

- „Auch auf“: Die Läden stehen alphabetisch und füllen die Zeilen besser aus. Passt ein Laden nicht mehr in die Zeile, rückt ein kürzerer nach.

## [1.9.0] - 2026-12-29

- Angebot beim Eintippen: eigenes, farbig hervorgehobenes Feld, ein Tipp auf den Zeitraum genügt.
- Neu: Angebote mit Datum. „Datum“ öffnet einen Kalender für „Von“ und „Bis“, ohne „Von“ gilt das Angebot ab sofort. In der Liste steht zum Beispiel „% ab 7.1.“ oder „% bis Sa“. App mit Server: Bitte zuerst den Server aktualisieren.
- „Auch auf“ bricht um, wenn nicht alle Läden in eine Zeile passen.

## [1.8.3] - 2026-12-29

- Technische Komponenten im Hintergrund wurden aktualisiert (core-ktx 1.16.0 → 1.20.0).

## [1.8.2] - 2026-12-28

- Einstellungen → Updates: „Zuletzt geprüft“ steht jetzt immer da, auch neben dem Ergebnis der Suche. Nach einer fehlgeschlagenen Suche ist es der Zeitpunkt der letzten erfolgreichen.

## [1.8.1] - 2026-12-28

- Behoben: Kommt ein Artikel weiter oben in die Liste, als gerade zu sehen ist, scrollt sie nach dem Eintragen dorthin. Steht die Liste ganz oben, bleibt sie auch dort.

## [1.8.0] - 2026-12-27

- Läuft jetzt schon ab Android 12 (vorher Android 16).

## [1.7.0] - 2026-12-27

- Neu: Widget für den Startbildschirm. Es zeigt die Liste eines Ladens in deiner Gangfolge, Antippen hakt ab, + öffnet die Liste mit offener Tastatur. Beim Ablegen wählst du den Laden, die Größe ist frei.
- Nach dem Abhaken im Widget stehen dort „Rückgängig“ und, wenn der Artikel noch auf anderen Listen steht, „Auch bei …“.
- App mit Server: Das Widget zeigt den letzten Stand, gleicht etwa alle 30 Minuten ab und auf Wunsch sofort über den Pfeil.

## [1.6.0] - 2026-12-26

- Neu: „Einkaufsliste Solo“, eine eigene App, die ganz ohne Server auf einem einzelnen Handy läuft. Für die App mit Server ändert sich nichts.

## [1.5.2] - 2026-12-25

- In der Übersicht steht neben dem Laden, wie viele Artikel dort gerade im Angebot sind, z. B. „3 Angebote“. Darunter kommen diese Artikel zuerst, farbig hervorgehoben.

## [1.5.1] - 2026-12-25

- Behoben: Die automatische Update-Suche lief nur, wenn die App neu gestartet wurde. Jetzt sucht sie auch, wenn du sie aus dem Hintergrund wieder öffnest und die letzte Prüfung einen Tag her ist.

## [1.5.0] - 2026-12-25

- Artikel als „im Angebot“ markieren: beim Eintippen „% Angebot“ wählen, für diese Woche, nächste Woche oder ohne Ende. In der Liste steht hinter dem Namen „% bis So“, „% ab Mo“ oder „%“. Dafür braucht es die nächste Server-Version nach 0.3.1.
- Wurde ein Artikel in der Angebotswoche nicht gekauft, steht ab Montag „% vorbei“ dahinter. Langes Drücken ändert oder entfernt das Angebot.

## [1.4.0] - 2026-12-24

- Nach dem Abhaken lässt sich der letzte Artikel über „Rückgängig“ unten zurückholen, auch auf allen Listen, auf denen er mit abgehakt wurde.
- Der Bildschirm bleibt an, solange eine Liste offen ist. Abschaltbar unter Einstellungen → Beim Einkaufen.
- Artikel in einen anderen Laden verschieben: lange drücken und den Laden wählen. Menge und Notiz ziehen mit um. Geht auch offline.
- App-Symbol lange drücken zeigt die drei zuletzt genutzten Läden. Antippen öffnet die Liste mit offener Tastatur.
- Text aus anderen Apps mit der Einkaufsliste teilen, z. B. die Zutaten eines Rezepts: Jede Zeile wird ein Artikel mit Menge, vor dem Eintragen lässt sich auswählen und ändern.

## [1.3.2] - 2026-12-23

- Behoben: Auf manchen Handys fehlten die Logos dauerhaft, wenn sie schon vor dem Update der App eingestellt waren. Die App holt nach dem Update einmal den ganzen Stand neu.
- Schlägt das Laden eines Logos fehl, versucht die App es von selbst noch einmal.
- Einstellungen → Kategorien: Haupt- und Unterkategorien stehen alphabetisch. „Sonstiges“ bleibt unten. Die Gangfolge der Läden bleibt wie eingestellt.

## [1.3.1] - 2026-12-23

- In der Liste steht das Logo des Ladens oben links neben dem Namen. Die Kopfzeile bleibt gleich hoch.

## [1.3.0] - 2026-12-23

- Läden zeigen ihr Logo statt des Anfangsbuchstabens, auch offline. Einzustellen unter Einstellungen → Läden → Ändern: Webseite eintragen, z. B. „lidl.de“, oder ein eigenes Bild wählen. Dafür braucht es die nächste Server-Version nach 0.2.1.
- Der Knopf „Neuer Laden“ hat jetzt auch für Vorleseprogramme einen Namen.

## [1.2.0] - 2026-12-23

- Einstellungen: Neuer Abschnitt „Version“ mit der Version der App und des Servers. „Dieses Gerät“ steht jetzt über „Updates“.

## [1.1.0] - 2026-12-23

- Kommt ein abgehakter Artikel neu auf die Liste, beginnt er ohne die Menge vom letzten Einkauf. Das „+“ unter „Zuletzt abgehakt“ nimmt nur den Haken zurück und behält sie. Dafür braucht es die nächste Server-Version nach 0.2.0.
- Updates: Auch bei der Suche von Hand öffnet sich ein Fenster mit den Neuerungen. Es zeigt alle Versionen seit der installierten, nicht nur die neueste.
- Nach einem Update zeigt die App beim ersten Start einmal, was neu ist. Bei rein technischen Updates entfällt das Fenster.
- Einstellungen → Updates: „Was ist neu?“ zeigt die Änderungen aller bisherigen Versionen, auch offline.

## [1.0.0] - 2026-12-23

- Offene Artikel werden abgehakt, wenn man irgendwo auf die Zeile tippt, nicht mehr nur aufs Kästchen. Bearbeiten öffnet sich mit langem Drücken auf den Artikel.

## [0.4.2] - 2026-12-22

- Das Eingabefeld oben zeigt den Text ohne Abschneiden und mittig. Der „+“-Knopf ist etwas kleiner.

## [0.4.1] - 2026-12-22

- Offene Artikel sind gleich hoch, auch mit Notiz oder „auch bei“. Das Eingabefeld oben ist etwas kleiner.

## [0.4.0] - 2026-12-22

- Beim Eintippen lässt sich ein Artikel in einem Schritt auf mehrere Listen setzen („Auch auf“), auch offline.
- Wartende Änderungen werden auch gesendet, wenn die App geschlossen ist, sobald der Server erreichbar ist.
- Die Notiz eines Artikels wird gespeichert, sobald das Feld verlassen wird, auch über „Fertig“ der Tastatur. Die Schaltflächen im Bearbeiten-Dialog bleiben beim Tippen sichtbar.
- Lupe oben in der Liste: sucht in Artikelnamen und Notizen aller Läden, auch offline.

## [0.2.2] - 2026-12-22

- Offene Artikel zeigen ihre Unterkategorie mit Symbol unter dem Namen, ohne dass die Zeile höher wird.

## [0.2.1] - 2026-12-22

- Offene Artikel haben die Farbe ihrer Kategorie als dezenten Hintergrund, im hellen und im dunklen Design.

## [0.1.1] - 2026-12-22

- Liste kompakter: niedrigere Artikelzeilen und kleinere Abstände, damit mehr auf den Bildschirm passt.

## [0.1.0] - 2026-12-22

- Erste Version: Listen je Laden, Schnelleingabe mit Vorschlägen, Kategorien mit Symbolen, eigene Gangfolge je Laden, Abfrage bei Artikeln auf mehreren Listen, „Zuletzt abgehakt“, Offline-Betrieb, Hell/Dunkel, Geräteverwaltung, Update-Hinweis.
