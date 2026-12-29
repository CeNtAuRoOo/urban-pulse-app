from alembic import context
from sqlalchemy import create_engine
from sqlalchemy.pool import NullPool

from urban_context_service.config import Database

# Migración puntual. Ningún worker HTTP ni tarea de ingesta recibe la clave del propietario.
engine = create_engine(Database().url(), poolclass=NullPool, hide_parameters=True)
with engine.connect() as connection:
    context.configure(connection=connection)
    with context.begin_transaction():
        context.run_migrations()
