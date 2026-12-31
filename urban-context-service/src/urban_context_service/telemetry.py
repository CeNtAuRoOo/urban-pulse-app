"""Instrumentos de proceso compartidos por la API y el programador. Sin destinos remotos."""

import logging
import os
import re
import secrets
from contextlib import contextmanager
from time import perf_counter

from prometheus_client import Counter, Histogram

from .errors import Failure

log = logging.getLogger(__name__)
operation_time = Histogram(
    "urbanpulse_operation_seconds",
    "Tiempo de una fase interna, incluidas sus esperas",
    ["operation", "outcome"],
    buckets=(0.001, 0.002, 0.005, 0.01, 0.02, 0.05, 0.1, 0.25, 0.5, 1, 3, 10, 30),
)
attempts = Counter(
    "urbanpulse_download_attempts", "Intentos HTTP de descarga externa", ["provider", "outcome"]
)


@contextmanager
def recording():
    """Aislar únicamente la escritura en el registro local. Nunca envolver trabajo de negocio."""
    try:
        yield
    except Exception as exc:  # noqa: BLE001 - preservar el resultado y la excepción originales
        log.warning(
            "Muestra no registrada",
            extra={"event": "METRICS_UNAVAILABLE", "exceptionType": type(exc).__name__},
        )


def prepare_downloads(provider: str):
    """Desde el arranque se puede medir el incremento del primer intento de cada clase."""
    with recording():
        for outcome in ("success", "failure", "transient", "rate_limit", "network"):
            attempts.labels(provider, outcome)


def scrape_token() -> str:
    value = os.getenv("URBANPULSE_METRICS_TOKEN", "")
    return value if re.fullmatch("[a-f0-9]{64}", value) else ""


def authorized(headers: list[str]) -> bool:
    token = scrape_token()
    return (
        bool(token)
        and len(headers) == 1
        and secrets.compare_digest(headers[0].encode(), ("Scrape " + token).encode())
    )


@contextmanager
def measure(operation: str):
    """Medir la decisión o la consulta completa sin interceptar sus excepciones."""
    start = perf_counter()
    outcome = "failure"
    try:
        yield
        outcome = "success"
    except Failure as exc:
        if exc.status in (401, 403):
            outcome = "denied"
        else:
            outcome = "rejected" if exc.status < 500 else "unavailable"
        raise
    finally:
        elapsed = perf_counter() - start
        with recording():
            operation_time.labels(operation, outcome).observe(elapsed)
        log.debug(
            "Fase interna",
            extra={
                "event": "OPERATION",
                "operation": operation,
                "durationMs": elapsed * 1000,
                "outcome": outcome,
            },
        )
