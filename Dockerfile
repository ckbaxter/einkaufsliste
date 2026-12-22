# Einkaufsliste-Server: API und Weboberfläche. Daten liegen im Volume /data.
FROM python:3.15-slim

ARG VERSION=dev
ENV PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1 \
    PYTHONPATH=/srv/app \
    EINKAUFSLISTE_DATA_DIR=/data \
    EINKAUFSLISTE_VERSION=${VERSION} \
    TZ=Europe/Berlin

WORKDIR /srv
COPY app/requirements.txt app/requirements.txt
RUN pip install --no-cache-dir -r app/requirements.txt

COPY app/ app/
COPY web/ web/
COPY VERSION VERSION

RUN useradd --system --uid 10001 --home-dir /nonexistent --shell /usr/sbin/nologin einkaufsliste \
 && mkdir -p /data \
 && chown einkaufsliste:einkaufsliste /data

USER einkaufsliste
VOLUME ["/data"]
EXPOSE 8080

HEALTHCHECK --interval=30s --timeout=5s --start-period=10s --retries=3 \
  CMD python -c "import urllib.request; urllib.request.urlopen('http://127.0.0.1:8080/api/v1/health', timeout=4)" || exit 1

# --timeout-graceful-shutdown: offene Ereignisströme sonst bis zum harten Abbruch durch Docker
CMD ["uvicorn", "einkaufsliste.main:app", "--app-dir", "/srv/app", "--host", "0.0.0.0", "--port", "8080", "--workers", "1", "--proxy-headers", "--timeout-graceful-shutdown", "5"]
