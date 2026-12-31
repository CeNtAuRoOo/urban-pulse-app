import asyncio
import copy
from uuid import uuid4

import httpx
import pytest
from prometheus_client import REGISTRY
from sqlalchemy import event, text
from sqlalchemy.exc import DataError, IntegrityError

from urban_context_service.config import IngestSettings
from urban_context_service.external import SourceError
from urban_context_service.ingestion import metrics
from urban_context_service.ingestion.__main__ import execute
from urban_context_service.ingestion.normalize import features
from urban_context_service.ingestion.publish import claim, publish
from urban_context_service.ingestion.sources import SOURCES, Source, discover, fetch, snapshot

point = [-4.4214, 36.7213]
polygon = [[[-4.43, 36.71], [-4.41, 36.71], [-4.41, 36.73], [-4.43, 36.73], [-4.43, 36.71]]]


def row(key=1, shape="Point", coords=None):
    return {
        "type": "Feature",
        "properties": {
            "ID": key,
            "nombre": "Fuente",
            "tipo": "Agua",
            "email": "privado@test.invalid",
            "direccion": "no publicar",
            "telefono": "000000000",
        },
        "geometry": {"type": shape, "coordinates": coords or point},
    }


def body(*rows):
    return {"type": "FeatureCollection", "features": list(rows)}


def package(source):
    return {
        "success": True,
        "result": {
            "name": source.package,
            "license_id": "cc-by",
            "resources": [
                {
                    "url": f"https://datosabiertos.malaga.eu/recursos/{key}-{srid}.geojson",
                    "format": "GeoJSON",
                    "id": key,
                }
                for key, srid in source.resources.items()
            ],
        },
    }


@pytest.mark.parametrize(
    "data",
    [
        {},
        body(),
        body(row(), row()),
        body(row(coords=[0, 0, 1])),
        body(row(coords=[355.58, 36.72])),
        body(row(coords=[-4.42, 91])),
        dict(body(row()), links=1),
        dict(body(row()), links=[{"rel": "next"}]),
        body(row(coords=[0, float("inf")])),
        body(row(shape="GeometryCollection")),
        dict(body(row()), numberMatched=5),
        dict(body(row()), crs={"properties": {"name": "EPSG:25830"}}),
        dict(body(row()), next="page2"),
    ],
)
def test_bad_data(data):
    with pytest.raises(SourceError):
        features(data, "r", 4326, "asset")


def test_stable_and_private():
    a, b = row(None), row(5)
    b["properties"]["nombre"] = "secreto@test.invalid"
    items = features(body(a, b), "r", 4326, "asset")
    assert items[1]["name"] is None
    assert "privado" not in repr(items)
    assert items[0]["external_id"].startswith("hash:")
    assert items == features(body(b, a), "r", 4326, "asset")[::-1]
    with pytest.raises(SourceError):
        features(body(a), "r", 4326, "district")


async def test_discovery():
    source = Source("equipamiento", "asset", {"r": 4326, "s": 25830})
    doc = package(source)
    broken = copy.deepcopy(doc)
    broken["result"]["resources"].pop()
    with pytest.raises(SourceError):
        discover(broken, source)
    broken = copy.deepcopy(doc)
    broken["result"]["license_id"] = "other-closed"
    with pytest.raises(SourceError, match="license"):
        discover(broken, source)
    for url in [
        "https://other.invalid/recursos/a-25830.geojson",
        "https://datosabiertos.malaga.eu/recursos/other-4326.geojson",
    ]:
        broken = copy.deepcopy(doc)
        broken["result"]["resources"][1]["url"] = url
        with pytest.raises(SourceError):
            discover(broken, source)

    def handler(req):
        if req.url.path.endswith("package_show"):
            assert req.url.params["id"] == "equipamiento"
            return httpx.Response(200, json=doc)
        return httpx.Response(
            200, json=body(row(coords=[372000, 4064000] if "25830" in req.url.path else point))
        )

    async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as mock:
        result = await fetch(mock, source)
        assert [x["resource"] for x in result.items] == ["r", "s"]
        assert result.version == (await fetch(mock, source)).version


