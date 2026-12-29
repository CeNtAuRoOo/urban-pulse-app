"""Observación convencional. Las URL temporales se descargan sin credenciales."""

import asyncio
import re
from datetime import UTC, datetime, timedelta

import httpx
from pydantic import BaseModel, ConfigDict, Field, ValidationError, field_validator

from .config import ApiSettings
from .external import SourceError, download


class Reading(BaseModel):
    model_config = ConfigDict(allow_inf_nan=False)
    idema: str
    fint: datetime
    ta: float | None = Field(default=None, ge=-100, le=70, strict=True)
    hr: float | None = Field(default=None, ge=0, le=100, strict=True)
    vv: float | None = Field(default=None, ge=0, le=150, strict=True)
    dv: float | None = Field(default=None, ge=0, le=360, strict=True)
    prec: float | None = Field(default=None, ge=0, le=1000, strict=True)
    pres: float | None = Field(default=None, ge=300, le=1100, strict=True)

    @field_validator("fint", mode="before")
    @classmethod
    def timestamp(cls, value):
        if not isinstance(value, str) or not re.fullmatch(
            r"\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d(?:\.\d{1,6})?(?:Z| ?UTC|[+-]\d\d:\d\d)?", value
        ):
            raise ValueError("Fecha inválida")
        dt = datetime.fromisoformat(value.removesuffix("UTC").strip())
        # En esta serie fint sin zona está expresado en UTC.
        return dt.astimezone(UTC) if dt.tzinfo else dt.replace(tzinfo=UTC)


def parse(rows, station: str) -> list[dict]:
    if not isinstance(rows, list) or len(rows) > 500:
        raise SourceError("invalid_series")
    unique = {}
    now = datetime.now(UTC)
    for row in rows:
        try:
            item = Reading.model_validate(row)
        except (ValidationError, OverflowError) as exc:
            raise SourceError("invalid_reading") from exc
        if (
            item.idema != station
            or item.fint > now + timedelta(minutes=5)
            or item.fint.year < 1900
            or all(v is None for v in (item.ta, item.hr, item.vv, item.dv, item.prec, item.pres))
        ):
            raise SourceError("invalid_reading")
        data = item.model_dump()
        if unique.setdefault(item.fint, data) != data:
            raise SourceError("conflicting_readings")
    return list(unique.values())


async def fetch(client: httpx.AsyncClient, settings: ApiSettings, station: str) -> list[dict]:
    key = settings.aemet_key.get_secret_value()
    if not key:
        raise SourceError("not_configured")
    try:
        async with asyncio.timeout(settings.weather_timeout):
            envelope = await download(
                client,
                "https://opendata.aemet.es/opendata/api/observacion/convencional/datos/estacion/"
                + station,
                attempts=settings.attempts,
                headers={"api_key": key},
                limit=16384,
                aemet=True,
            )
            url = envelope.get("datos") if isinstance(envelope, dict) else None
            if not isinstance(url, str) or not re.fullmatch(
                r"https://opendata\.aemet\.es/opendata/sh/[A-Za-z0-9_-]{1,128}", url
            ):
                raise SourceError("invalid_url")
            rows = await download(client, url, attempts=settings.attempts, aemet=True)
            return parse(rows, station)
    except TimeoutError as exc:
        raise SourceError("budget") from exc
