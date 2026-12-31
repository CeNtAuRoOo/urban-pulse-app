# syntax=docker/dockerfile:1
FROM python:3.13-slim-bookworm@sha256:e7eb637a371cde6969075753238611dfda78dc9eeea4b5790708ebf4f1addee7 AS base
WORKDIR /app
ENV PATH="/app/.venv/bin:$PATH" PYTHONDONTWRITEBYTECODE=1 PYTHONUNBUFFERED=1
RUN useradd --uid 10001 --create-home context

FROM base AS build
RUN pip install --no-cache-dir uv==0.14.0
COPY pyproject.toml uv.lock LICENSE ./
RUN --mount=type=cache,target=/root/.cache/uv uv sync --locked --no-dev --no-install-project
COPY src ./src
RUN --mount=type=cache,target=/root/.cache/uv uv sync --locked --no-dev --no-editable

FROM build AS checks
COPY migrations ./migrations
COPY alembic.ini .
RUN uv sync --locked --no-editable
COPY tests ./tests
# El montaje simula un entorno privado sin leer secretos del host ni conservarlo en la capa.
RUN --mount=type=bind,source=pyproject.toml,target=/app/.env.production \
    uv build --no-sources && python tests/check_distribution.py
# Docker Desktop puede entregar todos los archivos del contexto Windows como ejecutables.
RUN find src tests migrations -type f -name '*.py' -exec chmod 0644 {} +
USER context
ENV RUFF_NO_CACHE=true
CMD ["pytest", "-p", "no:cacheprovider"]

FROM base AS runtime
COPY --from=build /app/.venv /app/.venv
COPY migrations ./migrations
COPY alembic.ini .
USER context
EXPOSE 8083
CMD ["uvicorn", "urban_context_service.main:application", "--factory", "--host", "0.0.0.0", "--port", "8083", "--no-access-log", "--no-proxy-headers", "--limit-concurrency", "64", "--timeout-graceful-shutdown", "25"]
