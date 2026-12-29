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
from ..external import SourceError
from .publish import claim, publish
from .sources import SOURCES, fetch

log = logging.getLogger(__name__)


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
            log.warning("event=busy dataset=%s", dataset)
        return not manual
    start = time.monotonic()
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
            retired = await publish(conn, run, dataset, kind, batch)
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
            "event=failed dataset=%s run=%s reason=%s seconds=%.2f",
            dataset,
            run,
            code,
            time.monotonic() - start,
        )
        return False
    log.info(
        "event=published dataset=%s run=%s count=%d retired=%d seconds=%.2f",
        dataset,
        run,
        len(batch.items),
        retired,
        time.monotonic() - start,
    )
    return True


async def main(manual: bool) -> int:
    settings = IngestSettings()
    settings.configure_logs()
    selected = [name.strip() for name in settings.sources.split(",") if name.strip()]
    allowed = {"demo"} if settings.fixtures else SOURCES.keys()
    if (
        not set(selected) <= allowed
        or len(set(selected)) != len(selected)
        or (manual and not selected)
    ):
        log.error("event=invalid_sources")
        return 2
    if not selected:
        log.info("event=ingest_disabled")
    stop = asyncio.Event()
    loop = asyncio.get_running_loop()
    for sig in (signal.SIGTERM, signal.SIGINT):
        loop.add_signal_handler(sig, stop.set)
    db = settings.engine()
    try:
        async with httpx.AsyncClient(
            timeout=httpx.Timeout(15, connect=4), trust_env=False
        ) as client:
            while not stop.is_set():
                ok = True
                for dataset in selected:
                    if stop.is_set():
                        return 1
                    try:
                        if not await execute(db, client, settings, dataset, manual=manual):
                            ok = False
                    except SQLAlchemyError as exc:
                        log.error("event=ingest_db_failure type=%s", type(exc).__name__)
                        ok = False
                if manual:
                    return 0 if ok else 1
                try:
                    await asyncio.wait_for(stop.wait(), min(30, settings.retry_seconds))
                except TimeoutError:
                    pass
        return 0
    finally:
        await db.dispose()


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("mode", choices=["once", "schedule"])
    raise SystemExit(asyncio.run(main(parser.parse_args().mode == "once")))
