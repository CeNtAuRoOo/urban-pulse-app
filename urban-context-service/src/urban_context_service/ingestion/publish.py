"""Una concesión persistente por conjunto. Ningún cambio se publica antes de validar todas las filas."""

import json

from sqlalchemy import text
from sqlalchemy.ext.asyncio import AsyncConnection, AsyncEngine

from ..config import IngestSettings
from ..external import SourceError
from .sources import Snapshot


async def claim(
    db: AsyncEngine, dataset: str, settings: IngestSettings, *, manual: bool
) -> int | None:
    async with db.begin() as conn:
        # La exclusión dura solo la toma de turno. La restricción parcial y el id cercan al escritor.
        if not await conn.scalar(
            text("SELECT pg_try_advisory_xact_lock(44,hashtext(:id))"), {"id": dataset}
        ):
            return None
        await conn.execute(
            text("""
            UPDATE urban_context.ingestion_runs SET result='interrupted',finished_at=clock_timestamp()
            WHERE dataset_id=:id AND result='running' AND started_at<now()-interval '5 minutes'
        """),
            {"id": dataset},
        )
        last = (
            await conn.execute(
                text("""
            SELECT result,extract(epoch FROM now()-finished_at) AS age FROM urban_context.ingestion_runs
            WHERE dataset_id=:id ORDER BY id DESC LIMIT 1
        """),
                {"id": dataset},
            )
        ).first()
        if last:
            interval = settings.interval_seconds if last.result == "ok" else settings.retry_seconds
            if last.result == "running" or (
                not manual and last.result != "interrupted" and last.age < interval
            ):
                return None
        return await conn.scalar(
            text("""
            INSERT INTO urban_context.ingestion_runs(dataset_id,result) VALUES (:id,'running') RETURNING id
        """),
            {"id": dataset},
        )


async def publish(
    conn: AsyncConnection, run: int, dataset: str, kind: str, batch: Snapshot
) -> tuple[bool, int]:
    args = {
        "id": dataset,
        "run": run,
        "provider": batch.provider,
        "kind": kind,
        "license": batch.license,
        "version": batch.version,
        "count": len(batch.items),
    }
    if not batch.items or not await conn.scalar(
        text("""
        SELECT id FROM urban_context.ingestion_runs
        WHERE id=:run AND dataset_id=:id AND result='running' FOR UPDATE
    """),
        args,
    ):
        raise SourceError("lost_lease")
    changed = await conn.scalar(
        text("""
        INSERT INTO urban_context.datasets AS d
            (id,provider,kind,license,version,published_at,checked_at,item_count)
        VALUES (:id,:provider,:kind,:license,:version,now(),now(),:count)
        ON CONFLICT(id) DO UPDATE SET license=excluded.license,version=excluded.version,
            published_at=CASE WHEN d.version=excluded.version THEN d.published_at ELSE now() END,
            checked_at=now(),item_count=excluded.item_count
        WHERE d.provider=excluded.provider AND d.kind=excluded.kind
        RETURNING published_at=checked_at
    """),
        args,
    )
    if changed is None:
        raise SourceError("provider_changed")
    retired = 0
    if changed:
        # El CHECK espacial y la clave natural abortan el lote entero ante geometrías o claves incompatibles.
        for offset in range(0, len(batch.items), 500):
            rows = json.dumps(batch.items[offset : offset + 500], allow_nan=False)
            await conn.execute(
                text("""
                INSERT INTO urban_context.features AS f
                    (dataset_id,resource,external_id,source_srid,name,category,description,geom,version,valid_from)
                SELECT :id,r.resource,r.external_id,r.source_srid,r.name,r.category,r.description,
                    public.ST_Transform(public.ST_SetSRID(public.ST_GeomFromGeoJSON(r.shape),r.source_srid),25830),
                    :version,now()
                FROM jsonb_to_recordset(CAST(:rows AS jsonb)) AS r(resource text,external_id text,
                    source_srid int,name text,category text,description text,shape jsonb)
                ON CONFLICT(dataset_id,resource,external_id) DO UPDATE SET
                    geom=excluded.geom,name=excluded.name,category=excluded.category,
                    description=excluded.description,source_srid=excluded.source_srid,version=excluded.version,
                    valid_from=CASE WHEN f.retired_at IS NULL THEN f.valid_from ELSE now() END,retired_at=NULL
            """),
                {**args, "rows": rows},
            )
        result = await conn.execute(
            text("""
            UPDATE urban_context.features SET retired_at=now()
            WHERE dataset_id=:id AND version<>:version AND retired_at IS NULL
        """),
            args,
        )
        retired = result.rowcount
    await conn.execute(
        text("""
        UPDATE urban_context.ingestion_runs SET finished_at=clock_timestamp(),result='ok',
            item_count=:count,retired_count=:retired,version=:version WHERE id=:run
    """),
        {**args, "retired": retired},
    )
    return changed, retired
