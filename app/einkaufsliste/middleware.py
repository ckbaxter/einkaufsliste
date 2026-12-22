"""Schutz vor den Routen: Größenlimit für Anfragen und Sicherheits-Header für alle Antworten."""

from __future__ import annotations

from starlette.datastructures import Headers, MutableHeaders
from starlette.responses import JSONResponse
from starlette.types import ASGIApp, Message, Receive, Scope, Send

from . import config


class BodyLimit:
    """Liest den Body höchstens bis zum Limit, bevor FastAPI ihn auswertet.

    FastAPI wertet JSON vor der Anmeldung aus. Ohne Limit könnte daher auch ein unbekanntes Gerät den Speicher füllen.
    """

    def __init__(self, app: ASGIApp):
        self.app = app

    async def __call__(self, scope: Scope, receive: Receive, send: Send) -> None:
        if scope["type"] != "http":
            return await self.app(scope, receive, send)
        headers = Headers(scope=scope)
        length = headers.get("content-length")
        if length is None and "transfer-encoding" not in headers:
            return await self.app(scope, receive, send)

        too_large = JSONResponse({"error": "too_large", "message": "Die Anfrage ist zu groß."}, status_code=413)
        if length is not None and (not length.isdigit() or int(length) > config.MAX_BODY_BYTES):
            return await too_large(scope, receive, send)

        body = bytearray()
        more = True
        while more:
            message = await receive()
            if message["type"] != "http.request":
                return  # Verbindung vor dem Ende der Anfrage abgebrochen
            body += message.get("body", b"")
            more = message.get("more_body", False)
            if len(body) > config.MAX_BODY_BYTES:
                return await too_large(scope, receive, send)

        sent = False

        async def replay() -> Message:
            nonlocal sent
            if sent:
                return await receive()
            sent = True
            return {"type": "http.request", "body": bytes(body), "more_body": False}

        await self.app(scope, replay, send)


API_CSP = "default-src 'none'; frame-ancestors 'none'"
# Weboberfläche: nur eigene Dateien, nichts Eingebettetes. Farben der Kategorien setzt das Skript über das CSSOM.
WEB_CSP = ("default-src 'none'; script-src 'self'; style-src 'self'; img-src 'self'; connect-src 'self'; "
           "manifest-src 'self'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'")


class SecurityHeaders:
    def __init__(self, app: ASGIApp):
        self.app = app

    async def __call__(self, scope: Scope, receive: Receive, send: Send) -> None:
        if scope["type"] != "http":
            return await self.app(scope, receive, send)
        is_api = scope["path"].startswith("/api/")

        async def send_with_headers(message: Message) -> None:
            if message["type"] == "http.response.start":
                headers = MutableHeaders(scope=message)
                headers["Content-Security-Policy"] = API_CSP if is_api else WEB_CSP
                headers["X-Content-Type-Options"] = "nosniff"
                headers["X-Frame-Options"] = "DENY"
                headers["Referrer-Policy"] = "no-referrer"
                # Die Seite fragt bei jedem Öffnen nach, ob es eine neue Fassung gibt. Daten bleiben nie im Browser liegen.
                headers.setdefault("Cache-Control", "no-store" if is_api else "no-cache")
            await send(message)

        await self.app(scope, receive, send_with_headers)
