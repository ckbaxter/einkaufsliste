#!/usr/bin/env python3
"""Bereitet ein App-Release vor, wenn sich seit dem letzten App-Tag nur Abhängigkeiten geändert haben.

  python3 scripts/android_dependency_release.py [--dry-run]

Verglichen wird android/ mit dem höchsten Tag android-vX.Y.Z. Sind in den Gradle-Dateien nur Versionsnummern von
Plugins und Bibliotheken anders, bekommt android/CHANGELOG.md einen Abschnitt mit der nächsten Patch-Version.
Tests, Starttest, Commit, Tag und APK übernimmt der Workflow „Abhängigkeits-Release (Android)“.

Der Gradle-Wrapper (gradlew, gradle/wrapper/) ist reines Build-Werkzeug: Eine neue Gradle-Version löst allein kein Release
aus und hält auch keines auf.

Übersprungen wird (mit Warnung), wenn sich in android/ auch etwas anderes geändert hat (z. B. compileSdk oder
Quelltext), Gradle nicht mehr von der offiziellen Adresse mit Prüfsumme kommt oder unter [Unreleased] schon etwas steht: Das wird von Hand mit "make android-release" veröffentlicht.

Braucht die Git-Historie samt Tags (actions/checkout mit fetch-depth: 0).
In GitHub Actions landet die neue Version in $GITHUB_OUTPUT (version=…).
"""
import argparse
import os
import re
from datetime import date

from dependency_release import ROOT, Skip, add_entry, git, read

TAG_PREFIX = "android-v"
CHANGELOG = "android/CHANGELOG.md"
GRADLE_FILES = ("android/build.gradle.kts", "android/app/build.gradle.kts")
WRAPPER_PROPERTIES = "android/gradle/wrapper/gradle-wrapper.properties"
WRAPPER_FILES = ("android/gradlew", "android/gradlew.bat", "android/gradle/wrapper/gradle-wrapper.jar",
                 WRAPPER_PROPERTIES)
# Ohne beide Zeilen wird nicht automatisch veröffentlicht, denn der Release-Lauf signiert mit dem echten Schlüssel
WRAPPER_REQUIRED = (
    r"^distributionUrl=https\\://services\.gradle\.org/distributions/gradle-[\d.]+-bin\.zip$",
    r"^distributionSha256Sum=[0-9a-f]{64}$",
)
# id("plugin") version "1.2.3" und "gruppe:bibliothek:1.2.3"
PLUGIN = re.compile(r'(id\("([\w.-]+)"\) version ")([\w.+-]+)(")')
LIBRARY = re.compile(r'("[\w.-]+:([\w.-]+):)([\w.+-]+)(")')


def latest_version():
    versions = [m.group(1) for tag in git("tag", "--list", f"{TAG_PREFIX}*").split()
                if (m := re.fullmatch(rf"{TAG_PREFIX}(\d+\.\d+\.\d+)", tag))]
    if not versions:
        raise Skip(f"es gibt noch keinen Tag {TAG_PREFIX}X.Y.Z")
    return max(versions, key=lambda v: tuple(map(int, v.split("."))))


def split_versions(text):
    """Datei ohne Versionsnummern und die Liste (Name, Version) in der Reihenfolge ihres Auftretens."""
    found = []

    def strip(m):
        found.append((m.group(2), m.group(3)))
        return m.group(1) + m.group(4)

    return LIBRARY.sub(strip, PLUGIN.sub(strip, text)), found


def gradle_changes(path, old, new):
    (old_text, old_versions), (new_text, new_versions) = split_versions(old), split_versions(new)
    if old_text != new_text:
        raise Skip(f"in {path} wurde mehr als Versionsnummern geändert")
    return [f"{name} {a} → {b}" for (name, a), (_, b) in zip(old_versions, new_versions) if a != b]


def dependency_changes(tag):
    changed = set(git("diff", "--name-only", tag, "HEAD", "--", "android").splitlines()) - {CHANGELOG}
    if WRAPPER_PROPERTIES in changed:
        properties = read(WRAPPER_PROPERTIES)
        if not all(re.search(line, properties, re.M) for line in WRAPPER_REQUIRED):
            raise Skip(f"in {WRAPPER_PROPERTIES} fehlt die offizielle Adresse oder die Prüfsumme")
    other = changed - set(GRADLE_FILES) - set(WRAPPER_FILES)
    if other:
        raise Skip(f"seit {tag} wurde auch geändert: {', '.join(sorted(other))}")
    changes = []
    for path in GRADLE_FILES:
        if path in changed:
            changes += gradle_changes(path, git("show", f"{tag}:{path}"), read(path))
    return list(dict.fromkeys(changes))


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--dry-run", action="store_true", help="nur anzeigen, nichts schreiben")
    args = ap.parse_args()

    try:
        current = latest_version()
        changes = dependency_changes(f"{TAG_PREFIX}{current}")
        if not changes:
            print(f"Keine neuen Abhängigkeiten seit {TAG_PREFIX}{current}")
            return
        major, minor, patch = current.split(".")
        version = f"{major}.{minor}.{int(patch) + 1}"
        # Am Anfang des Satzes erkennt die App reine Technik-Updates (domain/Changelog.kt), beides zusammen ändern
        text = f"Technische Komponenten im Hintergrund wurden aktualisiert ({', '.join(changes)})."
        changelog = add_entry(read(CHANGELOG), version, date.today().isoformat(), text)
    except Skip as e:
        print(f"::warning::Kein App-Release: {e}")
        return

    print(f"{TAG_PREFIX}{version}: {text}")
    if args.dry_run:
        return

    (ROOT / CHANGELOG).write_text(changelog, encoding="utf-8")
    output = os.environ.get("GITHUB_OUTPUT")
    if output:
        with open(output, "a", encoding="utf-8") as f:
            f.write(f"version={version}\n")


if __name__ == "__main__":
    main()