async def load(db, rows, dataset="hidrantes", kind="asset", srid=4326):
    batch = snapshot("synthetic", "cc-by", features(body(*rows), "r", srid, kind))
    run = await claim(db, dataset, IngestSettings(), manual=True)
    async with db.begin() as conn:
        return await publish(conn, run, dataset, kind, batch)


@pytest.mark.postgis
async def test_pages_proximity_limits_and_privacy(live):
    client, app = live
    assert (await client.get("urban-assets")).json() == {
        "data": [],
        "pagination": {"nextCursor": None, "pageSize": 20},
    }
    await load(app.db, [row(n) for n in range(501)])
    await load(app.db, [row(1)], "otra")
    first = (await client.get("urban-assets?type=%20hidrantes%20&pageSize=500")).json()
    assert len(first["data"]) == 500
    next_page = {"type": "hidrantes", "pageSize": 500, "cursor": first["pagination"]["nextCursor"]}
    last = (await client.get("urban-assets", params=next_page)).json()
    assert last["pagination"]["nextCursor"] is None
    assert last["data"][0]["id"] > first["data"][-1]["id"]
    app.subject = str(uuid4())
    assert (await client.get("urban-assets", params=next_page)).status_code == 400
    near = "urban-assets?latitude=36.7213&longitude=-4.4214&radiusMeters=1"
    result = (await client.get(near)).json()
    assert result["hasMore"] and result["data"] == first["data"]
    result = (await client.get(near + "&type=otra&category=Agua")).json()
    assert len(result["data"]) == 1 and not result["hasMore"]
    item = result["data"][0]
    assert item["geom"].startswith("POINT(") and item["address"] is None and item["phone"] is None
    assert "privado" not in str(item)
    assert (await client.get("urban-assets/" + str(item["id"]))).json() == item
    assert (await client.get(near + "&category=missing")).json() == {"data": [], "hasMore": False}
    assert (await client.get("urban-assets?type=%20")).json()["data"]
    assert (
        await client.get("urban-assets?longitude=87&latitude=0&radiusMeters=1")
    ).status_code == 400
    assert (await client.get("datasets/hidrantes")).json()["itemCount"] == 501
    assert (await client.get("datasets/missing")).status_code == 404
    assert [x["id"] for x in (await client.get("datasets")).json()["data"]] == ["hidrantes", "otra"]


@pytest.mark.postgis
async def test_geometry_and_lookup(live):
    client, app = live
    await load(
        app.db,
        [
            row(1, coords=[-4.4215, 36.7213]),
            row(2, "LineString", [[-4.45, 36.7213], [-4.4, 36.7213]]),
        ],
    )
    await load(
        app.db, [row(1, "Polygon", polygon), row(2, "Polygon", polygon)], "barrios", "neighborhood"
    )
    await load(app.db, [row(1, "MultiPolygon", [polygon])], "distritos", "district")
    for path in ["neighborhoods", "districts"]:
        assert (await client.get(path)).json()["data"]
    hits = (await client.get("areas/lookup?longitude=-4.43&latitude=36.71")).json()
    assert hits["district"]["geom"].startswith("MULTIPOLYGON")
    assert hits["neighborhood"]["id"] == 3
    assert (await client.get("areas/lookup?longitude=0&latitude=0")).json() == {
        "district": None,
        "neighborhood": None,
    }
    result = (
        await client.get("urban-assets?latitude=36.7213&longitude=-4.4214&radiusMeters=5000")
    ).json()
    assert result["data"][-1]["id"] == 1 and len(result["data"]) == 5
    assert any(i["geom"].startswith("LINESTRING") for i in result["data"])


