import json
from pathlib import Path
from unittest.mock import patch
from uuid import uuid4

import httpx
import pytest

from urban_context_service.cursor import Window
from urban_context_service.errors import Failure
from urban_context_service.main import create_app
from urban_context_service.schemas import Search


def test_openapi():
    published = Path("openapi.json")
    if not published.exists():
        published = Path("../docs/api/urban-context-service/openapi.json")
    assert create_app().openapi() == json.loads(published.read_text(encoding="utf-8"))


def test_cursor_scope_expiration_and_canonical_encoding():
    subject = uuid4()
    key = b"0" * 32

    def open_window(cursor=None, reader=subject, path="assets", size=1, source="a"):
        return Window(key, reader, path, Search(cursor=cursor, pageSize=size, type=source))

    token = open_window().page([11, 12], lambda x: x)["pagination"]["nextCursor"]
    assert open_window(token).after == 11
    for extra in [{"size": 2}, {"reader": uuid4()}, {"path": "districts"}, {"source": "b"}]:
        with pytest.raises(Failure):
            open_window(token, **extra)
    for value in (token + "=", token[0:10] + "-" + token[11:] + "x", "invalid"):
        with pytest.raises(Failure):
            open_window(value)
    with (
        patch("urban_context_service.cursor.time.time", return_value=10**11),
        pytest.raises(Failure),
    ):
        open_window(token)


@pytest.mark.parametrize(
    "query",
    [
        "latitude=1",
        "longitude=0&radiusMeters=1",
        "latitude=0&longitude=0",
        "latitude=nan&longitude=0&radiusMeters=1",
        "latitude=91&longitude=0&radiusMeters=1",
        "latitude=0&longitude=181&radiusMeters=1",
        "latitude=0&longitude=0&radiusMeters=0",
        "latitude=0&longitude=0&radiusMeters=5001",
        "latitude=0&longitude=0&radiusMeters=inf",
        "latitude=0&longitude=0&radiusMeters=1&cursor=x",
        "latitude=0&longitude=0&radiusMeters=1&pageSize=20",
        "type=a%00b",
        "type=" + "ñ" * 65,
        "type=ab%0Acd",
        "type=a&type=b",
        "cursor=",
        "cursor=bogus",
        "pageSize=501",
        "pageSize=0",
        "pageSize=1.0",
        "page=1",
        "category=%20",
        "type=%ff",
    ],
)
async def test_bad_request(api, query):
    client, _ = api
    r = await client.get("urban-assets?" + query)
    assert r.status_code == 400
    assert r.headers["content-type"] == "application/problem+json"
    assert r.json()["code"] == "INVALID_PARAMETER"
    assert r.json()["requestId"] == r.headers["x-urbanpulse-request-id"]


async def test_access_and_cors(api):
    client, _ = api
    for auth in ("", "Bearer", "Basic fake"):
        result = await client.get("datasets", headers={"Authorization": auth})
        assert result.status_code == 401 and result.headers["www-authenticate"] == "Bearer"
    for origin, status in (("http://localhost:8888", 200), ("https://other.invalid", 400)):
        r = await client.options(
            "datasets",
            headers={
                "Origin": origin,
                "Access-Control-Request-Method": "GET",
                "Access-Control-Request-Headers": "Authorization",
            },
        )
        assert r.status_code == status
        assert r.headers.get("access-control-allow-origin") == (origin if status == 200 else None)
    assert (
        await client.get("datasets", headers={"accept": "application/json;q=0,*/*"})
    ).status_code == 406
    assert (await client.request("GET", "datasets", content="body")).status_code == 400


@pytest.mark.parametrize(
    ("status", "payload", "expected"),
    [
        (401, {"code": "UNAUTHORIZED"}, 401),
        (403, {"code": "EMAIL_NOT_VERIFIED"}, 403),
        (403, {"code": "FORBIDDEN"}, 403),
        (403, {"code": "SERVICE_FORBIDDEN"}, 503),
        (500, {}, 503),
        (503, {}, 503),
        (200, {}, 503),
        (200, {"userId": "invalid"}, 503),
        (200, {"userId": str(uuid4()), "extra": 1}, 503),
        (302, {}, 503),
        (0, {}, 503),
    ],
)
async def test_fail_closed(api, status, payload, expected):
    client, state = api

    def handler(_):
        if not status:
            raise httpx.ReadTimeout("sensitive")
        return httpx.Response(status, json=payload)

    async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as mock:
        state.identity = mock
        response = await client.get("datasets")
        assert response.status_code == expected
        assert "sensitive" not in response.text and "SERVICE_FORBIDDEN" not in response.text
        assert response.headers["cache-control"] == "no-store"


@pytest.mark.parametrize(
    ("field", "value"),
    [
        ("backend_url", "http://backend:65536"),
        ("cors_origins", "https://@web.local"),
        ("cors_origins", "https://web.local:99999"),
        ("aemet_key", "test\ninvalid"),
    ],
)
def test_config_rejects_malformed_headers_or_origins(settings, field, value):
    with pytest.raises(ValueError):
        type(settings)(**{**settings.model_dump(), field: value})


async def test_ambiguous_subject_fails_closed(api):
    client, state = api
    user = str(uuid4())
    raw = '{"userId":"invalid","userId":"' + user + '"}'

    def handler(_):
        return httpx.Response(200, content=raw, headers={"content-type": "application/json"})

    async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as mock:
        state.identity = mock
        response = await client.get("datasets")
        assert response.status_code == 503
        assert user not in response.text


@pytest.mark.postgis
async def test_every_read_rechecks_identity_through_outage_and_recovery(live):
    client, state = live
    success = httpx.Response(200, json={"userId": state.subject})
    replies = iter(
        [
            success,
            httpx.ConnectError("unavailable"),
            httpx.Response(200, json={"userId": state.subject}),
            httpx.Response(403, json={"code": "EMAIL_NOT_VERIFIED"}),
            httpx.Response(401, json={"code": "UNAUTHORIZED"}),
        ]
    )
    calls = []

    def authorize(request):
        assert request.headers["authorization"] == "Bearer synthetic"
        calls.append(request.headers["X-UrbanPulse-Request-Id"])
        response = next(replies)
        if isinstance(response, httpx.ConnectError):
            raise response
        return response

    async with httpx.AsyncClient(transport=httpx.MockTransport(authorize)) as mock:
        state.identity = mock
        for expected in [200, 503, 200, 403, 401]:
            response = await client.get("urban-assets")
            assert response.status_code == expected
            assert response.headers["X-UrbanPulse-Request-Id"] == calls[-1]
            assert response.headers["Cache-Control"] == "no-store"
            if expected != 200:
                assert "data" not in response.json()
        assert len(set(calls)) == 5
