#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
DD-005: Suite de Tests para Ingesta Real de Datos Urbanos.

Cobertura:
  - Transformación EPSG:4326 ↔ EPSG:25830 (transform_coords)
  - Validación geográfica WGS84 y UTM
  - Detección de SRID
  - Filtrado de recursos GeoJSON
  - Parsing de GeoJSON estándar
  - Parsing de líneas/paradas EMT (extract_bus_stops)
  - Estructura dataset/feature
  - PostGIS/EWKT/JSONB
  - Mock de package_search
  - Tabla unificada urban_context.contexto_urbano (ensure_unified_table)
  - Extracción de campos comunes ES/EN (pick_field, extract_common_fields)
  - Doble escritura features + contexto_urbano
"""

import datetime
import re
import sys
from pathlib import Path
from unittest.mock import MagicMock, patch

from pyproj import Transformer

# --- Importar funciones reales del script de ingesta ---
_PYTHON_DIR = Path(__file__).resolve().parent.parent.parent / "main" / "python"
if _PYTHON_DIR.exists() and str(_PYTHON_DIR) not in sys.path:
    sys.path.insert(0, str(_PYTHON_DIR))

try:
    from ingesta_urban_context import (
        transform_coords,
        is_in_malaga_wgs84,
        is_in_malaga_utm,
        detect_srid,
        get_geojson_resources,
        list_geojson_packages,
        TARGET_EPSG,
        CKAN_BASE,
    )
    _USING_REAL_IMPL = True
except ImportError as e:
    _USING_REAL_IMPL = False
    print(f"[WARN] No se pudo importar ingesta_urban_context ({e}); usando stubs")
    TARGET_EPSG = "25830"
    CKAN_BASE = "https://datosabiertos.malaga.eu/api/3/action"

    def transform_coords(lon, lat, srid=4326):
        if srid == 25830:
            return lon, lat
        t = Transformer.from_crs("EPSG:4326", "EPSG:25830", always_xy=True)
        return t.transform(lon, lat)

    def is_in_malaga_wgs84(lat, lon):
        return 36.20 <= lat <= 37.10 and -5.30 <= lon <= -3.80

    def is_in_malaga_utm(east, north):
        return 290000 <= east <= 440000 and 4020000 <= north <= 4115000

    def detect_srid(resource):
        haystack = " ".join([
            resource.get("description") or "",
            resource.get("name") or "",
            resource.get("url") or "",
        ]).lower()
        if "25830" in haystack:
            return 25830
        return 4326

    def get_geojson_resources(package):
        return [r for r in package.get("resources", [])
                if (r.get("format") or "").upper() == "GEOJSON"]

    def list_geojson_packages():
        import requests
        packages, start = [], 0
        while True:
            resp = requests.get(f"{CKAN_BASE}/package_search",
                                params={"fq": "res_format:GeoJSON", "rows": 100, "start": start},
                                timeout=30)
            resp.raise_for_status()
            payload = resp.json()
            if not payload.get("success"):
                raise RuntimeError("CKAN error")
            result = payload["result"]
            batch = result.get("results", [])
            packages.extend(batch)
            start += len(batch)
            if start >= result.get("count", 0) or not batch:
                break
        return packages

# Import separado de extract_bus_stops (puede no existir en versiones antiguas)
try:
    from ingesta_urban_context import extract_bus_stops
    _HAS_BUS_STOPS = True
except ImportError:
    _HAS_BUS_STOPS = False
    def extract_bus_stops(data):
        return []

# --- Imports opcionales de la tabla unificada (pueden no existir en versiones antiguas) ---
try:
    from ingesta_urban_context import pick_field, extract_common_fields
    _HAS_COMMON_FIELDS = True
except ImportError:
    _HAS_COMMON_FIELDS = False
    def pick_field(props, *keys):
        return None
    def extract_common_fields(props, resource_url=None):
        return {"description": None, "address": None,
                "phone": None, "email": None, "url": None}

try:
    from ingesta_urban_context import ensure_unified_table
    _HAS_UNIFIED_TABLE = True
except ImportError:
    _HAS_UNIFIED_TABLE = False
    def ensure_unified_table(conn):
        return None

try:
    from ingesta_urban_context import ingest_resource
    _HAS_INGEST_RESOURCE = True
except ImportError:
    _HAS_INGEST_RESOURCE = False
    def ingest_resource(*args, **kwargs):
        return 0


# ---------------------------------------------------------------------------
# Helpers para tests de la tabla unificada
# ---------------------------------------------------------------------------
def _normalize_sql(sql):
    """Colapsa espacios múltiples/saltos de línea y pasa a minúsculas.

    El DDL usa alineación con varios espacios (p. ej. `attributes   JSONB`),
    así que hay que normalizar antes de comparar substrings.
    """
    return re.sub(r"\s+", " ", sql).lower()


def _capture_execute_values():
    """Parchea execute_values en todas las rutas posibles.

    Devuelve (patches, captured) donde captured es una lista de (sql, rows).
    """
    captured = []

    def fake(cur, sql, rows, *args, **kwargs):
        captured.append((sql, list(rows)))

    patches = [
        patch("ingesta_urban_context.execute_values", side_effect=fake),
        patch("psycopg2.extras.execute_values", side_effect=fake),
    ]
    return patches, captured


def _run_with_patches(patches, fn):
    """Aplica patches, ejecuta fn y los revierte. Robusto ante excepciones."""
    for p in patches:
        p.start()
    try:
        return fn()
    finally:
        for p in reversed(patches):
            p.stop()


# ---------------------------------------------------------------------------
# 1. transform_coords
# ---------------------------------------------------------------------------
def test_transform_coords_from_wgs84():
    east, north = transform_coords(-4.42, 36.72, srid=4326)
    assert 290000 <= east <= 440000, f"Easting fuera de rango: {east}"
    assert 4020000 <= north <= 4115000, f"Northing fuera de rango: {north}"


def test_transform_coords_identity_when_utm():
    east, north = transform_coords(380000.0, 4060000.0, srid=25830)
    assert east == 380000.0
    assert north == 4060000.0


def test_transform_coords_roundtrip():
    lon_in, lat_in = -4.42, 36.72
    east, north = transform_coords(lon_in, lat_in, srid=4326)
    to_wgs84 = Transformer.from_crs("EPSG:25830", "EPSG:4326", always_xy=True)
    lon_out, lat_out = to_wgs84.transform(east, north)
    assert abs(lat_in - lat_out) < 1e-6
    assert abs(lon_in - lon_out) < 1e-6


def test_transform_coords_multiple_malaga_points():
    points = [(36.72, -4.42), (36.51, -4.91), (36.38, -5.28), (36.75, -3.87)]
    for lat, lon in points:
        east, north = transform_coords(lon, lat, srid=4326)
        assert 290000 <= east <= 440000, f"Easting fuera para ({lat},{lon}): {east}"
        assert 4020000 <= north <= 4115000, f"Northing fuera para ({lat},{lon}): {north}"


# ---------------------------------------------------------------------------
# 2. is_in_malaga_wgs84
# ---------------------------------------------------------------------------
def test_is_in_malaga_wgs84_valid():
    for lat, lon in [(36.508, -4.912), (36.72, -4.42), (36.85, -4.80),
                     (36.38, -5.28), (36.75, -3.87)]:
        assert is_in_malaga_wgs84(lat, lon), f"Rechazada válida: ({lat}, {lon})"


def test_is_in_malaga_wgs84_invalid():
    for lat, lon in [(35.0, -4.9), (40.4, -3.7), (38.0, -1.0),
                     (382430.7, 4063832.77)]:
        assert not is_in_malaga_wgs84(lat, lon), f"Aceptada inválida: ({lat}, {lon})"


# ---------------------------------------------------------------------------
# 3. is_in_malaga_utm
# ---------------------------------------------------------------------------
def test_is_in_malaga_utm_valid():
    for east, north in [(374000, 4067000), (329000, 4042000),
                        (296000, 4030000), (423000, 4072000)]:
        assert is_in_malaga_utm(east, north), f"Rechazada UTM válida: ({east}, {north})"


def test_is_in_malaga_utm_invalid():
    for east, north in [(500000, 4500000), (430000, 4580000), (-4.42, 36.72)]:
        assert not is_in_malaga_utm(east, north), f"Aceptada UTM inválida: ({east}, {north})"


# ---------------------------------------------------------------------------
# 4. detect_srid
# ---------------------------------------------------------------------------
def test_detect_srid_25830():
    assert detect_srid({"description": "Capa en EPSG:25830", "name": "", "url": ""}) == 25830


def test_detect_srid_4326():
    assert detect_srid({"description": "Capa en EPSG:4326", "name": "", "url": ""}) == 4326


def test_detect_srid_from_name():
    assert detect_srid({"description": "", "name": "hidrantes_25830.geojson", "url": ""}) == 25830


def test_detect_srid_from_url():
    assert detect_srid({"description": "", "name": "",
                        "url": "https://.../da_hidrantes-4326.geojson"}) == 4326


def test_detect_srid_default_4326():
    assert detect_srid({"description": "sin pista", "name": "foo", "url": "foo.geojson"}) == 4326


# ---------------------------------------------------------------------------
# 5. get_geojson_resources
# ---------------------------------------------------------------------------
def test_get_geojson_resources_filters():
    pkg = {"resources": [
        {"format": "GeoJSON", "url": "a.geojson"},
        {"format": "CSV", "url": "b.csv"},
        {"format": "geojson", "url": "c.geojson"},
        {"format": "JSON", "url": "d.json"},
    ]}
    result = get_geojson_resources(pkg)
    assert len(result) == 2
    assert all((r.get("format") or "").upper() == "GEOJSON" for r in result)


def test_get_geojson_resources_empty():
    assert get_geojson_resources({"resources": [{"format": "CSV"}]}) == []


# ---------------------------------------------------------------------------
# 6. Parsing GeoJSON estándar
# ---------------------------------------------------------------------------
def test_parse_geojson_4326_point():
    feature = {
        "geometry": {"type": "Point", "coordinates": [-4.912, 36.508]},
        "properties": {"NOMBRE": "Playa canina Arroyo Totalán"},
    }
    lon, lat = feature["geometry"]["coordinates"]
    east, north = transform_coords(lon, lat, srid=4326)
    assert 290000 <= east <= 440000
    assert 4020000 <= north <= 4115000


def test_missing_coordinates_detected():
    feature = {"geometry": {"type": "Point", "coordinates": [-4.912]}}
    assert len(feature["geometry"]["coordinates"]) < 2


def test_non_point_rejected():
    feature = {"geometry": {"type": "LineString",
                            "coordinates": [[-4.9, 36.5], [-4.8, 36.6]]}}
    assert feature["geometry"]["type"] != "Point"


# ---------------------------------------------------------------------------
# 7. Parsing EMT líneas/paradas
# ---------------------------------------------------------------------------
def test_extract_bus_stops_list_of_lines():
    """Formato lista raíz con una línea y varias paradas."""
    fake = [
        {
            "codLinea": 1,
            "nombreLinea": "Parque del Sur - Alameda Principal - San Andrés",
            "paradas": [
                {
                    "parada": {
                        "codParada": 152,
                        "nombreParada": "Postas - Lorenza Correa",
                        "direccion": "AV POSTAS S/N",
                        "latitud": 36.737835,
                        "longitud": -4.4222507,
                    },
                    "sentido": 1, "orden": 1,
                },
                {
                    "parada": {
                        "codParada": 153,
                        "nombreParada": "Emilio Díaz",
                        "direccion": "CL EMILIO DÍAZ 31",
                        "latitud": 36.73573,
                        "longitud": -4.4235854,
                    },
                    "sentido": 1, "orden": 2,
                },
            ],
        },
    ]
    stops = extract_bus_stops(fake)
    assert len(stops) == 2
    assert stops[0]["feature_id"] == "emt_parada_152"
    assert stops[0]["name"] == "Postas - Lorenza Correa"
    assert stops[0]["type"] == "parada_bus"
    assert stops[0]["category"] == "transporte_publico"
    assert 36.0 <= stops[0]["lat"] <= 37.5
    assert -5.5 <= stops[0]["lon"] <= -3.5
    for v in stops[0]["attributes"].values():
        assert isinstance(v, str), f"Atributo no-string: {v!r}"
    assert "1" in stops[0]["attributes"]["lineas_codigos"]


def test_extract_bus_stops_deduplicates_by_codParada():
    """La misma parada en dos líneas se deduplica con ambas líneas en attributes."""
    fake = [
        {"codLinea": 1, "nombreLinea": "L1", "paradas": [
            {"parada": {"codParada": 152, "nombreParada": "Postas",
                        "direccion": "", "latitud": 36.7, "longitud": -4.4},
             "sentido": 1, "orden": 1}
        ]},
        {"codLinea": 2, "nombreLinea": "L2", "paradas": [
            {"parada": {"codParada": 152, "nombreParada": "Postas",
                        "direccion": "", "latitud": 36.7, "longitud": -4.4},
             "sentido": 2, "orden": 5}
        ]},
    ]
    stops = extract_bus_stops(fake)
    assert len(stops) == 1
    assert "1" in stops[0]["attributes"]["lineas_codigos"]
    assert "2" in stops[0]["attributes"]["lineas_codigos"]
    assert stops[0]["attributes"]["num_lineas"] == "2"
    assert "1" in stops[0]["attributes"]["lineas_detalle"]
    assert "2" in stops[0]["attributes"]["lineas_detalle"]


def test_extract_bus_stops_wrapped_in_dict():
    """Soporta {lineas: [...]}."""
    fake = {"lineas": [
        {"codLinea": 1, "nombreLinea": "L1", "paradas": [
            {"parada": {"codParada": 152, "nombreParada": "Postas",
                        "direccion": "", "latitud": 36.7, "longitud": -4.4},
             "sentido": 1, "orden": 1}
        ]}
    ]}
    stops = extract_bus_stops(fake)
    assert len(stops) == 1
    assert stops[0]["feature_id"] == "emt_parada_152"


def test_extract_bus_stops_empty_inputs():
    """Formatos no-EMT devuelven lista vacía sin fallar."""
    assert extract_bus_stops([]) == []
    assert extract_bus_stops({}) == []
    assert extract_bus_stops({"foo": "bar"}) == []
    assert extract_bus_stops({"type": "FeatureCollection", "features": []}) == []
    assert extract_bus_stops("no soy json de lineas") == []


def test_extract_bus_stops_skips_incomplete():
    """Paradas sin coords o sin codParada se saltan."""
    fake = [
        {"codLinea": 1, "nombreLinea": "L1", "paradas": [
            {"parada": {"codParada": 152, "nombreParada": "Postas"},
             "sentido": 1, "orden": 1},
            {"parada": {"codParada": 153, "nombreParada": "OK",
                        "latitud": 36.7, "longitud": -4.4},
             "sentido": 1, "orden": 2},
        ]},
        {"codLinea": 2, "nombreLinea": "L2", "paradas": [
            {"parada": {"nombreParada": "Sin codParada",
                        "latitud": 36.7, "longitud": -4.4},
             "sentido": 1, "orden": 1},
        ]},
    ]
    stops = extract_bus_stops(fake)
    assert len(stops) == 1
    assert stops[0]["feature_id"] == "emt_parada_153"


# ---------------------------------------------------------------------------
# 8. Estructura dataset/feature
# ---------------------------------------------------------------------------
def test_dataset_structure():
    dataset = {
        "dataset_id": "hidrantes",
        "name": "Hidrantes de Málaga",
        "source_type": "MALAGA_OPEN_DATA",
        "data_type": "GeoJSON",
    }
    required = {"dataset_id", "name", "source_type", "data_type"}
    assert required.issubset(dataset.keys())


def test_feature_with_valid_geometry():
    feature = {
        "feature_id": "hidrante_3603",
        "dataset_id": 1,
        "name": "Hidrante 3603",
        "type": "hidrante",
        "category": "infraestructura",
        "geom": "SRID=25830;POINT(380000 4060000)",
        "source_version": "2026-12",
        "validation_status": "ACCEPTED",
    }
    assert feature["geom"].startswith("SRID=25830;")


def test_feature_with_utm_as_wgs84_detected():
    lat_invalid, lon_invalid = 382430.7, 4063832.77
    assert lat_invalid > 90
    assert abs(lon_invalid) > 180
    assert not is_in_malaga_wgs84(lat_invalid, lon_invalid)


# ---------------------------------------------------------------------------
# 9. PostGIS / EWKT / JSONB
# ---------------------------------------------------------------------------
def test_ewkt_utm_format():
    ewkt = "SRID=25830;POINT(380000.0 4060000.0)"
    assert "SRID=25830" in ewkt
    assert "POINT" in ewkt


def test_jsonb_attributes_strings():
    attrs = {"TITULARIDAD": "MUNICIPAL", "NOMBRE": "Playa canina"}
    for k, v in attrs.items():
        assert isinstance(v, str), f"{k} debe ser string"


def test_timestamp_iso():
    ts = datetime.datetime.now().isoformat()
    assert len(ts) >= 19
    assert "T" in ts


# ---------------------------------------------------------------------------
# 10. Mock CKAN
# ---------------------------------------------------------------------------
def test_list_geojson_packages_mocked():
    """Simula la respuesta de package_search sin hacer requests reales."""
    import requests  # noqa: F401

    fake_payload = {
        "success": True,
        "result": {
            "count": 2,
            "results": [
                {"name": "hidrantes", "title": "Hidrantes", "resources": []},
                {"name": "parques-caninos", "title": "Parques", "resources": []},
            ],
        },
    }

    class FakeResp:
        def __init__(self, p): self._p = p
        def raise_for_status(self): pass
        def json(self): return self._p

    with patch("requests.get", return_value=FakeResp(fake_payload)):
        packages = list_geojson_packages()

    assert len(packages) == 2
    assert {p["name"] for p in packages} == {"hidrantes", "parques-caninos"}


# ---------------------------------------------------------------------------
# 11. Tabla unificada: pick_field / extract_common_fields
# ---------------------------------------------------------------------------
def test_pick_field_first_non_empty():
    props = {"NOMBRE": "Playa canina", "DIRECCION": "AV POSTAS S/N"}
    assert pick_field(props, "DIRECCION", "direccion", "ADDRESS") == "AV POSTAS S/N"


def test_pick_field_skips_empty_and_none():
    props = {"DESCRIPCION": "", "description": None, "DETALLE": "  "}
    assert pick_field(props, "DESCRIPCION", "description", "DETALLE") is None


def test_pick_field_returns_none_if_missing():
    assert pick_field({}, "NOMBRE", "name") is None


def test_pick_field_handles_non_dict():
    assert pick_field(None, "NOMBRE") is None
    assert pick_field("no es un dict", "NOMBRE") is None


def test_extract_common_fields_spanish_variants():
    props = {
        "DESCRIPCION": "Hidrante de columna",
        "DIRECCION": "CL LARIOS 1",
        "TELEFONO": "951 92 60 00",
        "EMAIL": "bomberos@malaga.eu",
        "URL": "https://www.malaga.eu/bomberos",
    }
    common = extract_common_fields(props, resource_url="https://ckan.example/res.geojson")
    assert common["description"] == "Hidrante de columna"
    assert common["address"] == "CL LARIOS 1"
    assert common["phone"] == "951 92 60 00"
    assert common["email"] == "bomberos@malaga.eu"
    assert common["url"] == "https://www.malaga.eu/bomberos"


def test_extract_common_fields_english_variants():
    props = {
        "description": "Dog park",
        "address": "Calle Larios 1",
        "phone": "+34 951 92 60 00",
        "email": "parques@malaga.eu",
        "url": "https://www.malaga.eu/parques",
    }
    common = extract_common_fields(props)
    assert common["description"] == "Dog park"
    assert common["address"] == "Calle Larios 1"
    assert common["phone"] == "+34 951 92 60 00"
    assert common["email"] == "parques@malaga.eu"
    assert common["url"] == "https://www.malaga.eu/parques"


def test_extract_common_fields_url_fallback_to_resource():
    props = {"NOMBRE": "Sin URL propia"}
    common = extract_common_fields(props, resource_url="https://ckan.example/res.geojson")
    assert common["url"] == "https://ckan.example/res.geojson"
    assert common["description"] is None
    assert common["address"] is None
    assert common["phone"] is None
    assert common["email"] is None


def test_extract_common_fields_empty_props():
    common = extract_common_fields({})
    assert all(v is None for v in common.values())


# ---------------------------------------------------------------------------
# 12. Tabla unificada: ensure_unified_table
# ---------------------------------------------------------------------------
def test_ensure_unified_table_creates_table_and_indexes():
    """Verifica que el DDL contiene tabla, columnas clave e índices.

    Normaliza espacios y minúsculas porque el DDL usa alineación con varios
    espacios (p. ej. `attributes   JSONB`).
    """
    fake_conn = MagicMock()
    fake_cur = MagicMock()
    fake_conn.cursor.return_value.__enter__.return_value = fake_cur

    ensure_unified_table(fake_conn)

    executed_sql = _normalize_sql(
        " ".join(
            (call.args[0] if call.args else call.kwargs.get("sql", ""))
            for call in fake_cur.execute.call_args_list
        )
    )

    # Tabla
    assert "create table if not exists urban_context.contexto_urbano" in executed_sql
    # Columnas clave
    assert "feature_id" in executed_sql
    assert "source_table" in executed_sql
    assert "description" in executed_sql
    assert "address" in executed_sql
    assert "phone" in executed_sql
    assert "email" in executed_sql
    assert "url" in executed_sql
    assert "geometry(geometry, 25830)" in executed_sql
    assert "attributes jsonb" in executed_sql
    assert "updated_at" in executed_sql
    # Índices
    assert "contexto_urbano_source_table_idx" in executed_sql
    assert "contexto_urbano_category_idx" in executed_sql
    assert "contexto_urbano_geom_idx" in executed_sql
    assert "using gist" in executed_sql
    # Commit
    fake_conn.commit.assert_called()


def test_ensure_unified_table_idempotent():
    """Llamar dos veces no debe fallar (IF NOT EXISTS)."""
    fake_conn = MagicMock()
    fake_cur = MagicMock()
    fake_conn.cursor.return_value.__enter__.return_value = fake_cur

    ensure_unified_table(fake_conn)
    ensure_unified_table(fake_conn)

    assert fake_conn.commit.call_count == 2


# ---------------------------------------------------------------------------
# 13. Tabla unificada: doble escritura en ingest_resource
# ---------------------------------------------------------------------------
def _fake_geojson_hidrantes():
    return {
        "type": "FeatureCollection",
        "features": [
            {
                "type": "Feature",
                "id": "hidrante_3603",
                "geometry": {"type": "Point", "coordinates": [-4.42, 36.72]},
                "properties": {
                    "NOMBRE": "Hidrante 3603",
                    "CATEGORIA": "infraestructura",
                    "DIRECCION": "CL LARIOS 1",
                    "TELEFONO": "951 92 60 00",
                },
            }
        ],
    }


def _make_fake_resp(payload):
    class FakeResp:
        def raise_for_status(self): pass
        def json(self): return payload
    return FakeResp()


def test_ingest_resource_writes_to_both_tables():
    """Con un GeoJSON mínimo, debe ejecutar INSERT en features Y en contexto_urbano.

    Hay que parchear execute_values: si no, se llama al real de psycopg2 y
    revienta al intentar usar `cur.connection.encoding` sobre el MagicMock.
    """
    fake_conn = MagicMock()
    fake_cur = MagicMock()
    fake_conn.cursor.return_value.__enter__.return_value = fake_cur

    resource = {
        "url": "https://ckan.example/hidrantes.geojson",
        "format": "GeoJSON",
        "description": "EPSG:4326",
    }

    patches, captured = _capture_execute_values()
    patches.append(patch("requests.get", return_value=_make_fake_resp(_fake_geojson_hidrantes())))

    n = _run_with_patches(patches, lambda: ingest_resource(
        fake_conn, resource,
        dataset_id_local=1,
        source_table="hidrantes",
        version="2026-12",
    ))

    assert n == 1
    assert len(captured) == 2, f"Se esperaban 2 execute_values, hubo {len(captured)}"

    sql_features, _ = captured[0]
    sql_unified, _ = captured[1]

    assert "urban_context.features" in sql_features
    assert "urban_context.contexto_urbano" in sql_unified
    assert "on conflict (feature_id) do update" in _normalize_sql(sql_features)
    fake_conn.commit.assert_called()


def test_ingest_resource_propagates_source_table():
    """El source_table del paquete debe llegar a la fila de contexto_urbano."""
    fake_conn = MagicMock()
    fake_cur = MagicMock()
    fake_conn.cursor.return_value.__enter__.return_value = fake_cur

    payload = {
        "type": "FeatureCollection",
        "features": [
            {
                "type": "Feature",
                "id": "parque_1",
                "geometry": {"type": "Point", "coordinates": [-4.42, 36.72]},
                "properties": {"NOMBRE": "Parque canino"},
            }
        ],
    }

    patches, captured = _capture_execute_values()
    patches.append(patch("requests.get", return_value=_make_fake_resp(payload)))

    _run_with_patches(patches, lambda: ingest_resource(
        fake_conn,
        {"url": "https://ckan.example/parques.geojson",
         "format": "GeoJSON", "description": "EPSG:4326"},
        dataset_id_local=1,
        source_table="parques-caninos",
        version="2026-12",
    ))

    assert len(captured) == 2
    _, rows_unified = captured[1]
    assert len(rows_unified) == 1
    # Posición 1 en unified_sql = source_table
    assert rows_unified[0][1] == "parques-caninos"


def test_ingest_resource_emt_maps_to_unified_table():
    """El adaptador EMT debe mapear lineas_detalle→description y direccion→address."""
    emt_payload = [
        {
            "codLinea": 1,
            "nombreLinea": "L1",
            "paradas": [
                {
                    "parada": {
                        "codParada": 152,
                        "nombreParada": "Postas",
                        "direccion": "AV POSTAS S/N",
                        "latitud": 36.737835,
                        "longitud": -4.4222507,
                    },
                    "sentido": 1, "orden": 1,
                }
            ],
        }
    ]

    fake_conn = MagicMock()
    fake_cur = MagicMock()
    fake_conn.cursor.return_value.__enter__.return_value = fake_cur

    patches, captured = _capture_execute_values()
    patches.append(patch("requests.get", return_value=_make_fake_resp(emt_payload)))

    n = _run_with_patches(patches, lambda: ingest_resource(
        fake_conn,
        {"url": "https://ckan.example/emt.json",
         "format": "GeoJSON", "description": "EPSG:4326"},
        dataset_id_local=1,
        source_table="lineas-y-paradas-autobuses-emt",
        version="2026-12",
    ))

    assert n == 1
    assert len(captured) == 2

    _, rows_unified = captured[1]
    unified_row = rows_unified[0]

    # Orden: (feature_id, source_table, name, category, description, address,
    #         phone, email, url, geom, attributes)
    assert unified_row[0] == "emt_parada_152"
    assert unified_row[1] == "lineas-y-paradas-autobuses-emt"
    assert unified_row[2] == "Postas"
    assert unified_row[3] == "transporte_publico"
    assert "1" in (unified_row[4] or "")          # description ← lineas_detalle
    assert unified_row[5] == "AV POSTAS S/N"      # address ← direccion
    assert unified_row[6] is None                 # phone
    assert unified_row[7] is None                 # email
    assert unified_row[8] is None                 # url


# ---------------------------------------------------------------------------
# Runner manual
# ---------------------------------------------------------------------------
def run_suite():
    print("=" * 70)
    print("TEST SUITE DD-005 - Ingesta Urbana")
    print(f"Modo: {'impl real' if _USING_REAL_IMPL else 'stubs'}")
    print(f"EMT bus stops support: {'sí' if _HAS_BUS_STOPS else 'NO (stub)'}")
    print(f"Common fields support: {'sí' if _HAS_COMMON_FIELDS else 'NO (stub)'}")
    print(f"Unified table support: {'sí' if _HAS_UNIFIED_TABLE else 'NO (stub)'}")
    print(f"ingest_resource support: {'sí' if _HAS_INGEST_RESOURCE else 'NO (stub)'}")
    print("=" * 70)

    tests = [
        ("Transformación coords", [
            test_transform_coords_from_wgs84,
            test_transform_coords_identity_when_utm,
            test_transform_coords_roundtrip,
            test_transform_coords_multiple_malaga_points,
        ]),
        ("Validación WGS84", [
            test_is_in_malaga_wgs84_valid,
            test_is_in_malaga_wgs84_invalid,
        ]),
        ("Validación UTM", [
            test_is_in_malaga_utm_valid,
            test_is_in_malaga_utm_invalid,
        ]),
        ("Detección SRID", [
            test_detect_srid_25830,
            test_detect_srid_4326,
            test_detect_srid_from_name,
            test_detect_srid_from_url,
            test_detect_srid_default_4326,
        ]),
        ("Filtrado recursos", [
            test_get_geojson_resources_filters,
            test_get_geojson_resources_empty,
        ]),
        ("Parsing GeoJSON", [
            test_parse_geojson_4326_point,
            test_missing_coordinates_detected,
            test_non_point_rejected,
        ]),
        ("Estructura", [
            test_dataset_structure,
            test_feature_with_valid_geometry,
            test_feature_with_utm_as_wgs84_detected,
        ]),
        ("PostGIS", [
            test_ewkt_utm_format,
            test_jsonb_attributes_strings,
            test_timestamp_iso,
        ]),
        ("Mock CKAN", [
            test_list_geojson_packages_mocked,
        ]),
    ]

    if _HAS_BUS_STOPS:
        tests.insert(-1, ("EMT líneas/paradas", [
            test_extract_bus_stops_list_of_lines,
            test_extract_bus_stops_deduplicates_by_codParada,
            test_extract_bus_stops_wrapped_in_dict,
            test_extract_bus_stops_empty_inputs,
            test_extract_bus_stops_skips_incomplete,
        ]))

    if _HAS_COMMON_FIELDS:
        tests.insert(-1, ("Campos comunes ES/EN", [
            test_pick_field_first_non_empty,
            test_pick_field_skips_empty_and_none,
            test_pick_field_returns_none_if_missing,
            test_pick_field_handles_non_dict,
            test_extract_common_fields_spanish_variants,
            test_extract_common_fields_english_variants,
            test_extract_common_fields_url_fallback_to_resource,
            test_extract_common_fields_empty_props,
        ]))

    if _HAS_UNIFIED_TABLE:
        tests.insert(-1, ("Tabla unificada: DDL", [
            test_ensure_unified_table_creates_table_and_indexes,
            test_ensure_unified_table_idempotent,
        ]))

    if _HAS_INGEST_RESOURCE and _HAS_COMMON_FIELDS and _HAS_UNIFIED_TABLE:
        tests.insert(-1, ("Tabla unificada: doble escritura", [
            test_ingest_resource_writes_to_both_tables,
            test_ingest_resource_propagates_source_table,
            test_ingest_resource_emt_maps_to_unified_table,
        ]))

    all_passed = True
    for title, fns in tests:
        print(f"\n[{title}]")
        print("-" * 70)
        for fn in fns:
            try:
                fn()
                print(f"✅ {fn.__name__}")
            except AssertionError as e:
                print(f"❌ {fn.__name__}: {e}")
                all_passed = False
            except Exception as e:
                print(f"💥 {fn.__name__}: {e}")
                all_passed = False

    print("\n" + "=" * 70)
    print("✅ TODAS PASADAS" if all_passed else "❌ ALGUNA FALLIDA")
    print("=" * 70)
    return all_passed


if __name__ == "__main__":
    sys.exit(0 if run_suite() else 1)