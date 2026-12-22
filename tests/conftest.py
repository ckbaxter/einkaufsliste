"""Gemeinsame Testhilfen: jeder Test bekommt eine frische Datenbank in einem temporären Ordner."""

import os
import tempfile

import pytest

# Der Modulimport legt die Standard-App an. Der Datenordner zeigt deshalb auf einen Wegwerf-Ordner.
os.environ.setdefault("EINKAUFSLISTE_DATA_DIR", tempfile.mkdtemp(prefix="einkaufsliste-test-"))

from fastapi.testclient import TestClient  # noqa: E402

from einkaufsliste import auth  # noqa: E402
from einkaufsliste.main import create_app  # noqa: E402


class Api:
    """Kurzschreibweise für Anfragen eines gekoppelten Geräts: Pfad ohne /api/v1, Antwort mit erwartetem Status."""

    def __init__(self, client, token):
        self.client = client
        self.token = token

    def raw(self, method, path, **kwargs):
        headers = {"Authorization": f"Bearer {self.token}", **kwargs.pop("headers", {})}
        return self.client.request(method, f"/api/v1{path}", headers=headers, **kwargs)

    def __call__(self, method, path, body=None, status=None):
        r = self.raw(method, path, **({"json": body} if body is not None else {}))
        assert r.status_code == status if status else r.is_success, f"{method} {path}: {r.status_code} {r.text}"
        return r.json() if r.content else None

    def sync(self, since=0):
        return self("GET", f"/sync?since={since}")

    def store(self, name="Rewe"):
        return self("POST", "/stores", {"name": name, "color": "#C62828"}, 201)

    def add(self, store, name, **more):
        return self("POST", "/items", {"storeId": store["id"], "name": name, **more})

    def done(self, item, done=True, version=None):
        return self("POST", f"/items/{item['id']}/done", {"version": version or item["version"], "done": done})

    def category(self, name):
        return next(c for c in self.sync()["categories"] if c["name"] == name and not c["deletedAt"])

    def product(self, name):
        return next(p for p in self.sync()["products"] if p["name"] == name and not p["deletedAt"])


@pytest.fixture()
def client(tmp_path):
    with TestClient(create_app(data_dir=tmp_path)) as c:
        yield c


@pytest.fixture()
def db(client):
    return client.app.state.db


def pair(client, name="Test-Handy"):
    code = auth.create_pairing_code(client.app.state.db)["code"]
    r = client.post("/api/v1/devices/pair", json={"code": code, "name": name})
    assert r.status_code == 201
    return Api(client, r.json()["token"])


@pytest.fixture()
def api(client):
    return pair(client)


@pytest.fixture()
def service(client, db):
    return Api(client, auth.create_service_token(db, "Frostock")["token"])
