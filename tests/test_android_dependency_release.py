"""Skript scripts/android_dependency_release.py gegen ein erfundenes Git-Repo."""
import os
import shutil
import subprocess
import sys
from pathlib import Path

import pytest

SCRIPTS = Path(__file__).parent.parent / "scripts"
pytestmark = pytest.mark.skipif(shutil.which("git") is None, reason="git fehlt")

CHANGELOG = "# App\n\nNeues unter `## [Unreleased]`.\n\n## [Unreleased]\n\n## [1.4.10] - 2026-01-01\n\n- etwas\n"
PLUGINS = 'plugins {\n    id("com.android.application") version "9.5.3" apply false\n}\n'
APP = ('android {\n    compileSdk = 37\n    versionName = "1.0"\n}\ndependencies {\n'
       '    implementation(platform("androidx.compose:compose-bom:2026.12.00"))\n'
       '    implementation("androidx.compose.ui:ui")\n'
       '    implementation("com.squareup.okhttp3:okhttp:5.5.1")\n}\n')
WRAPPER = ("distributionSha256Sum=" + "a" * 64 + "\n"
           "distributionUrl=https\\://services.gradle.org/distributions/gradle-9.9.4-bin.zip\n")
PATHS = {"wrapper": "android/gradle/wrapper/gradle-wrapper.properties",
         "jar": "android/gradle/wrapper/gradle-wrapper.jar", "plugins": "android/build.gradle.kts", "app": "android/app/build.gradle.kts", "log": "android/CHANGELOG.md",
         "code": "android/app/src/main/Main.kt", "server": "app/requirements.txt"}


def git(repo, *args):
    subprocess.run(["git", "-c", "user.name=t", "-c", "user.email=t@t", "-c", "commit.gpgsign=false",
                    "-c", "tag.gpgsign=false", *args], cwd=repo, check=True, capture_output=True)


def commit(repo, **files):
    for key, text in files.items():
        path = repo / PATHS[key]
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text, encoding="utf-8")
    git(repo, "add", "-A")
    git(repo, "commit", "-m", "x")


@pytest.fixture
def repo(tmp_path):
    (tmp_path / "scripts").mkdir()
    for name in ("android_dependency_release.py", "dependency_release.py"):
        shutil.copy(SCRIPTS / name, tmp_path / "scripts" / name)
    (tmp_path / ".gitignore").write_text("__pycache__/\n", encoding="utf-8")
    git(tmp_path, "init", "-q")
    commit(tmp_path, plugins=PLUGINS, app=APP, log=CHANGELOG, code="x")
    for tag in ("android-v1.4.9", "android-v1.4.10", "v9.9.9"):  # 1.4.10 ist neuer als 1.4.9
        git(tmp_path, "tag", "-a", tag, "-m", "x")
    return tmp_path


def run(repo, *args):
    output = repo.parent / "github_output"
    output.write_text("", encoding="utf-8")
    r = subprocess.run([sys.executable, str(repo / "scripts" / "android_dependency_release.py"), *args],
                       capture_output=True, text=True, encoding="utf-8", timeout=60,
                       env={"PATH": os.environ["PATH"], "PYTHONIOENCODING": "utf-8", "GITHUB_OUTPUT": str(output)})
    assert r.returncode == 0, r.stderr
    return r.stdout, output.read_text(encoding="utf-8"), (repo / PATHS["log"]).read_text(encoding="utf-8")


def test_release_bei_neuen_versionen(repo):
    commit(repo, plugins=PLUGINS.replace("9.5.3", "9.6.0"), app=APP.replace("5.5.1", "5.6.0"))
    _, output, log = run(repo)
    assert output == "version=1.4.11\n"
    assert "## [Unreleased]\n\n## [1.4.11] - " in log
    assert "(com.android.application 9.5.3 → 9.6.0, okhttp 5.5.1 → 5.6.0)." in log


def test_dry_run_schreibt_nichts(repo):
    commit(repo, app=APP.replace("5.5.1", "5.6.0"))
    out, output, log = run(repo, "--dry-run")
    assert "android-v1.4.11:" in out
    assert (output, log) == ("", CHANGELOG)


def test_server_aenderungen_zaehlen_nicht(repo):
    commit(repo, server="fastapi==1.0\n")
    out, output, _ = run(repo)
    assert "Keine neuen Abhängigkeiten" in out and output == ""


def test_gradle_allein_loest_kein_release_aus(repo):
    commit(repo, wrapper=WRAPPER, jar="neu")
    out, output, _ = run(repo)
    assert "Keine neuen Abhängigkeiten" in out and output == ""


def test_gradle_haelt_kein_release_auf(repo):
    commit(repo, wrapper=WRAPPER, jar="neu", app=APP.replace("5.5.1", "5.6.0"))
    _, output, log = run(repo)
    assert output == "version=1.4.11\n"
    assert "(okhttp 5.5.1 → 5.6.0)." in log


@pytest.mark.parametrize("files, grund", [
    ({"wrapper": WRAPPER.replace("services.gradle.org", "example.org")}, "offizielle Adresse"),
    ({"wrapper": WRAPPER.split("\n", 1)[1]}, "Prüfsumme"),
    ({"app": APP.replace("5.5.1", "5.6.0").replace("compileSdk = 37", "compileSdk = 38")}, "mehr als Versionsnummern"),
    ({"app": APP.replace("5.5.1", "5.6.0"), "code": "y"}, "Main.kt"),
    ({"app": APP.replace("okhttp:5.5.1", "okhttp-neu:5.5.1")}, "mehr als Versionsnummern"),
    ({"app": APP.replace("5.5.1", "5.6.0"), "log": CHANGELOG.replace("ed]\n\n## [1", "ed]\n\n- Neu\n\n## [1")}, "schon Einträge"),
])
def test_uebersprungen(repo, files, grund):
    commit(repo, **files)
    out, output, _ = run(repo)
    assert "::warning::" in out and grund in out
    assert output == ""
