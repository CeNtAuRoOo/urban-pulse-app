"""Ejecución puntual o periódica, independiente de los workers HTTP."""

import argparse
import asyncio
import logging
import signal
import time

import httpx
from sqlalchemy import text
from sqlalchemy.exc import SQLAlchemyError
from sqlalchemy.ext.asyncio import AsyncEngine

from ..config import IngestSettings
from ..console import configure_logs
from ..external import SourceError
from ..telemetry import prepare_downloads, recording
from . import metrics
from .publish import claim, publish
from .sources import SOURCES, fetch

log = logging.getLogger("urban_context_service.ingestion")


async def execute(
    db: AsyncEngine,
    client: httpx.AsyncClient,
    settings: IngestSettings,
    dataset: str,
    *,
    manual: bool,
) -> bool:
    run = await claim(db, dataset, settings, manual=manual)
    if run is None:
        if manual:
            log.warning("Conjunto ocupado", extra={"event": "busy", "dataset": dataset})
        return not manual
    start = time.monotonic()
    fields = {"dataset": dataset, "runId": run}
    outcome = "failed"
    log.debug("Turno de ingesta obtenido", extra={**fields, "event": "INGEST_START"})
    try:
        if settings.fixtures:
            from .synthetic import sample

            batch = sample(dataset)
            kind = "asset"
        else:
            source = SOURCES[dataset]
            batch = await fetch(client, source)
            kind = source.kind
        async with db.begin() as conn:
            changed, retired = await publish(conn, run, dataset, kind, batch)
        outcome = "published" if changed else "unchanged"
    except (TimeoutError, SourceError, SQLAlchemyError) as exc:
        code = exc.code if isinstance(exc, SourceError) else type(exc).__name__
        async with db.begin() as conn:
            await conn.execute(
                text("""
                UPDATE urban_context.ingestion_runs SET result='failed',finished_at=clock_timestamp(),
                    error_code=:code WHERE id=:id AND result='running'
            """),
                {"id": run, "code": code},
            )
        log.error(
            "No se pudo completar la ingesta",
            extra={
                **fields,
                "event": "failed",
                "reason": code,
                "durationMs": (time.monotonic() - start) * 1000,
            },
        )
        return False
    finally:
        # Cuenta el turno concedido incluso si la base no permite cerrar su fila de ejecución.
        elapsed = time.monotonic() - start
        with recording():
            metrics.runs.labels(dataset, outcome).observe(elapsed)
    with recording():
        metrics.processed.labels(dataset).inc(len(batch.items))
        metrics.retired.labels(dataset).inc(retired)
    log.info(
        "Versión publicada" if changed else "Versión sin cambios",
        extra={
            **fields,
            "event": outcome,
            "count": len(batch.items),
            "retired": retired,
            "durationMs": elapsed * 1000,
        },
    )
    return True


async def main(manual: bool) -> int:
    configure_logs("context-ingest")
    settings = IngestSettings()
    logging.getLogger("urban_context_service").setLevel(settings.log_level)
    selected = [name.strip() for name in settings.sources.split(",") if name.strip()]
    allowed = {"demo"} if settings.fixtures else SOURCES.keys()
    if (
        not set(selected) <= allowed
        or len(set(selected)) != len(selected)
        or (manual and not selected)
    ):
        log.error("Selección de orígenes no válida", extra={"event": "invalid_sources"})
        return 2
    if not selected:
        log.info("Sin conjuntos seleccionados", extra={"event": "ingest_disabled"})
    if not settings.fixtures and selected:
        prepare_downloads("catalog")
    stop = asyncio.Event()
    loop = asyncio.get_running_loop()
    for sig in (signal.SIGTERM, signal.SIGINT):
        loop.add_signal_handler(sig, stop.set)
    db = settings.engine()
    try:
        async with (
            metrics.exporter(manual=manual) as server,
            httpx.AsyncClient(timeout=httpx.Timeout(15, connect=4), trust_env=False) as client,
        ):
            log.info(
                "Ingesta iniciada",
                extra={"event": "SERVICE_READY", "operation": "once" if manual else "schedule"},
            )
            while not stop.is_set():
                ok = True
                for dataset in selected:
                    if stop.is_set():
                        return 1
                    try:
                        if not await execute(db, client, settings, dataset, manual=manual):
                            ok = False
                    except SQLAlchemyError as exc:
                        log.error(
                            "Error de persistencia de ingesta",
                            extra={
                                "event": "ingest_db_failure",
                                "dataset": dataset,
                                "exceptionType": type(exc).__name__,
                            },
                        )
                        ok = False
                if manual:
                    return 0 if ok else 1
                if server:
                    await metrics.snapshot(db, selected)
                try:
                    await asyncio.wait_for(stop.wait(), min(30, settings.retry_seconds))
                except TimeoutError:
                    pass
        return 0
    finally:
        log.info("Cierre de la ingesta", extra={"event": "SERVICE_STOPPING"})
        await db.dispose()


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("mode", choices=["once", "schedule"])
    raise SystemExit(asyncio.run(main(parser.parse_args().mode == "once")))
