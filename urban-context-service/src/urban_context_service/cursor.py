"""Mismo ámbito y plazo que CursorCodec. El token solo guarda la última clave vista."""

import base64
import json
import os
import time
from uuid import UUID

from cryptography.exceptions import InvalidTag
from cryptography.hazmat.primitives.ciphers.aead import AESGCM

from .errors import Failure
from .schemas import Paging


def encode(data: bytes) -> str:
    return "1." + base64.urlsafe_b64encode(data).rstrip(b"=").decode()


class Window:
    def __init__(self, key: bytes, reader: UUID, order: str, query: Paging):
        self.size = query.pageSize
        self.cipher = AESGCM(key)
        self.binding = json.dumps(
            [str(reader), order, query.model_dump(mode="json", exclude={"cursor"})], sort_keys=True
        ).encode()
        self.after = self.open(query.cursor) if query.cursor else None

    def open(self, token: str):
        try:
            raw = base64.urlsafe_b64decode(token[2:] + "===")
            if encode(raw) != token or len(raw) < 29:
                raise ValueError
            expires, anchor = json.loads(self.cipher.decrypt(raw[:12], raw[12:], self.binding))
            if expires <= time.time():
                raise ValueError
            return anchor
        except (ValueError, InvalidTag) as exc:
            raise Failure from exc

    def page(self, rows: list, anchor):
        cursor = None
        if len(rows) > self.size:
            nonce = os.urandom(12)
            body = json.dumps([int(time.time()) + 900, anchor(rows[self.size - 1])]).encode()
            cursor = encode(nonce + self.cipher.encrypt(nonce, body, self.binding))
        return {
            "data": rows[: self.size],
            "pagination": {"pageSize": self.size, "nextCursor": cursor},
        }
