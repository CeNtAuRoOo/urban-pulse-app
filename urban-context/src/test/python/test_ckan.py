#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
Test de integración contra la API real de Datos Abiertos del Ayuntamiento de Málaga.

NO se ejecuta por defecto (requiere red y es lento). Para ejecutarlo:

    cd urban-context/src/test/python
    python test_ckan_real.py

Lo que verifica:
  - La API CKAN responde.
  - Existen paquetes esperados con recursos GeoJSON.
  - Los recursos GeoJSON estándar se descargan y contienen features Point.
  - El dataset EMT (lineas-y-paradas-autobuses-emt) se procesa con su adaptador.
  - Las coordenadas están dentro de la provincia de Málaga.
  - La transformación a EPSG:25830 produce valores UTM en rango.
  - La extracción de campos comunes funciona sobre datos reales.
"""

import logging
import sys
from pathlib import Path

import requests

_PYTHON_DIR = Path(__file__).resolve().parent.parent.parent / "main" / "python"
if _PYTHON_DIR.exists() and str(_PYTHON_DIR) not in sys.path:
    sys.path.insert(0, str(_PYTHON_DIR))

from ingesta_urban_context import (
    CKAN_BASE,
    detect_srid,
    extract_bus_stops,
    get_geojson_resources,
    is_in_malaga_utm,
    is_in_malaga_wgs84,
    list_geojson_packages,
    transform_coords,
)

# Import opcional de la tabla unificada
try:
    from ingesta_urban_context import extract_common_fields
    _HAS_COMMON_FIELDS = True
except ImportError:
    _HAS_COMMON_FIELDS = False
    def extract_common_fields(props, resource_url=None):
        return {}

LOG = logging.getLogger(__name__)


# ---------------------------------------------------------------------------
# 1. API CKAN responde
# ---------------------------------------------------------------------------
def test_ckan_api_is_up():
    resp = requests.get(f"{CKAN_BASE}/package_search", params={"rows": 1}, timeout=30)
    resp.raise_for_status()
    payload = resp.json()
    assert payload.get("success") is True
    assert payload["result"].get("count", 0) > 0


# ---------------------------------------------------------------------------
# 2. list_geojson_packages
# ---------------------------------------------------------------------------
def test_list_geojson_packages_returns_results():
    packages = list_geojson_packages()
    LOG.info("Paquetes GeoJSON encontrados: %d", len(packages))
    assert len(packages) > 20
    assert len(packages) < 500
    for p in packages:
        assert p.get("name")


# ---------------------------------------------------------------------------
# 3. Paquetes esperados
# ---------------------------------------------------------------------------
def test_known_packages_exist():
    packages = list_geojson_packages()
    names = {p.get("name") for p in packages}
    expected_somewhere = ["hidrantes", "parques-caninos", "aparcamientos-en-rotacion"]
    found = [name for name in expected_somewhere if name in names]
    assert len(found) >= 1
    LOG.info("Paquetes esperados encontrados: %s", found)


# ---------------------------------------------------------------------------
# Helpers
# ---------------------------------------------------------------------------
def _download_geojson(url, timeout=60):
    resp = requests.get(url, timeout=timeout)
    resp.raise_for_status()
    return resp.json()


def _find_package(packages, name):
    return next((p for p in packages if p.get("name") == name), None)


# ---------------------------------------------------------------------------
# 4. Hidrantes (GeoJSON estándar)
# ---------------------------------------------------------------------------
def test_download_hidrantes_geojson():
    packages = list_geojson_packages()
    hidrantes = _find_package(packages, "hidrantes")
    if hidrantes is None:
        LOG.warning("Paquete hidrantes no encontrado; saltando test")
        return

    resources = get_geojson_resources(hidrantes)
    assert resources, "hidrantes sin recursos GeoJSON"

    resource = next((r for r in resources if detect_srid(r) == 4326), resources[0])
    srid = detect_srid(resource)
    LOG.info("Descargando %s (SRID=%s)", resource["url"], srid)

    geojson = _download_geojson(resource["url"])
    features = geojson.get("features", [])
    assert len(features) > 0

    points_valid = 0
    for feat in features[:100]:
        if not isinstance(feat, dict):
            continue
        geom = feat.get("geometry") or {}
        if geom.get("type") != "Point":
            continue
        coords = geom.get("coordinates") or []
        if len(coords) < 2:
            continue
        lon, lat = coords[0], coords[1]
        if srid == 4326 and is_in_malaga_wgs84(lat, lon):
            points_valid += 1
        elif srid == 25830 and is_in_malaga_utm(lon, lat):
            points_valid += 1

    assert points_valid > 0
    LOG.info("Points válidos en Málaga: %d / %d", points_valid, len(features[:100]))


# ---------------------------------------------------------------------------
# 5. Flujo completo con hidrantes
# ---------------------------------------------------------------------------
def test_full_flow_transforms_to_utm():
    packages = list_geojson_packages()
    pkg = _find_package(packages, "hidrantes")
    assert pkg is not None, "Paquete hidrantes no encontrado"

    resources = get_geojson_resources(pkg)
    assert resources
    resource = next((r for r in resources if detect_srid(r) == 4326), resources[0])
    srid = detect_srid(resource)

    geojson = _download_geojson(resource["url"])
    features = geojson.get("features", [])
    assert isinstance(features, list) and features

    transformed = 0
    checked = 0
    for feat in features[:50]:
        if not isinstance(feat, dict):
            continue
        geom = feat.get("geometry") or {}
        if geom.get("type") != "Point":
            continue
        coords = geom.get("coordinates") or []
        if len(coords) < 2:
            continue
        checked += 1
        lon, lat = coords[0], coords[1]
        east, north = transform_coords(lon, lat, srid)
        if is_in_malaga_utm(east, north):
            transformed += 1

    assert checked > 0, "No se procesó ninguna feature Point"
    assert transformed > 0, f"Solo {transformed}/{checked} transforman a UTM de Málaga"
    LOG.info("Transformadas: %d / %d", transformed, checked)


# ---------------------------------------------------------------------------
# 6. Coordenadas no extremas (hidrantes)
# ---------------------------------------------------------------------------
def test_no_extreme_coordinates():
    packages = list_geojson_packages()
    pkg = _find_package(packages, "hidrantes")
    assert pkg is not None

    resource = next((r for r in get_geojson_resources(pkg)
                     if detect_srid(r) == 4326), get_geojson_resources(pkg)[0])
    srid = detect_srid(resource)
    geojson = _download_geojson(resource["url"])
    features = geojson.get("features", [])

    extreme = 0
    checked = 0
    for feat in features[:200]:
        if not isinstance(feat, dict):
            continue
        geom = feat.get("geometry") or {}
        if geom.get("type") != "Point":
            continue
        coords = geom.get("coordinates") or []
        if len(coords) < 2:
            continue
        checked += 1
        lon, lat = coords[0], coords[1]
        if srid == 4326 and (abs(lat) > 90 or abs(lon) > 180):
            extreme += 1
        if lon == 0 and lat == 0:
            extreme += 1

    assert checked > 0
    assert extreme == 0, f"{extreme} features con coordenadas extremas"


# ---------------------------------------------------------------------------
# 7. EMT líneas/paradas (formato especial)
# ---------------------------------------------------------------------------
def test_download_emt_bus_stops():
    """Descarga el dataset EMT y extrae paradas deduplicadas."""
    packages = list_geojson_packages()
    emt = _find_package(packages, "lineas-y-paradas-autobuses-emt")
    if emt is None:
        LOG.warning("Dataset EMT no encontrado; saltando test")
        return

    resources = get_geojson_resources(emt)
    if not resources:
        LOG.warning("Dataset EMT sin recursos GeoJSON; saltando test")
        return

    resource = resources[0]
    LOG.info("Descargando EMT: %s", resource["url"])
    data = _download_geojson(resource["url"])

    stops = extract_bus_stops(data)
    LOG.info("Paradas EMT extraídas: %d", len(stops))

    assert len(stops) > 100, f"Demasiadas pocas paradas EMT: {len(stops)}"

    # Al menos una parada en Málaga
    in_malaga = sum(1 for s in stops[:50] if is_in_malaga_wgs84(s["lat"], s["lon"]))
    assert in_malaga > 0, "Ninguna parada EMT está en Málaga"

    # Atributos esperados (todos strings)
    sample = stops[0]
    for k, v in sample["attributes"].items():
        assert isinstance(v, str), f"Atributo no-string en {k}: {v!r}"
    assert sample["feature_id"].startswith("emt_parada_")
    assert sample["type"] == "parada_bus"
    assert sample["category"] == "transporte_publico"


# ---------------------------------------------------------------------------
# 8. Extracción de campos comunes sobre datos reales
# ---------------------------------------------------------------------------
def test_common_fields_extraction_on_real_data():
    """Verifica que extract_common_fields produce un dict con las 5 claves
    esperadas sobre features reales de hidrantes.
    """
    packages = list_geojson_packages()
    pkg = _find_package(packages, "hidrantes")
    if pkg is None:
        LOG.warning("Paquete hidrantes no encontrado; saltando test")
        return

    resources = get_geojson_resources(pkg)
    if not resources:
        return

    resource = resources[0]
    data = _download_geojson(resource["url"])
    features = data.get("features", [])
    if not features:
        return

    # Probar sobre las primeras 20 features
    expected_keys = {"description", "address", "phone", "email", "url"}
    for feat in features[:20]:
        props = feat.get("properties") or {}
        common = extract_common_fields(props, resource_url=resource["url"])
        assert set(common.keys()) == expected_keys, \
            f"Claves inesperadas: {set(common.keys())}"
        # url debe estar siempre presente (fallback al recurso)
        assert common["url"] is not None, "url no debería ser None (fallback)"


# ---------------------------------------------------------------------------
# Runner manual
# ---------------------------------------------------------------------------
def run_all():
    print("=" * 70)
    print("INTEGRATION TEST: CKAN real - Datos Abiertos Málaga")
    print(f"API: {CKAN_BASE}")
    print(f"Common fields support: {'sí' if _HAS_COMMON_FIELDS else 'NO (stub)'}")
    print("=" * 70)

    tests = [
        test_ckan_api_is_up,
        test_list_geojson_packages_returns_results,
        test_known_packages_exist,
        test_download_hidrantes_geojson,
        test_full_flow_transforms_to_utm,
        test_no_extreme_coordinates,
        test_download_emt_bus_stops,
    ]

    if _HAS_COMMON_FIELDS:
        tests.append(test_common_fields_extraction_on_real_data)

    passed = 0
    failed = 0
    for fn in tests:
        try:
            fn()
            print(f"✅ {fn.__name__}")
            passed += 1
        except AssertionError as e:
            print(f"❌ {fn.__name__}: {e}")
            failed += 1
        except requests.exceptions.RequestException as e:
            print(f"🌐 {fn.__name__}: ERROR DE RED: {e}")
            failed += 1
        except Exception as e:
            print(f"💥 {fn.__name__}: {type(e).__name__}: {e}")
            failed += 1

    print("\n" + "=" * 70)
    print(f"RESULTADO: {passed} pasados, {failed} fallidos")
    print("=" * 70)
    return failed == 0


if __name__ == "__main__":
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(message)s")
    sys.exit(0 if run_all() else 1)