@pytest.mark.postgis
async def test_scheduling_rollback_and_retirement(live, monkeypatch):
    client, app = live
    db = app.db
    config = IngestSettings()

    def runs(outcome):
        return (
            REGISTRY.get_sample_value(
                "urbanpulse_ingestion_run_seconds_count",
                {"dataset": "hidrantes", "outcome": outcome},
            )
            or 0
        )

    before_runs = {k: runs(k) for k in ("published", "unchanged", "failed")}
    source = Source("hidrantes", "asset", {"r": 4326, "s": 4326})
    monkeypatch.setitem(SOURCES, "hidrantes", source)
    payloads = {"r": body(row(1), row(2)), "s": body(row(1))}

    def handler(req):
        if req.url.path.endswith("package_show"):
            return httpx.Response(200, json=package(source))
        return httpx.Response(200, json=payloads[req.url.path.split("/")[-1][0]])

    async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as mock:

        async def run():
            return await execute(db, mock, config, "hidrantes", manual=True)

        assert await run()
        assert await claim(db, "hidrantes", config, manual=False) is None
        before = (await client.get("urban-assets")).json()
        assert len(before["data"]) == 3
        assert await run() and (await client.get("urban-assets")).json() == before
        payloads["r"] = body(row(2, coords=[-4.42, 36.72]))
        for bad in [
            body(),
            body(row(coords=[0, 0])),
            body(row(1, "Polygon", [[[0, 0], [1, 1], [1, 0], [0, 1], [0, 0]]])),
        ]:
            payloads["s"] = bad
            assert not await run()
            assert (await client.get("urban-assets")).json() == before
        await metrics.snapshot(db, ["hidrantes"])
        assert (
            REGISTRY.get_sample_value(
                "urbanpulse_ingestion_last_result", {"dataset": "hidrantes", "result": "failed"}
            )
            == 1
        )
        payloads["s"] = body(row(1))
        assert await run()
        assert {k: runs(k) - n for k, n in before_runs.items()} == {
            "published": 2,
            "unchanged": 1,
            "failed": 3,
        }
        await metrics.snapshot(db, ["hidrantes"])
        assert (
            REGISTRY.get_sample_value(
                "urbanpulse_ingestion_last_result", {"dataset": "hidrantes", "result": "ok"}
            )
            == 1
        )
        assert (
            REGISTRY.get_sample_value(
                "urbanpulse_ingestion_last_duration_seconds", {"dataset": "hidrantes"}
            )
            >= 0
        )
        for metric in ("started", "checked", "published"):
            assert (
                REGISTRY.get_sample_value(
                    f"urbanpulse_ingestion_{metric}_timestamp_seconds", {"dataset": "hidrantes"}
                )
                > 0
            )
        assert (
            REGISTRY.get_sample_value(
                "urbanpulse_ingestion_dataset_items", {"dataset": "hidrantes"}
            )
            == 2
        )
        assert (
            REGISTRY.get_sample_value(
                "urbanpulse_ingestion_retired_total", {"dataset": "hidrantes"}
            )
            >= 1
        )
        assert (await client.get("urban-assets/1")).status_code == 404
        assert [x["id"] for x in (await client.get("urban-assets")).json()["data"]] == [2, 3]
        assert (await client.get("urban-assets/2")).json()["geom"] != before["data"][1]["geom"]
        async with db.connect() as conn:
            assert (
                await conn.scalar(
                    text("SELECT count(*) FROM urban_context.ingestion_runs WHERE result='failed'")
                )
                == 3
            )
            assert (
                await conn.scalar(
                    text("SELECT sum(retired_count) FROM urban_context.ingestion_runs")
                )
                == 1
            )
            assert (
                await conn.scalar(
                    text(
                        "SELECT count(*) FROM pg_indexes WHERE schemaname='urban_context' AND indexdef ILIKE '%using gist%'"
                    )
                )
                == 1
            )
        assert await claim(db, "hidrantes", config, manual=True)
        assert await claim(db, "hidrantes", config, manual=True) is None


@pytest.mark.postgis
async def test_competing_schedulers_and_interrupted_run(db):
    config = IngestSettings()
    reservations = await asyncio.gather(
        *(claim(db, "demo", config, manual=False) for _ in range(5))
    )
    (winner,) = [r for r in reservations if r is not None]
    async with db.begin() as conn:
        await conn.execute(
            text("UPDATE urban_context.ingestion_runs SET started_at=now()-interval '6 minutes'")
        )
    new = await claim(db, "demo", config, manual=False)
    assert new and new != winner
    batch = snapshot("synthetic", "cc-by", features(body(row()), "r", 4326, "asset"))
    with pytest.raises(SourceError, match="lost_lease"):
        async with db.begin() as conn:
            await publish(conn, winner, "demo", "asset", batch)
    async with db.begin() as conn:
        assert (
            await conn.scalar(
                text("SELECT count(*) FROM urban_context.ingestion_runs WHERE result='interrupted'")
            )
            == 1
        )
        await publish(conn, new, "demo", "asset", batch)


