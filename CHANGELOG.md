# Changelog

Alle nennenswerten Änderungen am Server stehen hier. Das Format folgt [Keep a Changelog](https://keepachangelog.com/de/1.1.0/), die Versionierung [Semantic Versioning](https://semver.org/lang/de/). Die Android-App hat ein eigenes Changelog unter `android/CHANGELOG.md`.

## [Unreleased]

## [0.7.1] - 2026-12-31

- Die Kategorie eines bekannten Artikels lässt sich ändern. Die nächste App-Version braucht dafür diese Server-Version, bitte zuerst den Server aktualisieren.

## [0.7.0] - 2026-12-31

- Neu: Angebotspreis. Zu einem Angebot lässt sich ein Preis speichern, er gilt nur in diesem Laden und nur für einen Einkauf. Die nächste App-Version braucht dafür diese Server-Version, bitte zuerst den Server aktualisieren.
- Weboberfläche: Sobald ein Zeitraum gewählt ist, erscheint ein freiwilliges Preisfeld. Schneller geht es mit „Butter 1,49“ im Namensfeld, das heißt ohne weitere Auswahl „diese Woche“. In der Liste steht dann „% 1,49 € bis So“.

## [0.6.1] - 2026-12-31

- Weboberfläche: Die Version steht unter „Geräte und Design“.

## [0.6.0] - 2026-12-30

- Neu: Einträge merken sich, wenn es einen Artikel heute nicht gab. Die nächste App-Version braucht dafür diese Server-Version, bitte zuerst den Server aktualisieren.
- Weboberfläche: Bei solchen Artikeln steht „heute nicht bekommen“ oder „gestern nicht bekommen“ dabei.

## [0.5.2] - 2026-12-29

- Weboberfläche: Ein Artikel unter „Zuletzt abgehakt“ lässt sich einzeln entfernen, durch Wischen nach links.

## [0.5.1] - 2026-12-29

- Weboberfläche: Die Datumsfelder beim Angebot sind kleiner und ragen am iPad nicht mehr ineinander.

## [0.5.0] - 2026-12-29

- Angebote können auch einen eigenen Zeitraum mit erstem und letztem Tag haben. Die nächste App-Version braucht dafür diese Server-Version, bitte zuerst den Server aktualisieren.
- Weboberfläche: Die Angebotszeile ist hervorgehoben und hat neu „Datum“ mit „Von“ und „Bis“. Das Schild nennt nahe Tage mit Wochentag („% bis Sa“), spätere mit Datum („% ab 7.1.“).

## [0.4.2] - 2026-12-29

- Technische Komponenten im Hintergrund wurden aktualisiert (fastapi 0.168.3 → 0.168.4).

## [0.4.1] - 2026-12-28

- Weboberfläche: Suche in Artikelnamen und Notizen aller Läden, mit Filter Alle, Artikel oder Notizen. Antippen öffnet den Laden, ein abgehakter Artikel steht dort gleich zum Eintragen bereit.

## [0.4.0] - 2026-12-25

- Artikel lassen sich als „im Angebot“ speichern: diese Woche, nächste Woche oder ohne Ende. Das Angebot gilt nur im jeweiligen Laden und nur für einen Einkauf. Die App braucht dafür diese Server-Version.
- Weboberfläche: Angebot beim Eintragen und beim Ändern wählen. Hinter dem Namen steht „% bis So“, „% ab Mo“ oder „%“, nach Ablauf „% vorbei“.

## [0.3.1] - 2026-12-23

- Weboberfläche: Das Logo steht auch über der Liste, links neben dem Namen des Ladens.

## [0.3.0] - 2026-12-23

- Läden können ein Logo haben. Der Server holt es von der Webseite des Ladens, ersatzweise über den Favicon-Dienst von Google, und speichert es. Dafür braucht er Zugang zum Internet. Ein eigenes Bild geht auch.
- Weboberfläche: Logos in der Ladenliste, einzustellen unter „Ändern“ neben dem Namen des Ladens.

## [0.2.1] - 2026-12-23

- Kommt ein abgehakter Artikel neu auf die Liste, beginnt er ohne die Menge vom letzten Einkauf. Das gilt auch für das „+“ unter „Zuletzt abgehakt“ in der Weboberfläche. In der Android-App nimmt das „+“ nur den Haken zurück und behält die Menge.

## [0.2.0] - 2026-12-23

- Frostock erfährt jetzt, ob ein Artikel schon offen auf der Liste steht, und kann fragen, ob die Menge erhöht werden soll. Dafür braucht es die nächste Frostock-Version nach 1.3.1.

## [0.1.0] - 2026-12-22

- Erste Version: Läden, Kategorien mit Vorschlägen, Einträge, Abgleich zwischen mehreren Geräten mit Live-Aktualisierung, Export.
- Zugänge: Kopplung von Handys mit einem Code, eigener eingeschränkter Zugang für Frostock, Sperren von jedem Handy aus.
- Weboberfläche zum Eintragen am iPad: Artikel hinzufügen, ändern und löschen, auch für mehrere Läden auf einmal.
