"""HTTP-Schnittstelle: Routen, Fehlerformat und Ereignisstrom. Beschrieben in docs/api.md."""

from __future__ import annotations

import asyncio
import json
import logging
import sqlite3
from contextlib import asynccontextmanager
from pathlib import Path
from typing import Annotated, Any

from fastapi import APIRouter, Depends, FastAPI, Query, Request, Response
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse, StreamingResponse
from fastapi.staticfiles import StaticFiles
from starlette.concurrency import run_in_threadpool
from starlette.exceptions import HTTPException

from . import __version__, auth, config, logos, service
from .db import Database
from .errors import ApiError
from .middleware import BodyLimit, SecurityHeaders
from .schemas import CategoryIn, CategoryPatch, DoneIn, ItemIn, ItemPatch, LogoIn, PairIn, ProductPatch, StoreIn, StorePatch

log = logging.getLogger("einkaufsliste")
api = APIRouter(prefix="/api/v1")


def get_db(request: Request) -> Database:
    return request.app.state.db


Db = Annotated[Database, Depends(get_db)]


def same_origin(request: Request) -> None:
    if not auth.is_same_origin(request.headers):
        raise ApiError(403, "forbidden", "Diese Anfrage kommt nicht von der Einkaufsliste.")


def set_session_cookie(response: Response, token: str) -> None:
    response.set_cookie(config.SESSION_COOKIE, token, max_age=config.SESSION_COOKIE_SECONDS, path="/",
                        secure=True, httponly=True, samesite="strict")


def any_device(request: Request, db: Db) -> dict:
    """Handy, Weboberfläche oder Dienst (Frostock)."""
    token = auth.bearer_token(request.headers.get("authorization"))
    if token is None and (token := request.cookies.get(config.SESSION_COOKIE)) and request.method != "GET":
        same_origin(request)
    try:
        device = auth.authenticate(db, token)
    except ApiError:
        request.app.state.failed_logins.hit()
        raise
    auth.touch_device(db, device)
    return device


def app_device(device: Annotated[dict, Depends(any_device)]) -> dict:
    """Nur Handys. Dienste dürfen ausschließlich Listen lesen und Artikel anlegen."""
    if device["role"] != "app":
        raise ApiError(403, "forbidden", "Dieser Zugang darf das nicht.")
    return device


AppDevice = Annotated[dict, Depends(app_device)]
AnyDevice = Annotated[dict, Depends(any_device)]
VersionQuery = Annotated[int, Query(ge=1, le=2**31 - 1)]


def _changes(body: Any, nullable: frozenset[str] = frozenset()) -> dict:
    """Nur die Felder, die der Client wirklich gesendet hat. null ist nur bei erlaubten Feldern gültig."""
    data = body.model_dump(exclude_unset=True, exclude={"version"})
    empty = [k for k, v in data.items() if v is None and k not in nullable]
    if empty:
        raise ApiError(422, "validation_error", "Dieses Feld darf nicht leer sein.", fields=empty)
    return data


# ---------- Gesundheit und Geräte ----------

@api.get("/health")
def health() -> dict:
    return {"status": "ok", "version": __version__}


@api.post("/devices/codes")
def new_code(db: Db, _: AppDevice) -> dict:
    return auth.create_pairing_code(db)


@api.post("/devices/pair", status_code=201)
def pair(body: PairIn, request: Request, db: Db) -> dict:
    request.app.state.pair_attempts.hit()
    return auth.pair_device(db, body.code, body.name)


@api.get("/devices")
def devices(db: Db, device: AppDevice) -> list[dict]:
    return auth.list_devices(db, device["id"])


@api.delete("/devices/{device_id}", status_code=204)
def revoke(device_id: str, response: Response, db: Db, device: AppDevice) -> None:
    """Gerät sperren. „me“ steht für das anfragende Gerät."""
    own = device_id in ("me", device["id"])
    auth.revoke_device(db, device["id"] if own else device_id)
    if own:
        response.delete_cookie(config.SESSION_COOKIE, path="/", secure=True, httponly=True, samesite="strict")


# ---------- Weboberfläche ----------

@api.post("/session", status_code=201, dependencies=[Depends(same_origin)])
def open_session(body: PairIn, request: Request, response: Response, db: Db) -> dict:
    """Koppeln wie /devices/pair, der Token steht aber nur im Cookie und nicht in der Antwort."""
    request.app.state.pair_attempts.hit()
    device = auth.pair_device(db, body.code, body.name)
    set_session_cookie(response, device["token"])
    return {"deviceId": device["deviceId"]}