@pytest.mark.postgis
async def test_distinct_database_grants(db):
    async with db.connect() as conn:
        for role, table, write in [
            ("context_api", "features", False),
            ("context_ingest", "features", True),
            ("context_ingest", "observations", False),
            ("context_api", "observations", True),
        ]:
            target = "urban_context." + table
            assert (
                await conn.scalar(
                    text("SELECT has_table_privilege(:role,:target,'INSERT')"),
                    {"role": role, "target": target},
                )
                is write
            )
            assert not await conn.scalar(
                text("SELECT has_table_privilege(:role,:target,'DELETE')"),
                {"role": role, "target": target},
            )


def test_municipal_codes_take_precedence_over_generic_ids():
    first = row(9)
    first["properties"].update(NUMHIDRANTE="M-010", FID=8, COD_DISTRITO=3)
    second = copy.deepcopy(first)
    second["properties"].update(ID=7, FID=2)
    for item in (first, second):
        assert features(body(item), "r", 4326, "asset")[0]["external_id"] == "id:M-010"
    with pytest.raises(SourceError, match="duplicate"):
        features(body(first, second), "r", 4326, "asset")
    area = row(1, "Polygon", polygon)
    area["properties"].update(COD_BARRIO=405, COD_DISTRITO=4)
    assert features(body(area), "r", 4326, "neighborhood")[0]["external_id"] == "id:405"
    assert features(body(area), "r", 4326, "district")[0]["external_id"] == "id:4"
    area["properties"]["id"] = 0
    with pytest.raises(SourceError, match="ambiguous_fields"):
        features(body(area), "r", 4326, "district")


@pytest.mark.postgis
async def test_long_geometry_and_geographic_boundaries(live):
    client, app = live
    vertices = [[372000 + i * 0.12345, 4064000] for i in range(1200)]
    await load(app.db, [row(1, "LineString", vertices)], srid=25830)
    item = (await client.get("urban-assets")).json()["data"][0]
    assert item["geom"].startswith("LINESTRING(") and item["geom"].count(",") == 1199
    assert all(item[key] is None for key in ("address", "url", "phone", "email"))
    for lat, lon, radius in [(90, 180, 5000), (-90, -180, 1)]:
        response = await client.get(
            "urban-assets", params={"latitude": lat, "longitude": lon, "radiusMeters": radius}
        )
        assert response.status_code == 200 and response.json() == {"data": [], "hasMore": False}
    response = await client.get("urban-assets", params={"type": "  Árboles 🌳  "})
    assert response.status_code == 200 and response.json()["data"] == []


@pytest.mark.postgis
async def test_metric_index_in_http_query(live):
    client, app = live
    await load(app.db, [row(n, coords=[320000 + n * 35, 4064000]) for n in range(3000)], srid=25830)
    async with app.db.begin() as conn:
        await conn.execute(text("ANALYZE urban_context.features"))
        center = (
            await conn.execute(
                text("""
            SELECT public.ST_X(g) AS lon, public.ST_Y(g) AS lat FROM
              (SELECT public.ST_Transform(geom,4326) g FROM urban_context.features WHERE id=10) p
        """)
            )
        ).one()

    # Verificar el plan de la consulta emitida por el repositorio, sin forzar al optimizador.
    statements = []

    def capture(conn, clauseelement, multiparams, params, execution_options):
        if "ST_DWithin" in str(clauseelement):
            statements.append((str(clauseelement), params))

    event.listen(app.db.sync_engine, "before_execute", capture)
    try:
        for filters in ({}, {"type": "hidrantes"}):
            result = await client.get(
                "urban-assets",
                params={
                    "longitude": center.lon,
                    "latitude": center.lat,
                    "radiusMeters": 1,
                    **filters,
                },
            )
            assert result.status_code == 200
            assert [item["id"] for item in result.json()["data"]] == [10]
    finally:
        event.remove(app.db.sync_engine, "before_execute", capture)
    assert len(statements) == 2
    async with app.db.connect() as conn:
        for statement, params in statements:
            plan = await conn.scalar(
                text("EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON) " + statement), params
            )
            assert plan[0]["Plan"]["Actual Rows"] == 1
            assert "features_geom" in str(plan)


