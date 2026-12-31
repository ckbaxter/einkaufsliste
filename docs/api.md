# Einkaufsliste – Datenmodell und API

Diese Beschreibung gilt für den Server (`app/`), die Weboberfläche (`web/`), die Android-App (`android/`) und die Anbindung von Frostock. Sie ist verbindlich: Änderungen zuerst hier, dann im Code.

## Grundregeln

- Basis-Pfad: `/api/v1`. Alles als JSON in UTF-8, höchstens 64 KB je Anfrage.
- Zeitstempel: ISO 8601 in UTC, z. B. `2026-12-22T18:00:00Z`.
- Authentifizierung: `Authorization: Bearer <token>`, im Browser das Cookie aus `POST /session`. Ausnahmen: `GET /health`, `POST /devices/pair` und `POST /session`.
- Jeder gespeicherte Datensatz hat `id` (UUID), `version` (startet bei 1, steigt bei jeder Änderung), `seq` (globale Änderungsnummer), `updatedAt` und `deletedAt` (null oder Zeitstempel).
- Gelöschte Datensätze bleiben als Tombstone erhalten, damit andere Geräte die Löschung mitbekommen.
- Ändern (`PATCH`) und Löschen (`DELETE`) schicken die `version` mit, die der Client kennt. Passt sie nicht, antwortet der Server mit `409`.
- Unbekannte Felder werden abgelehnt.
- Fehler: `{"error": "<code>", "message": "<kurz, deutsch>"}`.

| Code | HTTP | Bedeutung |
|---|---|---|
| `code_invalid` | 400 | Kopplungscode falsch, verbraucht oder abgelaufen |
| `unauthorized` | 401 | Token fehlt, ist ungültig oder gesperrt |
| `forbidden` | 403 | Dieser Zugang (Dienst) darf das nicht, oder die Anfrage kommt von einer fremden Seite |
| `not_found` | 404 | Datensatz existiert nicht |
| `version_conflict` | 409 | Inzwischen geändert; `current` enthält den aktuellen Stand |
| `in_use` | 409 | Löschen nicht möglich, wird noch verwendet |
| `logo_not_found` | 422 | Zur Webseite gibt es kein brauchbares Logo |
| `too_large` | 413 | Anfrage größer als 64 KB |
| `validation_error` | 422 | Eingabe ungültig (Felder in `fields`) |
| `too_many_requests` | 429 | Zu viele Kopplungsversuche, falsche Token oder Logo-Abrufe |

## Zugänge

| Rolle | Wer | Darf |
|---|---|---|
| `app` | Handys und Weboberfläche, gekoppelt mit einem Code | alles |
| `service` | Frostock, Token von der Kommandozeile | nur `GET /stores` und `POST /items` |

Token laufen nicht ab. Jedes Handy kann jeden Zugang sperren (`DELETE /devices/{id}`). Der Token ist danach sofort ungültig.

## Datenmodell

| Datensatz | Felder |
|---|---|
| `store` (Laden, je eine Liste) | `name` (1–40), `color` (`#RRGGBB`), `sortOrder`, `categoryOrder` (gemeinsame Gangfolge: IDs von Hauptkategorien), `logo` (Prüfsumme des Bildes oder null), `website` (Webseite, von der das Logo kommt, sonst null) |
| `category` | `name` (1–40), `icon` (Emoji), `color`, `parentId` (null = Hauptkategorie), `sortOrder`, `keywords` (für Vorschläge), `fallback` (true nur bei „Sonstiges“) |
| `product` (Artikel) | `name` (1–80), `categoryId` |
| `item` (Eintrag auf einer Liste) | `storeId`, `productId`, `quantity` (freier Text, ≤ 20), `note` (≤ 200), `offer` (Angebot: null, `open`, der Montag der Angebotswoche, z. B. `2026-12-21`, oder ein Zeitraum `von/bis`, z. B. `2027-01-07/2027-01-09`), `price` (Angebotspreis in Euro als Text mit Punkt und zwei Nachkommastellen, z. B. `1.49`, höchstens `9999.99`, sonst null), `missed` (Tag, an dem es den Artikel nicht gab, z. B. `2026-12-30`, sonst null; Abhaken und erneutes Eintragen entfernen ihn), `done`, `doneAt` |
| `device` | `id`, `name`, `role`, `createdAt`, `lastSeenAt`, `current` (das anfragende Gerät) |

### Regeln

