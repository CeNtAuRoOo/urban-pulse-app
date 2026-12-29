"""Cache-aside. La concesión caduca incluso si muere el proceso durante HTTP."""

import asyncio
import logging
from datetime import datetime
from uuid import uuid4

import httpx
from sqlalchemy import text
from sqlalchemy.ext.asyncio import AsyncEngine

from . import aemet
from .catalog import query
from .config import ApiSettings
from .cursor import Window
from .errors import Missing, Unavailable
from .external import SourceError
from .schemas import History

STATE = """
    SELECT synced_at, synced_at > now()-make_interval(secs=>:ttl) AS fresh,
        lease, retry_at>now() AS waiting, failures
    FROM urban_context.stations WHERE id=:id
"""

log = logging.getLogger(__name__)


async def state(db: AsyncEngine, settings: ApiSettings, station: str):
    rows = await query(db, STATE, id=station, ttl=settings.ttl_seconds)
    if not rows:
        raise Missing
    return rows[0]


async def refresh(
    db: AsyncEngine, client: httpx.AsyncClient, settings: ApiSettings, station: str
) -> bool:
    """Devuelve True si la lectura necesita recurrir al histórico."""
    token = uuid4()
    deadline = asyncio.get_running_loop().time() + settings.weather_timeout + 1
    while True:
        current = await state(db, settings, station)
        if current["fresh"]:
            return False
        if current["waiting"]:
            if not current["lease"] or asyncio.get_running_loop().time() >= deadline:
                return True
            await asyncio.sleep(0.1)
            continue
        async with db.begin() as conn:
            claimed = await conn.scalar(
                text("""
                UPDATE urban_context.stations SET lease=:token,
                    retry_at=now()+make_interval(secs=>:duration)
                WHERE id=:id AND (retry_at IS NULL OR retry_at<=now())
                  AND (synced_at IS NULL OR synced_at<=now()-make_interval(secs=>:ttl))
                RETURNING id
            """),
                {
                    "token": token,
                    "id": station,
                    "duration": settings.weather_timeout + 5,
                    "ttl": settings.ttl_seconds,
                },
            )
        if claimed:
            break

    # No retenemos una conexión del pool ni una transacción durante la descarga.
    try:
        readings = await aemet.fetch(client, settings, station)
    except SourceError as err:
        log.warning("event=weather_failure station=%s reason=%s", station, err.code)
        # Tras tres fallos abre el circuito. Solo una nueva concesión prueba su recuperación.
        pause = settings.cooldown_seconds if current["failures"] >= 2 else 2
        pause = max(pause, min(err.retry_after, 86400))
        async with db.begin() as conn:
            await conn.execute(
                text("""
                UPDATE urban_context.stations SET failures=failures+1,lease=NULL,
                    retry_at=clock_timestamp()+make_interval(secs=>:pause)
                WHERE id=:id AND lease=:token
            """),
                {"id": station, "token": token, "pause": pause},
            )
        return True

    async with db.begin() as conn:
        # Cercar al propietario caducado y confirmar estado y observaciones juntos.
        if not await conn.scalar(
            text("""
            SELECT id FROM urban_context.stations WHERE id=:id AND lease=:token FOR UPDATE
        """),
            {"id": station, "token": token},
        ):
            return True
        if readings:
            await conn.execute(
                text("""
                INSERT INTO urban_context.observations
                    (station_id,observed_at,downloaded_at,temperature,humidity,wind,direction,precipitation,pressure)
                VALUES (:idema,:fint,now(),:ta,:hr,:vv,:dv,:prec,:pres)
                ON CONFLICT (station_id,observed_at) DO NOTHING
            """),
                readings,
            )
        await conn.execute(
            text("""
            UPDATE urban_context.stations SET synced_at=clock_timestamp(),lease=NULL,retry_at=NULL,
                failures=0 WHERE id=:id AND lease=:token
        """),
            {"id": station, "token": token},
        )
    log.info("event=weather_sync station=%s received=%d", station, len(readings))
    return False


async def observations(
    db: AsyncEngine,
    client: httpx.AsyncClient,
    settings: ApiSettings,
    filters: History,
    window: Window,
):
    conditions = ["TRUE"]
    params = {"limit": window.size + 1, "ttl": settings.ttl_seconds}
    fallback = False
    synced = None
    if station := filters.stationId:
        if not (filters.start or filters.to or filters.cursor):
            fallback = await refresh(db, client, settings, station)
        synced = (await state(db, settings, station))["synced_at"]
        conditions.append("station_id=:station")
        params["station"] = station
    if filters.start:
        conditions.append("observed_at>=:start")
        params["start"] = filters.start
    if filters.to:
        conditions.append("observed_at<=:end")
        params["end"] = filters.to
    if window.after:
        conditions.append("(observed_at,station_id)<(:at,:key)")
        params.update(at=datetime.fromisoformat(window.after[0]), key=window.after[1])
    rows = await query(
        db,
        """
        SELECT station_id AS "stationId",observed_at AS "observedAt",downloaded_at AS "downloadedAt",
            synced_at AS "syncedAt",least(observed_at,synced_at)<=now()-make_interval(secs=>:ttl) AS stale,
            temperature AS "temperatureC",humidity AS "humidityPercent",wind AS "windMps",
            direction AS "directionDegrees",precipitation AS "precipitationMm",pressure AS "pressureHpa"
        FROM urban_context.observations JOIN urban_context.stations ON station_id=id
        WHERE """
        + " AND ".join(conditions)
        + " ORDER BY observed_at DESC,station_id DESC LIMIT :limit",
        **params,
    )
    if fallback and not rows:
        raise Unavailable
    page = window.page(rows, lambda row: [row["observedAt"].isoformat(), row["stationId"]])
    return {**page, "fallback": fallback, "syncedAt": synced}