@api.get("/session")
def renew_session(request: Request, response: Response, device: AppDevice) -> dict:
    """Beim Öffnen der Seite: Ist dieser Browser gekoppelt? Verlängert dabei das Cookie."""
    if token := request.cookies.get(config.SESSION_COOKIE):
        set_session_cookie(response, token)
    return {"deviceId": device["id"]}


# ---------- Läden ----------

@api.get("/stores")
def list_stores(db: Db, _: AnyDevice) -> list[dict]:
    return service.list_store_names(db)


@api.post("/stores", status_code=201)
def create_store(body: StoreIn, db: Db, _: AppDevice) -> dict:
    return service.create_store(db, body.model_dump())


@api.patch("/stores/{store_id}")
def patch_store(store_id: str, body: StorePatch, db: Db, _: AppDevice) -> dict:
    return service.update_store(db, store_id, body.version, _changes(body))


@api.delete("/stores/{store_id}", status_code=204)
def remove_store(store_id: str, version: VersionQuery, db: Db, _: AppDevice) -> None:
    service.delete_store(db, store_id, version)


@api.post("/stores/{store_id}/clear-done", status_code=204)
def clear_done(store_id: str, db: Db, _: AppDevice) -> None:
    service.clear_done(db, store_id)


@api.get("/stores/{store_id}/logo")
def get_logo(store_id: str, db: Db, _: AppDevice) -> Response:
    """Die Geräte hängen die Prüfsumme als ?v=… an, ein neues Bild hat damit eine neue Adresse."""
    data, kind = service.get_logo(db, store_id)
    return Response(data, media_type=kind, headers={"Cache-Control": "private, max-age=31536000, immutable"})


@api.post("/stores/{store_id}/logo")
def fetch_logo(store_id: str, body: LogoIn, request: Request, db: Db, _: AppDevice) -> dict:
    host = logos.host_of(body.website)
    service.check_store(db, store_id)
    request.app.state.logo_fetches.hit()
    data, kind = logos.find_logo(host)  # dauert einige Sekunden, die Datenbank bleibt dabei frei
    return service.set_logo(db, store_id, data, kind, website=host)


async def raw_body(request: Request) -> bytes:
    return await request.body()  # BodyLimit hat die Größe schon begrenzt


@api.put("/stores/{store_id}/logo")
def upload_logo(store_id: str, db: Db, _: AppDevice, data: Annotated[bytes, Depends(raw_body)]) -> dict:
    kind = logos.image_type(data)
    if kind is None:
        raise ApiError(422, "validation_error", "Das ist kein passendes Bild (PNG, JPEG oder WebP).", fields=["logo"])
    return service.set_logo(db, store_id, data, kind)


@api.delete("/stores/{store_id}/logo")
def remove_logo(store_id: str, db: Db, _: AppDevice) -> dict:
    return service.delete_logo(db, store_id)


# ---------- Kategorien und Artikel ----------

@api.post("/categories", status_code=201)
def create_category(body: CategoryIn, db: Db, _: AppDevice) -> dict:
    return service.create_category(db, body.model_dump())


@api.patch("/categories/{cat_id}")
def patch_category(cat_id: str, body: CategoryPatch, db: Db, _: AppDevice) -> dict:
    return service.update_category(db, cat_id, body.version, _changes(body))


@api.delete("/categories/{cat_id}", status_code=204)
def remove_category(cat_id: str, version: VersionQuery, db: Db, _: AppDevice) -> None:
    service.delete_category(db, cat_id, version)


@api.patch("/products/{product_id}")
def patch_product(product_id: str, body: ProductPatch, db: Db, _: AppDevice) -> dict:
    return service.update_product(db, product_id, body.version, body.category_id)


@api.delete("/products/{product_id}", status_code=204)
def remove_product(product_id: str, version: VersionQuery, db: Db, _: AppDevice) -> None:
    service.delete_product(db, product_id, version)


# ---------- Einträge ----------

@api.post("/items")
def create_item(body: ItemIn, response: Response, db: Db, _: AnyDevice) -> dict:
    item, created = service.create_item(db, body.model_dump())
    response.status_code = 201 if created else 200
    return item


@api.patch("/items/{item_id}")
def patch_item(item_id: str, body: ItemPatch, db: Db, _: AppDevice) -> dict:
    return service.update_item(db, item_id, body.version, _changes(body, nullable=frozenset({"quantity", "note", "offer", "price", "missed"})))