- Ein Artikel gilt als derselbe, wenn der Name ohne Groß-/Kleinschreibung und doppelte Leerzeichen gleich ist. Er hat genau eine Kategorie, sie gilt in allen Läden.
- Je Laden gibt es höchstens einen Eintrag pro Artikel. Steht derselbe Artikel in mehreren Läden, haben die Einträge dieselbe `productId`. Daran erkennt die App, wann sie beim Abhaken nachfragt.
- Abgehakte Einträge bleiben für „Zuletzt abgehakt“ stehen. Wird der Artikel wieder hinzugefügt (`POST /items`), öffnet der Server den vorhandenen Eintrag. Die Notiz bleibt, Menge und Angebot vom letzten Mal entfallen. Wird nur der Haken entfernt (`POST /items/{id}/done`), bleiben auch sie.
- Ein Angebot gehört zum Eintrag und gilt deshalb nur in diesem Laden: `open` ohne Ende, sonst von Montag bis Sonntag der genannten Woche oder vom ersten bis zum letzten Tag des Zeitraums. Der Server speichert es nur. Ob es gilt, bevorsteht oder vorbei ist, rechnen die Clients aus dem Datum des Geräts. Abgelaufene Angebote bleiben stehen, damit man sie sieht.
- Ein Preis gehört immer zu einem Angebot. Ohne Angebot speichert der Server keinen, und mit dem Angebot entfällt auch er. Trägt `POST /items` bei einem offenen Artikel ein anderes Angebot ohne Preis ein, entfällt der alte Preis. `PATCH` behält ihn, wenn sich nur der Zeitraum ändert.
- Neue Artikel bekommen die Kategorie mit dem am besten passenden Stichwort (ganzes Wort vor Wortende vor Wortanfang), sonst „Sonstiges“. Wählt jemand eine Kategorie, merkt sich der Artikel diese.
- Kategorien haben höchstens zwei Ebenen. „Sonstiges“ und Kategorien mit Unterkategorien lassen sich nicht löschen. Beim Löschen wandern die Artikel zur Hauptkategorie, sonst zu „Sonstiges“.
- `categoryOrder` ist die gemeinsame Gangfolge eines Ladens. Nicht genannte Kategorien folgen in ihrer normalen Reihenfolge, „Sonstiges“ steht immer am Ende. Eine eigene Gangfolge speichert die App nur auf dem Gerät.

## Endpunkte

### Gesundheit und Geräte

| Methode | Pfad | Zweck |
|---|---|---|
| GET | `/health` | `{"status": "ok", "version": "0.1.0"}`, ohne Anmeldung |
| POST | `/devices/codes` | Kopplungscode erzeugen: `{"code": "123456", "expiresAt": "…"}`, 5 Minuten gültig, einmal verwendbar, nach 5 Fehlversuchen ungültig |
| POST | `/devices/pair` | Koppeln, ohne Token: `{"code": "123456", "name": "Handy"}` → `{"token": "…", "deviceId": "…"}`. Höchstens 10 Versuche je Minute |
| POST | `/session` | Koppeln im Browser, gleiche Eingabe → `{"deviceId": "…"}`. Der Token kommt nur als Cookie |
| GET | `/session` | Ist dieser Browser gekoppelt? `{"deviceId": "…"}` und verlängertes Cookie |
| GET | `/devices` | Gekoppelte Geräte und Dienste |
| DELETE | `/devices/{id}` | Zugang sperren. `me` steht für das anfragende Gerät |

Ohne gekoppeltes Handy schreibt der Server beim Start einen Code ins Log. Später: `make new-code` auf dem Docker-Host oder in der App unter Einstellungen, Geräte.

**Cookie der Weboberfläche:** `__Host-einkaufsliste` mit `HttpOnly`, `Secure` und `SameSite=Strict`, gültig 400 Tage ab dem letzten Öffnen. Kein Skript kann den Token lesen. Schreibende Anfragen mit Cookie und `POST /session` nimmt der Server nur von der eigenen Seite an (`Sec-Fetch-Site: same-origin`, bei älteren Browsern der passende `Origin`). `DELETE /devices/me` löscht das Cookie.

### Läden

