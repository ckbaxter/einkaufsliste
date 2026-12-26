# Einkaufsliste — Aufgaben-Runner für die wiederkehrenden Befehle (Deploy, Release, Icon).
#
# Überschreibbare Variablen (z. B. `make release V=0.2.0`):
#   V        Version für `release` (Server, Datei VERSION) und `android-release` (App, Pflicht)
#   IMAGE    Name des lokal gebauten Images für `build` und `deploy-local` (Standard: einkaufsliste)
#   COMPOSE  Compose-Aufruf (Standard: docker compose)
#   CONFIRM  `yes` überspringt die Rückfrage bei `release` und `android-release` (Standard: leer)
#
# Server-Version: Datei VERSION. App-Version: eigene Zählung über android/CHANGELOG.md und den Tag android-vX.Y.Z.

SHELL := /bin/bash
.DEFAULT_GOAL := help

IMAGE   ?= einkaufsliste
COMPOSE ?= docker compose
PYTHON  ?= python3

.PHONY: help version pull deploy build deploy-local new-code frostock-token test test-web run release android-release icon

# Hilfe: jedes Ziel mit einem "## Text" hinter dem Namen erscheint automatisch in "make help".
help: ## Diese Übersicht anzeigen
	@echo "Einkaufsliste $$(cat VERSION)"
	@echo ""
	@echo "Aufruf: make <Ziel> [Parameter]"
	@echo ""
	@awk 'BEGIN {FS = ":.*## "} /^[a-zA-Z_-]+:.*## / {printf "  %-16s %s\n", $$1, $$2}' $(MAKEFILE_LIST)
	@echo ""
	@echo "Beispiele:"
	@echo "  make deploy                    Neues Image aus ghcr.io holen und einkaufsliste neu erstellen (auf dem Docker-Host)"
	@echo "  make release V=0.2.0           Server-Release 0.2.0: Tag v0.2.0, Image und GitHub-Release entstehen in GitHub Actions"
	@echo "  make android-release V=0.1.0   App-Release 0.1.0: Tag android-v0.1.0, signierte APK entsteht in GitHub Actions"

version: ## Server-Version aus der Datei VERSION ausgeben
	@cat VERSION

# Tests des Servers (pytest)
test: ## Tests des Servers ausführen (pytest)
	$(PYTHON) -m pytest

# Durchlauf der Weboberfläche. Vorher einmal: pip install -r requirements-web.txt && playwright install --with-deps webkit
test-web: ## Weboberfläche im Browser durchspielen (WebKit)
	$(PYTHON) -m pytest tests_web

# Server lokal starten (ohne Docker). Daten landen in ./data, Port 8080, nur auf diesem Rechner erreichbar.
run: ## Server lokal starten (ohne Docker, Daten in ./data)
	cd app && EINKAUFSLISTE_DATA_DIR=$(CURDIR)/data \
		$(PYTHON) -m uvicorn einkaufsliste.main:app --host 127.0.0.1 --port 8080

# Image aus der GitHub Container Registry holen (bei privatem Paket vorher: docker login ghcr.io)
pull: ## Image aus der GitHub Container Registry holen
	$(COMPOSE) pull einkaufsliste

# Neues Image holen und einkaufsliste neu erstellen
deploy: pull ## Image holen und einkaufsliste neu erstellen
	$(COMPOSE) up -d --force-recreate einkaufsliste

# Kopplungscode für ein weiteres Handy (der erste steht beim ersten Start auch im Log)
new-code: ## Kopplungscode für ein Handy erzeugen (gültig 5 Minuten)
	$(COMPOSE) exec einkaufsliste python -m einkaufsliste.cli new-code

# Token für Frostock: darf nur Listen lesen und Artikel anlegen. Wird genau einmal angezeigt.
frostock-token: ## Token für Frostock erzeugen (für die .env von Frostock)
	$(COMPOSE) exec einkaufsliste python -m einkaufsliste.cli new-service-token Frostock

# Image lokal bauen (Tags: <version> und latest), ohne Cache
build: ## Image lokal bauen (Tags <version> und latest)
	docker build --no-cache --build-arg VERSION=$$(cat VERSION) \
		-t $(IMAGE):$$(cat VERSION) -t $(IMAGE):latest .

