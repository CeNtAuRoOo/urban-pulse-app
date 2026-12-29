"""Configuración por proceso. Los secretos de identidad no llegan al planificador."""

import base64
import logging
from typing import Literal
from urllib.parse import urlsplit

from pydantic import Field, SecretStr, field_validator
from pydantic_settings import BaseSettings, SettingsConfigDict
from sqlalchemy import URL
from sqlalchemy.ext.asyncio import AsyncEngine, create_async_engine


class Database(BaseSettings):
    model_config = SettingsConfigDict(
        env_prefix="CONTEXT_", extra="ignore", hide_input_in_errors=True
    )
    db_host: str
    db_port: int = Field(default=5432, ge=1, le=65535)
    db_name: str
    db_user: str
    db_password: SecretStr = Field(min_length=1)
    db_sslmode: Literal["disable", "require", "verify-full"] = "verify-full"
    log_level: Literal["INFO", "WARNING", "ERROR"] = "INFO"

    def url(self) -> URL:
        return URL.create(
            "postgresql+psycopg",
            username=self.db_user,
            password=self.db_password.get_secret_value(),
            host=self.db_host,
            port=self.db_port,
            database=self.db_name,
            query={"sslmode": self.db_sslmode},
        )

    def engine(self) -> AsyncEngine:
        return create_async_engine(
            self.url(),
            pool_size=8,
            max_overflow=2,
            pool_timeout=3,
            pool_pre_ping=True,
            hide_parameters=True,
            connect_args={
                "connect_timeout": 3,
                "options": "-c statement_timeout=30000 -c timezone=UTC",
            },
        )

    def configure_logs(self):
        logging.basicConfig(level=self.log_level, format="%(asctime)s %(levelname)s %(message)s")
        logging.getLogger("httpx").setLevel(logging.WARNING)


class ApiSettings(Database):
    backend_url: str = Field(
        pattern=r"^(?:https://[a-zA-Z0-9.-]+|http://(?:backend|localhost|127\.0\.0\.1))(?::[0-9]{1,5})?$"
    )
    service_key: SecretStr
    cursor_secret: SecretStr
    cors_origins: str
    aemet_key: SecretStr = SecretStr("")
    ttl_seconds: int = Field(default=1800, ge=1, le=86400)
    weather_timeout: float = Field(default=8, ge=1, le=20)
    read_timeout: float = Field(default=3, ge=0.1, le=10)
    connect_timeout: float = Field(default=2, ge=0.1, le=5)
    attempts: int = Field(default=3, ge=1, le=4)
    cooldown_seconds: int = Field(default=60, ge=1, le=3600)

    @field_validator("backend_url")
    @classmethod
    def authority(cls, value: str) -> str:
        if urlsplit(value).port == 0:
            raise ValueError("Puerto de identidad no válido")
        return value

    @field_validator("aemet_key")
    @classmethod
    def provider_key(cls, value: SecretStr) -> SecretStr:
        key = value.get_secret_value()
        if key and (not key.isascii() or not key.isprintable() or " " in key or key == "#####"):
            raise ValueError("Clave de OpenData no válida")
        return value

    @field_validator("service_key")
    @classmethod
    def technical(cls, value: SecretStr) -> SecretStr:
        key = value.get_secret_value()
        if not (32 <= len(key) <= 1024 and key.isascii() and key.isprintable() and " " not in key):
            raise ValueError("Clave técnica no válida")
        return value

    @field_validator("cursor_secret")
    @classmethod
    def cursor_key(cls, value: SecretStr) -> SecretStr:
        if len(base64.b64decode(value.get_secret_value(), validate=True)) != 32:
            raise ValueError("Se requieren 32 bytes en Base64")
        return value

    @field_validator("cors_origins")
    @classmethod
    def origins(cls, value: str) -> str:
        for origin in value.split(","):
            url = urlsplit(origin)
            if (
                not url.hostname
                or url.scheme not in {"http", "https"}
                or url.port == 0
                or url.username is not None
                or any(c.isspace() for c in origin)
                or "*" in origin
                or origin != f"{url.scheme}://{url.netloc}"
                or origin.strip() != origin
            ):
                raise ValueError("Origen CORS no válido")
        return value


class IngestSettings(Database):
    sources: str = ""
    interval_seconds: int = Field(default=86400, ge=60, le=604800)
    retry_seconds: int = Field(default=900, ge=30, le=86400)
    fixtures: bool = False