@pytest.mark.postgis
async def test_storage_rejects_unpublishable_geometries_and_identifiers(live):
    client, app = live
    await load(app.db, [row()])
    before = (await client.get("urban-assets")).json()
    for wkt, srid in [
        (None, 25830),
        ("POINT EMPTY", 25830),
        ("POINT (NaN 4064000)", 25830),
        ("POINT Z (372000 4064000 3)", 25830),
        ("POINT (0 0)", 25830),
        ("POINT (-4.42 36.72)", 4326),
        (
            "POLYGON ((372000 4064000,372002 4064002,372002 4064000,372000 4064002,372000 4064000))",
            25830,
        ),
    ]:
        with pytest.raises((IntegrityError, DataError)):
            async with app.db.begin() as conn:
                await conn.execute(
                    text("""
                    UPDATE urban_context.features SET geom=public.ST_GeomFromText(:wkt,:srid)
                """),
                    {"wkt": wkt, "srid": srid},
                )
    # WKT rechaza "Infinity" antes del CHECK. Construir el punto con la función nativa.
    with pytest.raises(IntegrityError):
        async with app.db.begin() as conn:
            await conn.execute(
                text("""
                UPDATE urban_context.features
                SET geom=public.ST_SetSRID(public.ST_MakePoint('Infinity'::float8,4064000),25830)
            """)
            )
    for key in ("", " nombre", "\u2003origen", "ori\ngen", "a" * 65):
        with pytest.raises((IntegrityError, DataError)):
            async with app.db.begin() as conn:
                await conn.execute(
                    text("""
                    INSERT INTO urban_context.datasets
                    SELECT :key,provider,kind,license,version,published_at,checked_at,item_count
                    FROM urban_context.datasets
                """),
                    {"key": key},
                )
    for asset_id in (-1, 0, 9007199254740992):
        with pytest.raises(IntegrityError):
            async with app.db.begin() as conn:
                await conn.execute(
                    text("""
                    INSERT INTO urban_context.features
                    (id,dataset_id,resource,external_id,source_srid,geom,version,valid_from)
                    OVERRIDING SYSTEM VALUE
                    SELECT :id,dataset_id,resource,'other',source_srid,geom,version,valid_from
                    FROM urban_context.features
                """),
                    {"id": asset_id},
                )
    assert (await client.get("urban-assets")).json() == before


@pytest.mark.parametrize(
    ("dataset", "path", "shape", "code"),
    [
        ("barrios", "planimetria/callejero/da_cartografiaBarrio", "Polygon", "COD_BARRIO"),
        (
            "distritos",
            "planimetria/callejero/da_cartografiaDistritoMunicipal",
            "MultiPolygon",
            "COD_DISTRITO",
        ),
        ("hidrantes", "equipamientos/da_hidrantes", "Point", "NUMHIDRANTE"),
    ],
)
async def test_selected_sources_with_synthetic_content(dataset, path, shape, code):
    source = SOURCES[dataset]
    metadata = package(source)
    (resource,) = metadata["result"]["resources"]
    metadata["result"]["license_id"] = "cc-by-4.0"
    resource["url"] = (
        "https://datosabiertos.malaga.eu/recursos/urbanismoEInfraestructura/"
        + path
        + "-25830.geojson"
    )
    ring = [[372000, 4064000], [372100, 4064000], [372100, 4064100], [372000, 4064000]]
    coords = {"Point": ring[0], "Polygon": [ring], "MultiPolygon": [[ring]]}
    feature = row(9, shape, coords[shape])
    feature["properties"][code] = "M-3"
    document = body(feature)
    document["crs"] = {"type": "name", "properties": {"name": "urn:ogc:def:crs:EPSG::25830"}}

    def handler(request):
        if request.url.path.endswith("package_show"):
            assert request.url.params["id"] == source.package
            return httpx.Response(200, json=metadata)
        assert str(request.url) == resource["url"]
        return httpx.Response(200, json=document)

    async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as mock:
        result = await fetch(mock, source)
        (item,) = result.items
        assert item["source_srid"] == 25830
        assert item["external_id"] == "id:M-3"
        assert item["resource"] == resource["id"]
        assert item["shape"]["type"] == shape
        assert result.provider.endswith("/dataset/" + source.package)
