"""Frontera HTTP de las lecturas públicas."""

import base64
from typing import Annotated
from uuid import UUID

from fastapi import APIRouter, Depends, Path, Query, Request

from . import catalog, weather
from .access import reader
from .cursor import Window
from .schemas import (
    Areas,
    Asset,
    Dataset,
    History,
    Location,
    Nearby,
    Observations,
    Page,
    Paging,
    Search,
    Station,
)

router = APIRouter(prefix="/api/v1", tags=["Contexto"])
Reader = Annotated[UUID, Depends(reader)]


def window(request: Request, user: UUID, params: Paging):
    secret = request.app.state.settings.cursor_secret.get_secret_value()
    return Window(base64.b64decode(secret), user, request.url.path, params)


@router.get("/datasets", summary="Recorrer conjuntos publicados por identificador")
async def datasets(
    request: Request, user: Reader, params: Annotated[Paging, Query()]
) -> Page[Dataset]:
    return await catalog.directory(request.app.state.db, window(request, user, params))


@router.get("/datasets/{datasetId}", summary="Consultar procedencia y versión del conjunto")
async def dataset(
    request: Request,
    user: Reader,
    datasetId: Annotated[str, Path(pattern=r"^[a-z0-9][a-z0-9_-]{0,63}$")],
) -> Dataset:
    return await catalog.dataset(request.app.state.db, datasetId)


@router.get("/urban-assets", summary="Recorrer el catálogo o buscar activos cercanos")
async def assets(
    request: Request, user: Reader, params: Annotated[Search, Query()]
) -> Page[Asset] | Nearby:
    """Catálogo por ID ascendente. Para proximidad, enviar latitude, longitude y radiusMeters
    sin cursor ni pageSize. Hasta 500 activos por distancia e ID. Los filtros type y category se combinan."""
    return await catalog.collection(
        request.app.state.db, window(request, user, params), search=params
    )


@router.get("/urban-assets/{assetId}", summary="Obtener un activo vigente")
async def asset(
    request: Request, user: Reader, assetId: Annotated[int, Path(ge=1, le=9007199254740991)]
) -> Asset:
    return await catalog.asset(request.app.state.db, assetId)


@router.get("/neighborhoods", summary="Recorrer barrios vigentes")
async def neighborhoods(
    request: Request, user: Reader, params: Annotated[Paging, Query()]
) -> Page[Asset]:
    return await catalog.collection(
        request.app.state.db, window(request, user, params), kind="neighborhood"
    )


@router.get("/districts", summary="Recorrer distritos vigentes")
async def districts(
    request: Request, user: Reader, params: Annotated[Paging, Query()]
) -> Page[Asset]:
    return await catalog.collection(
        request.app.state.db, window(request, user, params), kind="district"
    )


@router.get("/areas/lookup", summary="Resolver barrio y distrito en WGS84")
async def areas(request: Request, user: Reader, params: Annotated[Location, Query()]) -> Areas:
    """Incluye fronteras. En solapamientos, menor superficie y después menor ID. Sin coincidencia, null."""
    return await catalog.lookup(request.app.state.db, params)


@router.get("/weather/stations", summary="Recorrer estaciones habilitadas")
async def stations(
    request: Request, user: Reader, params: Annotated[Paging, Query()]
) -> Page[Station]:
    return await catalog.directory(
        request.app.state.db, window(request, user, params), stations=True
    )


@router.get("/weather/observations", summary="Obtener observaciones en orden temporal descendente")
async def observations(
    request: Request, user: Reader, params: Annotated[History, Query()]
) -> Observations:
    """Solo refresca la primera página de una estación sin extremos temporales. Para la última,
    pageSize=1. from y to admiten instantes con zona, independientes e inclusivos.
    Desempate por estación descendente. fallback señala fallo al refrescar y stale antigüedad."""
    app = request.app.state
    return await weather.observations(
        app.db, app.provider, app.settings, params, window(request, user, params)
    )
