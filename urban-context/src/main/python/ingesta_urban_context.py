#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
Ingesta automática de todos los GeoJSON de puntos del portal de
Datos Abiertos del Ayuntamiento de Málaga (API CKAN).

Soporta dos formatos:
  - FeatureCollection GeoJSON estándar (hidrantes, parques-caninos, etc.)
  - JSON de líneas/paradas de bus EMT (estructura con `paradas[]` anidadas).

Flujo:
  1. Descubre todos los paquetes con recursos GeoJSON mediante package_search.
  2. Para cada recurso:
     - Si es FeatureCollection: procesa features Point con geometry.
     - Si es EMT (líneas/paradas): extrae paradas deduplicadas por codParada.
  3. Transforma a EPSG:25830 (si aplica) y valida dentro de Málaga.
  4. Inserta/actualiza en dos tablas:
     - urban_context.features   (modelo detallado, una fila por feature)
     - urban_context.contexto_urbano (tabla UNIFICADA de consulta)
  5. Marca como RETIRED las features que ya no aparecen en la fuente
     (solo si TODOS los recursos del paquete se procesaron con éxito).
  6. Crea el registro de urban_context.datasets si no existe.
  7. Registra el resultado de cada ejecución en urban_context.ingestion_runs
     (para auditoría y alertas de antigüedad).
  8. Comprueba antigüedad de los datos y avisa (log) si supera `--max-age-days`.
