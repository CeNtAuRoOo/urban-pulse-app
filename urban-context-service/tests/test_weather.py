import asyncio
from unittest.mock import AsyncMock

import httpx
import pytest
from prometheus_client import REGISTRY
from sqlalchemy import text

from urban_context_service.aemet import fetch, parse
from urban_context_service.external import SourceError

STATION = "6155A"
ENVELOPE = {"estado": 200, "datos": "https://opendata.aemet.es/opendata/sh/abcdef12"}
ITEM = {
    "idema": STATION,
    "fint": "2026-01-03T10:00:00",
    "ta": 12.5,
    "vv": 3,
    "hr": 80,
    "prec": 0,
    "pres": 1001.8,
    "dv": 45,
}
URI = "weather/observations?stationId=" + STATION


@pytest.mark.parametrize(
    "data",
    [
        None,
        {},
        [{}],
        [dict(ITEM, hr=101)],
        [dict(ITEM, ta=True)],
        [dict(ITEM, vv=-1)],
        [dict(ITEM, prec="invalid")],
        [dict(ITEM, pres=float("inf"))],
        [dict(ITEM, fint="2026-01-02")],
        [dict(ITEM, fint="2999-01-02T00:00:00Z")],
        [dict(ITEM, idema="OTHER")],
        [ITEM, dict(ITEM, ta=0)],
        [{"idema": STATION, "fint": ITEM["fint"]}],
    ],
)
def test_bad_series(data):
    with pytest.raises(SourceError):
        parse(data, STATION)


def test_partial_and_timezones():
    rows = parse(
        [ITEM, ITEM, {"idema": STATION, "fint": "2026-01-03T12:00:00+01:00", "ta": 0}], STATION
    )
    assert len(rows) == 2 and rows[1]["hr"] is None
    assert rows[1]["fint"].hour == 11 and rows[1]["ta"] == 0


@pytest.mark.parametrize(
    "url",
    [
        "http://opendata.aemet.es/opendata/sh/123",
        "https://opendata.aemet.es@invalid.example/opendata/sh/123",
        "https://opendata.aemet.es/opendata/sh/a?x=1",
        "https://opendata.aemet.es/opendata/sh/../123",
        "https://127.0.0.1/opendata/sh/a",
        None,
    ],
)
async def test_temporary_url(settings, url):
    calls = []

    def handler(req):
        calls.append(req)
        return httpx.Response(200, json={"estado": 200, "datos": url})

    async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as mock:
        with pytest.raises(SourceError):
            await fetch(mock, settings, STATION)
    assert len(calls) == 1


@pytest.mark.parametrize(
    ("status", "attempts"), [(401, 1), (403, 1), (404, 1), (302, 1), (429, 3), (503, 3), (0, 3)]
)
async def test_retry(settings, monkeypatch, status, attempts):
    calls = []
    sleep = AsyncMock()
    monkeypatch.setattr("urban_context_service.external.asyncio.sleep", sleep)

    def handler(req):
        calls.append(req)
        if not status:
            raise httpx.ReadTimeout("timeout")
        return httpx.Response(status, headers={"Retry-After": "1"} if status == 429 else {})

    async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as mock:
        with pytest.raises(SourceError):
            await fetch(mock, settings, STATION)
    assert len(calls) == attempts
    if attempts == 3:
        first, second = [call.args[0] for call in sleep.await_args_list]
        if status == 429:
            assert first == second == 1
        else:
            assert 0.2 <= first < second <= 0.51


async def test_long_retry_after_and_budget(settings):
    def limited(_):
        return httpx.Response(429, headers={"Retry-After": "120"})

    async with httpx.AsyncClient(transport=httpx.MockTransport(limited)) as mock:
        with pytest.raises(SourceError) as err:
            await fetch(mock, settings, STATION)
        assert err.value.retry_after == 120

    async def slow(_):
        await asyncio.sleep(5)

    async with httpx.AsyncClient(transport=httpx.MockTransport(slow)) as mock:
        settings.weather_timeout = 1
        with pytest.raises(SourceError, match="budget"):
            await fetch(mock, settings, STATION)


async def expire(db):
    async with db.begin() as conn:
        await conn.execute(
            text(
                "UPDATE urban_context.stations SET synced_at=now()-interval '2 hours',retry_at=NULL"
            )
        )


@pytest.mark.postgis
async def test_single_refresh_and_cache(live):
    client, app = live
    rows = [ITEM, dict(ITEM, fint="2026-01-03T11:00:00 UTC", ta=13)]
    calls = []

    async def handler(req):
        calls.append(req.url.path)
        if req.url.path.endswith(STATION):
            assert req.headers["api_key"] == "synthetic" and not req.url.query
            await asyncio.sleep(0.1)
            return httpx.Response(200, json=ENVELOPE)
        assert "api_key" not in req.headers
        return httpx.Response(200, json=rows)

    async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as mock:
        app.provider = mock
        results = await asyncio.gather(*(client.get(URI) for _ in range(6)))
        assert [r.status_code for r in results] == [200] * 6
        assert len(calls) == 2
        page = (await client.get(URI + "&pageSize=1")).json()
        first = page["data"][0]
        assert first["stale"] and not page["fallback"] and first["temperatureC"] == 13
        assert first["windMps"] == 3 and first["directionDegrees"] == 45
        assert first["syncedAt"] == page["syncedAt"]
        await expire(app.db)
        cursor = page["pagination"]["nextCursor"]
        assert (await client.get(URI + "&pageSize=1&cursor=" + cursor)).json()["data"][0][
            "temperatureC"
        ] == 12.5
        assert len((await client.get("weather/observations")).json()["data"]) == 2
        assert len((await client.get(URI + "&from=2026-01-03T11:00:00Z")).json()["data"]) == 1
        assert len((await client.get(URI + "&to=2026-01-03T10:00:00Z")).json()["data"]) == 1
        assert (
            await client.get(URI + "&to=2026-01-03T10:00:00Z&from=2026-01-03T11:00:00Z")
        ).status_code == 400
        assert (await client.get(URI + "&from=2026-01-03")).status_code == 400
        assert (await client.get("weather/observations?stationId=OTHER")).status_code == 404
        assert (await client.get("weather/stations")).json()["data"][0]["id"] == STATION
        assert len(calls) == 2
        repeat = (await client.get(URI)).json()
        assert (
            repeat["syncedAt"] > page["syncedAt"] and len(repeat["data"]) == 2 and len(calls) == 4
        )
        assert repeat["data"][0]["downloadedAt"] == first["downloadedAt"]
        rows.clear()
        await expire(app.db)
        empty = (await client.get(URI)).json()
        assert empty["syncedAt"] > repeat["syncedAt"] and len(empty["data"]) == 2
        await client.get(URI)
        assert len(calls) == 6
        await expire(app.db)
        rows.append({"bad": True})
        fallback = (await client.get(URI)).json()
        assert fallback["fallback"] and len(fallback["data"]) == 2
        assert (
            REGISTRY.get_sample_value("urbanpulse_weather_reads_total", {"outcome": "fallback"})
            >= 1
        )
        assert (await client.get(URI)).json()["fallback"] and len(calls) == 8


