"""Consola del proceso. Solo los eventos propios aportan mensaje y campos de diagnóstico."""

import logging
import sys
from contextvars import ContextVar
from datetime import UTC, datetime

from pythonjsonlogger.json import JsonFormatter

request_id: ContextVar[str | None] = ContextVar("request_id", default=None)
FIELDS = (
    "event",
    "operation",
    "outcome",
    "durationMs",
    "method",
    "route",
    "status",
    "reason",
    "exceptionType",
    "attempt",
    "runId",
    "dataset",
    "count",
    "retired",
    "pauseSeconds",
)


class ConsoleFormatter(JsonFormatter):
    def __init__(self, service: str):
        super().__init__(json_ensure_ascii=False)
        self.service = service

    def format(self, record: logging.LogRecord) -> str:
        # No copiar los extras de terceros, el mensaje interpolado ni exc_info. Pueden incluir
        # parámetros, credenciales, URL firmadas o el contenido de una respuesta incorrecta.
        # JsonFormatter.format interpolaría los argumentos y las trazas antes de add_fields.
        log_data = {
            "@timestamp": datetime.fromtimestamp(record.created, UTC)
            .isoformat()
            .replace("+00:00", "Z"),
            "service": self.service,
            "logger_name": record.name,
            "level": record.levelname,
            "message": "Aviso del proceso",
        }
        if correlation := request_id.get():
            log_data["requestId"] = correlation
        if record.exc_info and record.exc_info[0]:
            log_data["exceptionType"] = record.exc_info[0].__name__
        if record.name.startswith("urban_context_service.") and getattr(record, "event", None):
            log_data["message"] = record.msg
            log_data.update(
                {k: record.__dict__[k] for k in FIELDS if record.__dict__.get(k) is not None}
            )
        return self.serialize_log_record(log_data)


def configure_logs(service: str, level: str = "INFO"):
    # Si el flujo falla, el manejador no debe volcar argumentos originales a stderr.
    logging.raiseExceptions = False
    handler = logging.StreamHandler(sys.stdout)
    handler.setFormatter(ConsoleFormatter(service))
    logging.basicConfig(handlers=[handler], level=logging.WARNING, force=True)
    logging.getLogger("urban_context_service").setLevel(level)
    for name in ("uvicorn", "uvicorn.error", "uvicorn.access"):
        logger = logging.getLogger(name)
        logger.handlers.clear()
        logger.propagate = True
        logger.setLevel(logging.WARNING)
    logging.getLogger("uvicorn.access").disabled = True
    # También en errores de configuración, antes del arranque ASGI o del programador.
    sys.excepthook = lambda kind, exc, tb: logging.getLogger(__name__).critical(
        "Error no controlado", extra={"event": "PROCESS_ERROR", "exceptionType": kind.__name__}
    )
