"""DTO públicos, sin propiedades libres de las fuentes."""

from datetime import UTC, datetime
from typing import Annotated, Literal, Self
from uuid import UUID

from pydantic import AwareDatetime, BaseModel, ConfigDict, Field, field_validator, model_validator


class Record(BaseModel):
    model_config = ConfigDict(extra="forbid", allow_inf_nan=False)


class Problem(Record):
    type: str = "about:blank"
    title: str
    status: int
    code: str
    detail: str
    instance: str
    requestId: UUID


class Paging(Record):
    pageSize: int = Field(default=20, ge=1, le=100)
    cursor: str | None = Field(default=None, min_length=1, max_length=384)


class Pagination(Record):
    pageSize: int
    nextCursor: str | None


class Page[T](Record):
    data: list[T]
    pagination: Pagination


Latitude = Annotated[float, Field(ge=-90, le=90)]
Longitude = Annotated[float, Field(ge=-180, le=180)]
StationId = Annotated[str, Field(pattern=r"^[A-Z0-9]{3,8}$")]


class Location(Record):
    latitude: Latitude
    longitude: Longitude


class Search(Paging):
    pageSize: int = Field(default=20, ge=1, le=500)
    type: str | None = Field(
        default=None, max_length=64, description="Origen exacto. Los blancos se omiten."
    )
    category: str | None = Field(default=None, min_length=1, max_length=100)
    latitude: Latitude | None = None
    longitude: Longitude | None = None
    radiusMeters: float | None = Field(default=None, ge=1, le=5000)

    @field_validator("type", "category", mode="before")
    @classmethod
    def clean(cls, v: str | None, info):
        if v is None:
            return None
        value = v.strip()
        if (
            not value.isprintable()
            or "\ufffd" in value
            or (not value and info.field_name != "type")
        ):
            raise ValueError("Filtro inválido")
        return value or None

    @model_validator(mode="after")
    def check_mode(self) -> Self:
        spatial = {"latitude", "longitude", "radiusMeters"}
        fields = self.model_fields_set
        if fields & spatial and (not spatial <= fields or fields & {"pageSize", "cursor"}):
            raise ValueError("Se requiere posición y radio sin paginación")
        return self


class Asset(Record):
    id: int = Field(ge=1, le=9007199254740991)
    sourceTable: str
    name: str | None
    category: str | None
    description: str | None
    address: None
    phone: None
    email: None
    url: None
    geom: str = Field(description="WKT completo, metros en EPSG:25830")


class Nearby(Record):
    data: list[Asset] = Field(max_length=500)
    hasMore: bool


class Dataset(Record):
    id: str
    provider: str
    kind: Literal["asset", "neighborhood", "district"]
    license: str
    version: str
    publishedAt: datetime
    checkedAt: datetime
    itemCount: int


class Areas(Record):
    neighborhood: Asset | None
    district: Asset | None


class Station(Record):
    id: StationId
    name: str
    syncedAt: datetime | None


class History(Paging):
    stationId: StationId | None = None
    start: AwareDatetime | None = Field(default=None, alias="from")
    to: AwareDatetime | None = None

    @field_validator("start", "to", mode="before")
    @classmethod
    def iso(cls, v):
        if not isinstance(v, str) or "T" not in v:
            raise ValueError("Instante ISO con zona requerido")
        return v

    @field_validator("start", "to")
    @classmethod
    def utc(cls, v):
        try:
            return v.astimezone(UTC)
        except OverflowError as exc:
            raise ValueError("Instante fuera de rango") from exc

    @model_validator(mode="after")
    def ordered(self) -> Self:
        if self.start and self.to and self.start > self.to:
            raise ValueError("Intervalo invertido")
        return self


class Observation(Record):
    provider: Literal["AEMET"] = "AEMET"
    stationId: StationId
    observedAt: datetime
    downloadedAt: datetime
    syncedAt: datetime
    stale: bool
    temperatureC: float | None
    humidityPercent: float | None
    windMps: float | None
    directionDegrees: float | None
    precipitationMm: float | None
    pressureHpa: float | None


class Observations(Page[Observation]):
    fallback: bool
    syncedAt: datetime | None
