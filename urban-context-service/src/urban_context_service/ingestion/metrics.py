"""Métricas del programador. La lectura de PostgreSQL no depende del ritmo de scraping."""

import asyncio
import logging
import math
from contextlib import asynccontextmanager
from http.server import BaseHTTPRequestHandler, HTTPServer
from threading import Thread

from prometheus_client import CONTENT_TYPE_LATEST, Counter, Gauge, Histogram, generate_latest
from sqlalchemy import text
from sqlalchemy.ext.asyncio import AsyncEngine

from ..telemetry import authorized, recording, scrape_token

log = logging.getLogger(__name__)
runs = Histogram(
    "urbanpulse_ingestion_run_seconds",
    "Desde la concesión hasta terminar el intento de publicación",
    ["dataset", "outcome"],
    buckets=(0.005, 0.01, 0.05, 0.1, 0.5, 1, 5, 10, 30, 60, 120, 300),
)
processed = Counter("urbanpulse_ingestion_items", "Elementos comprobados con éxito", ["dataset"])
retired = Counter("urbanpulse_ingestion_retired", "Bajas confirmadas", ["dataset"])
latest = Gauge("urbanpulse_ingestion_last_result", "Estado del último turno", ["dataset", "result"])
started = Gauge(
    "urbanpulse_ingestion_started_timestamp_seconds", "Inicio del último turno", ["dataset"]
)
duration = Gauge(
    "urbanpulse_ingestion_last_duration_seconds",
    "Duración persistida del último turno",
    ["dataset"],
)
checked = Gauge("urbanpulse_ingestion_checked_timestamp_seconds", "Último éxito", ["dataset"])
published = Gauge(
    "urbanpulse_ingestion_published_timestamp_seconds", "Última versión nueva", ["dataset"]
)
size = Gauge("urbanpulse_ingestion_dataset_items", "Elementos en la versión publicada", ["dataset"])
results = ("ok", "failed", "interrupted", "running")


async def snapshot(db: AsyncEngine, selected: list[str]):
    if not selected:
        return
    values = {}
    try:
        # Una búsqueda en runs_latest por origen del manifiesto. Incluye los turnos de once.
        async with asyncio.timeout(4), db.connect() as conn:
            data = await conn.execute(
                text("""
                SELECT sources.id, r.result, r.started_at, r.finished_at, d.checked_at, d.published_at, d.item_count
                FROM unnest(CAST(:selected AS text[])) sources(id)
                LEFT JOIN urban_context.datasets d ON d.id=sources.id
                LEFT JOIN LATERAL (
                    SELECT result, started_at, finished_at FROM urban_context.ingestion_runs WHERE dataset_id=sources.id
                    ORDER BY id DESC LIMIT 1
                ) r ON true
            """),
                {"selected": selected},
            )
            values = {row.id: row for row in data}
    except Exception as exc:  # noqa: BLE001 - la observación no condiciona el siguiente turno
        log.warning(
            "Estado de ingesta desconocido",
            extra={"event": "METRICS_UNAVAILABLE", "exceptionType": type(exc).__name__},
        )
    with recording():
        for name in selected:
            row = values.get(name)
            for result in results:
                value = int(row.result == result) if row and row.result else math.nan
                latest.labels(name, result).set(value)
            started.labels(name).set(
                row.started_at.timestamp() if row and row.started_at else math.nan
            )
            duration.labels(name).set(
                (row.finished_at - row.started_at).total_seconds()
                if row and row.finished_at
                else math.nan
            )
            checked.labels(name).set(
                row.checked_at.timestamp() if row and row.checked_at else math.nan
            )
            published.labels(name).set(
                row.published_at.timestamp() if row and row.published_at else math.nan
            )
            size.labels(name).set(
                row.item_count if row and row.item_count is not None else math.nan
            )


class MetricsHandler(BaseHTTPRequestHandler):
    """Solo en la red privada del programador, sin URL ni direcciones en consola."""

    timeout = 3

    def log_message(self, format, *args):
        pass

    def do_GET(self):
        if self.path != "/metrics" or not authorized(self.headers.get_all("Authorization", [])):
            self.send_response(403)
            self.end_headers()
            return
        body = generate_latest()
        self.send_response(200)
        self.send_header("Content-Type", CONTENT_TYPE_LATEST)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)


class MetricsServer(HTTPServer):
    def handle_error(self, request, client_address):
        log.warning("Conexión de métricas interrumpida", extra={"event": "SCRAPE_ERROR"})


@asynccontextmanager
async def exporter(*, manual: bool, port: int = 9091):
    if manual or not scrape_token():
        yield None
        return
    try:
        server = MetricsServer(("0.0.0.0", port), MetricsHandler)
    except OSError as exc:
        log.error(
            "No se pudo iniciar el listener de métricas",
            extra={"event": "METRICS_UNAVAILABLE", "exceptionType": type(exc).__name__},
        )
        yield None
        return
    with server:
        thread = Thread(target=server.serve_forever, daemon=True)
        thread.start()
        try:
            yield server
        finally:
            await asyncio.to_thread(server.shutdown)
            thread.join()
