"""Logos der Läden: Bilder prüfen und von der Webseite eines Ladens holen.

Zuerst fragt der Server die Webseite selbst nach ihrem Symbol, danach den Favicon-Dienst von Google. Es sind die
einzigen Abrufe ins Internet. Weil die Adresse eine Eingabe ist, gilt für jeden davon, auch nach einer Weiterleitung:
nur HTTPS auf Port 443, nur öffentliche IPv4-Adressen (nichts aus dem Heimnetz) und verbunden wird mit genau der
geprüften Adresse. Größe, Zeit und Zahl der Weiterleitungen sind begrenzt.
"""

from __future__ import annotations

import http.client
import ipaddress
import re
import socket
import ssl
import struct
import time
from html.parser import HTMLParser
from urllib.parse import quote, urljoin, urlsplit

from . import config
from .errors import ApiError

ICON_DIR_ENTRY = struct.Struct("<BBBBHHII")
PNG_MAGIC = b"\x89PNG\r\n\x1a\n"
HOST = re.compile(r"(?=.{4,100}$)(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+(?:[a-z]{2,63}|xn--[a-z0-9-]{2,59})")


class FetchError(Exception):
    """Diese Adresse liefert nichts Brauchbares."""


# ---------- Bilder ----------

def _size(data: bytes) -> tuple[str, int, int] | None:
    """Typ, Breite und Höhe laut Dateikopf."""
    if data[:8] == PNG_MAGIC and data[12:16] == b"IHDR":
        return "image/png", *struct.unpack(">II", data[16:24])
    if data[:4] == b"RIFF" and data[8:12] == b"WEBP":
        if data[12:16] == b"VP8X":
            return "image/webp", int.from_bytes(data[24:27], "little") + 1, int.from_bytes(data[27:30], "little") + 1
        if data[12:16] == b"VP8L" and data[20] == 0x2F:
            bits = int.from_bytes(data[21:25], "little")
            return "image/webp", (bits & 0x3FFF) + 1, (bits >> 14 & 0x3FFF) + 1
        if data[12:16] == b"VP8 " and data[23:26] == b"\x9d\x01\x2a":
            width, height = struct.unpack("<HH", data[26:30])
            return "image/webp", width & 0x3FFF, height & 0x3FFF
    if data[:3] == b"\xff\xd8\xff":
        pos = 2
        while pos + 9 <= len(data) and data[pos] == 0xFF:
            marker = data[pos + 1]
            if 0xC0 <= marker <= 0xCF and marker not in (0xC4, 0xC8, 0xCC):
                height, width = struct.unpack(">HH", data[pos + 5:pos + 9])
                return "image/jpeg", width, height
            pos += 1 if marker == 0xFF else 2 + int.from_bytes(data[pos + 2:pos + 4], "big")
    return None


def image_type(data: bytes) -> str | None:
    """Typ eines erlaubten Bildes (PNG, JPEG, WebP), sonst None. SVG kann Skripte enthalten und ist nicht dabei."""
    try:
        found = _size(data)
    except (struct.error, IndexError):
        return None
    if found is None:
        return None
    kind, width, height = found
    small, large = config.LOGO_MIN_PIXELS, config.LOGO_MAX_PIXELS
    return kind if small <= width <= large and small <= height <= large else None


def _png_from_ico(data: bytes) -> bytes:
    """Das größte PNG aus einer ICO-Datei. Andere Dateien bleiben, wie sie sind."""
    if data[:4] != b"\x00\x00\x01\x00":
        return data
    count = min(int.from_bytes(data[4:6], "little"), 20)
    images = []
    for i in range(count):
        entry = data[6 + 16 * i:22 + 16 * i]
        if len(entry) == 16:
            *_, length, offset = ICON_DIR_ENTRY.unpack(entry)
            image = data[offset:offset + length]
            if image_type(image) == "image/png":
                images.append(image)
    return max(images, key=lambda image: _size(image)[1], default=data)


# ---------- Abruf ----------

def host_of(text: str) -> str:
    """Nur der Name der Webseite: „https://www.lidl.de/angebote“ wird zu „www.lidl.de“."""
    text = text.strip()
    try:
        host = urlsplit(text if "://" in text else f"https://{text}").hostname or ""
        host = host.encode("idna").decode("ascii").lower()
    except ValueError:  # auch UnicodeError
        host = ""
    if not HOST.fullmatch(host):
        raise ApiError(422, "validation_error", "Bitte eine Webseite wie „lidl.de“ eingeben.", fields=["website"])
    return host


def _public_address(host: str) -> str:
    """Löst den Namen auf. Bewusst nur IPv4: Geräte im Heimnetz haben oft öffentliche IPv6-Adressen."""
    addresses = {info[4][0] for info in socket.getaddrinfo(host, 443, socket.AF_INET, socket.SOCK_STREAM)}
    for address in addresses:
        ip = ipaddress.ip_address(address)
        if not ip.is_global or ip.is_multicast:
            raise FetchError("keine öffentliche Adresse")
    if not addresses:
        raise FetchError("keine Adresse")
    return sorted(addresses)[0]


class _Connection(http.client.HTTPSConnection):
    """Verbindet mit der geprüften Adresse, sonst könnte der Name beim zweiten Auflösen woandershin zeigen."""

    def __init__(self, host: str, address: str, timeout: float):
        super().__init__(host, 443, timeout=timeout, context=ssl.create_default_context())
        self.address = address

    def connect(self) -> None:
        raw = socket.create_connection((self.address, 443), self.timeout)
        try:
            self.sock = self._context.wrap_socket(raw, server_hostname=self.host)
        except BaseException:
            raw.close()
            raise


