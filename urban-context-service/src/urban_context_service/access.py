"""El servicio no interpreta, almacena ni firma JWT."""

import asyncio
import re
from typing import Annotated
from uuid import UUID

import httpx
from fastapi import Request, Security
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer

from .errors import Failure, Unavailable
from .external import SourceError, decode_json, limited
from .telemetry import measure


def accepts_json(accept: str) -> bool:
    quality = {}
    for item in accept.lower().split(","):
        media, *params = item.strip().split(";")
        weight = 1.0
        for param in params:
            name, _, value = param.strip().partition("=")
            if name == "q":
                if not re.fullmatch(r"(?:0(?:\.\d{0,3})?|1(?:\.0{0,3})?)", value):
                    raise Failure
                weight = float(value)
        quality[media.strip()] = weight
    return next(
        (quality[m] > 0 for m in ("application/json", "application/*", "*/*") if m in quality),
        False,
    )


async def reader(
    request: Request,
    auth: Annotated[
        HTTPAuthorizationCredentials | None,
        Security(HTTPBearer(auto_error=False, bearerFormat="JWT")),
    ],
) -> UUID:
    headers = request.headers.getlist("authorization")
    if (
        len(headers) != 1
        or not auth
        or len(headers[0]) > 8192
        or not re.fullmatch(r"[a-zA-Z0-9._~-]+", auth.credentials)
    ):
        raise Failure(401, "UNAUTHORIZED")
    with measure("authorize_context"):
        subject = await identity(request, headers[0])

    params = request.query_params
    if (
        len(params) != len(params.multi_items())
        or len(request.scope["query_string"]) > 4096
        or re.search(rb"%(?![a-fA-F0-9]{2})", request.scope["query_string"])
        or any(not v.strip() and name != "type" for name, v in params.items())
        or any(name == "pageSize" and not re.fullmatch("[0-9]+", v) for name, v in params.items())
        or (params and request.path_params)
    ):
        raise Failure
    if not accepts_json(",".join(request.headers.getlist("accept")) or "*/*"):
        raise Failure(406, "NOT_ACCEPTABLE")
    async for chunk in request.stream():
        if chunk:
            raise Failure
    return subject


async def identity(request: Request, authorization: str) -> UUID:
    app = request.app.state
    try:
        async with (
            asyncio.timeout(4),
            app.identity.stream(
                "GET",
                app.settings.backend_url + "/internal/v1/context-access/me",
                headers={
                    "Authorization": authorization,
                    "X-UrbanPulse-Service-Key": app.settings.service_key.get_secret_value(),
                    "X-UrbanPulse-Request-Id": str(request.state.request_id),
                    "Accept": "application/json, application/problem+json",
                },
                follow_redirects=False,
            ) as response,
        ):
            payload = decode_json(await limited(response, 4096))
            if not isinstance(payload, dict):
                raise Unavailable
            code = payload.get("code")
            if response.status_code == 401 and code == "UNAUTHORIZED":
                raise Failure(401, code)
            if response.status_code == 403 and code in ("EMAIL_NOT_VERIFIED", "FORBIDDEN"):
                raise Failure(403, code)
            if (
                response.status_code != 200
                or set(payload) != {"userId"}
                or not isinstance(payload["userId"], str)
                or response.headers.get("content-type", "").split(";")[0] != "application/json"
            ):
                raise Unavailable
            subject = UUID(payload["userId"])
            if str(subject) != payload["userId"] or subject.int == 0:
                raise Unavailable
    except (TimeoutError, httpx.HTTPError, ValueError, SourceError) as exc:
        raise Unavailable from exc

    return subject
