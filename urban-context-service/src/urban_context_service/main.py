import json
import logging
from contextlib import asynccontextmanager
from http import HTTPStatus
from uuid import uuid4

import httpx
from fastapi import FastAPI, Request
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse
from sqlalchemy import text
from sqlalchemy.exc import SQLAlchemyError
from starlette.exceptions import HTTPException
from starlette.middleware.cors import CORSMiddleware

from .api import router
from .config import ApiSettings
from .errors import Failure
from .schemas import Problem

log = logging.getLogger(__name__)


@asynccontextmanager
async def lifespan(app: FastAPI):
    settings = app.state.settings
    settings.configure_logs()
    db = app.state.db = settings.engine()
    try:
        async with (
            httpx.AsyncClient(timeout=3, trust_env=False) as identity,
            httpx.AsyncClient(
                timeout=httpx.Timeout(settings.read_timeout, connect=settings.connect_timeout),
                limits=httpx.Limits(max_connections=8),
                trust_env=False,
            ) as provider,
        ):
            app.state.identity = identity
            app.state.provider = provider
            yield
    finally:
        await db.dispose()


def create_app(settings: ApiSettings | None = None) -> FastAPI:
    app = FastAPI(
        title="UrbanPulse · Contexto urbano",
        version="1.0.0",
        description="Solo lectura para cuentas activas verificadas. Cursor opaco de 15 minutos vinculado al usuario, ruta, tamaño y filtros. Enviar una sola vez cada parámetro.",
        contact={"name": "Equipo UrbanPulse"},
        openapi_tags=[{"name": "Contexto", "description": "Catálogo y observaciones"}],
        lifespan=lifespan,
        docs_url=None,
        redoc_url=None,
        redirect_slashes=False,
        servers=[{"url": "http://127.0.0.1:8083", "description": "Desarrollo local"}],
    )
    app.state.settings = settings
    if settings:
        app.add_middleware(
            CORSMiddleware,
            allow_origins=settings.cors_origins.split(","),
            allow_methods=["GET"],
            allow_headers=["Authorization", "Accept", "Cache-Control", "Pragma"],
            expose_headers=["WWW-Authenticate", "X-UrbanPulse-Request-Id"],
        )

    @app.middleware("http")
    async def correlate(request: Request, call_next):
        request.state.request_id = uuid4()
        try:
            response = await call_next(request)
        except Exception as exc:  # noqa: BLE001 - frontera final de errores HTTP
            # Última frontera. No emitir trazas, cabeceras, parámetros SQL ni URL del proveedor.
            log.error(
                "event=unexpected requestId=%s type=%s",
                request.state.request_id,
                type(exc).__name__,
            )
            response = problem(request, 500, "INTERNAL_ERROR")
        response.headers["Cache-Control"] = "no-store"
        response.headers["X-UrbanPulse-Request-Id"] = str(request.state.request_id)
        response.headers["X-Content-Type-Options"] = "nosniff"
        return response

    @app.exception_handler(Failure)
    async def failure(request: Request, exc: Failure):
        return problem(request, exc.status, exc.code)

    @app.exception_handler(RequestValidationError)
    async def invalid(request: Request, exc):
        return problem(request, 400, "INVALID_PARAMETER")

    @app.exception_handler(HTTPException)
    async def http_error(request: Request, exc: HTTPException):
        return problem(
            request,
            exc.status_code,
            "METHOD_NOT_ALLOWED" if exc.status_code == 405 else "NOT_FOUND",
        )

    @app.exception_handler(SQLAlchemyError)
    async def database(request: Request, exc: SQLAlchemyError):
        log.error(
            "event=db_failure requestId=%s type=%s", request.state.request_id, type(exc).__name__
        )
        return problem(request, 503, "SERVICE_UNAVAILABLE")

    @app.get("/health/live", include_in_schema=False)
    async def live():
        return {"status": "UP"}

    @app.get("/health/ready", include_in_schema=False)
    async def ready():
        async with app.state.db.connect() as conn:
            await conn.execute(
                text("SELECT public.postgis_version(),id FROM urban_context.stations LIMIT 1")
            )
        return {"status": "UP"}

    app.include_router(router)
    schema = app.openapi()
    models = schema["components"]["schemas"]
    models["Problem"] = Problem.model_json_schema(mode="serialization")
    models.pop("HTTPValidationError", None)
    models.pop("ValidationError", None)
    for methods in schema["paths"].values():
        operation = methods["get"]
        responses = operation["responses"]
        responses.pop("422", None)
        for status in (400, 401, 403, 404, 406, 500, 503):
            responses[str(status)] = {
                "description": HTTPStatus(status).phrase,
                "content": {
                    "application/problem+json": {"schema": {"$ref": "#/components/schemas/Problem"}}
                },
            }
        for response in responses.values():
            response["headers"] = {
                "Cache-Control": {"schema": {"type": "string", "const": "no-store"}},
                "X-UrbanPulse-Request-Id": {"schema": {"type": "string", "format": "uuid"}},
            }
        responses["401"]["headers"]["WWW-Authenticate"] = {
            "schema": {"type": "string", "const": "Bearer"}
        }
    media = schema["paths"]["/api/v1/urban-assets"]["get"]["responses"]["200"]["content"][
        "application/json"
    ]
    asset_example = {
        "id": 1,
        "sourceTable": "demo",
        "name": "Fuente de prueba 00",
        "category": "Fuente",
        "description": None,
        "address": None,
        "phone": None,
        "email": None,
        "url": None,
        "geom": "POINT(372000 4064000)",
    }
    media["examples"] = {
        "catalog": {
            "value": {"data": [asset_example], "pagination": {"pageSize": 20, "nextCursor": None}}
        },
        "nearby": {"value": {"data": [], "hasMore": False}},
    }
    schema["paths"]["/api/v1/urban-assets/{assetId}"]["get"]["responses"]["200"]["content"][
        "application/json"
    ]["example"] = asset_example
    return app


def problem(request: Request, status: int, code: str):
    title = HTTPStatus(status).phrase
    body = Problem(
        status=status,
        title=title,
        detail=title,
        code=code,
        instance=request.url.path,
        requestId=request.state.request_id,
    )
    headers = (
        {"WWW-Authenticate": "Bearer"}
        if status == 401
        else {"Allow": "GET"}
        if status == 405
        else {}
    )
    return JSONResponse(
        body.model_dump(mode="json"), status, headers, media_type="application/problem+json"
    )


def application() -> FastAPI:
    return create_app(ApiSettings())


if __name__ == "__main__":
    print(json.dumps(create_app().openapi(), ensure_ascii=False, indent=2))
