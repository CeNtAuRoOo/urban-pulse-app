import base64
import os
import re
from uuid import uuid4

import httpx
import pytest
from sqlalchemy import text

from urban_context_service.config import ApiSettings, Database
from urban_context_service.main import create_app


@pytest.fixture
def settings():
    return ApiSettings(
        db_host="context-db",
        db_name="urban_context",
        db_user="context_owner",
        db_password="unused",
        backend_url="http://backend:8080",
        service_key="x" * 40,
        cursor_secret=base64.b64encode(os.urandom(32)).decode(),
        aemet_key="synthetic",
        cors_origins="http://localhost:8888",
    )


@pytest.fixture
async def db():
    config = Database()
    project = os.getenv("CONTEXT_TEST_PROJECT", "")
    if not re.fullmatch(r"up-context-test-[a-f0-9]{16}", project):
        pytest.fail("Las pruebas de escritura requieren el proyecto efímero de scripts/test.ps1")
    if (config.db_host, config.db_name, config.db_user) != (
        "context-db",
        "urban_context",
        "context_owner",
    ):
        pytest.fail("Destino de prueba no autorizado")
    engine = config.engine()
    try:
        async with engine.begin() as conn:
            marker = await conn.scalar(text("SELECT current_setting('urbanpulse.project', true)"))
            if marker != project:
                pytest.fail("La base no pertenece al proyecto de prueba")
            await conn.execute(
                text("""TRUNCATE urban_context.datasets,urban_context.features,
                urban_context.ingestion_runs,urban_context.observations RESTART IDENTITY""")
            )
            await conn.execute(
                text("""UPDATE urban_context.stations SET synced_at=NULL,
                failures=0,lease=NULL,retry_at=NULL""")
            )
        yield engine
    finally:
        await engine.dispose()


@pytest.fixture
async def api(settings):
    app = create_app(settings)
    app.state.db = None
    app.state.subject = str(uuid4())

    def check(request):
        assert request.url.path == "/internal/v1/context-access/me"
        assert request.headers["authorization"] == "Bearer synthetic"
        assert request.headers["X-UrbanPulse-Service-Key"] == "x" * 40
        assert request.headers["X-UrbanPulse-Request-Id"]
        return httpx.Response(200, json={"userId": app.state.subject})

    async with (
        httpx.AsyncClient(transport=httpx.MockTransport(check)) as identity,
        httpx.AsyncClient(
            transport=httpx.ASGITransport(app=app),
            base_url="http://test/api/v1/",
            headers={"Authorization": "Bearer synthetic"},
        ) as client,
    ):
        app.state.identity = identity
        yield client, app.state


@pytest.fixture
async def live(api, db):
    client, state = api
    state.db = db
    return client, state