def _request(url: str, limit: int, deadline: float) -> tuple[int, str | None, bytes]:
    """Eine Anfrage ohne Weiterleitung: Status, Ziel der Weiterleitung und höchstens limit Bytes."""
    try:
        parts = urlsplit(url)
        port = parts.port
    except ValueError as e:
        raise FetchError("ungültige Adresse") from e
    host = (parts.hostname or "").lower()
    if parts.scheme != "https" or port not in (None, 443) or not HOST.fullmatch(host):
        raise FetchError("nur HTTPS mit einem Namen")
    left = deadline - time.monotonic()
    if left <= 0:
        raise FetchError("zu langsam")
    path = quote(parts.path or "/", safe="/%:@!$&'()*+,;=~-._") + (
        "?" + quote(parts.query, safe="/%:@!$&'()*+,;=~-._?") if parts.query else "")
    connection = _Connection(host, _public_address(host), min(left, config.LOGO_STEP_SECONDS))
    try:
        connection.request("GET", path, headers={
            "User-Agent": "Mozilla/5.0 (compatible; Einkaufsliste)", "Accept": "text/html,image/png,image/*;q=0.8",
            "Accept-Encoding": "identity", "Accept-Language": "de"})
        response = connection.getresponse()
        if response.status in (301, 302, 303, 307, 308):
            return response.status, response.getheader("Location"), b""
        body = bytearray()
        while len(body) <= limit and (chunk := response.read1(16384)):
            body += chunk
            if time.monotonic() > deadline:
                raise FetchError("zu langsam")
        return response.status, None, bytes(body)
    finally:
        connection.close()


def fetch(url: str, limit: int, deadline: float, cut: bool = False) -> tuple[str, bytes]:
    """Holt eine Adresse und folgt Weiterleitungen. cut: Zu große Antworten abschneiden statt ablehnen."""
    try:
        for _ in range(config.LOGO_MAX_REDIRECTS + 1):
            status, location, body = _request(url, limit, deadline)
            if location:
                url = urljoin(url, location)
                continue
            if status != 200 or not body or (len(body) > limit and not cut):
                raise FetchError(f"Status {status}, {len(body)} Bytes")
            return url, body[:limit]
    except (OSError, http.client.HTTPException, ValueError) as e:
        raise FetchError(type(e).__name__) from e
    raise FetchError("zu viele Weiterleitungen")


class _Icons(HTMLParser):
    """Sammelt die Symbole aus dem Kopf einer Seite."""

    def __init__(self):
        super().__init__()
        self.base = ""
        self.found: list[tuple[bool, int, str]] = []  # Apple-Symbol, Größe, Adresse

    def handle_starttag(self, tag: str, attrs: list[tuple[str, str | None]]) -> None:
        values = {k: v or "" for k, v in attrs}
        href = values.get("href", "").strip()
        if tag == "base" and not self.base:
            self.base = href
        if tag != "link" or not href or ".svg" in href.lower() or "svg" in values.get("type", "").lower():
            return
        rel = values.get("rel", "").lower().split()
        size = max((int(n) for n in re.findall(r"(\d{1,4})x\d", values.get("sizes", "").lower())), default=0)
        if "apple-touch-icon" in rel or "apple-touch-icon-precomposed" in rel:
            self.found.append((True, size or 180, href))
        elif "icon" in rel and size >= 64:
            self.found.append((False, size, href))


def icon_urls(page_url: str, html: str) -> list[str]:
    """Adressen der Symbole, die besten zuerst: Apple-Symbole sind scharf und füllen die Kachel."""
    parser = _Icons()
    parser.feed(html)
    base = urljoin(page_url, parser.base)
    found = [(apple, size, urljoin(base, href)) for apple, size, href in parser.found if size <= config.LOGO_MAX_PIXELS]
    apple = [u for is_apple, _, u in sorted(found, key=lambda f: -f[1]) if is_apple]
    other = [u for is_apple, _, u in sorted(found, key=lambda f: -f[1]) if not is_apple]
    return list(dict.fromkeys([*apple[:2], urljoin(page_url, "/apple-touch-icon.png"), *other[:2]]))


def _image(url: str, deadline: float) -> tuple[bytes, str] | None:
    try:
        data = _png_from_ico(fetch(url, config.LOGO_MAX_BYTES, deadline)[1])
    except FetchError:
        return None
    kind = image_type(data)
    return (data, kind) if kind else None


def find_logo(host: str) -> tuple[bytes, str]:
    """Bild und Typ zur Webseite eines Ladens."""
    deadline = time.monotonic() + config.LOGO_SITE_SECONDS
    try:
        page_url, page = fetch(f"https://{host}/", config.LOGO_PAGE_BYTES, deadline, cut=True)
        urls = icon_urls(page_url, page.decode("utf-8", "replace"))
    except (FetchError, ValueError):  # ValueError: unsinnige Adressen in der Seite
        urls = []
    for url in urls:
        if image := _image(url, deadline):
            return image
    google = f"https://www.google.com/s2/favicons?domain={host}&sz=128"
    if image := _image(google, time.monotonic() + config.LOGO_GOOGLE_SECONDS):
        return image
    raise ApiError(422, "logo_not_found", f"Zu {host} wurde kein Logo gefunden. Du kannst ein eigenes Bild wählen.")