# Erst git pull (nur Fast-Forward), dann lokal bauen und genau dieses Image starten (statt des Pakets aus ghcr.io).
# build läuft als eigener make-Aufruf, damit er die Version nach dem Pull liest.
deploy-local: ## git pull, lokal bauen und dieses Image starten
	git pull --ff-only
	$(MAKE) build
	EINKAUFSLISTE_IMAGE=$(IMAGE) EINKAUFSLISTE_IMAGE_TAG=latest $(COMPOSE) up -d --force-recreate einkaufsliste

# Server-Release: prüft die Voraussetzungen, holt mit "git pull --ff-only" den Stand von origin/main,
# schreibt VERSION und den CHANGELOG-Abschnitt, setzt den annotierten Tag vX.Y.Z und pusht Branch und Tag.
# V kommt über die Umgebung ($$V), nicht in den Shell-Text.
release: export V := $(V)
release: ## Server-Release: make release [V=X.Y.Z] (ohne V: Version aus VERSION)
	@set -eu; \
	[ "$$(git rev-parse --abbrev-ref HEAD)" = "main" ] \
		|| { echo "Fehler: Releases werden nur auf main erstellt"; exit 1; }; \
	[ -z "$$(git status --porcelain)" ] \
		|| { echo "Fehler: Der Arbeitsbaum hat uncommittete Änderungen (git status)"; exit 1; }; \
	git pull --ff-only --quiet --tags origin main \
		|| { echo "Fehler: git pull --ff-only origin main ist nicht möglich"; exit 1; }; \
	cur="$$(cat VERSION)"; new="$${V:-$$cur}"; \
	echo "$$new" | grep -Eq '^(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)$$' \
		|| { echo "Fehler: '$$new' ist keine Version der Form X.Y.Z"; exit 1; }; \
	[ "$$(printf '%s\n%s\n' "$$cur" "$$new" | sort -V | tail -n 1)" = "$$new" ] \
		|| { echo "Fehler: $$new ist niedriger als die Datei VERSION ($$cur)"; exit 1; }; \
	! git rev-parse -q --verify "refs/tags/v$$new" >/dev/null \
		|| { echo "Fehler: Der Tag v$$new existiert schon"; exit 1; }; \
	grep -q '^## \[Unreleased\]' CHANGELOG.md \
		|| { echo "Fehler: CHANGELOG.md hat keinen Abschnitt '## [Unreleased]'"; exit 1; }; \
	if grep -q "^## \[$$new\]" CHANGELOG.md; then rewrite=0; else \
		awk '/^## \[Unreleased\]/ {f=1; next} /^## \[/ {f=0} f && /^- / {n++} END {exit n ? 0 : 1}' CHANGELOG.md \
			|| { echo "Fehler: Unter '## [Unreleased]' im CHANGELOG.md steht kein Eintrag"; exit 1; }; \
		rewrite=1; \
	fi; \
	echo "Server-Release v$$new (aktuelle VERSION: $$cur)"; \
	if [ "$(CONFIRM)" != "yes" ]; then \
		printf 'Tag v%s setzen und pushen (startet Image und GitHub-Release)? [j/N] ' "$$new"; \
		read -r A || A=""; \
		case "$$A" in j|J|y|Y) ;; *) echo "Abgebrochen."; exit 1;; esac; \
	fi; \
	echo "$$new" > VERSION; \
	if [ "$$rewrite" = 1 ]; then \
		awk -v v="$$new" -v d="$$(date +%F)" \
			'/^## \[Unreleased\]/ && !done {print; print ""; print "## [" v "] - " d; done=1; next} {print}' \
			CHANGELOG.md > CHANGELOG.md.tmp && mv CHANGELOG.md.tmp CHANGELOG.md; \
	fi; \
	git add VERSION CHANGELOG.md; \
	if ! git diff --cached --quiet; then git commit -q -m "Einkaufsliste $$new"; fi; \
	git tag -a "v$$new" -m "Einkaufsliste $$new" \
		|| { echo "Fehler: git tag fehlgeschlagen"; exit 1; }; \
	git push --follow-tags origin main \
		|| { echo "Fehler beim Push. Lokalen Tag zurücknehmen mit: git tag -d v$$new"; exit 1; }; \
	echo "✓ v$$new gepusht – Image und GitHub-Release werden in GitHub Actions gebaut."