"""

import argparse
import json
import logging
import os
import sys
import time
from datetime import datetime, timezone

import psycopg2
import requests
from dotenv import load_dotenv
from pathlib import Path
from psycopg2.extras import execute_values
from pyproj import Transformer

# Carga .env.context desde la raíz del módulo (urban-context/).
# `parents[3]` desde este archivo (urban-context/src/main/python/ingesta_urban_context.py)
# apunta a urban-context/. Fallback a load_dotenv() si no existe.
_ENV_CONTEXT = Path(__file__).resolve().parents[3] / ".env.context"
if _ENV_CONTEXT.exists():
    load_dotenv(dotenv_path=_ENV_CONTEXT)
else:
    load_dotenv()  # fallback: busca .env en cwd y padres

LOG = logging.getLogger(__name__)

CKAN_BASE = "https://datosabiertos.malaga.eu/api/3/action"
TARGET_EPSG = "25830"
PAGE_SIZE = 100
REQUEST_TIMEOUT = 120

# Cache del transformer (crearlo por llamada es lento)
_TRANSFORMER_4326_25830 = None

# Reintentos HTTP (backoff exponencial)
#   1er intento: inmediato
#   2º intento: espera BASE_RETRY_BACKOFF_S
#   3er intento: espera 2 * BASE_RETRY_BACKOFF_S
#   4º intento: espera 4 * BASE_RETRY_BACKOFF_S
DEFAULT_MAX_RETRIES = 3
BASE_RETRY_BACKOFF_S = 1.0
RETRY_STATUS_CODES = {429, 500, 502, 503, 504}


import urllib.parse


def _parse_db_url(url):
    """Convierte una URI postgresql://... en kwargs para psycopg2.connect.

    - Quita `channel_binding` (psycopg2 no lo entiende y falla).
    - Fuerza `sslmode=require` si no viene.
    """
    parsed = urllib.parse.urlparse(url)
    qs = urllib.parse.parse_qs(parsed.query)

    # psycopg2 no acepta channel_binding; lo descartamos
    qs.pop("channel_binding", None)

    sslmode = qs.get("sslmode", ["require"])[0]

    return {
        "host": parsed.hostname,
        "port": parsed.port or 5432,
        "dbname": parsed.path.lstrip("/"),
        "user": urllib.parse.unquote(parsed.username or ""),
        "password": urllib.parse.unquote(parsed.password or ""),
        "sslmode": sslmode,
    }


def _safe_db_label():
    """Devuelve host+dbname sin password, para el log.

    Permite saber a simple vista si la ingesta va a Neon o al postgres local.
    """
    db_url = os.getenv("DB_URL")
    if db_url:
        parsed = urllib.parse.urlparse(db_url)
        return f"{parsed.hostname}/{parsed.path.lstrip('/')}"
    return f"{os.getenv('DB_HOST', 'localhost')}/{os.getenv('DB_NAME', 'urban_context_dev')}"


def get_db_connection():
    # 1) Si hay DB_URL (URI completa), se usa y tiene prioridad
    db_url = os.getenv("DB_URL")
    if db_url:
        kwargs = _parse_db_url(db_url)
        return psycopg2.connect(**kwargs)

    # 2) Si no, comportamiento actual con variables sueltas
    return psycopg2.connect(
        host=os.getenv("DB_HOST", "localhost"),
        port=int(os.getenv("DB_PORT", "5432")),
        dbname=os.getenv("DB_NAME", "urban_context_dev"),
        user=os.getenv("DB_USER", "urban_context_user"),
        password=os.getenv("DB_PASSWORD", "urban-context-dev-1234"),
    )


def get_or_create_dataset(conn, package_id, package_title):
    """Devuelve el id local del dataset, creándolo si no existe."""
    with conn.cursor() as cur:
        cur.execute(
            """
            INSERT INTO urban_context.datasets
                (dataset_id, name, source_type, data_type, is_active, version)
            VALUES (%s, %s, 'MALAGA_OPEN_DATA', 'GeoJSON', true, '2026-12')
            ON CONFLICT (dataset_id) DO NOTHING
            """,
            (package_id, package_title or package_id),
        )
        cur.execute(
            "SELECT id FROM urban_context.datasets WHERE dataset_id = %s",
            (package_id,),
        )
        row = cur.fetchone()
        conn.commit()
        return row[0]


def ensure_unified_table(conn):
    """Crea schema, PostGIS, tablas base y tabla unificada si no existen.

    Idempotente: usa IF NOT EXISTS en todo, se puede llamar repetidamente
    sin efectos adversos.

    Pensado para bootstrapear una BD vacía (p. ej. Neon recién creada)
    sin depender de Flyway.

    Orden importante:
      1. PostGIS primero (necesario para columnas geom).
      2. Schema urban_context.
      3. Tabla datasets (base para la FK de features).
      4. Tabla features (con geom + índice GIST).
      5. Tabla contexto_urbano (unificada).
      6. ALTER TABLE para añadir `type` y `validation_status` a
         contexto_urbano si la tabla ya existía de una ingesta anterior
         (CREATE TABLE IF NOT EXISTS no añade columnas nuevas).
      7. Índices para retiro de obsoletos.
      8. Tabla ingestion_runs + índices (auditoría y alertas de antigüedad).
    """
    with conn.cursor() as cur:
        # 1. Extensión PostGIS (obligatoria para geom)
        try:
            cur.execute("CREATE EXTENSION IF NOT EXISTS postgis")
        except Exception as e:
            conn.rollback()
            msg = (
                "No se pudo crear la extensión PostGIS. "
                "En Neon: asegúrate de que el plan la soporta y que el usuario "
                "tiene permisos. Alternativa manual: conéctate con psql y ejecuta "
                "'CREATE EXTENSION IF NOT EXISTS postgis;'  "
                f"Error original: {e}"
            )
            LOG.error(msg)
            raise RuntimeError(msg) from e

        # 2. Schema
        cur.execute("CREATE SCHEMA IF NOT EXISTS urban_context")

        # 3. Tabla base datasets
        cur.execute(
            """
            CREATE TABLE IF NOT EXISTS urban_context.datasets (
                id           BIGSERIAL PRIMARY KEY,
                dataset_id   TEXT UNIQUE NOT NULL,
                name         TEXT,
                source_type  TEXT,
                data_type    TEXT,
                is_active    BOOLEAN DEFAULT true,
                version      TEXT,
                created_at   TIMESTAMPTZ DEFAULT NOW(),
                updated_at   TIMESTAMPTZ DEFAULT NOW()
            )
            """
        )

        # 4. Tabla features (con geom PostGIS EPSG:25830)
        cur.execute(
            """
            CREATE TABLE IF NOT EXISTS urban_context.features (
                id                BIGSERIAL PRIMARY KEY,
                feature_id        TEXT UNIQUE NOT NULL,
                dataset_id        BIGINT REFERENCES urban_context.datasets(id),
                name              TEXT,
                type              TEXT,
                category          TEXT,
                geom              geometry(Geometry, 25830),
                attributes        JSONB,
                source_version    TEXT,
                validation_status TEXT,
                created_at        TIMESTAMPTZ DEFAULT NOW(),
                updated_at        TIMESTAMPTZ DEFAULT NOW()
            )
            """
        )
        cur.execute(
            """
            CREATE INDEX IF NOT EXISTS features_geom_idx
                ON urban_context.features USING GIST (geom)
            """
        )

        # 5. Tabla unificada contexto_urbano
        cur.execute(
            """
            CREATE TABLE IF NOT EXISTS urban_context.contexto_urbano (
                id                BIGSERIAL PRIMARY KEY,
                feature_id        TEXT UNIQUE NOT NULL,
                source_table      TEXT NOT NULL,
                name              TEXT,
                type              TEXT,
                category          TEXT,
                description       TEXT,
                address           TEXT,
                phone             TEXT,
                email             TEXT,
                url               TEXT,
                geom              geometry(Geometry, 25830),
                attributes        JSONB,
                validation_status TEXT,
                updated_at        TIMESTAMPTZ DEFAULT NOW()
            )
            """
        )
        cur.execute(
            """
            CREATE INDEX IF NOT EXISTS contexto_urbano_source_table_idx
                ON urban_context.contexto_urbano (source_table)
            """
        )
        cur.execute(
            """
            CREATE INDEX IF NOT EXISTS contexto_urbano_category_idx
                ON urban_context.contexto_urbano (category)
            """
        )
        cur.execute(
            """
            CREATE INDEX IF NOT EXISTS contexto_urbano_geom_idx
                ON urban_context.contexto_urbano USING GIST (geom)
            """
        )

        # 6. ALTER TABLE para tablas preexistentes.
        cur.execute(
            "ALTER TABLE urban_context.contexto_urbano "
            "ADD COLUMN IF NOT EXISTS type TEXT"
        )
        cur.execute(
            "ALTER TABLE urban_context.contexto_urbano "
            "ADD COLUMN IF NOT EXISTS validation_status TEXT"
        )
        cur.execute(
            """
            CREATE INDEX IF NOT EXISTS contexto_urbano_type_idx
                ON urban_context.contexto_urbano (type)
            """
        )

        # 7. Índices para retiro de obsoletos
        cur.execute(
            """
            CREATE INDEX IF NOT EXISTS features_dataset_id_idx
                ON urban_context.features (dataset_id)
            """
        )
        cur.execute(
            """
            CREATE INDEX IF NOT EXISTS features_validation_status_idx
                ON urban_context.features (validation_status)
            """
        )
        cur.execute(
            """
            CREATE INDEX IF NOT EXISTS contexto_urbano_validation_status_idx
                ON urban_context.contexto_urbano (validation_status)
            """
        )

        # 8. Tabla de ejecuciones de ingesta (auditoría + alertas de antigüedad)
        cur.execute(
            """
            CREATE TABLE IF NOT EXISTS urban_context.ingestion_runs (
                id                   BIGSERIAL PRIMARY KEY,
                dataset_id           TEXT NOT NULL,
                resource_url         TEXT NOT NULL,
                started_at           TIMESTAMPTZ NOT NULL,
                finished_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
                duration_ms          INTEGER,
                status               TEXT NOT NULL,
                error_message        TEXT,
                features_seen        INTEGER DEFAULT 0,
                features_upserted    INTEGER DEFAULT 0,
                features_retired     INTEGER DEFAULT 0,
                features_reactivated INTEGER DEFAULT 0,
                http_attempts        INTEGER DEFAULT 0,
                source_version       TEXT
            )
            """
        )
        cur.execute(
            """
            CREATE INDEX IF NOT EXISTS ingestion_runs_dataset_id_idx
                ON urban_context.ingestion_runs (dataset_id, started_at DESC)
            """
        )
        cur.execute(
            """
            CREATE INDEX IF NOT EXISTS ingestion_runs_status_idx
                ON urban_context.ingestion_runs (status, finished_at DESC)
            """
        )

    conn.commit()


# ---------------------------------------------------------------------------
# Reintentos HTTP con backoff
# ---------------------------------------------------------------------------
def _download_json(url, max_retries=DEFAULT_MAX_RETRIES, timeout=REQUEST_TIMEOUT):
    """Descarga `url` y devuelve `(data, attempts)` con reintentos y backoff.

    Reintenta:
      - errores de red (ConnectionError, Timeout)
      - HTTP 5xx y 429

    NO reintenta:
      - HTTP 4xx (excepto 429)
      - JSON inválido tras 200 OK

    Returns:
        (data, attempts): datos parseados y número de intentos consumidos.

    Raises:
        requests.RequestException: si se agotan los reintentos.
    """
    last_exc = None
    for attempt in range(1, max_retries + 1):
        try:
            resp = requests.get(url, timeout=timeout)
            if resp.status_code in RETRY_STATUS_CODES:
                raise requests.HTTPError(
                    f"HTTP {resp.status_code} (reintentable)", response=resp
                )
            resp.raise_for_status()
            data = resp.json()
            return data, attempt
        except requests.HTTPError as e:
            status = getattr(e.response, "status_code", None)
            if status is not None and status not in RETRY_STATUS_CODES:
                raise
            last_exc = e
        except (requests.ConnectionError, requests.Timeout) as e:
            last_exc = e
        except ValueError:
            raise

        if attempt < max_retries:
            wait_s = BASE_RETRY_BACKOFF_S * (2 ** (attempt - 1))
            LOG.warning(
                "    intento %d/%d falló (%s); reintentando en %.1fs",
                attempt, max_retries, last_exc, wait_s,
            )
            time.sleep(wait_s)

    LOG.error("    agotados %d reintentos para %s: %s", max_retries, url, last_exc)
    if last_exc is not None:
        raise last_exc
    raise requests.RequestException(f"agotados {max_retries} reintentos para {url}")


# ---------------------------------------------------------------------------
# Extracción de campos comunes (para la tabla unificada)
# ---------------------------------------------------------------------------
def pick_field(props, *keys):
    """Devuelve el primer valor no vacío encontrado en `props` para esas keys."""
    if not isinstance(props, dict):
        return None
    for k in keys:
        if k in props:
            v = props[k]
            if v is not None and str(v).strip() != "":
                return str(v)
    return None


def extract_common_fields(props, resource_url=None):
    """Extrae los campos comunes a partir de un dict de propiedades GeoJSON.

    Prueba variantes en español e inglés porque cada conjunto del portal
    municipal usa nomenclaturas distintas (NOMBRE, TOOLTIP, name, etc.).
    """
    return {
        "description": pick_field(
            props,
            "DESCRIPCION", "descripcion", "DESCRIPTION", "description",
            "DETALLE", "detalle", "OBSERVACIONES", "observaciones",
        ),
        "address": pick_field(
            props,
            "DIRECCION", "direccion", "ADDRESS", "address",
            "DOMICILIO", "domicilio", "VIA", "via", "CALLE", "calle",
        ),
        "phone": pick_field(
            props, "TELEFONO", "telefono", "PHONE", "phone", "TFNO", "tlf"
        ),
        "email": pick_field(
            props, "EMAIL", "email", "CORREO", "correo", "MAIL", "mail"
        ),
        "url": pick_field(
            props, "URL", "url", "WEB", "web", "ENLACE", "enlace"
        ) or resource_url,
    }


# ---------------------------------------------------------------------------
# CKAN
# ---------------------------------------------------------------------------
def list_geojson_packages():
    """Devuelve todos los paquetes que tienen al menos un recurso GeoJSON."""
    packages = []
    start = 0
    while True:
        resp = requests.get(
            f"{CKAN_BASE}/package_search",
            params={"fq": "res_format:GeoJSON", "rows": PAGE_SIZE, "start": start},
            timeout=30,
        )
        resp.raise_for_status()
        payload = resp.json()
        if not payload.get("success"):
            raise RuntimeError(f"CKAN error: {payload.get('error')}")

        result = payload["result"]
        batch = result.get("results", [])
        packages.extend(batch)

        total = result.get("count", 0)
        start += len(batch)
        LOG.info("Descubiertos %d/%d paquetes con GeoJSON", len(packages), total)
        if start >= total or not batch:
            break
        time.sleep(0.2)
    return packages


def get_geojson_resources(package):
    """Filtra los recursos de un paquete que sean GeoJSON (case-insensitive)."""
    out = []
    for res in package.get("resources", []):
        fmt = (res.get("format") or "").upper()
        if fmt == "GEOJSON":
            out.append(res)
    return out


def detect_srid(resource):
    """Detecta el SRID del recurso a partir de su descripción/nombre/url."""
    haystack = " ".join([
        resource.get("description") or "",
        resource.get("name") or "",
        resource.get("url") or "",
    ]).lower()
    if "25830" in haystack:
        return 25830
    if "4326" in haystack:
        return 4326
    return 4326


# ---------------------------------------------------------------------------
# Transformación de coordenadas
# ---------------------------------------------------------------------------
def transform_coords(lon, lat, srid=4326):
    """Devuelve (easting, northing) en EPSG:25830."""
    global _TRANSFORMER_4326_25830
    if srid == 25830:
        return lon, lat
    if _TRANSFORMER_4326_25830 is None:
        _TRANSFORMER_4326_25830 = Transformer.from_crs(
            "EPSG:4326", "EPSG:25830", always_xy=True
        )
    return _TRANSFORMER_4326_25830.transform(lon, lat)


def is_in_malaga_wgs84(lat, lon):
    """Coordenada WGS84 dentro de la provincia de Málaga."""
    return 36.20 <= lat <= 37.10 and -5.30 <= lon <= -3.80


def is_in_malaga_utm(east, north):
    """Coordenada UTM (EPSG:25830) dentro de la provincia de Málaga."""
    return 290000 <= east <= 440000 and 4020000 <= north <= 4115000


# ---------------------------------------------------------------------------
# Adaptador para líneas/paradas de autobús EMT
# ---------------------------------------------------------------------------
def extract_bus_stops(data):
    """Extrae paradas únicas del JSON de líneas de autobús de la EMT.

    Soporta:
      - Lista raíz:          [ {codLinea, paradas: [...]}, ... ]
      - Dict con "lineas":   { "lineas": [ {codLinea, paradas: [...]}, ... ] }
      - Línea única raíz:    { codLinea: ..., paradas: [...] }

    Deduplica por `codParada` (identificador de la parada física). Para cada
    parada agrega las líneas que la sirven con su sentido y orden.

    Retorna lista de dicts con keys:
      feature_id, name, type, category, lat, lon, attributes (todos strings)
    """
    if isinstance(data, list):
        lineas = data
    elif isinstance(data, dict) and "lineas" in data and isinstance(data["lineas"], list):
        lineas = data["lineas"]
    elif isinstance(data, dict) and "paradas" in data:
        lineas = [data]
    else:
        return []

    stops = {}

    for linea in lineas:
        if not isinstance(linea, dict):
            continue
        cod_linea = linea.get("codLinea")
        nombre_linea = (linea.get("nombreLinea") or "").strip()

        paradas = linea.get("paradas") or []
        if not isinstance(paradas, list):
            continue

        for parada_wrapper in paradas:
            if not isinstance(parada_wrapper, dict):
                continue
            parada = parada_wrapper.get("parada") or {}
            if not isinstance(parada, dict):
                continue

            cod_parada = parada.get("codParada")
            lat = parada.get("latitud")
            lon = parada.get("longitud")

            if cod_parada is None or lat is None or lon is None:
                continue

            try:
                lat_f = float(lat)
                lon_f = float(lon)
            except (TypeError, ValueError):
                continue

            key = str(cod_parada)
            if key not in stops:
                stops[key] = {
                    "feature_id": f"emt_parada_{cod_parada}",
                    "name": (parada.get("nombreParada") or f"Parada {cod_parada}").strip(),
                    "type": "parada_bus",
                    "category": "transporte_publico",
                    "lat": lat_f,
                    "lon": lon_f,
                    "_detalles": [],
                    "direccion": (parada.get("direccion") or "").strip(),
                }

            if cod_linea is not None:
                stops[key]["_detalles"].append({
                    "codLinea": str(cod_linea),
                    "nombreLinea": nombre_linea,
                    "sentido": parada_wrapper.get("sentido"),
                    "orden": parada_wrapper.get("orden"),
                })

    result = []
    for key, s in stops.items():
        detalles = s["_detalles"]
        codigos = sorted({d["codLinea"] for d in detalles}, key=lambda x: (len(x), x))

        nombres = []
        for d in sorted(detalles,
                        key=lambda x: (x["codLinea"], x["sentido"] or 0, x["orden"] or 0)):
            cod = d["codLinea"]
            sentido = d["sentido"] if d["sentido"] is not None else "?"
            orden = d["orden"] if d["orden"] is not None else "?"
            nombre = d["nombreLinea"] or "(sin nombre)"
            nombres.append(f"{cod} (s{sentido}/o{orden}): {nombre}")

        result.append({
            "feature_id": s["feature_id"],
            "name": s["name"],
            "type": s["type"],
            "category": s["category"],
            "lat": s["lat"],
            "lon": s["lon"],
            "attributes": {
                "codParada": key,
                "direccion": s["direccion"],
                "lineas_codigos": ",".join(codigos),
                "num_lineas": str(len(codigos)),
                "lineas_detalle": " | ".join(nombres),
            },
        })
    return result


# ---------------------------------------------------------------------------
# Ingesta de un recurso
# ---------------------------------------------------------------------------
def ingest_resource(conn, resource, dataset_id_local, source_table, version,
                    max_retries=DEFAULT_MAX_RETRIES):
    """Descarga, transforma e inserta un recurso (GeoJSON o EMT).

    Usa `_download_json` con reintentos + backoff.

    Retorna (n_features_insertadas, seen_fids, http_attempts).
    """
    url = resource["url"]
    srid = detect_srid(resource)
    LOG.info("Descargando %s (SRID detectado: %d)", url, srid)

    data, attempts = _download_json(url, max_retries=max_retries)
    LOG.info("  descargado en %d intento(s)", attempts)

    rows = []
    unified_rows = []

    # --- Caso 1: FeatureCollection GeoJSON estándar ---
    if isinstance(data, dict) and isinstance(data.get("features"), list):
        features = data["features"]
        LOG.info("  formato GeoJSON estándar, features: %d", len(features))

        for feat in features:
            if not isinstance(feat, dict):
                continue
            geom = feat.get("geometry")
            if not isinstance(geom, dict) or geom.get("type") != "Point":
                continue
            coords = geom.get("coordinates") or []
            if len(coords) < 2:
                continue

            lon, lat = coords[0], coords[1]
            east, north = transform_coords(lon, lat, srid)

            if srid == 25830:
                if not is_in_malaga_utm(east, north):
                    continue
            else:
                if not is_in_malaga_wgs84(lat, lon):
                    continue

            props = feat.get("properties") or {}
            fid = str(
                feat.get("id")
                or props.get("FID")
                or props.get("NUMHIDRANTE")
                or props.get("id")
                or f"fid_{len(rows)}"
            )
            name = (
                props.get("NOMBRE")
                or props.get("TOOLTIP")
                or props.get("name")
                or f"Elemento {fid}"
            )
            tipo = props.get("TIPO") or props.get("type") or "general"
            categoria = props.get("CATEGORIA") or props.get("category") or "general"

            ewkt = f"SRID={TARGET_EPSG};POINT({east} {north})"
            attrs_json = json.dumps(props, ensure_ascii=False)

            rows.append((
                fid, dataset_id_local, name, tipo, categoria,
                ewkt, attrs_json, version, "ACCEPTED",
            ))

            common = extract_common_fields(props, resource_url=url)
            unified_rows.append((
                fid, source_table, name, tipo, categoria,
                common["description"], common["address"],
                common["phone"], common["email"], common["url"],
                ewkt, attrs_json, "ACCEPTED",
            ))

    # --- Caso 2: JSON de líneas/paradas EMT ---
    else:
        stops = extract_bus_stops(data)
        if not stops:
            LOG.warning("Recurso %s: formato no reconocido (ni FeatureCollection ni EMT)", url)
            return 0, set(), attempts
        LOG.info("  formato EMT líneas/paradas, paradas únicas: %d", len(stops))

        for stop in stops:
            lat, lon = stop["lat"], stop["lon"]
            if not is_in_malaga_wgs84(lat, lon):
                continue
            east, north = transform_coords(lon, lat, srid=4326)

            ewkt = f"SRID={TARGET_EPSG};POINT({east} {north})"
            attrs_json = json.dumps(stop["attributes"], ensure_ascii=False)

            rows.append((
                stop["feature_id"], dataset_id_local, stop["name"],
                stop["type"], stop["category"],
                ewkt, attrs_json, version, "ACCEPTED",
            ))

            attrs = stop["attributes"]
            unified_rows.append((
                stop["feature_id"], source_table, stop["name"],
                stop["type"], stop["category"],
                attrs.get("lineas_detalle"),
                attrs.get("direccion"),
                None, None, None,
                ewkt, attrs_json, "ACCEPTED",
            ))

    if not rows:
        LOG.info("  sin features válidas en este recurso")
        return 0, set(), attempts

    features_sql = """
        INSERT INTO urban_context.features
            (feature_id, dataset_id, name, type, category, geom,
             attributes, source_version, validation_status)
        VALUES %s
        ON CONFLICT (feature_id) DO UPDATE SET
            name = EXCLUDED.name,
            type = EXCLUDED.type,
            category = EXCLUDED.category,
            geom = EXCLUDED.geom,
            attributes = EXCLUDED.attributes,
            source_version = EXCLUDED.source_version,
            updated_at = NOW()
    """
    with conn.cursor() as cur:
        execute_values(cur, features_sql, rows)

    unified_sql = """
        INSERT INTO urban_context.contexto_urbano
            (feature_id, source_table, name, type, category, description,
             address, phone, email, url, geom, attributes, validation_status)
        VALUES %s
        ON CONFLICT (feature_id) DO UPDATE SET
            source_table      = EXCLUDED.source_table,
            name              = EXCLUDED.name,
            type              = EXCLUDED.type,
            category          = EXCLUDED.category,
            description       = EXCLUDED.description,
            address           = EXCLUDED.address,
            phone             = EXCLUDED.phone,
            email             = EXCLUDED.email,
            url               = EXCLUDED.url,
            geom              = EXCLUDED.geom,
            attributes        = EXCLUDED.attributes,
            validation_status = EXCLUDED.validation_status,
            updated_at        = NOW()
    """
    with conn.cursor() as cur:
        execute_values(cur, unified_sql, unified_rows)

    conn.commit()
    LOG.info("  features: %d | contexto_urbano: %d", len(rows), len(unified_rows))

    seen_fids = {row[0] for row in rows}
    return len(rows), seen_fids, attempts


# ---------------------------------------------------------------------------
# Retirada de features obsoletas
# ---------------------------------------------------------------------------
def retire_missing_features(conn, dataset_id_local, source_table, seen_fids):
    """Marca como RETIRED las features que ya no aparecen en la fuente."""
    empty = {
        "retired_features": 0,
        "retired_unified": 0,
        "reactivated_features": 0,
        "reactivated_unified": 0,
    }
    if not seen_fids:
        return empty

    seen_list = list(seen_fids)

    with conn.cursor() as cur:
        cur.execute(
            """
            UPDATE urban_context.features
            SET validation_status = 'ACCEPTED',
                updated_at = NOW()
            WHERE dataset_id = %s
              AND feature_id = ANY(%s)
              AND validation_status IS DISTINCT FROM 'ACCEPTED'
            """,
            (dataset_id_local, seen_list),
        )
        reactivated_features = cur.rowcount

        cur.execute(
            """
            UPDATE urban_context.contexto_urbano
            SET validation_status = 'ACCEPTED',
                updated_at = NOW()
            WHERE source_table = %s
              AND feature_id = ANY(%s)
              AND validation_status IS DISTINCT FROM 'ACCEPTED'
            """,
            (source_table, seen_list),
        )
        reactivated_unified = cur.rowcount

        cur.execute(
            """
            UPDATE urban_context.features
            SET validation_status = 'RETIRED',
                updated_at = NOW()
            WHERE dataset_id = %s
              AND feature_id <> ALL(%s)
              AND validation_status IS DISTINCT FROM 'RETIRED'
            """,
            (dataset_id_local, seen_list),
        )
        retired_features = cur.rowcount

        cur.execute(
            """
            UPDATE urban_context.contexto_urbano
            SET validation_status = 'RETIRED',
                updated_at = NOW()
            WHERE source_table = %s
              AND feature_id <> ALL(%s)
              AND validation_status IS DISTINCT FROM 'RETIRED'
            """,
            (source_table, seen_list),
        )
        retired_unified = cur.rowcount

    conn.commit()
    return {
        "retired_features": retired_features,
        "retired_unified": retired_unified,
        "reactivated_features": reactivated_features,
        "reactivated_unified": reactivated_unified,
    }


# ---------------------------------------------------------------------------
# Registro de ejecuciones
# ---------------------------------------------------------------------------
def record_ingestion_run(
    conn,
    dataset_id,
    resource_url,
    started_at,
    finished_at,
    status,
    error_message=None,
    features_seen=0,
    features_upserted=0,
    features_retired=0,
    features_reactivated=0,
    http_attempts=0,
    source_version=None,
):
    """Inserta una fila en urban_context.ingestion_runs.

    `status` ∈ {'SUCCESS', 'FAILED'}.
    """
    duration_ms = int((finished_at - started_at).total_seconds() * 1000)
    with conn.cursor() as cur:
        cur.execute(
            """
            INSERT INTO urban_context.ingestion_runs
                (dataset_id, resource_url, started_at, finished_at, duration_ms,
                 status, error_message, features_seen, features_upserted,
                 features_retired, features_reactivated, http_attempts,
                 source_version)
            VALUES (%s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s)
            """,
            (
                dataset_id, resource_url, started_at, finished_at, duration_ms,
                status, error_message, features_seen, features_upserted,
                features_retired, features_reactivated, http_attempts,
                source_version,
            ),
        )
    conn.commit()


# ---------------------------------------------------------------------------
# Alertas de antigüedad
# ---------------------------------------------------------------------------
def check_stale_datasets(conn, max_age_days=7, raise_on_stale=False):
    """Devuelve datasets cuyo último SUCCESS supera `max_age_days`.

    Si `raise_on_stale=True`, lanza RuntimeError si hay obsoletos.
    """
    with conn.cursor() as cur:
        cur.execute(
            """
            WITH last_success AS (
                SELECT dataset_id, MAX(finished_at) AS last_success_at
                FROM urban_context.ingestion_runs
                WHERE status = 'SUCCESS'
                GROUP BY dataset_id
            ),
            last_attempt AS (
                SELECT DISTINCT ON (dataset_id)
                    dataset_id, finished_at AS last_attempt_at,
                    status AS last_status, error_message AS last_error
                FROM urban_context.ingestion_runs
                ORDER BY dataset_id, finished_at DESC
            )
            SELECT
                a.dataset_id,
                s.last_success_at,
                a.last_attempt_at,
                a.last_status,
                a.last_error,
                EXTRACT(EPOCH FROM (NOW() - COALESCE(s.last_success_at, '1970-01-01'::timestamptz))) / 3600 AS age_hours
            FROM last_attempt a
            LEFT JOIN last_success s ON s.dataset_id = a.dataset_id
            WHERE COALESCE(s.last_success_at, '1970-01-01'::timestamptz)
                  < NOW() - (%s || ' days')::interval
            ORDER BY s.last_success_at NULLS FIRST
            """,
            (max_age_days,),
        )
        rows = cur.fetchall()

    stale = []
    for r in rows:
        stale.append({
            "dataset_id": r[0],
            "last_success_at": r[1],
            "last_attempt_at": r[2],
            "last_status": r[3],
            "last_error": r[4],
            "age_hours": float(r[5]) if r[5] is not None else None,
        })

    if stale:
        LOG.warning(
            "  %d dataset(s) con datos de más de %d día(s):",
            len(stale), max_age_days,
        )
        for s in stale:
            LOG.warning(
                "    - %s (último SUCCESS: %s, último intento: %s [%s])",
                s["dataset_id"], s["last_success_at"],
                s["last_attempt_at"], s["last_status"],
            )
    else:
        LOG.info("  todos los datasets tienen datos recientes (<= %d días)", max_age_days)

    if raise_on_stale and stale:
        raise RuntimeError(
            f"{len(stale)} dataset(s) obsoletos (> {max_age_days} días): "
            + ", ".join(s["dataset_id"] for s in stale)
        )
    return stale


# ---------------------------------------------------------------------------
# Ingesta global
# ---------------------------------------------------------------------------
def ingest_all(package_filter=None, max_packages=None, do_retire=True,
               max_retries=DEFAULT_MAX_RETRIES, max_age_days=7):
    packages = list_geojson_packages()
    if package_filter:
        packages = [p for p in packages if p.get("name") == package_filter]
    if max_packages is not None:
        packages = packages[:max_packages]

    LOG.info("Paquetes a procesar: %d", len(packages))
    LOG.info("BD destino: %s", _safe_db_label())
    LOG.info("Retirada de obsoletos: %s", "sí" if do_retire else "NO")
    LOG.info("Reintentos HTTP: %d", max_retries)

    total_features = 0
    total_retired = 0
    total_reactivated = 0
    total_failed = 0

    with get_db_connection() as conn:
        ensure_unified_table(conn)

        for pkg in packages:
            pkg_id = pkg.get("name")
            pkg_title = pkg.get("title", pkg_id)
            LOG.info("=== Paquete: %s (%s) ===", pkg_id, pkg_title)

            dataset_id_local = get_or_create_dataset(conn, pkg_id, pkg_title)

            resources = get_geojson_resources(pkg)
            LOG.info("  recursos GeoJSON: %d", len(resources))

            if not resources:
                LOG.info("  sin recursos GeoJSON; nada que procesar")
                continue

            seen_fids = set()
            all_succeeded = True
            package_retired = 0
            package_reactivated = 0

            for res in resources:
                res_url = res.get("url") or "<sin-url>"
                started_at = datetime.now(timezone.utc)

                try:
                    n, fids, attempts = ingest_resource(
                        conn, res, dataset_id_local, pkg_id, "2026-12",
                        max_retries=max_retries,
                    )
                    total_features += n
                    seen_fids.update(fids)

                    finished_at = datetime.now(timezone.utc)
                    record_ingestion_run(
                        conn,
                        dataset_id=pkg_id,
                        resource_url=res_url,
                        started_at=started_at,
                        finished_at=finished_at,
                        status="SUCCESS",
                        features_seen=len(fids),
                        features_upserted=n,
                        http_attempts=attempts,
                        source_version="2026-12",
                    )

                except Exception as e:
                    all_succeeded = False
                    total_failed += 1
                    finished_at = datetime.now(timezone.utc)
                    LOG.error("  fallo en recurso %s: %s", res_url, e)

                    try:
                        record_ingestion_run(
                            conn,
                            dataset_id=pkg_id,
                            resource_url=res_url,
                            started_at=started_at,
                            finished_at=finished_at,
                            status="FAILED",
                            error_message=str(e)[:2000],
                            source_version="2026-12",
                        )
                    except Exception as rec_err:
                        LOG.error("  fallo al registrar el fallo: %s", rec_err)
                        try:
                            conn.rollback()
                            record_ingestion_run(
                                conn,
                                dataset_id=pkg_id,
                                resource_url=res_url,
                                started_at=started_at,
                                finished_at=finished_at,
                                status="FAILED",
                                error_message=str(e)[:2000],
                                source_version="2026-12",
                            )
                        except Exception as rec_err2:
                            LOG.error("  fallo incluso tras rollback: %s", rec_err2)

            if not do_retire:
                continue

            if not all_succeeded:
                LOG.info(
                    "  algún recurso del paquete %s falló; "
                    "no se retira nada (se mantiene la versión vigente)",
                    pkg_id,
                )
                continue

            if not seen_fids:
                LOG.warning(
                    "  paquete %s sin features en esta ingesta; "
                    "no se retira nada (posible glitch o dataset solo-polígonos)",
                    pkg_id,
                )
                continue

            try:
                result = retire_missing_features(
                    conn, dataset_id_local, pkg_id, seen_fids
                )
                package_retired = result["retired_features"]
                package_reactivated = result["reactivated_features"]
                total_retired += package_retired
                total_reactivated += package_reactivated
                LOG.info(
                    "  retiro: %d RETIRED, %d REACTIVATED (features) | "
                    "%d RETIRED, %d REACTIVATED (contexto_urbano)",
                    result["retired_features"],
                    result["reactivated_features"],
                    result["retired_unified"],
                    result["reactivated_unified"],
                )
            except Exception as e:
                LOG.error("  fallo al retirar obsoletos de %s: %s", pkg_id, e)

        LOG.info("Comprobando antigüedad de datos (umbral: %d días)...", max_age_days)
        try:
            check_stale_datasets(conn, max_age_days=max_age_days)
        except Exception as e:
            LOG.error("fallo en check_stale_datasets: %s", e)

    LOG.info(
        "Ingesta completada. Total features: %d | RETIRED: %d | REACTIVATED: %d | FAILED resources: %d",
        total_features, total_retired, total_reactivated, total_failed,
    )
    return total_features


# ---------------------------------------------------------------------------
# Main
# ---------------------------------------------------------------------------
def main():
    parser = argparse.ArgumentParser(
        description="Ingesta automática de todos los GeoJSON de puntos de Datos Abiertos Málaga."
    )
    parser.add_argument("--package", default=None,
                        help="Si se indica, procesa solo este paquete CKAN (por nombre).")
    parser.add_argument("--max-packages", type=int, default=None,
                        help="Limita el número de paquetes a procesar (útil para pruebas).")
    parser.add_argument("--version", default="2026-12")
    parser.add_argument("--no-retire", action="store_true",
                        help="No retirar features obsoletas (solo upsert).")
    parser.add_argument("--max-retries", type=int, default=DEFAULT_MAX_RETRIES,
                        help="Reintentos HTTP antes de fallar (default: 3).")
    parser.add_argument("--max-age-days", type=int, default=7,
                        help="Umbral de antigüedad para alertas (default: 7).")
    args = parser.parse_args()

    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(message)s")

    try:
        ingest_all(
            package_filter=args.package,
            max_packages=args.max_packages,
            do_retire=not args.no_retire,
            max_retries=args.max_retries,
            max_age_days=args.max_age_days,
        )
        return 0
    except Exception as e:
        LOG.exception("Error en la ingesta: %s", e)
        return 1


if __name__ == "__main__":
    sys.exit(main())