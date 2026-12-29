"""HTTP saliente limitado. Cada consumidor impone también un presupuesto total."""

import asyncio
import json
import random
from datetime import UTC, datetime
from email.utils import parsedate_to_datetime

import httpx


class SourceError(Exception):
    def __init__(self, code: str, retry_after: float = 0):
        self.code = code
        self.retry_after = retry_after
        super().__init__(code)


def decode_json(raw: bytes, *, encoding: str = "utf-8-sig"):
    """No aceptar campos ambiguos de identidad, de licencia o de medidas."""

    def object_fields(pairs):
        fields = dict(pairs)
        if len(fields) != len(pairs):
            raise SourceError("duplicate_field")
        return fields

    def reject_constant(_):
        raise SourceError("invalid_number")

    try:
        return json.loads(
            raw.decode(encoding), object_pairs_hook=object_fields, parse_constant=reject_constant
        )
    except (ValueError, RecursionError) as exc:
        raise SourceError("invalid_json") from exc


def delay(value: str | None) -> float:
    if not value:
        return 0
    if value.isascii() and value.isdigit():
        return float(value) if len(value) < 9 else 86400
    try:
        return max(0, (parsedate_to_datetime(value) - datetime.now(UTC)).total_seconds())
    except (ValueError, TypeError, OverflowError):
        return 0


async def limited(response: httpx.Response, limit: int) -> bytes:
    data = bytearray()
    async for chunk in response.aiter_bytes():
        if len(data) + len(chunk) > limit:
            raise SourceError("too_large")
        data.extend(chunk)
    return bytes(data)


async def download(
    client: httpx.AsyncClient,
    url: str,
    *,
    attempts: int = 3,
    headers: dict | None = None,
    limit: int = 1024 * 1024,
    aemet: bool = False,
):
    for attempt in range(attempts):
        wait = 0
        try:
            async with client.stream(
                "GET", url, headers=headers, follow_redirects=False
            ) as response:
                status = response.status_code
                if status == 200:
                    raw = await limited(response, limit)
                    encoding = "iso-8859-15" if aemet else "utf-8-sig"
                    data = await asyncio.to_thread(decode_json, raw, encoding=encoding)
                    if not aemet or not isinstance(data, dict):
                        return data
                    status = data.get("estado")
                    if type(status) is not int:
                        raise SourceError("invalid_envelope")
                    if status == 200:
                        return data
                if status not in (408, 429, 500, 502, 503, 504):
                    raise SourceError("credentials" if status in (401, 403) else "provider_error")
                wait = delay(response.headers.get("Retry-After"))
                failure = SourceError("rate_limit" if status == 429 else "transient", wait)
        except (httpx.NetworkError, httpx.TimeoutException, httpx.RemoteProtocolError):
            failure = SourceError("network")
        except httpx.HTTPError as exc:
            raise SourceError("transport") from exc
        if attempt + 1 == attempts or wait > 2:
            raise failure
        await asyncio.sleep(max(wait, 0.2 * 2**attempt + random.uniform(0, 0.1)))
    raise SourceError("attempts")
