"""Consultas parametrizadas. Solo se componen fragmentos SQL constantes."""

from sqlalchemy import text
from sqlalchemy.exc import DBAPIError
from sqlalchemy.ext.asyncio import AsyncEngine

from .cursor import Window
from .errors import Failure, Missing
from .schemas import Location, Search
from .telemetry import measure

ASSET = """
    SELECT f.id, f.dataset_id AS "sourceTable", f.name, f.category, f.description,
        NULL AS address, NULL AS phone, NULL AS email, NULL AS url,
        public.ST_AsText(f.geom) AS geom
    FROM urban_context.features f
"""
CENTER = "public.ST_Transform(public.ST_SetSRID(public.ST_MakePoint(:lon,:lat),4326),25830)"


async def query(db: AsyncEngine, sql: str, *, operation: str, **params) -> list[dict]:
    with measure(operation):
        return await rows(db, sql, params)


async def rows(db: AsyncEngine, sql: str, params: dict) -> list[dict]:
    async with db.connect() as conn:
        try:
            result = await conn.execute(text(sql), params)
            return [dict(row) for row in result.mappings()]
        except DBAPIError as exc:
            # PROJ señala centros como (87,0) fuera del dominio de la proyección.
            diagnostic = getattr(exc.orig, "diag", None)
            if getattr(exc.orig, "sqlstate", None) == "XX000" and (
                getattr(diagnostic, "message_primary", None) or ""
            ).startswith("transform:"):
                raise Failure from exc
            raise


async def collection(
    db: AsyncEngine, window: Window, *, kind: str | None = None, search: Search | None = None
):
    conditions = ["f.retired_at IS NULL"]
    params = {}
    if kind:
        conditions.append(
            "f.dataset_id IN (SELECT id FROM urban_context.datasets WHERE kind=:kind)"
        )
        params["kind"] = kind
    if search and search.type:
        conditions.append("f.dataset_id=:source")
        params["source"] = search.type
    if search and search.category:
        conditions.append("f.category=:category")
        params["category"] = search.category
    if search and search.radiusMeters is not None:
        conditions.append(f"public.ST_DWithin(f.geom,{CENTER},:radius)")
        sql = (
            ASSET
            + " WHERE "
            + " AND ".join(conditions)
            + f" ORDER BY public.ST_Distance(f.geom,{CENTER}), f.id LIMIT 501"
        )
        rows = await query(
            db,
            sql,
            operation="nearby",
            **params,
            lon=search.longitude,
            lat=search.latitude,
            radius=search.radiusMeters,
        )
        return {"data": rows[:500], "hasMore": len(rows) > 500}
    sql = (
        ASSET + " WHERE " + " AND ".join(conditions) + " AND f.id>:after ORDER BY f.id LIMIT :size"
    )
    rows = await query(
        db, sql, operation="collection", **params, after=window.after or 0, size=window.size + 1
    )
    return window.page(rows, lambda row: row["id"])


async def asset(db: AsyncEngine, asset_id: int):
    rows = await query(
        db, ASSET + " WHERE f.id=:id AND f.retired_at IS NULL", operation="asset", id=asset_id
    )
    if not rows:
        raise Missing
    return rows[0]


async def lookup(db: AsyncEngine, point: Location):
    # ST_Covers incluye el borde. Elegir el recinto más pequeño, con desempate estable.
    rows = await query(
        db,
        """
        SELECT DISTINCT ON (d.kind) d.kind, f.id, f.dataset_id AS "sourceTable", f.name,
            f.category, f.description, NULL AS address, NULL AS phone, NULL AS email,
            NULL AS url, public.ST_AsText(f.geom) AS geom
        FROM urban_context.features f JOIN urban_context.datasets d ON f.dataset_id=d.id
        WHERE f.retired_at IS NULL AND d.kind IN ('neighborhood','district')
          AND public.ST_Covers(f.geom,"""
        + CENTER
        + """)
        ORDER BY d.kind,public.ST_Area(f.geom),f.id
    """,
        operation="area_lookup",
        lon=point.longitude,
        lat=point.latitude,
    )
    result = {"district": None, "neighborhood": None}
    for row in rows:
        kind = row.pop("kind")
        result[kind] = row
    return result


DATASET = """
    SELECT id,provider,kind,license,version,published_at AS "publishedAt",
        checked_at AS "checkedAt",item_count AS "itemCount" FROM urban_context.datasets
"""


async def dataset(db: AsyncEngine, dataset_id: str):
    rows = await query(db, DATASET + " WHERE id=:id", operation="dataset", id=dataset_id)
    if not rows:
        raise Missing
    return rows[0]


async def directory(db: AsyncEngine, window: Window, *, stations: bool = False):
    base = (
        'SELECT id,name,synced_at AS "syncedAt" FROM urban_context.stations'
        if stations
        else DATASET
    )
    rows = await query(
        db,
        base + " WHERE id>:after ORDER BY id LIMIT :size",
        operation="stations" if stations else "directory",
        after=window.after or "",
        size=window.size + 1,
    )
    return window.page(rows, lambda row: row["id"])
