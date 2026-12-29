"""Manifiesto explícito: un recurso retirado no convierte una descarga parcial en válida."""

import asyncio
import hashlib
import json
import re
from dataclasses import dataclass

import httpx

from ..external import SourceError, download
from .normalize import features


@dataclass(frozen=True)
class Source:
    package: str
    kind: str
    resources: dict[str, int]


PORTAL = "https://datosabiertos.malaga.eu"
SOURCES = {
    "hidrantes": Source("hidrantes", "asset", {"7c37cb09-d394-474a-8e89-987aae97faa7": 25830}),
    "barrios": Source(
        "sistema-de-informacion-cartografica-barrio",
        "neighborhood",
        {"4ec8b51b-3c4a-4e4a-a4c6-5f24eb2931ec": 25830},
    ),
    "distritos": Source(
        "sistema-de-informacion-cartografica-distrito-municipal",
        "district",
        {"61afe108-3337-4d68-99dc-5c03d44ca563": 25830},
    ),
}


@dataclass
class Snapshot:
    provider: str
    license: str
    version: str
    items: list[dict]


def discover(payload, source: Source):
    if not isinstance(payload, dict) or payload.get("success") is not True:
        raise SourceError("ckan")
    package = payload.get("result")
    if (
        not isinstance(package, dict)
        or package.get("name") != source.package
        or package.get("state", "active") != "active"
        or not isinstance(package.get("resources"), list)
    ):
        raise SourceError("package")
    license_id = package.get("license_id")
    if not isinstance(license_id, str) or not re.fullmatch(
        r"cc[-_]by(?:[-_]?4(?:[._]0)?)?", license_id, re.IGNORECASE
    ):
        raise SourceError("license")
    found = {}
    for entry in package["resources"]:
        if not isinstance(entry, dict) or not isinstance(entry.get("id"), str):
            raise SourceError("resource")
        resource = entry["id"]
        if resource not in source.resources:
            continue
        url = entry.get("url")
        if (
            resource in found
            or entry.get("state", "active") != "active"
            or not isinstance(url, str)
            or not re.fullmatch(
                r"https://datosabiertos\.malaga\.eu/(?:recursos|dataset)/[A-Za-z0-9_./-]+\.geojson",
                url,
                re.IGNORECASE,
            )
            or ".." in url
            or str(entry.get("format", "")).lower() not in ("geojson", "json")
        ):
            raise SourceError("resource")
        codes = set(re.findall(r"(?<!\d)(?:25830|4326)(?!\d)", str(entry.get("name")) + " " + url))
        if codes != {str(source.resources[resource])}:
            raise SourceError("crs")
        found[resource] = url
    if found.keys() != source.resources.keys():
        raise SourceError("missing_resource")
    return license_id, found


def snapshot(provider: str, license_id: str, items: list[dict]) -> Snapshot:
    if not items or len(items) > 50000:
        raise SourceError("size")
    items.sort(key=lambda i: (i["resource"], i["external_id"]))
    encoded = json.dumps([provider, license_id, items], sort_keys=True, allow_nan=False).encode()
    return Snapshot(provider, license_id, hashlib.sha256(encoded).hexdigest(), items)


async def fetch(client: httpx.AsyncClient, source: Source) -> Snapshot:
    async with asyncio.timeout(90):
        doc = await download(client, f"{PORTAL}/api/3/action/package_show?id={source.package}")
        license_id, resources = discover(doc, source)
        items = []
        for resource, url in resources.items():
            body = await download(client, url, limit=24 * 1024 * 1024)
            items.extend(
                await asyncio.to_thread(
                    features, body, resource, source.resources[resource], source.kind
                )
            )
        return await asyncio.to_thread(
            snapshot, f"{PORTAL}/dataset/{source.package}", license_id, items
        )