| Methode | Pfad | Zweck |
|---|---|---|
| GET | `/stores` | `[{"id": "…", "name": "…"}]`, für die Auswahl in Frostock |
| POST | `/stores` | `{"name": "…", "color": "#C62828", "sortOrder": 0}` |
| PATCH | `/stores/{id}` | `name`, `color`, `sortOrder`, `categoryOrder`, mit `version` |
| DELETE | `/stores/{id}?version=…` | Laden mit allen Einträgen löschen |
| POST | `/stores/{id}/clear-done` | Abgehakte Einträge entfernen |
| GET | `/stores/{id}/logo` | Das Logo als Bild. Clients hängen `?v=<logo>` an, das Bild darf im Zwischenspeicher bleiben |
| POST | `/stores/{id}/logo` | `{"website": "lidl.de"}`: Logo holen und speichern, dauert bis zu etwa 12 Sekunden. Höchstens 10 Abrufe je Minute |
| PUT | `/stores/{id}/logo` | Eigenes Bild als Inhalt der Anfrage: PNG, JPEG oder WebP, 32 bis 1024 Pixel je Seite, höchstens 64 KB |
| DELETE | `/stores/{id}/logo` | Logo entfernen |

**Logos:** Der Server fragt zuerst die Webseite selbst nach ihrem Symbol (`apple-touch-icon`, sonst ein großes Favicon), danach den Favicon-Dienst von Google. Er speichert das Bild in der Datenbank und fragt später nicht wieder nach. `POST`, `PUT` und `DELETE` antworten mit dem Laden und erhöhen dessen `version`, brauchen selbst aber keine: Das zuletzt gesetzte Logo gilt. Die Abrufe gehen nur per HTTPS an öffentliche IPv4-Adressen, auch nach Weiterleitungen.

### Kategorien und Artikel

| Methode | Pfad | Zweck |
|---|---|---|
| POST | `/categories` | `{"name": "…", "icon": "🧄", "color": "#3D8B40", "parentId": null, "sortOrder": 0}` |
| PATCH | `/categories/{id}` | `name`, `icon`, `color`, `sortOrder`, mit `version` |
| DELETE | `/categories/{id}?version=…` | Löschen |
| DELETE | `/products/{id}?version=…` | Artikel aus den Vorschlägen entfernen, nur wenn er auf keiner Liste offen steht |

### Einträge

| Methode | Pfad | Zweck |
|---|---|---|
| POST | `/items` | `{"storeId": "…", "name": "Milch", "quantity": "1 l", "note": null, "offer": null, "price": null, "categoryId": null, "id": null}`. `201` neu, `200` schon vorhanden oder wieder geöffnet. Die Antwort enthält zusätzlich `alreadyOpen`: true, wenn der Artikel vorher schon offen auf der Liste stand. Frostock fragt dann, ob die Menge steigen soll |
| PATCH | `/items/{id}` | `name` (wechselt den Artikel), `quantity`, `note`, `offer` (leerer Text entfernt es), `price` (leerer Text entfernt ihn), `missed` (leerer Text entfernt es), `categoryId` (gilt für den Artikel), mit `version` |
| POST | `/items/{id}/done` | `{"version": 3, "done": true}`, siehe unten |
| DELETE | `/items/{id}?version=…` | Von der Liste nehmen, ohne abzuhaken |

**Wiederholen ohne Schaden:** `POST /items` darf mehrfach kommen. Dieselbe `id` oder ein schon offener Artikel legt nichts doppelt an. Die `id` vergibt die App selbst, damit ein offline angelegter Eintrag nach einer verlorenen Antwort nicht doppelt erscheint. Hat der Laden den Artikel schon, kommt der vorhandene Eintrag mit seiner eigenen `id` zurück.

**Abhaken** gibt nie einen Konflikt, auch nicht verspätet aus der Offline-Warteschlange. Andere Änderungen am Eintrag stören nicht. Nur wenn jemand den Haken nach der gesendeten `version` selbst geändert hat, bleibt dessen neuerer Stand.

## Abgleich

- `GET /sync?since=<cursor>` liefert alles mit `seq > cursor`, auch Tombstones: `{"cursor": 42, "epoch": "a1b2…", "serverTime": "…", "stores": [], "categories": [], "products": [], "items": []}`. Beim ersten Abruf `since=0`.
- Der Client merkt sich `cursor` und `epoch`. Ändert sich die `epoch` (neue Datenbank), verwirft er seinen Stand und beginnt mit `since=0`. Dasselbe gilt, wenn eine neue Client-Version Felder kennt, die sie vorher verworfen hat: Unveränderte Datensätze kommen sonst nicht noch einmal.
- `GET /events` ist ein Server-Sent-Events-Strom. Bei jeder Änderung kommt `changed` mit `{"cursor": 42}`, etwa alle 25 Sekunden ein Ping. Daraufhin ruft der Client `/sync` ab.

## Export

`GET /export` liefert `{"format": "einkaufsliste", "formatVersion": 1, "exportedAt": "…", "stores": [], "categories": [], "products": [], "items": []}` ohne Gelöschtes.