@api.post("/items/{item_id}/done")
def set_done(item_id: str, body: DoneIn, db: Db, _: AppDevice) -> dict:
    return service.set_done(db, item_id, body.version, body.done)


@api.delete("/items/{item_id}", status_code=204)
def remove_item(item_id: str, version: VersionQuery, db: Db, _: AppDevice) -> None:
    service.delete_item(db, item_id, version)


# ---------- Abgleich, Ereignisse, Export ----------

@api.get("/sync")
def sync(db: Db, _: AppDevice, since: Annotated[int, Query(ge=0, le=2**63 - 1)] = 0) -> dict:
    return service.sync_since(db, since)


@api.get("/events")
async def events(request: Request, db: Db, device: AppDevice) -> StreamingResponse:
    async def stream():
        last = None
        ticks = 0
        while not await request.is_disconnected():
            # Ein inzwischen gesperrtes Gerät bekommt keine weiteren Ereignisse
            if not await run_in_threadpool(auth.is_active, db, device["id"]):
                return
            seq = await run_in_threadpool(db.current_seq)
            if seq != last:
                last = seq
                yield f"event: changed\ndata: {json.dumps({'cursor': seq})}\n\n"
            ticks += 1
            if ticks % 25 == 0:
                yield ": ping\n\n"
            await asyncio.sleep(1)

    return StreamingResponse(stream(), media_type="text/event-stream",
                             headers={"Cache-Control": "no-cache", "X-Accel-Buffering": "no"})


@api.get("/export")
def export(db: Db, _: AppDevice) -> dict:
    return service.export_all(db)


# ---------- Anwendung ----------

def create_app(data_dir: Path | None = None) -> FastAPI:
    db = Database((data_dir or config.DATA_DIR) / "einkaufsliste.db")

    @asynccontextmanager
    async def lifespan(app: FastAPI):
        if not auth.has_app_device(db):
            code = auth.create_pairing_code(db)
            log.warning("Kein Gerät gekoppelt. Kopplungscode: %s (gültig bis %s)", code["code"], code["expiresAt"])
        yield

    app = FastAPI(title="Einkaufsliste", version=__version__, lifespan=lifespan,
                  docs_url=None, redoc_url=None, openapi_url=None)
    app.state.db = db
    app.state.pair_attempts = auth.RateLimit(config.PAIR_ATTEMPTS_PER_MINUTE)
    app.state.logo_fetches = auth.RateLimit(config.LOGO_FETCHES_PER_MINUTE)
    app.state.failed_logins = auth.RateLimit(config.FAILED_LOGINS_PER_MINUTE)

    def error(status: int, code: str, message: str, **extra) -> JSONResponse:
        return JSONResponse({"error": code, "message": message, **extra}, status_code=status)

    @app.exception_handler(ApiError)
    async def api_error(_: Request, exc: ApiError) -> JSONResponse:
        return error(exc.status, exc.code, exc.message, **exc.extra)

    @app.exception_handler(HTTPException)
    async def http_error(_: Request, exc: HTTPException) -> JSONResponse:
        return error(exc.status_code, "not_found" if exc.status_code == 404 else "http_error", "Diese Adresse gibt es nicht.")

    @app.exception_handler(RequestValidationError)
    async def validation_error(_: Request, exc: RequestValidationError) -> JSONResponse:
        fields = sorted({".".join(str(p) for p in err["loc"][1:]) for err in exc.errors() if len(err["loc"]) > 1})
        return error(422, "validation_error", "Eingabe ungültig.", fields=fields)

    @app.exception_handler(sqlite3.IntegrityError)
    async def integrity_error(_: Request, exc: sqlite3.IntegrityError) -> JSONResponse:
        log.warning("Eingabe passt nicht zur Datenbank: %s", exc)
        return error(422, "validation_error", "Eingabe passt nicht zur Datenbank.")

    @app.exception_handler(Exception)
    async def unexpected(_: Request, exc: Exception) -> JSONResponse:
        # Der Stacktrace steht im Log, die Antwort verrät keine Details.
        return error(500, "internal", "Unerwarteter Fehler auf dem Server.")

    app.include_router(api)
    app.mount("/", StaticFiles(directory=config.WEB_DIR, html=True))
    app.add_middleware(BodyLimit)
    app.add_middleware(SecurityHeaders)
    return app


app = create_app()