@pytest.mark.postgis
async def test_breaker_and_recovery(live):
    def count(outcome):
        return (
            REGISTRY.get_sample_value("urbanpulse_weather_decisions_total", {"outcome": outcome})
            or 0
        )

    before = {k: count(k) for k in ("provider_failure", "circuit_open", "recovered", "fresh")}
    client, app = live
    calls = []

    async def handler(req):
        calls.append(req.url.path)
        if len(calls) <= 3:
            return httpx.Response(401)
        return httpx.Response(200, json=ENVELOPE if req.url.path.endswith(STATION) else [])

    async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as mock:
        app.provider = mock
        for _ in range(3):
            async with app.db.begin() as conn:
                await conn.execute(text("UPDATE urban_context.stations SET retry_at=NULL"))
            assert (await client.get(URI)).status_code == 503
        assert (await client.get(URI)).status_code == 503 and len(calls) == 3
        async with app.db.begin() as conn:
            assert await conn.scalar(
                text("SELECT retry_at>now()+interval '30 seconds' FROM urban_context.stations")
            )
            await conn.execute(text("UPDATE urban_context.stations SET retry_at=NULL"))
        for _ in range(2):
            result = (await client.get(URI)).json()
            assert result["data"] == [] and not result["fallback"] and result["syncedAt"]
        assert len(calls) == 5
        assert {k: count(k) - n for k, n in before.items()} == {
            "provider_failure": 3,
            "circuit_open": 1,
            "recovered": 1,
            "fresh": 1,
        }
        assert (
            REGISTRY.get_sample_value(
                "urbanpulse_operation_seconds_count",
                {"operation": "aemet_fetch", "outcome": "failure"},
            )
            >= 3
        )
        async with app.db.connect() as conn:
            assert await conn.scalar(text("SELECT failures FROM urban_context.stations")) == 0


@pytest.mark.parametrize(
    "raw",
    [
        b'{"estado":200.0,"datos":"https://opendata.aemet.es/opendata/sh/abcd"}',
        b'{"estado":200,"estado":403}',
        b'{"estado":NaN}',
        b'{"estado":',
        b" " * 16385,
    ],
)
async def test_invalid_or_oversized_envelope(settings, raw):
    calls = []

    def handler(request):
        calls.append(request)
        return httpx.Response(200, content=raw)

    async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as mock:
        with pytest.raises(SourceError):
            await fetch(mock, settings, STATION)
    assert len(calls) == 1


@pytest.mark.postgis
async def test_disabled_provider_reads_history_without_external_requests(live):
    client, app = live

    def handler(_):
        pytest.fail("No debe intentarse una descarga sin clave AEMET")

    async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as mock:
        app.provider = mock
        app.settings = type(app.settings)(**{**app.settings.model_dump(), "aemet_key": ""})
        assert (await client.get(URI)).status_code == 503
        assert (await client.get(URI + "&from=2026-01-03T11:00:00Z")).json()["data"] == []
        assert (await client.get("weather/observations")).json()["data"] == []


@pytest.mark.postgis
async def test_failed_download_after_lease_change_does_not_claim_a_cooldown(live, caplog):
    client, app = live
    name = "urbanpulse_weather_decisions_total"
    before = REGISTRY.get_sample_value(name, {"outcome": "lease_lost"})
    failures = REGISTRY.get_sample_value(name, {"outcome": "provider_failure"})

    async def lost_lease(_):
        async with app.db.begin() as conn:
            await conn.execute(
                text("UPDATE urban_context.stations SET lease=gen_random_uuid() WHERE id=:id"),
                {"id": STATION},
            )
        return httpx.Response(401, content=b"PRIVATE_PROVIDER")

    async with httpx.AsyncClient(transport=httpx.MockTransport(lost_lease)) as mock:
        app.provider = mock
        assert (await client.get(URI)).status_code == 503
    assert REGISTRY.get_sample_value(name, {"outcome": "lease_lost"}) == before + 1
    assert REGISTRY.get_sample_value(name, {"outcome": "provider_failure"}) == failures
    logged = [r for r in caplog.records if getattr(r, "event", None) == "weather_failure"]
    assert len(logged) == 1
    assert logged[0].outcome == "lease_lost" and logged[0].pauseSeconds is None
    assert "PRIVATE_PROVIDER" not in caplog.text
