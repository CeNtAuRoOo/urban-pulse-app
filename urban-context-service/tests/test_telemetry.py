"""Seguridad del canal operativo, correlación y privacidad sin servicios externos."""

import asyncio
import json
import logging
import subprocess
import sys
from unittest.mock import AsyncMock, Mock
from uuid import uuid4

import httpx
import pytest
from prometheus_client import REGISTRY
from sqlalchemy.exc import SQLAlchemyError

from urban_context_service.console import ConsoleFormatter, request_id
from urban_context_service.ingestion.metrics import exporter
from urban_context_service.main import create_app

TOKEN = "fe" * 32
AUTH = {"Authorization": "Scrape " + TOKEN}


@pytest.mark.parametrize("level", ["INFO", "DEBUG"])
def test_console_has_one_safe_record_per_event(level):
    # Proceso nuevo para no alterar la captura de pytest ni las trazas de otros casos.
    program = """
import logging, sys
from urban_context_service.console import configure_logs
for _ in range(2):
    configure_logs("context-ingest", sys.argv[1])
logger = logging.getLogger("urban_context_service.ingestion")
logger.debug("Diagnóstico", extra={"event": "INGEST_START", "runId": 4})
logger.info("Fin", extra={"event": "published", "count": 12, "secret": "PRIVATE_CREDENTIAL"})
logger.warning("Reintento", extra={"event": "busy"})
logging.getLogger("uvicorn.access").warning("PRIVATE_ACCESS")
logging.getLogger("httpx").info("PRIVATE_URL")
# Un diagnóstico mal formado de una dependencia no debe provocar un volcado por stderr.
logging.getLogger("httpx").warning("PRIVATE_URL %d", "PRIVATE_PROVIDER")
try:
    raise ValueError("PRIVATE_PROVIDER")
except ValueError:
    logging.getLogger("uvicorn.error").exception("PRIVATE_BODY")
"""
    result = subprocess.run(
        [sys.executable, "-c", program, level], text=True, capture_output=True, check=True
    )
    assert not result.stderr and "PRIVATE" not in result.stdout
    rows = [json.loads(line) for line in result.stdout.splitlines()]
    assert [row["level"] for row in rows] == (["DEBUG"] if level == "DEBUG" else []) + [
        "INFO",
        "WARNING",
        "WARNING",
        "ERROR",
    ]
    assert rows[-1]["exceptionType"] == "ValueError"
    assert rows[-4]["count"] == 12
    assert rows[-2]["message"] == "Aviso del proceso"
    for row in rows:
        assert row["service"] == "context-ingest" and row["@timestamp"].endswith("Z")
        assert "requestId" not in row and row["message"] and row["logger_name"]


async def test_correlated_denials_and_safe_scraping(settings, monkeypatch, caplog):
    app = create_app(settings)
    client_id = str(uuid4())
    delegated = set()

    async def identity(request):
        current = request.headers["X-UrbanPulse-Request-Id"]
        assert current == request_id.get() and current != client_id
        delegated.add(current)
        await asyncio.sleep(0.01)
        assert current == request_id.get()
        if request.headers["authorization"].endswith("bad"):
            return httpx.Response(200, content=b"PRIVATE_PROVIDER")
        return httpx.Response(403, json={"code": "FORBIDDEN", "detail": "PRIVATE_CAUSE"})

    caplog.set_level(logging.DEBUG, logger="urban_context_service")
    async with (
        httpx.AsyncClient(transport=httpx.MockTransport(identity)) as backend,
        httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://test") as client,
    ):
        app.state.identity = backend
        path = "/api/v1/urban-assets/93762183?private=PRIVATE_VALUE"
        headers = {"X-UrbanPulse-Request-Id": client_id, "Cookie": "PRIVATE_COOKIE"}
        responses = await asyncio.gather(
            *(
                client.get(path, headers={**headers, "Authorization": "Bearer PRIVATE_" + suffix})
                for suffix in ("bad", "denied")
            )
        )
        assert [response.status_code for response in responses] == [503, 403]
        assert {response.json()["requestId"] for response in responses} == delegated
        assert request_id.get() is None and len(delegated) == 2

        assert (await client.get("/PRIVATE_DYNAMIC")).status_code == 404
        assert (await client.get(path, headers=AUTH)).status_code == 401
        monkeypatch.delenv("URBANPULSE_METRICS_TOKEN", raising=False)
        assert (await client.get("/metrics", headers=AUTH)).status_code == 403
        monkeypatch.setenv("URBANPULSE_METRICS_TOKEN", TOKEN)
        for credentials in [{}, {"Authorization": "Bearer " + TOKEN}, list(AUTH.items()) * 2]:
            assert (await client.get("/metrics", headers=credentials)).status_code == 403
        metrics = await client.get("/metrics", headers=AUTH)
        assert metrics.status_code == 200 and metrics.headers["content-type"].startswith(
            "text/plain"
        )
        assert "/metrics" not in app.openapi()["paths"]
        assert 'uri="/api/v1/urban-assets/{assetId}"' in metrics.text
        assert 'uri="UNKNOWN"' in metrics.text and 'uri="/metrics"' not in metrics.text
        assert "urbanpulse_http_server_requests_seconds_bucket" in metrics.text

    formatter = ConsoleFormatter("urban-context-service")
    own = [r for r in caplog.records if r.name.startswith("urban_context_service.")]
    assert len([r for r in own if getattr(r, "operation", None) == "authorize_context"]) == 2
    for data in [metrics.text, *[formatter.format(r) for r in own]]:
        assert all(key not in data for key in ["93762183", "PRIVATE", TOKEN, client_id])
    for outcome in ("denied", "unavailable"):
        assert (
            REGISTRY.get_sample_value(
                "urbanpulse_operation_seconds_count",
                {"operation": "authorize_context", "outcome": outcome},
            )
            >= 1
        )