# App-Release: git pull --ff-only, danach [Unreleased] in android/CHANGELOG.md zu [X.Y.Z] machen,
# committen, Tag android-vX.Y.Z setzen und pushen. Der Tag startet den Workflow android-release.yml, der beide Apps
# veröffentlicht (mit Server als android-vX.Y.Z, „Einkaufsliste Solo“ als solo-vX.Y.Z).
# Die App-Version ist von der Server-Version (VERSION) unabhängig; V ist Pflicht.
android-release: export V := $(V)
android-release: ## App-Release: make android-release V=X.Y.Z (beide Apps, signiert)
	@set -eu; \
	[ -n "$$V" ] || { echo "Fehler: Version angeben, z. B. make android-release V=0.1.0"; exit 1; }; \
	echo "$$V" | grep -Eq '^(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)$$' \
		|| { echo "Fehler: '$$V' ist keine Version der Form X.Y.Z"; exit 1; }; \
	[ "$$(git rev-parse --abbrev-ref HEAD)" = "main" ] \
		|| { echo "Fehler: App-Releases werden nur auf main erstellt"; exit 1; }; \
	[ -z "$$(git status --porcelain)" ] \
		|| { echo "Fehler: Der Arbeitsbaum hat uncommittete Änderungen (git status)"; exit 1; }; \
	git pull --ff-only --quiet --tags origin main \
		|| { echo "Fehler: git pull --ff-only origin main ist nicht möglich"; exit 1; }; \
	! git rev-parse -q --verify "refs/tags/android-v$$V" >/dev/null \
		|| { echo "Fehler: Der Tag android-v$$V existiert schon"; exit 1; }; \
	grep -q '^## \[Unreleased\]' android/CHANGELOG.md \
		|| { echo "Fehler: android/CHANGELOG.md hat keinen Abschnitt '## [Unreleased]'"; exit 1; }; \
	if grep -q "^## \[$$V\]" android/CHANGELOG.md; then rewrite=0; else \
		awk '/^## \[Unreleased\]/ {f=1; next} /^## \[/ {f=0} f && /^- / {n++} END {exit n ? 0 : 1}' android/CHANGELOG.md \
			|| { echo "Fehler: Unter '## [Unreleased]' in android/CHANGELOG.md steht kein Eintrag"; exit 1; }; \
		rewrite=1; \
	fi; \
	echo "App-Release android-v$$V"; \
	if [ "$(CONFIRM)" != "yes" ]; then \
		printf 'Tag android-v%s setzen und pushen (startet die APK-Signatur und das Release)? [j/N] ' "$$V"; \
		read -r A || A=""; \
		case "$$A" in j|J|y|Y) ;; *) echo "Abgebrochen."; exit 1;; esac; \
	fi; \
	if [ "$$rewrite" = 1 ]; then \
		awk -v v="$$V" -v d="$$(date +%F)" \
			'/^## \[Unreleased\]/ && !done {print; print ""; print "## [" v "] - " d; done=1; next} {print}' \
			android/CHANGELOG.md > android/CHANGELOG.md.tmp && mv android/CHANGELOG.md.tmp android/CHANGELOG.md; \
	fi; \
	git add android/CHANGELOG.md; \
	if ! git diff --cached --quiet; then git commit -q -m "Einkaufsliste Android $$V"; fi; \
	git tag -a "android-v$$V" -m "Einkaufsliste Android $$V" \
		|| { echo "Fehler: git tag fehlgeschlagen"; exit 1; }; \
	git push --follow-tags origin main \
		|| { echo "Fehler beim Push. Lokalen Tag zurücknehmen mit: git tag -d android-v$$V"; exit 1; }; \
	echo "✓ android-v$$V gepusht – beide Apps werden in GitHub Actions signiert und veröffentlicht (android-v$$V und solo-v$$V)."

# Icon-PNGs aus den SVG-Dateien in assets/icon erzeugen (braucht rsvg-convert, Paket librsvg2-bin)
icon: ## Icon-PNGs aus assets/icon/*.svg erzeugen
	@command -v rsvg-convert >/dev/null 2>&1 || { echo "✗ rsvg-convert fehlt (Paket librsvg2-bin)"; exit 1; }
	@for s in 1024 512 192 48; do rsvg-convert -w $$s -h $$s assets/icon/icon.svg -o assets/icon/icon-$$s.png; done
	@for s in 512 192; do cp assets/icon/icon-$$s.png web/icons/icon-$$s.png; done
	@sed 's/ rx="16"//' assets/icon/icon.svg | rsvg-convert -w 180 -h 180 -o web/icons/apple-touch-icon.png
	@rsvg-convert -w 1024 -h 1024 assets/icon/icon-foreground.svg -o assets/icon/icon-foreground-1024.png
	@echo "✓ Icons erzeugt"
