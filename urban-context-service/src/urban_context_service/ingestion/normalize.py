"""Solo campos públicos de los conjuntos seleccionados. PostGIS valida topología y reproyecta."""

import hashlib
import json
import re
from math import isfinite

from ..external import SourceError


def public(properties: dict, *keys: str, limit: int = 200) -> str | None:
    for key in keys:
        raw = properties.get(key)
        if isinstance(raw, str) and (value := " ".join(raw.split())):
            if (
                not value.isprintable()
                or len(value) > limit
                or re.search(r"@|https?://|www\.|(?:\d[\s().+-]*){9}", value, re.IGNORECASE)
            ):
                return None
            return value
    return None


def coordinates(value, depth: int, srid: int):
    if not isinstance(value, list) or not value:
        raise SourceError("coordinates")
    if depth:
        for part in value:
            coordinates(part, depth - 1, srid)
    elif (
        len(value) != 2
        or not all(type(v) in (float, int) and abs(v) < 10000000 and isfinite(v) for v in value)
        or srid == 4326
        and (abs(value[0]) > 180 or abs(value[1]) > 90)
    ):
        raise SourceError("coordinates")


def features(body, resource: str, srid: int, kind: str) -> list[dict]:
    if not isinstance(body, dict) or body.get("type") != "FeatureCollection":
        raise SourceError("geojson")
    rows = body.get("features")
    links = body.get("links", [])
    if (
        not isinstance(rows, list)
        or not 1 <= len(rows) <= 50000
        or body.get("numberMatched", len(rows)) != len(rows)
        or body.get("totalFeatures", len(rows)) != len(rows)
        or body.get("numberReturned", len(rows)) != len(rows)
        or body.get("next")
        or not isinstance(links, list)
        or any(not isinstance(link, dict) or link.get("rel") == "next" for link in links)
    ):
        raise SourceError("incomplete")
    if srid not in (4326, 25830):
        raise SourceError("crs")
    if "crs" in body:
        crs = body["crs"]
        props = crs.get("properties") if isinstance(crs, dict) else None
        name = props.get("name") if isinstance(props, dict) else None
        if not isinstance(name, str) or not (
            re.fullmatch(r"(?:urn:ogc:def:crs:)?EPSG::?" + str(srid), name, re.IGNORECASE)
            or (srid == 4326 and name in ("urn:ogc:def:crs:OGC:1.3:CRS84", "CRS84"))
        ):
            raise SourceError("crs")

    unique = set()
    items = []
    depths = {"Point": 0, "LineString": 1, "MultiLineString": 2, "Polygon": 2, "MultiPolygon": 3}
    # Un código de distrito en un barrio identifica a su padre, no al elemento.
    codes = {
        "asset": ("numhidrante", "id_hidrante"),
        "neighborhood": ("cod_barrio", "codbarrio"),
        "district": ("cod_distrito", "coddistrito"),
    }[kind]
    for row in rows:
        if not isinstance(row, dict) or row.get("type") != "Feature":
            raise SourceError("feature")
        shape = row.get("geometry")
        if not isinstance(shape, dict) or "crs" in shape or "crs" in row:
            raise SourceError("geometry")
        tag = shape.get("type")
        if (
            not isinstance(tag, str)
            or tag not in depths
            or (kind != "asset" and tag not in ("Polygon", "MultiPolygon"))
        ):
            raise SourceError("geometry")
        coordinates(shape.get("coordinates"), depths[tag], srid)
        geometry = {"type": tag, "coordinates": shape["coordinates"]}
        props = row.get("properties")
        if props is not None and not isinstance(props, dict):
            raise SourceError("properties")
        fields = {key.lower(): value for key, value in (props or {}).items()}
        if props and len(fields) != len(props):
            raise SourceError("ambiguous_fields")
        name = public(
            fields,
            "nombre",
            "name",
            "denominacion",
            "nom_barrio",
            "nom_distrito",
            "nombarrio",
            "nomdistrito",
            "barrio",
            "distrito",
        )
        category = public(fields, "categoria", "tipo", "category", limit=100)
        external = next(
            (
                fields[k]
                for k in (*codes, "id", "codigo", "objectid", "fid")
                if fields.get(k) not in (None, "")
            ),
            row.get("id"),
        )
        if external is None:
            content = json.dumps([geometry, name, category], sort_keys=True).encode()
            key = "hash:" + hashlib.sha256(content).hexdigest()
        elif (
            type(external) in (str, int)
            and (value := str(external).strip())
            and value.isprintable()
            and len(value) <= 240
        ):
            key = "id:" + value
        else:
            raise SourceError("identity")
        if key in unique:
            raise SourceError("duplicate")
        unique.add(key)
        items.append(
            {
                "resource": resource,
                "external_id": key,
                "source_srid": srid,
                "name": name,
                "category": category,
                "description": None,
                "shape": geometry,
            }
        )
    return items