async def test_scheduler_owns_a_separate_endpoint_but_once_never_listens(monkeypatch):
    monkeypatch.setenv("URBANPULSE_METRICS_TOKEN", TOKEN)
    async with exporter(manual=False, port=0) as server:
        port = server.server_port
        async with (
            exporter(manual=True, port=port) as manual,
            httpx.AsyncClient(base_url=f"http://127.0.0.1:{port}", trust_env=False) as client,
        ):
            assert manual is None
            assert (await client.get("/metrics")).status_code == 403
            assert (await client.get("/other", headers=AUTH)).status_code == 403
            data = await client.get("/metrics", headers=AUTH)
            assert data.status_code == 200
            assert "# TYPE urbanpulse_ingestion_run_seconds histogram" in data.text
            assert TOKEN not in data.text
    monkeypatch.setenv("URBANPULSE_METRICS_TOKEN", "invalid")
    async with exporter(manual=False, port=port) as disabled:
        assert disabled is None


async def test_failed_observation_never_replaces_business_result(settings, monkeypatch, caplog):
    from urban_context_service import main, telemetry

    def broken(*_):
        raise RuntimeError("PRIVATE_CAUSE")

    monkeypatch.setattr(telemetry.operation_time, "labels", broken)
    monkeypatch.setattr(main.http_time, "labels", broken)
    with telemetry.measure("dataset"):
        pass
    with pytest.raises(ValueError, match="original"), telemetry.measure("dataset"):
        raise ValueError("original")
    async with httpx.AsyncClient(
        transport=httpx.ASGITransport(app=create_app(settings)), base_url="http://test"
    ) as client:
        assert (await client.get("/api/v1/datasets")).status_code == 401
    errors = [r for r in caplog.records if getattr(r, "event", None) == "METRICS_UNAVAILABLE"]
    assert len(errors) == 3 and all(r.exceptionType == "RuntimeError" for r in errors)
    assert "PRIVATE_CAUSE" not in caplog.text


async def test_granted_run_is_counted_even_if_its_failure_cannot_be_saved(monkeypatch, caplog):
    from urban_context_service.ingestion import __main__ as ingest

    labels = {"dataset": "demo", "outcome": "failed"}
    counter = "urbanpulse_ingestion_run_seconds_count"
    initial = REGISTRY.get_sample_value(counter, labels) or 0
    monkeypatch.setattr(ingest, "claim", AsyncMock(return_value=17))
    db = Mock()
    failure = SQLAlchemyError("PRIVATE_SQL")
    db.begin.side_effect = failure
    with pytest.raises(SQLAlchemyError) as error:
        await ingest.execute(db, Mock(), Mock(fixtures=True), "demo", manual=False)
    assert error.value is failure
    assert REGISTRY.get_sample_value(counter, labels) == initial + 1
    assert "PRIVATE_SQL" not in caplog.text
